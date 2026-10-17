/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.sohamw03.mediasearch.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.sohamw03.mediasearch.photolibrary.PhotoAsset

/** Sends photos/videos to other apps through the Android sharesheet. */
object ShareUtils {

  /** Shares a single photo or video. */
  fun shareAsset(context: Context, asset: PhotoAsset) {
    val intent =
      Intent(Intent.ACTION_SEND).apply {
        type = if (asset.isVideo) "video/*" else "image/*"
        putExtra(Intent.EXTRA_STREAM, asset.contentUri)
        attachReadGrant(context, listOf(asset.contentUri))
      }
    context.startActivity(Intent.createChooser(intent, "Share media"))
  }

  /** Shares a multi-selection of photos and videos. */
  fun shareAssets(context: Context, assets: List<PhotoAsset>) {
    if (assets.isEmpty()) return
    if (assets.size == 1) {
      shareAsset(context, assets.first())
      return
    }
    val uris = assets.mapNotNull { it.contentUri }
    val hasVideo = assets.any { it.isVideo }
    val hasImage = assets.any { !it.isVideo }
    val intent =
      Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = if (hasVideo && hasImage) "*/*" else if (hasVideo) "video/*" else "image/*"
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
