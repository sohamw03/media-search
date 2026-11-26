package com.sohamw03.mediasearch.indexing

import com.sohamw03.mediasearch.data.recordBaseAssetId
import java.io.File
import java.nio.file.Files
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
        documentFiles = emptyMap(),
        pruneMedia = true,
      )

    assertEquals(setOf("2"), missing)
  }

  @Test
  fun `deleted audio drops every window`() {
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("7/0", "7/1", "7/2", "8/0"),
        mediaIds = setOf("8"),
        documentFiles = emptyMap(),
        pruneMedia = true,
      )

    assertEquals(setOf("7"), missing)
  }

  @Test
  fun `surviving items are not touched`() {
    val document = existingFile()
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("1", "1_part_0", "2", "doc:one"),
        mediaIds = setOf("1", "2"),
        documentFiles = mapOf("doc:one" to document),
        pruneMedia = true,
      )

    assertTrue(missing.isEmpty())
  }

  @Test
  fun `imported rows for folders that are not enabled survive`() {
    // The book above is the bug this guards: a record whose file exists on the device must never be
    // pruned just because its folder is outside the enabled set. Media is checked against every ID
    // MediaStore knows, so an off folder is not a missing file.
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("100", "100_part_0", "doc:kept"),
        mediaIds = setOf("100"),
        documentFiles = mapOf("doc:kept" to existingFile()),
        pruneMedia = true,
      )

    assertTrue(missing.isEmpty())
  }

  @Test
  fun `a document whose file is gone is pruned`() {
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("doc:gone_part_0", "doc:gone_part_0_part_1"),
        mediaIds = emptySet(),
        documentFiles = mapOf("doc:gone" to missingFile()),
        pruneMedia = false,
      )

    assertEquals(setOf("doc:gone"), missing)
  }

  @Test
  fun `a document with no resolvable location is never pruned`() {
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("doc:remote_part_0"),
        mediaIds = emptySet(),
        documentFiles = emptyMap(),
        pruneMedia = false,
      )

    assertTrue(missing.isEmpty())
  }

  @Test
  fun `an unreadable media library never prunes media rows`() {
    val missing =
      missingRecordAssetIds(
        recordIds = setOf("1", "2", "doc:gone"),
        mediaIds = emptySet(),
        documentFiles = mapOf("doc:gone" to missingFile()),
        pruneMedia = false,
      )

    assertEquals(setOf("doc:gone"), missing)
  }

  @Test
  fun `nothing is pruned without files to check`() {
    assertTrue(
      missingRecordAssetIds(
          recordIds = setOf("1", "doc:unknown"),
          mediaIds = emptySet(),
          documentFiles = emptyMap(),
          pruneMedia = false,
        )
        .isEmpty()
    )
  }

  private fun existingFile(): File = tempFile(create = true)

  private fun missingFile(): File = tempFile(create = false)

  private fun tempFile(create: Boolean): File {
    val dir = Files.createTempDirectory("prune").toFile()
    dir.deleteOnExit()
    val file = File(dir, "document.pdf")
    if (create) {
      file.createNewFile()
      file.deleteOnExit()
    }
    return file
  }
}
