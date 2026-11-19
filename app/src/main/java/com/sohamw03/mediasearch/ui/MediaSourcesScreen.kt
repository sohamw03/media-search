package com.sohamw03.mediasearch.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sohamw03.mediasearch.sources.FolderTile
import java.text.NumberFormat
import java.util.Locale

/** Narrowest tile the two-column phone grid may produce. */
private val SourceTileMinSize = 150.dp

/**
 * Files-style selection over the folder grid.
 *
 * Tap still turns a folder on or off directly. A long press starts a temporary selection that the
 * Turn on / Turn off actions apply in one step, so a batch never has to be changed one tile at a
 * time. Selecting nothing ends the mode.
 */
private class SourceSelectionState {
  var isActive by mutableStateOf(false)
    private set
  var ids by mutableStateOf<Set<String>>(emptySet())
    private set

  fun begin(id: String) {
    isActive = true
    ids = setOf(id)
  }

  fun add(id: String) {
    if (!isActive) return
    ids = ids + id
  }

  fun toggle(id: String) {
    if (!isActive) return
    val next = if (id in ids) ids - id else ids + id
    ids = next
    if (next.isEmpty()) isActive = false
  }

  fun set(idsToChange: Collection<String>, selected: Boolean) {
    if (!isActive) return
    val next = if (selected) ids + idsToChange else ids - idsToChange
    ids = next
    if (next.isEmpty()) isActive = false
  }

  /** Selects every key, or clears the selection when every key is already selected. */
  fun toggleAll(all: Collection<String>) {
    if (all.isEmpty()) return
    val next = if (ids.containsAll(all)) emptySet() else all.toSet()
    isActive = next.isNotEmpty()
    ids = next
  }

  /** Drops selected keys that no longer exist, e.g. after a refresh. */
  fun retain(valid: Set<String>) {
    if (!isActive) return
    val next = ids intersect valid
    if (next == ids) return
    ids = next
    if (next.isEmpty()) isActive = false
  }

  fun clear() {
    isActive = false
    ids = emptySet()
  }
}

/**
 * The single sources page: one adaptive grid of device folders backed by All files access.
 *
 * Each tile shows an On/Off pill. Tapping it stages a toggle. Long-pressing starts a Files-style
 * selection that can be dragged across tiles and then turned on or off in one step. Apply persists
 * the staged set, which is what the indexer reads.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaSourcesScreen(
  viewModel: MediaSearchViewModel,
  onDismiss: () -> Unit,
) {
  val tiles by viewModel.folderTiles.collectAsState()
  val enabledKeys by viewModel.enabledFolderKeys.collectAsState()
  val isLoading by viewModel.isLoadingFolders.collectAsState()
  val isRefreshing by viewModel.isRefreshingFolders.collectAsState()
  val isApplying by viewModel.isApplyingFolderChanges.collectAsState()
  val applyError by viewModel.folderApplyError.collectAsState()
  val hasStorageAccess by viewModel.allFilesGranted.collectAsState()
  val hasParkedRecords by viewModel.hasParkedRecords.collectAsState()
  val context = LocalContext.current

  // The baseline is captured once per visit, as soon as the first window load has produced tiles:
  // Apply moves it forward. Refreshing the tiles must not erase unapplied toggles.
  var baseline by remember { mutableStateOf<Set<String>?>(null) }
  var menuExpanded by remember { mutableStateOf(false) }
  var showPruneConfirm by remember { mutableStateOf(false) }
  val selection = remember { SourceSelectionState() }
  val tileKeys = remember(tiles) { tiles.map { it.key } }
  val snackbarHostState = remember { SnackbarHostState() }

  // The ViewModel keeps the last Apply error until the next action, so a visit that starts with
  // one must not replay it; only errors that arrive while this screen is open are announced.
  var errorWasShowing by remember { mutableStateOf(applyError != null) }
  LaunchedEffect(applyError) {
    val message = applyError
    if (message != null && !errorWasShowing) {
      snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Long)
    }
    errorWasShowing = message != null
  }

  // Settings is a separate activity: re-read the grant and re-walk the device on every resume, so
  // a folder made while the app was away and a newly granted permission both show up.
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
          viewModel.refreshAllFilesAccess()
          viewModel.refreshFolderSources()
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(Unit) {
    viewModel.refreshAllFilesAccess()
    viewModel.refreshParkedState()
    if (viewModel.allFilesGranted.value) viewModel.loadFolders()
  }
  // Tiles appearing is the "first load done" signal; a fast load cannot be missed the way a
  // transient isLoading flag could.
  LaunchedEffect(tiles.size, isLoading) {
    if (!isLoading && baseline == null && tiles.isNotEmpty()) {
      baseline = viewModel.persistedFolderKeys.value
    }
  }
  LaunchedEffect(tileKeys) { selection.retain(tileKeys.toSet()) }

  BackHandler(enabled = selection.isActive) { selection.clear() }

  val dirty = baseline != null && baseline != enabledKeys
  val onCount = tiles.count { it.key in enabledKeys }
  val allSelected = tileKeys.isNotEmpty() && selection.ids.containsAll(tileKeys)

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {
          if (selection.isActive) {
            Text("${selection.ids.size} selected", fontWeight = FontWeight.Bold)
          } else {
            Column {
              Text("Media sources", fontWeight = FontWeight.Bold)
              Text(
                text = "Choose what gets indexed",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        },
        navigationIcon = {
          if (selection.isActive) {
            IconButton(onClick = { selection.clear() }) {
              Icon(Icons.Default.Close, contentDescription = "Exit selection")
            }
          } else {
            IconButton(onClick = onDismiss) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
          }
        },
        actions = {
          if (selection.isActive) {
            val selectAllState =
              when {
                allSelected -> ToggleableState.On
                selection.ids.isEmpty() -> ToggleableState.Off
                else -> ToggleableState.Indeterminate
              }
            Row(
              modifier =
                Modifier.padding(end = 4.dp)
                  .clip(RoundedCornerShape(50))
                  .clickable { selection.toggleAll(tileKeys) }
                  .semantics {
                    contentDescription = if (allSelected) "Clear selection" else "Select all"
                  },
              verticalAlignment = Alignment.CenterVertically,
            ) {
              TriStateCheckbox(state = selectAllState, onClick = null)
              Icon(
                imageVector = Icons.Default.SelectAll,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
              )
            }
          } else if (hasStorageAccess) {
            // The gate card is the whole page without all-files access, so maintenance hides too.
            Box {
              IconButton(onClick = { menuExpanded = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = "More options")
              }
              DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
              ) {
                DropdownMenuItem(
                  text = { Text("Prune cached embeddings") },
                  onClick = {
                    menuExpanded = false
                    showPruneConfirm = true
                  },
                  enabled = hasParkedRecords,
                )
              }
            }
          }
        },
      )
    },
    bottomBar = {
      if (hasStorageAccess) {
        if (selection.isActive) {
          SourceSelectionBar(
            canTurnOn = selection.ids.any { it !in enabledKeys },
            canTurnOff = selection.ids.any { it in enabledKeys },
            onTurnOn = {
              viewModel.setFoldersEnabled(selection.ids, enabled = true)
              selection.clear()
            },
            onTurnOff = {
              viewModel.setFoldersEnabled(selection.ids, enabled = false)
              selection.clear()
            },
          )
        } else {
          SourceApplyBar(
            summary = if (dirty) "Unapplied changes" else "$onCount of ${tiles.size} folders on",
            dirty = dirty,
            isApplying = isApplying,
            onApply = {
              snackbarHostState.currentSnackbarData?.dismiss()
              viewModel.applyFolderChanges {
                baseline = viewModel.persistedFolderKeys.value
              }
            },
          )
        }
      }
    },
  ) { padding ->
    if (!hasStorageAccess) {
      Box(
        modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
      ) {
        AllFilesAccessCard(onOpenSettings = { openAllFilesAccessSettings(context) })
      }
      return@Scaffold
    }

    if (isLoading && tiles.isEmpty()) {
      Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
      }
      return@Scaffold
    }

    val gridState = rememberLazyGridState()
    LazyVerticalGrid(
      state = gridState,
      columns = GridCells.Adaptive(minSize = SourceTileMinSize),
      modifier =
        Modifier.fillMaxSize()
          .padding(padding)
          .minusculeScrollbar(gridState)
          .gridSlideSelect(
            gridState = gridState,
            selectionMode = selection.isActive,
            selectedIds = selection.ids,
            itemKeys = tileKeys,
            onSetSelected = selection::set,
          ),
      contentPadding = PaddingValues(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      fullSpanItem {
        Text(
          text =
            "Turning a folder on indexes its photos, videos, audio, and documents. Off folders " +
              "stay out of search; their files stay on your device.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
      }
      fullSpanItem {
        OutlinedButton(
          onClick = viewModel::refreshFolderSources,
          enabled = !selection.isActive && !isRefreshing,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
          if (isRefreshing) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          } else {
            Icon(
              imageVector = Icons.Default.Refresh,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
          }
          Spacer(modifier = Modifier.width(6.dp))
          Text(if (isRefreshing) "Refreshing" else "Refresh")
        }
      }
      if (tiles.isEmpty()) {
        fullSpanItem {
          Text(
            text = "No folders with media or documents were found. Refresh to look again.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 24.dp),
          )
        }
      } else {
        items(tiles, key = { it.key }) { tile ->
          val included = tile.key in enabledKeys
          SourceTile(
            title = tile.name,
            pathLine = tile.pathLine,
            meta = folderMeta(tile),
            included = included,
            selected = tile.key in selection.ids,
            selectionActive = selection.isActive,
            onClick = {
              if (selection.isActive) {
                selection.toggle(tile.key)
              } else {
                viewModel.toggleFolderEnabled(tile.key)
              }
            },
            onLongClick = {
              if (selection.isActive) selection.add(tile.key) else selection.begin(tile.key)
            },
          ) {
            Icon(
              imageVector = Icons.Default.Folder,
              contentDescription = null,
              tint =
                if (included) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(30.dp),
            )
          }
        }
      }
    }
  }

  if (showPruneConfirm) {
    AlertDialog(
      onDismissRequest = { showPruneConfirm = false },
      title = { Text("Delete saved embeddings?") },
      text = {
        Text(
          "Embeddings saved for folders that are turned off will be deleted. Turning those " +
            "folders back on will re-index them from scratch."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showPruneConfirm = false
            snackbarHostState.currentSnackbarData?.dismiss()
            viewModel.pruneParkedEmbeddings {
              Toast.makeText(context, "Cached embeddings deleted", Toast.LENGTH_SHORT).show()
            }
          }
        ) {
          Text("Delete", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { showPruneConfirm = false }) { Text("Cancel") }
      },
    )
  }
}

// -----------------------------------------------------------------------------------------------
// Bars
// -----------------------------------------------------------------------------------------------

@Composable
private fun SourceApplyBar(
  summary: String,
  dirty: Boolean,
  isApplying: Boolean,
  onApply: () -> Unit,
) {
  Surface(tonalElevation = 3.dp) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .navigationBarsPadding()
          .padding(horizontal = 16.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = summary,
        style = MaterialTheme.typography.bodySmall,
        color =
          if (dirty) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      Button(
        onClick = onApply,
        enabled = dirty && !isApplying,
      ) {
        if (isApplying) {
          CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          Spacer(modifier = Modifier.width(8.dp))
        }
        Text("Apply")
      }
    }
  }
}

/**
 * Replaces the Apply bar while tiles are selected. Turn on and Turn off only stage the change, so
 * the Apply bar comes back with "Unapplied changes" after either action.
 */
@Composable
private fun SourceSelectionBar(
  canTurnOn: Boolean,
  canTurnOff: Boolean,
  onTurnOn: () -> Unit,
  onTurnOff: () -> Unit,
) {
  Surface(tonalElevation = 3.dp) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .navigationBarsPadding()
          .padding(horizontal = 12.dp, vertical = 10.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Button(onClick = onTurnOn, enabled = canTurnOn, modifier = Modifier.weight(1f)) {
        Text("Turn on")
      }
      OutlinedButton(onClick = onTurnOff, enabled = canTurnOff, modifier = Modifier.weight(1f)) {
        Text("Turn off")
      }
    }
  }
}

// -----------------------------------------------------------------------------------------------
// Grid pieces
// -----------------------------------------------------------------------------------------------

/** Adds a row that spans every column, used for helper text and the refresh row. */
private fun LazyGridScope.fullSpanItem(content: @Composable () -> Unit) {
  item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

/**
 * One folder tile. On/Off is a status pill; selection is a separate check in the opposite corner,
 * so both stay visible at once. Selection adds a primary border and a container tint.
 *
 * [pathLine] disambiguates two folders with the same leaf name and is null otherwise.
 */
@Composable
private fun SourceTile(
  title: String,
  pathLine: String?,
  meta: String,
  included: Boolean,
  selected: Boolean,
  selectionActive: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  leading: @Composable () -> Unit,
) {
  val shape = RoundedCornerShape(24.dp)
  val container by
    animateColorAsState(
      targetValue =
        when {
          selected -> MaterialTheme.colorScheme.secondaryContainer
          included -> MaterialTheme.colorScheme.surfaceContainerHigh
          else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
      animationSpec = tween(durationMillis = 150),
      label = "sourceTileContainer",
    )
  // Off tiles are muted, but selection keeps every tile readable so the run stands out.
  val contentAlpha = if (!selectionActive && !included) 0.55f else 1f

  Surface(
    color = container,
    shape = shape,
    border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    modifier =
      Modifier.fillMaxWidth()
        .aspectRatio(1f)
        .clip(shape)
        .combinedClickable(
          onClickLabel =
            when {
              selectionActive -> "Toggle selection"
              included -> "Turn off"
              else -> "Turn on"
            },
          onLongClickLabel = if (selectionActive) "Add to selection" else "Select",
          onClick = onClick,
          onLongClick = onLongClick,
        )
        .semantics(mergeDescendants = true) {
          stateDescription =
            when {
              selectionActive && selected -> "Selected, ${if (included) "on" else "off"}"
              selectionActive -> "Not selected, ${if (included) "on" else "off"}"
              included -> "On"
              else -> "Off"
            }
        },
  ) {
    Box(modifier = Modifier.fillMaxSize().padding(14.dp)) {
      Column(
        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = contentAlpha },
      ) {
        Box(
          modifier = Modifier.fillMaxWidth().weight(1f),
          contentAlignment = Alignment.Center,
        ) {
          Box(
            modifier =
              Modifier.size(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
          ) {
            leading()
          }
        }
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (pathLine != null) {
          Spacer(modifier = Modifier.height(1.dp))
          Text(
            text = pathLine,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
          text = meta,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (selectionActive) {
        Box(modifier = Modifier.align(Alignment.TopStart)) {
          SelectionCheck(selected = selected)
        }
      }
      Box(modifier = Modifier.align(Alignment.TopEnd)) {
        StatePill(on = included)
      }
    }
  }
}

/** Persistent folder state. Deliberately has no checkmark: checks mean selection. */
@Composable
private fun StatePill(on: Boolean) {
  val shape = RoundedCornerShape(50)
  val foreground =
    if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
  Row(
    modifier =
      Modifier.clip(shape)
        .background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
        .border(
          width = 1.dp,
          color = if (on) Color.Transparent else MaterialTheme.colorScheme.outline,
          shape = shape,
        )
        .padding(horizontal = 8.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier =
        Modifier.size(5.dp)
          .clip(CircleShape)
          .background(
            if (on) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.outline
          )
    )
    Spacer(modifier = Modifier.width(4.dp))
    Text(
      text = if (on) "On" else "Off",
      style = MaterialTheme.typography.labelSmall,
      color = foreground,
      fontWeight = FontWeight.Medium,
    )
  }
}

@Composable
private fun SelectionCheck(selected: Boolean) {
  Box(
    modifier =
      Modifier.size(22.dp)
        .clip(CircleShape)
        .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
        .border(
          width = 2.dp,
          color =
            if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outline,
          shape = CircleShape,
        ),
    contentAlignment = Alignment.Center,
  ) {
    if (selected) {
      Icon(
        imageVector = Icons.Default.Check,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.size(15.dp),
      )
    }
  }
}

/**
 * The All files access gate, shared by the sources page and the home empty state.
 *
 * Without it the app cannot list a folder or read a document at a real path, so it is the one
 * permission this build asks for.
 */
@Composable
internal fun AllFilesAccessCard(onOpenSettings: () -> Unit) {
  Surface(
    color = MaterialTheme.colorScheme.tertiaryContainer,
    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(20.dp)) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
      ) {
        Icon(
          imageVector = Icons.Default.Folder,
          contentDescription = null,
          modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "All files access is off",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text =
              "Media Search needs it to list your folders and index the photos, videos, audio, " +
                "and documents inside them.",
            style = MaterialTheme.typography.bodySmall,
          )
        }
      }
      Spacer(modifier = Modifier.height(16.dp))
      Button(onClick = onOpenSettings, modifier = Modifier.align(Alignment.End)) {
        Text("Open Settings")
      }
    }
  }
}

/** Non-zero counts only, with singular nouns; a tile normally has content, but "Empty" is safe. */
private fun folderMeta(tile: FolderTile): String {
  val parts =
    buildList {
      if (tile.imageCount > 0) add(countLabel(tile.imageCount, "photo", "photos"))
      if (tile.videoCount > 0) add(countLabel(tile.videoCount, "video", "videos"))
      if (tile.audioCount > 0) add(countLabel(tile.audioCount, "audio", "audio"))
      if (tile.documentCount > 0) add(countLabel(tile.documentCount, "doc", "docs"))
    }
  return if (parts.isEmpty()) "Empty" else parts.joinToString(" · ")
}

private fun countLabel(count: Int, singular: String, plural: String): String =
  "${formatCount(count)} ${if (count == 1) singular else plural}"

/** Opens this app's All files access page, falling back to the app details page. */
internal fun openAllFilesAccessSettings(context: Context) {
  val packageUri = Uri.parse("package:${context.packageName}")
  try {
    context.startActivity(
      Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)
    )
  } catch (e: Exception) {
    Log.w("MediaSourcesScreen", "Could not open All files access settings; opening app details", e)
    try {
      context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
    } catch (fallbackError: Exception) {
      Log.w("MediaSourcesScreen", "Could not open app settings", fallbackError)
    }
  }
}

private fun formatCount(value: Int): String = NumberFormat.getInstance(Locale.US).format(value)
