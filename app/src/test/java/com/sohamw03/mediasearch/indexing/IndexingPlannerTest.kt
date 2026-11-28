package com.sohamw03.mediasearch.indexing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexingPlannerTest {

  @Test
  fun `legacy db import adopts all 3050 items without re-embedding or deletion`() {
    val mediaCandidates =
      (1..2500).map { index -> MediaCandidate(id = "m$index", fingerprint = "fp_$index") }
    val docCandidates =
      (1..550).map { index ->
        DocumentCandidate(id = "d$index", lastModified = 1000L + index, sizeBytes = 500L + index)
      }
    val indexedIds =
      (mediaCandidates.map { it.id } + docCandidates.map { it.id }).toSet()

    val plan =
      IndexingPlanner.plan(
        mediaCandidates = mediaCandidates,
        documentCandidates = docCandidates,
        indexedAssetIds = indexedIds,
        localMediaFingerprints = emptyMap(),
        localDocumentBaselines = emptyMap(),
        embeddedMeta = emptyMap(),
        unavailableAssetIds = emptySet(),
      )

    assertTrue(plan.mediaToEmbed.isEmpty())
    assertTrue(plan.mediaToReplace.isEmpty())
    assertTrue(plan.documentsToEmbed.isEmpty())
    assertTrue(plan.documentsToReplace.isEmpty())
    assertEquals(2500, plan.adoptedMediaFingerprints.size)
    assertEquals(550, plan.adoptedDocumentMeta.size)
    assertEquals(3050, plan.alreadyIndexedIds.size)
    assertEquals(3050, plan.initialProcessedCount)
  }

  @Test
  fun `modified media by local or embedded fingerprint is placed in mediaToReplace`() {
    val candidates =
      listOf(
        MediaCandidate(id = "m_local_changed", fingerprint = "new_fp_1"),
        MediaCandidate(id = "m_embedded_changed", fingerprint = "new_fp_2"),
        MediaCandidate(id = "m_unchanged", fingerprint = "same_fp"),
      )

    val plan =
      IndexingPlanner.plan(
        mediaCandidates = candidates,
        documentCandidates = emptyList(),
        indexedAssetIds = setOf("m_local_changed", "m_embedded_changed", "m_unchanged"),
        localMediaFingerprints =
          mapOf(
            "m_local_changed" to "old_fp_1",
            "m_unchanged" to "same_fp",
          ),
        localDocumentBaselines = emptyMap(),
        embeddedMeta =
          mapOf(
            "m_embedded_changed" to EmbeddedVectorMeta(fingerprint = "old_fp_2"),
          ),
      )

    assertEquals(listOf("m_local_changed", "m_embedded_changed"), plan.mediaToReplace)
    assertTrue(plan.mediaToEmbed.isEmpty())
    assertEquals(setOf("m_unchanged"), plan.alreadyIndexedIds)
    assertEquals(1, plan.initialProcessedCount)
  }

  @Test
  fun `modified document by local or embedded meta is placed in documentsToReplace`() {
    val candidates =
      listOf(
        DocumentCandidate(id = "d_local_changed", lastModified = 200L, sizeBytes = 50L),
        DocumentCandidate(id = "d_embedded_changed", lastModified = 100L, sizeBytes = 99L),
        DocumentCandidate(id = "d_unchanged", lastModified = 300L, sizeBytes = 70L),
      )

    val plan =
      IndexingPlanner.plan(
        mediaCandidates = emptyList(),
        documentCandidates = candidates,
        indexedAssetIds = setOf("d_local_changed", "d_embedded_changed", "d_unchanged"),
        localMediaFingerprints = emptyMap(),
        localDocumentBaselines =
          mapOf(
            "d_local_changed" to DocumentBaseline(lastModified = 100L, sizeBytes = 50L),
            "d_unchanged" to DocumentBaseline(lastModified = 300L, sizeBytes = 70L),
          ),
        embeddedMeta =
          mapOf(
            "d_embedded_changed" to
              EmbeddedVectorMeta(docLastModified = 100L, docSizeBytes = 50L),
          ),
      )

    assertEquals(listOf("d_local_changed", "d_embedded_changed"), plan.documentsToReplace)
    assertTrue(plan.documentsToEmbed.isEmpty())
    assertEquals(setOf("d_unchanged"), plan.alreadyIndexedIds)
    assertEquals(1, plan.initialProcessedCount)
  }

  @Test
  fun `unavailable healing separates healed from active and counts skipped unavailable in processed`() {
    val mediaCandidates =
      listOf(
        MediaCandidate(id = "m_healed", fingerprint = "fp_healed"),
        MediaCandidate(id = "m_still_bad", fingerprint = "fp_bad"),
        MediaCandidate(id = "m_pending", fingerprint = "fp_pending"),
      )

    val plan =
      IndexingPlanner.plan(
        mediaCandidates = mediaCandidates,
        documentCandidates = emptyList(),
        indexedAssetIds = setOf("m_healed"),
        localMediaFingerprints = mapOf("m_healed" to "fp_healed"),
        localDocumentBaselines = emptyMap(),
        unavailableAssetIds = setOf("m_healed", "m_still_bad"),
      )

    assertEquals(setOf("m_healed"), plan.healedUnavailableIds)
    assertEquals(setOf("m_still_bad"), plan.activeUnavailableIds)
    assertFalse("m_healed" in plan.activeUnavailableIds)
    assertEquals(setOf("m_healed"), plan.alreadyIndexedIds)
    assertEquals(listOf("m_pending"), plan.mediaToEmbed)
    assertTrue(plan.mediaToReplace.isEmpty())
    // 3 total - 1 pending = 2 (m_healed + m_still_bad)
    assertEquals(2, plan.initialProcessedCount)
  }

  @Test
  fun `partitionImportedAssets separates enabled, disabled on-disk, and missing`() {
    val partition =
      IndexingPlanner.partitionImportedAssets(
        presentAssetIds = setOf("m_enabled", "m_disabled_media", "d_disabled_doc", "m_deleted"),
        enabledAssetIds = setOf("m_enabled"),
        allDiskMediaIds = setOf("m_enabled", "m_disabled_media"),
        existingDocIds = setOf("d_disabled_doc"),
      )

    assertEquals(setOf("m_enabled"), partition.activeIds)
    assertEquals(setOf("m_disabled_media", "d_disabled_doc"), partition.toParkIds)
    assertEquals(setOf("m_deleted"), partition.missingIds)
  }

  @Test
  fun `skipped document with matching baseline is settled and re-attempted when modified`() {
    val plan =
      IndexingPlanner.plan(
        mediaCandidates = emptyList(),
        documentCandidates =
          listOf(
            DocumentCandidate("doc:locked_same", lastModified = 100L, sizeBytes = 500L),
            DocumentCandidate("doc:locked_changed", lastModified = 200L, sizeBytes = 600L),
          ),
        indexedAssetIds = emptySet(),
        localMediaFingerprints = emptyMap(),
        localDocumentBaselines =
          mapOf(
            "doc:locked_same" to DocumentBaseline(100L, 500L, skipped = true),
            "doc:locked_changed" to DocumentBaseline(100L, 500L, skipped = true),
          ),
      )

    assertEquals(listOf("doc:locked_changed"), plan.documentsToEmbed)
    assertTrue(plan.documentsToReplace.isEmpty())
    assertEquals(1, plan.initialProcessedCount)
  }
}
