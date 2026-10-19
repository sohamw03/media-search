package com.sohamw03.mediasearch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale

/**
 * Lets the user pick which device folders feed the index. Unchecked folders are hidden from
 * search and indexing; applying the changes prunes their records or queues re-indexing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderManagerScreen(
  viewModel: MediaSearchViewModel,
  onDismiss: () -> Unit,
  onOpenDrawer: () -> Unit,
) {
  val buckets by viewModel.buckets.collectAsState()
  val excludedIds by viewModel.excludedBucketIds.collectAsState()
  val isLoading by viewModel.isLoadingBuckets.collectAsState()
  val isApplying by viewModel.isApplyingFolderChanges.collectAsState()

  var initialExcluded by remember { mutableStateOf<Set<String>?>(null) }
  var sawLoading by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) { viewModel.loadFolders() }
  LaunchedEffect(isLoading) {
    if (isLoading) {
      sawLoading = true
    } else if (sawLoading) {
      initialExcluded = viewModel.excludedBucketIds.value
      sawLoading = false
    }
  }

  val dirty = initialExcluded != null && initialExcluded != excludedIds
  val includedCount = buckets.count { it.id !in excludedIds }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("Media folders", fontWeight = FontWeight.Bold)
            Text(
              text = "Choose what gets indexed",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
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
    },
    bottomBar = {
      Surface(tonalElevation = 3.dp) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text =
              if (dirty) "Unapplied changes" else "$includedCount of ${buckets.size} folders on",
            style = MaterialTheme.typography.bodySmall,
            color =
              if (dirty) MaterialTheme.colorScheme.primary
              else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
          )
          Button(
            onClick = {
              viewModel.applyFolderChanges {
                initialExcluded = viewModel.excludedBucketIds.value
              }
            },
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
    },
  ) { padding ->
    if (isLoading && buckets.isEmpty()) {
      Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
      }
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(vertical = 8.dp),
      ) {
        item {
          Text(
            text =
              "Unchecked folders are left out of search. Applying removes their media from the " +
                "index, and keeping a new folder checked indexes it in the background.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
          )
        }
        if (buckets.isNotEmpty()) {
          item {
            val allSelected = excludedIds.isEmpty()
            val selectAllState =
              when {
                allSelected -> ToggleableState.On
                buckets.all { it.id in excludedIds } -> ToggleableState.Off
                else -> ToggleableState.Indeterminate
              }
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .clickable { viewModel.setAllBucketsExcluded(allSelected) }
                  .padding(horizontal = 12.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              TriStateCheckbox(
                state = selectAllState,
                onClick = { viewModel.setAllBucketsExcluded(allSelected) },
              )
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
          val included = bucket.id !in excludedIds
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clickable { viewModel.toggleBucketExcluded(bucket.id) }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Checkbox(
              checked = included,
              onCheckedChange = { viewModel.toggleBucketExcluded(bucket.id) },
            )
            Icon(
              imageVector = Icons.Default.Folder,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(20.dp),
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
          HorizontalDivider(modifier = Modifier.padding(start = 56.dp))
        }
      }
    }
  }
}

private fun formatCount(value: Int): String = NumberFormat.getInstance(Locale.US).format(value)
