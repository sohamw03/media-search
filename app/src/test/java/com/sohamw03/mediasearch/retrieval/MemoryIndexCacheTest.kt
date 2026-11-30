package com.sohamw03.mediasearch.retrieval

import android.content.Context
import android.content.ContextWrapper
import com.google.mediapipe.tasks.retrieval.components.VectorStore
import com.google.mediapipe.tasks.retrieval.model.RetrievalRecord
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryIndexCacheTest {
  private fun tempContext(root: File): Context =
    object : ContextWrapper(null) {
      override fun getCacheDir(): File = root
    }

  @Test
  fun writeAndReadRoundTrip() {
    val dir = Files.createTempDirectory("mem_cache_test").toFile()
    try {
      val ctx = tempContext(dir)
      val emb1 = FloatArray(768) { (it % 17) * 0.05f }
      val emb2 = FloatArray(768) { -((it % 13) * 0.03f) }
      val input =
        listOf(
          MemoryIndexCache.CachedVectorRecord("photo:1", RetrievalKind.PHOTO, emb1),
          MemoryIndexCache.CachedVectorRecord("doc:2_part_0", RetrievalKind.DOCUMENT, emb2),
        )

      MemoryIndexCache.write(ctx, "media_search_vectors.db", input)
      val output = MemoryIndexCache.read(ctx, "media_search_vectors.db")

      assertNotNull(output)
      assertEquals(2, output!!.size)
      assertEquals("photo:1", output[0].id)
      assertEquals(RetrievalKind.PHOTO, output[0].kind)
      assertArrayEquals(emb1, output[0].embedding, 1e-6f)
      assertEquals("doc:2_part_0", output[1].id)
      assertEquals(RetrievalKind.DOCUMENT, output[1].kind)
      assertArrayEquals(emb2, output[1].embedding, 1e-6f)
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun databaseNameMismatchAndCorruptFileReturnNull() {
    val dir = Files.createTempDirectory("mem_cache_mismatch").toFile()
    try {
      val ctx = tempContext(dir)
      val input =
        listOf(MemoryIndexCache.CachedVectorRecord("1", RetrievalKind.PHOTO, floatArrayOf(1f, 2f)))
      MemoryIndexCache.write(ctx, "db_a.db", input)

      assertNull(MemoryIndexCache.read(ctx, "db_b.db"))

      File(dir, "memory_index_cache_v1.bin").writeBytes(byteArrayOf(1, 2, 3, 4, 5))
      assertNull(MemoryIndexCache.read(ctx, "db_a.db"))

      MemoryIndexCache.clear(ctx)
      assertNull(MemoryIndexCache.read(ctx, "db_a.db"))
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun preNormalizedSearchAndVersionFastPath() = runTest {
    var getCalls = 0
    val store =
      object : VectorStore {
        private val data =
          linkedMapOf(
            "a" to
              RetrievalRecord(
                "a",
                emptyList(),
                floatArrayOf(3f, 0f, 0f),
                mapOf("displayName" to "a.jpg"),
                null,
                null,
              ),
            "b" to
              RetrievalRecord(
                "b",
                emptyList(),
                floatArrayOf(0f, 4f, 0f),
                mapOf("displayName" to "b.jpg"),
                null,
                null,
              ),
          )

        override fun getAllRecordIds(): List<String> = data.keys.toList()

        override fun deleteAll() = data.clear()

        override fun upsert(records: List<RetrievalRecord>) {
          for (r in records) data[r.id] = r
        }

        override fun delete(ids: List<String>) {
          for (id in ids) data.remove(id)
        }

        override fun delete(metadataFilter: Map<String, String>) = Unit

        override fun search(queryEmbedding: FloatArray, topK: Int): List<RetrievalRecord> =
          emptyList()

        override fun search(
          queryEmbedding: FloatArray,
          topK: Int,
          metadataFilter: Map<String, String>,
        ): List<RetrievalRecord> = emptyList()

        override fun get(ids: List<String>): List<RetrievalRecord> {
          getCalls++
          return ids.mapNotNull { data[it] }
        }

        override fun close() = Unit
      }

    val service =
      SemanticRetrievalService(
        databaseName = "test.db",
        customVectorStore = store,
        expectedDimension = 3,
      )
    service.loadFromDatabase()

    val hits1 = service.retrieveByEmbedding(floatArrayOf(10f, 0f, 0f), limit = 2)
    assertEquals(2, hits1.size)
    assertEquals("a", hits1[0].id)
    assertEquals(1.0f, hits1[0].similarityScore ?: 0f, 1e-5f)
    assertEquals(1, getCalls)

    val hits2 = service.retrieveByEmbedding(floatArrayOf(0f, 5f, 0f), limit = 2)
    assertEquals("b", hits2[0].id)
    assertEquals(1.0f, hits2[0].similarityScore ?: 0f, 1e-5f)
    assertEquals(1, getCalls)

    service.deleteAllRecords()
    val hits3 = service.retrieveByEmbedding(floatArrayOf(10f, 0f, 0f), limit = 2)
    assertTrue(hits3.isEmpty())
    service.close()
  }
}
