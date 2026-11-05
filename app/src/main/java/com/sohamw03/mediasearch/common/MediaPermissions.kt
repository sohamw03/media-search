package com.sohamw03.mediasearch.common

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Whether the app can see every photo, video, and audio item on the device.
 *
 * MediaStore does not report partial access as an error: a revoked or "select photos" grant simply
 * returns a smaller list. Bookkeeping that treats "not returned" as "deleted" must therefore check
 * the grants first, or it would drop valid vectors for files that still exist.
 */
fun hasCompleteMediaAccess(context: Context): Boolean =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    hasPermission(context, Manifest.permission.READ_MEDIA_IMAGES) &&
      hasPermission(context, Manifest.permission.READ_MEDIA_VIDEO) &&
      hasPermission(context, Manifest.permission.READ_MEDIA_AUDIO)
  } else {
    hasPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
  }

private fun hasPermission(context: Context, permission: String): Boolean =
  ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
