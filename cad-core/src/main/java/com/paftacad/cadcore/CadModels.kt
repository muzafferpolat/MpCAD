package com.paftacad.cadcore

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class PointD(val x: Double, val y: Double) {
  fun distanceTo(other: PointD): Double {
    val dx = other.x - x
    val dy = other.y - y
    return sqrt(dx * dx + dy * dy)
  }
}

data class RectD(
  val minX: Double,
  val minY: Double,
  val maxX: Double,
  val maxY: Double,
) {
  val width: Double get() = max(0.0, maxX - minX)
  val height: Double get() = max(0.0, maxY - minY)
  val centerX: Double get() = (minX + maxX) * 0.5
  val centerY: Double get() = (minY + maxY) * 0.5
  val isEmpty: Boolean get() = maxX < minX || maxY < minY

  fun intersects(other: RectD): Boolean {
    return maxX >= other.minX &&
      minX <= other.maxX &&
      maxY >= other.minY &&
      minY <= other.maxY
  }

  fun contains(x: Double, y: Double): Boolean {
    return x >= minX && x <= maxX && y >= minY && y <= maxY
  }

  fun expand(margin: Double): RectD {
    return RectD(minX - margin, minY - margin, maxX + margin, maxY + margin)
  }

  fun union(other: RectD): RectD {
    if (isEmpty) return other
    if (other.isEmpty) return this
    return RectD(
      minX = min(minX, other.minX),
      minY = min(minY, other.minY),
      maxX = max(maxX, other.maxX),
      maxY = max(maxY, other.maxY),
    )
  }

  fun unionPoint(x: Double, y: Double): RectD {
    if (isEmpty) return RectD(x, y, x, y)
    return RectD(
      minX = min(minX, x),
      minY = min(minY, y),
      maxX = max(maxX, x),
      maxY = max(maxY, y),
    )
  }

  fun maxSpan(): Double = max(abs(maxX - minX), abs(maxY - minY))

  companion object {
    val EMPTY = RectD(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)

    fun fromPoints(points: List<PointD>): RectD {
      if (points.isEmpty()) return EMPTY
      var minX = Double.POSITIVE_INFINITY
      var minY = Double.POSITIVE_INFINITY
      var maxX = Double.NEGATIVE_INFINITY
      var maxY = Double.NEGATIVE_INFINITY
      for (p in points) {
        if (p.x < minX) minX = p.x
        if (p.y < minY) minY = p.y
        if (p.x > maxX) maxX = p.x
        if (p.y > maxY) maxY = p.y
      }
      return RectD(minX, minY, maxX, maxY)
    }
  }
}

enum class CadFormat(val extension: String, val displayLabel: String) {
  DXF("dxf", "DXF"),
  DWG("dwg", "DWG"),
  PDF("pdf", "PDF"),
  UNKNOWN("", "Dosya");

  companion object {
    fun fromFileName(name: String): CadFormat {
      val ext = name.substringAfterLast('.', "").lowercase()
      return entries.firstOrNull { it.extension.isNotEmpty() && it.extension == ext } ?: UNKNOWN
    }
  }
}

enum class CadUnit(val code: Int, val symbol: String, val metersPerUnit: Double) {
  UNITLESS(0, "birim", 1.0),
  INCHES(1, "in", 0.0254),
  FEET(2, "ft", 0.3048),
  MILLIMETERS(4, "mm", 0.001),
  CENTIMETERS(5, "cm", 0.01),
  METERS(6, "m", 1.0);

  fun formatDistance(worldDistance: Double, displayUnit: CadUnit = this): String {
    val meters = worldDistance * metersPerUnit
    val converted = meters / displayUnit.metersPerUnit
    return when (displayUnit) {
      METERS -> String.format("%.3f m", converted)
      CENTIMETERS -> String.format("%.1f cm", converted)
      MILLIMETERS -> String.format("%.0f mm", converted)
      INCHES -> String.format("%.2f in", converted)
      FEET -> String.format("%.3f ft", converted)
      UNITLESS -> String.format("%.2f", converted)
    }
  }

  companion object {
    fun fromDxfCode(code: Int): CadUnit {
      return entries.firstOrNull { it.code == code } ?: MILLIMETERS
    }
  }
}

enum class HatchFillStyle {
  SOLID,
  BOUNDARY_ONLY,
}

/**
 * Resolves rendering strategy strictly from actual DWG flags without fabricating synthetic
 * parallel/cross line patterns when real pattern geometry (`deflines`) is absent.
 */
fun resolveHatchFillStyle(
  patternName: String,
  isSolidFill: Boolean,
): HatchFillStyle {
  val upper = patternName.trim().uppercase()
  return if (isSolidFill || upper == "SOLID") {
    HatchFillStyle.SOLID
  } else {
    HatchFillStyle.BOUNDARY_ONLY
  }
}

sealed class CadEntity {
  abstract val id: Int
  abstract val layer: String
  abstract val colorIndex: Int
  abstract val bounds: RectD
  abstract val isFineDetail: Boolean

  data class Line(
    override val id: Int,
    override val layer: String,
    override val colorIndex: Int,
    val start: PointD,
    val end: PointD,
    override val isFineDetail: Boolean = false,
  ) : CadEntity() {
    override val bounds: RectD = RectD(
      minX = min(start.x, end.x),
      minY = min(start.y, end.y),
      maxX = max(start.x, end.x),
      maxY = max(start.y, end.y),
    )
  }

  data class Polyline(
    override val id: Int,
    override val layer: String,
    override val colorIndex: Int,
    val points: List<PointD>,
    val closed: Boolean = false,
    val bulges: List<Double> = emptyList(),
    override val isFineDetail: Boolean = false,
  ) : CadEntity() {
    override val bounds: RectD = BulgeMath.computeBounds(points, bulges, closed)
  }

  data class Circle(
    override val id: Int,
    override val layer: String,
    override val colorIndex: Int,
    val center: PointD,
    val radius: Double,
    override val isFineDetail: Boolean = false,
  ) : CadEntity() {
    override val bounds: RectD = RectD(
      minX = center.x - radius,
      minY = center.y - radius,
      maxX = center.x + radius,
      maxY = center.y + radius,
    )
  }

  data class Arc(
    override val id: Int,
    override val layer: String,
    override val colorIndex: Int,
    val center: PointD,
    val radius: Double,
    val startAngleDeg: Double,
    val endAngleDeg: Double,
    override val isFineDetail: Boolean = false,
  ) : CadEntity() {
    override val bounds: RectD = RectD(
      minX = center.x - radius,
      minY = center.y - radius,
      maxX = center.x + radius,
      maxY = center.y + radius,
    )
  }

  data class Text(
    override val id: Int,
    override val layer: String,
    override val colorIndex: Int,
    val position: PointD,
    val height: Double,
    val text: String,
    val rotationDeg: Double = 0.0,
    val isMText: Boolean = false,
    val widthFactor: Double = 1.0,
    val horizAlign: Int = 0,
    val vertAlign: Int = 0,
    val attachment: Int = 1,
    val rectWidth: Double = 0.0,
    override val isFineDetail: Boolean = true,
  ) : CadEntity() {
    override val bounds: RectD = run {
      val safeWf = widthFactor.coerceIn(0.25, 4.0)
      val estimatedWidth = max(height * 0.65 * safeWf * text.length, height)
      val rad = Math.toRadians(rotationDeg)
      val dx = kotlin.math.cos(rad) * estimatedWidth
      val dy = kotlin.math.sin(rad) * estimatedWidth
      val hx = -kotlin.math.sin(rad) * height
      val hy = kotlin.math.cos(rad) * height
      val x0 = position.x
      val y0 = position.y
      RectD(
        minX = min(min(x0, x0 + dx), min(x0 + hx, x0 + dx + hx)),
        minY = min(min(y0, y0 + dy), min(y0 + hy, y0 + dy + hy)),
        maxX = max(max(x0, x0 + dx), max(x0 + hx, x0 + dx + hx)),
        maxY = max(max(y0, y0 + dy), max(y0 + hy, y0 + dy + hy)),
      )
    }
  }

  data class HatchLine(
    override val id: Int,
    override val layer: String,
    override val colorIndex: Int,
    val start: PointD,
    val end: PointD,
  ) : CadEntity() {
    override val isFineDetail: Boolean = true
    override val bounds: RectD = RectD(
      minX = min(start.x, end.x),
      minY = min(start.y, end.y),
      maxX = max(start.x, end.x),
      maxY = max(start.y, end.y),
    )
  }

  /**
   * Closed boundary loop for AutoCAD HATCH (solid or pattern) and SOLID/TRACE/3DFACE fills.
   * Preserves exact DWG metadata without inventing synthetic line patterns.
   */
  data class HatchFill(
    override val id: Int,
    override val layer: String,
    override val colorIndex: Int,
    val loop: List<PointD>,
    val patternName: String = "",
    val isSolidFill: Boolean = true,
    val fillStyle: HatchFillStyle = resolveHatchFillStyle(patternName, isSolidFill),
    val patternAngleDeg: Double = 0.0,
    val patternScale: Double = 0.0,
    val isDoubleHatch: Boolean = false,
    val hasPatternData: Boolean = false,
    val hasSplineBoundary: Boolean = false,
  ) : CadEntity() {
    override val isFineDetail: Boolean = true
    override val bounds: RectD = RectD.fromPoints(loop)
  }

  data class Point(
    override val id: Int,
    override val layer: String,
    override val colorIndex: Int,
    val location: PointD,
  ) : CadEntity() {
    override val isFineDetail: Boolean = true
    override val bounds: RectD = RectD(location.x, location.y, location.x, location.y)
  }

  data class Insert(
    override val id: Int,
    override val layer: String,
    override val colorIndex: Int,
    val blockName: String,
    val position: PointD,
    val scaleX: Double = 1.0,
    val scaleY: Double = 1.0,
    val rotationDeg: Double = 0.0,
    override val isFineDetail: Boolean = false,
  ) : CadEntity() {
    override val bounds: RectD = run {
      val extent = max(max(abs(scaleX), abs(scaleY)) * 12.0, 10.0)
      RectD(
        minX = position.x - extent,
        minY = position.y - extent,
        maxX = position.x + extent,
        maxY = position.y + extent,
      )
    }

    /** Transforms a block-local point using scale, rotation, and insertion translation. */
    fun transformPoint(localX: Double, localY: Double): PointD {
      val rad = Math.toRadians(rotationDeg)
      val c = kotlin.math.cos(rad)
      val s = kotlin.math.sin(rad)
      val sx = localX * scaleX
      val sy = localY * scaleY
      return PointD(
        x = position.x + sx * c - sy * s,
        y = position.y + sx * s + sy * c,
      )
    }
  }
}

data class CadLayer(
  val name: String,
  val aciColor: Int = 7,
  val isVisible: Boolean = true,
  val entityCount: Int = 0,
  val isFrozen: Boolean = false,
)

data class CadMetadata(
  val dxfVersion: String = "AC1027",
  val fileSizeBytes: Long = 0L,
  val entityCount: Int = 0,
  val parseDurationMs: Long = 0L,
  val units: CadUnit = CadUnit.MILLIMETERS,
  val widthMeters: Double = 0.0,
  val heightMeters: Double = 0.0,
  val isTruncated: Boolean = false,
  val isExperimentalPartialLoad: Boolean = false,
  val unsupportedEntityCount: Int = 0,
  val proxyEntityCount: Int = 0,
  val hatchCount: Int = 0,
  val solidCount: Int = 0,
  val hatchSkippedCount: Int = 0,
  val blocksExpandedCount: Int = 0,
  val anonBlocksExpandedCount: Int = 0,
  val blocksSkippedMissingHeader: Int = 0,
  val blocksSkippedEmpty: Int = 0,
  val blocksSkippedMaxDepth: Int = 0,
  val blocksSkippedCycle: Int = 0,
  val hatchSplineFallbackCount: Int = 0,
  val hatchSkippedSplineCount: Int = 0,
  val hatchSkippedBoundsCount: Int = 0,
  val hatchSkippedQuotaCount: Int = 0,
  val diagnosticSummary: String = "",
  val loadedFromCache: Boolean = false,
  val warnings: List<String> = emptyList(),
  val quadtreeStats: QuadtreeStats = QuadtreeStats(0, 0, 0),
)

/**
 * Compatibility alias pointing directly to the unified [RenderDocument] model so zero copies
 * occur between `:cad-core`, `:renderer-gl`, and legacy backup modules.
 */
typealias CadDocument = RenderDocument
