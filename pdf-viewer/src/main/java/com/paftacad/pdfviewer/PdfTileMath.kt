package com.paftacad.pdfviewer

import kotlin.math.ceil
import kotlin.math.floor

/**
 * Unique cache key for a tiled PdfRenderer bitmap slice.
 */
data class PdfTileKey(
  val pageIndex: Int,
  val zoomLevel: Int, // 1, 2, 4, 8
  val col: Int,
  val row: Int,
)

data class PdfTileRect(
  val key: PdfTileKey,
  val pageLeftPx: Float,
  val pageTopPx: Float,
  val pageWidthPx: Float,
  val pageHeightPx: Float,
  val tileBitmapWidth: Int,
  val tileBitmapHeight: Int,
)

/**
 * Pure Kotlin tile math for dividing large engineering PDF pages into crisp bounded tiles
 * with visible-region-first scheduling and 1-ring adjacent prefetch.
 */
object PdfTileMath {
  fun pickZoomLevel(scale: Float): Int {
    return when {
      scale >= 5.2f -> 8
      scale >= 2.6f -> 4
      scale >= 1.35f -> 2
      else -> 1
    }
  }

  fun computeVisibleAndPrefetchTiles(
    pageIndex: Int,
    pageWidthPt: Float,
    pageHeightPt: Float,
    zoomLevel: Int,
    tileSizePx: Int,
    viewportLeftPage: Float,
    viewportTopPage: Float,
    viewportRightPage: Float,
    viewportBottomPage: Float,
  ): Pair<List<PdfTileRect>, List<PdfTileRect>> {
    val safePageW = pageWidthPt.coerceAtLeast(1f)
    val safePageH = pageHeightPt.coerceAtLeast(1f)

    // Total virtual pixel size for this zoom pyramid level (maintaining page aspect ratio)
    val baseDim = tileSizePx.toFloat() * zoomLevel
    val aspect = safePageW / safePageH
    val fullW: Float
    val fullH: Float
    if (aspect >= 1f) {
      fullW = baseDim * aspect.coerceAtMost(6f)
      fullH = fullW / aspect
    } else {
      fullH = baseDim / aspect.coerceAtLeast(0.16f)
      fullW = fullH * aspect
    }

    val cols = ceil(fullW / tileSizePx).toInt().coerceAtLeast(1)
    val rows = ceil(fullH / tileSizePx).toInt().coerceAtLeast(1)
    val tileWorldW = safePageW / (fullW / tileSizePx)
    val tileWorldH = safePageH / (fullH / tileSizePx)

    val minCol = floor(viewportLeftPage / tileWorldW).toInt().coerceIn(0, cols - 1)
    val maxCol = floor(viewportRightPage / tileWorldW).toInt().coerceIn(0, cols - 1)
    val minRow = floor(viewportTopPage / tileWorldH).toInt().coerceIn(0, rows - 1)
    val maxRow = floor(viewportBottomPage / tileWorldH).toInt().coerceIn(0, rows - 1)

    val visible = ArrayList<PdfTileRect>()
    val prefetch = ArrayList<PdfTileRect>()

    val preMinCol = (minCol - 1).coerceAtLeast(0)
    val preMaxCol = (maxCol + 1).coerceAtMost(cols - 1)
    val preMinRow = (minRow - 1).coerceAtLeast(0)
    val preMaxRow = (maxRow + 1).coerceAtMost(rows - 1)

    for (r in preMinRow..preMaxRow) {
      for (c in preMinCol..preMaxCol) {
        val left = c * tileWorldW
        val top = r * tileWorldH
        val w = (safePageW - left).coerceAtMost(tileWorldW)
        val h = (safePageH - top).coerceAtMost(tileWorldH)
        if (w <= 0f || h <= 0f) continue

        val bmpW = ((w / tileWorldW) * tileSizePx).toInt().coerceIn(1, tileSizePx)
        val bmpH = ((h / tileWorldH) * tileSizePx).toInt().coerceIn(1, tileSizePx)
        val rect = PdfTileRect(
          key = PdfTileKey(pageIndex, zoomLevel, c, r),
          pageLeftPx = left,
          pageTopPx = top,
          pageWidthPx = w,
          pageHeightPx = h,
          tileBitmapWidth = bmpW,
          tileBitmapHeight = bmpH,
        )
        if (c in minCol..maxCol && r in minRow..maxRow) {
          visible.add(rect)
        } else {
          prefetch.add(rect)
        }
      }
    }
    return visible to prefetch
  }
}
