package com.sohamw03.mediasearch.data

import java.io.File

/** SQLite databases start with this 16-byte header, including the terminating NUL. */
private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

/** Sidecar files SQLite keeps next to a database. */
internal val SQLITE_SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")

/**
 * Cheap check that [file] starts like a SQLite database, without opening it.
 *
 * Used at startup to tell a complete database from a copy that a crash truncated. Opening the
 * file would create an empty database for a missing path and could throw for a partial one.
 */
internal fun looksLikeSqliteDatabase(file: File): Boolean {
  if (!file.exists() || file.length() < SQLITE_HEADER.size) return false
  return try {
    file.inputStream().use { input ->
      val header = ByteArray(SQLITE_HEADER.size)
      var read = 0
      while (read < header.size) {
        val count = input.read(header, read, header.size - read)
        if (count < 0) return false
        read += count
      }
      header.contentEquals(SQLITE_HEADER)
    }
  } catch (t: Throwable) {
    false
  }
}
