package com.sohamw03.mediasearch.indexing

import com.sohamw03.mediasearch.data.recordBaseAssetId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexPruningTest {

  @Test
  fun `record base strips keyframe parts and audio windows`() {
    assertEquals("42", recordBaseAssetId("42"))
    assertEquals("42", recordBaseAssetId("42_part_0"))
    assertEquals("42", recordBaseAssetId("42_part_13"))
    assertEquals("42", recordBaseAssetId("42/0"))
    assertEquals("doc:abc", recordBaseAssetId("doc:abc"))
  }

  @Test
  fun `deleted photo removes its keyframe rows too`() {
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("1", "2", "2_part_0", "2_part_1", "3_part_0"),
        mediaIds = setOf("1", "3"),
        documentIds = emptySet(),
        pruneMedia = true,
        pruneDocuments = true,
      )

    assertEquals(setOf("2"), missing)
  }

  @Test
  fun `deleted audio drops every window`() {
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("7/0", "7/1", "7/2", "8/0"),
        mediaIds = setOf("8"),
        documentIds = emptySet(),
        pruneMedia = true,
        pruneDocuments = true,
      )

    assertEquals(setOf("7"), missing)
  }

  @Test
  fun `surviving items are not touched`() {
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("1", "1_part_0", "2", "doc:one"),
        mediaIds = setOf("1", "2"),
        documentIds = setOf("doc:one"),
        pruneMedia = true,
        pruneDocuments = true,
      )

    assertTrue(missing.isEmpty())
  }

  @Test
  fun `documents are pruned independently of media`() {
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("1", "doc:gone", "doc:kept"),
        mediaIds = setOf("1"),
        documentIds = setOf("doc:kept"),
        pruneMedia = true,
        pruneDocuments = true,
      )

    assertEquals(setOf("doc:gone"), missing)
  }

  @Test
  fun `an unreadable media library never prunes media rows`() {
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("1", "2", "doc:gone"),
        mediaIds = emptySet(),
        documentIds = emptySet(),
        pruneMedia = false,
        pruneDocuments = true,
      )

    assertEquals(setOf("doc:gone"), missing)
  }

  @Test
  fun `an unreadable document source never prunes document rows`() {
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("1", "doc:gone"),
        mediaIds = emptySet(),
        documentIds = emptySet(),
        pruneMedia = true,
        pruneDocuments = false,
      )

    assertEquals(setOf("1"), missing)
  }

  @Test
  fun `nothing is pruned when both sources are unreadable`() {
    assertTrue(
      missingRecordAssetIds(
          recordIds = setOf("1", "doc:gone"),
          mediaIds = emptySet(),
          documentIds = emptySet(),
          pruneMedia = false,
          pruneDocuments = false,
        )
        .isEmpty()
    )
  }
}
