package com.sohamw03.mediasearch.documents

import android.content.Context
import android.util.Log
import com.sohamw03.mediasearch.data.IndexCatalog
import com.sohamw03.mediasearch.data.IndexSidecars
import org.json.JSONArray
import org.json.JSONObject

data class DocumentIndexMeta(
  val scanned: Boolean = false,
  val truncated: Boolean = false,
  val pageCount: Int? = null,
  val snippet: String = "",
  val lastModified: Long = 0L,
  val sizeBytes: Long = 0L,
  val skipped: Boolean = false,
)

internal data class LegacyDocumentSource(
  val uri: String,
  val isTree: Boolean,
  val displayName: String,
)

internal class DocumentSourceStore(context: Context) {
  private val prefs =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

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

  fun loadLegacyIdRoots(): Set<String> =
    prefs.getStringSet(KEY_LEGACY_ID_ROOTS, emptySet())?.toSet().orEmpty()

  fun saveLegacyIdRoots(roots: Collection<String>) {
    prefs.edit().putStringSet(KEY_LEGACY_ID_ROOTS, HashSet(roots)).apply()
  }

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

object DocumentIndexMetaStore {
  private const val TAG = "DocumentIndexMetaStore"
  internal const val PREFS_NAME = "media_search_document_prefs"
  private val lock = Any()

  fun read(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): Map<String, DocumentIndexMeta> {
    val file = IndexSidecars.documentMetaFile(context, versionId)
    if (!file.exists()) return emptyMap()
    return synchronized(lock) {
      if (!file.exists()) return@synchronized emptyMap()
      try {
        val root = JSONObject(file.readText())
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
                skipped = item.optBoolean("skipped", false),
              )
            )
          }
        }
      } catch (t: Throwable) {
        Log.w(TAG, "Could not read document index metadata", t)
        emptyMap()
      }
    }
  }

  fun write(
    context: Context,
    id: String,
    meta: DocumentIndexMeta,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    writeAll(context, mapOf(id to meta), versionId)
  }

  fun writeAll(
    context: Context,
    entries: Map<String, DocumentIndexMeta>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    if (entries.isEmpty()) return
    synchronized(lock) {
      val current = read(context, versionId).toMutableMap()
      current.putAll(entries)
      writeLocked(context, versionId, current)
    }
  }

  fun remove(
    context: Context,
    ids: Set<String>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    if (ids.isEmpty()) return
    synchronized(lock) {
      val current = read(context, versionId).toMutableMap()
      if (current.keys.removeAll(ids)) {
        writeLocked(context, versionId, current)
      }
    }
  }

  fun clear(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    synchronized(lock) {
      IndexSidecars.documentMetaFile(context, versionId).delete()
    }
  }

  private fun writeLocked(
    context: Context,
    versionId: String,
    entries: Map<String, DocumentIndexMeta>,
  ) {
    val root =
      JSONObject().apply {
        for ((key, value) in entries) {
          put(
            key,
            JSONObject().apply {
              put("scanned", value.scanned)
              put("truncated", value.truncated)
              put("pageCount", value.pageCount ?: 0)
              put("snippet", value.snippet)
              put("lastModified", value.lastModified)
              put("sizeBytes", value.sizeBytes)
              if (value.skipped) put("skipped", true)
            }
          )
        }
      }
    IndexSidecars.atomicWriteText(IndexSidecars.documentMetaFile(context, versionId), root.toString())
  }
}
