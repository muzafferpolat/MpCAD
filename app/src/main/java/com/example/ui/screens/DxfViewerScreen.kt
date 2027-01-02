package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.UserSettings
import com.paftacad.cadcore.AciColors
import com.paftacad.cadcore.PointD
import com.paftacad.cadcore.RenderDocument
import com.paftacad.renderergl.CadGlViewport
import com.paftacad.renderergl.CadViewportController
import com.paftacad.renderergl.MeasurementState
import com.paftacad.renderergl.RenderTelemetry

@Composable
fun DxfViewerScreen(
  document: RenderDocument,
  visibleLayers: Set<String>,
  settings: UserSettings,
  showGrid: Boolean,
  showTelemetry: Boolean,
  measurement: MeasurementState,
  telemetry: RenderTelemetry,
  onBack: () -> Unit,
  onToggleLayer: (String) -> Unit,
  onSetAllLayers: (Boolean) -> Unit,
  onToggleGrid: () -> Unit,
  onToggleTelemetry: () -> Unit,
  onToggleMeasurement: () -> Unit,
  onClearMeasurement: () -> Unit,
  onMeasurementTap: (PointD) -> Unit,
  onTelemetryUpdate: (RenderTelemetry) -> Unit,
) {
  BackHandler(onBack = onBack)
  val colors = MaterialTheme.colorScheme
  val controller = remember { CadViewportController() }
  var showLayerSheet by remember { mutableStateOf(false) }

  Box(modifier = Modifier.fillMaxSize()) {
    // Full-bleed OpenGL ES 2.0 CAD Viewport
    CadGlViewport(
      document = document,
      visibleLayers = visibleLayers,
      darkBackground = settings.darkDraftingTheme,
      showGrid = showGrid,
      lodPreference = settings.lodPreference,
      measurement = measurement,
      displayUnit = settings.displayUnit,
      controller = controller,
      onTelemetry = onTelemetryUpdate,
      onMeasurementTap = onMeasurementTap,
      modifier = Modifier.fillMaxSize(),
    )

    // Floating Top Header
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
        color = colors.surface.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.65f)),
        tonalElevation = 6.dp,
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(onClick = onBack, modifier = Modifier.testTag("dxf_back_button")) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Geri")
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = document.name,
              style = MaterialTheme.typography.titleMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "${"%.2f".format(document.metadata.widthMeters)}m × ${"%.2f".format(document.metadata.heightMeters)}m  •  ${document.metadata.dxfVersion}  •  ${visibleLayers.size}/${document.layers.size} katman",
              style = MaterialTheme.typography.labelSmall,
              color = colors.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          IconButton(
            onClick = onToggleTelemetry,
            modifier = Modifier.testTag("toggle_telemetry_button"),
          ) {
            Icon(
              imageVector = Icons.Rounded.Speed,
              contentDescription = "Performans Göstergesi",
              tint = if (showTelemetry) colors.primary else colors.onSurfaceVariant,
            )
          }
        }
      }

      // Live Quadtree & LOD Telemetry Strip
      AnimatedVisibility(visible = showTelemetry) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = colors.surface.copy(alpha = 0.84f),
          border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              TelemetryStat("LOD", telemetry.lodLevel.label, colors.primary)
              TelemetryStat(
                "ÇİZİLEN",
                "${telemetry.visibleEntityCount}/${telemetry.totalEntityCount}",
                colors.onSurface,
              )
              TelemetryStat("ELEME", "%${telemetry.culledVerticesPercent}", colors.tertiary)
              TelemetryStat("KARE", "${"%.1f".format(telemetry.frameTimeMs)}ms", colors.secondary)
              TelemetryStat("ZOOM", "%${telemetry.zoomPercent}", colors.onSurface)
            }
            val meta = document.metadata
            val hasBlockSkips = meta.blocksSkippedMissingHeader > 0 ||
              meta.blocksSkippedEmpty > 0 ||
              meta.blocksSkippedMaxDepth > 0 ||
              meta.blocksSkippedCycle > 0
            val hasHatchDetails = meta.hatchSplineFallbackCount > 0 ||
              meta.hatchSkippedSplineCount > 0 ||
              meta.hatchSkippedBoundsCount > 0 ||
              meta.hatchSkippedQuotaCount > 0
            if (document.isPartialLoad ||
              document.skippedCount > 0 ||
              document.totalFillCount > 0 ||
              meta.hatchSkippedCount > 0 ||
              meta.blocksExpandedCount > 0 ||
              meta.anonBlocksExpandedCount > 0 ||
              hasBlockSkips ||
              hasHatchDetails ||
              meta.diagnosticSummary.isNotBlank() ||
              meta.loadedFromCache
            ) {
              val statusParts = buildList {
                if (meta.loadedFromCache) add("Önbellekten açıldı")
                if (meta.isExperimentalPartialLoad) add("Deneysel/kısmi yükleme")
                if (meta.blocksExpandedCount > 0 || meta.anonBlocksExpandedCount > 0) {
                  val anonSuffix = if (meta.anonBlocksExpandedCount > 0) " (${meta.anonBlocksExpandedCount} anon)" else ""
                  add("${meta.blocksExpandedCount} blok açıldı$anonSuffix")
                }
                if (meta.blocksSkippedMissingHeader > 0) add("${meta.blocksSkippedMissingHeader} eksik blk")
                if (meta.blocksSkippedEmpty > 0) add("${meta.blocksSkippedEmpty} boş blk")
                if (meta.blocksSkippedMaxDepth > 0) add("${meta.blocksSkippedMaxDepth} derinlik limiti")
                if (meta.blocksSkippedCycle > 0) add("${meta.blocksSkippedCycle} döngü blk")
                if (meta.hatchCount > 0) add("${meta.hatchCount} hatch")
                if (meta.solidCount > 0) add("${meta.solidCount} solid")
                if (meta.hatchSplineFallbackCount > 0) add("${meta.hatchSplineFallbackCount} spline yedek")
                if (meta.hatchSkippedSplineCount > 0) add("${meta.hatchSkippedSplineCount} spline atlandı")
                if (meta.hatchSkippedBoundsCount > 0) add("${meta.hatchSkippedBoundsCount} sınır dışı")
                if (meta.hatchSkippedQuotaCount > 0) add("${meta.hatchSkippedQuotaCount} kota atlandı")
                if (meta.hatchSkippedCount > 0 && !hasHatchDetails) add("${meta.hatchSkippedCount} tarama atlandı")
                if (meta.proxyEntityCount > 0) add("${meta.proxyEntityCount} proxy")
                if (meta.unsupportedEntityCount > 0) add("${meta.unsupportedEntityCount} desteklenmeyen atlandı")
              }
              Text(
                text = statusParts.joinToString("  •  "),
                style = MaterialTheme.typography.labelSmall,
                color = colors.secondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
              )
              if (meta.diagnosticSummary.isNotBlank()) {
                Text(
                  text = meta.diagnosticSummary,
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.onSurfaceVariant,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }

      // Measurement Tool Readout Pill
      AnimatedVisibility(visible = measurement.isActive) {
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = colors.secondaryContainer.copy(alpha = 0.94f),
          border = BorderStroke(1.dp, colors.secondary.copy(alpha = 0.6f)),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Rounded.Straighten,
              contentDescription = null,
              tint = colors.secondary,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            val dist = measurement.distanceWorld
            if (dist == null) {
              Text(
                text = if (measurement.startPoint == null) {
                  "Ölçüm: İlk noktaya dokunun (köşe yakalama aktif)"
                } else {
                  "Ölçüm: İkinci noktaya dokunun…"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSecondaryContainer,
                modifier = Modifier.weight(1f),
              )
            } else {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "L = ${document.metadata.units.formatDistance(dist, settings.displayUnit)}",
                  style = MaterialTheme.typography.labelLarge,
                  color = colors.onSecondaryContainer,
                  fontWeight = FontWeight.Bold,
                )
                val dx = measurement.deltaX ?: 0.0
                val dy = measurement.deltaY ?: 0.0
                Text(
                  text = "ΔX: ${document.metadata.units.formatDistance(dx, settings.displayUnit)}  •  ΔY: ${document.metadata.units.formatDistance(dy, settings.displayUnit)}",
                  style = MaterialTheme.typography.labelSmall,
                  color = colors.onSecondaryContainer.copy(alpha = 0.85f),
                )
              }
            }
            if (measurement.startPoint != null) {
              TextButton(onClick = onClearMeasurement) {
                Text("Sıfırla", color = colors.onSecondaryContainer)
              }
            }
            IconButton(onClick = onToggleMeasurement) {
              Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Ölçümü kapat",
                tint = colors.onSecondaryContainer,
              )
            }
          }
        }
      }
    }

    // Floating Bottom Tool Dock
    Surface(
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .windowInsetsPadding(WindowInsets.navigationBars)
        .padding(horizontal = 12.dp, vertical = 12.dp),
      shape = RoundedCornerShape(22.dp),
      color = colors.surface.copy(alpha = 0.92f),
      border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.7f)),
      tonalElevation = 8.dp,
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        DockToolButton(
          icon = Icons.Rounded.Layers,
          label = "Katmanlar",
          selected = showLayerSheet,
          onClick = { showLayerSheet = true },
          testTag = "dock_layers_button",
        )
        DockToolButton(
          icon = if (measurement.isActive) Icons.Rounded.Straighten else Icons.Outlined.Straighten,
          label = "Ölçüm",
          selected = measurement.isActive,
          onClick = onToggleMeasurement,
          testTag = "dock_measure_button",
        )
        DockToolButton(
          icon = Icons.Rounded.FitScreen,
          label = "Sığdır",
          selected = false,
          onClick = { controller.fitToDocument(document) },
          testTag = "dock_fit_button",
        )
        DockToolButton(
          icon = if (showGrid) Icons.Rounded.GridOn else Icons.Outlined.GridOn,
          label = "Izgara",
          selected = showGrid,
          onClick = onToggleGrid,
          testTag = "dock_grid_button",
        )
      }
    }
  }

  if (showLayerSheet) {
    LayerToggleSheet(
      document = document,
      visibleLayers = visibleLayers,
      darkTheme = settings.darkDraftingTheme,
      onToggleLayer = onToggleLayer,
      onSetAll = onSetAllLayers,
      onDismiss = { showLayerSheet = false },
    )
  }
}

@Composable
private fun TelemetryStat(label: String, value: String, valueColor: Color) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.labelMedium,
      color = valueColor,
      fontWeight = FontWeight.Bold,
    )
  }
}

@Composable
private fun DockToolButton(
  icon: ImageVector,
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  testTag: String,
  accentColor: Color? = null,
) {
  val colors = MaterialTheme.colorScheme
  val tint = when {
    selected -> accentColor ?: colors.primary
    accentColor != null -> accentColor.copy(alpha = 0.9f)
    else -> colors.onSurfaceVariant
  }
  val bg = if (selected) (accentColor ?: colors.primary).copy(alpha = 0.16f) else Color.Transparent

  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(14.dp),
    color = bg,
    modifier = Modifier.testTag(testTag),
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = tint,
        modifier = Modifier.size(21.dp),
      )
      Spacer(Modifier.height(2.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = tint,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LayerToggleSheet(
  document: RenderDocument,
  visibleLayers: Set<String>,
  darkTheme: Boolean,
  onToggleLayer: (String) -> Unit,
  onSetAll: (Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var query by remember { mutableStateOf("") }
  val colors = MaterialTheme.colorScheme

  val sortedLayers = remember(document, query) {
    document.layers.values
      .filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
      .sortedByDescending { it.entityCount }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = colors.surface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 520.dp)
        .padding(horizontal = 16.dp)
        .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Katmanlar (${visibleLayers.size}/${document.layers.size})",
          style = MaterialTheme.typography.titleLarge,
        )
        Row {
          TextButton(onClick = { onSetAll(true) }) { Text("Tümü Aç") }
          TextButton(onClick = { onSetAll(false) }) { Text("Gizle") }
        }
      }

      Spacer(Modifier.height(8.dp))

      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text("Katman ara (ör: DONATI, AKS, TARAMA)…") },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
      )

      Spacer(Modifier.height(10.dp))

      LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(sortedLayers, key = { it.name }) { layer ->
          val isOn = layer.name in visibleLayers
          val swatchColor = Color(AciColors.toArgb(layer.aciColor, darkTheme))
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .clickable { onToggleLayer(layer.name) }
              .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Box(
              modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(swatchColor),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = layer.name,
                style = MaterialTheme.typography.titleMedium,
                color = if (isOn) colors.onSurface else colors.onSurfaceVariant,
              )
              Text(
                text = "${layer.entityCount} nesne  •  ACI ${layer.aciColor}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
              )
            }
            Switch(
              checked = isOn,
              onCheckedChange = { onToggleLayer(layer.name) },
            )
          }
          HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
        }
      }
      Spacer(Modifier.height(12.dp))
    }
  }
}
