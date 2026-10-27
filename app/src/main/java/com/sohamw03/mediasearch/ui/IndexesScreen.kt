package com.sohamw03.mediasearch.ui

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.data.IndexVersion
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Maintenance actions that need a confirmation before running. */
private enum class IndexMaintenanceAction {
  REBUILD,
  IMPORT,
  DELETE_DATA,
}

/**
 * Lists every index on the device - the active one and the older ones kept aside - so the user can
 * switch between them and carry on indexing from whichever they pick. Also hosts the index
 * maintenance actions: importing a database file, rebuilding, and wiping the active index.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IndexesScreen(
  viewModel: MediaSearchViewModel,
  onDismiss: () -> Unit,
  onOpenDrawer: () -> Unit,
  onExport: () -> Unit,
) {
  val versions by viewModel.indexVersions.collectAsState()
  val activeId by viewModel.activeIndexVersionId.collectAsState()
  val isBusy by viewModel.isIndexMaintenanceRunning.collectAsState()
  var pendingAction by remember { mutableStateOf<IndexMaintenanceAction?>(null) }
  var pendingActivate by remember { mutableStateOf<IndexVersion?>(null) }
  var pendingDelete by remember { mutableStateOf<IndexVersion?>(null) }

  val importLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importIndexFromUri(uri)
    }

  LaunchedEffect(Unit) { viewModel.refreshIndexVersions() }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Text("Indexes", fontWeight = FontWeight.Bold)
        },
        navigationIcon = {
          IconButton(onClick = onOpenDrawer) {
            Icon(Icons.Default.Menu, contentDescription = "Open navigation menu")
          }
        },
        actions = {
          IconButton(onClick = onDismiss) {
            Icon(Icons.Default.Close, contentDescription = "Close")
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
        MaintenanceActions(
          isBusy = isBusy,
          onAction = { pendingAction = it },
          onExport = onExport,
        )
      }

      item {
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = "YOUR INDEXES",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      items(versions, key = { it.id }) { version ->
        IndexVersionCard(
          version = version,
          isActive = version.id == activeId,
          isBusy = isBusy,
          onActivate = { pendingActivate = version },
          onDelete = { pendingDelete = version },
        )
      }

      if (versions.isEmpty()) {
        item {
          Text(
            text = "No indexes yet. Import an index file, or build one on this device by " +
              "letting indexing run.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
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
            "Every photo and video will be embedded again in the active index. This can take a " +
              "while on large libraries.",
            "Rebuild",
          )
        IndexMaintenanceAction.IMPORT ->
          Triple(
            "Import an index file?",
            "Pick a Media Search index database (.db). It becomes a new index on this list; the " +
              "one you're using now is kept, so you can always switch back.",
            "Choose file",
          )
        IndexMaintenanceAction.DELETE_DATA ->
          Triple(
            "Delete the active index?",
            "The active index and all of its data are deleted, and a fresh empty index takes its " +
              "place on this list. Search returns nothing until you rebuild or switch to another " +
              "index; other indexes are untouched.",
            "Delete",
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

  val activate = pendingActivate
  if (activate != null) {
    AlertDialog(
      onDismissRequest = { pendingActivate = null },
      title = { Text("Continue with this index?") },
      text = {
        Text(
          "Search will use this index, and indexing picks up from whatever it already covers. " +
            "The index you're using now is kept in the list."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            pendingActivate = null
            viewModel.activateIndexVersion(activate.id)
          }
        ) {
          Text("Continue")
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
        Text("${delete.label} (${formatCount(delete.recordCount)} records) is removed from this device.")
      },
      confirmButton = {
        TextButton(
          onClick = {
            pendingDelete = null
            viewModel.deleteIndexVersion(delete.id)
          }
        ) {
          Text("Delete")
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
      },
    )
  }
}

@Composable
private fun MaintenanceActions(
  isBusy: Boolean,
  onAction: (IndexMaintenanceAction) -> Unit,
  onExport: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Outlined.Tune,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
          text = "Index tools",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        if (isBusy) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }
      }

      if (isBusy) {
        Spacer(modifier = Modifier.height(10.dp))
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
      }
      Spacer(modifier = Modifier.height(6.dp))

      // Ordered by how much they change the library: bring one in, take a copy out, rebuild the
      // vectors, then the destructive reset. Each row carries the matching M3 color role.
      IndexActionRow(
        icon = Icons.Default.Download,
        title = "Import index",
        supporting = "Add a .db from another device",
        actionLabel = "Import",
        onClick = { onAction(IndexMaintenanceAction.IMPORT) },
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
      ActionDivider()
      IndexActionRow(
        icon = Icons.Default.Refresh,
        title = "Rebuild index",
        supporting = "Embed every item again",
        actionLabel = "Rebuild",
        onClick = { onAction(IndexMaintenanceAction.REBUILD) },
        iconContainer = MaterialTheme.colorScheme.tertiaryContainer,
        iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
        buttonContainer = MaterialTheme.colorScheme.tertiaryContainer,
        buttonContent = MaterialTheme.colorScheme.onTertiaryContainer,
        enabled = !isBusy,
      )
      ActionDivider()
      IndexActionRow(
        icon = Icons.Default.Delete,
        title = "Delete active index",
        supporting = "Start over with an empty index",
        actionLabel = "Delete",
        onClick = { onAction(IndexMaintenanceAction.DELETE_DATA) },
        iconContainer = MaterialTheme.colorScheme.errorContainer,
        iconTint = MaterialTheme.colorScheme.onErrorContainer,
        buttonContainer = MaterialTheme.colorScheme.errorContainer,
        buttonContent = MaterialTheme.colorScheme.onErrorContainer,
        enabled = !isBusy,
      )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IndexVersionCard(
  version: IndexVersion,
  isActive: Boolean,
  isBusy: Boolean,
  onActivate: () -> Unit,
  onDelete: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    tonalElevation = if (isActive) 2.dp else 1.dp,
    color =
      if (isActive) MaterialTheme.colorScheme.primaryContainer
      else MaterialTheme.colorScheme.surfaceContainerLow,
    onClick = { if (!isActive && !isBusy) onActivate() },
    enabled = !isActive,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = if (version.isImported) Icons.Default.Download else Icons.Outlined.PhotoLibrary,
          contentDescription = null,
          tint =
            if (isActive) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = version.label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color =
              if (isActive) MaterialTheme.colorScheme.onPrimaryContainer
              else MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text =
              if (version.isImported) "Imported · ${formatTimestamp(version.createdAtMillis)}"
              else "Built on this device · updated ${formatTimestamp(version.updatedAtMillis)}",
            style = MaterialTheme.typography.labelSmall,
            color =
              if (isActive) MaterialTheme.colorScheme.onPrimaryContainer
              else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (isActive) {
          Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.primary,
          ) {
            Text(
              text = "Active",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onPrimary,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(8.dp))
      Text(
        text = "${formatCount(version.recordCount)} records · ${formatBytes(version.sizeBytes)}",
        style = MaterialTheme.typography.bodySmall,
        color =
          if (isActive) MaterialTheme.colorScheme.onPrimaryContainer
          else MaterialTheme.colorScheme.onSurfaceVariant,
      )

      if (!isActive) {
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = "Continue with this index",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
          )
          IconButton(onClick = onDelete, enabled = !isBusy) {
            Icon(
              Icons.Default.Delete,
              contentDescription = "Delete index",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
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

private fun formatTimestamp(millis: Long): String =
  SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(millis))
