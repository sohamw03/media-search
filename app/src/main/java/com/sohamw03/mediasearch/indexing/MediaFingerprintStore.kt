package com.sohamw03.mediasearch.indexing

import android.content.Context
import android.util.Log
import com.sohamw03.mediasearch.data.IndexCatalog
import com.sohamw03.mediasearch.data.IndexSidecars
import java.io.File

internal object MediaFingerprintStore {
  private const val TAG = "MediaFingerprintStore"
  private val lock = Any()

  fun read(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): Map<String, String> {
    val file = IndexSidecars.fingerprintsFile(context, versionId)
    if (!file.exists()) return emptyMap()
    return synchronized(lock) {
      if (!file.exists()) return@synchronized emptyMap()
      try {
        buildMap {
          file.forEachLine { line ->
            val firstTab = line.indexOf('\t')
            if (firstTab <= 0 || firstTab == line.lastIndex) return@forEachLine
            put(line.substring(0, firstTab), line.substring(firstTab + 1))
          }
        }
      } catch (t: Throwable) {
        Log.w(TAG, "Could not read media fingerprints", t)
        emptyMap()
      }
    }
  }

  fun write(
    context: Context,
    fingerprints: Map<String, String>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    synchronized(lock) { writeLocked(context, versionId, fingerprints) }
  }

  fun writeAll(
    context: Context,
    updates: Map<String, String>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    if (updates.isEmpty()) return
    synchronized(lock) {
      val merged = read(context, versionId).toMutableMap()
      merged.putAll(updates)
      writeLocked(context, versionId, merged)
    }
  }

  fun removeAll(
    context: Context,
    ids: Set<String>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    if (ids.isEmpty()) return
    synchronized(lock) {
      val current = read(context, versionId)
      if (current.none { it.key in ids }) return
      writeLocked(context, versionId, current - ids)
    }
  }

  fun clear(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    synchronized(lock) {
      IndexSidecars.fingerprintsFile(context, versionId).delete()
    }
  }

  private fun writeLocked(context: Context, versionId: String, fingerprints: Map<String, String>) {
    val file = IndexSidecars.fingerprintsFile(context, versionId)
    val temp = File(file.parentFile, "${file.name}.tmp")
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
}
