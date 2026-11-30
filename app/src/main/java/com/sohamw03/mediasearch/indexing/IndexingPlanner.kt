package com.sohamw03.mediasearch.indexing

data class MediaCandidate(
  val id: String,
  val fingerprint: String,
)

data class DocumentCandidate(
  val id: String,
  val lastModified: Long,
  val sizeBytes: Long,
)

data class EmbeddedVectorMeta(
  val fingerprint: String? = null,
  val docLastModified: Long? = null,
  val docSizeBytes: Long? = null,
)

data class DocumentBaseline(
  val lastModified: Long,
  val sizeBytes: Long,
  val skipped: Boolean = false,
)

data class IndexRunPlan(
  val alreadyIndexedIds: Set<String>,
  val healedUnavailableIds: Set<String>,
  val activeUnavailableIds: Set<String>,
  val adoptedMediaFingerprints: Map<String, String>,
  val adoptedDocumentMeta: Map<String, DocumentBaseline>,
  val mediaToEmbed: List<String>,
  val mediaToReplace: List<String>,
  val documentsToEmbed: List<String>,
  val documentsToReplace: List<String>,
  val initialProcessedCount: Int,
)

data class ImportPartition(
  val activeIds: Set<String>,
  val toParkIds: Set<String>,
  val missingIds: Set<String>,
)

object IndexingPlanner {
  fun plan(
    mediaCandidates: List<MediaCandidate>,
    documentCandidates: List<DocumentCandidate>,
    indexedAssetIds: Set<String>,
    localMediaFingerprints: Map<String, String>,
    localDocumentBaselines: Map<String, DocumentBaseline>,
    embeddedMeta: Map<String, EmbeddedVectorMeta> = emptyMap(),
    unavailableAssetIds: Set<String> = emptySet(),
  ): IndexRunPlan {
    val healedUnavailableIds = unavailableAssetIds.intersect(indexedAssetIds)
    val activeUnavailableIds = unavailableAssetIds - healedUnavailableIds

    val alreadyIndexedIds = LinkedHashSet<String>()
    val adoptedMediaFingerprints = LinkedHashMap<String, String>()
    val adoptedDocumentMeta = LinkedHashMap<String, DocumentBaseline>()
    val mediaToEmbed = ArrayList<String>()
    val mediaToReplace = ArrayList<String>()
    val documentsToEmbed = ArrayList<String>()
    val documentsToReplace = ArrayList<String>()

    for (media in mediaCandidates) {
      if (media.id in activeUnavailableIds) continue
      if (media.id !in indexedAssetIds) {
        mediaToEmbed.add(media.id)
        continue
      }
      val localFp = localMediaFingerprints[media.id]
      if (localFp != null) {
        if (localFp == media.fingerprint) {
          alreadyIndexedIds.add(media.id)
        } else {
          mediaToReplace.add(media.id)
        }
      } else {
        val embeddedFp = embeddedMeta[media.id]?.fingerprint
        if (embeddedFp == null || embeddedFp == media.fingerprint) {
          adoptedMediaFingerprints[media.id] = media.fingerprint
          alreadyIndexedIds.add(media.id)
        } else {
          mediaToReplace.add(media.id)
        }
      }
    }

    for (doc in documentCandidates) {
      if (doc.id in activeUnavailableIds) continue
      if (doc.id !in indexedAssetIds) {
        val localDoc = localDocumentBaselines[doc.id]
        if (
          localDoc != null &&
            localDoc.skipped &&
            localDoc.lastModified == doc.lastModified &&
            localDoc.sizeBytes == doc.sizeBytes
        ) {
          continue
        }
        documentsToEmbed.add(doc.id)
        continue
      }
      val localDoc = localDocumentBaselines[doc.id]
      if (localDoc != null) {
        if (!localDoc.skipped && localDoc.lastModified == doc.lastModified && localDoc.sizeBytes == doc.sizeBytes) {
          alreadyIndexedIds.add(doc.id)
        } else {
          documentsToReplace.add(doc.id)
        }
      } else {
        val meta = embeddedMeta[doc.id]
        val matchesEmbedded =
          meta?.docLastModified == null ||
            meta.docSizeBytes == null ||
            (meta.docLastModified == doc.lastModified && meta.docSizeBytes == doc.sizeBytes)
        if (matchesEmbedded) {
          adoptedDocumentMeta[doc.id] = DocumentBaseline(doc.lastModified, doc.sizeBytes)
          alreadyIndexedIds.add(doc.id)
        } else {
          documentsToReplace.add(doc.id)
        }
      }
    }

    val totalEnabledCount = mediaCandidates.size + documentCandidates.size
    val pendingCount =
      mediaToEmbed.size + mediaToReplace.size + documentsToEmbed.size + documentsToReplace.size
    val initialProcessedCount = (totalEnabledCount - pendingCount).coerceAtLeast(0)

    return IndexRunPlan(
      alreadyIndexedIds = alreadyIndexedIds,
      healedUnavailableIds = healedUnavailableIds,
      activeUnavailableIds = activeUnavailableIds,
      adoptedMediaFingerprints = adoptedMediaFingerprints,
      adoptedDocumentMeta = adoptedDocumentMeta,
      mediaToEmbed = mediaToEmbed,
      mediaToReplace = mediaToReplace,
      documentsToEmbed = documentsToEmbed,
      documentsToReplace = documentsToReplace,
      initialProcessedCount = initialProcessedCount,
    )
  }

  fun partitionImportedAssets(
    presentAssetIds: Set<String>,
    enabledAssetIds: Set<String>,
    allDiskMediaIds: Set<String>?,
    existingDocIds: Set<String>,
  ): ImportPartition {
    val activeIds = LinkedHashSet<String>()
    val toParkIds = LinkedHashSet<String>()
    val missingIds = LinkedHashSet<String>()

    for (id in presentAssetIds) {
      when {
        id in enabledAssetIds -> activeIds.add(id)
        allDiskMediaIds == null -> toParkIds.add(id)
        id in allDiskMediaIds || id in existingDocIds -> toParkIds.add(id)
        else -> missingIds.add(id)
      }
    }

    return ImportPartition(
      activeIds = activeIds,
      toParkIds = toParkIds,
      missingIds = missingIds,
    )
  }
}
