package com.paftacad.renderergl

import android.graphics.Color
import com.paftacad.cadcore.PointD
import com.paftacad.cadcore.RectD
import kotlin.math.abs

/**
 * Geometry helpers for rendering closed HATCH/SOLID boundary loops in OpenGL ES 2.0:
 * - Ear-clipping triangulation for real closed solid/soft-fill polygons
 * - Dark/light background contrast adjustment
 * - Quantized overlap signature to prevent SOLID/HATCH double-fill stacking
 *
 * Intentionally contains NO synthetic/fabricated pattern line generator: when a DWG HATCH
 * lacks real pattern geometry, `:renderer-gl` renders its honest boundary loop and/or a soft
 * low-opacity fill instead of inventing comb-like stripes.
 */
internal object HatchFillGeometry {

  /**
   * Computes a lightweight overlap signature for a closed fill loop using its quantized bounds
   * and vertex count so duplicate or overlapping SOLID/HATCH fills never double-darken.
   */
  fun computeOverlapKey(bounds: RectD, pointCount: Int, layerHash: Int): Long {
    var h = 1125899906842597L
    h = 31L * h + layerHash.toLong()
    h = 31L * h + pointCount.toLong()
    h = 31L * h + Math.round(bounds.minX * 10.0)
    h = 31L * h + Math.round(bounds.minY * 10.0)
    h = 31L * h + Math.round(bounds.maxX * 10.0)
    h = 31L * h + Math.round(bounds.maxY * 10.0)
    return h
  }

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
