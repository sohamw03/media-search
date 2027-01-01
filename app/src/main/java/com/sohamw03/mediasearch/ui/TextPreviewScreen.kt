package com.sohamw03.mediasearch.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.documents.DocumentKind

data class TextPreviewState(
  val document: DocumentAsset,
  val text: String = "",
  val isLoading: Boolean = true,
  val failed: Boolean = false,
  val truncated: Boolean = false,
)

internal fun DocumentAsset.isTextPreviewable(): Boolean =
  kind == DocumentKind.TEXT || kind == DocumentKind.MARKDOWN || kind == DocumentKind.JSON

@Composable
internal fun TextPreviewPage(
  document: DocumentAsset,
  loadTextPreview: suspend (DocumentAsset) -> TextPreviewState,
  onTap: () -> Unit,
) {
  var state by remember(document.id) { mutableStateOf(TextPreviewState(document = document)) }
  LaunchedEffect(document.id) {
    state = loadTextPreview(document)
  }

  Box(
    modifier =
      Modifier.fillMaxSize().pointerInput(document.id) {
        detectTapGestures { onTap() }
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
  }
}
