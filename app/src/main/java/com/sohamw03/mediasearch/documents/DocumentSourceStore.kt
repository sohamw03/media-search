package com.sohamw03.mediasearch.documents

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/** Document-index metadata written after a successful extraction. */
data class DocumentIndexMeta(
  val scanned: Boolean = false,
  val truncated: Boolean = false,
  val pageCount: Int? = null,
  val snippet: String = "",
  /** Provider timestamp and size at the time of indexing, used to detect edits. */
  val lastModified: Long = 0L,
  val sizeBytes: Long = 0L,
)

/** A document source persisted by a version that still used the Storage Access Framework. */
internal data class LegacyDocumentSource(
  val uri: String,
  val isTree: Boolean,
  val displayName: String,
)

/**
 * Persists per-document bookkeeping: which documents the user hid, and the legacy document-id
 * roots that keep old vector IDs stable.
 *
 * Kept separate from the media-library preferences so document state can be cleared independently.
 */
internal class DocumentSourceStore(context: Context) {
  private val prefs =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  /**
   * Document sources from the SAF era, read only by the one-time migration.
   *
   * The `document_sources` key is never rewritten. It stays on disk for one release so a downgrade
   * still finds its sources; no other code reads it.
   */
  fun loadLegacySources(): List<LegacyDocumentSource> {
    val raw = prefs.getString(KEY_SOURCES, null) ?: return emptyList()
    return try {
      val array = JSONArray(raw)
      buildList {
        for (index in 0 until array.length()) {
          val item = array.optJSONObject(index) ?: continue
          val uri = item.optString("uri")
          if (uri.isBlank()) continue
          add(
            LegacyDocumentSource(
              uri = uri,
              isTree = item.optBoolean("isTree", false),
              displayName = item.optString("displayName").ifBlank { "Documents" },
            )
          )
        }
      }.distinctBy { it.uri }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read legacy document sources", t)
      emptyList()
    }
  }

  /**
   * Document-id roots whose files were indexed through a `/tree/` URI, kept so the path-based ID
   * derivation can reproduce the exact old hash for those files.
   */
  fun loadLegacyIdRoots(): Set<String> =
    prefs.getStringSet(KEY_LEGACY_ID_ROOTS, emptySet())?.toSet().orEmpty()

  fun saveLegacyIdRoots(roots: Collection<String>) {
    prefs.edit().putStringSet(KEY_LEGACY_ID_ROOTS, HashSet(roots)).apply()
  }

  /**
   * Documents the user hid from the app, mapped to the folder they were found under.
   *
   * The folder key is kept so a bulk restore can be scoped to one folder later, even after those
   * files stopped appearing in enumeration.
   */
  fun loadExcludedDocuments(): Map<String, String> {
    val raw = prefs.getString(KEY_EXCLUDED_DOCUMENTS, null) ?: return emptyMap()
    return try {
      val root = JSONObject(raw)
      buildMap {
        for (id in root.keys()) {
          val sourceUri = root.optString(id)
          if (id.isNotBlank() && sourceUri.isNotBlank()) put(id, sourceUri)
        }
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read excluded documents", t)
      emptyMap()
    }
  }

  fun excludeDocuments(entries: Map<String, String>) {
    if (entries.isEmpty()) return
    val merged = loadExcludedDocuments().toMutableMap()
    merged.putAll(entries)
    writeExcludedDocuments(merged)
  }

  fun clearAllExcludedDocuments() {
    prefs.edit().remove(KEY_EXCLUDED_DOCUMENTS).apply()
  }

  private fun writeExcludedDocuments(entries: Map<String, String>) {
    val root =
      JSONObject().apply {
        for ((id, sourceUri) in entries) put(id, sourceUri)
      }
    prefs.edit().putString(KEY_EXCLUDED_DOCUMENTS, root.toString()).apply()
  }

  companion object {
    private const val TAG = "DocumentSourceStore"
    private const val PREFS_NAME = "media_search_document_prefs"
    private const val KEY_SOURCES = "document_sources"
    private const val KEY_EXCLUDED_DOCUMENTS = "excluded_documents"
    private const val KEY_LEGACY_ID_ROOTS = "legacy_id_roots"
  }
}

/** Small metadata cache used to label scanned/truncated documents in the grid. */
object DocumentIndexMetaStore {
  private const val TAG = "DocumentIndexMetaStore"
  internal const val PREFS_NAME = "media_search_document_prefs"
  private const val KEY_META = "document_index_meta"
  private val lock = Any()

  fun read(context: Context): Map<String, DocumentIndexMeta> {
    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val raw = prefs.getString(KEY_META, null) ?: return emptyMap()
    return try {
      val root = JSONObject(raw)
      buildMap {
        for (id in root.keys()) {
          val item = root.optJSONObject(id) ?: continue
          put(
            id,
            DocumentIndexMeta(
              scanned = item.optBoolean("scanned", false),
              truncated = item.optBoolean("truncated", false),
              pageCount = item.optInt("pageCount", 0).takeIf { it > 0 },
              snippet = item.optString("snippet"),
              lastModified = item.optLong("lastModified", 0L),
              sizeBytes = item.optLong("sizeBytes", 0L),
            )
          )
        }
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read document index metadata", t)
      emptyMap()
    }
  }

  fun write(context: Context, id: String, meta: DocumentIndexMeta) {
    writeAll(context, mapOf(id to meta))
  }

  /**
   * Merges [entries] into the cache with one read/serialize/write.
   *
   * Per-document [write] calls made indexing quadratic in the document count: every write parsed
   * and re-serialized the whole map.
   */
  fun writeAll(context: Context, entries: Map<String, DocumentIndexMeta>) {
    if (entries.isEmpty()) return
    synchronized(lock) {
      val current = read(context).toMutableMap()
      current.putAll(entries)
      val root =
        JSONObject().apply {
          for ((key, value) in current) {
            put(
              key,
              JSONObject().apply {
                put("scanned", value.scanned)
                put("truncated", value.truncated)
                put("pageCount", value.pageCount ?: 0)
                put("snippet", value.snippet)
                put("lastModified", value.lastModified)
                put("sizeBytes", value.sizeBytes)
              }
            )
          }
        }
      context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_META, root.toString())
        .apply()
    }
  }

  fun remove(context: Context, ids: Set<String>) {
    if (ids.isEmpty()) return
    synchronized(lock) {
      val current = read(context).toMutableMap()
      if (current.keys.removeAll(ids)) {
        val root =
          JSONObject().apply {
            for ((key, value) in current) {
              put(
                key,
                JSONObject().apply {
                  put("scanned", value.scanned)
                  put("truncated", value.truncated)
                  put("pageCount", value.pageCount ?: 0)
                  put("snippet", value.snippet)
                  put("lastModified", value.lastModified)
                  put("sizeBytes", value.sizeBytes)
                }
              )
            }
          }
        context.applicationContext
          .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
          .edit()
          .putString(KEY_META, root.toString())
          .apply()
      }
    }
  }

  /** Drops every label, used when the index is imported or rebuilt from scratch. */
  fun clear(context: Context) {
    synchronized(lock) {
      context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .remove(KEY_META)
        .apply()
    }
  }
}
