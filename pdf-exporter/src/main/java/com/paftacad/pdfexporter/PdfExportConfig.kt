package com.paftacad.pdfexporter

import com.paftacad.cadcore.CadDocument
import com.paftacad.cadcore.RectD
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

enum class PdfExportMode(val label: String, val subtitle: String) {
  SINGLE_STRIP(
    "Tek Parça Vektörel PDF",
    "20m şerit paftayı tek bir panoramik vektör sayfaya sığdırır.",
  ),
  TILED_SHEETS(
    "Pafta Pafta Bölünmüş PDF",
    "Uzun şerit paftayı bindirmeli (ek yerli) ardışık sayfalara böler.",
  ),
}

enum class PdfPaperSize(
  val label: String,
  val widthPt: Int,
  val heightPt: Int,
) {
  A4("A4 Yatay", 842, 595),
  A3("A3 Yatay", 1191, 842),
  A1("A1 Yatay", 2384, 1684),
  A0("A0 Yatay", 3370, 2384),
  CUSTOM_STRIP("Özel Şerit (Panorama)", 4200, 620),
}

enum class PdfColorMode(val label: String) {
  ORIGINAL_LIGHT("Renkli (Kağıt Uyumlu)"),
  MONOCHROME("Siyah-Beyaz Teknik"),
  BLUEPRINT("Blueprint"),
}

data class PdfExportConfig(
  val mode: PdfExportMode = PdfExportMode.TILED_SHEETS,
  val paperSize: PdfPaperSize = PdfPaperSize.A3,
  val colorMode: PdfColorMode = PdfColorMode.ORIGINAL_LIGHT,
  val overlapPercent: Int = 8,
  val exportVisibleLayersOnly: Boolean = true,
  val includeTitleBlock: Boolean = true,
)

data class SheetSlice(
  val pageIndex: Int,
  val totalPages: Int,
  val worldRect: RectD,
  val pageWidthPt: Int,
  val pageHeightPt: Int,
  val drawableLeftPt: Float,
  val drawableTopPt: Float,
  val drawableWidthPt: Float,
  val drawableHeightPt: Float,
  val scalePtPerWorldUnit: Double,
  val approximateScaleDenom: Int,
  val hasLeftMatchLine: Boolean,
  val hasRightMatchLine: Boolean,
)

data class ExportProgress(
  val currentPage: Int,
  val totalPages: Int,
  val entitiesWritten: Int,
  val statusText: String,
)

data class ExportResult(
  val pageCount: Int,
  val totalEntitiesExported: Int,
  val bytesWritten: Long,
  val approximateScaleLabel: String,
  val durationMs: Long,
)

/**
 * Pure geometry planner computing PDF page dimensions, sheet slices, overlap match lines,
 * and engineering scale denominators (e.g., 1:50) for 20-meter structural strips.
 */
object PdfSheetPlanner {
  const val MARGIN_PT = 28f
  const val TITLE_BLOCK_HEIGHT_PT = 40f
  private const val PT_PER_METER = 2834.64567 // 72 pt / 0.0254 m

  fun planSheets(document: CadDocument, config: PdfExportConfig): List<SheetSlice> {
    val bounds = if (document.bounds.isEmpty) {
      RectD(0.0, 0.0, 20000.0, 2400.0)
    } else {
      document.bounds.expand(document.bounds.height * 0.06)
    }

    val metersPerUnit = document.metadata.units.metersPerUnit

    return when (config.mode) {
      PdfExportMode.SINGLE_STRIP -> {
        val aspect = (bounds.width / max(bounds.height, 1.0)).coerceIn(0.5, 18.0)
        val (pageW, pageH) = if (config.paperSize == PdfPaperSize.CUSTOM_STRIP) {
          val targetH = 680
          val innerH = targetH - MARGIN_PT * 2 - if (config.includeTitleBlock) TITLE_BLOCK_HEIGHT_PT else 0f
          val computedW = (innerH * aspect + MARGIN_PT * 2).roundToInt().coerceIn(842, 11800)
          computedW to targetH
        } else {
          config.paperSize.widthPt to config.paperSize.heightPt
        }
        val titleReserve = if (config.includeTitleBlock) TITLE_BLOCK_HEIGHT_PT else 0f
        val drawW = pageW - MARGIN_PT * 2
        val drawH = pageH - MARGIN_PT * 2 - titleReserve
        val scale = minOf(drawW / max(bounds.width, 1.0), drawH / max(bounds.height, 1.0))
        val approxDenom = computeScaleDenominator(scale, metersPerUnit)

        listOf(
          SheetSlice(
            pageIndex = 0,
            totalPages = 1,
            worldRect = bounds,
            pageWidthPt = pageW,
            pageHeightPt = pageH,
            drawableLeftPt = MARGIN_PT,
            drawableTopPt = MARGIN_PT,
            drawableWidthPt = drawW,
            drawableHeightPt = drawH,
            scalePtPerWorldUnit = scale,
            approximateScaleDenom = approxDenom,
            hasLeftMatchLine = false,
            hasRightMatchLine = false,
          ),
        )
      }

      PdfExportMode.TILED_SHEETS -> {
        val basePaper = if (config.paperSize == PdfPaperSize.CUSTOM_STRIP) PdfPaperSize.A3 else config.paperSize
        val pageW = basePaper.widthPt
        val pageH = basePaper.heightPt
        val titleReserve = if (config.includeTitleBlock) TITLE_BLOCK_HEIGHT_PT else 0f
        val drawW = pageW - MARGIN_PT * 2
        val drawH = pageH - MARGIN_PT * 2 - titleReserve

        // Match full drawing height cleanly across each consecutive sheet
        val scaleByHeight = drawH / max(bounds.height, 1.0)
        val sliceWorldWidth = drawW / max(scaleByHeight, 1e-6)
        val overlapFraction = (config.overlapPercent.coerceIn(0, 25)) / 100.0
        val advanceWorldWidth = max(sliceWorldWidth * (1.0 - overlapFraction), sliceWorldWidth * 0.5)

        val sheetCount = if (bounds.width <= sliceWorldWidth) {
          1
        } else {
          ceil((bounds.width - sliceWorldWidth) / advanceWorldWidth).toInt() + 1
        }.coerceIn(1, 30)

        val approxDenom = computeScaleDenominator(scaleByHeight, metersPerUnit)

        (0 until sheetCount).map { idx ->
          val minX = bounds.minX + idx * advanceWorldWidth
          val maxX = minX + sliceWorldWidth
          SheetSlice(
            pageIndex = idx,
            totalPages = sheetCount,
            worldRect = RectD(minX, bounds.minY, maxX, bounds.maxY),
            pageWidthPt = pageW,
            pageHeightPt = pageH,
            drawableLeftPt = MARGIN_PT,
            drawableTopPt = MARGIN_PT,
            drawableWidthPt = drawW,
            drawableHeightPt = drawH,
            scalePtPerWorldUnit = scaleByHeight,
            approximateScaleDenom = approxDenom,
            hasLeftMatchLine = idx > 0,
            hasRightMatchLine = idx < sheetCount - 1,
          )
        }
      }
    }
  }

  private fun computeScaleDenominator(ptPerWorldUnit: Double, metersPerWorldUnit: Double): Int {
    val ptPerMeterOnPaper = ptPerWorldUnit / max(metersPerWorldUnit, 1e-6)
    if (ptPerMeterOnPaper <= 0.0) return 100
    return (PT_PER_METER / ptPerMeterOnPaper).roundToInt().coerceIn(1, 10000)
  }
}
