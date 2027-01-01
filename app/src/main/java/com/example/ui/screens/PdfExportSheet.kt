package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.ExportUiState
import com.example.ui.components.formatBytes
import com.paftacad.cadcore.CadDocument
import com.paftacad.pdfexporter.PdfColorMode
import com.paftacad.pdfexporter.PdfExportConfig
import com.paftacad.pdfexporter.PdfExportMode
import com.paftacad.pdfexporter.PdfPaperSize
import com.paftacad.pdfexporter.PdfSheetPlanner
import com.paftacad.pdfexporter.SheetSlice
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfExportSheet(
  document: CadDocument,
  visibleLayers: Set<String>,
  exportState: ExportUiState,
  onExportImmediate: (PdfExportConfig) -> Unit,
  onExportSaf: (PdfExportConfig) -> Unit,
  onOpenExportedPdf: (Uri, String) -> Unit,
  onShareExportedPdf: (Uri, String) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val colors = MaterialTheme.colorScheme

  var config by remember {
    mutableStateOf(
      PdfExportConfig(
        mode = PdfExportMode.TILED_SHEETS,
        paperSize = PdfPaperSize.A3,
        colorMode = PdfColorMode.ORIGINAL_LIGHT,
        overlapPercent = 8,
        exportVisibleLayersOnly = true,
      ),
    )
  }

  val plannedSlices = remember(document, config) {
    PdfSheetPlanner.planSheets(document, config)
  }
  val approxScale = plannedSlices.firstOrNull()?.approximateScaleDenom ?: 50

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = colors.surface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp)
        .windowInsetsPadding(WindowInsets.navigationBars),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Rounded.PictureAsPdf,
          contentDescription = null,
          tint = colors.secondary,
          modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = "Vektörel PDF'e Aktar",
          style = MaterialTheme.typography.titleLarge,
        )
      }

      Text(
        text = "Raster ekran görüntüsü yerine doğrudan vektör çizgiler, yaylar ve yazılar PdfDocument akışına aktarılır.",
        style = MaterialTheme.typography.bodyMedium,
        color = colors.onSurfaceVariant,
      )

      // Live Miniature Sheet Strip Preview
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
      ) {
        Column(modifier = Modifier.padding(12.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "${plannedSlices.size} Pafta  •  Ölçek ≈ 1:$approxScale",
              style = MaterialTheme.typography.labelMedium,
              color = colors.primary,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = "${"%.1f".format(document.metadata.widthMeters)}m × ${"%.1f".format(document.metadata.heightMeters)}m",
              style = MaterialTheme.typography.labelSmall,
              color = colors.onSurfaceVariant,
            )
          }
          Spacer(Modifier.height(10.dp))
          StripSlicePreview(
            document = document,
            slices = plannedSlices,
            modifier = Modifier
              .fillMaxWidth()
              .height(64.dp),
          )
        }
      }

      // Export Mode Selector
      Text("Aktarım Modu", style = MaterialTheme.typography.titleSmall)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        PdfExportMode.entries.forEach { mode ->
          val selected = config.mode == mode
          Surface(
            onClick = { config = config.copy(mode = mode) },
            shape = RoundedCornerShape(14.dp),
            color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
            border = BorderStroke(
              width = 1.dp,
              color = if (selected) colors.primary else colors.outlineVariant,
            ),
            modifier = Modifier
              .weight(1f)
              .testTag("export_mode_${mode.name.lowercase()}"),
          ) {
            Column(modifier = Modifier.padding(12.dp)) {
              Text(
                text = if (mode == PdfExportMode.SINGLE_STRIP) "Tek Parça" else "Pafta Pafta",
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) colors.onPrimaryContainer else colors.onSurface,
                fontWeight = FontWeight.Bold,
              )
              Spacer(Modifier.height(2.dp))
              Text(
                text = if (mode == PdfExportMode.SINGLE_STRIP) "Kesintisiz vektör şerit" else "Bindirmeli bölünmüş",
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) colors.onPrimaryContainer.copy(alpha = 0.85f) else colors.onSurfaceVariant,
              )
            }
          }
        }
      }

      // Paper Size
      Text("Sayfa / Pafta Boyutu", style = MaterialTheme.typography.titleSmall)
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val papers = if (config.mode == PdfExportMode.SINGLE_STRIP) {
          PdfPaperSize.entries
        } else {
          PdfPaperSize.entries.filter { it != PdfPaperSize.CUSTOM_STRIP }
        }
        items(papers) { size ->
          FilterChip(
            selected = config.paperSize == size,
            onClick = { config = config.copy(paperSize = size) },
            label = { Text(size.label, style = MaterialTheme.typography.labelMedium) },
          )
        }
      }

      // Overlap Slider for Split Mode
      if (config.mode == PdfExportMode.TILED_SHEETS && plannedSlices.size > 1) {
        Column {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text("Ek Yeri Bindirme Payı (Overlap)", style = MaterialTheme.typography.titleSmall)
            Text(
              text = "%${config.overlapPercent}",
              style = MaterialTheme.typography.labelMedium,
              color = colors.secondary,
              fontWeight = FontWeight.Bold,
            )
          }
          Slider(
            value = config.overlapPercent.toFloat(),
            onValueChange = { config = config.copy(overlapPercent = it.roundToInt()) },
            valueRange = 0f..20f,
            steps = 3,
          )
        }
      }

      // Color Mode
      Text("Çıktı Rengi", style = MaterialTheme.typography.titleSmall)
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(PdfColorMode.entries) { mode ->
          FilterChip(
            selected = config.colorMode == mode,
            onClick = { config = config.copy(colorMode = mode) },
            label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
          )
        }
      }

      // Visible layers only switch
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Yalnızca Görünür Katmanlar", style = MaterialTheme.typography.titleSmall)
          Text(
            text = "${visibleLayers.size}/${document.layers.size} aktif katman aktarılacak",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
          )
        }
        Switch(
          checked = config.exportVisibleLayersOnly,
          onCheckedChange = { config = config.copy(exportVisibleLayersOnly = it) },
        )
      }

      // Progress / Success / Error states
      if (exportState.isExporting) {
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = colors.primaryContainer.copy(alpha = 0.5f),
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Text(
              text = exportState.progress?.statusText ?: "Vektörel PDF hazırlanıyor…",
              style = MaterialTheme.typography.bodyMedium,
              color = colors.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          }
        }
      }

      exportState.errorMessage?.let { err ->
        Text(text = err, style = MaterialTheme.typography.bodyMedium, color = colors.error)
      }

      val result = exportState.lastResult
      val exportedUri = exportState.lastExportedUri
      val exportedName = exportState.lastExportedName
      if (result != null && exportedUri != null && exportedName != null) {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = colors.tertiaryContainer.copy(alpha = 0.65f),
          border = BorderStroke(1.dp, colors.tertiary.copy(alpha = 0.5f)),
        ) {
          Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = colors.tertiary)
              Spacer(Modifier.width(8.dp))
              Text(
                text = "Vektörel PDF Hazır!",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onTertiaryContainer,
                fontWeight = FontWeight.Bold,
              )
            }
            Text(
              text = "${result.pageCount} sayfa • ${result.totalEntitiesExported} vektör nesne • ${result.approximateScaleLabel} • ${formatBytes(result.bytesWritten)} • ${result.durationMs} ms",
              style = MaterialTheme.typography.labelMedium,
              color = colors.onTertiaryContainer,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                onClick = { onOpenExportedPdf(exportedUri, exportedName) },
                modifier = Modifier.weight(1f).testTag("open_exported_pdf_button"),
                colors = ButtonDefaults.buttonColors(containerColor = colors.tertiary, contentColor = colors.onTertiary),
              ) {
                Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Önizle")
              }
              OutlinedButton(
                onClick = { onShareExportedPdf(exportedUri, exportedName) },
                modifier = Modifier.weight(1f),
              ) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Paylaş")
              }
            }
          }
        }
      } else {
        // Export Triggers
        Button(
          onClick = { onExportImmediate(config) },
          enabled = !exportState.isExporting,
          modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .testTag("export_preview_pdf_button"),
          shape = RoundedCornerShape(14.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = colors.secondary,
            contentColor = colors.onSecondary,
          ),
        ) {
          Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(19.dp))
          Spacer(Modifier.width(8.dp))
          Text("Oluştur ve Tile Görüntüleyicide Aç", fontWeight = FontWeight.Bold)
        }

        OutlinedButton(
          onClick = { onExportSaf(config) },
          enabled = !exportState.isExporting,
          modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("export_saf_pdf_button"),
          shape = RoundedCornerShape(14.dp),
        ) {
          Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text("Cihaza Kaydet (SAF)")
        }
      }

      Spacer(Modifier.height(14.dp))
    }
  }
}

@Composable
private fun StripSlicePreview(
  document: CadDocument,
  slices: List<SheetSlice>,
  modifier: Modifier = Modifier,
) {
  val primary = MaterialTheme.colorScheme.primary
  val secondary = MaterialTheme.colorScheme.secondary
  val outline = MaterialTheme.colorScheme.outline

  Canvas(modifier = modifier) {
    val totalMinX = document.bounds.minX
    val totalWidth = document.bounds.width.coerceAtLeast(1.0)
    val barTop = size.height * 0.2f
    val barH = size.height * 0.6f

    // Base strip bar representing the full 20m drawing
    drawRect(
      color = primary.copy(alpha = 0.14f),
      topLeft = Offset(4f, barTop),
      size = Size(size.width - 8f, barH),
    )
    drawRect(
      color = outline,
      topLeft = Offset(4f, barTop),
      size = Size(size.width - 8f, barH),
      style = Stroke(width = 1.5f),
    )

    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f)
    slices.forEachIndexed { idx, slice ->
      val startFrac = ((slice.worldRect.minX - totalMinX) / totalWidth).toFloat().coerceIn(0f, 1f)
      val endFrac = ((slice.worldRect.maxX - totalMinX) / totalWidth).toFloat().coerceIn(0f, 1f)
      val left = 4f + startFrac * (size.width - 8f)
      val right = 4f + endFrac * (size.width - 8f)
      val fill = if (idx % 2 == 0) primary.copy(alpha = 0.22f) else secondary.copy(alpha = 0.22f)

      drawRect(
        color = fill,
        topLeft = Offset(left, barTop - 4f),
        size = Size((right - left).coerceAtLeast(4f), barH + 8f),
      )
      drawRect(
        color = if (idx % 2 == 0) primary else secondary,
        topLeft = Offset(left, barTop - 4f),
        size = Size((right - left).coerceAtLeast(4f), barH + 8f),
        style = Stroke(width = 2f, pathEffect = if (slices.size > 1) dash else null),
      )
    }
  }
}
