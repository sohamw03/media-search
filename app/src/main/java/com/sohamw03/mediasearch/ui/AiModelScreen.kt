package com.sohamw03.mediasearch.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Commit
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.R
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.data.ModelStore
import com.sohamw03.mediasearch.retrieval.ModelProvider

private val HERO_SHAPE = RoundedCornerShape(22.dp)
private val ICON_BOX_SHAPE = RoundedCornerShape(12.dp)
private val DELETE_BAR_SHAPE = RoundedCornerShape(20.dp)
private val STAT_TL_SHAPE = RoundedCornerShape(22.dp, 6.dp, 6.dp, 6.dp)
private val STAT_TR_SHAPE = RoundedCornerShape(6.dp, 22.dp, 6.dp, 6.dp)
private val STAT_BL_SHAPE = RoundedCornerShape(6.dp, 6.dp, 6.dp, 22.dp)
private val STAT_BR_SHAPE = RoundedCornerShape(6.dp, 6.dp, 22.dp, 6.dp)

private val HF_DARK_WASH_BRUSH =
  Brush.verticalGradient(
    0f to Color(0x2EFFA800),
    0.46f to Color(0x12FFA800),
    0.86f to Color.Transparent,
    1f to Color.Transparent,
  )
private val HF_LIGHT_WASH_BRUSH =
  Brush.verticalGradient(
    0f to Color(0x3DFFC107),
    0.46f to Color(0x1AFFC107),
    0.86f to Color.Transparent,
    1f to Color.Transparent,
  )
private val HF_DARK_BG = Color(0x7A120E07)
private val HF_DARK_FG = Color(0xFFF5D06A)
private val HF_LIGHT_BG = Color(0x146E4B00)
private val HF_LIGHT_FG = Color(0xFF6E4B00)
private val STATUS_READY_DARK = Color(0xFF8CE0A9)
private val STATUS_READY_LIGHT = Color(0xFF1B7F4B)
private val MODEL_SIZE_MB = ModelStore.MODEL_TOTAL_BYTES / (1024L * 1024L)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiModelScreen(
  viewModel: MediaSearchViewModel,
  indexedCount: Int,
  onDismiss: () -> Unit,
) {
  val status by viewModel.modelStatus.collectAsState()
  val accelerator = viewModel.defaultAccelerator
  val context = LocalContext.current
  val danger = dangerColors()
  var showDeleteConfirm by remember { mutableStateOf(false) }
  var isDeleting by remember { mutableStateOf(false) }

  LaunchedEffect(status) {
    if (status !is ModelStore.Status.Ready) isDeleting = false
  }

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("AI Model", fontWeight = FontWeight.Bold) },
        navigationIcon = {
          IconButton(onClick = onDismiss) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
          }
        },
      )
    }
  ) { padding ->
    Box(modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
      val scrollState = rememberScrollState()
      Column(
        modifier =
          Modifier.fillMaxSize()
            .minusculeScrollbar(scrollState)
            .verticalScroll(scrollState)
            .padding(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        ModelHero(status = status)
        StatsGrid(indexedCount = indexedCount)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
          RuntimeRow(accelerator = accelerator)
          HuggingFaceFileCard(
            onCopyLink = {
              copyTextToClipboard(
                context,
                "Hugging Face repo",
                ModelStore.HF_REPO_URL,
                "Hugging Face link copied",
              )
            },
            onCopyRevision = {
              copyTextToClipboard(context, "Model revision", ModelStore.HF_COMMIT, "Revision copied")
            },
            onOpenRepo = { openExternalUrl(context, ModelStore.HF_REPO_URL) },
          )
        }
      }

      BottomActionScrim {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .height(54.dp)
              .alpha(if (isDeleting) 0.72f else 1f)
              .then(if (isDeleting) Modifier else Modifier.pressScale(0.975f))
              .clip(DELETE_BAR_SHAPE)
              .background(danger.container)
              .clickable(enabled = !isDeleting, role = Role.Button) { showDeleteConfirm = true },
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
          if (isDeleting) {
            CircularProgressIndicator(
              color = danger.content,
              strokeWidth = 2.dp,
              modifier = Modifier.size(18.dp),
            )
          } else {
            Icon(
              imageVector = Icons.Outlined.DeleteOutline,
              contentDescription = null,
              tint = danger.content,
              modifier = Modifier.size(19.dp),
            )
          }
          Text(
            text = if (isDeleting) "Deleting model…" else "Delete model · $MODEL_SIZE_MB MB",
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = danger.content,
          )
        }
      }
    }
  }

  if (showDeleteConfirm) {
    DestructiveConfirmDialog(
      title = "Delete the model?",
      body = "Search will be unavailable until you download it again ($MODEL_SIZE_MB MB).",
      confirmLabel = "Delete",
      onConfirm = {
        showDeleteConfirm = false
        isDeleting = true
        viewModel.deleteModel()
      },
      onDismiss = { showDeleteConfirm = false },
    )
  }
}

@Composable
private fun ModelHero(status: ModelStore.Status) {
  val scheme = MaterialTheme.colorScheme
  val onContainer = scheme.onPrimaryContainer
  val dark = isDarkSurface()
  val isReady = status is ModelStore.Status.Ready
  val badgeBg = if (dark) scheme.scrim.copy(alpha = 0.42f) else onContainer.copy(alpha = 0.08f)
  val dotColor =
    if (isReady) {
      if (dark) STATUS_READY_DARK else STATUS_READY_LIGHT
    } else {
      onContainer.copy(alpha = 0.65f)
    }

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(HERO_SHAPE)
        .background(scheme.primaryContainer)
        .padding(16.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier.size(40.dp).clip(ICON_BOX_SHAPE).background(badgeBg),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Default.Memory,
        contentDescription = null,
        tint = onContainer,
        modifier = Modifier.size(22.dp),
      )
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = "EmbeddingGemma 2",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = onContainer,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = "740M · LiteRT-LM",
        style = MaterialTheme.typography.bodySmall,
        color = onContainer.copy(alpha = 0.8f),
      )
    }
    Row(
      modifier =
        Modifier.clip(CircleShape).background(badgeBg).padding(horizontal = 10.dp, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Box(modifier = Modifier.size(7.dp).background(dotColor, CircleShape))
      Text(
        text = if (isReady) "Ready" else "Not ready",
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = onContainer,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun StatsGrid(indexedCount: Int) {
  Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
      StatTile("${ModelProvider.EMBEDDING_DIMENSION}", "dimensions", STAT_TL_SHAPE, Modifier.weight(1f))
      StatTile("${ModelProvider.DEFAULT_MAX_INPUT_SEQUENCE_LENGTH}", "max tokens", STAT_TR_SHAPE, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
      StatTile("${ModelProvider.DEFAULT_VISION_TOKEN_BUDGET}", "vision tokens", STAT_BL_SHAPE, Modifier.weight(1f))
      StatTile(formatGroupedCount(indexedCount), "items indexed", STAT_BR_SHAPE, Modifier.weight(1f))
    }
  }
}

@Composable
private fun StatTile(
  value: String,
  caption: String,
  shape: Shape,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier =
      modifier
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerLow)
        .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = value,
      style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
      fontWeight = FontWeight.Bold,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
    )
    Text(
      text = caption,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
    )
  }
}

@Composable
private fun RuntimeRow(accelerator: Accelerator) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(groupedRowShape(GroupedRowPosition.First))
        .background(scheme.surfaceContainer)
        .padding(14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier.size(34.dp).clip(ICON_BOX_SHAPE).background(scheme.primaryContainer),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Default.Bolt,
        contentDescription = null,
        tint = scheme.onPrimaryContainer,
        modifier = Modifier.size(18.dp),
      )
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
      Text(
        text = "Running on ${accelerator.label}",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = scheme.onSurface,
      )
      Text(
        text = "Computed on this device only.",
        style = MaterialTheme.typography.bodySmall,
        color = scheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun HuggingFaceFileCard(
  onCopyLink: () -> Unit,
  onCopyRevision: () -> Unit,
  onOpenRepo: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val dark = isDarkSurface()
  val washBrush = if (dark) HF_DARK_WASH_BRUSH else HF_LIGHT_WASH_BRUSH
  val hfBg = if (dark) HF_DARK_BG else HF_LIGHT_BG
  val hfFg = if (dark) HF_DARK_FG else HF_LIGHT_FG
  val repoLabel =
    remember(scheme.onSurface, scheme.onSurfaceVariant) {
      buildAnnotatedString {
        withStyle(SpanStyle(color = scheme.onSurfaceVariant)) {
          append("${ModelStore.HF_REPO_ORG} /\n")
        }
        withStyle(SpanStyle(color = scheme.onSurface, fontWeight = FontWeight.SemiBold)) {
          append(ModelStore.HF_REPO_NAME)
        }
      }
    }

  Column(
    modifier =
      Modifier.fillMaxWidth()
        .clip(groupedRowShape(GroupedRowPosition.Last))
        .background(scheme.surfaceContainer)
        .background(washBrush)
        .clickable(onClick = onCopyLink)
        .padding(start = 14.dp, top = 8.dp, end = 2.dp, bottom = 4.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        modifier = Modifier.size(38.dp).clip(ICON_BOX_SHAPE).background(hfBg),
        contentAlignment = Alignment.Center,
      ) {
        Image(
          painter = painterResource(R.drawable.ic_huggingface),
          contentDescription = null,
          modifier = Modifier.size(26.dp),
        )
      }
      Text(
        text = repoLabel,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      BigRippleIconButton(
        icon = Icons.Default.ContentCopy,
        contentDescription = "Copy Hugging Face link",
        tint = hfFg,
        onClick = onCopyLink,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier =
          Modifier.clip(CircleShape)
            .background(scheme.surfaceContainerLow)
            .clickable(onClick = onCopyRevision)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Commit,
          contentDescription = null,
          tint = scheme.onSurfaceVariant,
          modifier = Modifier.size(13.dp),
        )
        Text(
          text = ModelStore.HF_COMMIT.take(8),
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
          color = scheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
      BigRippleIconButton(
        icon = Icons.AutoMirrored.Filled.OpenInNew,
        contentDescription = "Open Hugging Face repo",
        tint = scheme.onSurfaceVariant,
        onClick = onOpenRepo,
      )
    }
  }
}

@Composable
private fun BigRippleIconButton(
  icon: ImageVector,
  contentDescription: String,
  tint: Color,
  onClick: () -> Unit,
) {
  Box(
    modifier =
      Modifier.size(48.dp)
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = ripple(bounded = false, radius = 34.dp, color = tint),
          role = Role.Button,
          onClick = onClick,
        ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = tint,
      modifier = Modifier.size(18.dp),
    )
  }
}
