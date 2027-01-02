package com.paftacad.cadcore

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared math helper for DXF/DWG LWPOLYLINE bulge segments (`bulge = tan(sweep / 4)`).
 * Used identically by `:cad-core` bounds calculation and `:renderer-gl` tessellation.
 */
object BulgeMath {
  /**
   * Computes conservative bounding box for a polyline including curved bulge arcs.
   */
  fun computeBounds(points: List<PointD>, bulges: List<Double>, closed: Boolean): RectD {
    if (points.isEmpty()) return RectD.EMPTY
    var bounds = RectD.fromPoints(points)
    if (bulges.isEmpty() || points.size < 2) return bounds

    val segCount = if (closed && points.size > 2) points.size else points.size - 1
    for (i in 0 until segCount) {
      val bulge = bulges.getOrElse(i) { 0.0 }
      if (abs(bulge) < 1e-6) continue
      val a = points[i]
      val b = points[(i + 1) % points.size]
      val arc = segmentToArc(a, b, bulge) ?: continue
      // Fast conservative expansion along sampled points on the bulge arc
      val samples = 6
      for (s in 1 until samples) {
        val t = s.toDouble() / samples
        val angle = arc.startAngleRad + arc.sweepRad * t
        bounds = bounds.unionPoint(
          arc.centerX + cos(angle) * arc.radius,
          arc.centerY + sin(angle) * arc.radius,
        )
      }
    }
    return bounds
  }

  data class BulgeArc(
    val centerX: Double,
    val centerY: Double,
    val radius: Double,
    val startAngleRad: Double,
    val sweepRad: Double,
  )

  fun segmentToArc(a: PointD, b: PointD, bulge: Double): BulgeArc? {
    if (abs(bulge) < 1e-6) return null
    val dx = b.x - a.x
    val dy = b.y - a.y
    val chord = sqrt(dx * dx + dy * dy)
    if (chord < 1e-9 || !chord.isFinite()) return null

    val absBulge = abs(bulge)
    val radius = (chord * (1.0 + absBulge * absBulge)) / (4.0 * absBulge)
    if (!radius.isFinite() || radius <= 0.0) return null

    val halfChord = chord * 0.5
    val distToCenter = sqrt((radius * radius - halfChord * halfChord).coerceAtLeast(0.0))
    val sign = if (bulge > 0.0) 1.0 else -1.0
    val nx = (-dy / chord) * sign
    val ny = (dx / chord) * sign
    val offset = if (absBulge > 1.0) -distToCenter else distToCenter

    val cx = (a.x + b.x) * 0.5 + nx * offset
    val cy = (a.y + b.y) * 0.5 + ny * offset
    val startAngle = atan2(a.y - cy, a.x - cx)
    val sweep = 4.0 * kotlin.math.atan(bulge)
    return BulgeArc(cx, cy, radius, startAngle, sweep)
  }

  /**
   * Emits line segments approximating a bulge arc between [a] and [b] using [emitSegment].
   */
  inline fun tessellateSegment(
    a: PointD,
    b: PointD,
    bulge: Double,
    segments: Int,
    emitSegment: (Double, Double, Double, Double) -> Unit,
  ) {
    val arc = segmentToArc(a, b, bulge)
    if (arc == null || segments <= 1) {
      emitSegment(a.x, a.y, b.x, b.y)
      return
    }
    var prevX = a.x
    var prevY = a.y
    val step = arc.sweepRad / segments
    for (s in 1 until segments) {
      val angle = arc.startAngleRad + step * s
      val nx = arc.centerX + cos(angle) * arc.radius
      val ny = arc.centerY + sin(angle) * arc.radius
      emitSegment(prevX, prevY, nx, ny)
      prevX = nx
      prevY = ny
    }
    emitSegment(prevX, prevY, b.x, b.y)
  }
}

/**
 * Single unified drawing model shared by `:cad-core` and `:renderer-gl`.
 * Covers layers, line, polyline (with bulges), arc, circle, text/mtext, and insert transforms.
 */
data class RenderDocument(
  val name: String,
  val sourceUri: String,
  val format: CadFormat,
  val bounds: RectD,
  val layers: Map<String, CadLayer>,
  val entities: List<CadEntity>,
  val spatialIndex: SpatialIndex,
  val metadata: CadMetadata,
  val hatchEntities: List<CadEntity> = emptyList(),
  val hatchSpatialIndex: SpatialIndex? = null,
) {
  val isPartialLoad: Boolean
    get() = metadata.isExperimentalPartialLoad || metadata.isTruncated

  val skippedCount: Int
    get() = metadata.unsupportedEntityCount + metadata.proxyEntityCount

  val totalFillCount: Int
    get() = metadata.hatchCount + metadata.solidCount

  fun resolveAciColor(entity: CadEntity): Int {
    return if (entity.colorIndex == 256 || entity.colorIndex == 0) {
      layers[entity.layer]?.aciColor ?: 7
    } else {
      entity.colorIndex
    }
  }
}
