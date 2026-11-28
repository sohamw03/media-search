package com.sohamw03.mediasearch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.data.IndexVersion
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The single index page: the index search uses, the older ones kept aside, and the maintenance
 * actions that change them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IndexesScreen(
  viewModel: MediaSearchViewModel,
  onDismiss: () -> Unit,
  onExport: () -> Unit,
) {
  val versions by viewModel.indexVersions.collectAsState()
  val activeId by viewModel.activeIndexVersionId.collectAsState()
  val indexingState by viewModel.indexingUiState.collectAsState()
  val isBusy = indexingState.isMaintenance
  val isIndexingActive = indexingState.isRunning
  val indexedIds by viewModel.indexedIds.collectAsState()
  val isIndexReady by viewModel.isIndexReady.collectAsState()
  var showRebuildConfirm by remember { mutableStateOf(false) }
  var pendingActivate by remember { mutableStateOf<IndexVersion?>(null) }
  var pendingDelete by remember { mutableStateOf<IndexVersion?>(null) }

  val importLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importIndexFromUri(uri)
    }

  LaunchedEffect(indexedIds.size, isIndexReady, indexingState.processed) {
    viewModel.refreshIndexVersions()
  }

  val activeVersion = versions.firstOrNull { it.id == activeId }
  // Without an active entry the list is still loading; showing it as "other" would be wrong.
  val otherVersions =
    if (activeVersion == null) emptyList() else versions.filter { it.id != activeId }
  val statusLabel =
    when {
      isBusy -> "Working…"
      isIndexingActive -> "Indexing…"
      else -> "Active"
    }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("Index", fontWeight = FontWeight.Bold)
            Text(
              text = "Search data on this device",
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
    },
  ) { padding ->
    val scrollState = rememberScrollState()
    Column(
      modifier =
        Modifier.fillMaxSize()
          .padding(padding)
          .minusculeScrollbar(scrollState)
          .verticalScroll(scrollState)
          .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
      if (activeVersion == null) {
        Text(
          text = "No index yet.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
        )
      } else {
        ActiveIndexHero(version = activeVersion, statusLabel = statusLabel)
        AnimatedVisibility(visible = isBusy) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
      }

      Spacer(modifier = Modifier.height(16.dp))

      if (otherVersions.isNotEmpty()) {
        Text(
          text = "Other indexes",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          for (version in otherVersions) {
            IndexVersionCard(
              version = version,
              isBusy = isBusy,
              onSwitch = { pendingActivate = version },
              onDelete = { pendingDelete = version },
            )
          }
        }
        Spacer(modifier = Modifier.height(16.dp))
      }

      Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
          IndexActionRow(
            icon = Icons.Default.Download,
            title = "Import index",
            supporting = "Add a .db from another phone",
            actionLabel = "Import",
            onClick = { importLauncher.launch(arrayOf("*/*")) },
            iconContainer = MaterialTheme.colorScheme.primaryContainer,
            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            buttonContainer = MaterialTheme.colorScheme.primary,
            buttonContent = MaterialTheme.colorScheme.onPrimary,
            enabled = !isBusy,
          )
          ActionDivider()
          IndexActionRow(
            icon = Icons.Default.Upload,
            title = "Export active index",
            supporting = "Save a copy of the one you're using",
            actionLabel = "Export",
            onClick = onExport,
            iconContainer = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
            buttonContainer = MaterialTheme.colorScheme.secondaryContainer,
            buttonContent = MaterialTheme.colorScheme.onSecondaryContainer,
            enabled = !isBusy,
          )
        }
      }

      Spacer(modifier = Modifier.height(24.dp))
      TextButton(
        onClick = { showRebuildConfirm = true },
        enabled = !isBusy,
        modifier = Modifier.align(Alignment.End),
        colors =
          ButtonDefaults.textButtonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f),
            contentColor = MaterialTheme.colorScheme.error,
            disabledContainerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.24f),
            disabledContentColor = MaterialTheme.colorScheme.error.copy(alpha = 0.5f),
          ),
      ) {
        Icon(
          imageVector = Icons.Outlined.DeleteOutline,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.error,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text("Rebuild from scratch", color = MaterialTheme.colorScheme.error)
      }
    }
  }

  if (showRebuildConfirm) {
    AlertDialog(
      onDismissRequest = { showRebuildConfirm = false },
      title = { Text("Rebuild from scratch?") },
      text = {
        Text(
          "Everything in the active index is deleted — all vectors, the indexing baseline, the " +
            "couldn't-read list, and parked embeddings for folders that are turned off. Indexing " +
            "then starts over for the enabled folders and can take a while. Other indexes are " +
            "untouched."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showRebuildConfirm = false
            viewModel.clearAndRestartIndexing()
          }
        ) {
          Text("Rebuild", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { showRebuildConfirm = false }) { Text("Cancel") }
      },
    )
  }

  val activate = pendingActivate
  if (activate != null) {
    AlertDialog(
      onDismissRequest = { pendingActivate = null },
      title = { Text("Switch to this index?") },
      text = {
        Text(
          "Search will use ${activate.label} (${formatCount(activate.itemCount)} items). Indexing " +
            "picks up from whatever it already covers, and the index you're using now stays in " +
            "this list."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            pendingActivate = null
            viewModel.activateIndexVersion(activate.id)
          }
        ) {
          Text("Switch")
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingActivate = null }) { Text("Cancel") }
      },
    )
  }

  val delete = pendingDelete
  if (delete != null) {
    AlertDialog(
      onDismissRequest = { pendingDelete = null },
      title = { Text("Delete this index?") },
      text = {
        Text(
          "${delete.label} (${formatCount(delete.itemCount)} items) is removed from this device. " +
            "This can't be undone."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            pendingDelete = null
            viewModel.deleteIndexVersion(delete.id)
          }
        ) {
          Text("Delete", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
      },
    )
  }
}

/**
 * The active index at the top of the page: what it is, whether it is busy, and its size.
 */
@Composable
private fun ActiveIndexHero(version: IndexVersion, statusLabel: String) {
  val onContainer = MaterialTheme.colorScheme.onPrimaryContainer
  Surface(
    shape = RoundedCornerShape(32.dp),
    color = MaterialTheme.colorScheme.primaryContainer,
    contentColor = onContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(22.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
          shape = CircleShape,
          color = onContainer.copy(alpha = 0.12f),
          modifier = Modifier.size(64.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector =
                if (version.isImported) Icons.Default.Download
                else Icons.Outlined.PhotoLibrary,
              contentDescription = null,
              tint = onContainer,
              modifier = Modifier.size(32.dp),
            )
          }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = version.label,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = if (version.isImported) "Imported from a file" else "Built on this device",
            style = MaterialTheme.typography.bodyMedium,
            color = onContainer.copy(alpha = 0.8f),
          )
        }
      }

      Spacer(modifier = Modifier.height(18.dp))
      Surface(shape = RoundedCornerShape(50), color = onContainer.copy(alpha = 0.12f)) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = onContainer,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Crossfade(targetState = statusLabel, label = "indexStatus") { label ->
            Text(
              text = label,
              style = MaterialTheme.typography.labelLarge,
              color = onContainer,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(18.dp))
      Row(modifier = Modifier.fillMaxWidth()) {
        HeroStat(
          value = formatCount(version.itemCount),
          caption = "items",
          modifier = Modifier.weight(1f),
        )
        HeroStat(
          value = formatBytes(version.sizeBytes),
          caption = "size",
          modifier = Modifier.weight(1f),
        )
        HeroStat(
          value = formatUpdated(version.updatedAtMillis),
          caption = "updated",
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

/** One value/caption pair in the hero's stat strip. */
@Composable
private fun HeroStat(value: String, caption: String, modifier: Modifier = Modifier) {
  Column(modifier = modifier) {
    Text(
      text = value,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = caption,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
    )
  }
}

/**
 * One index kept aside: what it is, how big it is, and the actions that apply to it.
 */
@Composable
private fun IndexVersionCard(
  version: IndexVersion,
  isBusy: Boolean,
  onSwitch: () -> Unit,
  onDelete: () -> Unit,
) {
  val badgeContainer =
    if (version.isImported) MaterialTheme.colorScheme.tertiaryContainer
    else MaterialTheme.colorScheme.secondaryContainer
  val badgeContent =
    if (version.isImported) MaterialTheme.colorScheme.onTertiaryContainer
    else MaterialTheme.colorScheme.onSecondaryContainer
  Surface(
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = CircleShape, color = badgeContainer, modifier = Modifier.size(44.dp)) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector =
                if (version.isImported) Icons.Default.Download
                else Icons.Outlined.PhotoLibrary,
              contentDescription = null,
              tint = badgeContent,
              modifier = Modifier.size(22.dp),
            )
          }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = version.label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text =
              if (version.isImported) "Imported · ${formatTimestamp(version.createdAtMillis)}"
              else "Built on this device · updated ${formatTimestamp(version.updatedAtMillis)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = "${formatCount(version.itemCount)} items\n${formatBytes(version.sizeBytes)}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.End,
        )
      }

      Spacer(modifier = Modifier.height(10.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = onSwitch, enabled = !isBusy) { Text("Switch") }
        Spacer(modifier = Modifier.weight(1f))
        IconButton(onClick = onDelete, enabled = !isBusy) {
          Icon(
            imageVector = Icons.Outlined.DeleteOutline,
            contentDescription = "Delete index",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
private fun ActionDivider() {
  HorizontalDivider(
    modifier = Modifier.padding(start = 52.dp),
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
  )
}

@Composable
private fun IndexActionRow(
  icon: ImageVector,
  title: String,
  supporting: String,
  actionLabel: String,
  onClick: () -> Unit,
  iconContainer: Color,
  iconTint: Color,
  buttonContainer: Color,
  buttonContent: Color,
  enabled: Boolean,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Surface(shape = CircleShape, color = iconContainer, modifier = Modifier.size(40.dp)) {
      Box(contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
      }
    }
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Medium,
      )
      Text(
        text = supporting,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Spacer(modifier = Modifier.width(8.dp))
    Button(
      onClick = onClick,
      enabled = enabled,
      colors =
        ButtonDefaults.buttonColors(
          containerColor = buttonContainer,
          contentColor = buttonContent,
        ),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
      Text(actionLabel, style = MaterialTheme.typography.labelLarge)
    }
  }
}

private fun formatCount(value: Int): String = NumberFormat.getInstance(Locale.US).format(value)

private fun formatBytes(bytes: Long): String =
  when {
    bytes >= 1_000_000_000L -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
    else -> "$bytes B"
  }

/** Relative "updated" value, with the full timestamp once an index is older than a week. */
private fun formatUpdated(millis: Long): String {
  val minutes = (System.currentTimeMillis() - millis) / 60_000
  return when {
    minutes < 1 -> "Just now"
    minutes < 60 -> "$minutes min ago"
    minutes < 24 * 60 -> "${minutes / 60} h ago"
    minutes < 7 * 24 * 60 -> "${minutes / (24 * 60)} d ago"
    else -> formatTimestamp(millis)
  }
}

private fun formatTimestamp(millis: Long): String =
  SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(millis))
