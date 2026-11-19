package com.sohamw03.mediasearch.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.sohamw03.mediasearch.documents.DocumentFormats
import com.sohamw03.mediasearch.photolibrary.MediaBucket
import java.text.NumberFormat
import java.util.Locale

private const val TAB_FOLDERS = 0
private const val TAB_DOCUMENTS = 1

/** Narrowest tile the two-column phone grid may produce. */
private val SourceTileMinSize = 150.dp

/**
 * Files-style selection over the source grids.
 *
 * Tap still turns a source on or off directly. A long press starts a temporary selection that the
 * Turn on / Turn off / Remove actions apply in one step, so a batch never has to be changed one
 * tile at a time. Selecting nothing ends the mode.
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

  /** Drops selected keys that no longer exist, e.g. after a source is removed. */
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
 * Single page for everything that feeds the index: the media folders tab picks which device
 * folders are searched, and the documents tab manages document folder trees and individual files.
 *
 * Both tabs share one anatomy - an adaptive grid of source tiles, a select-all row, and an Apply
 * bar. Each tile shows an On/Off pill. Tapping it turns the source on or off. Long-pressing starts
 * a Files-style selection that can be dragged across tiles and then turned on, turned off, or
 * removed in one step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaSourcesScreen(
  viewModel: MediaSearchViewModel,
  onDismiss: () -> Unit,
) {
  var selectedTab by remember { mutableIntStateOf(TAB_FOLDERS) }

  val buckets by viewModel.buckets.collectAsState()
  val removedBucketIds by viewModel.removedBucketIds.collectAsState()
  val isRescanningMedia by viewModel.isRescanningMediaSources.collectAsState()
  val excludedIds by viewModel.excludedBucketIds.collectAsState()
  val isLoadingBuckets by viewModel.isLoadingBuckets.collectAsState()
  val isApplyingFolders by viewModel.isApplyingFolderChanges.collectAsState()
  val folderApplyError by viewModel.folderApplyError.collectAsState()
  val documentSources by viewModel.documentSources.collectAsState()
  val excludedDocSources by viewModel.excludedDocumentSourceUris.collectAsState()
  val isApplyingDocSources by viewModel.isApplyingDocumentSourceChanges.collectAsState()
  val docApplyError by viewModel.documentSourceApplyError.collectAsState()
  val needsAllFilesAccess by viewModel.needsAllFilesAccess.collectAsState()
  val context = LocalContext.current

  // Settings is a separate activity: re-read the grant on every resume so the banner clears
  // without waiting for a folder refresh.
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshAllFilesAccess()
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  // A removed folder is still in [buckets] until the next rescan, but it is not part of the list.
  val visibleBuckets = remember(buckets, removedBucketIds) {
    buckets.filter { it.id !in removedBucketIds }
  }

  // The folder baseline lives here rather than in the tab content: switching tabs would dispose
  // the tab and discard both the baseline and the unapplied toggles it tracked.
  var folderBaseline by remember { mutableStateOf<Set<String>?>(null) }
  var sawFolderLoading by remember { mutableStateOf(false) }
  var loadedFolders by remember { mutableStateOf(false) }
  var docBaseline by remember { mutableStateOf<Set<String>?>(null) }
  var loadedDocSources by remember { mutableStateOf(false) }

  val selection = remember { SourceSelectionState() }
  var pendingRemovalUris by remember { mutableStateOf<Set<String>?>(null) }
  var pendingMediaRemovalIds by remember { mutableStateOf<Set<String>?>(null) }

  val folderKeys = remember(visibleBuckets) { visibleBuckets.map { it.id } }
  val documentKeys = remember(documentSources) {
    documentSources.sortedByDescending { it.isTree }.map { it.uri }
  }
  val currentKeys = if (selectedTab == TAB_FOLDERS) folderKeys else documentKeys
  val currentExcluded = if (selectedTab == TAB_FOLDERS) excludedIds else excludedDocSources
  val allCurrentSelected = currentKeys.isNotEmpty() && selection.ids.containsAll(currentKeys)

  // Switching tabs is a navigation step, so a source selection never carries across.
  LaunchedEffect(selectedTab) { selection.clear() }
  LaunchedEffect(selectedTab, folderKeys, documentKeys) {
    selection.retain(currentKeys.toSet())
  }
  // A removed source disappears from the library; keep the baseline in step so the Apply bar
  // does not report a phantom unapplied change.
  LaunchedEffect(documentSources) {
    val present = documentSources.mapTo(HashSet()) { it.uri }
    docBaseline = docBaseline?.intersect(present)
  }

  BackHandler(enabled = selection.isActive) { selection.clear() }

  // Load once per screen visit, when the folders tab is first shown. Reloading every time the tab
  // is selected would overwrite staged toggles with the persisted set.
  LaunchedEffect(selectedTab) {
    if (selectedTab == TAB_FOLDERS && !loadedFolders) {
      loadedFolders = true
      viewModel.loadFolders()
    }
  }
  LaunchedEffect(isLoadingBuckets) {
    if (isLoadingBuckets) {
      sawFolderLoading = true
    } else if (sawFolderLoading) {
      folderBaseline = viewModel.excludedBucketIds.value
      sawFolderLoading = false
    }
  }
  LaunchedEffect(selectedTab) {
    if (selectedTab == TAB_DOCUMENTS && !loadedDocSources) {
      loadedDocSources = true
      // Reading the persisted inclusion set is a preferences read, so it is synchronous and the
      // baseline can be taken immediately.
      viewModel.loadDocumentSourceExclusions()
      docBaseline = viewModel.excludedDocumentSourceUris.value
    }
  }

  val folderDirty = folderBaseline != null && folderBaseline != excludedIds
  val includedCount = visibleBuckets.count { it.id !in excludedIds }
  val docDirty = docBaseline != null && docBaseline != excludedDocSources
  val includedDocCount = documentSources.count { it.uri !in excludedDocSources }

  Scaffold(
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
                allCurrentSelected -> ToggleableState.On
                selection.ids.isEmpty() -> ToggleableState.Off
                else -> ToggleableState.Indeterminate
              }
            Row(
              modifier =
                Modifier.padding(end = 4.dp)
                  .clip(RoundedCornerShape(50))
                  .clickable { selection.toggleAll(currentKeys) }
                  .semantics {
                    contentDescription =
                      if (allCurrentSelected) "Clear selection" else "Select all"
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
          }
        },
      )
    },
    bottomBar = {
      if (selection.isActive) {
        SourceSelectionBar(
          canTurnOn = selection.ids.any { it in currentExcluded },
          canTurnOff = selection.ids.any { it !in currentExcluded },
          onTurnOn = {
            if (selectedTab == TAB_FOLDERS) {
              viewModel.setBucketsExcluded(selection.ids, excluded = false)
            } else {
              viewModel.setDocumentSourcesExcluded(selection.ids, excluded = false)
            }
            selection.clear()
          },
          onTurnOff = {
            if (selectedTab == TAB_FOLDERS) {
              viewModel.setBucketsExcluded(selection.ids, excluded = true)
            } else {
              viewModel.setDocumentSourcesExcluded(selection.ids, excluded = true)
            }
            selection.clear()
          },
          onRemove = {
            if (selectedTab == TAB_FOLDERS) {
              pendingMediaRemovalIds = selection.ids.toSet()
            } else {
              pendingRemovalUris = selection.ids.toSet()
            }
          },
        )
      } else if (selectedTab == TAB_FOLDERS) {
        SourceApplyBar(
          summary =
            if (folderDirty) "Unapplied changes"
            else "$includedCount of ${visibleBuckets.size} folders on",
          dirty = folderDirty,
          isApplying = isApplyingFolders,
          error = folderApplyError,
          onApply = {
            viewModel.applyFolderChanges {
              folderBaseline = viewModel.excludedBucketIds.value
            }
          },
        )
      } else {
        SourceApplyBar(
          summary =
            if (docDirty) "Unapplied changes"
            else "$includedDocCount of ${documentSources.size} sources on",
          dirty = docDirty,
          isApplying = isApplyingDocSources,
          error = docApplyError,
          onApply = {
            viewModel.applyDocumentSourceChanges {
              docBaseline = viewModel.excludedDocumentSourceUris.value
            }
          },
        )
      }
    },
  ) { padding ->
    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
      PrimaryTabRow(selectedTabIndex = selectedTab) {
        Tab(
          selected = selectedTab == TAB_FOLDERS,
          onClick = {
            if (selectedTab != TAB_FOLDERS) selection.clear()
            selectedTab = TAB_FOLDERS
          },
          text = { Text("Media") },
        )
        Tab(
          selected = selectedTab == TAB_DOCUMENTS,
          onClick = {
            if (selectedTab != TAB_DOCUMENTS) selection.clear()
            selectedTab = TAB_DOCUMENTS
          },
          text = { Text("Documents") },
        )
      }
      when (selectedTab) {
        TAB_FOLDERS ->
          FolderSourcesTab(
            viewModel = viewModel,
            buckets = visibleBuckets,
            excludedIds = excludedIds,
            isLoading = isLoadingBuckets,
            isRescanning = isRescanningMedia,
            needsAllFilesAccess = needsAllFilesAccess,
            onOpenAllFilesAccessSettings = { openAllFilesAccessSettings(context) },
            onRescan = viewModel::rescanMediaSources,
            selection = selection,
          )
        else ->
          DocumentSourcesTab(
            viewModel = viewModel,
            excludedUris = excludedDocSources,
            selection = selection,
            onSourcesAdded = { uris -> docBaseline = docBaseline?.minus(uris) },
          )
      }
    }
  }

  pendingMediaRemovalIds?.let { ids ->
    val name = visibleBuckets.firstOrNull { it.id in ids }?.displayName
    AlertDialog(
      onDismissRequest = { pendingMediaRemovalIds = null },
      title = {
        Text(
          if (ids.size == 1) "Remove media folder?"
          else "Remove ${ids.size} media folders?"
        )
      },
      text = {
        Text(
          if (ids.size == 1) {
            "\"${name ?: "This folder"}\" will be removed from this list and from search. The " +
              "folder and its files stay on your device. Use Rescan to add it back."
          } else {
            "These ${ids.size} folders will be removed from this list and from search. They stay " +
              "on your device. Use Rescan to add them back."
          }
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.removeMediaSources(ids) { removed ->
              // Removal persists the Off state; keep the baseline in step so it does not read as
              // an unapplied change.
              folderBaseline = folderBaseline?.plus(removed)
            }
            selection.clear()
            pendingMediaRemovalIds = null
          }
        ) {
          Text("Remove")
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingMediaRemovalIds = null }) { Text("Cancel") }
      },
    )
  }

  pendingRemovalUris?.let { uris ->
    val name = documentSources.firstOrNull { it.uri in uris }?.displayName
    AlertDialog(
      onDismissRequest = { pendingRemovalUris = null },
      title = {
        Text(
          if (uris.size == 1) "Remove document source?"
          else "Remove ${uris.size} document sources?"
        )
      },
      text = {
        Text(
          if (uris.size == 1) {
            "\"${name ?: "This source"}\" will no longer be indexed. This does not delete the " +
              "files from your device."
          } else {
            "These ${uris.size} sources will no longer be indexed. This does not delete their " +
              "files from your device."
          }
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.removeDocumentSources(uris)
            selection.clear()
            pendingRemovalUris = null
          }
        ) {
          Text("Remove")
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingRemovalUris = null }) { Text("Cancel") }
      },
    )
  }
}

// -----------------------------------------------------------------------------------------------
// Shared apply and selection bars
// -----------------------------------------------------------------------------------------------

@Composable
private fun SourceApplyBar(
  summary: String,
  dirty: Boolean,
  isApplying: Boolean,
  error: String?,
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
        text = error ?: summary,
        style = MaterialTheme.typography.bodySmall,
        color =
          when {
            error != null -> MaterialTheme.colorScheme.error
            dirty -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
          },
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
 * the Apply bar comes back with "Unapplied changes" after either action. Remove persists at once.
 */
@Composable
private fun SourceSelectionBar(
  canTurnOn: Boolean,
  canTurnOff: Boolean,
  onTurnOn: () -> Unit,
  onTurnOff: () -> Unit,
  onRemove: () -> Unit,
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
      TextButton(onClick = onRemove) {
        Icon(
          Icons.Default.Delete,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.error,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text("Remove", color = MaterialTheme.colorScheme.error)
      }
    }
  }
}

// -----------------------------------------------------------------------------------------------
// Shared grid pieces
// -----------------------------------------------------------------------------------------------

/** Adds a row that spans every column, used for helper text and the picker buttons. */
private fun LazyGridScope.fullSpanItem(content: @Composable () -> Unit) {
  item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

/**
 * One source tile. On/Off is a status pill; selection is a separate check in the opposite corner,
 * so both stay visible at once. Selection adds a primary border and a container tint.
 */
@Composable
private fun SourceTile(
  title: String,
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

/** Persistent source state. Deliberately has no checkmark: checks mean selection. */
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

// -----------------------------------------------------------------------------------------------
// Folders tab
// -----------------------------------------------------------------------------------------------

/**
 * Hidden folders stay invisible until "All files access" is granted: their `.nomedia` rows come
 * back as untyped MediaStore entries, which ordinary media permissions do not reveal.
 */
@Composable
private fun AllFilesAccessCard(onOpenSettings: () -> Unit) {
  Surface(
    color = MaterialTheme.colorScheme.tertiaryContainer,
    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
      ) {
        Icon(
          imageVector = Icons.Default.Warning,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = "Hidden folders like WhatsApp media need All files access to show up.",
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.weight(1f),
        )
      }
      Spacer(modifier = Modifier.height(12.dp))
      Button(onClick = onOpenSettings, modifier = Modifier.align(Alignment.End)) {
        Text("Open Settings")
      }
    }
  }
}

@Composable
private fun FolderSourcesTab(
  viewModel: MediaSearchViewModel,
  buckets: List<MediaBucket>,
  excludedIds: Set<String>,
  isLoading: Boolean,
  isRescanning: Boolean,
  needsAllFilesAccess: Boolean,
  onOpenAllFilesAccessSettings: () -> Unit,
  onRescan: () -> Unit,
  selection: SourceSelectionState,
) {
  if (isLoading && buckets.isEmpty()) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      CircularProgressIndicator()
    }
    return
  }

  val gridState = rememberLazyGridState()
  val itemKeys = remember(buckets) { buckets.map { it.id } }
  val addFolderLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
      if (uri != null) viewModel.addManualMediaFolder(uri)
    }

  LazyVerticalGrid(
    state = gridState,
    columns = GridCells.Adaptive(minSize = SourceTileMinSize),
    modifier =
      Modifier.fillMaxSize()
        .minusculeScrollbar(gridState)
        .gridSlideSelect(
          gridState = gridState,
          selectionMode = selection.isActive,
          selectedIds = selection.ids,
          itemKeys = itemKeys,
          onSetSelected = selection::set,
        ),
    contentPadding = PaddingValues(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (needsAllFilesAccess) {
      fullSpanItem { AllFilesAccessCard(onOpenSettings = onOpenAllFilesAccessSettings) }
    }
    fullSpanItem {
      Text(
        text =
          "Off folders stay out of search and indexing. Removed folders stay on your device.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
      )
    }
    fullSpanItem {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = { addFolderLauncher.launch(null) },
          enabled = !selection.isActive && !isRescanning,
          modifier = Modifier.weight(1f),
        ) {
          Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Add folder")
        }
        OutlinedButton(
          onClick = onRescan,
          enabled = !selection.isActive && !isRescanning,
          modifier = Modifier.weight(1f),
        ) {
          if (isRescanning) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          } else {
            Icon(
              imageVector = Icons.Default.Refresh,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
          }
          Spacer(modifier = Modifier.width(6.dp))
          Text(if (isRescanning) "Rescanning" else "Rescan")
        }
      }
    }
    if (buckets.isNotEmpty()) {
      items(buckets, key = { it.id }) { bucket ->
        val included = bucket.id !in excludedIds
        SourceTile(
          title = bucket.displayName,
          meta = folderMeta(bucket),
          included = included,
          selected = bucket.id in selection.ids,
          selectionActive = selection.isActive,
          onClick = {
            if (selection.isActive) {
              selection.toggle(bucket.id)
            } else {
              viewModel.toggleBucketExcluded(bucket.id)
            }
          },
          onLongClick = {
            if (selection.isActive) selection.add(bucket.id) else selection.begin(bucket.id)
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
    } else if (!isLoading) {
      fullSpanItem {
        Text(
          text = "No media folders. Use Rescan to add removed folders again.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 4.dp, vertical = 24.dp),
        )
      }
    }
  }
}

private fun folderMeta(bucket: MediaBucket): String = buildString {
  append("${formatCount(bucket.imageCount)} photos")
  if (bucket.videoCount > 0) append(" · ${formatCount(bucket.videoCount)} videos")
  if (bucket.audioCount > 0) append(" · ${formatCount(bucket.audioCount)} audio")
}

// -----------------------------------------------------------------------------------------------
// Documents tab
// -----------------------------------------------------------------------------------------------

@Composable
private fun DocumentSourcesTab(
  viewModel: MediaSearchViewModel,
  excludedUris: Set<String>,
  selection: SourceSelectionState,
  onSourcesAdded: (Set<String>) -> Unit,
) {
  val sources by viewModel.documentSources.collectAsState()
  val documents by viewModel.allDocuments.collectAsState()
  val isLoading by viewModel.isLoadingDocuments.collectAsState()
  val error by viewModel.documentSourceError.collectAsState()

  val addFolderLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
      if (uri != null) {
        viewModel.addDocumentFolder(uri, onSourcesChanged = onSourcesAdded)
      }
    }
  val addFilesLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (uris.isNotEmpty()) {
        viewModel.addDocumentFiles(uris, onSourcesChanged = onSourcesAdded)
      }
    }

  LaunchedEffect(Unit) { viewModel.refreshDocumentLibrary() }

  // A plain loop avoids Kotlin's inlined `groupingBy` class, which the incremental compiler has
  // repeatedly failed to load ("Couldn't load KotlinClass ... inlined$groupingBy$1") and which
  // forced a full non-daemon compile on every build.
  val countsBySource =
    remember(documents) {
      val counts = HashMap<String, Int>(documents.size)
      for (document in documents) {
        val source = document.sourceUri
        counts[source] = (counts[source] ?: 0) + 1
      }
      counts
    }

  val orderedSources = remember(sources) { sources.sortedByDescending { it.isTree } }
  val itemKeys = remember(orderedSources) { orderedSources.map { it.uri } }

  val gridState = rememberLazyGridState()

  LazyVerticalGrid(
    state = gridState,
    columns = GridCells.Adaptive(minSize = SourceTileMinSize),
    modifier =
      Modifier.fillMaxSize()
        .minusculeScrollbar(gridState)
        .gridSlideSelect(
          gridState = gridState,
          selectionMode = selection.isActive,
          selectedIds = selection.ids,
          itemKeys = itemKeys,
          onSetSelected = selection::set,
        ),
    contentPadding = PaddingValues(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    fullSpanItem {
      Text(
        text =
          "Folder sources are rescanned automatically. Files in Download must be added " +
            "individually.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
      )
    }
    fullSpanItem {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = { addFolderLauncher.launch(null) },
          modifier = Modifier.weight(1f),
        ) {
          Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Add folder")
        }
        OutlinedButton(
          onClick = { addFilesLauncher.launch(DocumentFormats.pickerMimeTypes) },
          modifier = Modifier.weight(1f),
        ) {
          Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Add files")
        }
      }
    }
    fullSpanItem {
      Text(
        text =
          "${documents.size} document${if (documents.size == 1) "" else "s"} from " +
            "${sources.size} source${if (sources.size == 1) "" else "s"}",
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
      )
    }
    if (isLoading) {
      fullSpanItem {
        Box(
          modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
        }
      }
    }
    if (error != null) {
      fullSpanItem {
        Surface(
          color = MaterialTheme.colorScheme.errorContainer,
          shape = MaterialTheme.shapes.large,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
          Text(
            text = error.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(12.dp),
          )
        }
      }
    }
    if (sources.isEmpty() && !isLoading) {
      fullSpanItem {
        Text(
          text = "No document sources yet. Add a folder or select individual files to get started.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 4.dp, vertical = 24.dp),
        )
      }
    }
    if (sources.isNotEmpty()) {
      items(orderedSources, key = { it.uri }) { source ->
        val included = source.uri !in excludedUris
        val documentCount = countsBySource[source.uri] ?: 0
        SourceTile(
          title = source.displayName,
          meta = if (!included) {
            "${if (source.isTree) "Folder" else "File"} · off"
          } else {
            "${if (source.isTree) "Folder" else "File"} · " +
              "$documentCount document${if (documentCount == 1) "" else "s"}"
          },
          included = included,
          selected = source.uri in selection.ids,
          selectionActive = selection.isActive,
          onClick = {
            if (selection.isActive) {
              selection.toggle(source.uri)
            } else {
              viewModel.toggleDocumentSourceExcluded(source.uri)
            }
          },
          onLongClick = {
            if (selection.isActive) selection.add(source.uri) else selection.begin(source.uri)
          },
        ) {
          if (source.isTree) {
            Icon(
              imageVector = Icons.Default.Folder,
              contentDescription = null,
              tint =
                if (included) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(30.dp),
            )
          } else {
            val extension = fileExtension(source.displayName)
            if (extension != null) {
              Text(
                text = extension,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color =
                  if (included) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.onSurfaceVariant,
              )
            } else {
              Icon(
                imageVector = Icons.Default.Description,
                contentDescription = null,
                tint =
                  if (included) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
              )
            }
          }
        }
      }
    }
  }
}

/** Uppercase file extension for the tile badge, or null when the name has none. */
private fun fileExtension(name: String): String? {
  val dot = name.lastIndexOf('.')
  if (dot <= 0 || dot == name.lastIndex) return null
  return name.substring(dot + 1).takeIf { it.length in 1..5 }?.uppercase(Locale.US)
}

/** Opens this app's All files access page, falling back to the app details page. */
private fun openAllFilesAccessSettings(context: Context) {
  val packageUri = Uri.parse("package:com.sohamw03.mediasearch")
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
