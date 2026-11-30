package com.sohamw03.mediasearch.documents

import org.junit.Assert.assertEquals
import org.junit.Test

class DocumentTextExtractorTest {
  @Test
  fun decodeTextBytesHandlesTruncatedMultiByteUtf8WithoutMojibake() {
    val original = "Hello 世界"
    val fullBytes = original.toByteArray(Charsets.UTF_8)
    // Cut off the last byte of '界' (3-byte UTF-8 sequence) to simulate hitting the 800 KB cap.
    val truncatedBytes = fullBytes.copyOf(fullBytes.size - 1)
    assertEquals("Hello 世", decodeTextBytes(truncatedBytes, truncated = true))
  }

  @Test
  fun decodeTextBytesFallsBackToWindows1252OnInvalidUtf8() {
    val win1252Bytes = byteArrayOf(0x48, 0x69, 0x20, 0x93.toByte(), 0x61, 0x94.toByte())
    assertEquals("Hi \u201Ca\u201D", decodeTextBytes(win1252Bytes, truncated = false))
  }
}
