package com.paftacad.pdfexporter

import com.paftacad.cadcore.CadDocument
import com.paftacad.cadcore.CadFormat
import com.paftacad.cadcore.CadMetadata
import com.paftacad.cadcore.CadUnit
import com.paftacad.cadcore.Quadtree
import com.paftacad.cadcore.RectD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfSheetPlannerTest {
  private fun dummy20mDoc(): CadDocument {
    val bounds = RectD(0.0, 0.0, 20000.0, 2400.0)
    return CadDocument(
      name = "20m.dxf",
      sourceUri = "file://20m",
      format = CadFormat.DXF,
      bounds = bounds,
      layers = emptyMap(),
      entities = emptyList(),
      spatialIndex = Quadtree(bounds, emptyList()),
      metadata = CadMetadata(units = CadUnit.MILLIMETERS, widthMeters = 20.0, heightMeters = 2.4),
    )
  }

  @Test
  fun singleStripMode_producesOnePanoramicSheet() {
    val slices = PdfSheetPlanner.planSheets(
      dummy20mDoc(),
      PdfExportConfig(mode = PdfExportMode.SINGLE_STRIP, paperSize = PdfPaperSize.CUSTOM_STRIP),
    )
    assertEquals(1, slices.size)
    assertFalse(slices[0].hasLeftMatchLine)
    assertFalse(slices[0].hasRightMatchLine)
    assertTrue(slices[0].pageWidthPt > slices[0].pageHeightPt)
  }

  @Test
  fun tiledSheetsMode_slices20mStripWithMatchLines() {
    val slices = PdfSheetPlanner.planSheets(
      dummy20mDoc(),
      PdfExportConfig(mode = PdfExportMode.TILED_SHEETS, paperSize = PdfPaperSize.A3, overlapPercent = 10),
    )
    assertTrue("Expected multiple sheets for 20m strip, got ${slices.size}", slices.size >= 4)
    assertFalse(slices.first().hasLeftMatchLine)
    assertTrue(slices.first().hasRightMatchLine)
    assertTrue(slices.last().hasLeftMatchLine)
    assertFalse(slices.last().hasRightMatchLine)
    // Verify consecutive sheets actually overlap
    assertTrue(slices[1].worldRect.minX < slices[0].worldRect.maxX)
  }
}
