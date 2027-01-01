package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.paftacad.pdfviewer.PdfTileEngine
import com.paftacad.pdfviewer.PdfViewerTelemetry
import com.paftacad.pdfviewer.PdfViewportController
import com.paftacad.pdfviewer.TiledPdfViewer

@Composable
fun PdfViewerScreen(
  uri: Uri,
  displayName: String,
  darkTheme: Boolean,
  engineFactory: (Uri) -> Result<PdfTileEngine>,
  onDisposeEngine: () -> Unit,
  onBack: () -> Unit,
) {
  BackHandler(onBack = onBack)
  val colors = MaterialTheme.colorScheme

  val engineResult = remember(uri) { engineFactory(uri) }
  val engine = engineResult.getOrNull()
  val errorText = engineResult.exceptionOrNull()?.localizedMessage

  DisposableEffect(uri) {
    onDispose {
      onDisposeEngine()
    }
  }

  var currentPage by remember(uri) { mutableIntStateOf(0) }
  var showTileGrid by remember { mutableStateOf(false) }
  var showMemoryHud by remember { mutableStateOf(true) }
  var showPagePicker by remember { mutableStateOf(false) }
  var telemetry by remember { mutableStateOf<PdfViewerTelemetry?>(null) }
  val controller = remember { PdfViewportController() }

  Box(modifier = Modifier.fillMaxSize()) {
    if (engine != null && engine.pageCount > 0) {
      TiledPdfViewer(
        engine = engine,
        pageIndex = currentPage.coerceIn(0, engine.pageCount - 1),
        showTileGrid = showTileGrid,
        darkBackdrop = darkTheme,
        controller = controller,
        onTelemetry = { telemetry = it },
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Surface(
        modifier = Modifier
          .align(Alignment.Center)
          .padding(24.dp),
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainer,
      ) {
        Text(
          text = errorText ?: "Bu PDF dosyası boş veya bozuk görünüyor.",
          style = MaterialTheme.typography.bodyLarge,
          modifier = Modifier.padding(20.dp),
        )
      }
    }

    // Top Floating Bar
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .align(Alignment.TopCenter)
        .windowInsetsPadding(WindowInsets.statusBars)
        .padding(horizontal = 12.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surface.copy(alpha = 0.90f),
        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.65f)),
        tonalElevation = 6.dp,
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(onClick = onBack, modifier = Modifier.testTag("pdf_back_button")) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Geri")
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = displayName,
              style = MaterialTheme.typography.titleMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            val totalPages = engine?.pageCount ?: 0
            val zoomLabel = telemetry?.let { "${"%.1f".format(it.zoomScale)}x" } ?: "1.0x"
            Text(
              text = "Sayfa ${currentPage + 1}/$totalPages  •  Zoom $zoomLabel  •  Tile PdfRenderer",
              style = MaterialTheme.typography.labelSmall,
              color = colors.onSurfaceVariant,
            )
          }
          IconButton(
            onClick = { showTileGrid = !showTileGrid },
            modifier = Modifier.testTag("pdf_tile_grid_toggle"),
          ) {
            Icon(
              imageVector = if (showTileGrid) Icons.Rounded.GridView else Icons.Outlined.GridView,
              contentDescription = "Tile sınırlarını göster",
              tint = if (showTileGrid) colors.primary else colors.onSurfaceVariant,
            )
          }
          IconButton(
            onClick = { showMemoryHud = !showMemoryHud },
            modifier = Modifier.testTag("pdf_memory_hud_toggle"),
          ) {
            Icon(
              imageVector = if (showMemoryHud) Icons.Rounded.Memory else Icons.Outlined.Memory,
              contentDescription = "Bellek göstergesi",
              tint = if (showMemoryHud) colors.tertiary else colors.onSurfaceVariant,
            )
          }
        }
      }

      AnimatedVisibility(visible = showMemoryHud && telemetry != null) {
        telemetry?.let { info ->
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = colors.surface.copy(alpha = 0.86f),
            border = BorderStroke(1.dp, colors.outlineVariant),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              PdfStat("PİRAMİT", "${info.pyramidLevel}x", colors.primary)
              PdfStat("TILE", "${info.visibleTileCount}/${info.cacheStats.cachedTiles}", colors.onSurface)
              PdfStat(
                "LRU",
                "${"%.1f".format(info.cacheStats.usedMb)}/${"%.0f".format(info.cacheStats.maxMb)}MB",
                colors.tertiary,
              )
              PdfStat("FORMAT", info.cacheStats.bitmapConfigName, colors.secondary)
            }
          }
        }
      }
    }

    // Bottom Floating Page Controls
    if (engine != null && engine.pageCount > 0) {
      Surface(
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .windowInsetsPadding(WindowInsets.navigationBars)
          .padding(horizontal = 16.dp, vertical = 12.dp),
        shape = RoundedCornerShape(22.dp),
        color = colors.surface.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.7f)),
        tonalElevation = 8.dp,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          IconButton(
            onClick = { if (currentPage > 0) currentPage-- },
            enabled = currentPage > 0,
            modifier = Modifier.testTag("pdf_prev_page_button"),
          ) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "Önceki pafta")
          }
          Surface(
            onClick = { showPagePicker = true },
            shape = RoundedCornerShape(12.dp),
            color = colors.primaryContainer.copy(alpha = 0.75f),
            modifier = Modifier.testTag("pdf_page_indicator_button"),
          ) {
            Text(
              text = "Pafta ${currentPage + 1} / ${engine.pageCount}",
              style = MaterialTheme.typography.labelLarge,
              color = colors.onPrimaryContainer,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
          }
          IconButton(
            onClick = { if (currentPage < engine.pageCount - 1) currentPage++ },
            enabled = currentPage < engine.pageCount - 1,
            modifier = Modifier.testTag("pdf_next_page_button"),
          ) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Sonraki pafta")
          }
          IconButton(
            onClick = { controller.fitToScreen() },
            modifier = Modifier.testTag("pdf_fit_button"),
          ) {
            Icon(Icons.Rounded.FitScreen, contentDescription = "Ekrana sığdır")
          }
        }
      }

      if (showPagePicker) {
        PdfPagePickerSheet(
          pageCount = engine.pageCount,
          currentPage = currentPage,
          onSelect = { idx ->
            currentPage = idx
            showPagePicker = false
          },
          onDismiss = { showPagePicker = false },
        )
      }
    }
  }
}

@Composable
private fun PdfStat(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.Bold)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfPagePickerSheet(
  pageCount: Int,
  currentPage: Int,
  onSelect: (Int) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val colors = MaterialTheme.colorScheme
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = colors.surface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 380.dp)
        .padding(horizontal = 20.dp)
        .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
      Text("Pafta Seç ($pageCount Sayfa)", style = MaterialTheme.typography.titleLarge)
      Spacer(Modifier.height(12.dp))
      LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 84.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        items((0 until pageCount).toList()) { idx ->
          val selected = idx == currentPage
          Surface(
            onClick = { onSelect(idx) },
            shape = RoundedCornerShape(14.dp),
            color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
            border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant),
          ) {
            Box(
              modifier = Modifier.padding(vertical = 14.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = "Pafta ${idx + 1}",
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) colors.onPrimaryContainer else colors.onSurface,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              )
            }
          }
        }
      }
      Spacer(Modifier.height(16.dp))
    }
  }
}
