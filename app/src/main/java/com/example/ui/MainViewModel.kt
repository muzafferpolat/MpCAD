package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.PaftaCadApplication
import com.example.data.RecentFileEntity
import com.example.data.UserSettings
import com.paftacad.cadcore.CadDocument
import com.paftacad.cadcore.CadFormat
import com.paftacad.cadcore.DwgParseResult
import com.paftacad.cadcore.DwgReaderRegistry
import com.paftacad.cadcore.DwgVersion
import com.paftacad.cadcore.ParseProgress
import com.paftacad.cadcore.PointD
import com.paftacad.cadcore.RenderDocument
import com.paftacad.cadcore.SampleDxfGenerator
import com.paftacad.pdfexporter.ExportProgress
import com.paftacad.pdfexporter.ExportResult
import com.paftacad.pdfexporter.PdfExportConfig
import com.paftacad.pdfviewer.PdfTileEngine
import com.paftacad.renderergl.MeasurementState
import com.paftacad.renderergl.RenderTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

sealed class AppScreen {
  data object Home : AppScreen()
  data class DxfViewer(val document: RenderDocument) : AppScreen()
  data class PdfViewer(val uri: Uri, val displayName: String) : AppScreen()
  data class DwgWarning(val result: DwgParseResult) : AppScreen()
}

data class LoadingState(
  val fileName: String,
  val parseProgress: ParseProgress? = null,
)

data class ExportUiState(
  val isExporting: Boolean = false,
  val progress: ExportProgress? = null,
  val lastResult: ExportResult? = null,
  val lastExportedUri: Uri? = null,
  val lastExportedName: String? = null,
  val errorMessage: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
  private val app = application as PaftaCadApplication
  private val recentDao = app.database.recentFileDao()

  val settings: StateFlow<UserSettings> = app.preferences.settings
  val recentFiles: StateFlow<List<RecentFileEntity>> = recentDao.observeRecents()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  private val _screen = MutableStateFlow<AppScreen>(AppScreen.Home)
  val screen: StateFlow<AppScreen> = _screen.asStateFlow()

  private val _loading = MutableStateFlow<LoadingState?>(null)
  val loading: StateFlow<LoadingState?> = _loading.asStateFlow()

  private val _errorBanner = MutableStateFlow<String?>(null)
  val errorBanner: StateFlow<String?> = _errorBanner.asStateFlow()

  private val _visibleLayers = MutableStateFlow<Set<String>>(emptySet())
  val visibleLayers: StateFlow<Set<String>> = _visibleLayers.asStateFlow()

  private val _showGrid = MutableStateFlow(settings.value.showGridByDefault)
  val showGrid: StateFlow<Boolean> = _showGrid.asStateFlow()

  private val _showTelemetry = MutableStateFlow(settings.value.showTelemetryHud)
  val showTelemetry: StateFlow<Boolean> = _showTelemetry.asStateFlow()

  private val _measurement = MutableStateFlow(MeasurementState())
  val measurement: StateFlow<MeasurementState> = _measurement.asStateFlow()

  private val _renderTelemetry = MutableStateFlow(RenderTelemetry())
  val renderTelemetry: StateFlow<RenderTelemetry> = _renderTelemetry.asStateFlow()

  private val _exportState = MutableStateFlow(ExportUiState())
  val exportState: StateFlow<ExportUiState> = _exportState.asStateFlow()

  private var activeParseJob: Job? = null
  private var activePdfEngine: PdfTileEngine? = null
  private var pendingExportConfig: PdfExportConfig? = null

  fun clearError() {
    _errorBanner.value = null
  }

  fun goHome() {
    activeParseJob?.cancel()
    closePdfEngine()
    _measurement.value = MeasurementState()
    _exportState.value = ExportUiState()
    _screen.value = AppScreen.Home
  }

  fun cancelLoading() {
    activeParseJob?.cancel()
    _loading.value = null
  }

  fun openUri(uri: Uri, persistPermission: Boolean = true) {
    if (persistPermission) {
      runCatching {
        app.contentResolver.takePersistableUriPermission(
          uri,
          Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
      }
    }

    val (displayName, fileSize) = queryDisplayNameAndSize(uri)
    val format = detectFormat(uri, displayName)

    when (format) {
      CadFormat.DXF -> openDxfUri(uri, displayName, fileSize, isSample = false)
      CadFormat.DWG -> inspectDwgUri(uri, displayName, fileSize)
      CadFormat.PDF -> openPdfUri(uri, displayName, fileSize)
      CadFormat.UNKNOWN -> {
        _errorBanner.value = "Desteklenmeyen dosya türü: $displayName. Lütfen .dxf, .dwg veya .pdf seçin."
      }
    }
  }

  fun generateAndOpenSample20m() {
    activeParseJob?.cancel()
    activeParseJob = viewModelScope.launch {
      _loading.value = LoadingState("ornek_20m_statik_pafta.dxf")
      try {
        val sampleFile = File(app.cacheDir, "samples/ornek_20m_statik_pafta.dxf")
        SampleDxfGenerator.generate20mStructuralStrip(sampleFile)
        val uri = FileProvider.getUriForFile(
          app,
          "${app.packageName}.fileprovider",
          sampleFile,
        )
        val doc = FileInputStream(sampleFile).use { stream ->
          app.dxfParser.parse(
            inputStream = stream,
            displayName = "ornek_20m_statik_pafta.dxf",
            sourceUri = uri.toString(),
            fileSizeBytes = sampleFile.length(),
          ) { progress ->
            _loading.value = LoadingState("ornek_20m_statik_pafta.dxf", progress)
          }
        }
        recordRecent(
          uriString = uri.toString(),
          displayName = doc.name,
          format = "DXF",
          sizeBytes = sampleFile.length(),
          summary = "${doc.metadata.entityCount} nesne • ${"%.1f".format(doc.metadata.widthMeters)}m × ${"%.1f".format(doc.metadata.heightMeters)}m",
          isSample = true,
        )
        presentDocument(doc)
      } catch (e: Throwable) {
        _errorBanner.value = "Örnek pafta oluşturulamadı: ${e.localizedMessage ?: "Bilinmeyen hata"}"
      } finally {
        _loading.value = null
      }
    }
  }

  private fun openDxfUri(uri: Uri, displayName: String, fileSize: Long, isSample: Boolean) {
    activeParseJob?.cancel()
    activeParseJob = viewModelScope.launch {
      val cached = app.renderCache.get(uri.toString(), fileSize)
      if (cached != null) {
        presentDocument(cached.copy(metadata = cached.metadata.copy(loadedFromCache = true)))
        return@launch
      }

      _loading.value = LoadingState(displayName)
      try {
        val stream = withContext(Dispatchers.IO) {
          app.contentResolver.openInputStream(uri)
        } ?: throw IllegalStateException("Dosya akışı açılamadı.")

        val doc = app.dxfParser.parse(
          inputStream = stream,
          displayName = displayName,
          sourceUri = uri.toString(),
          fileSizeBytes = fileSize,
        ) { progress ->
          _loading.value = LoadingState(displayName, progress)
        }
        app.renderCache.put(doc)
        val skippedNote = if (doc.skippedCount > 0) " • ${doc.skippedCount} atlandı" else ""
        recordRecent(
          uriString = uri.toString(),
          displayName = displayName,
          format = "DXF",
          sizeBytes = doc.metadata.fileSizeBytes,
          summary = "${doc.metadata.entityCount} nesne • ${doc.layers.size} katman$skippedNote",
          isSample = isSample,
        )
        presentDocument(doc)
      } catch (_: kotlinx.coroutines.CancellationException) {
        // Cancelled by user
      } catch (e: Throwable) {
        _errorBanner.value = "DXF okunamadı: ${e.localizedMessage ?: "Dosya erişimi kesildi"}"
      } finally {
        _loading.value = null
      }
    }
  }

  private fun inspectDwgUri(uri: Uri, displayName: String, fileSize: Long) {
    activeParseJob?.cancel()
    activeParseJob = viewModelScope.launch {
      val cached = app.renderCache.get(uri.toString(), fileSize)
      if (cached != null) {
        presentDocument(cached.copy(metadata = cached.metadata.copy(loadedFromCache = true)))
        return@launch
      }

      _loading.value = LoadingState(displayName)
      try {
        val reader = DwgReaderRegistry.activeReader()
        val result: DwgParseResult = if (reader.supportsNativeGeometry && fileSize <= reader.maxFileSizeBytes) {
          val tempDir = File(app.cacheDir, "dwg_tmp").apply { mkdirs() }
          val tempFile = File.createTempFile("mpcad_", ".dwg", tempDir)
          try {
            val (headerBytes, copiedBytes) = withContext(Dispatchers.IO) {
              val stream = app.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("DWG akışı açılamadı.")
              stream.use { input ->
                val header = ByteArray(32)
                val firstRead = input.read(header)
                val headerSlice = if (firstRead > 0) header.copyOf(firstRead) else ByteArray(0)
                val magic = if (firstRead >= 6) String(header, 0, 6, Charsets.US_ASCII) else ""
                val shouldCopyBody = magic.startsWith("AC10") && DwgVersion.fromHeader(magic).supportsDirectFallback
                var total = firstRead.coerceAtLeast(0).toLong()
                if (shouldCopyBody) {
                  FileOutputStream(tempFile).use { output ->
                    output.write(header, 0, firstRead)
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                      val n = input.read(buf)
                      if (n <= 0) break
                      total += n
                      if (total > reader.maxFileSizeBytes) break
                      output.write(buf, 0, n)
                    }
                  }
                }
                headerSlice to total
              }
            }
            val effectiveSize = maxOf(fileSize, copiedBytes)
            reader.readFile(tempFile.absolutePath, displayName, uri.toString(), effectiveSize, headerBytes)
          } finally {
            runCatching { tempFile.delete() }
          }
        } else {
          val stream = withContext(Dispatchers.IO) {
            app.contentResolver.openInputStream(uri)
          } ?: throw IllegalStateException("DWG akışı açılamadı.")
          reader.read(stream, displayName, uri.toString(), fileSize)
        }
        when (result) {
          is DwgParseResult.Success -> {
            app.renderCache.put(result.document)
            val partialTag = if (result.entityCounts.isExperimentalPartial) " • Kısmi" else ""
            val skipTag = if (result.entityCounts.totalSkipped > 0) " • ${result.entityCounts.totalSkipped} atlandı" else ""
            recordRecent(
              uriString = uri.toString(),
              displayName = displayName,
              format = "DWG",
              sizeBytes = fileSize,
              summary = "${result.rawHeaderCode} • ${result.entityCounts.totalEntities} nesne$partialTag$skipTag",
              isSample = false,
            )
            presentDocument(result.document)
          }
          is DwgParseResult.UnsupportedOrFailed -> {
            recordRecent(
              uriString = uri.toString(),
              displayName = displayName,
              format = "DWG",
              sizeBytes = fileSize,
              summary = "${result.rawHeaderCode} • ${result.errorCode.label}",
              isSample = false,
            )
            _screen.value = AppScreen.DwgWarning(result)
          }
          is DwgParseResult.FileTooLarge -> {
            recordRecent(
              uriString = uri.toString(),
              displayName = displayName,
              format = "DWG",
              sizeBytes = fileSize,
              summary = "${result.rawHeaderCode} • Boyut sınırı aşıldı",
              isSample = false,
            )
            _screen.value = AppScreen.DwgWarning(result)
          }
          is DwgParseResult.Corrupted -> {
            _errorBanner.value = "${result.reason} (${result.errorCode.label})"
          }
        }
      } catch (e: Throwable) {
        _errorBanner.value = "DWG incelenemedi: ${e.localizedMessage ?: "Bilinmeyen hata"}"
      } finally {
        _loading.value = null
      }
    }
  }

  private fun openPdfUri(uri: Uri, displayName: String, fileSize: Long) {
    closePdfEngine()
    viewModelScope.launch {
      try {
        recordRecent(
          uriString = uri.toString(),
          displayName = displayName,
          format = "PDF",
          sizeBytes = fileSize,
          summary = "Vektörel / Tile PDF Görüntüleyici",
          isSample = false,
        )
        _screen.value = AppScreen.PdfViewer(uri, displayName)
      } catch (e: Throwable) {
        _errorBanner.value = "PDF açılamadı: ${e.localizedMessage}"
      }
    }
  }

  private fun presentDocument(doc: CadDocument) {
    closePdfEngine()
    val defaultVisible = doc.layers.values.filter { it.isVisible }.map { it.name }.toSet()
    _visibleLayers.value = defaultVisible.ifEmpty { doc.layers.keys }
    _showGrid.value = settings.value.showGridByDefault
    _showTelemetry.value = settings.value.showTelemetryHud
    _measurement.value = MeasurementState()
    _exportState.value = ExportUiState()
    _screen.value = AppScreen.DxfViewer(doc)
  }

  fun toggleLayer(layerName: String) {
    _visibleLayers.update { current ->
      if (layerName in current) current - layerName else current + layerName
    }
  }

  fun setAllLayersVisible(doc: CadDocument, visible: Boolean) {
    _visibleLayers.value = if (visible) doc.layers.keys else emptySet()
  }

  fun toggleGrid() {
    _showGrid.update { !it }
  }

  fun toggleTelemetry() {
    _showTelemetry.update { !it }
  }

  fun toggleMeasurementMode() {
    _measurement.update {
      if (it.isActive) MeasurementState(isActive = false)
      else MeasurementState(isActive = true)
    }
  }

  fun clearMeasurement() {
    _measurement.update { it.copy(startPoint = null, endPoint = null, snappedPoint = null) }
  }

  fun onMeasurementTap(point: PointD) {
    _measurement.update { state ->
      when {
        state.startPoint == null -> state.copy(startPoint = point, endPoint = null, snappedPoint = point)
        state.endPoint == null -> state.copy(endPoint = point, snappedPoint = point)
        else -> state.copy(startPoint = point, endPoint = null, snappedPoint = point)
      }
    }
  }

  fun updateRenderTelemetry(telemetry: RenderTelemetry) {
    _renderTelemetry.value = telemetry
  }

  fun prepareExportConfig(config: PdfExportConfig) {
    pendingExportConfig = config
    _exportState.value = ExportUiState()
  }

  fun exportPdfToSafUri(targetUri: Uri, targetFileName: String) {
    val doc = (screen.value as? AppScreen.DxfViewer)?.document ?: return
    val config = pendingExportConfig ?: PdfExportConfig()
    viewModelScope.launch {
      _exportState.value = ExportUiState(isExporting = true)
      try {
        val out = withContext(Dispatchers.IO) {
          app.contentResolver.openOutputStream(targetUri)
        } ?: throw IllegalStateException("PDF çıktı akışı açılamadı.")

        val result = out.use { stream ->
          app.pdfExporter.export(
            document = doc,
            visibleLayers = _visibleLayers.value,
            config = config,
            outputStream = stream,
          ) { progress ->
            _exportState.update { it.copy(progress = progress) }
          }
        }
        recordRecent(
          uriString = targetUri.toString(),
          displayName = targetFileName,
          format = "PDF",
          sizeBytes = result.bytesWritten,
          summary = "${result.pageCount} pafta • ${result.approximateScaleLabel} • Vektörel",
          isSample = false,
        )
        _exportState.value = ExportUiState(
          isExporting = false,
          lastResult = result,
          lastExportedUri = targetUri,
          lastExportedName = targetFileName,
        )
      } catch (e: Throwable) {
        _exportState.value = ExportUiState(
          isExporting = false,
          errorMessage = "PDF dışa aktarılamadı: ${e.localizedMessage ?: "Bilinmeyen hata"}",
        )
      }
    }
  }

  /**
   * Quick internal export straight into cacheDir/exports/ so user can preview immediately
   * inside the tiled PdfRenderer viewer without even picking a folder first.
   */
  fun exportAndPreviewImmediately(config: PdfExportConfig) {
    val doc = (screen.value as? AppScreen.DxfViewer)?.document ?: return
    viewModelScope.launch {
      _exportState.value = ExportUiState(isExporting = true)
      try {
        val baseName = doc.name.substringBeforeLast('.')
        val suffix = if (config.mode == com.paftacad.pdfexporter.PdfExportMode.SINGLE_STRIP) "tek_parca" else "paftali"
        val fileName = "${baseName}_${suffix}.pdf"
        val outFile = File(app.cacheDir, "exports/$fileName")
        outFile.parentFile?.mkdirs()

        val result = FileOutputStream(outFile).use { stream ->
          app.pdfExporter.export(
            document = doc,
            visibleLayers = _visibleLayers.value,
            config = config,
            outputStream = stream,
          ) { progress ->
            _exportState.update { it.copy(progress = progress) }
          }
        }

        val uri = FileProvider.getUriForFile(
          app,
          "${app.packageName}.fileprovider",
          outFile,
        )
        recordRecent(
          uriString = uri.toString(),
          displayName = fileName,
          format = "PDF",
          sizeBytes = result.bytesWritten,
          summary = "${result.pageCount} pafta • ${result.approximateScaleLabel} • Vektörel",
          isSample = false,
        )
        _exportState.value = ExportUiState(
          isExporting = false,
          lastResult = result,
          lastExportedUri = uri,
          lastExportedName = fileName,
        )
      } catch (e: Throwable) {
        _exportState.value = ExportUiState(
          isExporting = false,
          errorMessage = "Vektörel PDF oluşturulamadı: ${e.localizedMessage}",
        )
      }
    }
  }

  fun openExportedPdf(uri: Uri, fileName: String) {
    _exportState.value = ExportUiState()
    _screen.value = AppScreen.PdfViewer(uri, fileName)
  }

  fun resetExportState() {
    _exportState.value = ExportUiState()
  }

  fun removeRecent(uriString: String) {
    viewModelScope.launch {
      recentDao.deleteByUri(uriString)
    }
  }

  fun clearAllRecents() {
    viewModelScope.launch {
      recentDao.clearAll()
    }
  }

  fun updateSettings(transform: (UserSettings) -> UserSettings) {
    app.preferences.update(transform)
  }

  fun getOrCreatePdfEngine(uri: Uri): Result<PdfTileEngine> {
    return runCatching {
      activePdfEngine?.close()
      PdfTileEngine(
        context = app,
        uri = uri,
        forceLowRamMode = settings.value.forceLowRamPdfMode,
      ).also { activePdfEngine = it }
    }
  }

  fun closePdfEngine() {
    activePdfEngine?.close()
    activePdfEngine = null
  }

  fun onTrimMemory() {
    activePdfEngine?.onTrimMemory()
    app.renderCache.trim(keepNewest = true)
  }

  private suspend fun recordRecent(
    uriString: String,
    displayName: String,
    format: String,
    sizeBytes: Long,
    summary: String,
    isSample: Boolean,
  ) {
    recentDao.upsert(
      RecentFileEntity(
        uriString = uriString,
        displayName = displayName,
        format = format,
        fileSizeBytes = sizeBytes,
        lastOpenedAtMs = System.currentTimeMillis(),
        summaryText = summary,
        isSample = isSample,
      ),
    )
  }

  private fun detectFormat(uri: Uri, displayName: String): CadFormat {
    val byName = CadFormat.fromFileName(displayName)
    if (byName != CadFormat.UNKNOWN) return byName
    val mime = app.contentResolver.getType(uri)?.lowercase() ?: ""
    return when {
      mime.contains("pdf") -> CadFormat.PDF
      mime.contains("dwg") -> CadFormat.DWG
      mime.contains("dxf") -> CadFormat.DXF
      else -> CadFormat.UNKNOWN
    }
  }

  private fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "pafta"
    var size = 0L
    runCatching {
      app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
        ?.use { cursor ->
          if (cursor.moveToFirst()) {
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
          }
        }
    }
    return name to size
  }

  override fun onCleared() {
    closePdfEngine()
    super.onCleared()
  }
}
