package com.sohamw03.mediasearch.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings

/**
 * Whether the app holds All files access, the single grant the folder browser is built on.
 *
 * MediaStore does not report a partial grant as an error: it simply returns a smaller list.
 * Bookkeeping that treats "not returned" as "deleted" must therefore check the grant first, or it
 * would drop valid vectors for files that still exist. Without this grant the app does not
 * enumerate or index anything, because folders are addressed by real file paths.
 */
fun isAllFilesGranted(): Boolean = Environment.isExternalStorageManager()

tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }

fun openAppDetailsSettings(context: Context) {
  val intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
      data = Uri.fromParts("package", context.packageName, null)
      if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  context.startActivity(intent)
}
