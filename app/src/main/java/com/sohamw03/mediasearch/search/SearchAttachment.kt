package com.sohamw03.mediasearch.search

import android.net.Uri

/** What an attached query file contributes to the search. */
enum class SearchAttachmentKind {
  /** A still image, embedded as an image part. */
  Image,

  /** A video, embedded through one representative frame. */
  Video,

  /** An audio file or a live recording, embedded as audio parts. */
  Audio,

  /** A document, whose extracted text is folded into the text query. */
  Text,
}

/**
 * One file attached to the search query.
 *
 * The payload (encoded pixels, PCM samples, extracted text) is deliberately not part of this
 * state: it is built once per attachment by the view model and cached there, so recomposition and
 * chip resizing never touch megabytes of bytes.
 */
data class SearchAttachment(
  val id: Long,
  val displayName: String,
  val mimeType: String,
  val kind: SearchAttachmentKind,
  /** Null for a live recording, which has no file behind it. */
  val sourceUri: Uri? = null,
  /** Library asset this attachment came from, excluded from its own results. */
  val seedAssetId: String? = null,
  val durationMs: Long? = null,
) {
  /** Short label for the chip when the full name does not fit. */
  val shortLabel: String
    get() {
      val base =
        when (kind) {
          SearchAttachmentKind.Image -> displayName.ifBlank { "Photo" }
          SearchAttachmentKind.Video -> displayName.ifBlank { "Video" }
          SearchAttachmentKind.Audio -> displayName.ifBlank { "Audio" }
          SearchAttachmentKind.Text -> displayName.ifBlank { "Document" }
        }
      // The preview already says what the file is; the extension only eats label room.
      val stem = base.substringBeforeLast('.', base)
      return stem.ifBlank { base }
    }
}

/** An attachment may be added only while this many are attached. */
const val MAX_SEARCH_ATTACHMENTS = 10

/** Characters of extracted document text used as a query, split over a few model windows. */
const val MAX_ATTACHMENT_TEXT_CHARS = 2_000
