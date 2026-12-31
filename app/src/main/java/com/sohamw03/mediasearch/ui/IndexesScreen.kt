package com.sohamw03.mediasearch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.data.IndexVersion
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val STAT_CHIP_SHAPE = RoundedCornerShape(14.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IndexesScreen(
  viewModel: MediaSearchViewModel,
  onDismiss: () -> Unit,
  onExport: () -> Unit,
) {
  val versions by viewModel.indexVersions.collectAsState()
  val versionsLoaded by viewModel.indexVersionsLoaded.collectAsState()
  val activeId by viewModel.activeIndexVersionId.collectAsState()
  val indexingState by viewModel.indexingUiState.collectAsState()
  val isBusy = indexingState.isMaintenance
  val isIndexingActive = indexingState.isRunning
  val isIndexReady by viewModel.isIndexReady.collectAsState()
  var showRebuildConfirm by remember { mutableStateOf(false) }
  var pendingActivate by remember { mutableStateOf<IndexVersion?>(null) }
  var pendingDelete by remember { mutableStateOf<IndexVersion?>(null) }
  val darkSurface = isDarkSurface()
  val danger = dangerColors()

  val importLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importIndexFromUri(uri)
    }

  LaunchedEffect(isIndexReady, isIndexingActive, isBusy) {
    viewModel.refreshIndexVersions()
  }

  val activeVersion = remember(versions, activeId) { versions.firstOrNull { it.id == activeId } }
  val orderedVersions =
    remember(versions, activeVersion) {
      if (activeVersion == null) emptyList()
      else buildList(versions.size) {
        add(activeVersion)
        versions.filterTo(this) { it.id != activeVersion.id }
      }
    }
  val totalBytes = remember(orderedVersions) { orderedVersions.sumOf { it.sizeBytes } }
  val statusLabel =
    when {
      isBusy -> "Working…"
      isIndexingActive -> "Indexing…"
      else -> null
    }

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("Index", fontWeight = FontWeight.Bold) },
        navigationIcon = {
          IconButton(onClick = onDismiss) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
          }
        },
      )
    },
  ) { padding ->
    Box(modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
      val scrollState = rememberScrollState()
      Column(
        modifier =
          Modifier.fillMaxSize()
            .minusculeScrollbar(scrollState)
            .verticalScroll(scrollState)
            .padding(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        when {
          activeVersion == null && !versionsLoaded -> {
            Box(
              modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
              contentAlignment = Alignment.Center,
            ) {
              CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
            }
          }
          activeVersion == null -> {
            Text(
              text = "No index yet.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
              modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
            )
          }
          else -> {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "All indexes",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Text(
                text = "${orderedVersions.size} · ${formatBytes(totalBytes)}",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
              orderedVersions.forEachIndexed { index, version ->
                val position = groupedRowPosition(index, orderedVersions.size)
                if (version.id == activeVersion.id) {
                  ActiveIndexRadioRow(
                    version = version,
                    statusLabel = statusLabel,
                    position = position,
                    isDarkSurface = darkSurface,
                  )
                } else {
                  InactiveIndexRadioRow(
                    version = version,
                    position = position,
                    isBusy = isBusy,
                    onClick = { pendingActivate = version },
                    onDelete = { pendingDelete = version },
                  )
                }
              }
            }
            AnimatedVisibility(visible = isBusy) {
              LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
              )
            }
          }
        }
      }

      BottomActionScrim {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          IndexToolTile(
            icon = Icons.Default.Download,
            label = "Import",
            shape = TOOL_START_SHAPE,
            container = MaterialTheme.colorScheme.primary,
            content = MaterialTheme.colorScheme.onPrimary,
            enabled = !isBusy,
            onClick = { importLauncher.launch(arrayOf("*/*")) },
            modifier = Modifier.weight(1f),
          )
          IndexToolTile(
            icon = Icons.Default.Upload,
            label = "Export",
            shape = TOOL_MIDDLE_SHAPE,
            container = MaterialTheme.colorScheme.surfaceContainer,
            content = MaterialTheme.colorScheme.onSurface,
            enabled = !isBusy,
            onClick = onExport,
            modifier = Modifier.weight(1f),
          )
          IndexToolTile(
            icon = Icons.Default.Refresh,
            label = "Rebuild",
            shape = TOOL_END_SHAPE,
            container = danger.container,
            content = danger.content,
            enabled = !isBusy,
            onClick = { showRebuildConfirm = true },
            modifier = Modifier.weight(1f),
          )
        }
      }
    }
  }

  if (showRebuildConfirm) {
    DestructiveConfirmDialog(
      title = "Rebuild from scratch?",
      body =
        "Everything in the active index is deleted — all vectors, the indexing baseline, the " +
          "couldn't-read list, and parked embeddings for folders that are turned off. Indexing " +
          "then starts over for the enabled folders and can take a while. Other indexes are " +
          "untouched.",
      confirmLabel = "Rebuild",
      onConfirm = {
        showRebuildConfirm = false
        viewModel.clearAndRestartIndexing()
      },
      onDismiss = { showRebuildConfirm = false },
    )
  }

  val activate = pendingActivate
  if (activate != null) {
    AlertDialog(
      onDismissRequest = { pendingActivate = null },
      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
      title = { Text("Switch to this index?") },
      text = {
        Text(
          "Search will use ${activate.label} (${formatGroupedCount(activate.itemCount)} items). " +
            "Indexing picks up from whatever it already covers, and your current index stays " +
            "saved in this list."
        )
      },
      confirmButton = {
        Button(
          shape = CircleShape,
          contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
          onClick = {
            pendingActivate = null
            viewModel.activateIndexVersion(activate.id)
          },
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
    DestructiveConfirmDialog(
      title = "Delete this index?",
      body =
        "${delete.label} (${formatGroupedCount(delete.itemCount)} items) is removed from this " +
          "device. This can't be undone.",
      confirmLabel = "Delete",
      onConfirm = {
        pendingDelete = null
        viewModel.deleteIndexVersion(delete.id)
      },
      onDismiss = { pendingDelete = null },
    )
  }
}

@Composable
private fun ActiveIndexRadioRow(
  version: IndexVersion,
  statusLabel: String?,
  position: GroupedRowPosition,
  isDarkSurface: Boolean,
) {
  val onContainer = MaterialTheme.colorScheme.onPrimaryContainer
  val statWellBg =
    if (isDarkSurface) Color(0x6B111934) else onContainer.copy(alpha = 0.08f)
  Column(
    modifier =
      Modifier.fillMaxWidth()
        .clip(groupedRowShape(position))
        .background(MaterialTheme.colorScheme.primaryContainer)
        .semantics { selected = true }
        .padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      RadioDot(isSelected = true, color = onContainer)
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = version.label,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = onContainer,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        AnimatedVisibility(visible = statusLabel != null) {
          Text(
            text = statusLabel.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = onContainer.copy(alpha = 0.82f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      ActiveStatChip(
        value = formatGroupedCount(version.itemCount),
        caption = "items",
        background = statWellBg,
        content = onContainer,
        modifier = Modifier.weight(1f),
      )
      ActiveStatChip(
        value = formatBytes(version.sizeBytes),
        caption = "size",
        background = statWellBg,
        content = onContainer,
        modifier = Modifier.weight(1f),
      )
      ActiveStatChip(
        value = formatUpdated(version.updatedAtMillis),
        caption = "updated",
        background = statWellBg,
        content = onContainer,
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun ActiveStatChip(
  value: String,
  caption: String,
  background: Color,
  content: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier =
      modifier.clip(STAT_CHIP_SHAPE).background(background).padding(horizontal = 10.dp, vertical = 9.dp),
    verticalArrangement = Arrangement.spacedBy(1.dp),
  ) {
    Text(
      text = value,
      style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
      fontWeight = FontWeight.Bold,
      color = content,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = caption,
      style = MaterialTheme.typography.labelSmall,
      color = content.copy(alpha = 0.72f),
      maxLines = 1,
    )
  }
}

@Composable
private fun InactiveIndexRadioRow(
  version: IndexVersion,
  position: GroupedRowPosition,
  isBusy: Boolean,
  onClick: () -> Unit,
  onDelete: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .pressScale(0.975f)
        .clip(groupedRowShape(position))
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .semantics { selected = false }
        .clickable(enabled = !isBusy, role = Role.RadioButton, onClick = onClick)
        .padding(start = 14.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    RadioDot(isSelected = false, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = version.label,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text =
          "${formatGroupedCount(version.itemCount)} items · ${formatBytes(version.sizeBytes)} · " +
            formatShortDate(if (version.isImported) version.createdAtMillis else version.updatedAtMillis),
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    IconButton(onClick = onDelete, enabled = !isBusy, modifier = Modifier.size(36.dp)) {
      Icon(
        imageVector = Icons.Outlined.DeleteOutline,
        contentDescription = "Delete index",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(19.dp),
      )
    }
  }
}

@Composable
private fun RadioDot(isSelected: Boolean, color: Color) {
  Box(
    modifier = Modifier.size(20.dp).border(2.dp, color, CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    if (isSelected) {
      Box(modifier = Modifier.size(10.dp).background(color, CircleShape))
    }
  }
}

@Composable
private fun IndexToolTile(
  icon: ImageVector,
  label: String,
  shape: Shape,
  container: Color,
  content: Color,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val bg = if (enabled) container else MaterialTheme.colorScheme.surfaceContainerLow
  val fg = if (enabled) content else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
  Column(
    modifier =
      modifier
        .height(62.dp)
        .pressScale(0.965f)
        .clip(shape)
        .background(bg)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
    Spacer(modifier = Modifier.height(4.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      fontWeight = FontWeight.SemiBold,
      color = fg,
      maxLines = 1,
    )
  }
}

private fun formatBytes(bytes: Long): String =
  when {
    bytes >= 1_000_000_000L -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
    else -> "$bytes B"
  }

private fun formatUpdated(millis: Long): String {
  val minutes = (System.currentTimeMillis() - millis) / 60_000
  return when {
    minutes < 1 -> "Now"
    minutes < 60 -> "${minutes}m ago"
    minutes < 24 * 60 -> "${minutes / 60}h ago"
    minutes < 7 * 24 * 60 -> "${minutes / (24 * 60)}d ago"
    else -> formatShortDate(millis)
  }
}

private fun formatShortDate(millis: Long): String =
  SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(millis))
