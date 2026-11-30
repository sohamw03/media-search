package com.sohamw03.mediasearch.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.sohamw03.mediasearch.sources.FolderTreeNode
import com.sohamw03.mediasearch.sources.buildFolderTree
import com.sohamw03.mediasearch.sources.switchableFolderKeys
import com.sohamw03.mediasearch.sources.switchableFolderKeysInBranch
import java.text.NumberFormat
import java.util.Locale

/**
 * Files-style selection over the folder tree.
 *
 * Long-pressing a row selects it; a folder with subfolders selects every switchable folder below it
 * in one step, so a whole app tree never has to be toggled leaf by leaf. Tap still turns a folder
 * on or off directly. Selecting nothing ends the mode.
 */
private class SourceSelectionState {
  var isActive by mutableStateOf(false)
    private set
  var ids by mutableStateOf<Set<String>>(emptySet())
    private set

  fun beginAll(idsToSelect: Collection<String>) {
    if (idsToSelect.isEmpty()) return
    isActive = true
    ids = idsToSelect.toSet()
  }

  fun toggleBranch(idsToChange: Collection<String>) {
    if (!isActive || idsToChange.isEmpty()) return
    val allSelected = idsToChange.all { it in ids }
    val next = if (allSelected) ids - idsToChange.toSet() else ids + idsToChange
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
 * The single sources page: an M3 Expressive folder tree backed by All files access.
 *
 * Toggles stay exact-folder: a row covers only the files directly inside that folder, never its
 * subfolders. Rows expand in place, the largest branches sort first, and enabled folders stay
 * visible in the summary even when their branch is collapsed.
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
  var showPruneConfirm by rememberSaveable { mutableStateOf(false) }
  var expanded by
    rememberSaveable(
      stateSaver = listSaver(save = { it.toList() }, restore = { it.toSet() })
    ) {
      mutableStateOf(emptySet<String>())
    }
  var query by rememberSaveable { mutableStateOf("") }
  var showEnabled by rememberSaveable { mutableStateOf(false) }
  val selection = remember { SourceSelectionState() }
  val tree = remember(tiles, enabledKeys) { buildFolderTree(tiles, enabledKeys) }
  val rows = remember(tree, expanded, query) { visibleRows(tree, expanded, query) }
  val allFolderKeys = remember(tree) { switchableFolderKeys(tree) }
  val visibleSelectableKeys =
    remember(rows) { rows.mapNotNull { row -> row.node.key.takeIf { row.node.canToggle } } }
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
  LaunchedEffect(allFolderKeys) { selection.retain(allFolderKeys.toSet()) }

  BackHandler(enabled = selection.isActive) { selection.clear() }

  val dirty = baseline != null && baseline != enabledKeys
  val onCount = enabledKeys.size
  val allSelected =
    visibleSelectableKeys.isNotEmpty() && selection.ids.containsAll(visibleSelectableKeys)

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
                  .clickable { selection.toggleAll(visibleSelectableKeys) }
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
            if (query.isBlank()) {
              IconButton(
                onClick = {
                  expanded =
                    if (expanded.isEmpty()) expandableFolderKeys(tree) else emptySet()
                }
              ) {
                Icon(
                  imageVector =
                    if (expanded.isEmpty()) Icons.Default.UnfoldMore else Icons.Default.UnfoldLess,
                  contentDescription =
                    if (expanded.isEmpty()) "Expand all folders" else "Collapse all folders",
                )
              }
            }
            Box {
              IconButton(onClick = { menuExpanded = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = "More options")
              }
              DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
              ) {
                DropdownMenuItem(
                  text = { Text("Refresh folders") },
                  leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                  enabled = !isRefreshing,
                  onClick = {
                    menuExpanded = false
                    viewModel.refreshFolderSources()
                  },
                )
                DropdownMenuItem(
                  text = { Text("Prune cached embeddings") },
                  leadingIcon = {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null)
                  },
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
            summary = if (dirty) "Unapplied changes" else "$onCount folders on",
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

    val listState = rememberLazyListState()
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
      item(key = "intro") {
        Text(
          text =
            "A folder's switch covers only the files directly inside it. Expand a folder to " +
              "reach its subfolders.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
      }
      item(key = "search") {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          singleLine = true,
          placeholder = { Text("Search folders") },
          leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
          trailingIcon = {
            if (query.isNotEmpty()) {
              IconButton(onClick = { query = "" }) {
                Icon(Icons.Default.Close, contentDescription = "Clear search")
              }
            }
          },
          shape = RoundedCornerShape(28.dp),
          modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        )
      }
      if (enabledKeys.isNotEmpty()) {
        item(key = "enabled") {
          EnabledSummary(
            enabledKeys = enabledKeys,
            tiles = tiles,
            showEnabled = showEnabled,
            onToggleShown = { showEnabled = !showEnabled },
            onTurnOff = { key -> viewModel.setFoldersEnabled(listOf(key), enabled = false) },
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
          )
        }
      }
      if (rows.isEmpty()) {
        item(key = "empty") {
          Text(
            text =
              if (query.isBlank()) {
                "No folders with media or documents were found. Refresh to look again."
              } else {
                "No folders match \"$query\"."
              },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 24.dp),
          )
        }
      } else {
        items(
          rows,
          key = { it.node.key },
          contentType = { if (it.node.canToggle) "folder_toggle" else "folder_group" },
        ) { row ->
          val branchKeys = remember(row.node) { switchableFolderKeysInBranch(row.node) }
          SourceTreeRow(
            row = row,
            expanded = row.node.key in expanded,
            queryActive = query.isNotBlank(),
            included = row.node.key in enabledKeys,
            selected =
              if (row.node.canToggle) {
                row.node.key in selection.ids
              } else {
                branchKeys.isNotEmpty() && branchKeys.all { it in selection.ids }
              },
            selectionActive = selection.isActive,
            branchSelectable = branchKeys.isNotEmpty(),
            onToggleEnabled = { viewModel.toggleFolderEnabled(row.node.key) },
            onExpand = {
              expanded =
                if (row.node.key in expanded) expanded - row.node.key
                else expanded + row.node.key
            },
            onSelect = {
              if (selection.isActive) selection.toggleBranch(branchKeys)
              else selection.beginAll(branchKeys)
            },
            modifier = Modifier.animateItem(),
          )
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
  Box(
    modifier =
      Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)
  ) {
    Surface(
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      shape = RoundedCornerShape(24.dp),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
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
  Box(
    modifier =
      Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)
  ) {
    Surface(
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      shape = RoundedCornerShape(24.dp),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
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
}

// -----------------------------------------------------------------------------------------------
// Tree pieces
// -----------------------------------------------------------------------------------------------

private data class TreeRow(
  val node: FolderTreeNode,
  val depth: Int,
  val expandable: Boolean,
)

/** Flattens the expanded tree, or lists every match when a search query is active. */
private fun visibleRows(
  roots: List<FolderTreeNode>,
  expanded: Set<String>,
  query: String,
): List<TreeRow> {
  val needle = query.trim()
  val result = mutableListOf<TreeRow>()
  if (needle.isNotEmpty()) {
    val lowered = needle.lowercase(Locale.US)
    fun visit(node: FolderTreeNode) {
      if (
        node.name.lowercase(Locale.US).contains(lowered) ||
          node.relativePath.lowercase(Locale.US).contains(lowered)
      ) {
        result += TreeRow(node, depth = 0, expandable = false)
      }
      node.children.forEach(::visit)
    }
    roots.forEach(::visit)
    return result
  }
  fun visit(node: FolderTreeNode) {
    result += TreeRow(node, node.depth, node.hasChildren)
    if (node.key in expanded) node.children.forEach(::visit)
  }
  roots.forEach(::visit)
  return result
}

private fun expandableFolderKeys(roots: List<FolderTreeNode>): Set<String> {
  val keys = HashSet<String>()
  fun visit(node: FolderTreeNode) {
    if (!node.hasChildren) return
    keys += node.key
    node.children.forEach(::visit)
  }
  roots.forEach(::visit)
  return keys
}

private fun compactCounts(node: FolderTreeNode): String {
  val here = node.hereCount
  val below = node.belowCount
  return when {
    below == 0 -> "0 items"
    here == below -> countLabel(here, "item", "items")
    here == 0 -> "${formatCount(below)} below"
    else -> "${formatCount(here)} here · ${formatCount(below)} below"
  }
}

private fun directItemCount(tile: FolderTile): Int =
  tile.imageCount + tile.videoCount + tile.audioCount + tile.documentCount

/**
 * One dense row of the folder list: chevron, folder icon, name, counts and a Material switch.
 * Long-pressing a folder selects its whole branch; the switch always toggles that exact folder.
 */
@Composable
private fun SourceTreeRow(
  row: TreeRow,
  expanded: Boolean,
  queryActive: Boolean,
  included: Boolean,
  selected: Boolean,
  selectionActive: Boolean,
  branchSelectable: Boolean,
  onToggleEnabled: () -> Unit,
  onExpand: () -> Unit,
  onSelect: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val node = row.node
  val canExpand = row.expandable && !queryActive
  val rotation by
    animateFloatAsState(
      targetValue = if (expanded) 180f else 0f,
      animationSpec = spring(stiffness = 700f, dampingRatio = 0.8f),
      label = "sourceRowChevron",
    )
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .combinedClickable(
          onClickLabel =
            when {
              selectionActive && node.hasChildren -> "Toggle this branch"
              selectionActive -> "Toggle selection"
              canExpand -> if (expanded) "Collapse" else "Expand"
              included -> "Turn off"
              else -> "Turn on"
            },
          onLongClickLabel = if (node.hasChildren) "Select this branch" else "Select",
          onClick = {
            when {
              selectionActive -> if (branchSelectable) onSelect() else Unit
              canExpand -> onExpand()
              node.canToggle -> onToggleEnabled()
              else -> Unit
            }
          },
          onLongClick = if (branchSelectable) onSelect else null,
        )
        .padding(
          start = 4.dp + (if (queryActive) 0 else row.depth * 14).dp,
          end = 4.dp,
          top = 1.dp,
          bottom = 1.dp,
        )
        .semantics(mergeDescendants = true) {
          stateDescription =
            buildString {
              if (selectionActive) {
                append(if (selected) "Selected" else "Not selected")
                if (node.hasChildren) append(" branch")
              } else if (node.canToggle) {
                append(if (included) "On" else "Off")
              }
              if (canExpand) {
                if (isNotEmpty()) append(", ")
                append(if (expanded) "expanded" else "collapsed")
              }
            }
        },
    verticalAlignment = Alignment.CenterVertically,
  ) {
    when {
      selectionActive && branchSelectable ->
        Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.size(32.dp))
      canExpand ->
        Box(
          modifier = Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onExpand),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.ExpandMore,
            contentDescription = if (expanded) "Collapse" else "Expand",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation },
          )
        }
      else -> Spacer(modifier = Modifier.size(32.dp))
    }
    Icon(
      imageVector = Icons.Default.Folder,
      contentDescription = null,
      tint =
        if (included) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
    Spacer(modifier = Modifier.width(8.dp))
    Column(modifier = Modifier.weight(1f).padding(vertical = 3.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = node.name,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = if (row.depth == 0) FontWeight.Medium else FontWeight.Normal,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        // Only the root levels summarize their branch; repeating it down a deep chain is noise.
        if (row.depth == 0 && node.hasChildren && !expanded && node.enabledBelow > 0) {
          Spacer(modifier = Modifier.width(4.dp))
          Text(
            text = "${node.enabledBelow} on",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
          )
        }
      }
      if (queryActive) {
        val path = node.relativePath.takeIf { it.contains('/') }
        if (path != null) {
          Text(
            text = path,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
    Text(
      text = compactCounts(node),
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      modifier = Modifier.padding(start = 8.dp),
    )
    if (!selectionActive && node.canToggle) {
      Spacer(modifier = Modifier.width(12.dp))
      Switch(checked = included, onCheckedChange = { onToggleEnabled() })
    }
  }
}

/** Plain enabled-folder summary; expands into the enabled list so branches can stay closed. */
@Composable
private fun EnabledSummary(
  enabledKeys: Set<String>,
  tiles: List<FolderTile>,
  showEnabled: Boolean,
  onToggleShown: () -> Unit,
  onTurnOff: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val tileByKey = remember(tiles) { tiles.associateBy { it.key } }
  val totalItems = enabledKeys.sumOf { key -> tileByKey[key]?.let(::directItemCount) ?: 0 }
  val rotation by
    animateFloatAsState(
      targetValue = if (showEnabled) 180f else 0f,
      animationSpec = spring(stiffness = 700f, dampingRatio = 0.8f),
      label = "enabledSummaryChevron",
    )
  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .clickable(onClick = onToggleShown)
          .padding(horizontal = 8.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = Icons.Default.Check,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(20.dp),
      )
      Spacer(modifier = Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "${formatCount(enabledKeys.size)} folders on",
          style = MaterialTheme.typography.titleSmall,
        )
        Text(
          text = "${formatCount(totalItems)} items directly inside them",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Icon(
        imageVector = Icons.Default.ExpandMore,
        contentDescription =
          if (showEnabled) "Hide enabled folders" else "Show enabled folders",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = rotation },
      )
    }
    AnimatedVisibility(
      visible = showEnabled,
      enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
      exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
    ) {
      Column(modifier = Modifier.padding(start = 38.dp, end = 8.dp, bottom = 8.dp)) {
        for (key in enabledKeys.sorted()) {
          val tile = tileByKey[key]
          val relativePath = key.substringAfter(':')
          val name = tile?.name ?: relativePath.substringAfterLast('/').ifBlank { "Loose files" }
          val meta =
            tile?.let { countLabel(directItemCount(it), "item", "items") }
              ?: if (relativePath.isBlank()) "No direct items right now"
              else "Not found on this device"
          Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            TextButton(onClick = { onTurnOff(key) }) { Text("Turn off") }
          }
        }
      }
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
