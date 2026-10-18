/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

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
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import android.util.LruCache
import android.util.Size
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "PhotoLibraryService"
private const val PREFS_NAME = "media_search_library_prefs"
private const val KEY_REMOVED_ASSET_IDS = "removed_asset_ids"
private const val KEY_EXCLUDED_BUCKET_IDS = "excluded_bucket_ids"
private const val COLUMN_BUCKET_ID = "bucket_id"
private const val COLUMN_BUCKET_DISPLAY_NAME = "bucket_display_name"
/** Duration (minutes) at which a video's keyframe count curve reaches half of its headroom. */
private const val KEYFRAME_COUNT_HALF_SATURATION_MINUTES = 14.0
/** Fewest keyframes sampled from a video with a known duration. */
private const val MIN_VIDEO_KEYFRAMES = 2
/** Most keyframes sampled from any single video. */
private const val MAX_VIDEO_KEYFRAMES = 10

data class PhotoAsset(
  val id: String,
  val contentUri: Uri,
  val dateTaken: Long,
  val sizeBytes: Long = 0L,
  val displayName: String = "",
  val isVideo: Boolean = false,
  val durationMs: Long? = null,
  /** Absolute file path reported by MediaStore, when available. */
  val filePath: String = "",
)

/** A device media folder (MediaStore "bucket") with its asset counts. */
data class MediaBucket(
  val id: String,
  val displayName: String,
  val imageCount: Int,
  val videoCount: Int,
) {
  val totalCount: Int
    get() = imageCount + videoCount
}

/** Service interface for accessing photos, videos, and metadata from the device photo library. */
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
   * number of keyframes (2–10) with denser sampling near the start and the end of the video than
   * in the middle.
   */
  suspend fun loadKeyframes(asset: PhotoAsset, targetDimension: Int = 1024): List<Bitmap> =
    loadBitmap(asset, targetDimension)?.let { listOf(it) } ?: emptyList()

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
    private val FALLBACK_DIMENSIONS = listOf(1024, 512, 256)

    // Shared across service instances so background workers and UI view models share
    // in-memory asset metadata without redundant disk/MediaStore queries.
    private val assetCache = ConcurrentHashMap<String, PhotoAsset>()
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
      val buckets = LinkedHashMap<String, Triple<String, Int, Int>>()
      val projection =
        arrayOf(
          COLUMN_BUCKET_ID,
          COLUMN_BUCKET_DISPLAY_NAME,
          MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
      val selection =
        "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?"
      val selectionArgs =
        arrayOf(
          MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
          MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
      try {
        context.contentResolver
          .query(
            MediaStore.Files.getContentUri("external"),
            projection,
            selection,
            selectionArgs,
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
              val isVideo =
                typeCol >= 0 &&
                  cursor.getInt(typeCol) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
              val current = buckets[bucketId] ?: Triple(name, 0, 0)
              buckets[bucketId] =
                if (isVideo) {
                  Triple(current.first, current.second, current.third + 1)
                } else {
                  Triple(current.first, current.second + 1, current.third)
                }
            }
          }
      } catch (e: Exception) {
        Log.e(TAG, "MediaStore bucket query failed: ${e.message}")
      }
      buckets
        .map { (id, counts) ->
          MediaBucket(
            id = id,
            displayName = counts.first,
            imageCount = counts.second,
            videoCount = counts.third,
          )
        }
        .sortedBy { it.displayName.lowercase(Locale.getDefault()) }
    }

  override suspend fun fetchAssetIdsInBuckets(bucketIds: Set<String>): List<String> =
    withContext(ioDispatcher) {
      if (bucketIds.isEmpty()) return@withContext emptyList()
      val ids = mutableListOf<String>()
      val placeholders = bucketIds.joinToString(",") { "?" }
      val selection =
        "(${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?) " +
          "AND $COLUMN_BUCKET_ID IN ($placeholders)"
      val selectionArgs =
        arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
          ) + bucketIds.toList()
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
    val selection =
      "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?"
    val selectionArgs =
      arrayOf(
        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
      )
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
      val imageVideoIds = mutableListOf<Pair<Long, Long>>()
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
              imageVideoIds.add(id to dateTaken)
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
              imageVideoIds.add(id to dateTaken)
            }
          }
      } catch (e: Exception) {
        Log.e(TAG, "MediaStore.Video query fallback failed: ${e.message}")
      }
      imageVideoIds.sortByDescending { it.second }
      ids.addAll(imageVideoIds.map { it.first.toString() }.distinct().filter { it !in removedIds })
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

      assetCache[id]?.let {
        return@withContext it
      }

      val numericId = id.toLongOrNull() ?: return@withContext null
      var isVideo = false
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
      val selection =
        "${MediaStore.Files.FileColumns._ID} = ? AND (${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?)"
      val selectionArgs =
        arrayOf(
          id,
          MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
          MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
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
                isVideo = cursor.getInt(typeIdx) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
              }
              if (dateIdx >= 0) dateTaken = cursor.getLong(dateIdx)
              if (sizeIdx >= 0) sizeBytes = cursor.getLong(sizeIdx)
              if (nameIdx >= 0) {
                displayName =
                  cursor.getString(nameIdx) ?: (if (isVideo) "Video $id" else "Photo $id")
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

      if (!foundInFiles) return@withContext null

      val contentUri =
        if (isVideo) {
          ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, numericId)
        } else {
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
          MediaStore.Files.FileColumns.SIZE,
          MediaStore.Files.FileColumns.DISPLAY_NAME,
          MediaStore.Files.FileColumns.DURATION,
          MediaStore.Files.FileColumns.DATA,
          COLUMN_BUCKET_ID,
        )
      val selection =
        "${MediaStore.Files.FileColumns.MEDIA_TYPE} = ? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?"
      val selectionArgs =
        arrayOf(
          MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
          MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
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
            val sizeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
            val nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val durCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DURATION)
            val bucketCol = cursor.getColumnIndex(COLUMN_BUCKET_ID)
            val dataCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)

            while (cursor.moveToNext()) {
              scannedCount++
              if (bucketCol >= 0 && !cursor.isNull(bucketCol)) {
                val bucketId = cursor.getString(bucketCol)
                if (bucketId != null && bucketId in excludedBucketIds) continue
              }
              val numericId = cursor.getLong(idCol)
              val id = numericId.toString()
              if (id in removedIds) continue
              val isVideo =
                if (typeCol >= 0) {
                  cursor.getInt(typeCol) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                } else false
              val contentUri =
                if (isVideo) {
                  ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, numericId)
                } else {
                  ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    numericId,
                  )
                }
              val dateTaken = if (dateCol >= 0) cursor.getLong(dateCol) else 0L
              val sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
              val displayName =
                if (nameCol >= 0) {
                  cursor.getString(nameCol) ?: (if (isVideo) "Video $id" else "Photo $id")
                } else (if (isVideo) "Video $id" else "Photo $id")
              val durationMs =
                if (durCol >= 0 && !cursor.isNull(durCol)) cursor.getLong(durCol) else null
              val filePath =
                if (dataCol >= 0 && !cursor.isNull(dataCol)) cursor.getString(dataCol) ?: "" else ""

              val asset =
                PhotoAsset(
                  id = id,
                  contentUri = contentUri,
                  dateTaken = if (dateTaken > 0) dateTaken else System.currentTimeMillis(),
                  sizeBytes = sizeBytes,
                  displayName = displayName,
                  isVideo = isVideo,
                  durationMs = durationMs,
                  filePath = filePath,
                )
              assetCache[id] = asset
              assets.add(asset)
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
        fallbackAssets.sortByDescending { it.dateTaken }
        assets.addAll(fallbackAssets.filterNot { it.id in removedIds })
      }
      assets
    }

  override suspend fun loadKeyframes(asset: PhotoAsset, targetDimension: Int): List<Bitmap> =
    withContext(ioDispatcher) {
      if (asset.isVideo) {
        extractVideoKeyframes(asset, targetDimension)
      } else {
        loadBitmap(asset, targetDimension)?.let { listOf(it) } ?: emptyList()
      }
    }

  private suspend fun extractVideoKeyframes(
    asset: PhotoAsset,
    targetDimension: Int = 1024,
  ): List<Bitmap> =
    withContext(ioDispatcher) {
      val retriever = MediaMetadataRetriever()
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

        val keyframes = mutableListOf<Bitmap>()
        if (durationMs <= 0L) {
          // Unknown duration: fall back to a single opening frame.
          retriever.frameAtTime(0L, targetDimension)?.let { keyframes.add(it) }
        } else {
          val frameCount = keyframeCountFor(durationMs)
          for (index in 0 until frameCount) {
            val timeUs = keyframeTimeUs(index, frameCount, durationMs)
            val frame = retriever.frameAtTime(timeUs, targetDimension) ?: continue
            // OPTION_CLOSEST_SYNC can return the same frame for nearby times; skip consecutive
            // duplicates, which also collapses videos showing a single static frame.
            if (keyframes.lastOrNull()?.sameAs(frame) != true) {
              keyframes.add(frame)
            }
          }
          Log.d(TAG, "Extracted ${keyframes.size}/$frameCount keyframes for video ${asset.id}")
        }
        if (targetDimension > 0) {
          keyframes.firstOrNull()?.let { bitmapLruCache.put("${asset.id}_$targetDimension", it) }
        }
        keyframes
      } catch (e: Exception) {
        Log.e(
          TAG,
          "Error extracting keyframes from video ${asset.id}: ${e.javaClass.simpleName}: ${e.message}",
        )
        loadBitmap(asset, targetDimension)?.let { listOf(it) } ?: emptyList()
      } finally {
        try {
          retriever.release()
        } catch (e: Exception) {
          // Ignored
        }
      }
    }

  /**
   * Returns how many keyframes to sample from a video of [durationMs]: a smooth saturating curve
   * that yields [MIN_VIDEO_KEYFRAMES] for very short clips, about 3 for a 1–3 minute video, and
   * approaches [MAX_VIDEO_KEYFRAMES] for very long ones.
   */
  private fun keyframeCountFor(durationMs: Long): Int {
    val minutes = durationMs / 60_000.0
    val target =
      MIN_VIDEO_KEYFRAMES +
        (MAX_VIDEO_KEYFRAMES - MIN_VIDEO_KEYFRAMES) * minutes /
          (minutes + KEYFRAME_COUNT_HALF_SATURATION_MINUTES)
    return target.roundToInt().coerceIn(MIN_VIDEO_KEYFRAMES, MAX_VIDEO_KEYFRAMES)
  }

  /**
   * Timestamp (µs) of the keyframe at [index] out of [count] for a video of [durationMs].
   *
   * The first frame is pinned to the very start and the last to half a second before the end,
   * matching the original sampling. The frames in between are spread across evenly spaced
   * quantiles of the arcsine distribution, whose U-shaped density clusters them toward both ends
   * of the video (title cards, outros) instead of bridging the middle uniformly.
   */
  private fun keyframeTimeUs(index: Int, count: Int, durationMs: Long): Long {
    val durationUs = durationMs * 1000L
    return when (index) {
      0 -> 0L
      count - 1 -> maxOf(0L, durationUs - 500_000L)
      else -> {
        val u = index.toDouble() / (count - 1)
        val sine = sin(PI * u / 2.0)
        (durationUs * sine * sine).toLong()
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

  override suspend fun loadBitmap(asset: PhotoAsset, targetDimension: Int): Bitmap? {
    val cacheKey = "${asset.id}_$targetDimension"
    bitmapLruCache.get(cacheKey)?.let {
      return it
    }
    if (targetDimension > 0) {
      for (dim in FALLBACK_DIMENSIONS) {
        if (dim >= targetDimension) {
          val fallbackCached = bitmapLruCache.get("${asset.id}_$dim")
          if (fallbackCached != null) {
            return fallbackCached
          }
        }
      }
    }

    val bitmap =
      withContext(ioDispatcher) {
        if (asset.isVideo) {
          if (asset.contentUri.scheme == "content") {
            try {
              return@withContext context.contentResolver.loadThumbnail(
                asset.contentUri,
                Size(targetDimension, targetDimension),
                null,
              )
            } catch (e: Exception) {
              // Fall back to MediaMetadataRetriever
            }
          }
          val retriever = MediaMetadataRetriever()
          return@withContext try {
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

        if (
          asset.contentUri.scheme == "file" || asset.contentUri.toString().startsWith("file://")
        ) {
          val filePath = asset.contentUri.path ?: asset.contentUri.schemeSpecificPart
          return@withContext try {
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

        try {
          val source = ImageDecoder.createSource(context.contentResolver, asset.contentUri)
          ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val size = info.size
            val maxDim = maxOf(size.width, size.height)
            if (maxDim > targetDimension) {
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
              Size(targetDimension, targetDimension),
              null,
            )
          } catch (e2: Exception) {
            null
          }
        }
      }
    if (bitmap != null) {
      bitmapLruCache.put(cacheKey, bitmap)
    }
    return bitmap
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
      var durationMs: Long? = null
      var displayName = uri.lastPathSegment ?: "Media"

      try {
        val mimeType = context.contentResolver.getType(uri)
        if (mimeType != null) {
          isVideo = mimeType.startsWith("video/")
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

      if (isVideo) {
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
        durationMs = durationMs,
      )
    }

  @Suppress("unused")
  private fun manufacturerLabel(): String =
    "${Build.MANUFACTURER.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }} ${Build.MODEL}"
}
