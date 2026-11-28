package com.sohamw03.mediasearch.photolibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStoreSelectionTest {

  @Test
  fun `the selection admits typed media and untyped rows with a media MIME`() {
    assertTrue(MEDIA_SELECTION.startsWith("("))
    assertTrue(MEDIA_SELECTION.contains("media_type = ?"))
    assertTrue(MEDIA_SELECTION.contains("mime_type LIKE 'image/%'"))
    // The two branches have to stay inside one group so a caller's AND binds after both.
    assertEquals('(', MEDIA_SELECTION.first())
    assertEquals(')', MEDIA_SELECTION.last())
  }

  @Test
  fun `the bind arguments match every placeholder`() {
    assertEquals(MEDIA_SELECTION_ARGS.size, MEDIA_SELECTION.count { it == '?' })
    assertEquals(3, MEDIA_SELECTION_ARGS.size)
    assertEquals(listOf("1", "3", "2"), MEDIA_SELECTION_ARGS.toList())
  }

  @Test
  fun `no path filter is applied in SQL`() {
    // The enabled folder set is compared in Kotlin: hundreds of folders would otherwise approach
    // SQLite's bind limit, and the Android/ exclusion is gone under All files access.
    assertTrue(!MEDIA_SELECTION.contains("relative_path"))
    assertTrue(!MEDIA_SELECTION.contains("Android/"))
  }

  @Test
  fun `svgs are excluded by mime type and filename`() {
    assertTrue(MEDIA_SELECTION.contains("mime_type != 'image/svg+xml'"))
    assertTrue(MEDIA_SELECTION.contains("_display_name NOT LIKE '%.svg'"))
    assertTrue(MEDIA_SELECTION.contains("mime_type IS NULL"))
    assertTrue(MEDIA_SELECTION.contains("_display_name IS NULL"))
  }
}
