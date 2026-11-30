package com.sohamw03.mediasearch.retrieval

import com.google.mediapipe.tasks.retrieval.components.VectorStore
import com.google.mediapipe.tasks.retrieval.model.RetrievalRecord
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorIndexIntegrityTest {
  private fun emptyStore(
    onGetAllIds: () -> List<String> = { emptyList() },
    onGet: (List<String>) -> List<RetrievalRecord> = { emptyList() },
  ): VectorStore =
    object : VectorStore {
      override fun getAllRecordIds(): List<String> = onGetAllIds()
      override fun deleteAll() = Unit
      override fun upsert(records: List<RetrievalRecord>) = Unit
      override fun delete(ids: List<String>) = Unit
      override fun delete(metadataFilter: Map<String, String>) = Unit
      override fun search(queryEmbedding: FloatArray, topK: Int): List<RetrievalRecord> = emptyList()
      override fun search(
        queryEmbedding: FloatArray,
        topK: Int,
        metadataFilter: Map<String, String>,
      ): List<RetrievalRecord> = emptyList()
      override fun get(ids: List<String>): List<RetrievalRecord> = onGet(ids)
      override fun close() = Unit
    }

  @Test
  fun mismatchedDimensionRecordsAreSkippedAndMismatchedQueryThrows() = runTest {
    val records =
      mapOf(
        "good" to
          RetrievalRecord(
            "good",
            emptyList(),
            floatArrayOf(1f, 0f, 0f),
            mapOf("displayName" to "good.jpg"),
            null,
            null,
          ),
        "bad" to
          RetrievalRecord(
            "bad",
            emptyList(),
            floatArrayOf(1f, 0f),
            mapOf("displayName" to "bad.jpg"),
            null,
            null,
          ),
      )
    val service =
      SemanticRetrievalService(
        databaseName = "dim.db",
        customVectorStore = emptyStore(
          onGetAllIds = { records.keys.toList() },
          onGet = { ids -> ids.mapNotNull { records[it] } },
        ),
        expectedDimension = 3,
      )

    val hits = service.retrieveByEmbedding(floatArrayOf(1f, 0f, 0f), limit = 10)
    assertEquals(1, hits.size)
    assertEquals("good", hits.single().id)

    var threw = false
    try {
      service.retrieveByEmbedding(floatArrayOf(1f, 0f), limit = 10)
    } catch (e: IllegalArgumentException) {
      threw = true
    }
    assertTrue("Expected IllegalArgumentException for mismatched query dimension", threw)
    service.close()
  }

  @Test
  fun persistentReadFailureFlagsCorruptWhileNoSuchTableDoesNot() = runTest {
    val benignService =
      SemanticRetrievalService(
        databaseName = "new.db",
        customVectorStore = emptyStore(onGetAllIds = { throw IllegalStateException("no such table: rag_vector_store") }),
      )
    benignService.loadFromDatabase()
    assertFalse(benignService.isIndexCorrupt.value)
    assertFalse(benignService.isIndexLoaded.value)
    benignService.close()

    val corruptService =
      SemanticRetrievalService(
        databaseName = "corrupt.db",
        customVectorStore = emptyStore(onGetAllIds = { throw IllegalStateException("database disk image is malformed") }),
      )
    corruptService.loadFromDatabase()
    assertTrue(corruptService.isIndexCorrupt.value)
    assertFalse(corruptService.isIndexLoaded.value)
    corruptService.close()
  }

  @Test
  fun batchReadIsolatesSinglePoisonedRowWithoutLosingHealthyRows() = runTest {
    val healthy1 =
      RetrievalRecord("h1", emptyList(), floatArrayOf(1f, 0f, 0f), mapOf("displayName" to "1.jpg"), null, null)
    val healthy2 =
      RetrievalRecord("h2", emptyList(), floatArrayOf(0f, 1f, 0f), mapOf("displayName" to "2.jpg"), null, null)
    val store =
      emptyStore(
        onGetAllIds = { listOf("h1", "poison", "h2") },
        onGet = { ids ->
          if ("poison" in ids) throw IllegalStateException("bad row")
          ids.mapNotNull {
            when (it) {
              "h1" -> healthy1
              "h2" -> healthy2
              else -> null
            }
          }
        },
      )

    val service =
      SemanticRetrievalService(
        databaseName = "isolated.db",
        customVectorStore = store,
        expectedDimension = 3,
      )
    val hits = service.retrieveByEmbedding(floatArrayOf(1f, 0f, 0f), limit = 10)
    assertEquals(2, hits.size)
    assertEquals("h1", hits[0].id)
    assertFalse(service.isIndexCorrupt.value)
    service.close()
  }
}
