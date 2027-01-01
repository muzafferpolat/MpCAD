package com.paftacad.pdfviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTileMathTest {
  @Test
  fun pickZoomLevel_mapsScaleToDiscretePyramid() {
    assertEquals(1, PdfTileMath.pickZoomLevel(1.0f))
    assertEquals(2, PdfTileMath.pickZoomLevel(1.8f))
    assertEquals(4, PdfTileMath.pickZoomLevel(3.5f))
    assertEquals(8, PdfTileMath.pickZoomLevel(6.0f))
  }

  @Test
  fun computeVisibleAndPrefetch_separatesVisibleAndNeighborRing() {
    val (visible, prefetch) = PdfTileMath.computeVisibleAndPrefetchTiles(
      pageIndex = 0,
      pageWidthPt = 1191f,
      pageHeightPt = 842f,
      zoomLevel = 4,
      tileSizePx = 512,
      viewportLeftPage = 300f,
      viewportTopPage = 200f,
      viewportRightPage = 600f,
      viewportBottomPage = 450f,
    )
    assertTrue("Visible tiles should not be empty", visible.isNotEmpty())
    assertTrue("Prefetch ring should contain neighboring tiles", prefetch.isNotEmpty())
    val overlap = visible.map { it.key }.intersect(prefetch.map { it.key }.toSet())
    assertTrue("Visible and prefetch sets must be disjoint", overlap.isEmpty())
  }
}
