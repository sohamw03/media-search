package com.sohamw03.mediasearch.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sohamw03.mediasearch.R

private const val GITHUB_URL = "https://github.com/sohamw03/media-search"
private val ABOUT_ICON_SHAPE = RoundedCornerShape(28.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onDismiss: () -> Unit) {
  val context = LocalContext.current
  val versionName = remember(context) { packageVersionName(context) }
  val scrollState = rememberScrollState()
  val scheme = MaterialTheme.colorScheme

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("About", fontWeight = FontWeight.Bold) },
        navigationIcon = {
          IconButton(onClick = onDismiss) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
          }
        },
      )
    }
  ) { padding ->
    BoxWithConstraints(
      modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
    ) {
      val topPadding = (maxHeight * 0.10f).coerceIn(20.dp, 72.dp)
      Column(
        modifier =
          Modifier.fillMaxSize()
            .minusculeScrollbar(scrollState)
            .verticalScroll(scrollState)
            .padding(start = 24.dp, top = topPadding, end = 24.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Image(
          painter = painterResource(R.drawable.about_icon),
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier = Modifier.size(84.dp).clip(ABOUT_ICON_SHAPE),
        )

        Spacer(modifier = Modifier.height(14.dp))
        Text(
          text = "Media Search",
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          color = scheme.onSurface,
        )
        if (!versionName.isNullOrBlank()) {
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = "v$versionName",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = scheme.primary,
            modifier =
              Modifier.clip(CircleShape)
                .background(scheme.surfaceContainer)
                .padding(horizontal = 12.dp, vertical = 4.dp),
          )
        }

        Spacer(modifier = Modifier.height(14.dp))
        Text(
          text = "Search photos, videos, audio, and documents on this device.",
          style = MaterialTheme.typography.bodyMedium,
          color = scheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.widthIn(max = 260.dp),
        )

        Spacer(modifier = Modifier.height(22.dp))
        Row(
          modifier =
            Modifier.pressScale(0.975f)
              .clip(CircleShape)
              .background(scheme.surfaceContainer)
              .clickable(role = Role.Button) { openExternalUrl(context, GITHUB_URL) }
              .padding(horizontal = 18.dp, vertical = 11.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_github),
            contentDescription = null,
            tint = scheme.onSurface,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "View on GitHub",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurface,
          )
          Icon(
            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
          )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "github.com/sohamw03/media-search",
          style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
          color = scheme.onSurfaceVariant.copy(alpha = 0.78f),
          modifier =
            Modifier.clip(CircleShape)
              .clickable(onClickLabel = "Copy GitHub link") {
                copyTextToClipboard(context, "GitHub repository", GITHUB_URL, "GitHub link copied")
              }
              .padding(horizontal = 10.dp, vertical = 4.dp),
        )
      }
    }
  }
}

@Suppress("DEPRECATION")
private fun packageVersionName(context: Context): String? =
  runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    .getOrNull()
