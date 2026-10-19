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
  private const val KEY_MEDIA_TYPE_FILTER = "media_type_filter"

  @Volatile private var prefs: SharedPreferences? = null

  @Volatile private var backgroundIndexingEnabled = true

  @Volatile private var mediaTypeFilter = "All"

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
      mediaTypeFilter = loaded.getString(KEY_MEDIA_TYPE_FILTER, "All") ?: "All"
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

  /** File-type filter on the main screen ("All", "Photos", "Videos", "Audio"). Defaults to "All". */
  fun mediaTypeFilter(context: Context): String {
    ensureLoaded(context)
    return mediaTypeFilter
  }

  fun setMediaTypeFilter(context: Context, value: String) {
    mediaTypeFilter = value
    ensureLoaded(context).edit().putString(KEY_MEDIA_TYPE_FILTER, value).apply()
  }
}
