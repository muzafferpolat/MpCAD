package com.paftacad.cadcore

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * Known AutoCAD DWG binary header magic codes.
 * Reference: public AutoCAD version header identifiers (AC1009..AC1032).
 */
enum class DwgVersion(
  val code: String,
  val releaseLabel: String,
  val supportsDirectFallback: Boolean = false,
  val isExperimental: Boolean = false,
) {
  R11_R12("AC1009", "AutoCAD R11 / R12", supportsDirectFallback = false),
  R13("AC1012", "AutoCAD R13", supportsDirectFallback = false),
  R14("AC1014", "AutoCAD R14", supportsDirectFallback = false),
  R2000("AC1015", "AutoCAD 2000–2002", supportsDirectFallback = true),
  R2004("AC1018", "AutoCAD 2004–2006", supportsDirectFallback = true),
  R2007("AC1021", "AutoCAD 2007–2009 (Deneysel)", supportsDirectFallback = true, isExperimental = true),
  R2010("AC1024", "AutoCAD 2010–2012", supportsDirectFallback = true),
  R2013("AC1027", "AutoCAD 2013–2017", supportsDirectFallback = true),
  R2018("AC1032", "AutoCAD 2018–2025", supportsDirectFallback = true),
  UNKNOWN("BİLİNMİYOR", "Tanımlanamayan DWG Sürümü", supportsDirectFallback = false);

  companion object {
    fun fromHeader(code: String): DwgVersion {
      return entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: UNKNOWN
    }
  }
}

/**
 * Error codes shared 1:1 with native `cad-core/src/main/cpp/dwg_jni.cpp`.
 */
enum class DwgErrorCode(val nativeCode: Int, val label: String) {
  OK(0, "Başarılı"),
  NATIVE_LIBRARY_DISABLED(1, "Native LibreDWG Etkin Değil"),
  UNSUPPORTED_VERSION(2, "Desteklenmeyen DWG Sürümü"),
  FILE_TOO_LARGE(3, "Dosya Boyutu Sınırını Aşıyor"),
  CORRUPT_HEADER(4, "Bozuk veya Geçersiz DWG Başlığı"),
  IO_ERROR(5, "Girdi/Çıktı Hatası"),
  OUT_OF_MEMORY(6, "Yetersiz Bellek (OOM Koruması)"),
  PARSE_FAILED(7, "Ayrıştırma Hatası");

  companion object {
    fun fromNativeCode(code: Int): DwgErrorCode {
      return entries.firstOrNull { it.nativeCode == code } ?: PARSE_FAILED
    }
  }
}

/**
 * Entity breakdown reported after a direct DWG parse (layers, line, polyline, arc, circle, text, insert).
 */
data class DwgEntityCounts(
  val lines: Int = 0,
  val polylines: Int = 0,
  val arcs: Int = 0,
  val circles: Int = 0,
  val texts: Int = 0,
  val inserts: Int = 0,
  val layers: Int = 0,
  val hatches: Int = 0,
  val solids: Int = 0,
  val hatchSkipped: Int = 0,
  val unsupportedSkipped: Int = 0,
  val proxySkipped: Int = 0,
  val blocksExpanded: Int = 0,
  val anonBlocksExpanded: Int = 0,
  val blocksSkippedMissingHeader: Int = 0,
  val blocksSkippedEmpty: Int = 0,
  val blocksSkippedMaxDepth: Int = 0,
  val blocksSkippedCycle: Int = 0,
  val hatchSplineFallback: Int = 0,
  val hatchSkippedSpline: Int = 0,
  val hatchSkippedBounds: Int = 0,
  val hatchSkippedQuota: Int = 0,
  val diagnosticSummary: String = "",
  val isExperimentalPartial: Boolean = false,
) {
  val totalEntities: Int get() = lines + polylines + arcs + circles + texts + inserts
  val totalFillEntities: Int get() = hatches + solids
  val totalSkipped: Int get() = unsupportedSkipped + proxySkipped
}

/**
 * Structured result returned by [DwgReader].
 */
sealed class DwgParseResult {
  data class Success(
    val document: CadDocument,
    val version: DwgVersion,
    val rawHeaderCode: String,
    val entityCounts: DwgEntityCounts,
    val adapterName: String,
    val warnings: List<String> = emptyList(),
  ) : DwgParseResult()

  data class UnsupportedOrFailed(
    val fileName: String,
    val sourceUri: String,
    val version: DwgVersion,
    val rawHeaderCode: String,
    val headerHexPreview: String,
    val fileSizeBytes: Long,
    val errorCode: DwgErrorCode,
    val adapterName: String,
    val reason: String,
    val licenseNote: String,
    val recommendedActions: List<String>,
  ) : DwgParseResult()

  data class FileTooLarge(
    val fileName: String,
    val sourceUri: String,
    val version: DwgVersion,
    val rawHeaderCode: String,
    val headerHexPreview: String,
    val fileSizeBytes: Long,
    val maxSupportedBytes: Long,
    val adapterName: String,
    val reason: String,
    val recommendedActions: List<String>,
  ) : DwgParseResult()

  data class Corrupted(
    val fileName: String,
    val errorCode: DwgErrorCode,
    val reason: String,
  ) : DwgParseResult()
}

/**
 * Modular DWG reader contract.
 * Keeps native/GPL-3.0 adapters cleanly isolated from `:cad-core` and `:renderer-gl`.
 */
interface DwgReader {
  val adapterName: String
  val supportsNativeGeometry: Boolean
  val maxFileSizeBytes: Long

  suspend fun read(
    inputStream: InputStream,
    fileName: String,
    sourceUri: String,
    fileSizeBytes: Long,
  ): DwgParseResult

  /**
   * Optional direct file-path overload used by native C++/JNI adapters (e.g. LibreDWG)
   * when the caller has copied a SAF document to app cache.
   */
  suspend fun readFile(
    filePath: String,
    fileName: String,
    sourceUri: String,
    fileSizeBytes: Long,
    headerBytes: ByteArray,
  ): DwgParseResult {
    return DwgParseResult.UnsupportedOrFailed(
      fileName = fileName,
      sourceUri = sourceUri,
      version = DwgVersion.UNKNOWN,
      rawHeaderCode = "—",
      headerHexPreview = headerBytes.take(16).joinToString(" ") { String.format("%02X", it) },
      fileSizeBytes = fileSizeBytes,
      errorCode = DwgErrorCode.NATIVE_LIBRARY_DISABLED,
      adapterName = adapterName,
      reason = "Bu okuyucu doğrudan dosya yolu ayrıştırmasını desteklemiyor.",
      licenseNote = DefaultDwgInspector.LICENSE_NOTE,
      recommendedActions = DefaultDwgInspector.DEFAULT_RECOMMENDATIONS,
    )
  }
}

/**
 * Safe JNI-backed reader wrapper for LibreDWG (`cad-core/src/main/cpp/dwg_jni.cpp`).
 * Checks header magic, DWG version compatibility (including AC1021 guard), and max file size
 * before invoking the isolated native wrapper. Falls back safely when `libmpcad_dwg.so` or
 * LibreDWG is not compiled into the build.
 */
class LibreDwgNativeReader(
  override val maxFileSizeBytes: Long = DEFAULT_MAX_DIRECT_BYTES,
) : DwgReader {
  override val adapterName: String
    get() = if (DwgNativeBridge.isLibreDwgEnabled) {
      "LibreDWG JNI Wrapper (${DwgNativeBridge.backendVersion()})"
    } else {
      "MpCAD DWG Köprüsü (Native LibreDWG Kapalı)"
    }

  override val supportsNativeGeometry: Boolean
    get() = DwgNativeBridge.isLibreDwgEnabled

  override suspend fun read(
    inputStream: InputStream,
    fileName: String,
    sourceUri: String,
    fileSizeBytes: Long,
  ): DwgParseResult = withContext(Dispatchers.IO) {
    val header = inspectHeaderBytes(inputStream, fileName) ?: return@withContext DwgParseResult.Corrupted(
      fileName = fileName,
      errorCode = DwgErrorCode.CORRUPT_HEADER,
      reason = "Dosya geçerli bir DWG başlığı içermiyor (6 bayttan kısa).",
    )
    evaluateHeaderAndReport(header, fileName, sourceUri, fileSizeBytes)
  }

  override suspend fun readFile(
    filePath: String,
    fileName: String,
    sourceUri: String,
    fileSizeBytes: Long,
    headerBytes: ByteArray,
  ): DwgParseResult = withContext(Dispatchers.IO) {
    val headerCheck = evaluateHeaderOnly(headerBytes, fileName)
    if (headerCheck != null) return@withContext headerCheck

    val magic = String(headerBytes, 0, 6, Charsets.US_ASCII)
    val hexPreview = headerBytes.take(16).joinToString(" ") { String.format("%02X", it) }
    val version = DwgVersion.fromHeader(magic)

    if (fileSizeBytes > maxFileSizeBytes) {
      return@withContext DwgParseResult.FileTooLarge(
        fileName = fileName,
        sourceUri = sourceUri,
        version = version,
        rawHeaderCode = magic,
        headerHexPreview = hexPreview,
        fileSizeBytes = fileSizeBytes,
        maxSupportedBytes = maxFileSizeBytes,
        adapterName = adapterName,
        reason = "DWG dosyası doğrudan native ayrıştırma limitini (${maxFileSizeBytes / (1024 * 1024)} MB) aşıyor.",
        recommendedActions = DefaultDwgInspector.DEFAULT_RECOMMENDATIONS,
      )
    }

    if (!version.supportsDirectFallback) {
      return@withContext DwgParseResult.UnsupportedOrFailed(
        fileName = fileName,
        sourceUri = sourceUri,
        version = version,
        rawHeaderCode = magic,
        headerHexPreview = hexPreview,
        fileSizeBytes = fileSizeBytes,
        errorCode = DwgErrorCode.UNSUPPORTED_VERSION,
        adapterName = adapterName,
        reason = "$magic (${version.releaseLabel}) sürümü güvenli uyumluluk koruması nedeniyle doğrudan çözümlenmiyor.",
        licenseNote = DefaultDwgInspector.LICENSE_NOTE,
        recommendedActions = DefaultDwgInspector.DEFAULT_RECOMMENDATIONS,
      )
    }

    if (!DwgNativeBridge.isLibreDwgEnabled) {
      return@withContext DwgParseResult.UnsupportedOrFailed(
        fileName = fileName,
        sourceUri = sourceUri,
        version = version,
        rawHeaderCode = magic,
        headerHexPreview = hexPreview,
        fileSizeBytes = fileSizeBytes,
        errorCode = DwgErrorCode.NATIVE_LIBRARY_DISABLED,
        adapterName = adapterName,
        reason = "$magic (${version.releaseLabel}) algılandı; ancak native LibreDWG köprüsü (${DwgNativeBridge.LIBRARY_NAME}) bu derlemede etkin değil.",
        licenseNote = DefaultDwgInspector.LICENSE_NOTE,
        recommendedActions = DefaultDwgInspector.DEFAULT_RECOMMENDATIONS,
      )
    }

    val startNs = System.nanoTime()
    val sink = CadDocumentSinkBuilder(fileName, sourceUri, fileSizeBytes)
    if (version.isExperimental) {
      sink.onSummary(unsupportedSkipped = 0, proxySkipped = 0, isExperimentalPartial = true)
    }
    val errorCode = DwgNativeBridge.parseFile(filePath, maxFileSizeBytes, sink)
    if (errorCode != DwgErrorCode.OK) {
      return@withContext DwgParseResult.UnsupportedOrFailed(
        fileName = fileName,
        sourceUri = sourceUri,
        version = version,
        rawHeaderCode = magic,
        headerHexPreview = hexPreview,
        fileSizeBytes = fileSizeBytes,
        errorCode = errorCode,
        adapterName = adapterName,
        reason = "Native DWG ayrıştırma güvenli hata kodu döndürdü: ${errorCode.label} (kod ${errorCode.nativeCode}).",
        licenseNote = DefaultDwgInspector.LICENSE_NOTE,
        recommendedActions = DefaultDwgInspector.DEFAULT_RECOMMENDATIONS,
      )
    }

    val durationMs = (System.nanoTime() - startNs) / 1_000_000L
    val doc = sink.buildDocument(durationMs, versionLabel = magic)
    DwgParseResult.Success(
      document = doc,
      version = version,
      rawHeaderCode = magic,
      entityCounts = sink.counts(),
      adapterName = adapterName,
      warnings = doc.metadata.warnings,
    )
  }

  private fun evaluateHeaderAndReport(
    header: ByteArray,
    fileName: String,
    sourceUri: String,
    fileSizeBytes: Long,
  ): DwgParseResult {
    val corrupt = evaluateHeaderOnly(header, fileName)
    if (corrupt != null) return corrupt

    val magic = String(header, 0, 6, Charsets.US_ASCII)
    val hexPreview = header.take(16).joinToString(" ") { String.format("%02X", it) }
    val version = DwgVersion.fromHeader(magic)

    if (fileSizeBytes > maxFileSizeBytes) {
      return DwgParseResult.FileTooLarge(
        fileName = fileName,
        sourceUri = sourceUri,
        version = version,
        rawHeaderCode = magic,
        headerHexPreview = hexPreview,
        fileSizeBytes = fileSizeBytes,
        maxSupportedBytes = maxFileSizeBytes,
        adapterName = adapterName,
        reason = "DWG dosyası mobil cihazda doğrudan native ayrıştırma limitini (${maxFileSizeBytes / (1024 * 1024)} MB) aşıyor. Büyük paftalar için DXF veya Vektörel PDF önerilir.",
        recommendedActions = DefaultDwgInspector.DEFAULT_RECOMMENDATIONS,
      )
    }

    val nativeHeaderCode = DwgNativeBridge.inspectHeader(header)
    val effectiveCode = when {
      !version.supportsDirectFallback -> DwgErrorCode.UNSUPPORTED_VERSION
      nativeHeaderCode == DwgErrorCode.OK && !DwgNativeBridge.isLibreDwgEnabled -> DwgErrorCode.NATIVE_LIBRARY_DISABLED
      else -> nativeHeaderCode
    }

    val reason = when (effectiveCode) {
      DwgErrorCode.UNSUPPORTED_VERSION ->
        "$magic (${version.releaseLabel}) sürümü doğrudan DWG köprüsünde güvenli olarak desteklenmiyor (hata kodu: ${effectiveCode.nativeCode})."
      DwgErrorCode.NATIVE_LIBRARY_DISABLED ->
        if (version.isExperimental) {
          "$magic (${version.releaseLabel}) deneysel/kısmi yükleme moduna alındı; ancak native LibreDWG köprüsü bu derlemede aktif değil."
        } else {
          "$magic (${version.releaseLabel}) başlığı doğrulandı. Native LibreDWG köprüsü bu derlemede aktif olmadığı için geometri okunamıyor."
        }
      else ->
        "DWG dosyası doğrudan çözümlenemedi: ${effectiveCode.label} (kod: ${effectiveCode.nativeCode})."
    }

    return DwgParseResult.UnsupportedOrFailed(
      fileName = fileName,
      sourceUri = sourceUri,
      version = version,
      rawHeaderCode = magic,
      headerHexPreview = hexPreview,
      fileSizeBytes = fileSizeBytes,
      errorCode = effectiveCode,
      adapterName = adapterName,
      reason = reason,
      licenseNote = DefaultDwgInspector.LICENSE_NOTE,
      recommendedActions = DefaultDwgInspector.DEFAULT_RECOMMENDATIONS,
    )
  }

  private fun evaluateHeaderOnly(header: ByteArray, fileName: String): DwgParseResult.Corrupted? {
    if (header.size < 6) {
      return DwgParseResult.Corrupted(
        fileName = fileName,
        errorCode = DwgErrorCode.CORRUPT_HEADER,
        reason = "Dosya geçerli bir DWG başlığı içermiyor (${header.size} bayt okundu).",
      )
    }
    val magic = String(header, 0, 6, Charsets.US_ASCII)
    if (!magic.startsWith("AC10")) {
      return DwgParseResult.Corrupted(
        fileName = fileName,
        errorCode = DwgErrorCode.CORRUPT_HEADER,
        reason = "Beklenen 'AC10xx' DWG imzası bulunamadı (okunan: '$magic'). Dosya bozuk veya farklı bir formatta olabilir.",
      )
    }
    return null
  }

  private fun inspectHeaderBytes(inputStream: InputStream, fileName: String): ByteArray? {
    val buffer = ByteArray(32)
    val bytesRead = inputStream.use { it.read(buffer) }
    if (bytesRead <= 0) return null
    return buffer.copyOf(bytesRead)
  }

  companion object {
    /** Configurable direct native DWG safety limit (120 MB) to allow 88 MB+ structural sheets. */
    const val DEFAULT_MAX_DIRECT_BYTES: Long = 120L * 1024L * 1024L
  }
}

/**
 * Default pure-Kotlin GPL-free DWG header inspector kept in `:cad-core`.
 */
class DefaultDwgInspector(
  override val maxFileSizeBytes: Long = LibreDwgNativeReader.DEFAULT_MAX_DIRECT_BYTES,
) : DwgReader {
  override val adapterName: String = "MpCAD DWG Header Inspector (GPL-Free)"
  override val supportsNativeGeometry: Boolean = false

  override suspend fun read(
    inputStream: InputStream,
    fileName: String,
    sourceUri: String,
    fileSizeBytes: Long,
  ): DwgParseResult = withContext(Dispatchers.IO) {
    val buffer = ByteArray(32)
    val bytesRead = inputStream.use { it.read(buffer) }
    if (bytesRead < 6) {
      return@withContext DwgParseResult.Corrupted(
        fileName = fileName,
        errorCode = DwgErrorCode.CORRUPT_HEADER,
        reason = "Dosya geçerli bir DWG başlığı içermiyor ($bytesRead bayt okundu).",
      )
    }

    val magic = String(buffer, 0, 6, Charsets.US_ASCII)
    val hexPreview = buffer.take(bytesRead.coerceAtMost(16))
      .joinToString(" ") { String.format("%02X", it) }

    if (!magic.startsWith("AC10")) {
      return@withContext DwgParseResult.Corrupted(
        fileName = fileName,
        errorCode = DwgErrorCode.CORRUPT_HEADER,
        reason = "Beklenen 'AC10xx' DWG imzası bulunamadı (okunan: '$magic'). Dosya bozuk veya farklı bir formatta olabilir.",
      )
    }

    val version = DwgVersion.fromHeader(magic)
    if (fileSizeBytes > maxFileSizeBytes) {
      return@withContext DwgParseResult.FileTooLarge(
        fileName = fileName,
        sourceUri = sourceUri,
        version = version,
        rawHeaderCode = magic,
        headerHexPreview = hexPreview,
        fileSizeBytes = fileSizeBytes,
        maxSupportedBytes = maxFileSizeBytes,
        adapterName = adapterName,
        reason = "Dosya boyutu doğrudan inceleme/dönüştürme sınırını aşıyor.",
        recommendedActions = DEFAULT_RECOMMENDATIONS,
      )
    }

    DwgParseResult.UnsupportedOrFailed(
      fileName = fileName,
      sourceUri = sourceUri,
      version = version,
      rawHeaderCode = magic,
      headerHexPreview = hexPreview,
      fileSizeBytes = fileSizeBytes,
      errorCode = if (!version.supportsDirectFallback) DwgErrorCode.UNSUPPORTED_VERSION else DwgErrorCode.NATIVE_LIBRARY_DISABLED,
      adapterName = adapterName,
      reason = "DWG kapalı ve sürümlü bir ikili (binary) formattır. $magic (${version.releaseLabel}) geometrisi doğrudan çekirdek motor tarafından çözümlenemiyor.",
      licenseNote = LICENSE_NOTE,
      recommendedActions = DEFAULT_RECOMMENDATIONS,
    )
  }

  companion object {
    const val LICENSE_NOTE =
      "Lisans uyumluluğu nedeniyle GPL-3.0 LibreDWG kaynak kodu varsayılan çekirdeğe gömülmemiştir. İsteğe bağlı C++/JNI sarmalayıcı (`cad-core/src/main/cpp`) izole biçimde tutulur."

    val DEFAULT_RECOMMENDATIONS = listOf(
      "Native LibreDWG (arm64-v8a) içeren derleme ile DWG dosyalarını doğrudan açabilirsiniz.",
      "AC1021 (AutoCAD 2007–2009) dosyaları deneysel/kısmi modda yüklenir; desteklenmeyen veya proxy nesneler çizimi durdurmadan raporlanır.",
      "Alternatif olarak AutoCAD / LibreCAD ile ASCII DXF olarak kaydedip açabilirsiniz.",
    )
  }
}

/**
 * Registry managing pluggable [DwgReader] adapters without modifying `:cad-core` or `:renderer-gl`.
 */
object DwgReaderRegistry {
  private val readers = mutableListOf<DwgReader>(
    LibreDwgNativeReader(),
    DefaultDwgInspector(),
  )

  fun register(reader: DwgReader) {
    readers.add(0, reader)
  }

  fun activeReader(): DwgReader = readers.first()

  fun registeredAdapters(): List<DwgReader> = readers.toList()
}
