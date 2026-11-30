package com.sohamw03.mediasearch.embedding

import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.google.ai.edge.litertlm.ModelInfo
import com.google.mediapipe.tasks.components.containers.AudioData
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.BaseOptions.DelegateOptions.NpuOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.retrieval.universalembedder.UniversalEmbedder
import com.google.mediapipe.tasks.retrieval.universalembedder.UniversalEmbedderOptions
import com.sohamw03.mediasearch.data.Accelerator
import java.io.File
import kotlin.math.ceil

private const val TAG = "OnDeviceEmbedder"

/** Signature limits of the shipped model, used when the model's own info is not available. */
private const val DEFAULT_MAX_SEQUENCE_TOKENS = 256
private const val DEFAULT_VISION_TOKEN_BUDGET_TOKENS = 70

/** Tokens reserved for the prompt scaffolding around the content parts (markers, turn tokens). */
private const val SEQUENCE_OVERHEAD_TOKENS = 32

/**
 * ASCII characters per token assumed when budgeting text parts.
 *
 * Prose averages about four characters per token, but the dense text inside PDFs (dates, IDs,
 * phone numbers, isolated glyphs) measured roughly 2.3 characters per token on device, and a
 * 720-character page part was rejected as a 324-token sequence. Budgeting conservatively keeps
 * document text inside the model's 256-token signature.
 */
private const val ASCII_CHARS_PER_TOKEN = 2.5

/**
 * Tokens assumed per non-ASCII BMP character.
 *
 * The sentence-piece tokenizer splits CJK, Hangul, kana, Cyrillic, Arabic, and similar scripts
 * into far fewer characters per token than English; estimating them at the ASCII rate let a
 * 720-character CJK page overflow the signature window it was supposedly budgeted for.
 */
private const val WIDE_CHAR_TOKENS = 1.25

/** Emoji and other supplementary-plane code points usually cost two or more tokens each. */
private const val ASTRAL_CHAR_TOKENS = 2.0

/** Tokens reserved around each text part for its markers. */
private const val TEXT_PART_OVERHEAD_TOKENS = 4

/**
 * Largest text part handed to a single inference call.
 *
 * Even at the densest measured tokenization this stays inside the signature window; longer text is
 * split into several parts and the resulting embeddings are merged.
 */
private const val MAX_TEXT_PART_CHARS = 400

/**
 * How many times an input the model rejected may be halved before giving up.
 *
 * Each level doubles the number of calls, so three levels (at most eight pieces) bound the extra
 * work a bad length estimate can cause while still recovering from it.
 */
private const val MAX_EMBED_SPLIT_DEPTH = 3

/** Raised when the model rejected the input itself, so the caller may retry it in smaller parts. */
private class EmbeddingInputRejected(cause: Throwable) : RuntimeException(cause)

/**
 * Error text that means the model rejected the content itself.
 *
 * Rebuilding the engine on CPU re-runs the same tokenizer and fails identically, so these must
 * not trigger the accelerator fallback. The message seen on device is
 * "Input sequence length (324) exceeds maximum supported signature length (256)".
 */
private val INPUT_VALIDATION_MARKERS =
  listOf(
    "exceeds maximum supported signature length",
    "maximum supported signature",
    "input sequence length",
    "sequence length",
    "too many tokens",
    "token limit",
  )

/**
 * Error text that points at the engine or the selected delegate.
 *
 * Only these failures justify throwing away the working engine and rebuilding it on CPU; other
 * exceptions (bad content, cancelled work) are reported without changing the accelerator.
 */
private val ACCELERATOR_FAILURE_MARKERS =
  listOf(
    "egl",
    "opengl",
    "gpu",
    "npu",
    "delegate",
    "accelerator",
    "tflite",
    "litert",
    "mediapipe",
    "failed to run",
    "failed to create",
    "failed to initialize",
    "initialization failed",
    "graph",
  )

/**
 * Audio tokens the model consumes per second of 16 kHz mono audio, measured on device: a call
 * with three ten second windows was rejected as a 758 token sequence, i.e. about 250 tokens per
 * window. (The gallery's `AudioInterleaving` constant of 6.25 tokens/s belongs to a different
 * model build and undercounts this one roughly fourfold.)
 */
private const val AUDIO_TOKENS_PER_SECOND = 25.0

/** Tokens reserved around each audio part for its timestamp and modality markers. */
private const val AUDIO_PART_OVERHEAD_TOKENS = 8

/** Interface for on-device embedding inference models (e.g. EmbeddingGemma, LiteRT). */
interface OnDeviceEmbedder : AutoCloseable {
  /** Checks if the embedding model resources are available on the device. */
  fun isAvailable(): Boolean

  /** Initializes the embedding engine and loads the model. */
  fun initialize() {}

  /** Generates a vector embedding for the given image data. */
  fun generateImageEmbedding(imageData: ByteArray): FloatArray?

  /** Generates a vector embedding for the given list of image data. */
  fun generateImagesEmbedding(imageDataList: List<ByteArray>): FloatArray?

  /** Generates a vector embedding for the given text. */
  fun generateTextEmbedding(text: String): FloatArray?

  /**
   * Whether the underlying model declares support for audio input.
   *
   * Implementations that cannot embed audio keep the default, so callers can gate on real model
   * capability instead of guessing from the model's configuration.
   */
  fun supportsAudio(): Boolean = false

  /**
   * Generates a single vector embedding for [parts], preserving their order.
   *
   * The default implementation embeds only the image parts, so implementations without multimodal
   * support degrade to the frame-only behavior rather than failing.
   */
  fun generateMultimodalEmbedding(parts: List<EmbedPart>): FloatArray? =
    generateImagesEmbedding(parts.filterIsInstance<EmbedPart.Image>().map { it.imageData })

  override fun close() {}
}

/**
 * MediaPipe Universal Embedder on-device embedding model wrapper.
 *
 * Runs multimodal (vision and text) embedding inference via MediaPipe's [UniversalEmbedder].
 *
 * Note: This embedder generates embeddings synchronously and will block the thread it is running
 * on.
 */
class UniversalOnDeviceEmbedder(
  val modelPath: String,
  val accelerator: Accelerator = Accelerator.GPU,
  context: Context? = null,
  val maxInputSequenceLength: Int? = null,
  private val visionTokenBudget: Int? = null,
  val visionAccelerator: Accelerator? = null,
  val audioAccelerator: Accelerator? = null,
) : OnDeviceEmbedder, AutoCloseable {

  private val context: Context? = context?.applicationContext ?: context
  private val lock = Any()

  @Volatile private var universalEmbedder: UniversalEmbedder? = null
  @Volatile private var isCpuFallback = false
  @Volatile private var hasReadModelLimits = false
  @Volatile
  var isClosed: Boolean = false
    private set

  @Volatile private var modelMaxVisionBudget: Int? = null
  @Volatile private var modelMaxContextTokens: Int? = null
  @Volatile private var modelSupportsVision: Boolean = true
  @Volatile private var modelSupportsAudio: Boolean = false

  /**
   * The effective max input sequence length.
   *
   * Clamped to the maximum context tokens supported by the underlying model's [ModelInfo].
   */
  val effectiveMaxInputSequenceLength: Int?
    get() {
      if (!hasReadModelLimits && isAvailable()) {
        readModelLimits()
      }
      val modelMax = modelMaxContextTokens
      return when {
        maxInputSequenceLength != null && modelMax != null && modelMax > 0 ->
          minOf(maxInputSequenceLength, modelMax)
        maxInputSequenceLength != null -> maxInputSequenceLength
        else -> modelMax?.takeIf { it > 0 }
      }
    }

  /**
   * The effective vision token budget.
   *
   * Computed as min(visionTokenBudget, modelMaxVisionBudget) where modelMaxVisionBudget is read
   * from the underlying model's [ModelInfo].
   */
  val effectiveVisionTokenBudget: Int?
    get() {
      if (!hasReadModelLimits && isAvailable()) {
        readModelLimits()
      }
      if (!modelSupportsVision) {
        return null
      }
      val modelBudget = modelMaxVisionBudget
      return when {
        visionTokenBudget != null && modelBudget != null && modelBudget > 0 ->
          minOf(visionTokenBudget, modelBudget)
        visionTokenBudget != null -> visionTokenBudget
        else -> modelBudget?.takeIf { it > 0 }
      }
    }

  init {
    validatePreconditions()
    if (isAvailable()) {
      validateAgainstModelInfo()
    }
  }

  @VisibleForTesting
  fun setModelLimitsForTesting(
    contextTokens: Int,
    visionBudget: Int,
    supportsAudio: Boolean = false,
  ) {
    synchronized(lock) {
      hasReadModelLimits = true
      if (contextTokens > 0) {
        modelMaxContextTokens = contextTokens
      }
      if (visionBudget > 0) {
        modelMaxVisionBudget = visionBudget
        modelSupportsVision = true
      } else {
        modelSupportsVision = false
      }
      modelSupportsAudio = supportsAudio
    }
  }

  private fun validatePreconditions() {
    if (maxInputSequenceLength != null) {
      require(maxInputSequenceLength > 0) {
        "maxInputSequenceLength must be positive, got $maxInputSequenceLength"
      }
    }
    if (visionTokenBudget != null) {
      require(visionTokenBudget > 0) {
        "visionTokenBudget must be positive, got $visionTokenBudget"
      }
    }
  }

  override fun initialize() {
    ensureInitialized()
  }

  /**
   * Reads and caches the model limits (maxContextTokens, maxVisionTokenBudget) and the supported
   * input modalities from [ModelInfo] at [modelPath].
   */
  private fun readModelLimits() {
    synchronized(lock) {
      if (hasReadModelLimits) return
      if (!File(modelPath).exists()) return
      try {
        ModelInfo.from(modelPath).use { modelInfo ->
          val contextTokens = modelInfo.maxContextTokens()
          val visionBudget = modelInfo.maxVisionTokenBudget()
          if (contextTokens > 0) {
            modelMaxContextTokens = contextTokens
          }
          if (visionBudget > 0) {
            modelMaxVisionBudget = visionBudget
            modelSupportsVision = true
          } else {
            modelSupportsVision = false
          }
          // Read from the bundle rather than inferred from the configured accelerators: audio
          // stripped builds of an otherwise audio capable model ship to some hardware tiers.
          modelSupportsAudio = modelInfo.inputModalities().audio
        }
        // Latch only after a successful parse. Setting this before the read meant one transient
        // metadata failure disabled audio indexing and context clamping for the embedder's life.
        hasReadModelLimits = true
      } catch (e: Exception) {
        Log.w(TAG, "Failed to read model info for validation", e)
      }
    }
  }

  /**
   * Validates parameters and caches the model-supported limits from [ModelInfo].
   *
   * If [maxInputSequenceLength] exceeds the model's supported limit, or if the requested vision
   * token budget exceeds the model's vision budget, effective values are capped using minOf without
   * throwing an exception.
   */
  fun validateAgainstModelInfo() {
    validatePreconditions()
    if (isAvailable()) {
      readModelLimits()
    }

    val modelContext = modelMaxContextTokens
    if (
      modelContext != null &&
        modelContext > 0 &&
        maxInputSequenceLength != null &&
        maxInputSequenceLength > modelContext
    ) {
      Log.i(
        TAG,
        "maxInputSequenceLength ($maxInputSequenceLength) exceeds model supported limit " +
          "($modelContext); capping to $modelContext",
      )
    }

    val modelVision = modelMaxVisionBudget
    if (
      modelVision != null &&
        modelVision > 0 &&
        visionTokenBudget != null &&
        visionTokenBudget > modelVision
    ) {
      Log.i(
        TAG,
        "visionTokenBudget ($visionTokenBudget) exceeds model supported limit " +
          "($modelVision); capping to $modelVision",
      )
    }
  }

  private fun createDelegate(accelerator: Accelerator): Delegate {
    return when (accelerator) {
      Accelerator.NPU,
      Accelerator.TPU -> Delegate.NPU
      Accelerator.GPU -> Delegate.GPU
      Accelerator.CPU -> Delegate.CPU
    }
  }

  private fun ensureInitialized() {
    if (isClosed) return
    if (universalEmbedder == null && isAvailable()) {
      synchronized(lock) {
        if (!isClosed && universalEmbedder == null) {
          initializeEngine()
        }
      }
    }
  }

  private fun createBaseOptions(delegate: Delegate): BaseOptions {
    val builder = BaseOptions.builder().setModelAssetPath(modelPath).setDelegate(delegate)
    if (delegate == Delegate.NPU) {
      val nativeLibDir = context?.applicationInfo?.nativeLibraryDir ?: ""
      builder.setDelegateOptions(
        NpuOptions.builder()
          .setDispatchLibraryDirectory(nativeLibDir)
          .setCompilerPluginLibraryDirectory(nativeLibDir)
          .build()
      )
    }
    return builder.build()
  }

  @VisibleForTesting
  fun createUniversalEmbedderOptions(delegate: Delegate): UniversalEmbedderOptions {
    val baseOptions = createBaseOptions(delegate)
    val optionsBuilder =
      UniversalEmbedderOptions.builder().setBaseOptions(baseOptions).setL2Normalize(true)
    val effectiveSeqLength = effectiveMaxInputSequenceLength
    if (effectiveSeqLength != null && effectiveSeqLength > 0) {
      optionsBuilder.setMaxInputLength(effectiveSeqLength)
    }
    val effectiveBudget = effectiveVisionTokenBudget
    if (effectiveBudget != null && effectiveBudget > 0) {
      optionsBuilder.setVisionTokensPerImage(effectiveBudget)
    }

    when (delegate) {
      Delegate.NPU -> {
        val effectiveVisionDelegate = visionAccelerator?.let { createDelegate(it) } ?: Delegate.NPU
        optionsBuilder.setTextDelegate(Delegate.NPU)
        optionsBuilder.setVisionDelegate(effectiveVisionDelegate)
        // Force the audio encoder to run on CPU for performance and accuracy purposes for now,
        // ignoring the audioAccelerator setting in the allowlist.
        optionsBuilder.setAudioDelegate(Delegate.CPU)
      }
      Delegate.CPU -> {
        optionsBuilder.setTextDelegate(Delegate.CPU)
        optionsBuilder.setVisionDelegate(Delegate.CPU)
        optionsBuilder.setAudioDelegate(Delegate.CPU)
      }
      else -> {
        // textDelegate is intentionally omitted: when not explicitly set, UniversalEmbedder
        // defaults to baseOptions.delegate (e.g. GPU).
        visionAccelerator?.let { optionsBuilder.setVisionDelegate(createDelegate(it)) }
        // Force the audio encoder to run on CPU for performance and accuracy purposes for now,
        // ignoring the audioAccelerator setting in the allowlist.
        optionsBuilder.setAudioDelegate(Delegate.CPU)
      }
    }

    return optionsBuilder.build()
  }

  /**
   * Returns a [Context] wrapper that overrides [Context.getCacheDir] to isolate LiteRT-LM's model
   * cache directory per signature configuration (vision token budget and max sequence length).
   *
   * This prevents different features from colliding on the same compiled GPU program and weight
   * cache files in the default cache directory.
   */
  @VisibleForTesting
  fun getIsolatedContext(): Context? {
    val ctx = context ?: return null
    val effectiveVisionTokens = effectiveVisionTokenBudget ?: 0
    val effectiveMaxInputLength = effectiveMaxInputSequenceLength ?: 0
    return object : ContextWrapper(ctx) {
      override fun getCacheDir(): File {
        val baseCacheDir = super.getCacheDir() ?: File(ctx.filesDir, "cache")
        val isolatedCacheDir =
          File(baseCacheDir, "cache_v${effectiveVisionTokens}_t${effectiveMaxInputLength}")
        if (!isolatedCacheDir.exists()) {
          isolatedCacheDir.mkdirs()
        }
        return isolatedCacheDir
      }
    }
  }

  private fun initializeEngine() {
    val ctx = getIsolatedContext() ?: return
    val delegate = createDelegate(accelerator)
    try {
      Log.d(TAG, "[UniversalOnDeviceEmbedder] Initializing UniversalEmbedder on $delegate...")
      val startedAt = System.nanoTime()
      val options = createUniversalEmbedderOptions(delegate)
      universalEmbedder = UniversalEmbedder.createFromOptions(ctx, options)
      isCpuFallback = (delegate == Delegate.CPU)
      Log.i(
        TAG,
        "[UniversalOnDeviceEmbedder] Initialized UniversalEmbedder on $delegate in " +
          "${(System.nanoTime() - startedAt) / 1_000_000} ms",
      )
    } catch (e: Throwable) {
      if (delegate == Delegate.CPU) {
        Log.e(
          TAG,
          "[UniversalOnDeviceEmbedder] CPU initialization failed; UniversalEmbedder unavailable",
          e,
        )
        universalEmbedder = null
        throw e
      }
      Log.w(
        TAG,
        "[UniversalOnDeviceEmbedder] $delegate initialization failed; falling back to CPU",
        e,
      )
      fallbackToCpu()
    }
  }

  private fun fallbackToCpu() {
    val ctx = getIsolatedContext() ?: return
    try {
      val startedAt = System.nanoTime()
      val options = createUniversalEmbedderOptions(Delegate.CPU)
      universalEmbedder = UniversalEmbedder.createFromOptions(ctx, options)
      isCpuFallback = true
      Log.i(
        TAG,
        "[UniversalOnDeviceEmbedder] Successfully recovered on CPU in " +
          "${(System.nanoTime() - startedAt) / 1_000_000} ms",
      )
    } catch (cpuException: Throwable) {
      Log.e(
        TAG,
        "[UniversalOnDeviceEmbedder] CPU fallback failed; UniversalEmbedder unavailable",
        cpuException,
      )
      universalEmbedder = null
      throw cpuException
    }
  }

  /**
   * Whether [error] (or a cause) says the content itself was rejected.
   *
   * These failures are deterministic: the retry would tokenize the same text against the same
   * signature and fail again, only after paying for a CPU engine rebuild.
   */
  private fun isInputValidationFailure(error: Throwable): Boolean =
    errorChainMessages(error).any { message -> INPUT_VALIDATION_MARKERS.any { it in message } }

  /** Whether [error] (or a cause) points at the engine or the selected delegate. */
  private fun isAcceleratorFailure(error: Throwable): Boolean {
    var current: Throwable? = error
    while (current != null) {
      if (current is UnsatisfiedLinkError || current is NoClassDefFoundError) return true
      current = current.cause
    }
    return errorChainMessages(error).any { message ->
      ACCELERATOR_FAILURE_MARKERS.any { it in message }
    }
  }

  private fun errorChainMessages(error: Throwable): List<String> {
    val messages = mutableListOf<String>()
    var current: Throwable? = error
    while (current != null) {
      current.message?.lowercase()?.let { if (it.isNotBlank()) messages += it }
      current = current.cause
    }
    return messages
  }

  /**
   * Rebuilds the engine on CPU after an accelerator failure.
   *
   * @return true when a new CPU engine is ready, so the caller may retry the same input.
   */
  private fun recoverFromInferenceFailure(error: Throwable): Boolean {
    if (isInputValidationFailure(error)) {
      Log.w(
        TAG,
        "[UniversalOnDeviceEmbedder] Model rejected the input; a CPU retry would fail the same way",
      )
      return false
    }
    if (!isAcceleratorFailure(error)) {
      Log.w(
        TAG,
        "[UniversalOnDeviceEmbedder] Inference failed for a non-delegate reason; keeping the engine",
      )
      return false
    }
    synchronized(lock) {
      if (isCpuFallback) {
        Log.e(
          TAG,
          "[UniversalOnDeviceEmbedder] Inference failed on CPU fallback; cannot recover further",
        )
        return false
      }
      Log.w(
        TAG,
        "[UniversalOnDeviceEmbedder] Inference failed on $accelerator; attempting recovery with CPU",
      )
      try {
        universalEmbedder?.close()
      } catch (closeEx: Throwable) {
        Log.w(TAG, "Error closing failing embedder: ${closeEx.message}")
      }
      universalEmbedder = null
      return try {
        fallbackToCpu()
        universalEmbedder != null
      } catch (e: Throwable) {
        // Already logged in fallbackToCpu.
        false
      }
    }
  }

  override fun isAvailable(): Boolean = File(modelPath).exists()

  override fun supportsAudio(): Boolean {
    if (!hasReadModelLimits && isAvailable()) {
      readModelLimits()
    }
    return modelSupportsAudio
  }

  override fun generateImageEmbedding(imageData: ByteArray): FloatArray? {
    return generateImagesEmbedding(listOf(imageData))
  }

  /** Generates a vector embedding for the given list of images using UniversalEmbedder. */
  override fun generateImagesEmbedding(imageDataList: List<ByteArray>): FloatArray? {
    if (isClosed || imageDataList.isEmpty() || !isAvailable()) return null
    val chunks = imageDataList.chunked(imagesPerEmbeddingCall())
    if (chunks.size == 1) {
      return embedPartsHalvingOnReject(chunks.single().map { EmbedPart.Image(it) }, "vision")
    }
    // A vision part costs up to `visionTokenBudget` tokens and the model signature caps the whole
    // input sequence length, so a clip with many keyframes cannot be embedded in a single call -
    // the engine rejects it as "Input sequence length ... exceeds maximum supported signature
    // length". Embed the frames in budget-sized chunks instead and merge the chunk embeddings,
    // weighting each chunk by its frame count so every keyframe keeps its share of the vector.
    val chunkEmbeddings = mutableListOf<Pair<FloatArray, Int>>()
    for (chunk in chunks) {
      val embedding =
        embedPartsHalvingOnReject(chunk.map { EmbedPart.Image(it) }, "vision") ?: return null
      chunkEmbeddings.add(embedding to chunk.size)
    }
    return mergeEmbeddings(chunkEmbeddings)
  }

  /**
   * The largest number of images one embedding call may contain: as many as fit in the effective
   * input sequence length when every image spends its full vision token budget.
   */
  private fun imagesPerEmbeddingCall(): Int {
    val sequenceLength = effectiveMaxInputSequenceLength ?: DEFAULT_MAX_SEQUENCE_TOKENS
    val visionBudget = effectiveVisionTokenBudget ?: DEFAULT_VISION_TOKEN_BUDGET_TOKENS
    return maxOf(1, (sequenceLength - SEQUENCE_OVERHEAD_TOKENS) / maxOf(1, visionBudget))
  }

  /** Merges per-chunk embeddings into one vector, weighting each chunk by its image count. */
  private fun mergeEmbeddings(weighted: List<Pair<FloatArray, Int>>): FloatArray? {
    if (weighted.isEmpty()) return null
    val dimensions = weighted.minOf { it.first.size }
    if (dimensions == 0) return null
    val merged = FloatArray(dimensions)
    var totalWeight = 0f
    for ((embedding, weight) in weighted) {
      for (i in 0 until dimensions) {
        merged[i] += embedding[i] * weight
      }
      totalWeight += weight
    }
    for (i in merged.indices) {
      merged[i] /= totalWeight
    }
    return merged
  }

  /**
   * Generates a single vector embedding for [parts] in the order they are listed.
   *
   * The engine inserts the `<SOI>`/`<EOI>` and `<SOA>`/`<EOA>` markers around each part itself, so
   * the caller only has to supply the parts in the order the model should see them.
   *
   * Part lists whose estimated token cost exceeds the input sequence length are embedded in
   * budget-sized chunks and merged, weighting each chunk by the estimated token cost of its parts
   * so longer audio keeps its share of the vector. Text parts are split to the script-aware token
   * budget (and [MAX_TEXT_PART_CHARS]) before chunking, so a single dense document page cannot
   * overflow the window on its own.
   *
   * Individual chunks that fail are dropped as long as at least one chunk succeeds, so one bad
   * window cannot take down a whole record that has plenty of good ones. An input the model still
   * rejects as over-length is halved and merged, so a bad length estimate costs extra calls
   * instead of the item.
   */
  override fun generateMultimodalEmbedding(parts: List<EmbedPart>): FloatArray? {
    if (isClosed || parts.isEmpty() || !isAvailable()) return null
    val chunks = chunkPartsByTokenBudget(parts)
    if (chunks.size == 1) {
      // Use the chunk rather than the original parts: budgeting may have split a long text part.
      return embedPartsHalvingOnReject(chunks.single(), "multimodal")
    }
    val chunkEmbeddings = mutableListOf<Pair<FloatArray, Int>>()
    var failedChunks = 0
    for (chunk in chunks) {
      val embedding =
        try {
          embedPartsHalvingOnReject(chunk, "multimodal")
        } catch (e: Exception) {
          Log.w(TAG, "Multimodal chunk failed: ${e.message}")
          null
        }
      if (embedding == null) {
        failedChunks++
        continue
      }
      chunkEmbeddings.add(embedding to chunk.sumOf { estimatedTokensFor(it) })
    }
    if (failedChunks > 0) {
      Log.w(TAG, "Dropped $failedChunks of ${chunks.size} multimodal chunks")
    }
    return if (chunkEmbeddings.isEmpty()) null else mergeEmbeddings(chunkEmbeddings)
  }

  /**
   * Splits [parts] into runs whose estimated token cost fits inside the effective input sequence
   * length, keeping the parts' order.
   *
   * Costs are conservative estimates ([estimatedTokensFor]): an image spends its full vision token
   * budget, audio scales with its duration, and text with its length and script. Text parts longer
   * than the text budget are cut into pieces first, because a single long text part (a document
   * page, especially in CJK) can exceed the window on its own; every other part is indivisible and
   * still becomes its own chunk when oversized, preserving the old single call behavior for those
   * inputs.
   */
  private fun chunkPartsByTokenBudget(parts: List<EmbedPart>): List<List<EmbedPart>> {
    val sequenceLength = effectiveMaxInputSequenceLength ?: DEFAULT_MAX_SEQUENCE_TOKENS
    val budget = maxOf(1, sequenceLength - SEQUENCE_OVERHEAD_TOKENS)
    val textBudget = textTokenBudget()
    val chunks = mutableListOf<List<EmbedPart>>()
    var current = mutableListOf<EmbedPart>()
    var currentTokens = 0
    for (part in parts.flatMap { it.splitForBudget(textBudget) }) {
      val cost = estimatedTokensFor(part)
      if (current.isNotEmpty() && currentTokens + cost > budget) {
        chunks.add(current)
        current = mutableListOf()
        currentTokens = 0
      }
      current.add(part)
      currentTokens += cost
    }
    if (current.isNotEmpty()) {
      chunks.add(current)
    }
    return chunks
  }

  /** Tokens available to the characters of one text part, after its own markers. */
  private fun textTokenBudget(): Int {
    val sequenceLength = effectiveMaxInputSequenceLength ?: DEFAULT_MAX_SEQUENCE_TOKENS
    val budget = maxOf(1, sequenceLength - SEQUENCE_OVERHEAD_TOKENS)
    return maxOf(1, budget - TEXT_PART_OVERHEAD_TOKENS)
  }

  /**
   * Cuts a long text part into pieces that fit [maxTextTokens] and [MAX_TEXT_PART_CHARS]; other
   * parts are returned unchanged, since only text can be shortened without changing the modality
   * mix.
   */
  private fun EmbedPart.splitForBudget(maxTextTokens: Int): List<EmbedPart> {
    if (this !is EmbedPart.Text || text.isEmpty()) return listOf(this)
    val pieces = mutableListOf<EmbedPart>()
    val piece = StringBuilder()
    var pieceTokens = 0.0
    var index = 0
    while (index < text.length) {
      val codePoint = text.codePointAt(index)
      val width = Character.charCount(codePoint)
      val cost = tokensForCodePoint(codePoint)
      if (piece.isNotEmpty() &&
        (pieceTokens + cost > maxTextTokens || piece.length + width > MAX_TEXT_PART_CHARS)
      ) {
        pieces += EmbedPart.Text(piece.toString())
        piece.setLength(0)
        pieceTokens = 0.0
      }
      piece.appendRange(text, index, index + width)
      pieceTokens += cost
      index += width
    }
    if (piece.isNotEmpty()) {
      pieces += EmbedPart.Text(piece.toString())
    }
    return pieces.filter { it is EmbedPart.Text && it.text.isNotBlank() }
  }

  /** Conservative token estimate for a single part, used for chunk budgeting and merge weights. */
  private fun estimatedTokensFor(part: EmbedPart): Int =
    when (part) {
      is EmbedPart.Image -> effectiveVisionTokenBudget ?: DEFAULT_VISION_TOKEN_BUDGET_TOKENS
      is EmbedPart.Audio ->
        ceil(part.pcm.size.toDouble() / part.sampleRateHz * AUDIO_TOKENS_PER_SECOND).toInt() +
          AUDIO_PART_OVERHEAD_TOKENS
      is EmbedPart.Text -> ceil(estimateTextTokens(part.text)).toInt() + TEXT_PART_OVERHEAD_TOKENS
    }

  /**
   * Estimates text tokens from its script, not just its length.
   *
   * ASCII stays at [ASCII_CHARS_PER_TOKEN]; CJK and other non-Latin BMP scripts cost about one
   * token per character, and emoji cost more still. This keeps a page of dense non-English text
   * from being packed into a part that is over budget before it reaches the model.
   */
  private fun estimateTextTokens(text: String): Double {
    var tokens = 0.0
    var index = 0
    while (index < text.length) {
      val codePoint = text.codePointAt(index)
      tokens += tokensForCodePoint(codePoint)
      index += Character.charCount(codePoint)
    }
    return tokens
  }

  private fun tokensForCodePoint(codePoint: Int): Double =
    when {
      codePoint < 0x80 -> 1.0 / ASCII_CHARS_PER_TOKEN
      codePoint < 0x10000 -> WIDE_CHAR_TOKENS
      else -> ASTRAL_CHAR_TOKENS
    }

  /**
   * Converts a part to the type [UniversalEmbedder.embedContent] maps to the matching modality.
   *
   * Audio must be handed over as an [AudioData]: the embedder interprets a raw `ByteArray` as an
   * image regardless of what it actually holds.
   */
  @VisibleForTesting
  internal fun EmbedPart.toEmbedderContent(): Any =
    when (this) {
      is EmbedPart.Text -> text
      is EmbedPart.Image -> imageData
      is EmbedPart.Audio -> toAudioData()
    }

  /**
   * Runs [UniversalEmbedder.embedContent] over [content], retrying once on CPU if the configured
   * accelerator fails. [modality] only labels the logs.
   */
  private fun embedContentWithRecovery(content: List<Any>, modality: String): FloatArray? {
    return synchronized(lock) {
      if (isClosed) return null
      ensureInitialized()
      val embedder = universalEmbedder ?: return null
      Log.d(
        TAG,
        "[UniversalOnDeviceEmbedder] Running $modality embedding inference on $modelPath...",
      )
      try {
        val result = embedder.embedContent(content)
        result.embeddings().firstOrNull()?.floatEmbedding()
      } catch (e: Throwable) {
        Log.e(
          TAG,
          "[UniversalOnDeviceEmbedder] $modality embedding inference failed; attempting recovery",
          e,
        )
        // A rejected input is deterministic, so the caller splits it instead of retrying the engine.
        if (isInputValidationFailure(e)) throw EmbeddingInputRejected(e)
        // Only retry when the engine was actually rebuilt. Retrying on the same delegate after an
        // input-validation failure just repeats the failure and hides the real reason.
        if (!recoverFromInferenceFailure(e)) return null
        val retryEmbedder = universalEmbedder ?: return null
        try {
          val retryResult = retryEmbedder.embedContent(content)
          retryResult.embeddings().firstOrNull()?.floatEmbedding()
        } catch (retryEx: Throwable) {
          Log.e(TAG, "[UniversalOnDeviceEmbedder] Recovery $modality inference failed", retryEx)
          null
        }
      }
    }
  }

  /**
   * Generates a vector embedding for a query or document [text].
   *
   * Budgeted pieces are embedded and merged; a piece the model rejects as over-length is halved
   * and embedded in parts rather than failing the whole item.
   */
  override fun generateTextEmbedding(text: String): FloatArray? {
    if (isClosed || text.isEmpty() || !isAvailable()) return null
    // A query or short document is one call. Longer text is cut on the same script-aware budget
    // as multimodal parts, then merged, so a CJK paragraph cannot overflow the signature window.
    val pieces =
      EmbedPart.Text(text).splitForBudget(textTokenBudget()).filterIsInstance<EmbedPart.Text>()
    if (pieces.size <= 1) {
      return embedTextHalvingOnReject(pieces.firstOrNull()?.text ?: text)
    }
    val chunkEmbeddings = mutableListOf<Pair<FloatArray, Int>>()
    var failedChunks = 0
    for (piece in pieces) {
      val embedding = embedTextHalvingOnReject(piece.text)
      if (embedding == null) {
        failedChunks++
        continue
      }
      chunkEmbeddings.add(embedding to estimatedTokensFor(piece))
    }
    if (failedChunks > 0) {
      Log.w(TAG, "Dropped $failedChunks of ${pieces.size} text chunks")
    }
    return if (chunkEmbeddings.isEmpty()) null else mergeEmbeddings(chunkEmbeddings)
  }

  /** Runs [UniversalEmbedder.embedText] with the same delegate-fallback policy as the other modes. */
  private fun embedTextWithRecovery(text: String): FloatArray? {
    return synchronized(lock) {
      if (isClosed) return null
      ensureInitialized()
      val embedder = universalEmbedder ?: return null
      Log.d(TAG, "[UniversalOnDeviceEmbedder] Running text embedding inference on $modelPath...")
      try {
        embedder.embedText(text).embeddings().firstOrNull()?.floatEmbedding()
      } catch (e: Throwable) {
        Log.e(TAG, "[UniversalOnDeviceEmbedder] Text embedding inference failed; attempting recovery", e)
        // A rejected input is deterministic, so the caller splits it instead of retrying the engine.
        if (isInputValidationFailure(e)) throw EmbeddingInputRejected(e)
        if (!recoverFromInferenceFailure(e)) return null
        val retryEmbedder = universalEmbedder ?: return null
        try {
          retryEmbedder.embedText(text).embeddings().firstOrNull()?.floatEmbedding()
        } catch (retryEx: Throwable) {
          Log.e(TAG, "[UniversalOnDeviceEmbedder] Recovery text inference failed", retryEx)
          null
        }
      }
    }
  }

  /**
   * Embeds [text], halving an input the model rejected as too long and merging the halves.
   *
   * [depth] bounds the recursion, and a half that fails for any other reason still leaves the
   * other half's vector usable instead of failing the whole item.
   */
  private fun embedTextHalvingOnReject(text: String, depth: Int = 0): FloatArray? {
    val embedding =
      try {
        embedTextWithRecovery(text)
      } catch (e: EmbeddingInputRejected) {
        if (depth >= MAX_EMBED_SPLIT_DEPTH) return null
        val middle = codePointSafeSplitIndex(text) ?: return null
        val halves = listOf(text.substring(0, middle), text.substring(middle))
        val weighted = mutableListOf<Pair<FloatArray, Int>>()
        for (half in halves) {
          val halfEmbedding = embedTextHalvingOnReject(half, depth + 1) ?: continue
          val weight = ceil(estimateTextTokens(half)).toInt() + TEXT_PART_OVERHEAD_TOKENS
          weighted.add(halfEmbedding to weight)
        }
        return mergeEmbeddings(weighted)
      }
    return embedding
  }

  /**
   * Embeds [parts], halving an input the model rejected as too long and merging the halves.
   *
   * A multi-part list is split by part count; a single oversized text part is split on its string.
   * Any other single part cannot be divided, so the input gives up instead of retrying forever.
   */
  private fun embedPartsHalvingOnReject(
    parts: List<EmbedPart>,
    modality: String,
    depth: Int = 0,
  ): FloatArray? {
    val embedding =
      try {
        embedContentWithRecovery(parts.map { it.toEmbedderContent() }, modality)
      } catch (e: EmbeddingInputRejected) {
        if (depth >= MAX_EMBED_SPLIT_DEPTH || parts.isEmpty()) return null
        val halves =
          if (parts.size > 1) {
            val middle = parts.size / 2
            listOf(parts.subList(0, middle).toList(), parts.subList(middle, parts.size).toList())
          } else {
            val part = parts.single()
            val text = (part as? EmbedPart.Text)?.text
            val middle = text?.let { codePointSafeSplitIndex(it) }
            if (text == null || middle == null) return null
            listOf(
              listOf(EmbedPart.Text(text.substring(0, middle))),
              listOf(EmbedPart.Text(text.substring(middle))),
            )
          }
        val weighted = mutableListOf<Pair<FloatArray, Int>>()
        for (half in halves) {
          val halfEmbedding = embedPartsHalvingOnReject(half, modality, depth + 1) ?: continue
          weighted.add(halfEmbedding to half.sumOf { estimatedTokensFor(it) })
        }
        return mergeEmbeddings(weighted)
      }
    return embedding
  }

  /**
   * A split index near the middle of [text] that never separates a surrogate pair, or null when
   * the string cannot be split without breaking one.
   */
  private fun codePointSafeSplitIndex(text: String): Int? {
    if (text.length < 2) return null
    var middle = text.length / 2
    if (Character.isLowSurrogate(text[middle]) && Character.isHighSurrogate(text[middle - 1])) {
      middle--
    }
    return middle.takeIf { it in 1 until text.length }
  }

  override fun close() {
    synchronized(lock) {
      isClosed = true
      try {
        universalEmbedder?.close()
      } catch (e: Throwable) {
        Log.w(TAG, "Error closing UniversalEmbedder: ${e.message}")
      }
      universalEmbedder = null
    }
  }
}

/** Converts an [EmbedPart.Audio] clip into a MediaPipe [AudioData] buffer. */
internal fun EmbedPart.Audio.toAudioData(): AudioData {
  val format =
    AudioData.AudioDataFormat.builder()
      .setNumOfChannels(1)
      .setSampleRate(sampleRateHz.toFloat())
      .build()
  // Sized to exactly the clip length: a larger ring buffer would rotate the samples and
  // pad the clip with leading silence.
  return AudioData.create(format, pcm.size).apply { load(pcm) }
}
