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

/**
 * Persists the selected document sources and the small amount of indexing metadata the UI needs
 * without reopening the vector store. Kept separate from the media-library preferences so document
 * source bookkeeping can be cleared independently.
 */
internal class DocumentSourceStore(context: Context) {
  private val prefs =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun loadSources(): List<DocumentSource> {
    val raw = prefs.getString(KEY_SOURCES, null) ?: return emptyList()
    return try {
      val array = JSONArray(raw)
      buildList {
        for (index in 0 until array.length()) {
          val item = array.optJSONObject(index) ?: continue
          val uri = item.optString("uri")
          if (uri.isBlank()) continue
          add(
            DocumentSource(
              uri = uri,
              isTree = item.optBoolean("isTree", false),
              displayName = item.optString("displayName").ifBlank { "Documents" },
            )
          )
        }
      }.distinctBy { it.uri }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read document sources", t)
      emptyList()
    }
  }

  fun saveSources(sources: List<DocumentSource>) {
    val array =
      JSONArray().apply {
        for (source in sources.distinctBy { it.uri }) {
          put(
            JSONObject().apply {
              put("uri", source.uri)
              put("isTree", source.isTree)
              put("displayName", source.displayName)
            }
          )
        }
      }
    prefs.edit().putString(KEY_SOURCES, array.toString()).apply()
  }

  /**
   * Documents the user hid from the app, mapped to the source they were found under.
   *
   * The source URI is kept so removing a folder can clear the exclusions of the files inside it
   * even after those files have stopped appearing in [loadSources]-based enumeration.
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

  fun clearExcludedForSource(sourceUri: String) {
    val current = loadExcludedDocuments()
    val remaining = current.filterValues { it != sourceUri }
    if (remaining.size != current.size) writeExcludedDocuments(remaining)
  }

  fun clearAllExcludedDocuments() {
    prefs.edit().remove(KEY_EXCLUDED_DOCUMENTS).apply()
  }

  /**
   * Source URIs the user unchecked in the documents tab. Excluded sources stay listed (so they can
   * be turned back on) but contribute no documents to the library or to indexing.
   */
  fun loadExcludedSources(): Set<String> =
    prefs.getStringSet(KEY_EXCLUDED_SOURCES, emptySet())?.toSet() ?: emptySet()

  fun saveExcludedSources(uris: Set<String>) {
    prefs.edit().putStringSet(KEY_EXCLUDED_SOURCES, HashSet(uris)).apply()
  }

  fun removeExcludedSource(sourceUri: String) {
    val current = loadExcludedSources()
    if (sourceUri in current) saveExcludedSources(current - sourceUri)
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
    private const val KEY_EXCLUDED_SOURCES = "excluded_document_sources"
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
