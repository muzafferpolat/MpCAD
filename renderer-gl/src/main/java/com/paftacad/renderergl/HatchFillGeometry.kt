package com.paftacad.renderergl

import android.graphics.Color
import com.paftacad.cadcore.CadEntity
import com.paftacad.cadcore.HatchFillStyle
import com.paftacad.cadcore.PointD
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Reusable geometry utilities for rendering closed HATCH/SOLID loops in OpenGL ES 2.0:
 * - Ear-clipping triangulation for convex & concave structural walls/columns/shear walls
 * - Clipped world-anchored parallel & cross-hatch scanline generation
 * - Dark/light background contrast boosting so ACI 7/8/250..255 fills stay crisp
 */
internal object HatchFillGeometry {

  /**
   * Ensures hatch/solid fill colors remain clearly visible against dark (`rgb(11,17,24)`)
   * or light (`rgb(243,246,250)`) CAD canvases without washing out saturated hues.
   */
  fun ensureContrastArgb(baseArgb: Int, darkBackground: Boolean, alpha: Int): Int {
    var r = Color.red(baseArgb)
    var g = Color.green(baseArgb)
    var b = Color.blue(baseArgb)
    val lum = 0.299 * r + 0.587 * g + 0.114 * b

    if (darkBackground && lum < 128.0) {
      // Lift dark gray / navy / brown concrete & wall hatches toward legible slate/tint
      val boost = if (lum < 25.0) {
        r = 148; g = 163; b = 184
        0.0
      } else {
        ((145.0 - lum) / (255.0 - lum)).coerceIn(0.28, 0.72)
      }
      if (boost > 0.0) {
        r = (r + (235 - r) * boost).toInt().coerceIn(0, 255)
        g = (g + (240 - g) * boost).toInt().coerceIn(0, 255)
        b = (b + (248 - b) * boost).toInt().coerceIn(0, 255)
      }
    } else if (!darkBackground && lum > 205.0) {
      val darken = ((lum - 165.0) / lum).coerceIn(0.2, 0.45)
      r = (r * (1.0 - darken)).toInt().coerceIn(0, 255)
      g = (g * (1.0 - darken)).toInt().coerceIn(0, 255)
      b = (b * (1.0 - darken)).toInt().coerceIn(0, 255)
    }

    return Color.argb(alpha.coerceIn(0, 255), r, g, b)
  }

  /**
   * Triangulates a simple closed 2D polygon into origin-shifted float vertex triples (6 floats/tri).
   * Returns number of triangles emitted.
   */
  fun triangulatePolygon(
    loop: List<PointD>,
    cx: Double,
    cy: Double,
    maxTriangles: Int,
    emitTriangle: (Float, Float, Float, Float, Float, Float) -> Unit,
  ): Int {
    if (loop.size < 3 || maxTriangles <= 0) return 0

    // Clean consecutive duplicates and optional closing vertex
    val cleaned = ArrayList<PointD>(loop.size.coerceAtMost(96))
    val step = if (loop.size > 96) (loop.size + 95) / 96 else 1
    var i = 0
    while (i < loop.size) {
      val p = loop[i]
      if (cleaned.isEmpty() ||
        abs(p.x - cleaned[cleaned.size - 1].x) > 1e-6 ||
        abs(p.y - cleaned[cleaned.size - 1].y) > 1e-6
      ) {
        cleaned.add(p)
      }
      i += step
    }
    if (cleaned.size > 3 &&
      abs(cleaned[0].x - cleaned[cleaned.size - 1].x) < 1e-6 &&
      abs(cleaned[0].y - cleaned[cleaned.size - 1].y) < 1e-6
    ) {
      cleaned.removeAt(cleaned.size - 1)
    }
    val n = cleaned.size
    if (n < 3) return 0

    // Fast path for triangles
    if (n == 3) {
      val a = cleaned[0]
      val b = cleaned[1]
      val c = cleaned[2]
      if (abs(cross(a, b, c)) < 1e-9) return 0
      emitTriangle(
        (a.x - cx).toFloat(), (a.y - cy).toFloat(),
        (b.x - cx).toFloat(), (b.y - cy).toFloat(),
        (c.x - cx).toFloat(), (c.y - cy).toFloat(),
      )
      return 1
    }

    // Ensure CCW winding for ear-clipping
    val signedArea = computeSignedArea(cleaned)
    if (abs(signedArea) < 1e-8) return 0
    val indices = IntArray(n) { idx -> if (signedArea > 0.0) idx else n - 1 - idx }

    var remaining = n
    var emitted = 0
    var guard = n * n + 16
    var curr = 0

    while (remaining > 3 && emitted < maxTriangles && guard-- > 0) {
      val prevPos = (curr + remaining - 1) % remaining
      val nextPos = (curr + 1) % remaining
      val iPrev = indices[prevPos]
      val iCurr = indices[curr]
      val iNext = indices[nextPos]
      val a = cleaned[iPrev]
      val b = cleaned[iCurr]
      val c = cleaned[iNext]

      val area2 = cross(a, b, c)
      var isEar = area2 > 1e-9
      if (isEar) {
        for (k in 0 until remaining) {
          if (k == prevPos || k == curr || k == nextPos) continue
          val p = cleaned[indices[k]]
          if (pointInTriangle(p, a, b, c)) {
            isEar = false
            break
          }
        }
      }

      if (isEar) {
        emitTriangle(
          (a.x - cx).toFloat(), (a.y - cy).toFloat(),
          (b.x - cx).toFloat(), (b.y - cy).toFloat(),
          (c.x - cx).toFloat(), (c.y - cy).toFloat(),
        )
        emitted++
        for (m in curr until remaining - 1) {
          indices[m] = indices[m + 1]
        }
        remaining--
        if (curr >= remaining) curr = 0
      } else {
        curr = (curr + 1) % remaining
      }
    }

    if (remaining == 3 && emitted < maxTriangles) {
      val a = cleaned[indices[0]]
      val b = cleaned[indices[1]]
      val c = cleaned[indices[2]]
      if (abs(cross(a, b, c)) > 1e-9) {
        emitTriangle(
          (a.x - cx).toFloat(), (a.y - cy).toFloat(),
          (b.x - cx).toFloat(), (b.y - cy).toFloat(),
          (c.x - cx).toFloat(), (c.y - cy).toFloat(),
        )
        emitted++
      }
    } else if (emitted == 0 && n >= 3) {
      // Fallback fan for slightly self-intersecting imported loops so walls still appear filled
      val a = cleaned[0]
      for (k in 1 until n - 1) {
        if (emitted >= maxTriangles) break
        val b = cleaned[k]
        val c = cleaned[k + 1]
        emitTriangle(
          (a.x - cx).toFloat(), (a.y - cy).toFloat(),
          (b.x - cx).toFloat(), (b.y - cy).toFloat(),
          (c.x - cx).toFloat(), (c.y - cy).toFloat(),
        )
        emitted++
      }
    }

    return emitted
  }

  /**
   * Generates world-anchored clipped parallel or cross-hatch scanlines inside a closed [fill] loop.
   * Returns number of line segments emitted.
   */
  fun generatePatternLines(
    fill: CadEntity.HatchFill,
    ppu: Double,
    cx: Double,
    cy: Double,
    maxSegments: Int,
    emitSegment: (Float, Float, Float, Float) -> Unit,
  ): Int {
    if (fill.loop.size < 3 || maxSegments <= 0) return 0
    val safePpu = ppu.coerceAtLeast(1e-6)
    // Power-of-two world-anchored step keeps screen spacing ~7..14px without swimming during zoom
    val targetWorld = 9.0 / safePpu
    val pow2 = 2.0.pow(floor(log2(targetWorld)))
    val stepWorld = max(pow2, 1e-5)

    var emitted = 0
    val baseAngle = if (fill.patternAngleDeg.isFinite()) fill.patternAngleDeg else 45.0
    emitted += emitScanlinePass(fill.loop, baseAngle, stepWorld, cx, cy, maxSegments - emitted, emitSegment)

    if ((fill.fillStyle == HatchFillStyle.CROSS || fill.isDoubleHatch) && emitted < maxSegments) {
      emitted += emitScanlinePass(fill.loop, baseAngle + 90.0, stepWorld, cx, cy, maxSegments - emitted, emitSegment)
    }
    return emitted
  }

  private fun emitScanlinePass(
    loop: List<PointD>,
    angleDeg: Double,
    stepWorld: Double,
    cx: Double,
    cy: Double,
    maxSegments: Int,
    emitSegment: (Float, Float, Float, Float) -> Unit,
  ): Int {
    if (maxSegments <= 0) return 0
    val rad = Math.toRadians(angleDeg)
    val cosA = cos(rad)
    val sinA = sin(rad)
    val n = loop.size

    // Rotate polygon vertices into pattern-aligned space (y' = constant scanlines)
    val rx = DoubleArray(n)
    val ry = DoubleArray(n)
    var minY = Double.POSITIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    for (i in 0 until n) {
      val p = loop[i]
      val ux = p.x * cosA + p.y * sinA
      val uy = -p.x * sinA + p.y * cosA
      rx[i] = ux
      ry[i] = uy
      if (uy < minY) minY = uy
      if (uy > maxY) maxY = uy
    }
    val spanY = maxY - minY
    if (spanY < stepWorld * 0.45) return 0

    // Cap scanline count per individual polygon so huge slabs stay responsive
    val effectiveStep = max(stepWorld, spanY / 56.0)
    var y = floor(minY / effectiveStep) * effectiveStep + effectiveStep
    val intersections = ArrayList<Double>(16)
    var emitted = 0

    while (y < maxY && emitted < maxSegments) {
      intersections.clear()
      var j = n - 1
      for (i in 0 until n) {
        val yi = ry[i]
        val yj = ry[j]
        val crosses = (yi <= y && yj > y) || (yj <= y && yi > y)
        if (crosses) {
          val t = (y - yi) / (yj - yi)
          intersections.add(rx[i] + t * (rx[j] - rx[i]))
        }
        j = i
      }
      if (intersections.size >= 2) {
        intersections.sort()
        var k = 0
        while (k + 1 < intersections.size && emitted < maxSegments) {
          val ux0 = intersections[k]
          val ux1 = intersections[k + 1]
          if (ux1 - ux0 > effectiveStep * 0.12) {
            val wx0 = ux0 * cosA - y * sinA - cx
            val wy0 = ux0 * sinA + y * cosA - cy
            val wx1 = ux1 * cosA - y * sinA - cx
            val wy1 = ux1 * sinA + y * cosA - cy
            emitSegment(wx0.toFloat(), wy0.toFloat(), wx1.toFloat(), wy1.toFloat())
            emitted++
          }
          k += 2
        }
      }
      y += effectiveStep
    }
    return emitted
  }

  private fun computeSignedArea(pts: List<PointD>): Double {
    var sum = 0.0
    val n = pts.size
    for (i in 0 until n) {
      val a = pts[i]
      val b = pts[(i + 1) % n]
      sum += a.x * b.y - b.x * a.y
    }
    return sum * 0.5
  }

  private fun cross(a: PointD, b: PointD, c: PointD): Double {
    return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
  }

  private fun pointInTriangle(p: PointD, a: PointD, b: PointD, c: PointD): Boolean {
    val c1 = cross(a, b, p)
    val c2 = cross(b, c, p)
    val c3 = cross(c, a, p)
    return c1 >= -1e-9 && c2 >= -1e-9 && c3 >= -1e-9
  }
}
