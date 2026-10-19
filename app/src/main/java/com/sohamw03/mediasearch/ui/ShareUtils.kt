package com.sohamw03.mediasearch.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.sohamw03.mediasearch.photolibrary.PhotoAsset

/** Sends photos, videos, and audio to other apps through the Android sharesheet. */
object ShareUtils {

  /** Shares a single photo, video, or audio file. */
  fun shareAsset(context: Context, asset: PhotoAsset) {
    val intent =
      Intent(Intent.ACTION_SEND).apply {
        type =
          when {
            asset.isVideo -> "video/*"
            asset.isAudio -> "audio/*"
            else -> "image/*"
          }
        putExtra(Intent.EXTRA_STREAM, asset.contentUri)
        attachReadGrant(context, listOf(asset.contentUri))
      }
    context.startActivity(Intent.createChooser(intent, "Share media"))
  }

  /** Shares a multi-selection of photos, videos, and audio files. */
  fun shareAssets(context: Context, assets: List<PhotoAsset>) {
    if (assets.isEmpty()) return
    if (assets.size == 1) {
      shareAsset(context, assets.first())
      return
    }
    val uris = assets.mapNotNull { it.contentUri }
    val kinds =
      assets
        .map {
          when {
            it.isVideo -> "video"
            it.isAudio -> "audio"
            else -> "image"
          }
        }
        .toSet()
    val intent =
      Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type =
          when {
            kinds.size != 1 -> "*/*"
            kinds.first() == "video" -> "video/*"
            kinds.first() == "audio" -> "audio/*"
            else -> "image/*"
          }
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        attachReadGrant(context, uris)
      }
    context.startActivity(Intent.createChooser(intent, "Share media"))
  }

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
