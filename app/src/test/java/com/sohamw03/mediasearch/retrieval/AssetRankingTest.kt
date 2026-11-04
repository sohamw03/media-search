package com.sohamw03.mediasearch.retrieval

import com.sohamw03.mediasearch.indexing.recordBaseAssetId
import org.junit.Assert.assertEquals
import org.junit.Test

class AssetRankingTest {

  private val recordIds =
    listOf("10/0", "10/1", "20", "30_part_0", "30_part_1", "doc:report_part_0", "doc:report_part_1")
  private val scores = floatArrayOf(0.2f, 0.9f, 0.5f, 0.4f, 0.8f, 0.7f, 0.1f)

  @Test
  fun `only the best row of each asset survives`() {
    assertEquals(listOf(1, 4, 5, 2), rank(limit = 10))
  }

  @Test
  fun `the limit applies after window and keyframe rows are collapsed`() {
    assertEquals(listOf(1, 4), rank(limit = 2))
  }

  private fun rank(limit: Int): List<Int> =
    bestRecordIndexPerAsset(scores, limit) { index -> recordBaseAssetId(recordIds[index]) }
}
