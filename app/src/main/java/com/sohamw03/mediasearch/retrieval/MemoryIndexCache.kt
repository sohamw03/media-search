package com.sohamw03.mediasearch.retrieval

import android.content.Context
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object MemoryIndexCache {
  private const val TAG = "MemoryIndexCache"
  private const val CACHE_FILE_NAME = "memory_index_cache_v1.bin"
  private const val MAGIC = 0x4D534943
  private const val VERSION = 1
  private const val IO_BUFFER_BYTES = 64 * 1024
  private const val MAX_DIM = 8192

  data class CachedVectorRecord(
    val id: String,
    val kind: RetrievalKind,
    val embedding: FloatArray,
  )

  fun read(context: Context, databaseName: String): List<CachedVectorRecord>? {
    val file = cacheFile(context)
    if (!file.exists()) return null
    return try {
      DataInputStream(BufferedInputStream(FileInputStream(file), IO_BUFFER_BYTES)).use { input ->
        if (input.readInt() != MAGIC) return null
        if (input.readInt() != VERSION) return null
        if (input.readUTF() != databaseName) return null
        val count = input.readInt()
        if (count < 0) return null
        val kinds = RetrievalKind.entries
        val records = ArrayList<CachedVectorRecord>(count)
        var byteBuf = ByteArray(0)
        for (i in 0 until count) {
          val id = input.readUTF()
          val kindOrdinal = input.readUnsignedByte()
          val kind = kinds.getOrElse(kindOrdinal) { RetrievalKind.UNKNOWN }
          val dim = input.readInt()
          if (dim <= 0 || dim > MAX_DIM) return null
          val byteLen = dim * 4
          if (byteBuf.size < byteLen) {
            byteBuf = ByteArray(byteLen)
          }
          input.readFully(byteBuf, 0, byteLen)
          val floats = FloatArray(dim)
          ByteBuffer.wrap(byteBuf, 0, byteLen).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
          records.add(CachedVectorRecord(id, kind, floats))
        }
        records
      }
    } catch (e: Exception) {
      Log.w(TAG, "Failed to read memory index cache: ${e.message}")
      null
    }
  }

  fun write(context: Context, databaseName: String, records: List<CachedVectorRecord>) {
    val file = cacheFile(context)
    val tmp = File(file.parentFile, "$CACHE_FILE_NAME.tmp")
    try {
      file.parentFile?.mkdirs()
      DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), IO_BUFFER_BYTES)).use { out ->
        out.writeInt(MAGIC)
        out.writeInt(VERSION)
        out.writeUTF(databaseName)
        out.writeInt(records.size)
        var byteBuf = ByteArray(0)
        for (record in records) {
          out.writeUTF(record.id)
          out.writeByte(record.kind.ordinal)
          val emb = record.embedding
          out.writeInt(emb.size)
          val byteLen = emb.size * 4
          if (byteBuf.size < byteLen) {
            byteBuf = ByteArray(byteLen)
          }
          ByteBuffer.wrap(byteBuf, 0, byteLen).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(emb)
          out.write(byteBuf, 0, byteLen)
        }
      }
      if (file.exists() && !file.delete()) {
        Log.w(TAG, "Could not replace existing cache file")
      }
      if (!tmp.renameTo(file)) {
        tmp.delete()
      }
    } catch (e: Exception) {
      Log.w(TAG, "Failed to write memory index cache: ${e.message}")
      tmp.delete()
    }
  }

  fun clear(context: Context) {
    runCatching {
      cacheFile(context).delete()
      File(context.cacheDir, "$CACHE_FILE_NAME.tmp").delete()
    }
  }

  private fun cacheFile(context: Context): File = File(context.cacheDir, CACHE_FILE_NAME)
}
