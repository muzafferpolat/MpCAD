package com.paftacad.pdfviewer

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.math.roundToInt

data class PdfViewerTelemetry(
  val pageIndex: Int,
  val pageCount: Int,
  val zoomScale: Float,
  val pyramidLevel: Int,
  val visibleTileCount: Int,
  val cacheStats: PdfCacheStats,
)

class PdfViewportController {
  var fitTrigger by mutableStateOf(0)
    private set

  fun fitToScreen() {
    fitTrigger++
  }
}

@Composable
fun TiledPdfViewer(
  engine: PdfTileEngine,
  pageIndex: Int,
  showTileGrid: Boolean,
  darkBackdrop: Boolean,
  controller: PdfViewportController,
  onTelemetry: (PdfViewerTelemetry) -> Unit,
  modifier: Modifier = Modifier,
) {
  var viewWidth by remember { mutableFloatStateOf(0f) }
  var viewHeight by remember { mutableFloatStateOf(0f) }
  var pageMeta by remember(engine, pageIndex) { mutableStateOf<PdfPageMeta?>(null) }
  var basePreview by remember(engine, pageIndex) { mutableStateOf<Bitmap?>(null) }

  var scale by remember(pageIndex, controller.fitTrigger) { mutableFloatStateOf(1f) }
  var panX by remember(pageIndex, controller.fitTrigger) { mutableFloatStateOf(0f) }
  var panY by remember(pageIndex, controller.fitTrigger) { mutableFloatStateOf(0f) }

  val visibleTiles = remember(pageIndex) { mutableStateMapOf<PdfTileKey, Pair<PdfTileRect, Bitmap>>() }
  var activeTileRects by remember { mutableStateOf<List<PdfTileRect>>(emptyList()) }

  // 1. Load page metadata & instant low-res base preview
  LaunchedEffect(engine, pageIndex) {
    visibleTiles.clear()
    val meta = engine.getPageMeta(pageIndex)
    pageMeta = meta
    basePreview = engine.renderBasePreview(pageIndex, maxDimensionPx = if (engine.cache.isLowRamDevice) 768 else 1024)
  }

  // 2. Compute visible tiles + background 1-ring prefetch whenever viewport moves
  LaunchedEffect(engine, pageMeta, viewWidth, viewHeight, scale, panX, panY) {
    val meta = pageMeta ?: return@LaunchedEffect
    if (viewWidth <= 0f || viewHeight <= 0f) return@LaunchedEffect

    // Small debounce so rapid pinch frames don't churn the PdfRenderer mutex
    delay(30)
    val fitScale = minOf(
      (viewWidth * 0.94f) / meta.widthPt.coerceAtLeast(1f),
      (viewHeight * 0.92f) / meta.heightPt.coerceAtLeast(1f),
    )
    val totalScale = fitScale * scale
    val pageDrawW = meta.widthPt * totalScale
    val pageDrawH = meta.heightPt * totalScale
    val originX = (viewWidth - pageDrawW) * 0.5f + panX
    val originY = (viewHeight - pageDrawH) * 0.5f + panY

    val vpLeft = ((-originX) / totalScale).coerceIn(0f, meta.widthPt)
    val vpTop = ((-originY) / totalScale).coerceIn(0f, meta.heightPt)
    val vpRight = ((viewWidth - originX) / totalScale).coerceIn(0f, meta.widthPt)
    val vpBottom = ((viewHeight - originY) / totalScale).coerceIn(0f, meta.heightPt)

    val zoomLevel = PdfTileMath.pickZoomLevel(scale)
    val (visRects, prefetchRects) = PdfTileMath.computeVisibleAndPrefetchTiles(
      pageIndex = pageIndex,
      pageWidthPt = meta.widthPt,
      pageHeightPt = meta.heightPt,
      zoomLevel = zoomLevel,
      tileSizePx = engine.cache.tileSizePx,
      viewportLeftPage = vpLeft,
      viewportTopPage = vpTop,
      viewportRightPage = vpRight,
      viewportBottomPage = vpBottom,
    )

    activeTileRects = visRects

    // Render visible tiles FIRST
    for (rect in visRects) {
      coroutineContext.ensureActive()
      val cached = engine.cache.get(rect.key)
      if (cached != null) {
        visibleTiles[rect.key] = rect to cached
      } else {
        val rendered = engine.renderTile(rect, meta)
        if (rendered != null) {
          visibleTiles[rect.key] = rect to rendered
        }
      }
    }

    // Prune stale zoom-level tiles from the active draw map (they stay in LRU cache!)
    val keepKeys = (visRects + prefetchRects).map { it.key }.toSet()
    val toRemove = visibleTiles.keys.filter { it !in keepKeys }
    for (k in toRemove) visibleTiles.remove(k)

    onTelemetry(
      PdfViewerTelemetry(
        pageIndex = pageIndex,
        pageCount = engine.pageCount,
        zoomScale = scale,
        pyramidLevel = zoomLevel,
        visibleTileCount = visRects.size,
        cacheStats = engine.cache.stats(),
      ),
    )

    // Prefetch adjacent 1-ring tiles quietly in the background
    for (rect in prefetchRects) {
      coroutineContext.ensureActive()
      if (engine.cache.get(rect.key) == null) {
        engine.renderTile(rect, meta)
      }
    }
    onTelemetry(
      PdfViewerTelemetry(
        pageIndex = pageIndex,
        pageCount = engine.pageCount,
        zoomScale = scale,
        pyramidLevel = zoomLevel,
        visibleTileCount = visRects.size,
        cacheStats = engine.cache.stats(),
      ),
    )
  }

  val backdropColor = if (darkBackdrop) Color(0xFF0E1621) else Color(0xFFE6ECF2)

  Box(
    modifier = modifier
      .fillMaxSize()
      .onSizeChanged {
        viewWidth = it.width.toFloat()
        viewHeight = it.height.toFloat()
      }
      .pointerInput(pageIndex) {
        detectTransformGestures { centroid, pan, zoom, _ ->
          val oldScale = scale
          val newScale = (oldScale * zoom).coerceIn(1f, 12f)
          val ratio = newScale / oldScale
          val center = Offset(viewWidth * 0.5f, viewHeight * 0.5f)
          panX = (panX - (centroid.x - center.x)) * ratio + (centroid.x - center.x) + pan.x
          panY = (panY - (centroid.y - center.y)) * ratio + (centroid.y - center.y) + pan.y
          scale = newScale
        }
      }
      .pointerInput(pageIndex) {
        detectTapGestures(
          onDoubleTap = { offset ->
            val targetScale = when {
              scale < 2.2f -> 3.0f
              scale < 4.8f -> 6.0f
              else -> 1.0f
            }
            if (targetScale == 1.0f) {
              scale = 1f
              panX = 0f
              panY = 0f
            } else {
              val ratio = targetScale / scale
              val center = Offset(viewWidth * 0.5f, viewHeight * 0.5f)
              panX = (panX - (offset.x - center.x)) * ratio + (offset.x - center.x)
              panY = (panY - (offset.y - center.y)) * ratio + (offset.y - center.y)
              scale = targetScale
            }
          },
        )
      },
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      drawRect(backdropColor)
      val meta = pageMeta ?: return@Canvas
      val fitScale = minOf(
        (size.width * 0.94f) / meta.widthPt.coerceAtLeast(1f),
        (size.height * 0.92f) / meta.heightPt.coerceAtLeast(1f),
      )
      val totalScale = fitScale * scale
      val pageDrawW = meta.widthPt * totalScale
      val pageDrawH = meta.heightPt * totalScale
      val originX = (size.width - pageDrawW) * 0.5f + panX
      val originY = (size.height - pageDrawH) * 0.5f + panY

      // Crisp paper drop shadow / border
      drawRect(
        color = Color(0x40000000),
        topLeft = Offset(originX + 6f, originY + 8f),
        size = androidx.compose.ui.geometry.Size(pageDrawW, pageDrawH),
      )
      drawRect(
        color = Color.White,
        topLeft = Offset(originX, originY),
        size = androidx.compose.ui.geometry.Size(pageDrawW, pageDrawH),
      )

      // Base low-res full-page preview (prevents blank tiles while scrolling)
      val preview = basePreview
      if (preview != null && !preview.isRecycled) {
        drawImage(
          image = preview.asImageBitmap(),
          dstOffset = IntOffset(originX.roundToInt(), originY.roundToInt()),
          dstSize = IntSize(pageDrawW.roundToInt().coerceAtLeast(1), pageDrawH.roundToInt().coerceAtLeast(1)),
        )
      }

      // High-res cached tiles layered on top
      val activeZoom = PdfTileMath.pickZoomLevel(scale)
      for ((key, entry) in visibleTiles) {
        if (key.zoomLevel != activeZoom) continue
        val (rect, bmp) = entry
        if (bmp.isRecycled) continue
        val dstX = originX + rect.pageLeftPx * totalScale
        val dstY = originY + rect.pageTopPx * totalScale
        val dstW = rect.pageWidthPx * totalScale
        val dstH = rect.pageHeightPx * totalScale

        drawImage(
          image = bmp.asImageBitmap(),
          dstOffset = IntOffset(dstX.roundToInt(), dstY.roundToInt()),
          dstSize = IntSize(dstW.roundToInt().coerceAtLeast(1), dstH.roundToInt().coerceAtLeast(1)),
        )
      }

      // Optional diagnostic tile boundaries
      if (showTileGrid) {
        for (rect in activeTileRects) {
          val dstX = originX + rect.pageLeftPx * totalScale
          val dstY = originY + rect.pageTopPx * totalScale
          val dstW = rect.pageWidthPx * totalScale
          val dstH = rect.pageHeightPx * totalScale
          drawRect(
            color = Color(0x8838BDF8),
            topLeft = Offset(dstX, dstY),
            size = androidx.compose.ui.geometry.Size(dstW, dstH),
            style = Stroke(width = 2f),
          )
        }
      }
    }
  }
}
