package com.paftacad.renderergl

import com.paftacad.cadcore.PointD
import com.paftacad.cadcore.RectD
import kotlin.math.max

enum class LodLevel(val label: String, val tierIndex: Int) {
  OVERVIEW("LOD-0 Genel", 0),
  MEDIUM("LOD-1 Orta", 1),
  DETAIL("LOD-2 Detay", 2),
}

enum class LodPreference(val label: String) {
  AUTO("Otomatik"),
  PERFORMANCE("Performans Öncelikli"),
  HIGH_DETAIL("Maksimum Detay"),
}

data class RenderTelemetry(
  val visibleEntityCount: Int = 0,
  val totalEntityCount: Int = 0,
  val culledVerticesPercent: Int = 0,
  val lodLevel: LodLevel = LodLevel.OVERVIEW,
  val pixelsPerWorldUnit: Double = 0.1,
  val zoomPercent: Int = 100,
  val frameTimeMs: Float = 0f,
  val drawCallCount: Int = 0,
  val cameraCenter: PointD = PointD(0.0, 0.0),
)

data class MeasurementState(
  val isActive: Boolean = false,
  val startPoint: PointD? = null,
  val endPoint: PointD? = null,
  val snappedPoint: PointD? = null,
) {
  val distanceWorld: Double?
    get() {
      val s = startPoint ?: return null
      val e = endPoint ?: return null
      return s.distanceTo(e)
    }
  val deltaX: Double? get() = if (startPoint != null && endPoint != null) kotlin.math.abs(endPoint.x - startPoint.x) else null
  val deltaY: Double? get() = if (startPoint != null && endPoint != null) kotlin.math.abs(endPoint.y - startPoint.y) else null
}

/**
 * Double-precision 2D CAD camera.
 * Keeps center in Double precision so vertices submitted to OpenGL ES float32 buffers are
 * origin-shifted relative to (centerX, centerY) — preventing precision jitter on 20m+ drawings.
 */
class ViewportCamera {
  @Volatile var centerX: Double = 10000.0
    private set
  @Volatile var centerY: Double = 1000.0
    private set
  @Volatile var pixelsPerUnit: Double = 0.05
    private set
  @Volatile var fitPixelsPerUnit: Double = 0.05
    private set
  @Volatile var viewWidthPx: Int = 1080
    private set
  @Volatile var viewHeightPx: Int = 1920
    private set

  private var minScale: Double = 0.002
  private var maxScale: Double = 200.0

  @Synchronized
  fun setViewportSize(width: Int, height: Int) {
    if (width <= 0 || height <= 0) return
    viewWidthPx = width
    viewHeightPx = height
  }

  @Synchronized
  fun fitToBounds(bounds: RectD, paddingFraction: Double = 0.08) {
    if (bounds.isEmpty || viewWidthPx <= 0 || viewHeightPx <= 0) return
    centerX = bounds.centerX
    centerY = bounds.centerY
    val usableW = viewWidthPx * (1.0 - paddingFraction * 2.0)
    val usableH = viewHeightPx * (1.0 - paddingFraction * 2.0)
    val scaleX = usableW / max(bounds.width, 1.0)
    val scaleY = usableH / max(bounds.height, 1.0)
    val fit = minOf(scaleX, scaleY).coerceAtLeast(1e-5)
    fitPixelsPerUnit = fit
    pixelsPerUnit = fit
    minScale = fit * 0.35
    maxScale = fit * 120.0
  }

  @Synchronized
  fun panByScreenDelta(dxPx: Float, dyPx: Float) {
    if (pixelsPerUnit <= 0.0) return
    centerX -= dxPx / pixelsPerUnit
    // Screen Y grows down; CAD world Y grows up
    centerY += dyPx / pixelsPerUnit
  }

  @Synchronized
  fun zoomAtScreenPoint(factor: Float, focalX: Float, focalY: Float) {
    val before = screenToWorld(focalX, focalY)
    val nextScale = (pixelsPerUnit * factor).coerceIn(minScale, maxScale)
    pixelsPerUnit = nextScale
    val after = screenToWorld(focalX, focalY)
    centerX += (before.x - after.x)
    centerY += (before.y - after.y)
  }

  @Synchronized
  fun worldBounds(marginFraction: Double = 0.05): RectD {
    val halfW = (viewWidthPx * 0.5) / max(pixelsPerUnit, 1e-6)
    val halfH = (viewHeightPx * 0.5) / max(pixelsPerUnit, 1e-6)
    val padW = halfW * marginFraction
    val padH = halfH * marginFraction
    return RectD(
      minX = centerX - halfW - padW,
      minY = centerY - halfH - padH,
      maxX = centerX + halfW + padW,
      maxY = centerY + halfH + padH,
    )
  }

  @Synchronized
  fun worldToScreen(point: PointD): Pair<Float, Float> {
    val sx = ((point.x - centerX) * pixelsPerUnit + viewWidthPx * 0.5).toFloat()
    val sy = (viewHeightPx * 0.5 - (point.y - centerY) * pixelsPerUnit).toFloat()
    return sx to sy
  }

  @Synchronized
  fun screenToWorld(sx: Float, sy: Float): PointD {
    val wx = (sx - viewWidthPx * 0.5) / max(pixelsPerUnit, 1e-6) + centerX
    val wy = (viewHeightPx * 0.5 - sy) / max(pixelsPerUnit, 1e-6) + centerY
    return PointD(wx, wy)
  }

  @Synchronized
  fun zoomPercent(): Int {
    if (fitPixelsPerUnit <= 0.0) return 100
    return ((pixelsPerUnit / fitPixelsPerUnit) * 100.0).toInt().coerceAtLeast(1)
  }

  @Synchronized
  fun computeLod(preference: LodPreference): LodLevel {
    val zoomRatio = if (fitPixelsPerUnit > 0.0) pixelsPerUnit / fitPixelsPerUnit else 1.0
    return when (preference) {
      LodPreference.PERFORMANCE -> when {
        zoomRatio < 3.5 -> LodLevel.OVERVIEW
        zoomRatio < 8.0 -> LodLevel.MEDIUM
        else -> LodLevel.DETAIL
      }
      LodPreference.HIGH_DETAIL -> when {
        zoomRatio < 1.05 -> LodLevel.MEDIUM
        else -> LodLevel.DETAIL
      }
      LodPreference.AUTO -> when {
        zoomRatio < 1.65 -> LodLevel.OVERVIEW
        zoomRatio < 4.2 -> LodLevel.MEDIUM
        else -> LodLevel.DETAIL
      }
    }
  }

  @Synchronized
  fun snapshot(): CameraSnapshot = CameraSnapshot(
    centerX = centerX,
    centerY = centerY,
    pixelsPerUnit = pixelsPerUnit,
    viewWidthPx = viewWidthPx,
    viewHeightPx = viewHeightPx,
    zoomPercent = zoomPercent(),
  )
}

data class CameraSnapshot(
  val centerX: Double,
  val centerY: Double,
  val pixelsPerUnit: Double,
  val viewWidthPx: Int,
  val viewHeightPx: Int,
  val zoomPercent: Int,
) {
  fun worldToScreen(point: PointD): Pair<Float, Float> {
    val sx = ((point.x - centerX) * pixelsPerUnit + viewWidthPx * 0.5).toFloat()
    val sy = (viewHeightPx * 0.5 - (point.y - centerY) * pixelsPerUnit).toFloat()
    return sx to sy
  }
}
