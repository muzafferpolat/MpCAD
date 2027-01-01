package com.paftacad.cadcore

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * Known AutoCAD DWG binary header magic codes.
 * Reference: public AutoCAD version header identifiers (AC1009..AC1032).
 */
enum class DwgVersion(val code: String, val releaseLabel: String) {
  R11_R12("AC1009", "AutoCAD R11 / R12"),
  R13("AC1012", "AutoCAD R13"),
  R14("AC1014", "AutoCAD R14"),
  R2000("AC1015", "AutoCAD 2000–2002"),
  R2004("AC1018", "AutoCAD 2004–2006"),
  R2007("AC1021", "AutoCAD 2007–2009"),
  R2010("AC1024", "AutoCAD 2010–2012"),
  R2013("AC1027", "AutoCAD 2013–2017"),
  R2018("AC1032", "AutoCAD 2018–2025"),
  UNKNOWN("BİLİNMİYOR", "Tanımlanamayan DWG Sürümü");

  companion object {
    fun fromHeader(code: String): DwgVersion {
      return entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: UNKNOWN
    }
  }
}

sealed class DwgInspectionResult {
  data class Supported(val document: CadDocument) : DwgInspectionResult()

  data class UnsupportedFormat(
    val fileName: String,
    val sourceUri: String,
    val version: DwgVersion,
    val rawHeaderCode: String,
    val headerHexPreview: String,
    val fileSizeBytes: Long,
    val reason: String,
    val licenseNote: String,
    val recommendedActions: List<String>,
  ) : DwgInspectionResult()

  data class Corrupted(
    val fileName: String,
    val reason: String,
  ) : DwgInspectionResult()
}

/**
 * Modular GPL-free DWG reader contract.
 * External native or server-backed adapters can implement this interface without embedding
 * GPL-3.0 libraries inside :cad-core.
 */
interface DwgReader {
  val adapterName: String
  val supportsNativeGeometry: Boolean
  suspend fun read(
    inputStream: InputStream,
    fileName: String,
    sourceUri: String,
    fileSizeBytes: Long,
  ): DwgInspectionResult
}

/**
 * Default safe DWG inspector shipped in :cad-core.
 * Performs real binary header reading to report the exact DWG version honestly and guide the user
 * to DXF/PDF conversion workflows without silent crashes or GPL-3.0 lock-in.
 */
class DefaultDwgInspector : DwgReader {
  override val adapterName: String = "MpCAD DWG Header Inspector (GPL-Free)"
  override val supportsNativeGeometry: Boolean = false

  override suspend fun read(
    inputStream: InputStream,
    fileName: String,
    sourceUri: String,
    fileSizeBytes: Long,
  ): DwgInspectionResult = withContext(Dispatchers.IO) {
    val buffer = ByteArray(32)
    val bytesRead = inputStream.use { it.read(buffer) }
    if (bytesRead < 6) {
      return@withContext DwgInspectionResult.Corrupted(
        fileName = fileName,
        reason = "Dosya geçerli bir DWG başlığı içermiyor ($bytesRead bayt okundu).",
      )
    }

    val magic = String(buffer, 0, 6, Charsets.US_ASCII)
    val hexPreview = buffer.take(bytesRead.coerceAtMost(16))
      .joinToString(" ") { String.format("%02X", it) }

    if (!magic.startsWith("AC10")) {
      return@withContext DwgInspectionResult.Corrupted(
        fileName = fileName,
        reason = "Beklenen 'AC10xx' DWG imzası bulunamadı (okunan: '$magic'). Dosya bozuk veya farklı bir formatta olabilir.",
      )
    }

    val version = DwgVersion.fromHeader(magic)
    DwgInspectionResult.UnsupportedFormat(
      fileName = fileName,
      sourceUri = sourceUri,
      version = version,
      rawHeaderCode = magic,
      headerHexPreview = hexPreview,
      fileSizeBytes = fileSizeBytes,
      reason = "DWG kapalı ve sürümlü bir ikili (binary) formattır. $magic (${version.releaseLabel}) geometrisi doğrudan çekirdek motor tarafından çözümlenemiyor.",
      licenseNote = "Lisans uyumluluğu (Apache/Play Dağıtım) nedeniyle LibreDWG (GPL-3.0) gibi kütüphaneler varsayılan çekirdeğe gömülmemiştir. İsteğe bağlı adaptörler DwgReader arayüzü üzerinden takılabilir.",
      recommendedActions = listOf(
        "Çizimi AutoCAD / LibreCAD / ODA File Converter ile ASCII DXF (R2013/2018) veya Vektörel PDF formatına dönüştürüp açın.",
        "20 metrelik statik paftalarda DXF aktarımı sırasında birim (\$INSUNITS) değerini mm veya cm olarak koruyun.",
        "Harici bir dönüştürücü uygulamanız varsa DWG dosyasını doğrudan paylaşım menüsünden yönlendirin.",
      ),
    )
  }
}

/**
 * Registry allowing optional plug-in DwgReader adapters without changing :cad-core or :app.
 */
object DwgReaderRegistry {
  private val readers = mutableListOf<DwgReader>(DefaultDwgInspector())

  fun register(reader: DwgReader) {
    readers.add(0, reader)
  }

  fun activeReader(): DwgReader = readers.first()

  fun registeredAdapters(): List<DwgReader> = readers.toList()
}
