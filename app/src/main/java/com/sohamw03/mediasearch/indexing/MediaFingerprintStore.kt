package com.sohamw03.mediasearch.indexing

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Remembers a cheap per-asset fingerprint (MediaStore modified time + size) after a successful
 * index, so an in-place edit is embedded again on the next run.
 *
 * This lives beside the vector database, in the index directory that is already excluded from
 * backup and device transfer. A plain TSV is used instead of preferences because a large library
 * would otherwise rewrite one growing JSON object on every save.
 */
internal object MediaFingerprintStore {
  private const val TAG = "MediaFingerprintStore"
  private const val FILE_NAME = "media_fingerprints.tsv"

  fun read(context: Context): Map<String, String> {
    val file = file(context)
    if (!file.exists()) return emptyMap()
    return try {
      buildMap {
        file.forEachLine { line ->
          val firstTab = line.indexOf('\t')
          if (firstTab <= 0 || firstTab == line.lastIndex) return@forEachLine
          val id = line.substring(0, firstTab)
          val fingerprint = line.substring(firstTab + 1)
          put(id, fingerprint)
        }
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read media fingerprints", t)
      emptyMap()
    }
  }

  /**
   * Replaces the stored fingerprints with [fingerprints].
   *
   * The file is rewritten through a temp file so a crash cannot leave a half-written map behind
   * that would make untouched assets look edited.
   */
  fun write(context: Context, fingerprints: Map<String, String>) {
    val file = file(context)
    val temp = File(file.parentFile, "$FILE_NAME.tmp")
    try {
      file.parentFile?.mkdirs()
      temp.bufferedWriter().use { writer ->
        for ((id, fingerprint) in fingerprints) {
          writer.write(id)
          writer.write('\t'.code)
          writer.write(fingerprint)
          writer.newLine()
        }
      }
      if (!temp.renameTo(file)) {
        temp.copyTo(file, overwrite = true)
        temp.delete()
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not save media fingerprints", t)
      temp.delete()
    }
  }

  /**
   * Merges [updates] into the stored fingerprints without dropping entries for assets that were
   * not part of this scan or before an interrupted run finished.
   */
  fun writeAll(context: Context, updates: Map<String, String>) {
    if (updates.isEmpty()) return
    val merged = read(context).toMutableMap()
    merged.putAll(updates)
    write(context, merged)
  }

  /**
   * Drops [ids] from the stored fingerprints without touching the rest of the map.
   *
   * A failed attempt loses its baseline so the next automatic run classifies the item as
   * previously unavailable instead of retrying it as edited. The TSV has no in-place delete, so
   * this is one rewrite; callers batch the whole run's removals into a single call.
   */
  fun removeAll(context: Context, ids: Set<String>) {
    if (ids.isEmpty()) return
    val current = read(context)
    if (current.none { it.key in ids }) return
    write(context, current - ids)
  }

  fun clear(context: Context) {
    file(context).delete()
  }

  private fun file(context: Context): File =
    File(context.applicationContext.filesDir, "index/$FILE_NAME")
}
