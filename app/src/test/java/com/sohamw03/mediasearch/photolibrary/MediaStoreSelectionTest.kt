package com.sohamw03.mediasearch.photolibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStoreSelectionTest {

  @Test
  fun `the media type group is parenthesized before the bucket filter`() {
    val (selection, args) = bucketMediaQuery(listOf("audio-folder"))

    assertTrue(selection.startsWith("("))
    assertTrue(selection.contains(") AND bucket_id IN (?)"))
    assertEquals(MEDIA_TYPE_ARGS.size + 1, args.size)
    assertEquals(args.size, selection.count { it == '?' })
    assertEquals("audio-folder", args.last())
  }

  @Test
  fun `bucket arguments follow the media type arguments`() {
    val (selection, args) = bucketMediaQuery(listOf("first", "second"))

    assertTrue(selection.contains("bucket_id IN (?,?)"))
    assertEquals(listOf("first", "second"), args.takeLast(2))
  }
}
