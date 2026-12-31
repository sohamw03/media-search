package com.sohamw03.mediasearch.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sohamw03.mediasearch.sources.FolderTile
import com.sohamw03.mediasearch.sources.FolderTreeNode
import com.sohamw03.mediasearch.sources.buildFolderTree
import com.sohamw03.mediasearch.sources.switchableFolderKeys
import com.sohamw03.mediasearch.sources.switchableFolderKeysInBranch
import java.util.Locale

private val MENU_SHAPE = RoundedCornerShape(16.dp)
private val SUB_ICON_BOX_SHAPE = RoundedCornerShape(9.dp)
private val CARD_SHAPE = RoundedCornerShape(22.dp)
private val GATE_ICON_SHAPE = RoundedCornerShape(14.dp)

private val EXPAND_VERTICAL_SPEC = tween<IntSize>(durationMillis = 220, easing = FastOutSlowInEasing)
private val EXPAND_ENTER =
  expandVertically(animationSpec = EXPAND_VERTICAL_SPEC, expandFrom = Alignment.Top) +
    fadeIn(animationSpec = tween(durationMillis = 180))
private val BRANCH_EXIT =
  shrinkVertically(animationSpec = EXPAND_VERTICAL_SPEC, shrinkTowards = Alignment.Top) +
    fadeOut(animationSpec = tween(durationMillis = 140))
private val SUMMARY_EXIT =
  shrinkVertically(animationSpec = EXPAND_VERTICAL_SPEC, shrinkTowards = Alignment.Top) +
    fadeOut(animationSpec = tween(durationMillis = 160))
private val CHEVRON_SPRING = spring<Float>(stiffness = 700f, dampingRatio = 0.8f)
private val BADGE_ENTER = fadeIn(animationSpec = tween(durationMillis = 160, delayMillis = 60))
private val BADGE_EXIT = fadeOut(animationSpec = tween(durationMillis = 90))

private class SourceSelectionState {
  var isActive by mutableStateOf(false)
    private set
  var ids by mutableStateOf<Set<String>>(emptySet())
    private set

  fun selectOrToggle(idsToChange: Collection<String>) {
    if (isActive) toggleBranch(idsToChange) else beginAll(idsToChange)
  }

  fun isNodeSelected(node: FolderTreeNode, branchKeys: List<String>): Boolean =
    if (node.canToggle) node.key in ids
    else branchKeys.isNotEmpty() && branchKeys.all { it in ids }

  private fun beginAll(idsToSelect: Collection<String>) {
    if (idsToSelect.isEmpty()) return
    isActive = true
    ids = idsToSelect.toSet()
  }

  private fun toggleBranch(idsToChange: Collection<String>) {
    if (!isActive || idsToChange.isEmpty()) return
    val allSelected = idsToChange.all { it in ids }
    val next = if (allSelected) ids - idsToChange.toSet() else ids + idsToChange
    ids = next
    if (next.isEmpty()) isActive = false
  }

  fun toggleAll(all: Collection<String>) {
    if (all.isEmpty()) return
    val next = if (ids.containsAll(all)) emptySet() else all.toSet()
    isActive = next.isNotEmpty()
    ids = next
  }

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
  val foldersLoaded by viewModel.foldersLoaded.collectAsState()
  val isApplying by viewModel.isApplyingFolderChanges.collectAsState()
  val applyError by viewModel.folderApplyError.collectAsState()
  val hasStorageAccess by viewModel.allFilesGranted.collectAsState()
  val hasParkedRecords by viewModel.hasParkedRecords.collectAsState()
  val context = LocalContext.current
  val darkSurface = isDarkSurface()
  val danger = dangerColors()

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
  val visible = remember(tree, expanded, query) { visibleNodes(tree, expanded, query) }
  val allFolderKeys = remember(tree) { switchableFolderKeys(tree) }
  val visibleSelectableKeys =
    remember(visible) { visible.mapNotNull { node -> node.key.takeIf { node.canToggle } } }
  val snackbarHostState = remember { SnackbarHostState() }

  var errorWasShowing by remember { mutableStateOf(applyError != null) }
  LaunchedEffect(applyError) {
    val message = applyError
    if (message != null && !errorWasShowing) {
      snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Long)
    }
    errorWasShowing = message != null
  }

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
  val queryActive = query.isNotBlank()

  Scaffold(
    snackbarHost = {
      SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier.navigationBarsPadding().padding(bottom = if (hasStorageAccess) 80.dp else 0.dp),
      )
    },
    topBar = {
      TopAppBar(
        title = {
          Text(
            text = if (selection.isActive) "${selection.ids.size} selected" else "Media sources",
            fontWeight = FontWeight.Bold,
          )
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
            Box(
              modifier =
                Modifier.padding(end = 4.dp)
                  .size(44.dp)
                  .clip(CircleShape)
                  .clickable { selection.toggleAll(visibleSelectableKeys) }
                  .semantics {
                    contentDescription = if (allSelected) "Clear selection" else "Select all"
                  },
              contentAlignment = Alignment.Center,
            ) {
              TriStateCheckbox(state = selectAllState, onClick = null)
            }
          } else if (hasStorageAccess) {
            if (!queryActive) {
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
                shape = MENU_SHAPE,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = if (darkSurface) 0.dp else 3.dp,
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
                val pruneTint =
                  if (hasParkedRecords) danger.text
                  else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                DropdownMenuItem(
                  text = { Text(text = "Prune cached embeddings", color = pruneTint) },
                  leadingIcon = {
                    Icon(
                      imageVector = Icons.Outlined.DeleteOutline,
                      contentDescription = null,
                      tint = pruneTint,
                    )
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
  ) { padding ->
    if (!hasStorageAccess) {
      Box(
        modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
      ) {
        AllFilesAccessCard(onOpenSettings = { openAllFilesAccessSettings(context) })
      }
      return@Scaffold
    }

    if (tiles.isEmpty() && (isLoading || isRefreshing || !foldersLoaded)) {
      Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
      }
      return@Scaffold
    }

    Box(modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
      val listState = rememberLazyListState()
      val density = LocalDensity.current
      var bottomBarHeight by remember { mutableStateOf(96.dp) }
      LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().minusculeScrollbar(listState),
        contentPadding =
          PaddingValues(start = 12.dp, top = 4.dp, end = 12.dp, bottom = bottomBarHeight + 8.dp),
      ) {
        item(key = "search", contentType = "search") {
          FolderSearchField(
            query = query,
            onQueryChange = { query = it },
            modifier = Modifier.padding(bottom = 10.dp),
          )
        }
        if (enabledKeys.isNotEmpty()) {
          item(key = "enabled", contentType = "enabled") {
            EnabledSummaryCard(
              enabledKeys = enabledKeys,
              tiles = tiles,
              showEnabled = showEnabled,
              onToggleShown = { showEnabled = !showEnabled },
              onTurnOff = { key -> viewModel.setFoldersEnabled(listOf(key), enabled = false) },
              modifier = Modifier.padding(bottom = 10.dp),
            )
          }
        }
        if (visible.isEmpty()) {
          item(key = "empty", contentType = "empty") {
            Text(
              text = if (queryActive) "No matches for \"$query\"." else "No folders found.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
              modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
            )
          }
        } else if (queryActive) {
          itemsIndexed(
            visible,
            key = { _, node -> node.key },
            contentType = { _, node -> if (node.canToggle) "folder_toggle" else "folder_group" },
          ) { index, node ->
            val branchKeys = remember(node) { switchableFolderKeysInBranch(node) }
            SourceTreeRow(
              node = node,
              isRoot = true,
              queryActive = true,
              corners = staticGroupedCorners(groupedRowPosition(index, visible.size)),
              expanded = false,
              included = node.key in enabledKeys,
              selected = selection.isNodeSelected(node, branchKeys),
              selectionActive = selection.isActive,
              branchSelectable = branchKeys.isNotEmpty(),
              onToggleEnabled = { viewModel.toggleFolderEnabled(node.key) },
              onExpand = {},
              onSelect = { selection.selectOrToggle(branchKeys) },
              modifier = Modifier.padding(top = if (index == 0) 0.dp else 3.dp),
            )
          }
        } else {
          itemsIndexed(
            tree,
            key = { _, root -> root.key },
            contentType = { _, _ -> "root_branch" },
          ) { index, root ->
            SourceBranchGroup(
              node = root,
              expandedKeys = expanded,
              enabledKeys = enabledKeys,
              selection = selection,
              isLastInBranch = true,
              onToggleEnabled = { key -> viewModel.toggleFolderEnabled(key) },
              onToggleExpand = { key ->
                expanded = if (key in expanded) expanded - key else expanded + key
              },
              onSelectBranch = { branchKeys -> selection.selectOrToggle(branchKeys) },
              modifier = Modifier.padding(top = if (index == 0) 0.dp else 8.dp),
            )
          }
        }
      }

      BottomActionScrim(
        modifier =
          Modifier.onSizeChanged { size -> bottomBarHeight = with(density) { size.height.toDp() } }
      ) {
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
            summary =
              if (dirty) "Unapplied changes" else countLabel(onCount, "folder on", "folders on"),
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
    }
  }

  if (showPruneConfirm) {
    DestructiveConfirmDialog(
      title = "Delete saved embeddings?",
      body =
        "Embeddings saved for folders that are turned off will be deleted. Turning those " +
          "folders back on will re-index them from scratch.",
      confirmLabel = "Delete",
      onConfirm = {
        showPruneConfirm = false
        snackbarHostState.currentSnackbarData?.dismiss()
        viewModel.pruneParkedEmbeddings {
          Toast.makeText(context, "Cached embeddings deleted", Toast.LENGTH_SHORT).show()
        }
      },
      onDismiss = { showPruneConfirm = false },
    )
  }
}

@Composable
private fun FolderSearchField(
  query: String,
  onQueryChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val textStyle =
    MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface)
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .height(48.dp)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .padding(start = 16.dp, end = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
      imageVector = Icons.Default.Search,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
      if (query.isEmpty()) {
        Text(
          text = "Search folders",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
      BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = textStyle,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth(),
      )
    }
    if (query.isNotEmpty()) {
      IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(36.dp)) {
        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = "Clear search",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(18.dp),
        )
      }
    }
  }
}

@Composable
private fun SourceApplyBar(
  summary: String,
  dirty: Boolean,
  isApplying: Boolean,
  onApply: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(CARD_SHAPE)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .padding(start = 16.dp, top = 10.dp, end = 10.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    if (dirty) {
      Box(
        modifier = Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape)
      )
    }
    Text(
      text = summary,
      style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
      fontWeight = if (dirty) FontWeight.SemiBold else FontWeight.Normal,
      color =
        if (dirty) MaterialTheme.colorScheme.onSurface
        else MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Button(
      onClick = onApply,
      enabled = dirty && !isApplying,
      shape = CircleShape,
      contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
      colors =
        ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary,
          disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
          disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
        ),
    ) {
      if (isApplying) {
        CircularProgressIndicator(
          modifier = Modifier.size(16.dp),
          strokeWidth = 2.dp,
          color = MaterialTheme.colorScheme.onPrimary,
        )
        Spacer(modifier = Modifier.width(8.dp))
      }
      Text("Apply", fontWeight = FontWeight.SemiBold)
    }
  }
}

@Composable
private fun SourceSelectionBar(
  canTurnOn: Boolean,
  canTurnOff: Boolean,
  onTurnOn: () -> Unit,
  onTurnOff: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    SelectionToolButton(
      label = "Turn on",
      shape = TOOL_START_SHAPE,
      container = MaterialTheme.colorScheme.primary,
      content = MaterialTheme.colorScheme.onPrimary,
      enabled = canTurnOn,
      onClick = onTurnOn,
      modifier = Modifier.weight(1f),
    )
    SelectionToolButton(
      label = "Turn off",
      shape = TOOL_END_SHAPE,
      container = MaterialTheme.colorScheme.surfaceContainerHigh,
      content = MaterialTheme.colorScheme.onSurface,
      enabled = canTurnOff,
      onClick = onTurnOff,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun SelectionToolButton(
  label: String,
  shape: Shape,
  container: Color,
  content: Color,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val bg = if (enabled) container else MaterialTheme.colorScheme.surfaceContainerLow
  val fg = if (enabled) content else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
  Box(
    modifier =
      modifier
        .height(54.dp)
        .pressScale(0.965f)
        .clip(shape)
        .background(bg)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.SemiBold,
      color = fg,
      maxLines = 1,
    )
  }
}

private fun visibleNodes(
  roots: List<FolderTreeNode>,
  expanded: Set<String>,
  query: String,
): List<FolderTreeNode> {
  val needle = query.trim().lowercase(Locale.US)
  val result = mutableListOf<FolderTreeNode>()
  fun visit(node: FolderTreeNode) {
    if (needle.isEmpty()) {
      result += node
      if (node.key in expanded) node.children.forEach(::visit)
    } else {
      if (
        node.name.lowercase(Locale.US).contains(needle) ||
          node.relativePath.lowercase(Locale.US).contains(needle)
      ) {
        result += node
      }
      node.children.forEach(::visit)
    }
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
    here == below -> countLabel(here, "item")
    here == 0 -> "${formatGroupedCount(below)} below"
    else -> "${formatGroupedCount(here)} here · ${formatGroupedCount(below)} below"
  }
}

private fun directItemCount(tile: FolderTile): Int =
  tile.imageCount + tile.videoCount + tile.audioCount + tile.documentCount

@Composable
private fun SourceBranchGroup(
  node: FolderTreeNode,
  expandedKeys: Set<String>,
  enabledKeys: Set<String>,
  selection: SourceSelectionState,
  isLastInBranch: Boolean,
  onToggleEnabled: (String) -> Unit,
  onToggleExpand: (String) -> Unit,
  onSelectBranch: (Collection<String>) -> Unit,
  modifier: Modifier = Modifier,
) {
  val isRoot = node.depth == 0
  val isExpanded = node.hasChildren && node.key in expandedKeys
  val branchKeys = remember(node) { switchableFolderKeysInBranch(node) }
  val branchTransition = updateTransition(targetState = isExpanded, label = "branchExpand")
  val corners =
    branchTransition.animateExpandCorners(
      collapsedTop = if (isRoot) 20.dp else 6.dp,
      expandedTop = if (isRoot) 22.dp else 6.dp,
      collapsedBottom =
        when {
          isRoot -> 20.dp
          isLastInBranch -> 22.dp
          else -> 6.dp
        },
    )

  Column(modifier = modifier.fillMaxWidth()) {
    SourceTreeRow(
      node = node,
      isRoot = isRoot,
      queryActive = false,
      corners = corners,
      expanded = isExpanded,
      included = node.key in enabledKeys,
      selected = selection.isNodeSelected(node, branchKeys),
      selectionActive = selection.isActive,
      branchSelectable = branchKeys.isNotEmpty(),
      onToggleEnabled = { onToggleEnabled(node.key) },
      onExpand = { onToggleExpand(node.key) },
      onSelect = { onSelectBranch(branchKeys) },
    )
    if (node.hasChildren) {
      branchTransition.AnimatedVisibility(
        visible = { it },
        enter = EXPAND_ENTER,
        exit = BRANCH_EXIT,
      ) {
        Column(modifier = Modifier.fillMaxWidth()) {
          node.children.forEachIndexed { idx, child ->
            SourceBranchGroup(
              node = child,
              expandedKeys = expandedKeys,
              enabledKeys = enabledKeys,
              selection = selection,
              isLastInBranch = isLastInBranch && idx == node.children.lastIndex,
              onToggleEnabled = onToggleEnabled,
              onToggleExpand = onToggleExpand,
              onSelectBranch = onSelectBranch,
              modifier = Modifier.padding(top = 3.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SourceTreeRow(
  node: FolderTreeNode,
  isRoot: Boolean,
  queryActive: Boolean,
  corners: AnimatedCorners,
  expanded: Boolean,
  included: Boolean,
  selected: Boolean,
  selectionActive: Boolean,
  branchSelectable: Boolean,
  onToggleEnabled: () -> Unit,
  onExpand: () -> Unit,
  onSelect: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val canExpand = node.hasChildren && !queryActive
  val subIndentDp = if (isRoot) 0 else (node.depth - 1).coerceAtMost(3) * 16
  val isSelected = selected && selectionActive
  val isHighlighted = included || node.enabledBelow > 0
  val scheme = MaterialTheme.colorScheme
  val containerColor = if (isSelected) scheme.primaryContainer else scheme.surfaceContainer
  val titleColor = if (isSelected) scheme.onPrimaryContainer else scheme.onSurface
  val metaColor =
    if (isSelected) scheme.onPrimaryContainer.copy(alpha = 0.78f) else scheme.onSurfaceVariant
  val iconBoxBg =
    when {
      isSelected -> scheme.primary.copy(alpha = 0.22f)
      isHighlighted -> scheme.primaryContainer
      else -> scheme.surfaceContainerHigh
    }
  val iconTint =
    if (isSelected || isHighlighted) scheme.onPrimaryContainer else scheme.onSurfaceVariant
  val tickColor =
    if (isHighlighted) scheme.primary.copy(alpha = 0.52f)
    else scheme.onSurfaceVariant.copy(alpha = 0.28f)

  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .pressScale(0.985f)
        .clipAnimatedCorners(corners)
        .background(containerColor)
        .heightIn(min = if (isRoot) 62.dp else 54.dp)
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
        .padding(start = (12 + subIndentDp).dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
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
    if (!isRoot) {
      CornerTick(color = tickColor, modifier = Modifier.padding(horizontal = 6.dp))
    }
    Box(
      modifier =
        Modifier.size(if (isRoot) 36.dp else 28.dp)
          .clip(if (isRoot) FILE_THUMB_SHAPE else SUB_ICON_BOX_SHAPE)
          .background(iconBoxBg),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = if (expanded && canExpand) Icons.Default.FolderOpen else Icons.Default.Folder,
        contentDescription = null,
        tint = iconTint,
        modifier = Modifier.size(if (isRoot) 19.dp else 15.dp),
      )
    }
    Spacer(modifier = Modifier.width(if (isRoot) 12.dp else 10.dp))
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = node.name,
          style = if (isRoot) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
          fontWeight = if (isRoot) FontWeight.SemiBold else FontWeight.Medium,
          color = titleColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        AnimatedVisibility(
          visible = !queryActive && isRoot && node.hasChildren && !expanded && node.enabledBelow > 0,
          enter = BADGE_ENTER,
          exit = BADGE_EXIT,
        ) {
          Text(
            text = "${node.enabledBelow} on",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = scheme.onPrimaryContainer,
            modifier =
              Modifier.clip(CircleShape)
                .background(scheme.primaryContainer)
                .padding(horizontal = 7.dp, vertical = 2.dp),
          )
        }
      }
      val path = if (queryActive) node.relativePath.takeIf { it.contains('/') } else null
      val subline = if (path != null) "$path · ${compactCounts(node)}" else compactCounts(node)
      Text(
        text = subline,
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = metaColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (canExpand && !selectionActive) {
      ExpandChevron(
        expanded = expanded,
        contentDescription = if (expanded) "Collapse" else "Expand",
        tint = metaColor,
        onClick = onExpand,
      )
    }
    when {
      selectionActive && branchSelectable ->
        Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.size(36.dp))
      !selectionActive && node.canToggle -> {
        Spacer(modifier = Modifier.width(6.dp))
        Switch(checked = included, onCheckedChange = { onToggleEnabled() })
      }
    }
  }
}

@Composable
private fun ExpandChevron(
  expanded: Boolean,
  contentDescription: String,
  tint: Color,
  onClick: (() -> Unit)? = null,
) {
  val rotation =
    animateFloatAsState(
      targetValue = if (expanded) 180f else 0f,
      animationSpec = CHEVRON_SPRING,
      label = "expandChevron",
    )
  val boxModifier =
    if (onClick != null) {
      val interaction = remember { MutableInteractionSource() }
      Modifier.size(34.dp)
        .clip(CircleShape)
        .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    } else {
      Modifier.size(34.dp)
    }
  Box(modifier = boxModifier, contentAlignment = Alignment.Center) {
    Icon(
      imageVector = Icons.Default.ExpandMore,
      contentDescription = contentDescription,
      tint = tint,
      modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation.value },
    )
  }
}

@Composable
private fun CornerTick(color: Color, modifier: Modifier = Modifier) {
  Spacer(
    modifier =
      modifier.size(width = 16.dp, height = 24.dp).drawWithCache {
        val strokePx = 1.6.dp.toPx()
        val radiusPx = 7.dp.toPx()
        val x = strokePx / 2f
        val yEnd = size.height * 0.56f
        val path =
          Path().apply {
            moveTo(x, 0f)
            lineTo(x, (yEnd - radiusPx).coerceAtLeast(0f))
            quadraticTo(x, yEnd, x + radiusPx, yEnd)
            lineTo(size.width, yEnd)
          }
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawBehind { drawPath(path = path, color = color, style = stroke) }
      }
  )
}

@Composable
private fun EnabledSummaryCard(
  enabledKeys: Set<String>,
  tiles: List<FolderTile>,
  showEnabled: Boolean,
  onToggleShown: () -> Unit,
  onTurnOff: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val tileByKey = remember(tiles) { tiles.associateBy { it.key } }
  val totalItems =
    remember(enabledKeys, tileByKey) {
      enabledKeys.sumOf { key -> tileByKey[key]?.let(::directItemCount) ?: 0 }
    }
  val sortedKeys = remember(enabledKeys) { enabledKeys.sorted() }
  val expandTransition = updateTransition(targetState = showEnabled, label = "enabledSummary")
  val headerCorners =
    expandTransition.animateExpandCorners(
      collapsedTop = 20.dp,
      expandedTop = 22.dp,
      collapsedBottom = 20.dp,
    )
  Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .pressScale(0.98f)
          .clipAnimatedCorners(headerCorners)
          .background(MaterialTheme.colorScheme.surfaceContainer)
          .clickable(onClick = onToggleShown)
          .padding(horizontal = 12.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier =
          Modifier.size(34.dp)
            .clip(FILE_THUMB_SHAPE)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Default.Check,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.size(18.dp),
        )
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
          text = countLabel(enabledKeys.size, "folder on", "folders on"),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = countLabel(totalItems, "item"),
          style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      ExpandChevron(
        expanded = showEnabled,
        contentDescription = if (showEnabled) "Hide enabled folders" else "Show enabled folders",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    expandTransition.AnimatedVisibility(
      visible = { it },
      enter = EXPAND_ENTER,
      exit = SUMMARY_EXIT,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        sortedKeys.forEachIndexed { idx, key ->
          val tile = tileByKey[key]
          val relativePath = key.substringAfter(':')
          val name = tile?.name ?: relativePath.substringAfterLast('/').ifBlank { "Loose files" }
          val meta =
            tile?.let { countLabel(directItemCount(it), "item") }
              ?: if (relativePath.isBlank()) "0 items" else "Not found"
          val pos =
            if (idx == sortedKeys.lastIndex) GroupedRowPosition.Last else GroupedRowPosition.Middle
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clip(groupedRowShape(pos))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(start = 16.dp, top = 8.dp, end = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            IconButton(onClick = { onTurnOff(key) }, modifier = Modifier.size(36.dp)) {
              Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Turn off $name",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun AllFilesAccessCard(onOpenSettings: () -> Unit) {
  Column(
    modifier =
      Modifier.fillMaxWidth()
        .clip(CARD_SHAPE)
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(14.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier =
          Modifier.size(42.dp)
            .clip(GATE_ICON_SHAPE)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Default.Folder,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
          modifier = Modifier.size(22.dp),
        )
      }
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
          text = "All files access is off",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "Needed to list and index your folders.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    Button(
      onClick = onOpenSettings,
      shape = CircleShape,
      modifier = Modifier.align(Alignment.End),
    ) {
      Text("Open Settings", fontWeight = FontWeight.SemiBold)
    }
  }
}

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
