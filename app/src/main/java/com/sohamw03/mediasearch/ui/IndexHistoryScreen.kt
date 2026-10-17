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

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.data.IndexHistoryEntry
import com.sohamw03.mediasearch.data.IndexHistoryKind
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Maintenance actions that need a confirmation before running. */
private enum class IndexMaintenanceAction {
  REBUILD,
  IMPORT,
  DELETE_DATA,
  CLEAR_HISTORY,
}

/**
 * Lists every recorded indexing event (index installations and background runs) and offers index
 * maintenance actions: rebuild, import a database file, delete data, clear the log.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IndexHistoryScreen(viewModel: MediaSearchViewModel, onDismiss: () -> Unit) {
  val history by viewModel.indexHistory.collectAsState()
  val dbStats by viewModel.indexDbStats.collectAsState()
  val isBusy by viewModel.isIndexMaintenanceRunning.collectAsState()
  var pendingAction by remember { mutableStateOf<IndexMaintenanceAction?>(null) }

  val importLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importIndexFromUri(uri)
    }

  LaunchedEffect(Unit) { viewModel.refreshIndexHistory() }
  BackHandler(onBack = onDismiss)

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("Index history", fontWeight = FontWeight.Bold)
            Text(
              text = "How the search index was built",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        navigationIcon = {
          IconButton(onClick = onDismiss) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
          }
        },
      )
    }
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      item {
        CurrentIndexCard(
          recordCount = dbStats?.recordCount ?: 0,
          sizeBytes = dbStats?.fileBytes ?: 0L,
          lastModifiedMillis = dbStats?.lastModifiedMillis ?: 0L,
        )
      }

      item {
        MaintenanceActions(
          isBusy = isBusy,
          onAction = { pendingAction = it },
        )
      }

      item {
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = "EVENTS",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (history.isEmpty()) {
        item {
          Text(
            text = "No events recorded yet. Import an index file or run indexing to see " +
              "entries here.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        items(history, key = { it.id }) { entry -> HistoryEntryCard(entry) }
      }
    }
  }

  val action = pendingAction
  if (action != null) {
    val (title, message, confirmLabel) =
      when (action) {
        IndexMaintenanceAction.REBUILD ->
          Triple(
            "Rebuild the search index?",
            "Every photo and video will be embedded again. This can take a while on large " +
              "libraries.",
            "Rebuild",
          )
        IndexMaintenanceAction.IMPORT ->
          Triple(
            "Import an index file?",
            "Pick a Media Search index database (.db) you moved to this phone. It replaces the " +
              "current index; anything it doesn't cover is indexed in the background afterwards.",
            "Choose file",
          )
        IndexMaintenanceAction.DELETE_DATA ->
          Triple(
            "Delete index data?",
            "All embeddings are deleted and search returns nothing until you rebuild the index " +
              "or import an index file.",
            "Delete",
          )
        IndexMaintenanceAction.CLEAR_HISTORY ->
          Triple(
            "Clear index history?",
            "Only this event log is cleared; the index itself is untouched.",
            "Clear",
          )
      }
    AlertDialog(
      onDismissRequest = { pendingAction = null },
      title = { Text(title) },
      text = { Text(message) },
      confirmButton = {
        TextButton(
          onClick = {
            pendingAction = null
            when (action) {
              IndexMaintenanceAction.REBUILD -> viewModel.clearAndRestartIndexing()
              IndexMaintenanceAction.IMPORT -> importLauncher.launch(arrayOf("*/*"))
              IndexMaintenanceAction.DELETE_DATA -> viewModel.deleteIndexData()
              IndexMaintenanceAction.CLEAR_HISTORY -> viewModel.clearIndexHistory()
            }
          }
        ) {
          Text(confirmLabel)
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingAction = null }) { Text("Cancel") }
      },
    )
  }
}

@Composable
private fun CurrentIndexCard(recordCount: Int, sizeBytes: Long, lastModifiedMillis: Long) {
  Surface(shape = RoundedCornerShape(14.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(14.dp)) {
      Text(
        text = "Current index",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
      )
      Spacer(modifier = Modifier.height(6.dp))
      if (recordCount == 0 && sizeBytes == 0L) {
        Text(
          text = "No index on this device yet.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        IndexInfoLine("Searchable records", formatCount(recordCount))
        IndexInfoLine("Database size", formatBytes(sizeBytes))
        if (lastModifiedMillis > 0) {
          IndexInfoLine("Last written", formatDateTime(lastModifiedMillis))
        }
      }
    }
  }
}

@Composable
private fun IndexInfoLine(label: String, value: String) {
  Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(150.dp),
    )
    Text(text = value, style = MaterialTheme.typography.bodySmall)
  }
}

@Composable
private fun MaintenanceActions(
  isBusy: Boolean,
  onAction: (IndexMaintenanceAction) -> Unit,
) {
  Column {
    if (isBusy) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(modifier = Modifier.width(10.dp))
        Text("Working…", style = MaterialTheme.typography.bodySmall)
      }
      LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(
        onClick = { onAction(IndexMaintenanceAction.REBUILD) },
        enabled = !isBusy,
        modifier = Modifier.weight(1f),
      ) {
        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("Rebuild")
      }
      OutlinedButton(
        onClick = { onAction(IndexMaintenanceAction.IMPORT) },
        enabled = !isBusy,
        modifier = Modifier.weight(1f),
      ) {
        Text("Import file")
      }
    }
    Spacer(modifier = Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(
        onClick = { onAction(IndexMaintenanceAction.DELETE_DATA) },
        enabled = !isBusy,
        modifier = Modifier.weight(1f),
      ) {
        Text("Delete data")
      }
      OutlinedButton(
        onClick = { onAction(IndexMaintenanceAction.CLEAR_HISTORY) },
        enabled = !isBusy,
        modifier = Modifier.weight(1f),
      ) {
        Text("Clear log")
      }
    }
  }
}

@Composable
private fun HistoryEntryCard(entry: IndexHistoryEntry) {
  Surface(shape = RoundedCornerShape(12.dp), tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = if (entry.kind == IndexHistoryKind.SEEDED) Icons.Default.Info else Icons.Default.Refresh,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text =
            if (entry.kind == IndexHistoryKind.SEEDED) "Index installed" else "Indexing run",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        Text(
          text = formatDateTime(entry.finishedAtMillis),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = triggerLabel(entry.trigger),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = entrySummary(entry),
        style = MaterialTheme.typography.bodySmall,
      )
      if (!entry.completed) {
        Text(
          text = "Interrupted before finishing",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.error,
        )
      }
      Text(
        text = "Index after event: ${formatCount(entry.dbRecords)} records · ${formatBytes(entry.dbBytes)}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

private fun entrySummary(entry: IndexHistoryEntry): String {
  val duration = entry.finishedAtMillis - entry.startedAtMillis
  return when (entry.kind) {
    IndexHistoryKind.SEEDED ->
      buildString {
        append("${formatCount(entry.addedCount)} records ready to search")
        if (duration > 0) append(" · unpacked in ${formatDuration(duration)}")
      }
    IndexHistoryKind.RUN ->
      buildString {
        append("Added ${formatCount(entry.addedCount)}")
        if (entry.skippedCount > 0) append(" · skipped ${formatCount(entry.skippedCount)}")
        if (entry.failedCount > 0) append(" · failed ${formatCount(entry.failedCount)}")
        if (entry.libraryCount > 0) append(" · library ${formatCount(entry.libraryCount)}")
        if (duration > 0) append(" · took ${formatDuration(duration)}")
      }
  }
}

private fun triggerLabel(trigger: String): String =
  when (trigger.lowercase(Locale.US)) {
    "imported" -> "Imported from a file"
    "pre-built" -> "Shipped inside the app"
    "restored" -> "Restored from the app snapshot"
    "auto" -> "Automatic background indexing"
    "resume" -> "Resumed by you"
    "rebuild" -> "Rebuilt by you"
    "folders" -> "After folder changes"
    else -> trigger
  }

private fun formatCount(value: Int): String = NumberFormat.getInstance(Locale.US).format(value)

private fun formatBytes(bytes: Long): String =
  when {
    bytes >= 1_000_000_000L ->
      String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
    else -> "$bytes B"
  }

private fun formatDateTime(millis: Long): String =
  SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(millis))
