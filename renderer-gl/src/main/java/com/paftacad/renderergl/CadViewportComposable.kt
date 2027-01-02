package com.paftacad.renderergl

import android.graphics.Paint
import android.opengl.GLSurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.paftacad.cadcore.AciColors
import com.paftacad.cadcore.CadEntity
import com.paftacad.cadcore.CadUnit
import com.paftacad.cadcore.PointD
import com.paftacad.cadcore.RectD
import com.paftacad.cadcore.RenderDocument
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

class CadViewportController {
  internal val camera = ViewportCamera()
  internal var glView: GLSurfaceView? = null

  fun fitToDocument(doc: RenderDocument?) {
    if (doc == null) return
    camera.fitToBounds(doc.bounds)
    requestRender()
  }

  fun requestRender() {
    glView?.requestRender()
  }

  fun zoomBy(factor: Float) {
    camera.zoomAtScreenPoint(factor, camera.viewWidthPx * 0.5f, camera.viewHeightPx * 0.5f)
    requestRender()
  }

  fun findSnapPoint(doc: RenderDocument?, screenX: Float, screenY: Float, visibleLayers: Set<String>): PointD {
    val rawWorld = camera.screenToWorld(screenX, screenY)
    if (doc == null) return rawWorld
    val snapRadiusWorld = 24.0 / camera.pixelsPerUnit.coerceAtLeast(1e-6)
    val queryBox = RectD(
      rawWorld.x - snapRadiusWorld,
      rawWorld.y - snapRadiusWorld,
      rawWorld.x + snapRadiusWorld,
      rawWorld.y + snapRadiusWorld,
    )
    val candidates = doc.spatialIndex.query(queryBox)
    var bestPoint: PointD? = null
    var bestDist = snapRadiusWorld
    for (e in candidates) {
      if (visibleLayers.isNotEmpty() && e.layer !in visibleLayers) continue
      val pts = when (e) {
        is CadEntity.Line -> listOf(e.start, e.end)
        is CadEntity.Polyline -> e.points
        is CadEntity.Circle -> listOf(e.center)
        is CadEntity.Arc -> listOf(e.center)
        is CadEntity.Point -> listOf(e.location)
        is CadEntity.Insert -> listOf(e.position)
        else -> emptyList()
      }
      for (p in pts) {
        val d = rawWorld.distanceTo(p)
        if (d < bestDist) {
          bestDist = d
          bestPoint = p
        }
      }
    }
    return bestPoint ?: rawWorld
  }
}

@Composable
fun CadGlViewport(
  document: RenderDocument,
  visibleLayers: Set<String>,
  darkBackground: Boolean,
  showGrid: Boolean,
  lodPreference: LodPreference,
  measurement: MeasurementState,
  displayUnit: CadUnit,
  controller: CadViewportController,
  onTelemetry: (RenderTelemetry) -> Unit,
  onMeasurementTap: (PointD) -> Unit,
  modifier: Modifier = Modifier,
) {
  var overlaySnapshot by remember { mutableStateOf<CameraSnapshot?>(null) }
  var visibleTexts by remember { mutableStateOf<List<CadEntity.Text>>(emptyList()) }

  val currentDoc by rememberUpdatedState(document)
  val currentVisibleLayers by rememberUpdatedState(visibleLayers)
  val currentMeasurement by rememberUpdatedState(measurement)
  val currentOnMeasurementTap by rememberUpdatedState(onMeasurementTap)
  val currentOnTelemetry by rememberUpdatedState(onTelemetry)

  val renderer = remember {
    CadGlRenderer(controller.camera) { telemetry, snap, texts ->
      overlaySnapshot = snap
      visibleTexts = texts
      currentOnTelemetry(telemetry)
    }
  }

  // Keep renderer properties synced and trigger dirty render
  LaunchedEffect(document, visibleLayers, darkBackground, showGrid, lodPreference) {
    val isNewDoc = renderer.document?.sourceUri != document.sourceUri
    renderer.document = document
    renderer.visibleLayers = visibleLayers
    renderer.darkBackground = darkBackground
    renderer.showGrid = showGrid
    renderer.lodPreference = lodPreference
    if (isNewDoc) {
      controller.camera.fitToBounds(document.bounds)
    }
    controller.requestRender()
  }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> controller.glView?.onResume()
        Lifecycle.Event.ON_PAUSE -> controller.glView?.onPause()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      controller.glView = null
    }
  }

  val density = LocalDensity.current
  val textPaint = remember(darkBackground) {
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.FILL
      isSubpixelText = true
      typeface = android.graphics.Typeface.MONOSPACE
    }
  }
  val labelBgPaint = remember(darkBackground) {
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = if (darkBackground) android.graphics.Color.argb(220, 15, 23, 36)
      else android.graphics.Color.argb(230, 255, 255, 255)
      style = Paint.Style.FILL
    }
  }
  val labelTextPaint = remember(darkBackground) {
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = if (darkBackground) android.graphics.Color.rgb(252, 211, 77)
      else android.graphics.Color.rgb(180, 83, 9)
      textSize = with(density) { 12.sp.toPx() }
      isFakeBoldText = true
      typeface = android.graphics.Typeface.MONOSPACE
    }
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .pointerInput(controller) {
        detectTransformGestures { centroid, pan, zoom, _ ->
          if (zoom != 1f) {
            controller.camera.zoomAtScreenPoint(zoom, centroid.x, centroid.y)
          }
          if (pan != Offset.Zero) {
            controller.camera.panByScreenDelta(pan.x, pan.y)
          }
          controller.requestRender()
        }
      }
      .pointerInput(controller, currentMeasurement.isActive) {
        detectTapGestures(
          onDoubleTap = { offset ->
            if (!currentMeasurement.isActive) {
              val zoomRatio = controller.camera.zoomPercent()
              val factor = if (zoomRatio < 260) 2.6f else 0.35f
              controller.camera.zoomAtScreenPoint(factor, offset.x, offset.y)
              controller.requestRender()
            }
          },
          onTap = { offset ->
            if (currentMeasurement.isActive) {
              val snapped = controller.findSnapPoint(
                doc = currentDoc,
                screenX = offset.x,
                screenY = offset.y,
                visibleLayers = currentVisibleLayers,
              )
              currentOnMeasurementTap(snapped)
              controller.requestRender()
            }
          },
        )
      },
  ) {
    AndroidView(
      factory = { context ->
        GLSurfaceView(context).apply {
          setEGLContextClientVersion(2)
          preserveEGLContextOnPause = true
          renderer.document = currentDoc
          renderer.visibleLayers = currentVisibleLayers
          renderer.darkBackground = darkBackground
          renderer.showGrid = showGrid
          renderer.lodPreference = lodPreference
          setRenderer(renderer)
          renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
          controller.glView = this
        }
      },
      modifier = Modifier.fillMaxSize(),
    )

    // Ultra-lightweight Compose overlay for culled UTF-8 engineering labels, scale bar & ruler
    Canvas(modifier = Modifier.fillMaxSize()) {
      val snap = overlaySnapshot ?: return@Canvas

      // 1. Visible culled CAD TEXT / MTEXT annotations with rotation, widthFactor & exact anchor alignment
      if (visibleTexts.isNotEmpty()) {
        val native = drawContext.canvas.nativeCanvas
        for (entity in visibleTexts) {
          val (sx, sy) = snap.worldToScreen(entity.position)
          if (sx < -240f || sx > size.width + 240f || sy < -100f || sy > size.height + 100f) continue
          val rawPxHeight = (entity.height * snap.pixelsPerUnit).toFloat()
          if (rawPxHeight < 2.2f) continue
          val pxHeight = rawPxHeight.coerceIn(4f, 64f)
          textPaint.textSize = pxHeight
          textPaint.textScaleX = entity.widthFactor.toFloat().coerceIn(0.35f, 2.5f)
          textPaint.color = AciColors.toArgb(document.resolveAciColor(entity), darkBackground)

          val (align, yOffset) = if (entity.isMText) {
            val hAlign = when (entity.attachment) {
              2, 5, 8 -> Paint.Align.CENTER
              3, 6, 9 -> Paint.Align.RIGHT
              else -> Paint.Align.LEFT
            }
            val dy = when (entity.attachment) {
              1, 2, 3 -> pxHeight * 0.85f  // Top -> shift down from ins_pt
              4, 5, 6 -> pxHeight * 0.35f  // Middle -> center vertically
              else -> 0f                   // Bottom -> baseline at ins_pt
            }
            hAlign to dy
          } else {
            val hAlign = when (entity.horizAlign) {
              1, 4 -> Paint.Align.CENTER
              2 -> Paint.Align.RIGHT
              else -> Paint.Align.LEFT
            }
            val dy = when {
              entity.horizAlign == 4 -> pxHeight * 0.35f
              entity.vertAlign == 3 -> pxHeight * 0.85f
              entity.vertAlign == 2 -> pxHeight * 0.35f
              else -> 0f
            }
            hAlign to dy
          }
          textPaint.textAlign = align

          native.save()
          native.translate(sx, sy)
          if (entity.rotationDeg != 0.0) {
            native.rotate(-entity.rotationDeg.toFloat())
          }
          native.drawText(entity.text, 0f, yOffset, textPaint)
          native.restore()
        }
        // Reset paint state for reuse
        textPaint.textScaleX = 1f
        textPaint.textAlign = Paint.Align.LEFT
      }

      // 2. Active Measurement Ruler Overlay
      val start = measurement.startPoint
      val end = measurement.endPoint
      if (start != null) {
        val (sx1, sy1) = snap.worldToScreen(start)
        val p1 = Offset(sx1, sy1)
        val accent = Color(0xFFF59E0B)
        drawCircle(color = accent, radius = 14f, center = p1, style = Stroke(width = 3.5f))
        drawCircle(color = accent, radius = 4f, center = p1)

        if (end != null) {
          val (sx2, sy2) = snap.worldToScreen(end)
          val p2 = Offset(sx2, sy2)

          // Right-triangle ΔX / ΔY dashed projection lines
          val corner = Offset(p2.x, p1.y)
          val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
          drawLine(color = Color(0x9938BDF8), start = p1, end = corner, strokeWidth = 2f, pathEffect = dash)
          drawLine(color = Color(0x9910B981), start = corner, end = p2, strokeWidth = 2f, pathEffect = dash)

          // Main distance line
          drawLine(color = accent, start = p1, end = p2, strokeWidth = 4f)
          drawCircle(color = accent, radius = 14f, center = p2, style = Stroke(width = 3.5f))
          drawCircle(color = accent, radius = 4f, center = p2)

          val dist = start.distanceTo(end)
          val label = "L = ${document.metadata.units.formatDistance(dist, displayUnit)}"
          val mid = Offset((p1.x + p2.x) * 0.5f, (p1.y + p2.y) * 0.5f - 28f)
          val native = drawContext.canvas.nativeCanvas
          val tw = labelTextPaint.measureText(label)
          native.drawRoundRect(
            mid.x - tw * 0.5f - 16f,
            mid.y - 30f,
            mid.x + tw * 0.5f + 16f,
            mid.y + 12f,
            12f,
            12f,
            labelBgPaint,
          )
          native.drawText(label, mid.x - tw * 0.5f, mid.y - 2f, labelTextPaint)
        }
      }

      // 3. Adaptive metric scale bar (bottom-left above dock)
      val targetPx = 120.0
      val rawWorld = targetPx / snap.pixelsPerUnit.coerceAtLeast(1e-6)
      val pow10 = 10.0.pow(floor(log10(rawWorld)))
      val niceWorld = when {
        rawWorld / pow10 < 2.0 -> pow10
        rawWorld / pow10 < 5.0 -> 2.0 * pow10
        else -> 5.0 * pow10
      }
      val barPx = (niceWorld * snap.pixelsPerUnit).toFloat().coerceIn(48f, 220f)
      val scaleColor = if (darkBackground) Color(0xFFB8C9DC) else Color(0xFF1E3A5F)
      val barLeft = with(density) { 16.dp.toPx() }
      val barY = size.height - with(density) { 116.dp.toPx() }
      drawLine(scaleColor, Offset(barLeft, barY), Offset(barLeft + barPx, barY), strokeWidth = 3f)
      drawLine(scaleColor, Offset(barLeft, barY - 10f), Offset(barLeft, barY + 4f), strokeWidth = 3f)
      drawLine(scaleColor, Offset(barLeft + barPx, barY - 10f), Offset(barLeft + barPx, barY + 4f), strokeWidth = 3f)

      val scaleLabel = document.metadata.units.formatDistance(niceWorld, displayUnit)
      val native = drawContext.canvas.nativeCanvas
      val oldColor = labelTextPaint.color
      val oldSize = labelTextPaint.textSize
      labelTextPaint.color = if (darkBackground) android.graphics.Color.rgb(200, 218, 236) else android.graphics.Color.rgb(30, 58, 95)
      labelTextPaint.textSize = with(density) { 11.sp.toPx() }
      native.drawText(scaleLabel, barLeft, barY - 14f, labelTextPaint)
      labelTextPaint.color = oldColor
      labelTextPaint.textSize = oldSize
    }
  }
}
