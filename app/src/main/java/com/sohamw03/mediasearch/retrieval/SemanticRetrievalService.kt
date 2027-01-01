package com.sohamw03.mediasearch.retrieval

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.net.toUri
import com.google.mediapipe.tasks.core.AudioPart
import com.google.mediapipe.tasks.core.ImagePart
import com.google.mediapipe.tasks.core.Part
import com.google.mediapipe.tasks.core.TextPart
import com.google.mediapipe.tasks.retrieval.components.SqliteVectorStore
import com.google.mediapipe.tasks.retrieval.components.VectorStore
import com.google.mediapipe.tasks.retrieval.model.RetrievalRecord
import com.sohamw03.mediasearch.data.recordBaseAssetId
import com.sohamw03.mediasearch.embedding.EmbedPart
import com.sohamw03.mediasearch.embedding.OnDeviceEmbedder
import com.sohamw03.mediasearch.embedding.toAudioData
import com.sohamw03.mediasearch.photolibrary.AudioWindow
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private const val TAG = "SemanticRetrievalService"

private fun EmbedPart.toTaskPart(defaultImageUri: Uri): Part =
  when (this) {
    is EmbedPart.Text -> TextPart(text)
    is EmbedPart.Image -> ImagePart(defaultImageUri, imageData)
    is EmbedPart.Audio -> AudioPart(toAudioData())
  }

/** Coarse media kind stored alongside each in-memory embedding for filtered search. */
enum class RetrievalKind {
  PHOTO,
  VIDEO,
  AUDIO,
  DOCUMENT,
  UNKNOWN,
}

data class SemanticRetrievalResult(
  val id: String,
  val embeddings: FloatArray,
  val metadata: Map<String, String>,
  val similarityScore: Float?,
)

/** In-memory [VectorStore] implementation for JVM / fallback environments. */
private class InMemoryVectorStore : VectorStore {
  private val records = ConcurrentHashMap<String, RetrievalRecord>()

  val allIds: Set<String>
    get() = records.keys

  override fun getAllRecordIds(): List<String> = records.keys.toList()

  override fun deleteAll() {
    records.clear()
  }

  override fun upsert(records: List<RetrievalRecord>) {
    for (record in records) {
      this.records[record.id] = record
    }
  }

  override fun delete(ids: List<String>) {
    for (id in ids) {
      records.remove(id)
    }
  }

  override fun delete(metadataFilter: Map<String, String>) {
    if (metadataFilter.isEmpty()) return
    val idsToDelete = records.values.filter { matchesFilter(it, metadataFilter) }.map { it.id }
    delete(idsToDelete)
  }

  override fun search(queryEmbedding: FloatArray, topK: Int): List<RetrievalRecord> {
    return search(queryEmbedding, topK, metadataFilter = emptyMap())
  }

  override fun search(
    queryEmbedding: FloatArray,
    topK: Int,
    metadataFilter: Map<String, String>,
  ): List<RetrievalRecord> {
    return records.values
      .filter { record -> matchesFilter(record, metadataFilter) }
      .mapNotNull { record ->
        val emb = record.embeddings
        if (emb.isEmpty()) return@mapNotNull null
        val score = cosineSimilarity(queryEmbedding, emb)
        record to score
      }
      .sortedByDescending { it.second }
      .take(topK)
      .map { it.first }
  }

  override fun get(ids: List<String>): List<RetrievalRecord> {
    return ids.mapNotNull { records[it] }
  }

  override fun close() {
    // Shared across services for the same databaseName; records are cleared only by deleteAll().
  }

  /** Returns whether [record]'s metadata contains every entry in [filter]. */
  private fun matchesFilter(record: RetrievalRecord, filter: Map<String, String>): Boolean {
    if (filter.isEmpty()) return true
    val metadata = record.metadata ?: return false
    return filter.all { (key, value) -> metadata[key] == value }
  }

  private fun cosineSimilarity(v1: FloatArray, v2: FloatArray): Float {
    if (v1.size != v2.size || v1.isEmpty()) return 0f
    var dot = 0f
    var norm1 = 0f
    var norm2 = 0f
    for (i in v1.indices) {
      dot += v1[i] * v2[i]
      norm1 += v1[i] * v1[i]
      norm2 += v2[i] * v2[i]
    }
    val denom = Math.sqrt(norm1.toDouble()) * Math.sqrt(norm2.toDouble())
    return if (denom > 0) (dot / denom).toFloat() else 0f
  }
}

/**
 * Service providing vector storage and embedding retrieval over an [OnDeviceEmbedder].
 *
 * Records are embedded and written straight to the [VectorStore]; there is no second chunking or
 * child-record layer between the caller and the store.
 */
open class SemanticRetrievalService(
  val databaseName: String = DEFAULT_DATABASE_NAME,
  private val context: Context? = null,
  private val customEmbedder: OnDeviceEmbedder? = null,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val customVectorStore: VectorStore? = null,
  val expectedDimension: Int = ModelProvider.EMBEDDING_DIMENSION,
) : AutoCloseable {
  companion object {
    const val DEFAULT_DATABASE_NAME = "media_search.db"

    /**
     * Deletion batch size: stays far below SQLite's bound-parameter limits even for very large
     * removals (a whole excluded folder, or a full index wipe).
     */
    private const val STORE_DELETE_BATCH_SIZE = 500

    /** Batch size for key-value reads when loading the in-memory embedding index. */
    private const val MEMORY_INDEX_FETCH_BATCH_SIZE = 900

    /** Recent text queries are reused; a backspace-and-retype otherwise re-runs the model. */
    private const val QUERY_EMBEDDING_CACHE_SIZE = 32

    /**
     * Upper bound on in-memory records (~150 MiB of 768-d float vectors) so an unusually huge
     * imported database cannot exhaust the JVM heap.
     */
    private const val MAX_MEMORY_INDEX_RECORDS = 50_000
    private val inMemoryVectorStores = ConcurrentHashMap<String, InMemoryVectorStore>()

    /**
     * Column names used in MediaPipe's `SqliteVectorStore` (`rag_vector_store` table).
     *
     * Since MediaPipe's `SqliteMemoryStore::ToMemoryRecord` merges both SQLite column values and
     * parsed JSON user metadata into a single `Metadata` proto before
     * `SqliteVectorStore.toMetadataMap` builds an `ImmutableMap`, user metadata keys matching any
     * of these column names cause an `IllegalArgumentException: Multiple entries with same key`
     * crash unless escaped in the stored JSON.
     */
    val SQLITE_RESERVED_METADATA_KEYS =
      setOf(
        "ROWID",
        "text",
        "embeddings",
        "record_id",
        "content_type",
        "parent_id",
        "parent_text",
        "child_ids",
        "metadata",
      )

    const val USER_METADATA_KEY_PREFIX = "_user_"

    fun encodeMetadataForStore(metadata: Map<String, String>): Map<String, String> =
      metadata.mapKeys { (key, _) ->
        if (key in SQLITE_RESERVED_METADATA_KEYS || key.startsWith(USER_METADATA_KEY_PREFIX)) {
          "$USER_METADATA_KEY_PREFIX$key"
        } else {
          key
        }
      }

    fun decodeMetadataFromStore(metadata: Map<String, String>): Map<String, String> = buildMap {
      for ((key, value) in metadata) {
        if (
          !key.startsWith(USER_METADATA_KEY_PREFIX) && "$USER_METADATA_KEY_PREFIX$key" !in metadata
        ) {
          put(key, value)
        }
      }
      for ((key, value) in metadata) {
        if (key.startsWith(USER_METADATA_KEY_PREFIX)) {
          put(key.removePrefix(USER_METADATA_KEY_PREFIX), value)
        }
      }
    }

    fun cosineSimilarity(v1: FloatArray, v2: FloatArray): Float {
      if (v1.size != v2.size || v1.isEmpty()) return 0f
      var dot = 0f
      var norm1 = 0f
      var norm2 = 0f
      for (i in v1.indices) {
        dot += v1[i] * v2[i]
        norm1 += v1[i] * v1[i]
        norm2 += v2[i] * v2[i]
      }
      val denom = Math.sqrt(norm1.toDouble()) * Math.sqrt(norm2.toDouble())
      return if (denom > 0) (dot / denom).toFloat() else 0f
    }

    /** Only safe to call when [SqliteVectorStore] is closed (e.g. inside `withExclusiveRawSqlite`). */
    fun findIncompleteRecordAssetIdsClosed(dbFile: File): Set<String> {
      if (!dbFile.exists()) return emptySet()
      val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
      try {
        val present = HashSet<String>()
        val parents = ArrayList<Pair<String, String>>()
        db.rawQuery("SELECT record_id, child_ids FROM rag_vector_store", null).use { cursor ->
          val idCol = cursor.getColumnIndex("record_id")
          val childCol = cursor.getColumnIndex("child_ids")
          while (cursor.moveToNext()) {
            val id = if (idCol >= 0) cursor.getString(idCol) else null
            if (id.isNullOrBlank()) continue
            present += id
            val children = if (childCol >= 0) cursor.getString(childCol) else null
            if (!children.isNullOrBlank()) parents += id to children
          }
        }
        val incomplete = HashSet<String>()
        for ((id, children) in parents) {
          val array = runCatching { JSONArray(children) }.getOrNull() ?: continue
          for (index in 0 until array.length()) {
            val child = runCatching { array.getString(index) }.getOrNull() ?: continue
            if (child !in present) {
              incomplete += recordBaseAssetId(id)
              break
            }
          }
        }
        return incomplete
      } finally {
        db.close()
      }
    }
  }

  private val onDeviceEmbedder: OnDeviceEmbedder? = customEmbedder

  private val vectorStore: VectorStore by lazy {
    customVectorStore
      ?: run {
        context?.let {
          try {
            SqliteVectorStore(it, databaseName, ModelProvider.EMBEDDING_DIMENSION)
          } catch (t: Throwable) {
            Log.w(
              TAG,
              "SqliteVectorStore initialization failed; falling back to InMemoryVectorStore: ${t.message}",
            )
            inMemoryVectorStores.computeIfAbsent(databaseName) { InMemoryVectorStore() }
          }
        } ?: inMemoryVectorStores.computeIfAbsent(databaseName) { InMemoryVectorStore() }
      }
  }

  /**
   * True when the on-disk vector store could not be opened and this service fell back to the
   * process-local [InMemoryVectorStore]: searches still work, but the index is lost on restart.
   */
  val isUsingInMemoryStore: Boolean
    get() = vectorStore is InMemoryVectorStore

  /** Raw record IDs; audio keeps one per window rather than one per asset. */
  private val _indexedIds = MutableStateFlow<Set<String>>(emptySet())
  val indexedIds: StateFlow<Set<String>> = _indexedIds.asStateFlow()
  private val indexedIdsVersion = AtomicLong(0L)

  /** Recent query embeddings, in access order. The arrays stay read-only after creation. */
  private val textEmbeddingCache =
    LinkedHashMap<String, FloatArray>(QUERY_EMBEDDING_CACHE_SIZE, 0.75f, true)
  private val textEmbeddingCacheLock = Any()

  /** Guards the one-time load performed by [ensureIndexLoaded]. */
  private val loadMutex = Mutex()
  private val storeLock = Any()
  @Volatile private var indexLoaded = false
  @Volatile private var isClosed = false
  private val _isIndexLoaded = MutableStateFlow(false)
  val isIndexLoaded: StateFlow<Boolean> = _isIndexLoaded.asStateFlow()

  private val _isIndexCorrupt = MutableStateFlow(false)
  val isIndexCorrupt: StateFlow<Boolean> = _isIndexCorrupt.asStateFlow()

  private val _isMemoryIndexCapped = MutableStateFlow(false)
  val isMemoryIndexCapped: StateFlow<Boolean> = _isMemoryIndexCapped.asStateFlow()

  /**
   * Initializes the on-device embedder.
   *
   * @param onError invoked synchronously on the calling thread if initialization fails. When null,
   *   the failure is surfaced as a Toast instead. Anything thrown by [onError] propagates to the
   *   caller.
   */
  fun initializeEmbedder(onError: ((Throwable) -> Unit)? = null) {
    try {
      onDeviceEmbedder?.initialize()
    } catch (t: Throwable) {
      Log.e(TAG, "Failed to initialize on-device embedder", t)
      if (onError != null) {
        onError(t)
        return
      }
      context?.let { ctx ->
        Handler(Looper.getMainLooper()).post {
          Toast.makeText(
              ctx,
              "Failed to initialize on-device embedder: ${t.message}",
              Toast.LENGTH_SHORT,
            )
            .show()
        }
      }
    }
  }

  /**
   * Reads the indexed record IDs from the vector store, replacing [indexedIds].
   *
   * Safe to call repeatedly: callers use it to pick up rows written by another component (such as
   * the indexing worker). Use the automatic load on first access when you only need the IDs to be
   * present.
   */
  suspend fun loadFromDatabase() {
    withContext(ioDispatcher) { loadIndexedIdsBlocking(replaceExisting = true) }
  }

  /**
   * Loads the indexed IDs once, if they have not been loaded yet.
   *
   * Every suspend entry point that consults [indexedIds] funnels through here, so callers observe a
   * populated set without the service having to touch the database from its constructor. The lock
   * keeps concurrent first calls from each running their own query.
   */
  private suspend fun ensureIndexLoaded() {
    if (indexLoaded) return
    loadMutex.withLock {
      if (indexLoaded) return
      withContext(ioDispatcher) { loadIndexedIdsBlocking() }
    }
  }

  /** Body of [loadFromDatabase]. Performs blocking disk I/O; call only from [ioDispatcher]. */
  private fun loadIndexedIdsBlocking(replaceExisting: Boolean = false) {
    if (isClosed) return
    try {
      val ids =
        synchronized(storeLock) {
          if (isClosed) return
          vectorStore.getAllRecordIds().toSet()
        }
      if (replaceExisting) {
        _indexedIds.value = ids
      } else {
        _indexedIds.update { it + ids }
      }
      indexedIdsVersion.incrementAndGet()
      indexLoaded = true
      _isIndexLoaded.value = true
      _isIndexCorrupt.value = false
      runCatching { Log.d(TAG, "Loaded ${ids.size} vector record(s) from database: $databaseName") }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (isBenignUninitializedError(e)) {
        runCatching { Log.d(TAG, "Table or database not initialized yet in $databaseName: ${e.message}") }
      } else {
        runCatching { Log.e(TAG, "Failed to read vector index IDs in $databaseName", e) }
        _isIndexCorrupt.value = true
      }
    }
  }

  private fun isBenignUninitializedError(error: Throwable): Boolean {
    val msg = error.message?.lowercase().orEmpty()
    if ("no such table" in msg) return true
    if (context != null && !isUsingInMemoryStore) {
      val dbFile = activeDatabaseFile()
      if (!dbFile.exists() || dbFile.length() == 0L) return true
    }
    return false
  }

  private fun isCorruptionError(error: Throwable): Boolean {
    var current: Throwable? = error
    while (current != null) {
      if (current is SQLiteDatabaseCorruptException) return true
      val msg = current.message?.lowercase().orEmpty()
      if (
        "corrupt" in msg ||
          "malformed" in msg ||
          "not a database" in msg ||
          "disk image is malformed" in msg
      ) {
        return true
      }
      current = current.cause
    }
    return false
  }

  fun addIndexedIds(ids: Collection<String>) {
    if (ids.isEmpty()) return
    val idSet = ids.toSet()
    val reindexed = idSet intersect _indexedIds.value
    if (reindexed.isNotEmpty()) {
      pendingMemoryEvictions.addAll(reindexed)
    }
    _indexedIds.update { it + idSet }
    indexedIdsVersion.incrementAndGet()
  }

  /** Raw record IDs as stored, including window/keyframe rows. */
  suspend fun fetchRecordIdentifiers(): Set<String> {
    ensureIndexLoaded()
    return withContext(ioDispatcher) { _indexedIds.value }
  }

  suspend fun fetchRecord(id: String): SemanticRetrievalResult? {
    if (isClosed) return null
    ensureIndexLoaded()
    return withContext(ioDispatcher) {
      if (isClosed) return@withContext null
      val firstWindowId = audioWindowRecordId(id, 0)
      val recordId =
        when {
          id in _indexedIds.value -> id
          firstWindowId in _indexedIds.value -> firstWindowId
          else -> _indexedIds.value.firstOrNull { recordBaseAssetId(it) == id }
        } ?: return@withContext null
      val record =
        synchronized(storeLock) {
          if (isClosed) return@withContext null
          vectorStore.get(listOf(recordId)).firstOrNull()
        } ?: return@withContext null
      SemanticRetrievalResult(
        id = id,
        embeddings = record.embeddings,
        metadata = decodeMetadataFromStore(record.metadata.orEmpty()),
        similarityScore = null,
      )
    }
  }

  private fun withFingerprint(
    metadata: Map<String, String>,
    fingerprint: String?,
  ): Map<String, String> =
    if (fingerprint.isNullOrBlank()) metadata else metadata + ("fingerprint" to fingerprint)

  suspend fun addRecord(
    id: String,
    imageData: ByteArray,
    metadata: Map<String, String> = emptyMap(),
    fingerprint: String? = null,
    replaceExisting: Boolean = false,
  ): Unit = addRecord(id, listOf(imageData), metadata, fingerprint, replaceExisting)

  suspend fun addRecord(
    id: String,
    imageDataList: List<ByteArray>,
    metadata: Map<String, String> = emptyMap(),
    fingerprint: String? = null,
    replaceExisting: Boolean = false,
  ) {
    if (isClosed) return
    ensureIndexLoaded()
    withContext(ioDispatcher) {
      if (isClosed || imageDataList.isEmpty()) return@withContext
      val taskParts: List<Part> = imageDataList.map { ImagePart(id.toUri(), it) }
      val effectiveMetadata = withFingerprint(metadata, fingerprint)
      insertTaskParts(
        id = id,
        taskParts = taskParts,
        metadata = effectiveMetadata,
        replaceExisting = replaceExisting,
      ) {
        generateEmbeddingForImages(imageDataList)
      }
      forgetMemoryRecords(setOf(id))
      markIndexed(id)
    }
  }

  suspend fun addMultimodalRecord(
    id: String,
    parts: List<EmbedPart>,
    metadata: Map<String, String> = emptyMap(),
    fingerprint: String? = null,
    replaceExisting: Boolean = false,
  ) {
    if (isClosed) return
    ensureIndexLoaded()
    withContext(ioDispatcher) {
      if (isClosed || parts.isEmpty()) return@withContext
      val taskParts: List<Part> = parts.map { it.toTaskPart(id.toUri()) }
      val effectiveMetadata = withFingerprint(metadata, fingerprint)
      insertTaskParts(
        id = id,
        taskParts = taskParts,
        metadata = effectiveMetadata,
        replaceExisting = replaceExisting,
      ) {
        generateEmbeddingForParts(parts)
      }
      forgetMemoryRecords(setOf(id))
      markIndexed(id)
    }
  }

  suspend fun addAudioWindowRecords(
    assetId: String,
    windows: List<AudioWindow>,
    metadata: Map<String, String> = emptyMap(),
    fingerprint: String? = null,
    replaceExisting: Boolean = false,
  ): List<String> {
    if (windows.isEmpty() || isClosed) return emptyList()
    ensureIndexLoaded()
    return withContext(ioDispatcher) {
      if (isClosed) return@withContext emptyList()
      val ids = List(windows.size) { audioWindowRecordId(assetId, it) }
      val encodedMetadata = encodeMetadataForStore(withFingerprint(metadata, fingerprint))
      val records = ArrayList<RetrievalRecord>(windows.size)
      windows.forEachIndexed { index, window ->
        currentCoroutineContext().ensureActive()
        if (isClosed) return@withContext emptyList()
        val id = ids[index]
        val parts = listOf(EmbedPart.Audio(window.samples))
        val taskParts: List<Part> = parts.map { it.toTaskPart(id.toUri()) }
        val embedding = generateEmbeddingForParts(parts)
        require(embedding.size == expectedDimension) {
          "Embedding dimension ${embedding.size} does not match expected $expectedDimension"
        }
        records += RetrievalRecord(id, taskParts, embedding, encodedMetadata, null, null)
      }
      val staleIds =
        if (replaceExisting) {
          _indexedIds.value.filter { baseAssetIdOf(it) == baseAssetIdOf(assetId) }
        } else {
          emptyList()
        }
      synchronized(storeLock) {
        if (isClosed) return@withContext emptyList()
        if (staleIds.isNotEmpty()) {
          deleteIdsBlockingLocked(staleIds)
        }
        vectorStore.upsert(records)
      }
      val staleSet = staleIds.toSet()
      val idSet = ids.toSet()
      _indexedIds.update { (it - staleSet) + idSet }
      indexedIdsVersion.incrementAndGet()
      forgetMemoryRecords(staleSet + idSet, clearPersistentCache = replaceExisting)
      ids
    }
  }

  private suspend fun insertTaskParts(
    id: String,
    taskParts: List<Part>,
    metadata: Map<String, String>,
    replaceExisting: Boolean = false,
    computeEmbedding: () -> FloatArray,
  ) {
    val encodedMetadata = encodeMetadataForStore(metadata)
    val embedding = computeEmbedding()
    require(embedding.size == expectedDimension) {
      "Embedding dimension ${embedding.size} does not match expected $expectedDimension"
    }
    currentCoroutineContext().ensureActive()
    if (isClosed) return
    val record =
      RetrievalRecord(
        id,
        taskParts,
        embedding,
        encodedMetadata,
        /* parentId= */ null,
        /* childIds= */ null,
      )
    val staleIds =
      if (replaceExisting) {
        _indexedIds.value.filter { baseAssetIdOf(it) == baseAssetIdOf(id) }
      } else {
        emptyList()
      }
    synchronized(storeLock) {
      if (isClosed) return
      if (staleIds.isNotEmpty()) {
        deleteIdsBlockingLocked(staleIds)
      }
      vectorStore.upsert(listOf(record))
    }
    if (staleIds.isNotEmpty()) {
      val staleSet = staleIds.toSet()
      _indexedIds.update { it - staleSet }
      indexedIdsVersion.incrementAndGet()
      forgetMemoryRecords(staleSet, clearPersistentCache = true)
    }
  }

  private fun markIndexed(id: String) {
    _indexedIds.update { it + id }
    indexedIdsVersion.incrementAndGet()
  }

  private fun audioWindowRecordId(assetId: String, windowIndex: Int): String =
    "$assetId/$windowIndex"

  /**
   * Whether the configured embedder's model can consume audio input, or null when that cannot be
   * determined because no embedder is configured or its model is not on the device yet.
   */
  fun supportsAudioEmbedding(): Boolean? {
    val embedder = onDeviceEmbedder ?: return null
    if (!embedder.isAvailable()) return null
    return embedder.supportsAudio()
  }

  /** A copy of the rows that belonged to one asset before an edit re-index replaced them. */
  data class RecordSnapshot(val records: List<RetrievalRecord>)

  /**
   * Snapshots the current rows of [assetIds], grouped by base asset ID. The caller deletes them,
   * then restores only the snapshot of an item whose replacement embedding failed.
   */
  suspend fun snapshotRecordsForAssets(assetIds: Set<String>): Map<String, RecordSnapshot> {
    if (assetIds.isEmpty() || isClosed) return emptyMap()
    ensureIndexLoaded()
    return withContext(ioDispatcher) {
      if (isClosed) return@withContext emptyMap()
      val matches = _indexedIds.value.filter { baseAssetIdOf(it) in assetIds }
      val grouped = HashMap<String, MutableList<RetrievalRecord>>()
      for (batch in matches.chunked(MEMORY_INDEX_FETCH_BATCH_SIZE)) {
        val records =
          synchronized(storeLock) {
            if (isClosed) return@withContext emptyMap()
            vectorStore.get(batch)
          }
        for (record in records) {
          grouped.getOrPut(baseAssetIdOf(record.id)) { mutableListOf() }.add(record)
        }
      }
      grouped.mapValues { (_, records) -> RecordSnapshot(records) }
    }
  }

  /** Puts a snapshot back after a failed re-index so the previous embedding stays searchable. */
  suspend fun restoreRecords(snapshot: RecordSnapshot) {
    if (snapshot.records.isEmpty() || isClosed) return
    // Restoration must finish even when the worker is being cancelled, or the old vector is lost.
    withContext(ioDispatcher + NonCancellable) {
      if (isClosed) return@withContext
      for (batch in snapshot.records.chunked(STORE_DELETE_BATCH_SIZE)) {
        synchronized(storeLock) {
          if (isClosed) return@withContext
          vectorStore.upsert(batch)
        }
      }
      val ids = snapshot.records.map { it.id }.toSet()
      _indexedIds.update { it + ids }
      indexedIdsVersion.incrementAndGet()
      // Next query re-fetches these rows into the in-memory index; no need to copy embeddings here.
      forgetMemoryRecords(ids, clearPersistentCache = true)
    }
  }

  /**
   * Deletes a single record and any child rows derived from it (such as video keyframe parts), so
   * a removed asset cannot keep matching searches through a leftover row.
   */
  suspend fun deleteRecord(id: String) {
    deleteRecordsForAssets(setOf(id))
  }

  suspend fun deleteAllRecords() {
    if (isClosed) return
    ensureIndexLoaded()
    withContext(ioDispatcher) {
      if (isClosed) return@withContext
      val ids = _indexedIds.value.toList()
      if (ids.isNotEmpty()) {
        deleteIdsBlocking(ids)
      } else {
        inMemoryVectorStores[databaseName]?.deleteAll()
      }
      _indexedIds.value = emptySet()
      indexedIdsVersion.incrementAndGet()
    }
    // The in-memory copy is authoritative for search, so clearing the store alone would keep
    // matching the deleted rows until the process restarts.
    memoryIndexMutex.withLock {
      memoryRecordMap.clear()
      pendingMemoryEvictions.clear()
      memoryRecordsSnapshot = emptyList()
      memoryIndexReady = false
      memoryIndexVersion = -1L
      _isIndexCorrupt.value = false
      _isMemoryIndexCapped.value = false
      context?.let { MemoryIndexCache.clear(it) }
    }
  }

  suspend fun deleteRecordsForAssets(assetIds: Set<String>): Int {
    if (assetIds.isEmpty() || isClosed) return 0
    ensureIndexLoaded()
    return withContext(ioDispatcher) {
      if (isClosed) return@withContext 0
      val matches = _indexedIds.value.filter { baseAssetIdOf(it) in assetIds }
      if (matches.isEmpty()) return@withContext 0
      deleteIdsBlocking(matches)
      val matchSet = matches.toSet()
      _indexedIds.update { it - matchSet }
      indexedIdsVersion.incrementAndGet()
      forgetMemoryRecords(matchSet)
      matches.size
    }
  }

  /**
   * Moves every row of [assetIds] into [ParkedRecordStore] and returns how many rows were parked.
   *
   * Rows are copied verbatim with SQL, because a `RetrievalRecord` rebuilt from a sidecar loses its
   * content parts and the store rejects it. The copy is written before the ids are deleted from the
   * active store, so a crash in between leaves the searchable copy in place. Fingerprints and
   * document metadata are deliberately untouched: restore relies on them to skip re-embedding.
   */
  suspend fun parkRecordsForAssets(assetIds: Set<String>): Int {
    if (assetIds.isEmpty()) return 0
    ensureIndexLoaded()
    return withContext(ioDispatcher) {
      val appContext = checkNotNull(context) { "Parking records requires a database context" }
      val allRowIds =
        if (isUsingInMemoryStore) {
          emptyList()
        } else {
          ParkedRecordStore.activeRecordIdsFor(appContext, activeDatabaseFile(), assetIds)
        }
      if (!isUsingInMemoryStore && allRowIds.isEmpty()) return@withContext 0
      val topLevelIds = _indexedIds.value.filter { baseAssetIdOf(it) in assetIds }
      // With the in-memory fallback there is no file to copy from; dropping the rows matches the
      // delete path until the store can be opened again.
      val parked =
        if (isUsingInMemoryStore) {
          0
        } else {
          ParkedRecordStore.park(appContext, activeDatabaseFile(), allRowIds)
        }
      if (parked <= 0 && !isUsingInMemoryStore) return@withContext 0
      deleteIdsBlocking(topLevelIds)
      _indexedIds.update { it - topLevelIds.toSet() }
      indexedIdsVersion.incrementAndGet()
      forgetMemoryRecords(topLevelIds.toSet())
      parked
    }
  }

  /**
   * Copies parked rows for [assetIds] back into the active store before their folder is indexed
   * again, then counts them as indexed so the next query loads their embeddings. Returns how many
   * rows were restored.
   */
  suspend fun restoreParkedRecords(assetIds: Set<String>): Int {
    if (assetIds.isEmpty()) return 0
    ensureIndexLoaded()
    return withContext(ioDispatcher) {
      if (isUsingInMemoryStore) return@withContext 0
      val appContext = checkNotNull(context) { "Restoring records requires a database context" }
      val recordIds = ParkedRecordStore.recordIdsFor(appContext, assetIds)
      if (recordIds.isEmpty()) return@withContext 0
      val restored = ParkedRecordStore.restore(appContext, activeDatabaseFile(), recordIds)
      if (restored <= 0) {
        throw IllegalStateException(
          "Could not restore ${recordIds.size} parked record(s); " +
            "the folder embeddings were left parked"
        )
      }
      val topLevelIds =
        ParkedRecordStore.activeRecordIdsFor(
          appContext,
          activeDatabaseFile(),
          assetIds,
          topLevelOnly = true,
        )
      if (topLevelIds.isEmpty()) {
        throw IllegalStateException("Restored records have no top-level index entry")
      }
      addIndexedIds(topLevelIds)
      restored
    }
  }

  suspend fun fetchRecordMetadata(recordIds: Collection<String>): Map<String, Map<String, String>> {
    if (recordIds.isEmpty() || isClosed) return emptyMap()
    ensureIndexLoaded()
    return withContext(ioDispatcher) {
      if (isClosed) return@withContext emptyMap()
      val result = HashMap<String, Map<String, String>>(recordIds.size)
      for (batch in recordIds.distinct().chunked(MEMORY_INDEX_FETCH_BATCH_SIZE)) {
        val records =
          synchronized(storeLock) {
            if (isClosed) return@withContext result
            vectorStore.get(batch)
          }
        for (record in records) {
          val decoded = decodeMetadataFromStore(record.metadata.orEmpty())
          if (decoded.isNotEmpty()) {
            result[record.id] = decoded
          }
        }
      }
      result
    }
  }

  /** Stored metadata of every document row, keyed by base document ID. */
  suspend fun fetchDocumentMetadata(): Map<String, String> {
    if (isClosed) return emptyMap()
    ensureIndexLoaded()
    val docIds = _indexedIds.value.filter { it.startsWith("doc:") }
    if (docIds.isEmpty()) return emptyMap()
    val rawMeta = fetchRecordMetadata(docIds)
    val result = HashMap<String, String>(rawMeta.size)
    for ((id, map) in rawMeta) {
      result.putIfAbsent(baseAssetIdOf(id), JSONObject(map).toString())
    }
    return result
  }

  /** The file this service's vector store lives in, matching how [ModelProvider] resolves names. */
  private fun activeDatabaseFile(): File {
    if (File(databaseName).isAbsolute) return File(databaseName)
    val appContext = checkNotNull(context) { "A database context is required" }
    return File(ModelProvider.databasePath(appContext))
  }

  /**
   * Removes [ids] from the in-memory search copy.
   *
   * Without this a delete only updated [indexedIds]; if the same ID was re-indexed before the next
   * query, the memory diff saw no change and kept serving the pre-delete embedding.
   */
  private suspend fun forgetMemoryRecords(
    ids: Set<String>,
    clearPersistentCache: Boolean = false,
  ) {
    if (ids.isEmpty()) return
    if (!clearPersistentCache && !memoryIndexReady) return
    memoryIndexMutex.withLock {
      if (clearPersistentCache) {
        context?.let { MemoryIndexCache.clear(it) }
      }
      if (memoryRecordMap.isEmpty()) return@withLock
      var changed = false
      for (id in ids) {
        if (memoryRecordMap.remove(id) != null) changed = true
      }
      if (changed) {
        memoryRecordsSnapshot = memoryRecordMap.values.toList()
        memoryIndexVersion = -1L
      }
    }
  }

  /**
   * Removes [ids] from the vector store in batches, staying within SQLite's bound-parameter limits
   * on huge removals. The retriever's own delete is a straight delegation to the store, so the
   * store is called directly instead of performing every deletion twice.
   */
  private fun deleteIdsBlocking(ids: List<String>) {
    synchronized(storeLock) {
      if (isClosed) return
      deleteIdsBlockingLocked(ids)
    }
  }

  private fun deleteIdsBlockingLocked(ids: List<String>) {
    for (batch in ids.chunked(STORE_DELETE_BATCH_SIZE)) {
      vectorStore.delete(batch)
    }
  }

  /**
   * The asset ID a record row belongs to: the record ID itself, or its base when the indexer (or
   * the store) appended a suffix such as `<assetId>_part_<n>` for keyframe parts.
   */
  private fun baseAssetIdOf(recordId: String): String = recordBaseAssetId(recordId)

  /**
   * One record's embedding kept in memory for querying.
   *
   * The native [VectorStore]'s `search()` hands every one of the top-K full records (embedding
   * included) back across JNI, and on device that cost dominated everything else: a 1000-hit query
   * measured ~5.5 s while the camera's 100-hit queries were usable. Keeping the embeddings in
   * Kotlin makes a query a plain cosine scan (~4k vectors costs single-digit milliseconds) and
   * leaves the store for inserts, deletes and lookups.
   */
  private data class MemoryRecord(
    val id: String,
    val baseAssetId: String,
    val embedding: FloatArray,
    val kind: RetrievalKind,
  )

  private fun normalizeL2(vector: FloatArray): FloatArray {
    var normSq = 0f
    for (v in vector) normSq += v * v
    val norm = sqrt(normSq)
    if (norm <= 0f || norm == 1f) return vector
    val out = FloatArray(vector.size)
    val inv = 1f / norm
    for (i in vector.indices) out[i] = vector[i] * inv
    return out
  }

  private fun recordKind(record: RetrievalRecord): RetrievalKind {
    val metadata = decodeMetadataFromStore(record.metadata.orEmpty())
    return when {
      metadata["isDocument"] == "true" -> RetrievalKind.DOCUMENT
      metadata["isAudio"] == "true" -> RetrievalKind.AUDIO
      metadata["isVideo"] == "true" -> RetrievalKind.VIDEO
      metadata["displayName"] != null -> RetrievalKind.PHOTO
      else -> RetrievalKind.UNKNOWN
    }
  }

  private val memoryIndexMutex = Mutex()
  private val memoryRecordMap = LinkedHashMap<String, MemoryRecord>()
  private val pendingMemoryEvictions = ConcurrentHashMap.newKeySet<String>()
  @Volatile private var memoryRecordsSnapshot: List<MemoryRecord> = emptyList()
  @Volatile private var memoryIndexReady = false
  @Volatile private var memoryIndexVersion = -1L

  private suspend fun ensureMemoryIndex() {
    ensureMemoryIndexLocked()
  }

  private suspend fun ensureMemoryIndexLocked() {
    if (isClosed) return
    ensureIndexLoaded()
    val currentVersion = indexedIdsVersion.get()
    if (memoryIndexReady && memoryIndexVersion == currentVersion && pendingMemoryEvictions.isEmpty()) return
    memoryIndexMutex.withLock {
      if (isClosed) return
      val targetVersion = indexedIdsVersion.get()
      val ids = _indexedIds.value
      if (memoryIndexReady && memoryIndexVersion == targetVersion && pendingMemoryEvictions.isEmpty()) return
      withContext(ioDispatcher) {
        if (isClosed) return@withContext
        val startedAt = System.nanoTime()
        if (pendingMemoryEvictions.isNotEmpty()) {
          val iter = pendingMemoryEvictions.iterator()
          while (iter.hasNext()) {
            memoryRecordMap.remove(iter.next())
            iter.remove()
          }
        }
        val isCapped = ids.size > MAX_MEMORY_INDEX_RECORDS
        _isMemoryIndexCapped.value = isCapped
        val cappedIds =
          if (!isCapped) ids
          else ids.asSequence().take(MAX_MEMORY_INDEX_RECORDS).toSet()

        var cacheHits = 0
        var mismatchedCount = 0
        val useCache = !memoryIndexReady && context != null && !isUsingInMemoryStore
        if (useCache) {
          val cached = MemoryIndexCache.read(context!!, databaseName)
          if (cached != null) {
            for (item in cached) {
              if (item.id in cappedIds && !memoryRecordMap.containsKey(item.id)) {
                if (item.embedding.size != expectedDimension) {
                  mismatchedCount++
                  continue
                }
                memoryRecordMap[item.id] =
                  MemoryRecord(
                    id = item.id,
                    baseAssetId = recordBaseAssetId(item.id),
                    embedding = normalizeL2(item.embedding),
                    kind = item.kind,
                  )
              }
            }
            cacheHits = memoryRecordMap.size
          }
        }

        val missing =
          if (memoryIndexReady || cacheHits > 0) cappedIds - memoryRecordMap.keys else cappedIds
        val removed =
          if (memoryIndexReady || cacheHits > 0) memoryRecordMap.keys - cappedIds else emptySet()
        val additions = ArrayList<MemoryRecord>(missing.size)
        var unreadableCount = 0
        var dbCorruptDetected = false
        for (batch in missing.chunked(MEMORY_INDEX_FETCH_BATCH_SIZE)) {
          val records =
            fetchBatchResilient(
              batch = batch,
              onUnreadable = { _, _ -> unreadableCount++ },
              onDbCorruption = { dbCorruptDetected = true },
            )
          if (isClosed) return@withContext
          for (record in records) {
            if (record.embeddings.isEmpty()) continue
            if (record.embeddings.size != expectedDimension) {
              mismatchedCount++
              continue
            }
            additions +=
              MemoryRecord(
                id = record.id,
                baseAssetId = recordBaseAssetId(record.id),
                embedding = normalizeL2(record.embeddings),
                kind = recordKind(record),
              )
          }
        }
        if (mismatchedCount > 0) {
          runCatching {
            Log.w(
              TAG,
              "Skipped $mismatchedCount vector record(s) whose dimension != $expectedDimension",
            )
          }
        }
        if (unreadableCount > 0) {
          runCatching {
            Log.w(TAG, "Skipped $unreadableCount unreadable vector record(s) during index load")
          }
        }
        if (dbCorruptDetected || (missing.isNotEmpty() && unreadableCount == missing.size && additions.isEmpty())) {
          _isIndexCorrupt.value = true
        }

        for (id in removed) {
          memoryRecordMap.remove(id)
        }
        for (record in additions) {
          memoryRecordMap[record.id] = record
        }
        memoryRecordsSnapshot = memoryRecordMap.values.toList()
        memoryIndexVersion = targetVersion

        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        if (!memoryIndexReady) {
          memoryIndexReady = true
          runCatching {
            Log.d(
              TAG,
              "Loaded ${memoryRecordsSnapshot.size} embeddings into in-memory search index in $elapsedMs ms " +
                "(cache=$cacheHits, store=${additions.size})",
            )
          }
        } else if (additions.isNotEmpty() || removed.isNotEmpty()) {
          runCatching {
            Log.d(
              TAG,
              "In-memory search index updated in $elapsedMs ms: +${additions.size}/-${removed.size}",
            )
          }
        }

        if (context != null && !isUsingInMemoryStore && (additions.isNotEmpty() || removed.isNotEmpty() || (useCache && cacheHits == 0 && memoryRecordsSnapshot.isNotEmpty()))) {
          val snapshot =
            memoryRecordsSnapshot.map { MemoryIndexCache.CachedVectorRecord(it.id, it.kind, it.embedding) }
          MemoryIndexCache.write(context, databaseName, snapshot)
        }
      }
    }
  }

  private fun fetchBatchResilient(
    batch: List<String>,
    onUnreadable: (String, Throwable) -> Unit,
    onDbCorruption: () -> Unit,
  ): List<RetrievalRecord> {
    if (batch.isEmpty() || isClosed) return emptyList()
    return try {
      synchronized(storeLock) {
        if (isClosed) return emptyList()
        vectorStore.get(batch)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (isCorruptionError(e)) {
        onDbCorruption()
        return emptyList()
      }
      if (batch.size == 1) {
        onUnreadable(batch.single(), e)
        return emptyList()
      }
      val mid = batch.size / 2
      fetchBatchResilient(batch.subList(0, mid), onUnreadable, onDbCorruption) +
        fetchBatchResilient(batch.subList(mid, batch.size), onUnreadable, onDbCorruption)
    }
  }

  /** Warms the in-memory index so the first query does not pay for the load. */
  suspend fun preloadSearchIndex() {
    try {
      ensureMemoryIndex()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Could not preload the in-memory search index", e)
    }
  }

  /** Cosine top-[limit] over the in-memory embeddings; never touches the vector store. */
  private suspend fun searchMemory(
    queryVec: FloatArray,
    limit: Int,
    kinds: Set<RetrievalKind>? = null,
  ): List<SemanticRetrievalResult> {
    ensureMemoryIndex()
    val snapshot = memoryRecordsSnapshot
    val records =
      if (kinds == null) {
        snapshot
      } else {
        // Unknown records stay visible: an imported index may predate the type metadata.
        snapshot.filter { it.kind in kinds || it.kind == RetrievalKind.UNKNOWN }
      }
    if (records.isEmpty() || limit <= 0 || queryVec.isEmpty()) return emptyList()
    require(queryVec.size == expectedDimension) {
      "Query embedding dimension ${queryVec.size} does not match expected $expectedDimension"
    }
    return withContext(Dispatchers.Default) {
      val unitQuery = normalizeL2(queryVec)
      val scores = FloatArray(records.size)
      for (i in records.indices) {
        val embedding = records[i].embedding
        var dot = 0f
        for (j in 0 until expectedDimension) {
          dot += unitQuery[j] * embedding[j]
        }
        scores[i] = dot
      }
      bestRecordIndexPerAsset(scores, limit) { index -> records[index].baseAssetId }
        .map { index ->
          SemanticRetrievalResult(
            id = records[index].baseAssetId,
            embeddings = FloatArray(0),
            metadata = emptyMap(),
            similarityScore = scores[index],
          )
        }
    }
  }

  /** Scores with an embedding already stored in the index, without running the model again. */
  suspend fun retrieveByEmbedding(
    queryVec: FloatArray,
    limit: Int = 1000,
    kinds: Set<RetrievalKind>? = null,
  ): List<SemanticRetrievalResult> = searchMemory(queryVec, limit, kinds)

  open suspend fun retrieveEntities(
    queryText: String,
    limit: Int = 1000,
    kinds: Set<RetrievalKind>? = null,
  ): List<SemanticRetrievalResult> =
    retrieveEntitiesInternal(queryText, limit, metadataFilter = emptyMap(), kinds = kinds)

  /**
   * Retrieves entities matching [queryText], restricted to records whose metadata contains every
   * entry in [metadataFilter].
   */
  open suspend fun retrieveEntities(
    queryText: String,
    metadataFilter: Map<String, String>,
    limit: Int = 1000,
  ): List<SemanticRetrievalResult> =
    if (metadataFilter.isEmpty()) {
      retrieveEntities(queryText, limit)
    } else {
      retrieveEntitiesInternal(queryText, limit, metadataFilter)
    }

  /**
   * Shared implementation behind both [retrieveEntities] overloads.
   *
   * An empty [metadataFilter] means "no filtering".
   */
  private suspend fun retrieveEntitiesInternal(
    queryText: String,
    limit: Int,
    metadataFilter: Map<String, String> = emptyMap(),
    kinds: Set<RetrievalKind>? = null,
  ): List<SemanticRetrievalResult> {
    // Trim at the boundary too: surrounding whitespace must never produce a different embedding,
    // even if a future caller forgets to normalize its input.
    val normalizedQuery = queryText.trim()
    if (normalizedQuery.isEmpty()) return emptyList()
    if (metadataFilter.isEmpty()) {
      val startedAt = System.nanoTime()
      val queryVec = withContext(ioDispatcher) { generateEmbeddingForText(normalizedQuery) }
      val embedMs = (System.nanoTime() - startedAt) / 1_000_000
      val scanStartedAt = System.nanoTime()
      return searchMemory(queryVec, limit, kinds).also {
        val scanMs = (System.nanoTime() - scanStartedAt) / 1_000_000
        Log.d(
          TAG,
          "Text search: ${it.size} hits in ${embedMs + scanMs} ms (embed=$embedMs ms, scan=$scanMs ms)",
        )
      }
    }
    // Filtered queries are rare; the native store evaluates metadata filters, so those still go
    // through it instead of the in-memory copy.
    ensureIndexLoaded()
    return withContext(ioDispatcher) {
      if (isClosed) return@withContext emptyList()
      val startedAt = System.nanoTime()
      val encodedFilter = encodeMetadataForStore(metadataFilter)
      val queryVec = generateEmbeddingForText(normalizedQuery)
      require(queryVec.size == expectedDimension) {
        "Query embedding dimension ${queryVec.size} does not match expected $expectedDimension"
      }
      val hits =
        synchronized(storeLock) {
          if (isClosed) return@withContext emptyList()
          vectorStore.search(queryVec, limit, encodedFilter)
        }
      hits
        .map { record ->
          val emb = record.embeddings
          SemanticRetrievalResult(
            id = recordBaseAssetId(record.id),
            embeddings = emb,
            metadata = decodeMetadataFromStore(record.metadata.orEmpty()),
            similarityScore = if (emb.isNotEmpty()) cosineSimilarity(queryVec, emb) else null,
          )
        }
        .groupBy { it.id }
        .mapNotNull { (_, hits) -> hits.maxByOrNull { it.similarityScore ?: 0f } }
        .sortedByDescending { it.similarityScore ?: 0f }
        .also {
          Log.d(
            TAG,
            "Filtered text search: ${it.size} hits in " +
              "${(System.nanoTime() - startedAt) / 1_000_000} ms",
          )
        }
    }
  }

  open suspend fun embedImage(imageData: ByteArray): FloatArray =
    withContext(ioDispatcher) { generateEmbeddingForImage(imageData) }

  open suspend fun retrieveEntities(
    imageData: ByteArray,
    seedId: String? = null,
    limit: Int = 1000,
    kinds: Set<RetrievalKind>? = null,
  ): List<SemanticRetrievalResult> {
    val queryVec = embedImage(imageData)
    val results = searchMemory(queryVec, if (seedId != null) limit + 1 else limit, kinds)
    return if (seedId != null) results.filter { it.id != seedId }.take(limit) else results
  }

  /**
   * Retrieves entities for a text query combined with a seed image.
   *
   * Both parts go into one multimodal embedding request so the model sees the words and the image
   * together (the text narrows what to look for in the picture) instead of scoring two unrelated
   * query vectors against each other.
   */
  open suspend fun retrieveEntities(
    queryText: String,
    imageData: ByteArray,
    seedId: String? = null,
    limit: Int = 1000,
  ): List<SemanticRetrievalResult> {
    val normalizedQuery = queryText.trim()
    if (normalizedQuery.isEmpty()) return retrieveEntities(imageData, seedId, limit)
    val queryVec =
      withContext(ioDispatcher) {
        generateEmbeddingForParts(
          listOf(EmbedPart.Text(normalizedQuery), EmbedPart.Image(imageData))
        )
      }
    val results = searchMemory(queryVec, if (seedId != null) limit + 1 else limit)
    return if (seedId != null) results.filter { it.id != seedId }.take(limit) else results
  }

  /**
   * Retrieves entities for one ordered multimodal query and omits any attached library seeds.
   *
   * The extra candidates account for excluded records so callers still receive [limit] hits when
   * the index contains enough other records. Search remains over the in-memory cosine index.
   */
  open suspend fun retrieveEntities(
    parts: List<EmbedPart>,
    excludeIds: Set<String> = emptySet(),
    limit: Int = 1000,
    kinds: Set<RetrievalKind>? = null,
  ): List<SemanticRetrievalResult> {
    if (limit <= 0) return emptyList()
    val queryParts =
      parts.mapNotNull { part ->
        if (part is EmbedPart.Text) {
          part.text.trim().takeIf { it.isNotEmpty() }?.let { EmbedPart.Text(it) }
        } else {
          part
        }
      }
    if (queryParts.isEmpty()) return emptyList()
    val queryVec = withContext(ioDispatcher) { generateEmbeddingForParts(queryParts) }
    val candidatesToFetch =
      (limit.toLong() + excludeIds.size).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return searchMemory(queryVec, candidatesToFetch, kinds)
      .asSequence()
      .filterNot { it.id in excludeIds }
      .take(limit)
      .toList()
  }

  private fun generateEmbeddingForImage(imageData: ByteArray): FloatArray {
    return generateEmbeddingForImages(listOf(imageData))
  }

  private fun generateEmbeddingForImages(imageDataList: List<ByteArray>): FloatArray {
    val embedder = checkNotNull(onDeviceEmbedder) { "On-device embedder is not configured." }
    check(embedder.isAvailable()) { "On-device embedder is not available on device." }
    return checkNotNull(embedder.generateImagesEmbedding(imageDataList)) {
      "On-device embedder failed to generate image embedding"
    }
  }

  private fun generateEmbeddingForParts(parts: List<EmbedPart>): FloatArray {
    val embedder = checkNotNull(onDeviceEmbedder) { "On-device embedder is not configured." }
    check(embedder.isAvailable()) { "On-device embedder is not available on device." }
    return checkNotNull(embedder.generateMultimodalEmbedding(parts)) {
      "On-device embedder failed to generate multimodal embedding"
    }
  }

  private fun generateEmbeddingForText(text: String): FloatArray {
    synchronized(textEmbeddingCacheLock) { textEmbeddingCache[text] }?.let { return it }
    val embedder = checkNotNull(onDeviceEmbedder) { "On-device embedder is not configured." }
    check(embedder.isAvailable()) { "On-device embedder is not available on device." }
    val embedding =
      checkNotNull(embedder.generateTextEmbedding(text)) {
        "On-device embedder failed to generate text embedding"
      }
    synchronized(textEmbeddingCacheLock) {
      textEmbeddingCache[text] = embedding
      if (textEmbeddingCache.size > QUERY_EMBEDDING_CACHE_SIZE) {
        textEmbeddingCache.remove(textEmbeddingCache.keys.first())
      }
    }
    return embedding
  }

  override fun close() {
    if (isClosed) return
    isClosed = true
    indexLoaded = false
    _isIndexLoaded.value = false
    _isIndexCorrupt.value = false
    _isMemoryIndexCapped.value = false
    memoryRecordMap.clear()
    pendingMemoryEvictions.clear()
    memoryRecordsSnapshot = emptyList()
    memoryIndexReady = false
    synchronized(textEmbeddingCacheLock) { textEmbeddingCache.clear() }
    try {
      synchronized(storeLock) { vectorStore.close() }
    } catch (e: Exception) {
      Log.w(TAG, "Error closing VectorStore", e)
    }
  }
}
