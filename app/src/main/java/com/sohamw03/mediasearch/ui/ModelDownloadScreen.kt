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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.data.ModelStore
import java.util.Locale

/**
 * Landing screen shown until the embedding model is on disk.
 *
 * Explains what the app does and downloads the pinned EmbeddingGemma 2 LiteRT-LM file from
 * HuggingFace with a resumable download (interrupted downloads continue where they left off).
 */
@Composable
fun ModelDownloadScreen(
  status: ModelStore.Status,
  accelerator: Accelerator,
  onDownload: () -> Unit,
  onDelete: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Surface(
      shape = MaterialTheme.shapes.extraLarge,
      color = MaterialTheme.colorScheme.primaryContainer,
      modifier = Modifier.size(96.dp),
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          imageVector = Icons.Outlined.Search,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.size(44.dp),
        )
      }
    }

    Spacer(modifier = Modifier.height(24.dp))
    Text(
      text = "Media Search",
      style = MaterialTheme.typography.headlineMedium,
      fontWeight = FontWeight.Bold,
    )
    Spacer(modifier = Modifier.height(10.dp))
    Text(
      text =
        "Search your photos and videos with words, a similar photo, or your live camera. " +
          "Everything is indexed and searched on this device.",
      style = MaterialTheme.typography.bodyMedium,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(modifier = Modifier.height(40.dp))

    Surface(
      shape = MaterialTheme.shapes.large,
      tonalElevation = 2.dp,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = Icons.Outlined.CloudDownload,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
          )
          Spacer(modifier = Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "EmbeddingGemma 2 (740M)",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = "Runs on ${accelerator.label} · one-time download · 462 MB",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        Spacer(modifier = Modifier.height(16.dp))

        when (status) {
          is ModelStore.Status.Missing -> {
            Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
              Text("Download model")
            }
          }

          is ModelStore.Status.Partial -> {
            val fraction =
              if (status.total > 0) (status.received.toFloat() / status.total).coerceIn(0f, 1f)
              else 0f
            LinearProgressIndicator(
              progress = { fraction },
              modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
              text =
                String.format(
                  Locale.US,
                  "Download paused at %.0f%% (%d / %d MB)",
                  fraction * 100,
                  status.received / (1024 * 1024),
                  status.total / (1024 * 1024),
                ),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
              Text("Resume download")
            }
            TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
              Text("Delete partial download")
            }
          }

          is ModelStore.Status.Downloading -> {
            val fraction =
              if (status.total > 0) (status.received.toFloat() / status.total).coerceIn(0f, 1f)
              else 0f
            LinearProgressIndicator(
              progress = { fraction },
              modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
              text =
                String.format(
                  Locale.US,
                  "Downloading… %.0f%% (%d / %d MB)",
                  fraction * 100,
                  status.received / (1024 * 1024),
                  status.total / (1024 * 1024),
                ),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          is ModelStore.Status.Error -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "Download failed: ${status.message}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
              )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
              Text("Retry download")
            }
            TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
              Text("Delete partial download")
            }
          }

          is ModelStore.Status.Ready -> {
            // The root composable switches to the main screen as soon as the model is ready.
            Text(
              text = "Model ready",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(20.dp))
    Text(
      text = "The model is downloaded from HuggingFace and stored inside this app's storage.",
      style = MaterialTheme.typography.labelSmall,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
