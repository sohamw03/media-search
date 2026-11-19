package com.sohamw03.mediasearch.common

import android.os.Environment

/**
 * Whether the app holds All files access, the single grant the folder browser is built on.
 *
 * MediaStore does not report a partial grant as an error: it simply returns a smaller list.
 * Bookkeeping that treats "not returned" as "deleted" must therefore check the grant first, or it
 * would drop valid vectors for files that still exist. Without this grant the app does not
 * enumerate or index anything, because folders are addressed by real file paths.
 */
fun isAllFilesGranted(): Boolean = Environment.isExternalStorageManager()
