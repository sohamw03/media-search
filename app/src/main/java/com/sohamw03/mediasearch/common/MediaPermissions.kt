package com.sohamw03.mediasearch.common

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat

/**
 * Whether the app can see every photo, video, and audio item on the device.
 *
 * MediaStore does not report partial access as an error: a revoked or "select photos" grant simply
 * returns a smaller list. Bookkeeping that treats "not returned" as "deleted" must therefore check
 * the grants first, or it would drop valid vectors for files that still exist.
 *
 * All files access counts as complete: it also exposes the hidden, untyped rows under folders like
 * `Android/media/` that the media permissions never return.
 */
fun hasCompleteMediaAccess(context: Context): Boolean =
  Environment.isExternalStorageManager() ||
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      hasImagesAccess(context) && hasVideoAccess(context) && hasAudioAccess(context)
    } else {
      hasPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
    }

/** Whether photos are readable. On Android 14 this can be true only for user-selected items. */
fun hasImagesAccess(context: Context): Boolean =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    hasPermission(context, Manifest.permission.READ_MEDIA_IMAGES)
  } else {
    hasPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
  }

/** Whether videos are readable; a photos-only grant leaves this false on Android 13+. */
fun hasVideoAccess(context: Context): Boolean =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    hasPermission(context, Manifest.permission.READ_MEDIA_VIDEO)
  } else {
    hasPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
  }

/** Whether standalone audio files are readable. */
fun hasAudioAccess(context: Context): Boolean =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    hasPermission(context, Manifest.permission.READ_MEDIA_AUDIO)
  } else {
    hasPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
  }

/** Whether the user granted Android 14's "selected photos" access instead of the full library. */
fun hasSelectedVisualAccess(context: Context): Boolean =
  Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
    hasPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

private fun hasPermission(context: Context, permission: String): Boolean =
  ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
