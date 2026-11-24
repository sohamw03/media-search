package com.sohamw03.mediasearch.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.documents.DocumentFormats
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import java.io.File

/** Sends media and documents to other apps through the Android sharesheet. */
object ShareUtils {

  /** Shares one photo, video, or audio file. */
  fun shareAsset(context: Context, asset: PhotoAsset) =
    shareItems(context, assets = listOf(asset), documents = emptyList())

  /** Shares a multi-selection of photos, videos, and audio files. */
  fun shareAssets(context: Context, assets: List<PhotoAsset>) =
    shareItems(context, assets, emptyList())

  /**
   * Shares one document file through the same sheet as media: FileProvider URI, MIME type, and
   * the app's existing chooser path.
   */
  fun shareDocument(context: Context, document: DocumentAsset) =
    shareItems(context, assets = emptyList(), documents = listOf(document))

  /**
   * Hands one media file to another app for a single view action. The chooser is shown every time,
   * so the user picks the target app per action instead of setting a default.
   */
  fun openWith(context: Context, asset: PhotoAsset) {
    val mimeType =
      when {
        asset.isVideo -> "video/*"
        asset.isAudio -> "audio/*"
        else -> "image/*"
      }
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(asset.contentUri, mimeType)
    intent.attachReadGrant(context, listOf(asset.contentUri))
    context.startActivity(Intent.createChooser(intent, "Open with"))
  }

  /** Shares media and document selections together, granting receivers access to every URI. */
  fun shareItems(
    context: Context,
    assets: List<PhotoAsset>,
    documents: List<DocumentAsset>,
  ) {
    val attachments =
      buildList {
        for (asset in assets) {
          add(
            ShareAttachment(
              uri = asset.contentUri,
              mimeType =
                when {
                  asset.isVideo -> "video/*"
                  asset.isAudio -> "audio/*"
                  else -> "image/*"
                },
            )
          )
        }
        for (document in documents) {
          add(
            ShareAttachment(
              uri = toFileProviderUri(context, document.uri),
              mimeType =
                document.mimeType.takeUnless {
                  it.isBlank() || it == "application/octet-stream"
                } ?: DocumentFormats.mimeTypeFor(document.kind),
            )
          )
        }
      }
    if (attachments.isEmpty()) return

    val uris = attachments.map { it.uri }
    val mimeTypes = attachments.map { it.mimeType }.distinct()
    val intent =
      if (attachments.size == 1) Intent(Intent.ACTION_SEND) else Intent(Intent.ACTION_SEND_MULTIPLE)
    intent.type = if (mimeTypes.size == 1) mimeTypes.single() else "*/*"
    if (attachments.size == 1) {
      intent.putExtra(Intent.EXTRA_STREAM, uris.single())
    } else {
      intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    if (mimeTypes.size > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
    intent.attachReadGrant(context, uris)
    context.startActivity(Intent.createChooser(intent, "Share files"))
  }

  private data class ShareAttachment(val uri: Uri, val mimeType: String)

  /**
   * Grants receivers read access to [uris], including when the intent goes through the chooser:
   * the permission flag alone is not always propagated, but a [ClipData] grant is.
   */
  private fun Intent.attachReadGrant(context: Context, uris: List<Uri>) {
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val first = uris.firstOrNull() ?: return
    val clip = ClipData.newRawUri("media", first)
    uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
    clipData = clip
  }
}

/**
 * A document lives at a real file path, so opening or sharing it has to hand another app a
 * FileProvider URI; a raw `file://` URI makes the receiving app throw. Content URIs pass through.
 */
internal fun toFileProviderUri(context: Context, uri: Uri): Uri {
  if (uri.scheme != "file") return uri
  val file = uri.path?.let(::File) ?: return uri
  return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}
