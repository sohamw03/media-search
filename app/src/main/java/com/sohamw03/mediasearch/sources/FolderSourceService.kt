package com.sohamw03.mediasearch.sources

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import android.os.storage.StorageManager
import android.util.Log
import com.sohamw03.mediasearch.common.isAllFilesGranted
import com.sohamw03.mediasearch.documents.DocumentFormats
import com.sohamw03.mediasearch.photolibrary.DefaultPhotoLibraryService
import com.sohamw03.mediasearch.photolibrary.PhotoLibraryService
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "FolderSourceService"

/** Deepest directory level that still becomes a tile; deeper folders are walked only on demand. */
private const val MAX_TILE_DEPTH = 6

/** One folder the user can turn on. Prefixing the volume keeps the same path unique per volume. */
internal const val PRIMARY_VOLUME_ID = "primary"

/** Files handed to the platform scanner per call; a folder can contribute all of them. */
private const val MAX_SCAN_FILES = 2000

/**
 * A folder tile in the single sources screen.
 *
 * [key] is the persisted identity (`<volumeId>:<relativePath>`), which is also the SAF document-id
 * form, so a file's folder and its old tree-based document URI stay derivable from one string.
 * Counts are informational: media counts come from MediaStore, document counts from the walk.
 */
data class FolderTile(
  val key: String,
  val volumeId: String,
  val relativePath: String,
  val name: String,
  /** Shown under the name only when two tiles share a leaf name; null otherwise. */
  val pathLine: String? = null,
  val imageCount: Int = 0,
  val videoCount: Int = 0,
  val audioCount: Int = 0,
  val documentCount: Int = 0,
)

/**
 * Result of a folder walk.
 *
 * [unreadableKeys] lists the folders that exist but could not be listed, so a caller can tell a
 * read failure from an empty device.
 */
data class FolderScanResult(
  val tiles: List<FolderTile> = emptyList(),
  val unreadableKeys: List<String> = emptyList(),
)

/**
 * Owns the unified folder list: the File-API walk, the tile model, and the persisted On/Off set.
 *
 * There is no MediaStore dependency for the folder set. MediaStore cannot be trusted to reveal
 * every folder (a `.nomedia` marker or an unscanned directory hides its rows), and documents are
 * walked from the file system anyway, so one walk is the single source of truth. Media counts are
 * merged in from [PhotoLibraryService] for the tile subtitles.
 */
class FolderSourceService(
  context: Context,
  private val photoLibraryService: PhotoLibraryService = DefaultPhotoLibraryService(context),
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val appContext = context.applicationContext

  private val volumes: List<StorageVolumeRoot> by lazy { discoverVolumes() }
  @Volatile private var cachedScanResult: FolderScanResult? = null

  /** Whether All files access is currently granted. */
  fun hasStorageAccess(): Boolean = isAllFilesGranted()

  /** Folder keys the user turned on, in persisted form. */
  suspend fun enabledKeys(): Set<String> = withContext(ioDispatcher) {
    SourcePreferences.enabledKeys(appContext)
  }

  /** Replaces the persisted On set. Callers stage their changes in memory first. */
  suspend fun setEnabledKeys(keys: Set<String>) = withContext(ioDispatcher) {
    SourcePreferences.writeEnabledKeys(appContext, keys)
  }

  /** Walks every volume and merges MediaStore media counts into the tiles. */
  suspend fun loadTiles(forceRefresh: Boolean = false): FolderScanResult = withContext(ioDispatcher) {
    if (!hasStorageAccess()) {
      cachedScanResult = null
    } else if (!forceRefresh) {
      cachedScanResult?.let { return@withContext it }
    }
    SourceMigration.runIfNeeded(appContext, ioDispatcher)
    val scan = scanBlocking()
    // MediaStore counts are independent of the walk: a directory the walk could not read still
    // has rows in MediaStore, and its tile counts should not drop to zero because of it.
    val counts =
      if (hasStorageAccess()) photoLibraryService.fetchFolderMediaCounts() else emptyMap()
    var tiles =
      scan.tiles.map { tile ->
        val media = counts[tile.key]
        // A folder the walk found may have no MediaStore rows yet (fresh files, a .nomedia
        // folder); its walk counts are the only truth then, so they must not be zeroed.
        tile.copy(
          imageCount = media?.imageCount ?: tile.imageCount,
          videoCount = media?.videoCount ?: tile.videoCount,
          audioCount = media?.audioCount ?: tile.audioCount,
        )
      }
    // A folder MediaStore knows about but the walk missed (an unreadable parent, a volume that
    // moved) still has to be reachable, or its files would silently drop out of search.
    val walked = tiles.mapTo(HashSet()) { it.key }
    val missing = counts.keys.filterNot { it in walked }
    if (missing.isNotEmpty()) {
      for (key in missing) {
        val split = splitFolderKey(key) ?: continue
        if (volumes.none { it.id == split.first }) continue
        tiles +=
          FolderTile(
            key = key,
            volumeId = split.first,
            relativePath = split.second,
            name = split.second.substringAfterLast('/').ifBlank { "Loose files" },
            imageCount = counts[key]?.imageCount ?: 0,
            videoCount = counts[key]?.videoCount ?: 0,
            audioCount = counts[key]?.audioCount ?: 0,
          )
      }
    }
    finishTiles(tiles, scan.unreadableKeys).also {
      if (hasStorageAccess()) cachedScanResult = it
    }
  }

  /** Walks the folder list without MediaStore counts, used to expand legacy roots. */
  suspend fun scan(): FolderScanResult = withContext(ioDispatcher) {
    val scan = scanBlocking()
    finishTiles(scan.tiles, scan.unreadableKeys)
  }

  /**
   * Asks the platform scanner to insert MediaStore rows for media files in [folderKeys] that have
   * none yet (fresh files in a `.nomedia` folder). Fire and forget: Apply must not wait on it.
   */
  suspend fun scanForMedia(folderKeys: Collection<String>) {
    if (!hasStorageAccess() || folderKeys.isEmpty()) return
    withContext(ioDispatcher) {
      val paths = mutableListOf<String>()
      for (key in folderKeys) {
        if (paths.size >= MAX_SCAN_FILES) break
        val dir = resolveFolder(key) ?: continue
        val files = runCatching { dir.listFiles() }.getOrNull() ?: continue
        for (file in files) {
          if (file.isFile && mediaKindOfFile(file.name) != null) paths += file.absolutePath
          if (paths.size >= MAX_SCAN_FILES) break
        }
      }
      if (paths.isEmpty()) return@withContext
      try {
        // A null callback keeps this asynchronous; the old manual-root code waited up to 60 s.
        MediaScannerConnection.scanFile(appContext, paths.toTypedArray(), null, null)
      } catch (t: Throwable) {
        Log.w(TAG, "Could not request a media scan for ${paths.size} file(s)", t)
      }
    }
  }

  /**
   * Resolves a persisted folder key to its directory, or null when the volume is gone or the key
   * is malformed.
   */
  fun resolveFolder(key: String): File? {
    val split = splitFolderKey(key) ?: return null
    val volume = volumes.firstOrNull { it.id == split.first } ?: return null
    return if (split.second.isEmpty()) volume.root else File(volume.root, split.second)
  }

  /** Volume-relative path of [file] under the volume named [volumeId]. */
  private fun relativePathOf(volumeId: String, file: File): String? {
    val volume = volumes.firstOrNull { it.id == volumeId } ?: return null
    val rootPath = volume.root.absolutePath.trimEnd('/')
    val path = file.absolutePath
    if (path == rootPath) return ""
    if (!path.startsWith("$rootPath/")) return null
    return path.removePrefix("$rootPath/")
  }

  private fun scanBlocking(): FolderScanResult {
    if (!hasStorageAccess()) return FolderScanResult()
    val errors = mutableListOf<String>()
    val tiles = mutableListOf<FolderTile>()
    for (volume in volumes) {
      walkVolume(volume, tiles, errors)
    }
    return FolderScanResult(tiles = tiles, unreadableKeys = errors)
  }

  private fun walkVolume(
    volume: StorageVolumeRoot,
    tiles: MutableList<FolderTile>,
    errors: MutableList<String>,
  ) {
    val rootEntries = listDirectoryEntries(volume.root, volume.id, errors)
    val rootCounts = if (rootEntries != null) countDirectFiles(rootEntries) else FileCounts(0, 0, 0, 0)
    if (rootCounts.total > 0) {
      tiles +=
        FolderTile(
          key = folderKey(volume.id, ""),
          volumeId = volume.id,
          relativePath = "",
          name = "Loose files",
          imageCount = rootCounts.images,
          videoCount = rootCounts.videos,
          audioCount = rootCounts.audio,
          documentCount = rootCounts.documents,
        )
    }

    val visited = HashSet<String>()
    val queue = ArrayDeque<Pair<File, Int>>()
    if (rootEntries != null) {
      for (child in rootEntries) {
        if (child.isDirectory) queue += child to 1
      }
    }

    while (queue.isNotEmpty()) {
      val (dir, depth) = queue.removeFirst()
      val relative = relativePathOf(volume.id, dir) ?: continue
      if (isSkippedRelativePath(relative)) continue
      // Canonical paths collapse symlinks, so a self-referencing folder cannot loop the walk.
      val canonical = runCatching { dir.canonicalPath }.getOrNull() ?: continue
      if (!visited.add(canonical)) continue

      val entries = listDirectoryEntries(dir, volume.id, errors) ?: continue
      val counts = countDirectFiles(entries)
      if (counts.total > 0) {
        tiles +=
          FolderTile(
            key = folderKey(volume.id, relative),
            volumeId = volume.id,
            relativePath = relative,
            name = dir.name,
            imageCount = counts.images,
            videoCount = counts.videos,
            audioCount = counts.audio,
            documentCount = counts.documents,
          )
      }
      if (depth < MAX_TILE_DEPTH) {
        for (child in entries) {
          if (child.isDirectory) queue += child to (depth + 1)
        }
      }
    }
  }

  private class FileCounts(val images: Int, val videos: Int, val audio: Int, val documents: Int) {
    val total: Int
      get() = images + videos + audio + documents
  }

  private fun listDirectoryEntries(
    dir: File,
    volumeId: String,
    errors: MutableList<String>,
  ): Array<File>? {
    val files = runCatching { dir.listFiles() }.getOrNull()
    if (files == null && dir.exists()) {
      errors += folderKey(volumeId, relativePathOf(volumeId, dir).orEmpty())
    }
    return files
  }

  private fun countDirectFiles(files: Array<File>): FileCounts {
    var images = 0
    var videos = 0
    var audio = 0
    var documents = 0
    for (file in files) {
      if (!file.isFile) continue
      when (mediaKindOfFile(file.name)) {
        MediaKind.IMAGE -> images++
        MediaKind.VIDEO -> videos++
        MediaKind.AUDIO -> audio++
        null -> if (DocumentFormats.kindOf(file.name, null) != null) documents++
      }
    }
    return FileCounts(images, videos, audio, documents)
  }

  /** Fills in the collision-only path line and the display order. */
  private fun finishTiles(
    tiles: List<FolderTile>,
    unreadableKeys: List<String>,
  ): FolderScanResult {
    val byDisplayName = tiles.groupBy { it.name.lowercase(Locale.US) }
    val samePathOnOtherVolume =
      tiles.groupBy { it.relativePath }.filterValues { group -> group.size > 1 }.keys
    val finished =
      tiles.map { tile ->
        val collides = (byDisplayName[tile.name.lowercase(Locale.US)]?.size ?: 0) > 1
        val pathLine =
          when {
            !collides -> null
            tile.relativePath in samePathOnOtherVolume -> "${tile.volumeId}:${tile.relativePath}"
            tile.relativePath.isEmpty() -> "Loose files in ${tile.volumeId}"
            else -> tile.relativePath
          }
        tile.copy(pathLine = pathLine)
      }
    return FolderScanResult(
      tiles =
        finished.sortedWith(
          compareBy<FolderTile>({ it.name.lowercase(Locale.US) }, { it.volumeId }, { it.relativePath })
        ),
      unreadableKeys = unreadableKeys,
    )
  }

  private fun discoverVolumes(): List<StorageVolumeRoot> {
    val manager = appContext.getSystemService(StorageManager::class.java)
    val found = mutableListOf<StorageVolumeRoot>()
    if (manager != null) {
      for (volume in manager.storageVolumes) {
        val root = runCatching { volume.directory }.getOrNull() ?: continue
        if (!root.isDirectory) continue
        val id =
          if (volume.isPrimary) PRIMARY_VOLUME_ID
          else volume.uuid?.takeIf { it.isNotBlank() }?.uppercase(Locale.US) ?: continue
        if (found.none { it.id == id }) found += StorageVolumeRoot(id, root)
      }
    }
    if (found.none { it.id == PRIMARY_VOLUME_ID }) {
      val primary = Environment.getExternalStorageDirectory()
      if (primary != null && primary.isDirectory) {
        found += StorageVolumeRoot(PRIMARY_VOLUME_ID, primary)
      }
    }
    return found.sortedBy { it.id }
  }

  private class StorageVolumeRoot(val id: String, val root: File)
}

/** Media classes the tile walk counts; documents are counted separately. */
internal enum class MediaKind { IMAGE, VIDEO, AUDIO }

private val imageExtensions =
  setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "tif", "tiff", "avif", "dng")

private val videoExtensions =
  setOf("mp4", "mkv", "3gp", "webm", "mov", "avi", "m4v", "ts", "mts", "m2ts")

private val audioExtensions =
  setOf("mp3", "m4a", "aac", "opus", "ogg", "oga", "wav", "amr", "flac", "mid", "midi", "mka")

/** The media class of a file name, or null when the name is not a media file. */
internal fun mediaKindOfFile(name: String): MediaKind? {
  val extension = name.substringAfterLast('.', "").lowercase(Locale.US)
  return when {
    extension.isEmpty() -> null
    extension in imageExtensions -> MediaKind.IMAGE
    extension in videoExtensions -> MediaKind.VIDEO
    extension in audioExtensions -> MediaKind.AUDIO
    else -> null
  }
}

/** Persisted folder identity: `<volumeId>:<relativePath>`, matching the SAF document-id form. */
internal fun folderKey(volumeId: String, relativePath: String): String =
  "$volumeId:${relativePath.trim('/')}"

/** Splits a [folderKey] back into volume and relative path, or null when it is malformed. */
internal fun splitFolderKey(key: String): Pair<String, String>? {
  val separator = key.indexOf(':')
  if (separator <= 0) return null
  return key.substring(0, separator) to key.substring(separator + 1).trim('/')
}

/**
 * The [FolderTile.key] of a MediaStore row.
 *
 * MediaStore reports the primary volume as `external_primary` and other volumes by UUID, while the
 * folder walk (and the rest of the app) uses `primary` and the upper-case UUID. Files directly in
 * the volume root have no relative path; they belong to that volume's "Loose files" tile.
 */
internal fun mediaStoreFolderKey(volumeName: String?, relativePath: String?): String? {
  val volumeId =
    when {
      volumeName.isNullOrBlank() || volumeName == "external_primary" -> PRIMARY_VOLUME_ID
      else -> volumeName.uppercase(Locale.US)
    }
  return folderKey(volumeId, relativePath.orEmpty())
}

/**
 * Directories that never become tiles.
 *
 * `Android/data` and `Android/obb` stay unreadable even with All files access, dot directories and
 * `LOST.DIR` are recycle bins, and `Android/media/<pkg>/cache` is a size cache for other apps.
 */
internal fun isSkippedRelativePath(relativePath: String): Boolean {
  val segments = relativePath.split('/').filter { it.isNotEmpty() }
  if (segments.isEmpty()) return false
  if (segments.any { it.startsWith(".") }) return true
  if (segments.last() == "LOST.DIR") return true
  if (segments.first() == "Android") {
    when {
      segments.getOrNull(1) == "data" -> return true
      segments.getOrNull(1) == "obb" -> return true
      segments.getOrNull(1) == "media" && segments.getOrNull(3) == "cache" -> return true
    }
  }
  return false
}

/** Keys that are never walked, used by migration to keep caches and bins out of the On set. */
internal fun isSkippedFolderKey(key: String): Boolean {
  val relative = splitFolderKey(key)?.second ?: return true
  return isSkippedRelativePath(relative)
}

/**
 * On/Off storage for the unified source list.
 *
 * One allow-list replaces the old `excluded_bucket_ids`, `removed_bucket_ids`, and
 * `manual_media_sources` keys. The allow-list polarity makes a folder that appears later default to
 * Off, so a new app's cache directory can never start indexing on its own.
 */
internal object SourcePreferences {
  const val PREFS_NAME = "media_search_library_prefs"
  const val KEY_ENABLED = "enabled_folder_paths"
  const val KEY_SCHEMA = "sources_schema"

  /** Schema 2 is the unified folder browser. */
  const val SCHEMA_VERSION = 2

  fun enabledKeys(context: Context): Set<String> =
    context
      .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .getStringSet(KEY_ENABLED, emptySet())
      ?.toSet()
      .orEmpty()

  fun writeEnabledKeys(context: Context, keys: Set<String>) {
    context
      .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putStringSet(KEY_ENABLED, HashSet(keys))
      .apply()
  }

  fun schemaVersion(context: Context): Int =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_SCHEMA, 0)

  fun writeSchemaVersion(context: Context, version: Int) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putInt(KEY_SCHEMA, version).apply()
  }

  /** Whether the one-time migration to the folder allow-list has run. */
  fun isMigrated(context: Context): Boolean = schemaVersion(context) >= SCHEMA_VERSION
}
