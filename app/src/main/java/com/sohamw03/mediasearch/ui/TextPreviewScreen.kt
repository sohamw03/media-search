package com.sohamw03.mediasearch.ui

import android.text.format.Formatter
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.documents.DocumentKind
import com.sohamw03.mediasearch.sources.PRIMARY_VOLUME_ID
import com.sohamw03.mediasearch.sources.splitFolderKey

/** One text preview; [text] is already decoded and capped for display. */
data class TextPreviewState(
  val document: DocumentAsset,
  val text: String = "",
  val isLoading: Boolean = true,
  val failed: Boolean = false,
  val truncated: Boolean = false,
)

/**
 * Fullscreen preview for plain-text documents, styled like the media viewer: an immersive black
 * page with chrome that hides while reading and returns on tap. Its chrome mirrors the viewer's
 * (title, folder line, find similar, share, open with, details).
 */
@Composable
fun TextPreviewScreen(
  state: TextPreviewState,
  isIndexed: Boolean,
  onDismiss: () -> Unit,
  onFindSimilar: () -> Unit,
  onOpenWith: () -> Unit,
) {
  val context = LocalContext.current
  val document = state.document
  var chromeVisible by remember { mutableStateOf(true) }
  var showInfo by remember { mutableStateOf(false) }
  val folderPath = remember(document.sourceUri, document.uri) { documentFolderPath(document) }
  // The page is always black (like the media viewer), while the app theme follows the system, so
  // every foreground color here is explicit white instead of a theme color: in the light theme
  // onSurface/onSurfaceVariant are near-black and would disappear.
  Box(
    modifier =
      Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
        // Quick taps toggle the chrome, like the media viewer. This detector never sees a gesture
        // a child already owns: chrome buttons consume their taps, a long-press consumed by text
        // selection cancels the tap, and a scroll consumes its drag before the tap completes. The
        // single tap on plain text still toggles, which is the intended affordance.
        detectTapGestures { chromeVisible = !chromeVisible }
      }
  ) {
    AnimatedContent(
      targetState = state.isLoading to state.failed,
      transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
      label = "textPreviewBody",
    ) { (isLoading, failed) ->
      when {
        isLoading -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White)
          }
        }
        failed -> {
        Box(
          modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "This file is empty or couldn't be read.",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.7f),
          )
        }
      }
      else -> {
        val scrollState = rememberScrollState()
        Column(
          modifier =
            Modifier.fillMaxSize()
              // Keep text clear of the status and navigation bars; the black background still
              // reaches the edges. The constant top inset clears the floating chrome row, so
              // hiding the chrome never reflows the document.
              .systemBarsPadding()
              .minusculeScrollbar(scrollState)
              .verticalScroll(scrollState)
              .padding(start = 20.dp, top = 56.dp, end = 20.dp, bottom = 40.dp),
        ) {
          SelectionContainer {
            Text(
              text = state.text,
              style =
                if (document.kind == DocumentKind.JSON) {
                  MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                } else {
                  MaterialTheme.typography.bodyMedium
                },
              color = Color.White,
            )
          }
          if (state.truncated) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
              text = "… truncated",
              style = MaterialTheme.typography.labelSmall,
              color = Color.White.copy(alpha = 0.6f),
            )
          }
        }
      }
      }
    }

    // Chrome floats over the content like the media viewer's, fading with the same defaults.
    AnimatedVisibility(
      visible = chromeVisible,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.align(Alignment.TopCenter),
    ) {
      TextPreviewChrome(
        document = document,
        folderPath = folderPath,
        onDismiss = onDismiss,
        onFindSimilar = onFindSimilar,
        onShare = { ShareUtils.shareDocument(context, document) },
        onOpenWith = onOpenWith,
        onShowInfo = { showInfo = true },
      )
    }
  }

  if (showInfo) {
    DocumentInfoDialog(
      document = document,
      isIndexed = isIndexed,
      onDismiss = { showInfo = false },
    )
  }
}

/**
 * The viewer's top chrome with the document substitutions: file name, folder line, and the same
 * four trailing actions.
 */
@Composable
private fun TextPreviewChrome(
  document: DocumentAsset,
  folderPath: String,
  onDismiss: () -> Unit,
  onFindSimilar: () -> Unit,
  onShare: () -> Unit,
  onOpenWith: () -> Unit,
  onShowInfo: () -> Unit,
) {
  // The scrim is dark, but the light theme's content color is near-black: the default ripple would
  // be black on black. Force a white interaction color for every chrome button.
  val buttonColors = IconButtonDefaults.iconButtonColors(contentColor = Color.White)
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .background(Color.Black.copy(alpha = 0.45f))
        .statusBarsPadding()
        .padding(horizontal = 6.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    IconButton(onClick = onDismiss, colors = buttonColors) {
      Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
    }
    Column(modifier = Modifier.weight(1f).padding(start = 4.dp, end = 8.dp)) {
      Text(
        text = document.displayName.ifBlank { document.kind.label },
        color = Color.White,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (folderPath.isNotBlank()) {
        StartEllipsisText(
          text = folderPath,
          color = Color.White.copy(alpha = 0.6f),
          style = MaterialTheme.typography.labelSmall,
        )
      }
    }
    IconButton(onClick = onFindSimilar, colors = buttonColors) {
      Icon(Icons.Default.Search, contentDescription = "Find similar", tint = Color.White)
    }
    IconButton(onClick = onShare, colors = buttonColors) {
      Icon(Icons.Default.Share, contentDescription = "Share", tint = Color.White)
    }
    IconButton(onClick = onOpenWith, colors = buttonColors) {
      Icon(
        Icons.AutoMirrored.Filled.OpenInNew,
        contentDescription = "Open with",
        tint = Color.White,
      )
    }
    IconButton(onClick = onShowInfo, colors = buttonColors) {
      Icon(Icons.Default.Info, contentDescription = "Document details", tint = Color.White)
    }
  }
}

/** One-line text that ellipsizes from the start, so the deepest folder stays visible. */
@Composable
private fun StartEllipsisText(
  text: String,
  style: TextStyle,
  color: Color,
  modifier: Modifier = Modifier,
) {
  val measurer = rememberTextMeasurer()
  BoxWithConstraints(modifier) {
    val maxWidth = constraints.maxWidth
    val display =
      remember(text, maxWidth, style) {
        if (maxWidth == Constraints.Infinity) {
          text
        } else {
          val full = measurer.measure(text, style, maxLines = 1, softWrap = false)
          if (full.size.width <= maxWidth) {
            text
          } else {
            var low = 0
            var high = text.length
            while (low < high) {
              val mid = (low + high + 1) / 2
              val candidate = "…" + text.takeLast(mid)
              val width =
                measurer.measure(candidate, style, maxLines = 1, softWrap = false).size.width
              if (width <= maxWidth) low = mid else high = mid - 1
            }
            "…" + text.takeLast(low)
          }
        }
      }
    Text(text = display, style = style, color = color, maxLines = 1, overflow = TextOverflow.Clip)
  }
}

/** File details in the same dialog style as the media viewer's embedding info. */
@Composable
private fun DocumentInfoDialog(
  document: DocumentAsset,
  isIndexed: Boolean,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  Dialog(onDismissRequest = onDismiss) {
    Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 4.dp) {
      Column(modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(20.dp)) {
        Text(
          text = "Document details",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          // Everything in the sheet is selectable, matching the viewer's info dialog.
          SelectionContainer {
            Column {
              DetailRow("Name", document.displayName.ifBlank { document.kind.label })
              DetailRow("Kind", document.subtitle)
              DetailRow(
                "Size",
                if (document.sizeBytes > 0L) {
                  Formatter.formatFileSize(context, document.sizeBytes)
                } else {
                  "Unknown"
                },
              )
              DetailRow(
                "Modified",
                if (document.lastModified > 0L) formatDate(document.lastModified) else "Unknown",
              )
              DetailRow("Path", documentFullPath(document))
              DetailRow("Indexed", if (isIndexed) "Yes" else "Not yet")
            }
          }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
          TextButton(onClick = onDismiss) { Text("Close") }
        }
      }
    }
  }
}

@Composable
private fun DetailRow(label: String, value: String) {
  Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(86.dp),
    )
    Text(text = value, style = MaterialTheme.typography.bodySmall)
  }
}

/**
 * The document's folder relative to its storage volume. Walked documents carry the owning folder
 * key (`<volumeId>:<relativePath>`); the volume is only prefixed on secondary storage so primary
 * paths stay as short as the folder tiles.
 */
private fun documentFolderPath(document: DocumentAsset): String {
  val split = splitFolderKey(document.sourceUri)
  if (split != null) {
    val (volumeId, relative) = split
    return when {
      volumeId == PRIMARY_VOLUME_ID -> relative.ifBlank { "/" }
      relative.isBlank() -> volumeId
      else -> "$volumeId:$relative"
    }
  }
  return document.uri.path?.substringBeforeLast('/', "")?.ifBlank { "/" }.orEmpty()
}

/** The real file path for walked documents; the URI string for content-provider documents. */
private fun documentFullPath(document: DocumentAsset): String =
  document.uri.path?.takeIf { it.isNotBlank() } ?: document.uri.toString()
