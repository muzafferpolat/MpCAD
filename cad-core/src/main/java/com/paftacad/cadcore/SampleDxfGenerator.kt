package com.paftacad.cadcore

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates a realistic 20.0m x 2.6m continuous foundation & beam reinforcement ASCII DXF file
 * so engineers can immediately benchmark streaming parsing, Quadtree culling, OpenGL ES LOD,
 * layer toggles, measurement, and strip PDF export on real DXF data.
 */
object SampleDxfGenerator {
  suspend fun generate20mStructuralStrip(targetFile: File): File = withContext(Dispatchers.IO) {
    targetFile.parentFile?.mkdirs()
    BufferedWriter(FileWriter(targetFile, false), 64 * 1024).use { w ->
      // HEADER
      w.sectionStart("HEADER")
      w.pair(9, "\$ACADVER"); w.pair(1, "AC1027")
      w.pair(9, "\$INSUNITS"); w.pair(70, "4") // millimeters
      w.sectionEnd()

      // TABLES -> LAYER
      w.sectionStart("TABLES")
      w.pair(0, "TABLE"); w.pair(2, "LAYER"); w.pair(70, "8")
      w.layerDef("AKS", 1)          // Red axes
      w.layerDef("BETON", 7)        // White/black concrete outlines
      w.layerDef("KOLON", 4)        // Cyan columns
      w.layerDef("DONATI", 2)       // Yellow main rebar
      w.layerDef("ETRIYE", 3)       // Green dense stirrups (fine detail LOD)
      w.layerDef("TARAMA", 8)       // Gray fine hatching (fine detail LOD)
      w.layerDef("OLCU", 40)        // Amber dimensions
      w.layerDef("YAZI", 5)         // Blue callouts / annotations
      w.pair(0, "ENDTAB")
      w.sectionEnd()

      // ENTITIES
      w.sectionStart("ENTITIES")

      val totalLength = 20000.0 // 20.0 meters in mm
      val beamBottom = 800.0
      val beamTop = 1400.0
      val footingBottom = 200.0
      val footingTop = 800.0
      val columnPositions = listOf(0.0, 4000.0, 8000.0, 12000.0, 16000.0, 20000.0)
      val axisLabels = listOf("A", "B", "C", "D", "E", "F")

      // Sheet border frame
      w.rect("BETON", 7, -600.0, -300.0, totalLength + 600.0, 2300.0)
      w.rect("BETON", 8, -450.0, -150.0, totalLength + 450.0, 2150.0)

      // Structural axes + circular bubbles
      columnPositions.forEachIndexed { idx, cx ->
        w.line("AKS", 1, cx, -100.0, cx, 1980.0)
        w.circle("AKS", 1, cx, 2040.0, 110.0)
        w.text("YAZI", 1, cx - 35.0, 1995.0, 100.0, axisLabels[idx])

        // Column outline
        val halfCol = 250.0
        w.rect("KOLON", 4, cx - halfCol, footingBottom, cx + halfCol, 1850.0)

        // Column cross-hatch diagonal lines (fine detail)
        var hy = footingBottom + 60.0
        while (hy < 1820.0) {
          w.hatchLine("TARAMA", 8, cx - halfCol + 20.0, hy, cx + halfCol - 20.0, hy + 45.0)
          hy += 80.0
        }

        // Column label
        w.text("YAZI", 4, cx - 180.0, 1740.0, 75.0, "S10${idx + 1} 50x50")

        // Column stirrups
        var sy = footingBottom + 40.0
        while (sy < 1800.0) {
          w.line("ETRIYE", 3, cx - halfCol + 35.0, sy, cx + halfCol - 35.0, sy)
          sy += 120.0
        }
      }

      // Continuous foundation footing & beam concrete outlines
      w.rect("BETON", 7, -250.0, footingBottom, totalLength + 250.0, footingTop)
      w.rect("BETON", 7, -250.0, beamBottom, totalLength + 250.0, beamTop)

      // Ground concrete lean layer hatching along 20m strip (heavy fine geometry for LOD!)
      var hx = -220.0
      while (hx < totalLength + 180.0) {
        w.hatchLine("TARAMA", 8, hx, footingBottom - 80.0, hx + 120.0, footingBottom)
        hx += 100.0
      }

      // Longitudinal continuous main rebar (bottom & top bars + laps)
      val barYs = listOf(270.0, 320.0, 730.0, 860.0, 910.0, 1340.0)
      barYs.forEachIndexed { idx, by ->
        w.line("DONATI", 2, -200.0, by, totalLength + 200.0, by)
        // Rebar end hooks
        val hookDir = if (idx % 2 == 0) 90.0 else -90.0
        w.arc("DONATI", 2, -200.0, by + hookDir * 0.5, 45.0, 90.0, 270.0)
        w.arc("DONATI", 2, totalLength + 200.0, by + hookDir * 0.5, 45.0, -90.0, 90.0)
      }

      // Dense stirrups along every 4m bay (sıklaştırma bölgeleri uçlarda 10cm, ortada 20cm)
      for (bay in 0 until columnPositions.size - 1) {
        val xStart = columnPositions[bay] + 250.0
        val xEnd = columnPositions[bay + 1] - 250.0
        val midStart = xStart + 1000.0
        val midEnd = xEnd - 1000.0

        var sx = xStart + 50.0
        while (sx <= xEnd - 50.0) {
          val spacing = if (sx < midStart || sx > midEnd) 100.0 else 180.0
          // Beam stirrup
          w.line("ETRIYE", 3, sx, beamBottom + 40.0, sx, beamTop - 40.0)
          // Footing stirrup
          w.line("ETRIYE", 3, sx, footingBottom + 45.0, sx, footingTop - 45.0)
          sx += spacing
        }

        // Cross-section circular detail callout inside mid-bay
        val midX = (xStart + xEnd) * 0.5
        w.circle("KOLON", 4, midX, 1100.0, 145.0)
        // Rebar dot circles inside cross-section
        for (a in 0 until 8) {
          val rad = a * Math.PI / 4.0
          w.circle("DONATI", 2, midX + cos(rad) * 105.0, 1100.0 + sin(rad) * 105.0, 14.0)
        }

        // Span labels & callouts
        w.text("YAZI", 2, midX - 420.0, 1480.0, 72.0, "K20${bay + 1} 30/60  4Ø16 + 2Ø14")
        w.text("YAZI", 3, midX - 360.0, 1265.0, 52.0, "Etriye: Ø8/10/18")
        w.text("YAZI", 2, midX - 400.0, 620.0, 64.0, "Mütemadi Temel 100/60")

        // Dimension line for 4.00m bay
        val dimY = -40.0
        w.line("OLCU", 40, columnPositions[bay], dimY, columnPositions[bay + 1], dimY)
        w.line("OLCU", 40, columnPositions[bay] - 40.0, dimY - 40.0, columnPositions[bay] + 40.0, dimY + 40.0)
        w.line("OLCU", 40, columnPositions[bay + 1] - 40.0, dimY - 40.0, columnPositions[bay + 1] + 40.0, dimY + 40.0)
        w.text("OLCU", 40, midX - 180.0, dimY + 25.0, 68.0, "400 cm")

        // Fine concrete diagonal stipple ticks inside footing
        var fx = xStart
        while (fx < xEnd - 150.0) {
          w.hatchLine("TARAMA", 8, fx, footingBottom + 120.0, fx + 90.0, footingBottom + 210.0)
          w.hatchLine("TARAMA", 8, fx + 90.0, footingBottom + 330.0, fx + 180.0, footingBottom + 420.0)
          fx += 240.0
        }
      }

      // Overall 20.00 m dimension line
      w.line("OLCU", 40, 0.0, -180.0, totalLength, -180.0)
      w.line("OLCU", 40, 0.0, -240.0, 0.0, -100.0)
      w.line("OLCU", 40, totalLength, -240.0, totalLength, -100.0)
      w.text("OLCU", 40, totalLength * 0.5 - 450.0, -145.0, 95.0, "TOPLAM BOY: 20.00 m (2000 cm)")

      // Title block right end
      w.rect("BETON", 7, totalLength - 2800.0, 1600.0, totalLength + 350.0, 2100.0)
      w.text("YAZI", 4, totalLength - 2680.0, 1930.0, 82.0, "PAFTA S-01 | 20m STATİK ŞERİT PAFTASI")
      w.text("YAZI", 7, totalLength - 2680.0, 1790.0, 56.0, "C30/37 BETON • B420C DONATI • ÖLÇEK 1:50")
      w.text("YAZI", 8, totalLength - 2680.0, 1675.0, 48.0, "MpCAD Örnek Streaming DXF Dosyası")

      w.sectionEnd()
      w.pair(0, "EOF")
    }
    targetFile
  }

  private fun BufferedWriter.pair(code: Int, value: String) {
    write(code.toString())
    newLine()
    write(value)
    newLine()
  }

  private fun BufferedWriter.sectionStart(name: String) {
    pair(0, "SECTION")
    pair(2, name)
  }

  private fun BufferedWriter.sectionEnd() {
    pair(0, "ENDSEC")
  }

  private fun BufferedWriter.layerDef(name: String, aciColor: Int) {
    pair(0, "LAYER")
    pair(2, name)
    pair(70, "0")
    pair(62, aciColor.toString())
    pair(6, "CONTINUOUS")
  }

  private fun BufferedWriter.line(layer: String, color: Int, x1: Double, y1: Double, x2: Double, y2: Double) {
    pair(0, "LINE")
    pair(8, layer)
    pair(62, color.toString())
    pair(10, fmt(x1)); pair(20, fmt(y1))
    pair(11, fmt(x2)); pair(21, fmt(y2))
  }

  private fun BufferedWriter.hatchLine(layer: String, color: Int, x1: Double, y1: Double, x2: Double, y2: Double) {
    pair(0, "HATCH")
    pair(8, layer)
    pair(62, color.toString())
    pair(10, fmt(x1)); pair(20, fmt(y1))
    pair(11, fmt(x2)); pair(21, fmt(y2))
  }

  private fun BufferedWriter.rect(layer: String, color: Int, minX: Double, minY: Double, maxX: Double, maxY: Double) {
    pair(0, "LWPOLYLINE")
    pair(8, layer)
    pair(62, color.toString())
    pair(70, "1") // closed
    pair(10, fmt(minX)); pair(20, fmt(minY))
    pair(10, fmt(maxX)); pair(20, fmt(minY))
    pair(10, fmt(maxX)); pair(20, fmt(maxY))
    pair(10, fmt(minX)); pair(20, fmt(maxY))
  }

  private fun BufferedWriter.circle(layer: String, color: Int, cx: Double, cy: Double, r: Double) {
    pair(0, "CIRCLE")
    pair(8, layer)
    pair(62, color.toString())
    pair(10, fmt(cx)); pair(20, fmt(cy))
    pair(40, fmt(r))
  }

  private fun BufferedWriter.arc(layer: String, color: Int, cx: Double, cy: Double, r: Double, startDeg: Double, endDeg: Double) {
    pair(0, "ARC")
    pair(8, layer)
    pair(62, color.toString())
    pair(10, fmt(cx)); pair(20, fmt(cy))
    pair(40, fmt(r))
    pair(50, fmt(startDeg))
    pair(51, fmt(endDeg))
  }

  private fun BufferedWriter.text(layer: String, color: Int, x: Double, y: Double, height: Double, value: String) {
    pair(0, "TEXT")
    pair(8, layer)
    pair(62, color.toString())
    pair(10, fmt(x)); pair(20, fmt(y))
    pair(40, fmt(height))
    pair(1, value)
  }

  private fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.2f", v)
}
