package com.sohamw03.mediasearch.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.documents.DocumentFormats
import com.sohamw03.mediasearch.photolibrary.PhotoAsset

/** Sends media and SAF documents to other apps through the Android sharesheet. */
object ShareUtils {

  /** Shares one photo, video, or audio file. */
  fun shareAsset(context: Context, asset: PhotoAsset) =
    shareItems(context, assets = listOf(asset), documents = emptyList())

  /** Shares a multi-selection of photos, videos, and audio files. */
  fun shareAssets(context: Context, assets: List<PhotoAsset>) =
    shareItems(context, assets, emptyList())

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
              uri = document.uri,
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
