package com.example

import android.content.ComponentCallbacks2
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AppScreen
import com.example.ui.LoadingState
import com.example.ui.MainViewModel
import com.example.ui.components.formatBytes
import com.example.ui.screens.DwgWarningScreen
import com.example.ui.screens.DxfViewerScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.PdfViewerScreen
import com.example.ui.screens.SettingsSheet
import com.example.ui.theme.PaftaCadTheme

class MainActivity : ComponentActivity() {
  private val viewModel: MainViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    if (savedInstanceState == null) {
      intent?.data?.let { uri ->
        viewModel.openUri(uri, persistPermission = false)
      }
    }

    setContent {
      val settings by viewModel.settings.collectAsStateWithLifecycle()
      val screen by viewModel.screen.collectAsStateWithLifecycle()
      val recentFiles by viewModel.recentFiles.collectAsStateWithLifecycle()
      val loading by viewModel.loading.collectAsStateWithLifecycle()
      val errorBanner by viewModel.errorBanner.collectAsStateWithLifecycle()
      val visibleLayers by viewModel.visibleLayers.collectAsStateWithLifecycle()
      val showGrid by viewModel.showGrid.collectAsStateWithLifecycle()
      val showTelemetry by viewModel.showTelemetry.collectAsStateWithLifecycle()
      val measurement by viewModel.measurement.collectAsStateWithLifecycle()
      val telemetry by viewModel.renderTelemetry.collectAsStateWithLifecycle()
      val exportState by viewModel.exportState.collectAsStateWithLifecycle()

      var showSettings by remember { mutableStateOf(false) }
      var pendingSafName by remember { mutableStateOf("pafta_vektorel.pdf") }
      val snackbarHostState = remember { SnackbarHostState() }

      val openAnyDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
      ) { uri ->
        if (uri != null) {
          viewModel.openUri(uri, persistPermission = true)
        }
      }

      val openConvertedLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
      ) { uri ->
        if (uri != null) {
          viewModel.openUri(uri, persistPermission = true)
        }
      }

      val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
      ) { uri ->
        if (uri != null) {
          viewModel.exportPdfToSafUri(uri, pendingSafName)
        }
      }

      LaunchedEffect(errorBanner) {
        val msg = errorBanner
        if (msg != null) {
          snackbarHostState.showSnackbar(msg)
          viewModel.clearError()
        }
      }

      PaftaCadTheme(darkTheme = settings.darkDraftingTheme) {
        Box(modifier = Modifier.fillMaxSize()) {
          when (val active = screen) {
            is AppScreen.Home -> {
              HomeScreen(
                recentFiles = recentFiles,
                onOpenFilePicker = {
                  openAnyDocLauncher.launch(arrayOf("*/*"))
                },
                onGenerateSample20m = {
                  viewModel.generateAndOpenSample20m()
                },
                onOpenRecent = { entry ->
                  viewModel.openUri(Uri.parse(entry.uriString), persistPermission = false)
                },
                onRemoveRecent = viewModel::removeRecent,
                onClearRecents = viewModel::clearAllRecents,
                onOpenSettings = { showSettings = true },
              )
            }

            is AppScreen.DxfViewer -> {
              DxfViewerScreen(
                document = active.document,
                visibleLayers = visibleLayers,
                settings = settings,
                showGrid = showGrid,
                showTelemetry = showTelemetry,
                measurement = measurement,
                telemetry = telemetry,
                exportState = exportState,
                onBack = viewModel::goHome,
                onToggleLayer = viewModel::toggleLayer,
                onSetAllLayers = { visible -> viewModel.setAllLayersVisible(active.document, visible) },
                onToggleGrid = viewModel::toggleGrid,
                onToggleTelemetry = viewModel::toggleTelemetry,
                onToggleMeasurement = viewModel::toggleMeasurementMode,
                onClearMeasurement = viewModel::clearMeasurement,
                onMeasurementTap = viewModel::onMeasurementTap,
                onTelemetryUpdate = viewModel::updateRenderTelemetry,
                onExportImmediate = viewModel::exportAndPreviewImmediately,
                onExportSaf = { config ->
                  val base = active.document.name.substringBeforeLast('.')
                  val suffix = if (config.mode == com.paftacad.pdfexporter.PdfExportMode.SINGLE_STRIP) "tek_parca" else "paftali"
                  pendingSafName = "${base}_${suffix}.pdf"
                  viewModel.prepareExportConfig(config)
                  createPdfLauncher.launch(pendingSafName)
                },
                onOpenExportedPdf = viewModel::openExportedPdf,
                onShareExportedPdf = { uri, name -> shareUri(uri, "application/pdf", name) },
                onResetExportState = viewModel::resetExportState,
              )
            }

            is AppScreen.PdfViewer -> {
              PdfViewerScreen(
                uri = active.uri,
                displayName = active.displayName,
                darkTheme = settings.darkDraftingTheme,
                engineFactory = viewModel::getOrCreatePdfEngine,
                onDisposeEngine = viewModel::closePdfEngine,
                onBack = viewModel::goHome,
              )
            }

            is AppScreen.DwgWarning -> {
              DwgWarningScreen(
                inspection = active.inspection,
                onBack = viewModel::goHome,
                onOpenConvertedDxfOrPdf = {
                  openConvertedLauncher.launch(arrayOf("application/pdf", "application/dxf", "image/vnd.dxf", "*/*"))
                },
                onShareToExternalConverter = { uriStr ->
                  shareUri(Uri.parse(uriStr), "application/acad", active.inspection.fileName)
                },
              )
            }
          }

          // Streaming DXF parse overlay
          AnimatedVisibility(
            visible = loading != null,
            modifier = Modifier.fillMaxSize(),
          ) {
            loading?.let { state ->
              StreamingLoadingOverlay(
                loading = state,
                onCancel = viewModel::cancelLoading,
              )
            }
          }

          SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .padding(bottom = 84.dp),
          )
        }

        if (showSettings) {
          SettingsSheet(
            settings = settings,
            onUpdate = viewModel::updateSettings,
            onDismiss = { showSettings = false },
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    intent.data?.let { uri ->
      viewModel.openUri(uri, persistPermission = false)
    }
  }

  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
      viewModel.onTrimMemory()
    }
  }

  private fun shareUri(uri: Uri, mimeType: String, title: String) {
    runCatching {
      val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      startActivity(Intent.createChooser(shareIntent, title))
    }
  }
}

@Composable
private fun StreamingLoadingOverlay(
  loading: LoadingState,
  onCancel: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0xB8080E16)),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      shape = RoundedCornerShape(22.dp),
      color = colors.surface,
      border = BorderStroke(1.dp, colors.outline),
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 28.dp),
    ) {
      Column(
        modifier = Modifier.padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
        ) {
          CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            strokeWidth = 2.6.dp,
            color = colors.primary,
          )
          Spacer(Modifier.width(12.dp))
          Text(
            text = "Streaming Okuma (IO)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
        }
        Spacer(Modifier.height(8.dp))
        Text(
          text = loading.fileName,
          style = MaterialTheme.typography.labelMedium,
          color = colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        val p = loading.parseProgress
        if (p != null && p.totalBytes > 0L) {
          LinearProgressIndicator(
            progress = { (p.bytesRead.toFloat() / p.totalBytes.toFloat()).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
          )
          Spacer(Modifier.height(8.dp))
          Text(
            text = "${p.currentSection}  •  ${p.entitiesParsed} nesne  •  ${p.layersFound} katman  •  ${formatBytes(p.bytesRead)} / ${formatBytes(p.totalBytes)}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
          )
        } else {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onCancel) {
          Text("İptal")
        }
      }
    }
  }
}
