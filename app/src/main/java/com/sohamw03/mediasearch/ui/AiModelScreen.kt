package com.sohamw03.mediasearch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.data.ModelStore
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.text.NumberFormat
import java.util.Locale

/**
 * A small dashboard for the embedder behind search: its identity, the numbers that describe it,
 * how it runs, and the one destructive action. Kept visually calm so the details are easy to scan.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiModelScreen(
  viewModel: MediaSearchViewModel,
  indexedCount: Int,
  onDismiss: () -> Unit,
) {
  val status by viewModel.modelStatus.collectAsState()
  val accelerator = viewModel.defaultAccelerator
  var showDeleteConfirm by remember { mutableStateOf(false) }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text("AI Model", fontWeight = FontWeight.Bold)
            Text(
              text = "On-device search engine",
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
    val scrollState = rememberScrollState()

    Column(
      modifier =
        Modifier.fillMaxSize()
          .padding(padding)
          .minusculeScrollbar(scrollState)
          .verticalScroll(scrollState)
          .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
      ModelHero(status = status)

      Spacer(modifier = Modifier.height(16.dp))
      StatsGrid(indexedCount = indexedCount)

      Spacer(modifier = Modifier.height(16.dp))
      RuntimeCard(accelerator = accelerator)

      Spacer(modifier = Modifier.height(16.dp))
      ModelFileCard()

      Spacer(modifier = Modifier.height(24.dp))
      TextButton(
        onClick = { showDeleteConfirm = true },
        modifier = Modifier.align(Alignment.End),
        colors =
          ButtonDefaults.textButtonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f),
            contentColor = MaterialTheme.colorScheme.error,
          ),
      ) {
        Icon(
          imageVector = Icons.Outlined.DeleteOutline,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.error,
          modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text("Delete model", color = MaterialTheme.colorScheme.error)
      }
      Spacer(modifier = Modifier.height(16.dp))
    }
  }

  if (showDeleteConfirm) {
    AlertDialog(
      onDismissRequest = { showDeleteConfirm = false },
      title = { Text("Delete the model?") },
      text = { Text("Search will be unavailable until you download it again (462 MB).") },
      confirmButton = {
        TextButton(
          onClick = {
            showDeleteConfirm = false
            viewModel.deleteModel()
          }
        ) {
          Text("Delete", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } },
    )
  }
}

@Composable
private fun ModelHero(status: ModelStore.Status) {
  Surface(
    shape = RoundedCornerShape(32.dp),
    color = MaterialTheme.colorScheme.primaryContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(22.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f),
          modifier = Modifier.size(64.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.Default.Memory,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.size(32.dp),
            )
          }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "EmbeddingGemma 2",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
          Text(
            text = "740M parameters · LiteRT-LM",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
          )
        }
      }
      Spacer(modifier = Modifier.height(18.dp))
      Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = statusLabel(status),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
        }
      }
    }
  }
}

@Composable
private fun StatsGrid(indexedCount: Int) {
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      StatTile(
        value = "${ModelProvider.EMBEDDING_DIMENSION}",
        caption = "dimensions",
        modifier = Modifier.weight(1f),
      )
      StatTile(
        value = "${ModelProvider.DEFAULT_MAX_INPUT_SEQUENCE_LENGTH}",
        caption = "max tokens",
        modifier = Modifier.weight(1f),
      )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      StatTile(
        value = "${ModelProvider.DEFAULT_VISION_TOKEN_BUDGET}",
        caption = "vision tokens",
        modifier = Modifier.weight(1f),
      )
      StatTile(
        value = formatCount(indexedCount),
        caption = "items indexed",
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun StatTile(value: String, caption: String, modifier: Modifier = Modifier) {
  Surface(
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = modifier,
  ) {
    Column(modifier = Modifier.padding(16.dp)) {
      Text(
        text = value,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
      )
      Text(
        text = caption,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun RuntimeCard(accelerator: Accelerator) {
  Surface(
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
      Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.size(44.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            imageVector = Icons.Default.Memory,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(22.dp),
          )
        }
      }
      Spacer(modifier = Modifier.width(14.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "Running on ${accelerator.label}",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = "Embeddings are computed on this device. Nothing is sent anywhere.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun ModelFileCard() {
  Surface(
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    modifier = Modifier.fillMaxWidth(),
  ) {
    // Selectable so the file name or revision can be copied out without retyping.
    SelectionContainer {
      Column(modifier = Modifier.padding(18.dp)) {
        Text(
          text = "Model file",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = ModelStore.MODEL_FILE_NAME,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
          text = "Source",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = "HuggingFace · litert-community", style = MaterialTheme.typography.bodySmall)
        Spacer(modifier = Modifier.height(14.dp))
        Text(
          text = "Revision",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = ModelStore.HF_COMMIT.take(8), style = MaterialTheme.typography.bodySmall)
      }
    }
  }
}

private fun statusLabel(status: ModelStore.Status): String =
  when (status) {
    is ModelStore.Status.Ready -> "Ready"
    is ModelStore.Status.Missing -> "Not downloaded"
    is ModelStore.Status.Partial -> "Paused"
    is ModelStore.Status.Downloading -> "Downloading"
    is ModelStore.Status.Error -> "Download failed"
  }

private fun formatCount(value: Int): String = NumberFormat.getInstance(Locale.US).format(value)
