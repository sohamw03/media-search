package com.sohamw03.mediasearch.data

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ModelStoreVerificationTest {
  @Test
  fun sha256HexMatchesKnownVectors() {
    val dir = Files.createTempDirectory("model_sha_test").toFile()
    try {
      val file = dir.resolve("sample.bin")
      file.writeBytes("abc".toByteArray(Charsets.US_ASCII))
      assertEquals(
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        ModelStore.sha256Hex(file),
      )

      file.writeBytes("abd".toByteArray(Charsets.US_ASCII))
      assertNotEquals(
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        ModelStore.sha256Hex(file),
      )
    } finally {
      dir.deleteRecursively()
    }
  }
}
