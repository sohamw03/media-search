package com.sohamw03.mediasearch.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Lightweight user preferences that any layer can read without touching disk on the main thread:
 * values are loaded lazily once per process and kept in memory, with writes mirrored to
 * [SharedPreferences] for the next launch.
 */
object AppPreferences {
  private const val PREFS_NAME = "media_search_preferences"
  private const val KEY_BACKGROUND_INDEXING = "background_indexing_enabled"
  private const val KEY_INDEXING_PAUSED = "indexing_paused"
  private const val KEY_MEDIA_TYPE_FILTER = "media_type_filter"
  private const val KEY_NOTIFICATION_PERMISSION_ASKED = "notification_permission_asked"

  @Volatile private var prefs: SharedPreferences? = null

  @Volatile private var backgroundIndexingEnabled = true

  @Volatile private var indexingPaused = false

  @Volatile private var mediaTypeFilters: Set<String> = emptySet()

  @Volatile private var notificationPermissionAsked = false

  private fun ensureLoaded(context: Context): SharedPreferences {
    prefs?.let {
      return it
    }
    synchronized(this) {
      prefs?.let {
        return it
      }
      val loaded = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      backgroundIndexingEnabled = loaded.getBoolean(KEY_BACKGROUND_INDEXING, true)
      indexingPaused = loaded.getBoolean(KEY_INDEXING_PAUSED, false)
      mediaTypeFilters = parseMediaTypeFilters(loaded.getString(KEY_MEDIA_TYPE_FILTER, "All"))
      notificationPermissionAsked = loaded.getBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, false)
      prefs = loaded
      return loaded
    }
  }

  /** Whether indexing keeps running while the app is in the background. Defaults to true. */
  fun backgroundIndexingEnabled(context: Context): Boolean {
    ensureLoaded(context)
    return backgroundIndexingEnabled
  }

  fun setBackgroundIndexingEnabled(context: Context, enabled: Boolean) {
    backgroundIndexingEnabled = enabled
    ensureLoaded(context).edit().putBoolean(KEY_BACKGROUND_INDEXING, enabled).apply()
  }

  /**
   * Whether the user paused indexing. Persisted so a paused run stays paused across launches
   * instead of restarting every time the app is opened.
   */
  fun indexingPaused(context: Context): Boolean {
    ensureLoaded(context)
    return indexingPaused
  }

  fun setIndexingPaused(context: Context, paused: Boolean) {
    indexingPaused = paused
    ensureLoaded(context).edit().putBoolean(KEY_INDEXING_PAUSED, paused).apply()
  }

  /**
   * File-type filters on the main screen, stored as filter names. An empty set means "All"; the
   * old single-value preference ("All", "Photos", ...) is read as the matching one-item set.
   */
  fun mediaTypeFilters(context: Context): Set<String> {
    ensureLoaded(context)
    return mediaTypeFilters
  }

  fun setMediaTypeFilters(context: Context, values: Set<String>) {
    mediaTypeFilters = values
    val stored = values.joinToString(",").ifEmpty { "All" }
    ensureLoaded(context).edit().putString(KEY_MEDIA_TYPE_FILTER, stored).apply()
  }

  fun notificationPermissionAsked(context: Context): Boolean {
    ensureLoaded(context)
    return notificationPermissionAsked
  }

  fun setNotificationPermissionAsked(context: Context, asked: Boolean) {
    notificationPermissionAsked = asked
    ensureLoaded(context).edit().putBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, asked).apply()
  }

  private fun parseMediaTypeFilters(raw: String?): Set<String> =
    raw
      ?.split(',')
      ?.map { it.trim() }
      ?.filter { it.isNotEmpty() && it != "All" }
      ?.toSet()
      .orEmpty()
}
