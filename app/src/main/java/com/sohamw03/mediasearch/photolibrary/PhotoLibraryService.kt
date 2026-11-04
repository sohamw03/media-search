package com.sohamw03.mediasearch.photolibrary

import android.content.ContentUris
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import android.util.LruCache
import android.util.Size
import com.sohamw03.mediasearch.common.ImageUtils
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val TAG = "PhotoLibraryService"
/** Thumbnail decodes allowed to run at once. */
private const val MAX_CONCURRENT_THUMBNAIL_DECODES = 4
private const val PREFS_NAME = "media_search_library_prefs"
private const val KEY_REMOVED_ASSET_IDS = "removed_asset_ids"
private const val KEY_EXCLUDED_BUCKET_IDS = "excluded_bucket_ids"
private const val COLUMN_BUCKET_DISPLAY_NAME = "bucket_display_name"

/** Shown for audio the platform cannot decode, so the drawer can explain why retrying won't help. */
private const val UNREADABLE_AUDIO_REASON =
  "No readable audio track (the device decoder can't open this container)"

data class PhotoAsset(
  val id: String,
  val contentUri: Uri,
  val dateTaken: Long,
  val sizeBytes: Long = 0L,
  val displayName: String = "",
  val isVideo: Boolean = false,
  val isAudio: Boolean = false,
  val durationMs: Long? = null,
  /** MediaStore DATE_MODIFIED, used with [sizeBytes] to detect in-place edits. */
  val dateModified: Long = 0L,
  /** Absolute file path reported by MediaStore, when available. */
  val filePath: String = "",
  /** MediaStore BUCKET_ID of the containing folder, when available. */
  val bucketId: String? = null,
) {
  /** Cheap fingerprint for deciding whether an already-indexed asset needs re-embedding. */
  val fingerprint: String
    get() = "$dateModified:$sizeBytes"
}

/** One decoded slice of an audio file, plus where in the file it sits. */
data class AudioWindow(val startMs: Long, val endMs: Long, val samples: ShortArray)

/**
 * The outcome of decoding an audio file.
 *
 * [failureReason] explains an empty [windows] list when the file itself is the problem, so the
 * unreadable-items list can say more than "couldn't be read".
 */
data class AudioLoadResult(
  val windows: List<AudioWindow> = emptyList(),
  val failureReason: String? = null,
)

/** A device media folder (MediaStore "bucket") with its asset counts. */
data class MediaBucket(
  val id: String,
  val displayName: String,
  val imageCount: Int,
  val videoCount: Int,
  val audioCount: Int = 0,
) {
  val totalCount: Int
    get() = imageCount + videoCount + audioCount
}

/** Service interface for accessing photos, videos, audio, and metadata from the device library. */
interface PhotoLibraryService {
  suspend fun fetchAllAssetIdentifiers(): List<String>

  suspend fun fetchAsset(id: String): PhotoAsset?

  suspend fun fetchAssets(ids: List<String>): List<PhotoAsset>

  suspend fun fetchAllAssets(): List<PhotoAsset>

  suspend fun loadBitmap(asset: PhotoAsset, targetDimension: Int = 512): Bitmap?

  /** Returns a cached in-memory [Bitmap] thumbnail for [asset], or `null` if not cached. */
  fun getCachedBitmap(asset: PhotoAsset, targetDimension: Int = 512): Bitmap? = null

  /**
   * Loads representative keyframes from the given media asset for vector embedding generation.
   *
   * For photo assets, returns a single bitmap. For video assets, extracts a duration-dependent
   * number of keyframes (3-14) with denser sampling near the start and the end of the video than
   * in the middle. Audio assets are handled by [loadAudioWindows] instead.
   */
  suspend fun loadKeyframes(asset: PhotoAsset, targetDimension: Int = 1024): List<Bitmap> =
    loadBitmap(asset, targetDimension)?.let { listOf(it) } ?: emptyList()

  /**
   * Encodes representative frames for indexing, releasing each video frame as soon as it is
   * encoded.
   *
   * Encoding all keyframes while every bitmap is still alive doubled the peak memory of a long
   * clip (one 1024 px bitmap plus a 32-bit TGA buffer per frame). Implementations that extract
   * frames return buffers they own; the default only reads bitmaps.
   */
  suspend fun loadKeyframeImages(asset: PhotoAsset, targetDimension: Int = 1024): List<ByteArray> =
    loadKeyframes(asset, targetDimension).map { ImageUtils.encodeTga(it) }

  /**
   * Loads the audio windows to embed for [asset], as 16 kHz mono PCM.
   *
   * Tracks up to five minutes get their windows spread evenly with a budget of
   * [MediaWindowPlanner.MAX_AUDIO_COVERAGE_WINDOWS] windows, so shorter tracks are still covered
   * end to end at eight second steps; longer ones are sampled with a handful of windows.
   * Near-silent windows are dropped, so the result may be shorter than the plan and is empty when
   * nothing audible could be decoded.
   */
  suspend fun loadAudioWindows(asset: PhotoAsset): AudioLoadResult = AudioLoadResult()

  /** Fetches the total count of MediaStore assets on the device. */
  suspend fun fetchMediaStoreAssetCount(): Int

  /**
   * Marks the given photo asset IDs as removed (hidden) within this app.
   *
   * **Note:** This does **not** delete the media files from the device. Removed IDs are stored in
   * local preferences and filtered out of subsequent queries.
   */
  suspend fun removeAssets(ids: Set<String>) {}

  /** Returns the set of photo asset IDs currently hidden from this app. */
  suspend fun getRemovedAssetIdentifiers(): Set<String> = emptySet()

  /** Clears all removed asset IDs so that all device assets are included again. */
  suspend fun clearRemovedAssets() {}

  /** Creates a [PhotoAsset] from an arbitrary media [Uri], detecting whether it is a video. */
  suspend fun createAssetFromUri(uri: Uri): PhotoAsset

  /** Lists the device's media folders (MediaStore buckets) with per-folder image/video counts. */
  suspend fun fetchBuckets(): List<MediaBucket> = emptyList()

  /** Folder IDs currently excluded from listing, indexing, and search. */
  suspend fun getExcludedBucketIds(): Set<String> = emptySet()

  /** Persists the folder exclusion set. */
  suspend fun setExcludedBucketIds(ids: Set<String>) {}

  /** Returns the IDs of every asset that lives in one of the given folders. */
  suspend fun fetchAssetIdsInBuckets(bucketIds: Set<String>): List<String> = emptyList()
}

class DefaultPhotoLibraryService(
  private val context: Context,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : PhotoLibraryService {

  companion object {
    private val maxMemory = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    private val cacheSize = maxOf(1024 * 16, maxMemory / 8)
    private val bitmapLruCache =
      object : LruCache<String, Bitmap>(cacheSize) {
        override fun sizeOf(key: String, bitmap: Bitmap): Int {
          return bitmap.byteCount / 1024
        }
      }
    // Ascending: for a small request, reuse the cheapest cached size that is still big enough.
    private val FALLBACK_DIMENSIONS = listOf(256, 512, 1024)

    /** Audio files that have neither a MediaStore thumbnail nor embedded art; don't retry them. */
    private val assetsWithoutAudioArtwork = ConcurrentHashMap.newKeySet<String>()

    // Shared across service instances so background workers and UI view models share
    // in-memory asset metadata without redundant disk/MediaStore queries.
    private val assetCache = ConcurrentHashMap<String, PhotoAsset>()
  }

  /** In-flight thumbnail decodes are capped; a fling must not saturate the IO pool or binder. */
  private val thumbnailPermits = Semaphore(MAX_CONCURRENT_THUMBNAIL_DECODES)

  override fun getCachedBitmap(asset: PhotoAsset, targetDimension: Int): Bitmap? =
    cachedBitmap("${asset.id}_$targetDimension")

  /** Cached bitmap for [key], dropping entries that no longer point at a usable bitmap. */
  private fun cachedBitmap(key: String): Bitmap? {
    val cached = bitmapLruCache.get(key) ?: return null
    if (cached.isRecycled) {
      bitmapLruCache.remove(key)
      return null
    }
    return cached
  }

  private fun extractMediaStoreId(uri: Uri): String? {
    val lastSegment = uri.lastPathSegment ?: return null
    val numericPart = lastSegment.substringAfterLast(':')
    return numericPart.toLongOrNull()?.toString()
  }

  override suspend fun fetchMediaStoreAssetCount(): Int =
    withContext(ioDispatcher) { queryMediaStoreAssetIds().size }

  override suspend fun removeAssets(ids: Set<String>) =
    withContext(ioDispatcher) {
      val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      val current = prefs.getStringSet(KEY_REMOVED_ASSET_IDS, emptySet()) ?: emptySet()
      val allIdsToRemove = HashSet(ids)
      for (id in ids) {
        if (id.startsWith("content://") || id.startsWith("file://") || id.startsWith("/")) {
          try {
            extractMediaStoreId(Uri.parse(id))?.let { allIdsToRemove.add(it) }
          } catch (e: Exception) {
            // Ignore malformed IDs.
          }
        }
      }
      prefs.edit().putStringSet(KEY_REMOVED_ASSET_IDS, HashSet(current) + allIdsToRemove).apply()
    }

  override suspend fun getRemovedAssetIdentifiers(): Set<String> =
    withContext(ioDispatcher) {
      val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      prefs.getStringSet(KEY_REMOVED_ASSET_IDS, emptySet())?.toSet() ?: emptySet()
    }

  override suspend fun clearRemovedAssets() =
    withContext(ioDispatcher) {
      val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      prefs.edit().remove(KEY_REMOVED_ASSET_IDS).apply()
    }

  override suspend fun getExcludedBucketIds(): Set<String> =
    withContext(ioDispatcher) {
      val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      prefs.getStringSet(KEY_EXCLUDED_BUCKET_IDS, emptySet())?.toSet() ?: emptySet()
    }

  override suspend fun setExcludedBucketIds(ids: Set<String>) =
    withContext(ioDispatcher) {
      val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      prefs.edit().putStringSet(KEY_EXCLUDED_BUCKET_IDS, HashSet(ids)).apply()
    }

  override suspend fun fetchBuckets(): List<MediaBucket> =
    withContext(ioDispatcher) {
      // Bucket name plus [image, video, audio] counts.
      val buckets = LinkedHashMap<String, Pair<String, IntArray>>()
      val projection =
        arrayOf(
          COLUMN_BUCKET_ID,
          COLUMN_BUCKET_DISPLAY_NAME,
          MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
      try {
        context.contentResolver
          .query(
            MediaStore.Files.getContentUri("external"),
            projection,
            MEDIA_TYPE_SELECTION,
            MEDIA_TYPE_ARGS,
            null,
          )
          ?.use { cursor ->
            val bucketIdCol = cursor.getColumnIndex(COLUMN_BUCKET_ID)
            val bucketNameCol = cursor.getColumnIndex(COLUMN_BUCKET_DISPLAY_NAME)
            val typeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
            while (cursor.moveToNext()) {
              if (bucketIdCol < 0 || cursor.isNull(bucketIdCol)) continue
              val bucketId = cursor.getString(bucketIdCol) ?: continue
              val name =
                if (bucketNameCol >= 0 && !cursor.isNull(bucketNameCol)) {
                  cursor.getString(bucketNameCol) ?: bucketId
                } else bucketId
              val counts = buckets.getOrPut(bucketId) { name to IntArray(3) }.second
              val mediaType =
                if (typeCol >= 0) cursor.getInt(typeCol)
                else MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
              when (mediaType) {
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> counts[1]++
                MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> counts[2]++
                else -> counts[0]++
              }
            }
          }
      } catch (e: Exception) {
        Log.e(TAG, "MediaStore bucket query failed: ${e.message}")
      }
      buckets
        .map { (id, entry) ->
          MediaBucket(
            id = id,
            displayName = entry.first,
            imageCount = entry.second[0],
            videoCount = entry.second[1],
            audioCount = entry.second[2],
          )
        }
        .sortedBy { it.displayName.lowercase(Locale.getDefault()) }
    }

  override suspend fun fetchAssetIdsInBuckets(bucketIds: Set<String>): List<String> =
    withContext(ioDispatcher) {
      if (bucketIds.isEmpty()) return@withContext emptyList()
      val ids = mutableListOf<String>()
      val (selection, selectionArgs) = bucketMediaQuery(bucketIds)
      try {
        context.contentResolver
          .query(
            MediaStore.Files.getContentUri("external"),
            arrayOf(MediaStore.Files.FileColumns._ID),
            selection,
            selectionArgs,
            null,
          )
          ?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            while (cursor.moveToNext()) {
              ids.add(cursor.getLong(idCol).toString())
            }
          }
      } catch (e: Exception) {
        Log.e(TAG, "MediaStore bucket asset query failed: ${e.message}")
      }
      ids
    }

  private fun queryMediaStoreAssetIds(
    removedIds: Set<String> = emptySet(),
    excludedBucketIds: Set<String> = emptySet(),
  ): List<String> {
    val ids = mutableListOf<String>()
    val projection =
      arrayOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.DATE_TAKEN,
        MediaStore.Files.FileColumns.MEDIA_TYPE,
        COLUMN_BUCKET_ID,
      )
    val selection = MEDIA_TYPE_SELECTION
    val selectionArgs = MEDIA_TYPE_ARGS
    val sortOrder = "${MediaStore.Files.FileColumns.DATE_TAKEN} DESC"
    val resolver: ContentResolver = context.contentResolver
    var scannedCount = 0
    try {
      resolver
        .query(
          MediaStore.Files.getContentUri("external"),
          projection,
          selection,
          selectionArgs,
          sortOrder,
        )
        ?.use { cursor ->
          val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
          val bucketColumn = cursor.getColumnIndex(COLUMN_BUCKET_ID)
          while (cursor.moveToNext()) {
            scannedCount++
            if (bucketColumn >= 0 && !cursor.isNull(bucketColumn)) {
              val bucketId = cursor.getString(bucketColumn)
              if (bucketId != null && bucketId in excludedBucketIds) continue
            }
            val id = cursor.getLong(idColumn).toString()
            if (id !in removedIds) {
              ids.add(id)
            }
          }
        }
    } catch (e: Exception) {
      Log.e(TAG, "MediaStore.Files query failed: ${e.message}")
    }
    if (ids.isEmpty() && scannedCount == 0) {
      val fallbackIds = mutableListOf<Pair<Long, Long>>()
      try {
        resolver
          .query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(
              MediaStore.Images.Media._ID,
              MediaStore.Images.Media.DATE_TAKEN,
              MediaStore.Images.Media.BUCKET_ID,
            ),
            null,
            null,
            sortOrder,
          )
          ?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val dateColumn = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
            val bucketColumn = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
            while (cursor.moveToNext()) {
              if (bucketColumn >= 0 && !cursor.isNull(bucketColumn)) {
                val bucketId = cursor.getString(bucketColumn)
                if (bucketId != null && bucketId in excludedBucketIds) continue
              }
              val id = cursor.getLong(idColumn)
              val dateTaken = if (dateColumn >= 0) cursor.getLong(dateColumn) else 0L
              fallbackIds.add(id to dateTaken)
            }
          }
      } catch (e: Exception) {
        Log.e(TAG, "MediaStore.Images query fallback failed: ${e.message}")
      }
      try {
        resolver
          .query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(
              MediaStore.Video.Media._ID,
              MediaStore.Video.Media.DATE_TAKEN,
              MediaStore.Video.Media.BUCKET_ID,
            ),
            null,
            null,
            sortOrder,
          )
          ?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val dateColumn = cursor.getColumnIndex(MediaStore.Video.Media.DATE_TAKEN)
            val bucketColumn = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_ID)
            while (cursor.moveToNext()) {
              if (bucketColumn >= 0 && !cursor.isNull(bucketColumn)) {
                val bucketId = cursor.getString(bucketColumn)
                if (bucketId != null && bucketId in excludedBucketIds) continue
              }
              val id = cursor.getLong(idColumn)
              val dateTaken = if (dateColumn >= 0) cursor.getLong(dateColumn) else 0L
              fallbackIds.add(id to dateTaken)
            }
          }
      } catch (e: Exception) {
        Log.e(TAG, "MediaStore.Video query fallback failed: ${e.message}")
      }
      try {
        resolver
          .query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(
              MediaStore.Audio.Media._ID,
              MediaStore.Audio.Media.DATE_ADDED,
              COLUMN_BUCKET_ID,
            ),
            null,
            null,
            sortOrder,
          )
          ?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val dateColumn = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_ADDED)
            val bucketColumn = cursor.getColumnIndex(COLUMN_BUCKET_ID)
            while (cursor.moveToNext()) {
              if (bucketColumn >= 0 && !cursor.isNull(bucketColumn)) {
                val bucketId = cursor.getString(bucketColumn)
                if (bucketId != null && bucketId in excludedBucketIds) continue
              }
              val id = cursor.getLong(idColumn)
              // DATE_ADDED is in seconds; DATE_TAKEN above is in milliseconds.
              val dateAdded = if (dateColumn >= 0) cursor.getLong(dateColumn) * 1000L else 0L
              fallbackIds.add(id to dateAdded)
            }
          }
      } catch (e: Exception) {
        Log.e(TAG, "MediaStore.Audio query fallback failed: ${e.message}")
      }
      fallbackIds.sortByDescending { it.second }
      ids.addAll(fallbackIds.map { it.first.toString() }.distinct().filter { it !in removedIds })
    }
    return ids
  }

  override suspend fun fetchAllAssetIdentifiers(): List<String> =
    withContext(ioDispatcher) {
      queryMediaStoreAssetIds(getRemovedAssetIdentifiers(), getExcludedBucketIds())
    }

  override suspend fun fetchAsset(id: String): PhotoAsset? =
    withContext(ioDispatcher) {
      val removedIds = getRemovedAssetIdentifiers()
      if (id in removedIds) return@withContext null
      // Media in excluded folders reads as gone, so an indexing pass running in the background
      // cannot race a folder removal and put back what the user just excluded.
      val excludedBucketIds = getExcludedBucketIds()
      if (id.startsWith("content://") || id.startsWith("file://") || id.startsWith("/")) {
        val uri = if (id.startsWith("/")) Uri.fromFile(File(id)) else Uri.parse(id)
        extractMediaStoreId(uri)?.let { if (it in removedIds) return@withContext null }
        val cached = assetCache[id]
        if (cached != null) return@withContext cached
        val asset = createAssetFromUri(uri)
        assetCache[id] = asset
        return@withContext asset
      }

      assetCache[id]?.let { cached ->
        if (cached.id in removedIds) return@withContext null
        if (cached.bucketId != null && cached.bucketId in excludedBucketIds) return@withContext null
        return@withContext cached
      }

      val numericId = id.toLongOrNull() ?: return@withContext null
      var isVideo = false
      var isAudio = false
      var durationMs: Long? = null
      var dateTaken = 0L
      var sizeBytes = 0L
      var displayName = "Media $id"
      var filePath = ""

      val projection =
        arrayOf(
          MediaStore.Files.FileColumns._ID,
          MediaStore.Files.FileColumns.MEDIA_TYPE,
          MediaStore.Files.FileColumns.DATE_TAKEN,
          MediaStore.Files.FileColumns.SIZE,
          MediaStore.Files.FileColumns.DISPLAY_NAME,
          MediaStore.Files.FileColumns.DURATION,
          MediaStore.Files.FileColumns.DATA,
          COLUMN_BUCKET_ID,
        )
      val selection = "${MediaStore.Files.FileColumns._ID} = ? AND $MEDIA_TYPE_SELECTION"
      val selectionArgs = arrayOf(id) + MEDIA_TYPE_ARGS
      val resolver: ContentResolver = context.contentResolver
      var foundInFiles = false
      try {
        resolver
          .query(
            MediaStore.Files.getContentUri("external"),
            projection,
            selection,
            selectionArgs,
            null,
          )
          ?.use { cursor ->
            if (cursor.moveToFirst()) {
              val bucketIdx = cursor.getColumnIndex(COLUMN_BUCKET_ID)
              if (bucketIdx >= 0 && !cursor.isNull(bucketIdx)) {
                val bucketId = cursor.getString(bucketIdx)
                if (bucketId != null && bucketId in excludedBucketIds) {
                  return@withContext null
                }
              }
              foundInFiles = true
              val typeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
              val dateIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_TAKEN)
              val sizeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
              val nameIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
              val durIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DURATION)
              val dataIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)

              if (typeIdx >= 0) {
                val mediaType = cursor.getInt(typeIdx)
                isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                isAudio = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO
              }
              if (dateIdx >= 0) dateTaken = cursor.getLong(dateIdx)
              if (sizeIdx >= 0) sizeBytes = cursor.getLong(sizeIdx)
              if (nameIdx >= 0) {
                displayName =
                  cursor.getString(nameIdx)
                    ?: (if (isVideo) "Video $id" else if (isAudio) "Audio $id" else "Photo $id")
              }
              if (durIdx >= 0 && !cursor.isNull(durIdx)) durationMs = cursor.getLong(durIdx)
              if (dataIdx >= 0 && !cursor.isNull(dataIdx)) filePath = cursor.getString(dataIdx) ?: ""
            }
          }
      } catch (e: Exception) {
        Log.e(TAG, "MediaStore.Files query error: ${e.message}")
      }

      if (!foundInFiles) {
        try {
          val imgUri =
            ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, numericId)
          resolver
            .query(
              imgUri,
              arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATA,
              ),
              null,
              null,
              null,
            )
            ?.use { cursor ->
              if (cursor.moveToFirst()) {
                foundInFiles = true
                isVideo = false
                val dateIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                val nameIdx = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val dataIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                if (dateIdx >= 0) dateTaken = cursor.getLong(dateIdx)
                if (sizeIdx >= 0) sizeBytes = cursor.getLong(sizeIdx)
                if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: "Photo $id"
                if (dataIdx >= 0 && !cursor.isNull(dataIdx))
                  filePath = cursor.getString(dataIdx) ?: ""
              }
            }
        } catch (e: Exception) {
          // Fallback ignored
        }
      }

      if (!foundInFiles) {
        try {
          val vidUri =
            ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, numericId)
          resolver
            .query(
              vidUri,
              arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DATE_TAKEN,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.DATA,
              ),
              null,
              null,
              null,
            )
            ?.use { cursor ->
              if (cursor.moveToFirst()) {
                foundInFiles = true
                isVideo = true
                val dateIdx = cursor.getColumnIndex(MediaStore.Video.Media.DATE_TAKEN)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
                val nameIdx = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val durIdx = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                val dataIdx = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                if (dateIdx >= 0) dateTaken = cursor.getLong(dateIdx)
                if (sizeIdx >= 0) sizeBytes = cursor.getLong(sizeIdx)
                if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: "Video $id"
                if (durIdx >= 0 && !cursor.isNull(durIdx)) durationMs = cursor.getLong(durIdx)
                if (dataIdx >= 0 && !cursor.isNull(dataIdx))
                  filePath = cursor.getString(dataIdx) ?: ""
              }
            }
        } catch (e: Exception) {
          // Fallback ignored
        }
      }

      if (!foundInFiles) {
        try {
          val audioUri =
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, numericId)
          resolver
            .query(
              audioUri,
              arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.DATE_MODIFIED,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA,
              ),
              null,
              null,
              null,
            )
            ?.use { cursor ->
              if (cursor.moveToFirst()) {
                foundInFiles = true
                isVideo = false
                isAudio = true
                val dateIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_ADDED)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
                val nameIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val durIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
                val dataIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                // DATE_ADDED is in seconds; the rest of the app uses milliseconds.
                if (dateIdx >= 0) dateTaken = cursor.getLong(dateIdx) * 1000L
                if (sizeIdx >= 0) sizeBytes = cursor.getLong(sizeIdx)
                if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: "Audio $id"
                if (durIdx >= 0 && !cursor.isNull(durIdx)) durationMs = cursor.getLong(durIdx)
                if (dataIdx >= 0 && !cursor.isNull(dataIdx))
                  filePath = cursor.getString(dataIdx) ?: ""
              }
            }
        } catch (e: Exception) {
          // Fallback ignored
        }
      }

      if (!foundInFiles) return@withContext null

      val contentUri =
        when {
          isVideo ->
            ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, numericId)
          isAudio ->
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, numericId)
          else ->
            ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, numericId)
        }

      val asset =
        PhotoAsset(
          id = id,
          contentUri = contentUri,
          dateTaken = if (dateTaken > 0) dateTaken else System.currentTimeMillis(),
          sizeBytes = sizeBytes,
          displayName = displayName,
          isVideo = isVideo,
          isAudio = isAudio,
          durationMs = durationMs,
          filePath = filePath,
        )
      assetCache[id] = asset
      asset
    }

  override suspend fun fetchAssets(ids: List<String>): List<PhotoAsset> =
    withContext(ioDispatcher) { ids.mapNotNull { fetchAsset(it) } }

  override suspend fun fetchAllAssets(): List<PhotoAsset> =
    withContext(ioDispatcher) {
      val removedIds = getRemovedAssetIdentifiers()
      val excludedBucketIds = getExcludedBucketIds()
      val assets = mutableListOf<PhotoAsset>()
      val projection =
        arrayOf(
          MediaStore.Files.FileColumns._ID,
          MediaStore.Files.FileColumns.MEDIA_TYPE,
          MediaStore.Files.FileColumns.DATE_TAKEN,
          MediaStore.Files.FileColumns.DATE_ADDED,
          MediaStore.Files.FileColumns.DATE_MODIFIED,
          MediaStore.Files.FileColumns.SIZE,
          MediaStore.Files.FileColumns.DISPLAY_NAME,
          MediaStore.Files.FileColumns.DURATION,
          MediaStore.Files.FileColumns.DATA,
          COLUMN_BUCKET_ID,
        )
      val selection = MEDIA_TYPE_SELECTION
      val selectionArgs = MEDIA_TYPE_ARGS
      val sortOrder = "${MediaStore.Files.FileColumns.DATE_TAKEN} DESC"
      val resolver: ContentResolver = context.contentResolver
      var scannedCount = 0
      try {
        resolver
          .query(
            MediaStore.Files.getContentUri("external"),
            projection,
            selection,
            selectionArgs,
            sortOrder,
          )
          ?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val typeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val dateCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_TAKEN)
            val dateAddedCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_ADDED)
            val dateModifiedCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
            val sizeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
            val nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val durCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DURATION)
            val bucketCol = cursor.getColumnIndex(COLUMN_BUCKET_ID)
            val dataCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)

            while (cursor.moveToNext()) {
              scannedCount++
              val bucketId =
                if (bucketCol >= 0 && !cursor.isNull(bucketCol)) cursor.getString(bucketCol)
                else null
              if (bucketId != null && bucketId in excludedBucketIds) continue
              val numericId = cursor.getLong(idCol)
              val id = numericId.toString()
              if (id in removedIds) continue
              val mediaType =
                if (typeCol >= 0) cursor.getInt(typeCol)
                else MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
              val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
              val isAudio = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO
              val contentUri =
                when {
                  isVideo ->
                    ContentUris.withAppendedId(
                      MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                      numericId,
                    )
                  isAudio ->
                    ContentUris.withAppendedId(
                      MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                      numericId,
                    )
                  else ->
                    ContentUris.withAppendedId(
                      MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                      numericId,
                    )
                }
              val dateTaken = if (dateCol >= 0) cursor.getLong(dateCol) else 0L
              val dateAdded = if (dateAddedCol >= 0) cursor.getLong(dateAddedCol) else 0L
              val dateModified =
                if (dateModifiedCol >= 0) cursor.getLong(dateModifiedCol) else 0L
              val sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
              val displayName =
                if (nameCol >= 0) {
                  cursor.getString(nameCol)
                    ?: (if (isVideo) "Video $id" else if (isAudio) "Audio $id" else "Photo $id")
                } else (if (isVideo) "Video $id" else if (isAudio) "Audio $id" else "Photo $id")
              val durationMs =
                if (durCol >= 0 && !cursor.isNull(durCol)) cursor.getLong(durCol) else null
              val filePath =
                if (dataCol >= 0 && !cursor.isNull(dataCol)) cursor.getString(dataCol) ?: "" else ""

              val asset =
                PhotoAsset(
                  id = id,
                  contentUri = contentUri,
                  dateTaken =
                    if (dateTaken > 0) dateTaken
                    else if (dateAdded > 0) dateAdded * 1000L
                    else System.currentTimeMillis(),
                  sizeBytes = sizeBytes,
                  displayName = displayName,
                  isVideo = isVideo,
                  isAudio = isAudio,
                  durationMs = durationMs,
                  dateModified = dateModified,
                  filePath = filePath,
                  bucketId = bucketId,
                )
              assetCache[id] = asset
              assets.add(asset)
            }
          }
          if (scannedCount > 0) {
            val presentIds = assets.asSequence().map { it.id }.toHashSet()
            val staleKeys =
              assetCache.keys.filter { key -> key.all { it.isDigit() } && key !in presentIds }
            for (staleKey in staleKeys) {
              assetCache.remove(staleKey)
            }
          }
      } catch (e: Exception) {
        Log.e(TAG, "MediaStore batch query error: ${e.message}")
      }
      if (assets.isEmpty() && scannedCount == 0) {
        val fallbackAssets = mutableListOf<PhotoAsset>()
        try {
          resolver
            .query(
              MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
              arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.BUCKET_ID,
                MediaStore.Images.Media.DATA,
              ),
              null,
              null,
              sortOrder,
            )
            ?.use { cursor ->
              val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
              val dateCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
              val dateModifiedCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
              val sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
              val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
              val bucketCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
              val dataCol = cursor.getColumnIndex(MediaStore.Images.Media.DATA)
              while (cursor.moveToNext()) {
                if (bucketCol >= 0 && !cursor.isNull(bucketCol)) {
                  val bucketId = cursor.getString(bucketCol)
                  if (bucketId != null && bucketId in excludedBucketIds) continue
                }
                val numericId = cursor.getLong(idCol)
                val id = numericId.toString()
                val asset =
                  PhotoAsset(
                    id = id,
                    contentUri =
                      ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        numericId,
                      ),
                    dateTaken =
                      if (dateCol >= 0 && cursor.getLong(dateCol) > 0) cursor.getLong(dateCol)
                      else System.currentTimeMillis(),
                    sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L,
                    displayName =
                      if (nameCol >= 0) cursor.getString(nameCol) ?: "Photo $id" else "Photo $id",
                    isVideo = false,
                    dateModified =
                      if (dateModifiedCol >= 0) cursor.getLong(dateModifiedCol) else 0L,
                    filePath =
                      if (dataCol >= 0 && !cursor.isNull(dataCol)) cursor.getString(dataCol) ?: ""
                      else "",
                  )
                assetCache[id] = asset
                fallbackAssets.add(asset)
              }
            }
        } catch (e: Exception) {
          Log.e(TAG, "MediaStore.Images fetchAllAssets fallback failed: ${e.message}")
        }
        try {
          resolver
            .query(
              MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
              arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DATE_TAKEN,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.BUCKET_ID,
                MediaStore.Video.Media.DATA,
              ),
              null,
              null,
              sortOrder,
            )
            ?.use { cursor ->
              val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
              val dateCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_TAKEN)
              val dateModifiedCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
              val sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
              val nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
              val durCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
              val bucketCol = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_ID)
              val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)
              while (cursor.moveToNext()) {
                if (bucketCol >= 0 && !cursor.isNull(bucketCol)) {
                  val bucketId = cursor.getString(bucketCol)
                  if (bucketId != null && bucketId in excludedBucketIds) continue
                }
                val numericId = cursor.getLong(idCol)
                val id = numericId.toString()
                val asset =
                  PhotoAsset(
                    id = id,
                    contentUri =
                      ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        numericId,
                      ),
                    dateTaken =
                      if (dateCol >= 0 && cursor.getLong(dateCol) > 0) cursor.getLong(dateCol)
                      else System.currentTimeMillis(),
                    sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L,
                    displayName =
                      if (nameCol >= 0) cursor.getString(nameCol) ?: "Video $id" else "Video $id",
                    isVideo = true,
                    durationMs =
                      if (durCol >= 0 && !cursor.isNull(durCol)) cursor.getLong(durCol) else null,
                    dateModified =
                      if (dateModifiedCol >= 0) cursor.getLong(dateModifiedCol) else 0L,
                    filePath =
                      if (dataCol >= 0 && !cursor.isNull(dataCol)) cursor.getString(dataCol) ?: ""
                      else "",
                  )
                assetCache[id] = asset
                fallbackAssets.add(asset)
              }
            }
        } catch (e: Exception) {
          Log.e(TAG, "MediaStore.Video fetchAllAssets fallback failed: ${e.message}")
        }
        try {
          resolver
            .query(
              MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
              arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.DATE_MODIFIED,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.DURATION,
                COLUMN_BUCKET_ID,
                MediaStore.Audio.Media.DATA,
              ),
              null,
              null,
              sortOrder,
            )
            ?.use { cursor ->
              val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
              val dateCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_ADDED)
              val dateModifiedCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
              val sizeCol = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
              val nameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
              val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
              val bucketCol = cursor.getColumnIndex(COLUMN_BUCKET_ID)
              val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
              while (cursor.moveToNext()) {
                if (bucketCol >= 0 && !cursor.isNull(bucketCol)) {
                  val bucketId = cursor.getString(bucketCol)
                  if (bucketId != null && bucketId in excludedBucketIds) continue
                }
                val numericId = cursor.getLong(idCol)
                val id = numericId.toString()
                val asset =
                  PhotoAsset(
                    id = id,
                    contentUri =
                      ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        numericId,
                      ),
                    dateTaken =
                      if (dateCol >= 0 && cursor.getLong(dateCol) > 0) cursor.getLong(dateCol) * 1000L
                      else System.currentTimeMillis(),
                    sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L,
                    displayName =
                      if (nameCol >= 0) cursor.getString(nameCol) ?: "Audio $id" else "Audio $id",
                    isAudio = true,
                    durationMs =
                      if (durCol >= 0 && !cursor.isNull(durCol)) cursor.getLong(durCol) else null,
                    dateModified =
                      if (dateModifiedCol >= 0) cursor.getLong(dateModifiedCol) else 0L,
                    filePath =
                      if (dataCol >= 0 && !cursor.isNull(dataCol)) cursor.getString(dataCol) ?: ""
                      else "",
                  )
                assetCache[id] = asset
                fallbackAssets.add(asset)
              }
            }
        } catch (e: Exception) {
          Log.e(TAG, "MediaStore.Audio fetchAllAssets fallback failed: ${e.message}")
        }
        fallbackAssets.sortByDescending { it.dateTaken }
        assets.addAll(fallbackAssets.filterNot { it.id in removedIds })
      }
      assets
    }

  override suspend fun loadKeyframes(asset: PhotoAsset, targetDimension: Int): List<Bitmap> =
    withContext(ioDispatcher) {
      if (!asset.isVideo) {
        return@withContext loadBitmap(asset, targetDimension)?.let { listOf(it) } ?: emptyList()
      }
      val frames = ArrayList<Bitmap>()
      try {
        extractVideoKeyframes(asset, targetDimension) { frames += it }
      } catch (t: Throwable) {
        frames.forEach { it.recycle() }
        throw t
      }
      if (targetDimension > 0) {
        frames.firstOrNull()?.let { bitmapLruCache.put("${asset.id}_$targetDimension", it) }
      }
      frames
    }

  override suspend fun loadKeyframeImages(
    asset: PhotoAsset,
    targetDimension: Int,
  ): List<ByteArray> =
    withContext(ioDispatcher) {
      if (!asset.isVideo) {
        // A single photo: loadBitmap may return a shared cached bitmap, so never recycle it.
        val bitmap = loadBitmap(asset, targetDimension) ?: return@withContext emptyList()
        return@withContext listOf(ImageUtils.encodeTga(bitmap))
      }
      // Encode and release each frame before decoding the next; only the TGA buffers need to
      // survive for the embedder.
      val images = ArrayList<ByteArray>()
      extractVideoKeyframes(asset, targetDimension) { frame ->
        try {
          images += ImageUtils.encodeTga(frame)
        } finally {
          frame.recycle()
        }
      }
      images
    }

  /**
   * Streams sampled keyframes to [onFrame], holding only the frame being compared with the next.
   * The callback owns and recycles each frame.
   */
  private suspend fun extractVideoKeyframes(
    asset: PhotoAsset,
    targetDimension: Int = 1024,
    onFrame: suspend (Bitmap) -> Unit,
  ): Unit =
    withContext(ioDispatcher) {
      val retriever = MediaMetadataRetriever()
      var pending: Bitmap? = null
      var emitted = 0
      try {
        if (
          asset.contentUri.scheme == "file" || asset.contentUri.toString().startsWith("file://")
        ) {
          val filePath = asset.contentUri.path ?: asset.contentUri.schemeSpecificPart
          retriever.setDataSource(filePath)
        } else {
          retriever.setDataSource(context, asset.contentUri)
        }

        val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
        val durationMs = durationStr?.toLongOrNull() ?: (asset.durationMs ?: 0L)

        // Hold one frame back so a run of identical frames is collapsed to one.
        suspend fun emit(frame: Bitmap) {
          val previous = pending
          if (previous != null && previous.sameAs(frame)) {
            frame.recycle()
            return
          }
          pending = frame
          emitted++
          previous?.let { onFrame(it) }
        }

        if (durationMs <= 0L) {
          retriever.frameAtTime(0L, targetDimension)?.let { emit(it) }
        } else {
          val frameCount = MediaWindowPlanner.keyframeCountFor(durationMs)
          for (index in 0 until frameCount) {
            val timeUs = MediaWindowPlanner.keyframeTimeUs(index, frameCount, durationMs)
            retriever.frameAtTime(timeUs, targetDimension)?.let { emit(it) }
          }
          Log.d(TAG, "Extracted $emitted/$frameCount keyframes for video ${asset.id}")
        }
        pending?.let { onFrame(it); pending = null }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(
          TAG,
          "Error extracting keyframes from video ${asset.id}: ${e.javaClass.simpleName}: ${e.message}",
        )
        pending?.recycle()
        pending = null
        if (emitted == 0) {
          // Only substitute an opening frame when the extractor produced nothing; mixing a
          // fallback into an already-delivered sequence would misrepresent the clip.
          loadBitmap(asset, targetDimension)?.copy(Bitmap.Config.ARGB_8888, false)?.let {
            onFrame(it)
          }
        }
      } finally {
        pending?.recycle()
        try {
          retriever.release()
        } catch (e: Exception) {
          // Ignored
        }
      }
    }

  /** Extracts a frame near [timeUs], scaled to [targetDimension] pixels when positive. */
  private fun MediaMetadataRetriever.frameAtTime(timeUs: Long, targetDimension: Int): Bitmap? =
    if (targetDimension > 0) {
      getScaledFrameAtTime(
        timeUs,
        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
        targetDimension,
        targetDimension,
      ) ?: getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    } else {
      getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    }

  override suspend fun loadAudioWindows(asset: PhotoAsset): AudioLoadResult =
    withContext(ioDispatcher) {
      // An unreadable duration is treated as a full-coverage plan: reads that reach past the real
      // end of the file simply come back empty.
      val durationMs =
        resolveAudioDurationMs(asset).takeIf { it > 0 }
          ?: MediaWindowPlanner.AUDIO_FULL_COVERAGE_MAX_MS
      val plannedWindows = MediaWindowPlanner.planAudioWindows(durationMs)
      if (plannedWindows.isEmpty()) return@withContext AudioLoadResult()

      // Some downloads are FLAC inside a fragmented MP4 that the platform extractor cannot even
      // describe. Media3 parses those containers, so rebuild them as a plain .flac and retry.
      var repairedFile: File? = null
      val extractor =
        AudioFileExtractor.createOrNull(context, asset)
          ?: run {
            repairedFile = FlacInMp4Repair.repairToCache(context, asset)
            repairedFile?.let { AudioFileExtractor.createOrNull(it, asset.id) }
          }
      if (extractor == null) {
        Log.w(TAG, "Could not open the audio track of ${asset.id}; no windows extracted")
        repairedFile?.delete()
        return@withContext AudioLoadResult(failureReason = UNREADABLE_AUDIO_REASON)
      }
      try {
        val windows = mutableListOf<AudioWindow>()
        var silentCount = 0
        for ((startMs, endMs) in plannedWindows) {
          val samples = extractor.readWindow(startMs, endMs) ?: continue
          if (MediaWindowPlanner.isSilentAudio(samples)) {
            silentCount++
            continue
          }
          windows.add(AudioWindow(startMs, endMs, samples))
        }
        val silentSuffix = if (silentCount > 0) " ($silentCount silent)" else ""
        Log.d(
          TAG,
          "Extracted ${windows.size}/${plannedWindows.size} audio windows for ${asset.id}$silentSuffix",
        )
        AudioLoadResult(windows = windows)
      } finally {
        extractor.close()
        repairedFile?.delete()
      }
    }

  /** Duration of [asset] in ms, preferring MediaStore metadata and reading the file otherwise. */
  private fun resolveAudioDurationMs(asset: PhotoAsset): Long {
    asset.durationMs?.takeIf { it > 0 }?.let {
      return it
    }
    val retriever = MediaMetadataRetriever()
    return try {
      if (asset.contentUri.scheme == "file") {
        retriever.setDataSource(asset.contentUri.path ?: asset.contentUri.schemeSpecificPart)
      } else {
        retriever.setDataSource(context, asset.contentUri)
      }
      retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (e: Exception) {
      0L
    } finally {
      try {
        retriever.release()
      } catch (e: Exception) {
        // Ignored
      }
    }
  }

  /** Best-effort album artwork for an audio asset: MediaStore's thumbnail, then embedded art. */
  private fun loadAudioArtwork(
    asset: PhotoAsset,
    targetDimension: Int,
    signal: CancellationSignal,
  ): Bitmap? {
    // Most audio files have no artwork at all. Without this, every scroll pass retries both the
    // MediaStore lookup and the metadata read for each of them.
    if (asset.id in assetsWithoutAudioArtwork) return null
    if (asset.contentUri.scheme == "content") {
      try {
        return context.contentResolver.loadThumbnail(
          asset.contentUri,
          Size(maxOf(1, targetDimension), maxOf(1, targetDimension)),
          signal,
        )
      } catch (e: OperationCanceledException) {
        throw e
      } catch (e: Exception) {
        // Fall through to the embedded picture.
      }
    }
    val retriever = MediaMetadataRetriever()
    return try {
      if (
        asset.contentUri.scheme == "file" || asset.contentUri.toString().startsWith("file://")
      ) {
        retriever.setDataSource(asset.contentUri.path ?: asset.contentUri.schemeSpecificPart)
      } else {
        retriever.setDataSource(context, asset.contentUri)
      }
      val picture = retriever.embeddedPicture
      if (picture == null || picture.isEmpty()) {
        assetsWithoutAudioArtwork.add(asset.id)
        return null
      }
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
      val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
      val sampleSize =
        if (targetDimension > 0 && maxDim > targetDimension) {
          maxOf(1, maxDim / targetDimension)
        } else {
          1
        }
      val decoded =
        BitmapFactory.decodeByteArray(
          picture,
          0,
          picture.size,
          BitmapFactory.Options().apply { inSampleSize = sampleSize },
        )
      if (decoded == null) {
        assetsWithoutAudioArtwork.add(asset.id)
        return null
      }
      val scaled = decoded.scaleDownTo(targetDimension)
      if (scaled !== decoded) decoded.recycle()
      scaled
    } catch (e: OperationCanceledException) {
      throw e
    } catch (e: Exception) {
      null
    } finally {
      try {
        retriever.release()
      } catch (e: Exception) {
        // Ignored
      }
    }
  }

  override suspend fun loadBitmap(asset: PhotoAsset, targetDimension: Int): Bitmap? {
    val cacheKey = "${asset.id}_$targetDimension"
    cachedBitmap(cacheKey)?.let { return it }
    if (targetDimension > 0) {
      for (dim in FALLBACK_DIMENSIONS) {
        if (dim < targetDimension) continue
        val fallbackCached = cachedBitmap("${asset.id}_$dim") ?: continue
        val scaled =
          if (maxOf(fallbackCached.width, fallbackCached.height) > targetDimension) {
            withContext(ioDispatcher) { fallbackCached.scaleDownTo(targetDimension) }
          } else {
            fallbackCached
          }
        if (scaled !== fallbackCached) {
          bitmapLruCache.put(cacheKey, scaled)
        }
        return scaled
      }
    }

    val decodedBitmap =
      try {
        withContext(ioDispatcher) {
          val signal = CancellationSignal()
          val handle = coroutineContext.job.invokeOnCompletion { signal.cancel() }
          try {
            thumbnailPermits.withPermit { decodeBitmapBlocking(asset, targetDimension, signal) }
          } finally {
            handle.dispose()
            signal.cancel()
          }
        }
      } catch (e: OperationCanceledException) {
        // The tile left the viewport and its cancellation signal stopped the binder call.
        null
      }
    val bitmap =
      if (decodedBitmap != null && targetDimension > 0 &&
        maxOf(decodedBitmap.width, decodedBitmap.height) > targetDimension
      ) {
        withContext(ioDispatcher) {
          decodedBitmap.scaleDownTo(targetDimension).also { scaled ->
            if (scaled !== decodedBitmap) decodedBitmap.recycle()
          }
        }
      } else {
        decodedBitmap
      }
    if (bitmap != null) {
      bitmapLruCache.put(cacheKey, bitmap)
    }
    return bitmap
  }

  /**
   * The blocking part of [loadBitmap]: audio art, a video frame, a local file, or a content image.
   *
   * Runs on the IO dispatcher under the shared thumbnail semaphore; [signal] cancels the binder
   * call when the requesting coroutine is cancelled (a tile that flew past during a fling).
   */
  private fun decodeBitmapBlocking(
    asset: PhotoAsset,
    targetDimension: Int,
    signal: CancellationSignal,
  ): Bitmap? {
    if (asset.isAudio) {
      return loadAudioArtwork(asset, targetDimension, signal)
    }

    if (asset.isVideo) {
      if (asset.contentUri.scheme == "content") {
        try {
          return context.contentResolver.loadThumbnail(
            asset.contentUri,
            Size(maxOf(1, targetDimension), maxOf(1, targetDimension)),
            signal,
          )
        } catch (e: OperationCanceledException) {
          throw e
        } catch (e: Exception) {
          // Fall back to MediaMetadataRetriever
        }
      }
      val retriever = MediaMetadataRetriever()
      return try {
        if (
          asset.contentUri.scheme == "file" ||
            asset.contentUri.toString().startsWith("file://")
        ) {
          val filePath = asset.contentUri.path ?: asset.contentUri.schemeSpecificPart
          retriever.setDataSource(filePath)
        } else {
          retriever.setDataSource(context, asset.contentUri)
        }
        if (targetDimension > 0) {
          retriever.getScaledFrameAtTime(
            0L,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            targetDimension,
            targetDimension,
          ) ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } else {
          retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
      } catch (e: Exception) {
        Log.e(TAG, "Error loading video thumbnail: ${asset.id}, ${e.message}")
        null
      } finally {
        try {
          retriever.release()
        } catch (e: Exception) {
          // Ignored
        }
      }
    }

    if (asset.contentUri.scheme == "file" || asset.contentUri.toString().startsWith("file://")) {
      val filePath = asset.contentUri.path ?: asset.contentUri.schemeSpecificPart
      return try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, options)
        val maxDim = maxOf(options.outWidth, options.outHeight)
        var sampleSize = 1
        if (maxDim > targetDimension && targetDimension > 0) {
          sampleSize = maxOf(1, maxDim / targetDimension)
        }
        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        BitmapFactory.decodeFile(filePath, decodeOptions)
      } catch (e: Exception) {
        Log.e(TAG, "Error loading file bitmap: $filePath, ${e.message}")
        null
      }
    }

    return try {
      val source = ImageDecoder.createSource(context.contentResolver, asset.contentUri)
      ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val size = info.size
        val maxDim = maxOf(size.width, size.height)
        if (targetDimension > 0 && maxDim > targetDimension) {
          val scale = targetDimension.toFloat() / maxDim
          decoder.setTargetSize(
            maxOf(1, (size.width * scale).toInt()),
            maxOf(1, (size.height * scale).toInt()),
          )
        }
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
      }
    } catch (e: Exception) {
      try {
        context.contentResolver.loadThumbnail(
          asset.contentUri,
          Size(maxOf(1, targetDimension), maxOf(1, targetDimension)),
          signal,
        )
      } catch (e2: OperationCanceledException) {
        throw e2
      } catch (e2: Exception) {
        null
      }
    }
  }

  /** Keeps cached media frames close to their displayed size instead of uploading oversized ones. */
  private fun Bitmap.scaleDownTo(targetDimension: Int): Bitmap {
    if (targetDimension <= 0 || maxOf(width, height) <= targetDimension) return this
    val scale = targetDimension.toFloat() / maxOf(width, height)
    return try {
      Bitmap.createScaledBitmap(
        this,
        maxOf(1, (width * scale).toInt()),
        maxOf(1, (height * scale).toInt()),
        true,
      )
    } catch (e: IllegalArgumentException) {
      // Some providers may return a hardware bitmap that cannot be scaled by the platform API.
      Log.w(TAG, "Could not scale cached bitmap: ${e.message}")
      this
    }
  }

  override suspend fun createAssetFromUri(uri: Uri): PhotoAsset =
    withContext(ioDispatcher) {
      val uriString = uri.toString()
      val fetched = extractMediaStoreId(uri)?.let { fetchAsset(it) }
      if (fetched != null) {
        return@withContext fetched.copy(
          id = uriString,
          contentUri = if ("picker" in uriString) fetched.contentUri else uri,
        )
      }
      var isVideo = false
      var isAudio = false
      var durationMs: Long? = null
      var displayName = uri.lastPathSegment ?: "Media"

      try {
        val mimeType = context.contentResolver.getType(uri)
        if (mimeType != null) {
          isVideo = mimeType.startsWith("video/")
          isAudio = mimeType.startsWith("audio/")
        }
      } catch (e: Exception) {
        // Fallback to URI analysis
      }

      if (!isVideo) {
        isVideo =
          uriString.contains("/video/") ||
            listOf(".mp4", ".mov", ".mkv", ".webm", ".3gp").any {
              uriString.endsWith(it, ignoreCase = true)
            }
      }

      if (!isAudio) {
        isAudio =
          uriString.contains("/audio/") ||
            listOf(".mp3", ".m4a", ".aac", ".wav", ".ogg", ".opus", ".flac", ".amr").any {
              uriString.endsWith(it, ignoreCase = true)
            }
      }

      try {
        context.contentResolver
          .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
          ?.use { cursor ->
            if (cursor.moveToFirst()) {
              val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
              if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                cursor.getString(nameIdx)?.let { displayName = it }
              }
            }
          }
      } catch (e: Exception) {
        // Fallback
      }

      if (isVideo || isAudio) {
        try {
          val retriever = MediaMetadataRetriever()
          try {
            retriever.setDataSource(context, uri)
            val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            durationMs = durStr?.toLongOrNull()
          } finally {
            retriever.release()
          }
        } catch (e: Exception) {
          // Ignored
        }
      }

      PhotoAsset(
        id = uri.toString(),
        contentUri = uri,
        dateTaken = System.currentTimeMillis(),
        displayName = displayName,
        isVideo = isVideo,
        isAudio = isAudio,
        durationMs = durationMs,
      )
    }

  @Suppress("unused")
  private fun manufacturerLabel(): String =
    "${Build.MANUFACTURER.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }} ${Build.MODEL}"
}
