package com.sohamw03.mediasearch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.documents.DocumentFormats
import com.sohamw03.mediasearch.documents.DocumentSource
import com.sohamw03.mediasearch.photolibrary.MediaBucket
import java.text.NumberFormat
import java.util.Locale

private const val TAB_FOLDERS = 0
private const val TAB_DOCUMENTS = 1

/** Width of the icon column between a row's checkbox and its text. */
private val SOURCE_ROW_ICON_SIZE = 20.dp

/**
 * Single page for everything that feeds the index: the media folders tab picks which device
 * folders are searched, and the documents tab manages document folder trees and individual files.
 *
 * Both tabs are inclusion lists with the same anatomy - checkbox, icon, name and count, a
 * select-all row, and an Apply bar - so switching between them does not change the interaction.
 * The documents tab additionally adds sources and deletes a single source from its row.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaSourcesScreen(
  viewModel: MediaSearchViewModel,
  onDismiss: () -> Unit,
) {
  var selectedTab by remember { mutableIntStateOf(TAB_FOLDERS) }

  val buckets by viewModel.buckets.collectAsState()
  val excludedIds by viewModel.excludedBucketIds.collectAsState()
  val isLoadingBuckets by viewModel.isLoadingBuckets.collectAsState()
  val isApplyingFolders by viewModel.isApplyingFolderChanges.collectAsState()
  val folderApplyError by viewModel.folderApplyError.collectAsState()
  val documentSources by viewModel.documentSources.collectAsState()
  val excludedDocSources by viewModel.excludedDocumentSourceUris.collectAsState()
  val isApplyingDocSources by viewModel.isApplyingDocumentSourceChanges.collectAsState()
  val docApplyError by viewModel.documentSourceApplyError.collectAsState()

  // The folder baseline lives here rather than in the tab content: switching tabs would dispose
  // the tab and discard both the baseline and the unapplied toggles it tracked.
  var folderBaseline by remember { mutableStateOf<Set<String>?>(null) }
  var sawFolderLoading by remember { mutableStateOf(false) }
  var loadedFolders by remember { mutableStateOf(false) }
  var docBaseline by remember { mutableStateOf<Set<String>?>(null) }
  var loadedDocSources by remember { mutableStateOf(false) }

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
  val includedCount = buckets.count { it.id !in excludedIds }
  val docDirty = docBaseline != null && docBaseline != excludedDocSources
  val includedDocCount = documentSources.count { it.uri !in excludedDocSources }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("Media sources", fontWeight = FontWeight.Bold)
            Text(
              text = "Choose what gets indexed",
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
    bottomBar = {
      if (selectedTab == TAB_FOLDERS) {
        SourceApplyBar(
          summary = if (folderDirty) "Unapplied changes" else "$includedCount of ${buckets.size} folders on",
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
          onClick = { selectedTab = TAB_FOLDERS },
          text = { Text("Media") },
        )
        Tab(
          selected = selectedTab == TAB_DOCUMENTS,
          onClick = { selectedTab = TAB_DOCUMENTS },
          text = { Text("Documents") },
        )
      }
      when (selectedTab) {
        TAB_FOLDERS ->
          FolderSourcesTab(
            viewModel = viewModel,
            buckets = buckets,
            excludedIds = excludedIds,
            isLoading = isLoadingBuckets,
          )
        else ->
          DocumentSourcesTab(
            viewModel = viewModel,
            excludedUris = excludedDocSources,
          )
      }
    }
  }
}

// -----------------------------------------------------------------------------------------------
// Shared apply bar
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

// -----------------------------------------------------------------------------------------------
// Folders tab
// -----------------------------------------------------------------------------------------------

@Composable
private fun FolderSourcesTab(
  viewModel: MediaSearchViewModel,
  buckets: List<MediaBucket>,
  excludedIds: Set<String>,
  isLoading: Boolean,
) {
  if (isLoading && buckets.isEmpty()) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      CircularProgressIndicator()
    }
    return
  }

  val listState = rememberLazyListState()

  LazyColumn(
    state = listState,
    modifier = Modifier.fillMaxSize().minusculeScrollbar(listState),
    contentPadding = PaddingValues(vertical = 8.dp),
  ) {
    item {
      Text(
        text = "Unchecked folders are left out of search and indexing.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
      )
    }
    if (buckets.isNotEmpty()) {
      item {
        val allIncluded = excludedIds.isEmpty()
        val selectAllState =
          when {
            allIncluded -> ToggleableState.On
            buckets.all { it.id in excludedIds } -> ToggleableState.Off
            else -> ToggleableState.Indeterminate
          }
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .clickable { viewModel.setAllBucketsExcluded(allIncluded) }
              .padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TriStateCheckbox(
            state = selectAllState,
            onClick = { viewModel.setAllBucketsExcluded(allIncluded) },
          )
          // Empty icon column, so the label starts where every folder name starts.
          Spacer(modifier = Modifier.width(SOURCE_ROW_ICON_SIZE))
          Spacer(modifier = Modifier.width(10.dp))
          Text(
            text = "Select all",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
          )
        }
        HorizontalDivider(modifier = Modifier.padding(start = 56.dp))
      }
    }
    items(buckets, key = { it.id }) { bucket ->
      FolderRow(
        bucket = bucket,
        included = bucket.id !in excludedIds,
        onToggle = { viewModel.toggleBucketExcluded(bucket.id) },
      )
      HorizontalDivider(modifier = Modifier.padding(start = 56.dp))
    }
  }
}

@Composable
private fun FolderRow(
  bucket: MediaBucket,
  included: Boolean,
  onToggle: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onToggle)
        .padding(horizontal = 12.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Checkbox(checked = included, onCheckedChange = { onToggle() })
    Icon(
      imageVector = Icons.Default.Folder,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(SOURCE_ROW_ICON_SIZE),
    )
    Spacer(modifier = Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = bucket.displayName,
        style = MaterialTheme.typography.bodyMedium,
        color =
          if (included) MaterialTheme.colorScheme.onSurface
          else MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = buildString {
          append("${formatCount(bucket.imageCount)} photos")
          if (bucket.videoCount > 0) append(" · ${formatCount(bucket.videoCount)} videos")
          if (bucket.audioCount > 0) append(" · ${formatCount(bucket.audioCount)} audio")
        },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

// -----------------------------------------------------------------------------------------------
// Documents tab
// -----------------------------------------------------------------------------------------------

@Composable
private fun DocumentSourcesTab(
  viewModel: MediaSearchViewModel,
  excludedUris: Set<String>,
) {
  val sources by viewModel.documentSources.collectAsState()
  val documents by viewModel.allDocuments.collectAsState()
  val isLoading by viewModel.isLoadingDocuments.collectAsState()
  val error by viewModel.documentSourceError.collectAsState()
  var pendingRemoval by remember { mutableStateOf<DocumentSource?>(null) }

  val addFolderLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
      if (uri != null) viewModel.addDocumentFolder(uri)
    }
  val addFilesLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (uris.isNotEmpty()) viewModel.addDocumentFiles(uris)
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

  val listState = rememberLazyListState()

  LazyColumn(
    state = listState,
    modifier = Modifier.fillMaxSize().minusculeScrollbar(listState),
    contentPadding = PaddingValues(vertical = 8.dp),
  ) {
    item {
      Text(
        text =
          "Folder sources are rescanned automatically. Files in Download must be added " +
            "individually.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
      )
    }
    item {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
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
    item {
      Text(
        text =
          "${documents.size} document${if (documents.size == 1) "" else "s"} from " +
            "${sources.size} source${if (sources.size == 1) "" else "s"}",
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
      )
    }
    if (isLoading) {
      item {
        Box(
          modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
        }
      }
    }
    if (error != null) {
      item {
        Surface(
          color = MaterialTheme.colorScheme.errorContainer,
          shape = MaterialTheme.shapes.large,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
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
      item {
        Text(
          text = "No document sources yet. Add a folder or select individual files to get started.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
        )
      }
    }
    if (sources.isNotEmpty()) {
      item {
        val allIncluded = sources.none { it.uri in excludedUris }
        val selectAllState =
          when {
            allIncluded -> ToggleableState.On
            sources.all { it.uri in excludedUris } -> ToggleableState.Off
            else -> ToggleableState.Indeterminate
          }
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .clickable { viewModel.setAllDocumentSourcesExcluded(allIncluded) }
              .padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TriStateCheckbox(
            state = selectAllState,
            onClick = { viewModel.setAllDocumentSourcesExcluded(allIncluded) },
          )
          Spacer(modifier = Modifier.width(SOURCE_ROW_ICON_SIZE))
          Spacer(modifier = Modifier.width(10.dp))
          Text(
            text = "Select all",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
          )
        }
        HorizontalDivider(modifier = Modifier.padding(start = 56.dp))
      }
    }
    items(sources.sortedByDescending { it.isTree }, key = { it.uri }) { source ->
      val included = source.uri !in excludedUris
      DocumentSourceRow(
        source = source,
        documentCount = countsBySource[source.uri] ?: 0,
        included = included,
        onToggle = { viewModel.toggleDocumentSourceExcluded(source.uri) },
        onRemove = { pendingRemoval = source },
      )
      HorizontalDivider(modifier = Modifier.padding(start = 56.dp))
    }
  }

  pendingRemoval?.let { source ->
    AlertDialog(
      onDismissRequest = { pendingRemoval = null },
      title = { Text("Remove document source?") },
      text = {
        Text(
          "\"${source.displayName}\" will no longer be indexed. This does not delete the files " +
            "from your device."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            pendingRemoval = null
            viewModel.removeDocumentSource(source.uri)
          }
        ) {
          Text("Remove")
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingRemoval = null }) { Text("Cancel") }
      },
    )
  }
}

@Composable
private fun DocumentSourceRow(
  source: DocumentSource,
  documentCount: Int,
  included: Boolean,
  onToggle: () -> Unit,
  onRemove: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onToggle)
        .padding(horizontal = 12.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Checkbox(checked = included, onCheckedChange = { onToggle() })
    Icon(
      imageVector = if (source.isTree) Icons.Default.Folder else Icons.Default.Description,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(SOURCE_ROW_ICON_SIZE),
    )
    Spacer(modifier = Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = source.displayName,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color =
          if (included) MaterialTheme.colorScheme.onSurface
          else MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text =
          if (!included) {
            "${if (source.isTree) "Folder" else "File"} · not indexed"
          } else {
            "${if (source.isTree) "Folder" else "File"} · " +
              "$documentCount document${if (documentCount == 1) "" else "s"}"
          },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    IconButton(onClick = onRemove) {
      Icon(Icons.Default.Delete, contentDescription = "Remove source")
    }
  }
}

private fun formatCount(value: Int): String = NumberFormat.getInstance(Locale.US).format(value)
