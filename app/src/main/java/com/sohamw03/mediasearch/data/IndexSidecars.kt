package com.sohamw03.mediasearch.data

import android.content.Context
import android.util.Log
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "IndexSidecars"
private const val LEGACY_INDEX_DIR = "index"
private const val SIDECARS_DIR = "index/sidecars"
private const val PARKED_DB_NAME = "parked_records.db"
private const val FINGERPRINTS_NAME = "media_fingerprints.tsv"
private const val DOC_META_NAME = "document_index_meta.json"
private const val UNAVAILABLE_NAME = "unavailable_assets.json"

private const val LEGACY_DOC_PREFS = "media_search_document_prefs"
private const val LEGACY_KEY_DOC_META = "document_index_meta"

private const val LEGACY_INDEXING_PREFS = "media_search_indexing_prefs"
private const val LEGACY_KEY_UNAVAILABLE_IDS = "unavailable_asset_ids"
private const val LEGACY_KEY_UNAVAILABLE_REASONS = "unavailable_asset_reasons"

data class UnavailableAssets(
  val ids: Set<String> = emptySet(),
  val reasons: Map<String, String> = emptyMap(),
)

object IndexSidecars {
  fun sidecarDir(context: Context, versionId: String): File =
    File(context.applicationContext.filesDir, "$SIDECARS_DIR/$versionId")

  fun ensureVersionDir(context: Context, versionId: String): File =
    sidecarDir(context, versionId).apply { mkdirs() }

  fun parkedDbFile(context: Context, versionId: String): File =
    File(sidecarDir(context, versionId), PARKED_DB_NAME)

  fun fingerprintsFile(context: Context, versionId: String): File =
    File(sidecarDir(context, versionId), FINGERPRINTS_NAME)

  fun documentMetaFile(context: Context, versionId: String): File =
    File(sidecarDir(context, versionId), DOC_META_NAME)

  fun unavailableFile(context: Context, versionId: String): File =
    File(sidecarDir(context, versionId), UNAVAILABLE_NAME)

  fun deleteVersionSidecars(context: Context, versionId: String) {
    val parked = parkedDbFile(context, versionId)
    for (suffix in listOf("", "-wal", "-shm", "-journal")) {
      File(parked.absolutePath + suffix).delete()
    }
    sidecarDir(context, versionId).deleteRecursively()
  }

  fun migrateLegacyIfNeeded(context: Context, activeVersionId: String) {
    val app = context.applicationContext
    ensureVersionDir(app, activeVersionId)

    val legacyIndexDir = File(app.filesDir, LEGACY_INDEX_DIR)

    val legacyParked = File(legacyIndexDir, PARKED_DB_NAME)
    val targetParked = parkedDbFile(app, activeVersionId)
    if (legacyParked.exists() && !targetParked.exists()) {
      for (suffix in listOf("", "-wal", "-shm", "-journal")) {
        val src = File(legacyParked.absolutePath + suffix)
        if (src.exists()) {
          moveFile(src, File(targetParked.absolutePath + suffix))
        }
      }
    }

    val legacyFp = File(legacyIndexDir, FINGERPRINTS_NAME)
    val targetFp = fingerprintsFile(app, activeVersionId)
    if (legacyFp.exists() && !targetFp.exists()) {
      moveFile(legacyFp, targetFp)
    }

    val docPrefs = app.getSharedPreferences(LEGACY_DOC_PREFS, Context.MODE_PRIVATE)
    if (docPrefs.contains(LEGACY_KEY_DOC_META)) {
      val targetDocMeta = documentMetaFile(app, activeVersionId)
      if (!targetDocMeta.exists()) {
        val raw = docPrefs.getString(LEGACY_KEY_DOC_META, null)
        if (!raw.isNullOrBlank()) {
          atomicWriteText(targetDocMeta, raw)
        }
      }
      docPrefs.edit().remove(LEGACY_KEY_DOC_META).apply()
    }

    val idxPrefs = app.getSharedPreferences(LEGACY_INDEXING_PREFS, Context.MODE_PRIVATE)
    if (
      idxPrefs.contains(LEGACY_KEY_UNAVAILABLE_IDS) ||
        idxPrefs.contains(LEGACY_KEY_UNAVAILABLE_REASONS)
    ) {
      val targetUnavailable = unavailableFile(app, activeVersionId)
      if (!targetUnavailable.exists()) {
        val ids =
          idxPrefs.getStringSet(LEGACY_KEY_UNAVAILABLE_IDS, emptySet())?.toSet().orEmpty()
        val reasons = parseReasonsJson(idxPrefs.getString(LEGACY_KEY_UNAVAILABLE_REASONS, null))
        if (ids.isNotEmpty() || reasons.isNotEmpty()) {
          UnavailableAssetStore.save(app, UnavailableAssets(ids, reasons), activeVersionId)
        }
      }
      idxPrefs
        .edit()
        .remove(LEGACY_KEY_UNAVAILABLE_IDS)
        .remove(LEGACY_KEY_UNAVAILABLE_REASONS)
        .apply()
    }
  }

  internal fun atomicWriteText(target: File, content: String) {
    val tmp = File(target.parentFile, "${target.name}.tmp")
    try {
      target.parentFile?.mkdirs()
      tmp.writeText(content)
      if (!tmp.renameTo(target)) {
        tmp.copyTo(target, overwrite = true)
        tmp.delete()
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not write ${target.name}", t)
      tmp.delete()
    }
  }

  private fun moveFile(src: File, dst: File) {
    try {
      dst.parentFile?.mkdirs()
      if (!src.renameTo(dst)) {
        src.copyTo(dst, overwrite = true)
        src.delete()
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not migrate ${src.name}", t)
    }
  }

  private fun parseReasonsJson(raw: String?): Map<String, String> {
    if (raw.isNullOrEmpty()) return emptyMap()
    return try {
      val obj = JSONObject(raw)
      buildMap {
        for (key in obj.keys()) {
          put(key, obj.optString(key))
        }
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not parse legacy unavailable reasons", t)
      emptyMap()
    }
  }
}

object UnavailableAssetStore {
  private val lock = Any()

  fun load(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): UnavailableAssets {
    val file = IndexSidecars.unavailableFile(context, versionId)
    if (!file.exists()) return UnavailableAssets()
    return synchronized(lock) {
      if (!file.exists()) return@synchronized UnavailableAssets()
      try {
        val root = JSONObject(file.readText())
        val idsArray = root.optJSONArray("ids") ?: JSONArray()
        val ids =
          buildSet {
            for (i in 0 until idsArray.length()) {
              val id = idsArray.optString(i)
              if (id.isNotEmpty()) add(id)
            }
          }
        val reasonsObj = root.optJSONObject("reasons")
        val reasons =
          if (reasonsObj == null) {
            emptyMap()
          } else {
            buildMap {
              for (key in reasonsObj.keys()) {
                put(key, reasonsObj.optString(key))
              }
            }
          }
        UnavailableAssets(ids = ids, reasons = reasons)
      } catch (t: Throwable) {
        Log.w(TAG, "Could not read unavailable assets", t)
        UnavailableAssets()
      }
    }
  }

  fun loadIds(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): Set<String> = load(context, versionId).ids

  fun loadReasons(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): Map<String, String> = load(context, versionId).reasons

  fun save(
    context: Context,
    assets: UnavailableAssets,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    synchronized(lock) { writeLocked(context, versionId, assets) }
  }

  fun save(
    context: Context,
    ids: Set<String>,
    reasons: Map<String, String>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    save(context, UnavailableAssets(ids = ids, reasons = reasons), versionId)
  }

  fun add(
    context: Context,
    entries: Map<String, String>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    if (entries.isEmpty()) return
    synchronized(lock) {
      val current = load(context, versionId)
      val mergedIds = current.ids + entries.keys
      val mergedReasons = current.reasons + entries
      writeLocked(context, versionId, UnavailableAssets(mergedIds, mergedReasons))
    }
  }

  fun remove(
    context: Context,
    ids: Set<String>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    if (ids.isEmpty()) return
    synchronized(lock) {
      val current = load(context, versionId)
      if (current.ids.none { it in ids } && current.reasons.keys.none { it in ids }) return
      writeLocked(
        context,
        versionId,
        UnavailableAssets(
          ids = current.ids - ids,
          reasons = current.reasons.filterKeys { it !in ids },
        ),
      )
    }
  }

  fun clear(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ) {
    synchronized(lock) {
      IndexSidecars.unavailableFile(context, versionId).delete()
    }
  }

  private fun writeLocked(context: Context, versionId: String, assets: UnavailableAssets) {
    val root =
      JSONObject().apply {
        put("ids", JSONArray(assets.ids.toList()))
        put(
          "reasons",
          JSONObject().apply {
            for ((id, reason) in assets.reasons) put(id, reason)
          },
        )
      }
    IndexSidecars.atomicWriteText(IndexSidecars.unavailableFile(context, versionId), root.toString())
  }
}
