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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.data.ModelStore
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.text.NumberFormat
import java.util.Locale

/**
 * Everything about the on-device embedder that powers search: what it is, how it runs, and the
 * one action that removes it. Split out of the drawer so model details and model deletion live in
 * a single, inspectable place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiModelScreen(
  viewModel: MediaSearchViewModel,
  indexedCount: Int,
  onDismiss: () -> Unit,
  onOpenDrawer: () -> Unit,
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
              text = "The embedder behind every search",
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
    }
  ) { padding ->
    Column(
      modifier =
        Modifier.fillMaxSize()
          .padding(padding)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
      ModelHeroCard(status = status, accelerator = accelerator)

      Spacer(modifier = Modifier.height(18.dp))
      SectionLabel("MODEL DETAILS")
      Spacer(modifier = Modifier.height(8.dp))
      Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
      ) {
        // Selectable so the file name or revision can be copied out without retyping.
        SelectionContainer {
          Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            DetailRow("Model", "EmbeddingGemma 2 · 740M")
            DetailRow("File", ModelStore.MODEL_FILE_NAME)
            DetailRow("Source", "HuggingFace · litert-community")
            DetailRow("Revision", ModelStore.HF_COMMIT.take(8))
            DetailRow("Accelerator", accelerator.label)
            DetailRow("Embedding size", "${ModelProvider.EMBEDDING_DIMENSION} dimensions")
            DetailRow("Max input tokens", "${ModelProvider.DEFAULT_MAX_INPUT_SEQUENCE_LENGTH}")
            DetailRow("Vision tokens / image", "${ModelProvider.DEFAULT_VISION_TOKEN_BUDGET}")
            DetailRow("Indexed records", formatCount(indexedCount), showDivider = false)
          }
        }
      }

      Spacer(modifier = Modifier.height(18.dp))
      SectionLabel("STORAGE")
      Spacer(modifier = Modifier.height(8.dp))
      Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp)) {
          Row(verticalAlignment = Alignment.Top) {
            Icon(
              imageVector = Icons.Outlined.DeleteOutline,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onErrorContainer,
              modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Delete model",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
              Text(
                text =
                  "Frees 462 MB on this device. Search stays unavailable until you download it " +
                    "again.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
            }
          }
          Spacer(modifier = Modifier.height(12.dp))
          Button(
            onClick = { showDeleteConfirm = true },
            colors =
              ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
              ),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text("Delete model")
          }
        }
      }
      Spacer(modifier = Modifier.height(8.dp))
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
          Text("Delete")
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
      },
    )
  }
}

@Composable
private fun ModelHeroCard(status: ModelStore.Status, accelerator: Accelerator) {
  Surface(
    shape = RoundedCornerShape(28.dp),
    color = MaterialTheme.colorScheme.primaryContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(20.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f),
          modifier = Modifier.size(56.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.Outlined.Memory,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.size(28.dp),
            )
          }
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "EmbeddingGemma 2",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
          Text(
            text = "740M parameters · LiteRT-LM",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
          )
        }
      }

      Spacer(modifier = Modifier.height(16.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HeroChip(statusLabel(status))
        HeroChip(accelerator.label)
        HeroChip("462 MB")
      }
    }
  }
}

@Composable
private fun HeroChip(label: String) {
  Surface(
    shape = RoundedCornerShape(50),
    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.10f),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onPrimaryContainer,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
    )
  }
}

@Composable
private fun SectionLabel(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = 4.dp),
  )
}

@Composable
private fun DetailRow(label: String, value: String, showDivider: Boolean = true) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
    Spacer(modifier = Modifier.width(16.dp))
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall,
      textAlign = TextAlign.End,
      color = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.weight(1.2f),
    )
  }
  if (showDivider) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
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
