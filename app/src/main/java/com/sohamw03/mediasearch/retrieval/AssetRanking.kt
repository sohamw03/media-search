package com.sohamw03.mediasearch.retrieval

/**
 * Indices of the best-scoring row per asset, ordered by score and capped at [limit].
 *
 * Audio windows and keyframe rows resolve to their asset, so one item never fills the result
 * page with several near-identical rows. [assetIdAt] maps a row index to the asset it belongs to.
 */
internal fun bestRecordIndexPerAsset(
  scores: FloatArray,
  limit: Int,
  assetIdAt: (Int) -> String,
): List<Int> {
  if (limit <= 0 || scores.isEmpty()) return emptyList()
  val bestIndexByAsset = HashMap<String, Int>(scores.size)
  for (index in scores.indices) {
    val assetId = assetIdAt(index)
    val previous = bestIndexByAsset[assetId]
    if (previous == null || scores[index] > scores[previous]) {
      bestIndexByAsset[assetId] = index
    }
  }
  return bestIndexByAsset.values.sortedByDescending { scores[it] }.take(limit)
}
