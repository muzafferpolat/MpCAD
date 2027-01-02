package com.paftacad.pdfexporter

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.paftacad.cadcore.AciColors
import com.paftacad.cadcore.CadDocument
import com.paftacad.cadcore.CadEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.OutputStream
import kotlin.math.abs

/**
 * Pure vector PDF exporter backed by Android's native PdfDocument.
 * Writes actual geometric primitives (lines, polylines, arcs, circles, text) into the PDF
 * content stream — zero raster screenshots.
 */
class VectorPdfExporter {
  suspend fun export(
    document: CadDocument,
    visibleLayers: Set<String>,
    config: PdfExportConfig,
    outputStream: OutputStream,
    onProgress: ((ExportProgress) -> Unit)? = null,
  ): ExportResult = withContext(Dispatchers.IO) {
    val startNs = System.nanoTime()
    val slices = PdfSheetPlanner.planSheets(document, config)
    val pdfDoc = PdfDocument()
    var totalEntitiesExported = 0

    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.STROKE
      strokeCap = Paint.Cap.ROUND
      strokeJoin = Paint.Join.ROUND
    }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.FILL
      typeface = Typeface.MONOSPACE
    }
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.STROKE
      strokeWidth = 1.2f
    }
    val matchLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.STROKE
      strokeWidth = 0.8f
      pathEffect = DashPathEffect(floatArrayOf(6f, 4f), 0f)
    }

    val isBlueprint = config.colorMode == PdfColorMode.BLUEPRINT
    val bgColor = if (isBlueprint) Color.rgb(12, 42, 74) else Color.WHITE
    val frameColor = if (isBlueprint) Color.rgb(165, 210, 248) else Color.rgb(25, 38, 56)
    val subtleTextColor = if (isBlueprint) Color.rgb(185, 220, 250) else Color.rgb(75, 92, 112)

    val reusablePath = Path()
    val reusableArcRect = RectF()
    val activeLayers = if (config.exportVisibleLayersOnly && visibleLayers.isNotEmpty()) {
      visibleLayers
    } else {
      document.layers.keys
    }

    try {
      for (slice in slices) {
        currentCoroutineContext().ensureActive()
        onProgress?.invoke(
          ExportProgress(
            currentPage = slice.pageIndex + 1,
            totalPages = slice.totalPages,
            entitiesWritten = totalEntitiesExported,
            statusText = "Pafta ${slice.pageIndex + 1}/${slice.totalPages} vektör çiziliyor…",
          ),
        )

        val pageInfo = PdfDocument.PageInfo.Builder(
          slice.pageWidthPt,
          slice.pageHeightPt,
          slice.pageIndex + 1,
        ).create()
        val page = pdfDoc.startPage(pageInfo)
        val canvas = page.canvas

        // Page background
        canvas.drawColor(bgColor)

        // Outer sheet border
        borderPaint.color = frameColor
        canvas.drawRect(
          slice.drawableLeftPt - 6f,
          slice.drawableTopPt - 6f,
          slice.drawableLeftPt + slice.drawableWidthPt + 6f,
          slice.drawableTopPt + slice.drawableHeightPt + 6f,
          borderPaint,
        )

        // Clip drawing area to exact sheet window
        canvas.save()
        canvas.clipRect(
          slice.drawableLeftPt,
          slice.drawableTopPt,
          slice.drawableLeftPt + slice.drawableWidthPt,
          slice.drawableTopPt + slice.drawableHeightPt,
        )

        val scale = slice.scalePtPerWorldUnit
        val worldCenterX = slice.worldRect.centerX
        val worldCenterY = slice.worldRect.centerY
        val drawCenterX = slice.drawableLeftPt + slice.drawableWidthPt * 0.5f
        val drawCenterY = slice.drawableTopPt + slice.drawableHeightPt * 0.5f

        fun toPageX(wx: Double): Float = (drawCenterX + (wx - worldCenterX) * scale).toFloat()
        fun toPageY(wy: Double): Float = (drawCenterY - (wy - worldCenterY) * scale).toFloat()

        // Query ONLY entities intersecting this sheet from the Quadtree!
        val sheetEntities = document.spatialIndex.query(slice.worldRect)
        var pageEntities = 0

        for (entity in sheetEntities) {
          if (entity.layer !in activeLayers) continue
          val resolvedAci = document.resolveAciColor(entity)
          val entityColor = when (config.colorMode) {
            PdfColorMode.ORIGINAL_LIGHT -> AciColors.toArgb(resolvedAci, darkBackground = false)
            PdfColorMode.MONOCHROME -> AciColors.toMonochrome(darkBackground = false)
            PdfColorMode.BLUEPRINT -> AciColors.toBlueprintColor(resolvedAci)
          }

          strokePaint.color = entityColor
          strokePaint.strokeWidth = when {
            entity is CadEntity.HatchLine -> 0.25f
            entity.layer.contains("BETON", ignoreCase = true) ||
              entity.layer.contains("KOLON", ignoreCase = true) -> 0.9f
            entity.layer.contains("DONATI", ignoreCase = true) -> 0.7f
            else -> 0.45f
          }

          when (entity) {
            is CadEntity.Line -> {
              canvas.drawLine(
                toPageX(entity.start.x),
                toPageY(entity.start.y),
                toPageX(entity.end.x),
                toPageY(entity.end.y),
                strokePaint,
              )
            }
            is CadEntity.HatchLine -> {
              canvas.drawLine(
                toPageX(entity.start.x),
                toPageY(entity.start.y),
                toPageX(entity.end.x),
                toPageY(entity.end.y),
                strokePaint,
              )
            }
            is CadEntity.HatchFill -> {
              val pts = entity.loop
              if (pts.size >= 3) {
                reusablePath.reset()
                reusablePath.moveTo(toPageX(pts[0].x), toPageY(pts[0].y))
                for (i in 1 until pts.size) {
                  reusablePath.lineTo(toPageX(pts[i].x), toPageY(pts[i].y))
                }
                reusablePath.close()
                val oldStyle = strokePaint.style
                val oldAlpha = strokePaint.alpha
                if (entity.isSolidFill) {
                  strokePaint.style = Paint.Style.FILL
                  strokePaint.alpha = 110
                  canvas.drawPath(reusablePath, strokePaint)
                }
                strokePaint.style = Paint.Style.STROKE
                strokePaint.alpha = 150
                canvas.drawPath(reusablePath, strokePaint)
                strokePaint.style = oldStyle
                strokePaint.alpha = oldAlpha
              }
            }
            is CadEntity.Polyline -> {
              val pts = entity.points
              if (pts.size >= 2) {
                reusablePath.reset()
                reusablePath.moveTo(toPageX(pts[0].x), toPageY(pts[0].y))
                for (i in 1 until pts.size) {
                  reusablePath.lineTo(toPageX(pts[i].x), toPageY(pts[i].y))
                }
                if (entity.closed) reusablePath.close()
                canvas.drawPath(reusablePath, strokePaint)
              }
            }
            is CadEntity.Circle -> {
              val rPt = (entity.radius * scale).toFloat()
              if (rPt > 0.2f) {
                canvas.drawCircle(toPageX(entity.center.x), toPageY(entity.center.y), rPt, strokePaint)
              }
            }
            is CadEntity.Arc -> {
              val rPt = (entity.radius * scale).toFloat()
              if (rPt > 0.2f) {
                val cx = toPageX(entity.center.x)
                val cy = toPageY(entity.center.y)
                reusableArcRect.set(cx - rPt, cy - rPt, cx + rPt, cy + rPt)
                var sweep = entity.endAngleDeg - entity.startAngleDeg
                if (sweep <= 0.0) sweep += 360.0
                // Invert angles for Android Canvas Y-down axis
                canvas.drawArc(
                  reusableArcRect,
                  -entity.startAngleDeg.toFloat(),
                  -sweep.toFloat(),
                  false,
                  strokePaint,
                )
              }
            }
            is CadEntity.Text -> {
              val hPt = (entity.height * scale).toFloat().coerceAtLeast(2.2f)
              textPaint.color = entityColor
              textPaint.textSize = hPt
              val tx = toPageX(entity.position.x)
              val ty = toPageY(entity.position.y)
              canvas.save()
              canvas.translate(tx, ty)
              if (entity.rotationDeg != 0.0) {
                canvas.rotate(-entity.rotationDeg.toFloat())
              }
              canvas.drawText(entity.text, 0f, 0f, textPaint)
              canvas.restore()
            }
            is CadEntity.Point -> {
              val px = toPageX(entity.location.x)
              val py = toPageY(entity.location.y)
              canvas.drawCircle(px, py, 0.8f, strokePaint)
            }
            is CadEntity.Insert -> {
              val px = toPageX(entity.position.x)
              val py = toPageY(entity.position.y)
              val r = 2.4f
              canvas.drawLine(px - r, py, px + r, py, strokePaint)
              canvas.drawLine(px, py - r, px, py + r, strokePaint)
              canvas.drawCircle(px, py, r * 0.6f, strokePaint)
            }
          }
          pageEntities++
        }

        canvas.restore()

        // Match-lines (EK YERİ) for tiled 20m strips
        matchLinePaint.color = if (isBlueprint) Color.rgb(252, 211, 77) else Color.rgb(180, 83, 9)
        if (slice.hasLeftMatchLine) {
          val mx = slice.drawableLeftPt + 2f
          canvas.drawLine(mx, slice.drawableTopPt, mx, slice.drawableTopPt + slice.drawableHeightPt, matchLinePaint)
          drawMatchLabel(canvas, mx + 6f, slice.drawableTopPt + 14f, "← EK YERİ (Pafta ${slice.pageIndex})", textPaint, matchLinePaint.color)
        }
        if (slice.hasRightMatchLine) {
          val mx = slice.drawableLeftPt + slice.drawableWidthPt - 2f
          canvas.drawLine(mx, slice.drawableTopPt, mx, slice.drawableTopPt + slice.drawableHeightPt, matchLinePaint)
          drawMatchLabel(canvas, mx - 96f, slice.drawableTopPt + 14f, "EK YERİ (Pafta ${slice.pageIndex + 2}) →", textPaint, matchLinePaint.color)
        }

        // Engineering Title Block
        if (config.includeTitleBlock) {
          drawTitleBlock(
            canvas = canvas,
            document = document,
            slice = slice,
            visibleLayerCount = activeLayers.size,
            pageEntities = pageEntities,
            frameColor = frameColor,
            textColor = subtleTextColor,
            borderPaint = borderPaint,
            textPaint = textPaint,
          )
        }

        pdfDoc.finishPage(page)
        totalEntitiesExported += pageEntities
      }

      onProgress?.invoke(
        ExportProgress(
          currentPage = slices.size,
          totalPages = slices.size,
          entitiesWritten = totalEntitiesExported,
          statusText = "PDF akışı diske yazılıyor…",
        ),
      )

      val countingStream = CountingOutputStream(outputStream)
      pdfDoc.writeTo(countingStream)
      countingStream.flush()

      val durationMs = (System.nanoTime() - startNs) / 1_000_000L
      val approxDenom = slices.firstOrNull()?.approximateScaleDenom ?: 50
      ExportResult(
        pageCount = slices.size,
        totalEntitiesExported = totalEntitiesExported,
        bytesWritten = countingStream.bytesWritten,
        approximateScaleLabel = "≈ 1:$approxDenom",
        durationMs = durationMs,
      )
    } finally {
      pdfDoc.close()
    }
  }

  private fun drawMatchLabel(
    canvas: Canvas,
    x: Float,
    y: Float,
    label: String,
    paint: Paint,
    color: Int,
  ) {
    paint.color = color
    paint.textSize = 7.5f
    canvas.drawText(label, x, y, paint)
  }

  private fun drawTitleBlock(
    canvas: Canvas,
    document: CadDocument,
    slice: SheetSlice,
    visibleLayerCount: Int,
    pageEntities: Int,
    frameColor: Int,
    textColor: Int,
    borderPaint: Paint,
    textPaint: Paint,
  ) {
    val top = slice.drawableTopPt + slice.drawableHeightPt + 8f
    val bottom = top + PdfSheetPlanner.TITLE_BLOCK_HEIGHT_PT - 6f
    val left = slice.drawableLeftPt - 6f
    val right = slice.drawableLeftPt + slice.drawableWidthPt + 6f

    borderPaint.color = frameColor
    borderPaint.strokeWidth = 0.8f
    canvas.drawRect(left, top, right, bottom, borderPaint)

    textPaint.color = textColor
    textPaint.textSize = 8.5f
    textPaint.isFakeBoldText = true
    canvas.drawText(
      "PAFTA ${slice.pageIndex + 1} / ${slice.totalPages}  •  ${document.name}",
      left + 10f,
      top + 13f,
      textPaint,
    )

    textPaint.isFakeBoldText = false
    textPaint.textSize = 7.2f
    val infoLine = "Ölçek: ≈ 1:${slice.approximateScaleDenom}  |  Boyut: ${"%.2f".format(document.metadata.widthMeters)}m × ${"%.2f".format(document.metadata.heightMeters)}m  |  Katman: $visibleLayerCount  |  Nesne: $pageEntities  |  Vektörel PDF (MpCAD)"
    canvas.drawText(infoLine, left + 10f, top + 26f, textPaint)
  }

  private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
    var bytesWritten: Long = 0L
      private set

    override fun write(b: Int) {
      delegate.write(b)
      bytesWritten++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
      delegate.write(b, off, len)
      bytesWritten += len
    }

    override fun flush() {
      delegate.flush()
    }
  }
}
