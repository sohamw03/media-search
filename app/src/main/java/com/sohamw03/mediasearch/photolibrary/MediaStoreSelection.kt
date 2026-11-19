package com.sohamw03.mediasearch.photolibrary

import android.provider.MediaStore

internal const val COLUMN_BUCKET_ID = "bucket_id"

/** MediaStore media types the library reads: images, videos, and audio. */
internal val MEDIA_TYPE_ARGS =
  arrayOf(
    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
    MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString(),
  )

/** The media-type half of the selection; its three placeholders match [MEDIA_TYPE_ARGS]. */
private const val MEDIA_TYPE_FILTER =
  "(${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?" +
    " OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?" +
    " OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?)"

/** The default path filter: outside another app's `Android/` private directory. */
private const val ANDROID_PATH_FILTER =
  "${MediaStore.MediaColumns.RELATIVE_PATH} IS NULL" +
    " OR ${MediaStore.MediaColumns.RELATIVE_PATH} NOT LIKE 'Android/%'"

/** Rows whose MIME type is usable even though the scanner left `media_type` as NONE. */
private const val MIME_TYPE_FILTER =
  "(${MediaStore.MediaColumns.MIME_TYPE} LIKE 'image/%'" +
    " OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE 'video/%'" +
    " OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE 'audio/%')"

/** Manual roots with surrounding whitespace and blanks dropped. */
private fun normalizedRoots(allowedAndroidRoots: Collection<String>): List<String> =
  allowedAndroidRoots.map { it.trim() }.filter { it.isNotEmpty() }

/** Parenthesized path group: the Android/ exclusion plus the manual roots' LIKE placeholders. */
private fun androidPathGroup(roots: List<String>): String {
  val allowed =
    if (roots.isEmpty()) {
      ""
    } else {
      " OR " +
        roots.joinToString(" OR ") { "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" }
    }
  return "($ANDROID_PATH_FILTER$allowed)"
}

/** LIKE arguments for [androidPathGroup], one per root. */
private fun androidRootPatterns(roots: List<String>): List<String> = roots.map { "$it%" }

/** Parenthesized root allow-list for the MIME branch; [roots] must not be empty. */
private fun androidRootPathGroup(roots: List<String>): String =
  "(" +
    roots.joinToString(" OR ") { "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" } +
    ")"

/**
 * Selection for media the library may read.
 *
 * `Android/` is another app's private external directory, so it is excluded by default. Folders
 * the user explicitly added from the Media tab pass their relative paths in [allowedAndroidRoots]
 * and are let through.
 *
 * A `.nomedia` marker below `Android/media/<pkg>/` makes the scanner force `media_type` to NONE
 * while `mime_type` stays correct. Those rows are invisible to a media-type-only filter and no app
 * can reclassify them, so rows under a manual root are also admitted by MIME type. The result is
 * wholly parenthesized so a caller's `AND ...` binds outside both branches; without manual roots
 * it is the original type/path selection.
 */
internal fun mediaTypeSelection(
  allowedAndroidRoots: Collection<String> = emptyList()
): String {
  val roots = normalizedRoots(allowedAndroidRoots)
  val pathGroup = androidPathGroup(roots)
  if (roots.isEmpty()) return "$MEDIA_TYPE_FILTER AND $pathGroup"
  val typed = "($MEDIA_TYPE_FILTER AND $pathGroup)"
  val untyped = "(${androidRootPathGroup(roots)} AND $MIME_TYPE_FILTER)"
  return "($typed OR $untyped)"
}

/**
 * Bind arguments matching [mediaTypeSelection].
 *
 * Each root's placeholder appears twice: once in the type branch's path allow-list and once in the
 * MIME branch. The textual placeholder order matches this order exactly.
 */
internal fun mediaTypeSelectionArgs(
  allowedAndroidRoots: Collection<String> = emptyList()
): Array<String> {
  val patterns = androidRootPatterns(normalizedRoots(allowedAndroidRoots))
  return MEDIA_TYPE_ARGS + patterns + patterns
}

/**
 * Path-only selection for per-collection URIs (images, video, audio) whose views have no
 * `media_type` column. Returns the parenthesized path group used by [mediaTypeSelection]'s type
 * branch, plus the matching pattern arguments.
 */
internal fun mediaPathSelection(
  allowedAndroidRoots: Collection<String> = emptyList()
): Pair<String, Array<String>> {
  val roots = normalizedRoots(allowedAndroidRoots)
  return androidPathGroup(roots) to androidRootPatterns(roots).toTypedArray()
}

/**
 * Selection and bind arguments for the media in [bucketIds].
 *
 * The type/path group stays parenthesized ahead of the bucket filter, so the filter applies to
 * every included media type instead of only the last one.
 */
internal fun bucketMediaQuery(
  bucketIds: Collection<String>,
  allowedAndroidRoots: Collection<String> = emptyList(),
): Pair<String, Array<String>> {
  require(bucketIds.isNotEmpty()) { "At least one bucket is required." }
  val placeholders = bucketIds.joinToString(",") { "?" }
  val selection =
    "${mediaTypeSelection(allowedAndroidRoots)} AND $COLUMN_BUCKET_ID IN ($placeholders)"
  return selection to (mediaTypeSelectionArgs(allowedAndroidRoots) + bucketIds)
}
