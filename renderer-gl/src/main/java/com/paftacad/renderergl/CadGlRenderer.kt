package com.paftacad.renderergl

import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import com.paftacad.cadcore.AciColors
import com.paftacad.cadcore.BulgeMath
import com.paftacad.cadcore.CadEntity
import com.paftacad.cadcore.RenderDocument
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * OpenGL ES 2.0 CAD Renderer with:
 * - Origin-shifted float32 vertex upload (eliminates jitter on 20m+ structural strips)
 * - Quadtree viewport culling (only visible entities are tessellated & uploaded)
 * - Dynamic Level of Detail (skips fine hatch/sub-pixel geometry when zoomed out)
 * - Color-batched GL_LINES draw calls for smooth 60fps pan & zoom
 */
class CadGlRenderer(
  private val camera: ViewportCamera,
  private val onTelemetryUpdate: (RenderTelemetry, CameraSnapshot, List<CadEntity.Text>) -> Unit,
) : GLSurfaceView.Renderer {

  private var programId: Int = 0
  private var posHandle: Int = 0
  private var colorHandle: Int = 0
  private var scaleHandle: Int = 0

  @Volatile var document: RenderDocument? = null
  @Volatile var visibleLayers: Set<String> = emptySet()
  @Volatile var darkBackground: Boolean = true
  @Volatile var showGrid: Boolean = true
  @Volatile var lodPreference: LodPreference = LodPreference.AUTO

  private val reusableQuery = ArrayList<CadEntity>(4096)
  private val reusableHatchQuery = ArrayList<CadEntity>(2048)
  private val reusableVisibleTexts = ArrayList<CadEntity.Text>(256)
  private val colorBuckets = HashMap<Int, FloatArrayBuilder>(16)
  private val fillBuckets = HashMap<Int, FloatArrayBuilder>(16)
  private val hatchLineBuckets = HashMap<Int, FloatArrayBuilder>(16)
  private val drawnSolidFillKeys = HashSet<Long>(512)
  private val deferredBoundaryHatches = ArrayList<CadEntity.HatchFill>(256)

  private companion object {
    const val MAX_HATCH_SEGMENTS_PER_FRAME = 14_000
    const val MAX_FILL_TRIANGLES_PER_FRAME = 20_000
  }

  private var vertexBuffer: FloatBuffer = allocateFloatBuffer(64 * 1024)
  private var lastTelemetryPostMs = 0L

  private class FloatArrayBuilder(initialFloats: Int = 1024) {
    var data = FloatArray(initialFloats)
    var size = 0

    fun clear() {
      size = 0
    }

    fun addSegment(x1: Float, y1: Float, x2: Float, y2: Float) {
      if (size + 4 > data.size) {
        data = data.copyOf(data.size * 2)
      }
      data[size++] = x1
      data[size++] = y1
      data[size++] = x2
      data[size++] = y2
    }

    fun addTriangle(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
      if (size + 6 > data.size) {
        data = data.copyOf(data.size * 2)
      }
      data[size++] = x1
      data[size++] = y1
      data[size++] = x2
      data[size++] = y2
      data[size++] = x3
      data[size++] = y3
    }
  }

  override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
    GLES20.glDisable(GLES20.GL_DEPTH_TEST)
    GLES20.glEnable(GLES20.GL_BLEND)
    GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

    val vertexShaderCode = """
      attribute vec2 aPosition;
      uniform vec2 uScale;
      void main() {
        gl_Position = vec4(aPosition * uScale, 0.0, 1.0);
      }
    """.trimIndent()

    val fragmentShaderCode = """
      precision mediump float;
      uniform vec4 uColor;
      void main() {
        gl_FragColor = uColor;
      }
    """.trimIndent()

    val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexShaderCode)
    val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentShaderCode)
    programId = GLES20.glCreateProgram().also { prog ->
      GLES20.glAttachShader(prog, vs)
      GLES20.glAttachShader(prog, fs)
      GLES20.glLinkProgram(prog)
    }
    posHandle = GLES20.glGetAttribLocation(programId, "aPosition")
    colorHandle = GLES20.glGetUniformLocation(programId, "uColor")
    scaleHandle = GLES20.glGetUniformLocation(programId, "uScale")
  }

  override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
    GLES20.glViewport(0, 0, width, height)
    val hadValidSize = camera.viewWidthPx > 0 && camera.viewHeightPx > 0
    camera.setViewportSize(width, height)
    val doc = document
    if (doc != null && !hadValidSize) {
      camera.fitToBounds(doc.bounds)
    }
  }

  override fun onDrawFrame(gl: GL10?) {
    val frameStartNs = System.nanoTime()

    val bg = if (darkBackground) Color.rgb(11, 17, 24) else Color.rgb(243, 246, 250)
    GLES20.glClearColor(
      Color.red(bg) / 255f,
      Color.green(bg) / 255f,
      Color.blue(bg) / 255f,
      1f,
    )
    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

    if (programId == 0) return

    val snap = camera.snapshot()
    if (snap.viewWidthPx <= 0 || snap.viewHeightPx <= 0) return

    GLES20.glUseProgram(programId)
    val scaleX = (2.0 * snap.pixelsPerUnit / snap.viewWidthPx).toFloat()
    val scaleY = (2.0 * snap.pixelsPerUnit / snap.viewHeightPx).toFloat()
    GLES20.glUniform2f(scaleHandle, scaleX, scaleY)
    GLES20.glEnableVertexAttribArray(posHandle)

    var drawCalls = 0
    val worldBounds = camera.worldBounds(0.06)

    // 1. Engineering background grid
    if (showGrid) {
      val gridColor = if (darkBackground) {
        Color.argb(38, 92, 132, 172)
      } else {
        Color.argb(40, 50, 90, 130)
      }
      val gridBuilder = obtainBucket(gridColor)
      gridBuilder.clear()
      buildGrid(gridBuilder, worldBounds, snap)
      if (gridBuilder.size > 0) {
        drawBucket(gridBuilder, gridColor, 1f)
        drawCalls++
      }
    }

    // 2. Spatial-indexed DXF entities with LOD culling
    val doc = document
    var visibleCount = 0
    val totalCount = doc?.metadata?.entityCount ?: 0
    val lod = camera.computeLod(lodPreference)
    reusableVisibleTexts.clear()

    if (doc != null) {
      val layers = visibleLayers
      doc.spatialIndex.query(worldBounds, reusableQuery)
      val minPixelThreshold = when (lod) {
        LodLevel.OVERVIEW -> 2.4
        LodLevel.MEDIUM -> 1.1
        LodLevel.DETAIL -> 0.25
      }
      val arcSegments = when (lod) {
        LodLevel.OVERVIEW -> 10
        LodLevel.MEDIUM -> 20
        LodLevel.DETAIL -> 36
      }

      colorBuckets.forEach { (_, builder) -> builder.clear() }
      fillBuckets.forEach { (_, builder) -> builder.clear() }
      hatchLineBuckets.forEach { (_, builder) -> builder.clear() }
      val cx = snap.centerX
      val cy = snap.centerY
      val ppu = snap.pixelsPerUnit

      for (i in reusableQuery.indices) {
        val entity = reusableQuery[i]
        if (layers.isNotEmpty() && entity.layer !in layers) continue

        // LOD filtering
        if (lod == LodLevel.OVERVIEW) {
          if (entity is CadEntity.HatchLine || entity is CadEntity.Point) continue
          val spanPx = entity.bounds.maxSpan() * ppu
          if (entity !is CadEntity.Text && spanPx < minPixelThreshold) continue
        } else if (lod == LodLevel.MEDIUM) {
          if (entity is CadEntity.HatchLine) {
            val spanPx = entity.bounds.maxSpan() * ppu
            if (spanPx < 5.0) continue
          }
        }

        if (entity is CadEntity.Text) {
          val textPxHeight = entity.height * ppu
          val minTextPx = when (lod) {
            LodLevel.OVERVIEW -> 7.0
            LodLevel.MEDIUM -> 4.5
            LodLevel.DETAIL -> 2.5
          }
          if (textPxHeight >= minTextPx && reusableVisibleTexts.size < 400) {
            reusableVisibleTexts.add(entity)
          }
          visibleCount++
          continue
        }

        val argb = AciColors.toArgb(doc.resolveAciColor(entity), darkBackground)
        val builder = obtainBucket(argb)

        when (entity) {
          is CadEntity.Line -> {
            builder.addSegment(
              (entity.start.x - cx).toFloat(),
              (entity.start.y - cy).toFloat(),
              (entity.end.x - cx).toFloat(),
              (entity.end.y - cy).toFloat(),
            )
          }
          is CadEntity.HatchLine -> {
            builder.addSegment(
              (entity.start.x - cx).toFloat(),
              (entity.start.y - cy).toFloat(),
              (entity.end.x - cx).toFloat(),
              (entity.end.y - cy).toFloat(),
            )
          }
          is CadEntity.Polyline -> {
            val pts = entity.points
            val count = pts.size
            val bulges = entity.bulges
            val segCount = if (entity.closed && count > 2) count else count - 1
            val bulgeSegs = when (lod) {
              LodLevel.OVERVIEW -> 6
              LodLevel.MEDIUM -> 12
              LodLevel.DETAIL -> 20
            }
            val wbMinX = worldBounds.minX
            val wbMaxX = worldBounds.maxX
            val wbMinY = worldBounds.minY
            val wbMaxY = worldBounds.maxY
            for (pIdx in 0 until segCount) {
              val a = pts[pIdx]
              val b = pts[(pIdx + 1) % count]
              val bulge = if (bulges.isNotEmpty()) bulges.getOrElse(pIdx) { 0.0 } else 0.0
              if (kotlin.math.abs(bulge) < 1e-6) {
                if ((a.x < wbMinX && b.x < wbMinX) ||
                  (a.x > wbMaxX && b.x > wbMaxX) ||
                  (a.y < wbMinY && b.y < wbMinY) ||
                  (a.y > wbMaxY && b.y > wbMaxY)
                ) {
                  continue
                }
                builder.addSegment(
                  (a.x - cx).toFloat(),
                  (a.y - cy).toFloat(),
                  (b.x - cx).toFloat(),
                  (b.y - cy).toFloat(),
                )
              } else {
                BulgeMath.tessellateSegment(a, b, bulge, bulgeSegs) { sx1, sy1, sx2, sy2 ->
                  builder.addSegment(
                    (sx1 - cx).toFloat(),
                    (sy1 - cy).toFloat(),
                    (sx2 - cx).toFloat(),
                    (sy2 - cy).toFloat(),
                  )
                }
              }
            }
          }
          is CadEntity.Circle -> {
            val segs = if (entity.radius * ppu < 6.0) 8 else arcSegments
            val r = entity.radius
            val ocx = entity.center.x - cx
            val ocy = entity.center.y - cy
            val step = (2.0 * Math.PI) / segs
            var px = (ocx + r).toFloat()
            var py = ocy.toFloat()
            for (s in 1..segs) {
              val a = s * step
              val nx = (ocx + cos(a) * r).toFloat()
              val ny = (ocy + sin(a) * r).toFloat()
              builder.addSegment(px, py, nx, ny)
              px = nx
              py = ny
            }
          }
          is CadEntity.Arc -> {
            var sweep = entity.endAngleDeg - entity.startAngleDeg
            if (sweep <= 0.0) sweep += 360.0
            val segs = (arcSegments * (sweep / 360.0)).toInt().coerceAtLeast(6)
            val r = entity.radius
            val ocx = entity.center.x - cx
            val ocy = entity.center.y - cy
            val startRad = Math.toRadians(entity.startAngleDeg)
            val stepRad = Math.toRadians(sweep / segs)
            var px = (ocx + cos(startRad) * r).toFloat()
            var py = (ocy + sin(startRad) * r).toFloat()
            for (s in 1..segs) {
              val a = startRad + s * stepRad
              val nx = (ocx + cos(a) * r).toFloat()
              val ny = (ocy + sin(a) * r).toFloat()
              builder.addSegment(px, py, nx, ny)
              px = nx
              py = ny
            }
          }
          is CadEntity.Point -> {
            val half = (4.0 / ppu).toFloat()
            val px = (entity.location.x - cx).toFloat()
            val py = (entity.location.y - cy).toFloat()
            builder.addSegment(px - half, py, px + half, py)
            builder.addSegment(px, py - half, px, py + half)
          }
          is CadEntity.Insert -> {
            // Transformed block anchor diamond + orientation axes using Insert scale ratio & rotation
            val sxRatio = entity.scaleX.coerceIn(-3.0, 3.0).let { if (kotlin.math.abs(it) < 0.25) 0.25 else it }
            val syRatio = entity.scaleY.coerceIn(-3.0, 3.0).let { if (kotlin.math.abs(it) < 0.25) 0.25 else it }
            val base = 7.0 / ppu
            val rad = Math.toRadians(entity.rotationDeg)
            val cosR = cos(rad)
            val sinR = sin(rad)
            val axX = base * sxRatio * cosR
            val axY = base * sxRatio * sinR
            val ayX = -base * syRatio * sinR
            val ayY = base * syRatio * cosR
            val px = (entity.position.x - cx).toFloat()
            val py = (entity.position.y - cy).toFloat()
            val rx = (px + axX).toFloat(); val ry = (py + axY).toFloat()
            val lx = (px - axX).toFloat(); val ly = (py - axY).toFloat()
            val tx = (px + ayX).toFloat(); val ty = (py + ayY).toFloat()
            val bx = (px - ayX).toFloat(); val by = (py - ayY).toFloat()
            builder.addSegment(tx, ty, rx, ry)
            builder.addSegment(rx, ry, bx, by)
            builder.addSegment(bx, by, lx, ly)
            builder.addSegment(lx, ly, tx, ty)
            builder.addSegment(px, py, rx, ry)
            builder.addSegment(px, py, tx, ty)
          }
          is CadEntity.HatchFill -> {
            val fillArgb = HatchFillGeometry.ensureContrastArgb(
              argb,
              darkBackground,
              alpha = if (entity.isSolidFill) 115 else 42,
            )
            val fBuilder = obtainBucket(fillBuckets, fillArgb)
            HatchFillGeometry.triangulatePolygon(entity.loop, cx, cy, 256) { x1, y1, x2, y2, x3, y3 ->
              fBuilder.addTriangle(x1, y1, x2, y2, x3, y3)
            }
          }
          is CadEntity.Text -> Unit
        }
        visibleCount++
      }

      // 2b. Separate quota-bounded HATCH/SOLID layer:
      // - NO synthetic/fabricated pattern stripes!
      // - Pass 1: Real SOLID fills (deduplicated via overlap key) rendered as clean translucent fills
      // - Pass 2: Non-solid / missing-pattern HATCH records rendered as crisp closed boundaries
      //           plus a very low-opacity tint ONLY when not overlapping an existing SOLID fill
      // - Raw HatchLine / fine Polyline segments drawn at DETAIL
      val hatchIndex = doc.hatchSpatialIndex
      if (hatchIndex != null) {
        hatchIndex.query(worldBounds, reusableHatchQuery)
        drawnSolidFillKeys.clear()
        deferredBoundaryHatches.clear()
        val wbMinX = worldBounds.minX
        val wbMaxX = worldBounds.maxX
        val wbMinY = worldBounds.minY
        val wbMaxY = worldBounds.maxY
        var hatchSegmentsDrawn = 0
        var fillTrianglesDrawn = 0
        val minFillSpanPx = if (lod == LodLevel.OVERVIEW) 2.5 else 1.5
        val solidAlpha = when (lod) {
          LodLevel.OVERVIEW -> 84
          LodLevel.MEDIUM -> 92
          LodLevel.DETAIL -> 102
        }
        val softFillAlpha = if (darkBackground) 24 else 18
        val splineFillAlpha = if (darkBackground) 34 else 24
        val boundaryAlpha = if (darkBackground) 145 else 165
        val splineBoundaryAlpha = if (darkBackground) 172 else 188

        for (i in reusableHatchQuery.indices) {
          val entity = reusableHatchQuery[i]
          if (layers.isNotEmpty() && entity.layer !in layers) continue
          val spanPx = entity.bounds.maxSpan() * ppu
          val isSplineHatch = entity is CadEntity.HatchFill && entity.hasSplineBoundary
          val entityMinSpan = if (isSplineHatch) 1.5 else minFillSpanPx
          if (spanPx < entityMinSpan) continue

          val baseArgb = AciColors.toArgb(doc.resolveAciColor(entity), darkBackground)

          when (entity) {
            is CadEntity.HatchFill -> {
              if (entity.isSolidFill) {
                val overlapKey = HatchFillGeometry.computeOverlapKey(
                  entity.bounds,
                  entity.loop.size,
                  entity.layer.hashCode(),
                )
                if (!drawnSolidFillKeys.add(overlapKey)) continue

                if (fillTrianglesDrawn < MAX_FILL_TRIANGLES_PER_FRAME) {
                  val fillArgb = HatchFillGeometry.ensureContrastArgb(baseArgb, darkBackground, solidAlpha)
                  val fBuilder = obtainBucket(fillBuckets, fillArgb)
                  fillTrianglesDrawn += HatchFillGeometry.triangulatePolygon(
                    entity.loop,
                    cx,
                    cy,
                    (MAX_FILL_TRIANGLES_PER_FRAME - fillTrianglesDrawn).coerceAtMost(512),
                  ) { x1, y1, x2, y2, x3, y3 ->
                    fBuilder.addTriangle(x1, y1, x2, y2, x3, y3)
                  }
                }
                if (lod == LodLevel.DETAIL && hatchSegmentsDrawn < MAX_HATCH_SEGMENTS_PER_FRAME) {
                  val outlineArgb = HatchFillGeometry.ensureContrastArgb(baseArgb, darkBackground, 125)
                  val hBuilder = obtainBucket(hatchLineBuckets, outlineArgb)
                  val pts = entity.loop
                  val count = pts.size
                  for (pIdx in 0 until count) {
                    if (hatchSegmentsDrawn >= MAX_HATCH_SEGMENTS_PER_FRAME) break
                    val a = pts[pIdx]
                    val b = pts[(pIdx + 1) % count]
                    if ((a.x < wbMinX && b.x < wbMinX) ||
                      (a.x > wbMaxX && b.x > wbMaxX) ||
                      (a.y < wbMinY && b.y < wbMinY) ||
                      (a.y > wbMaxY && b.y > wbMaxY)
                    ) {
                      continue
                    }
                    hBuilder.addSegment(
                      (a.x - cx).toFloat(),
                      (a.y - cy).toFloat(),
                      (b.x - cx).toFloat(),
                      (b.y - cy).toFloat(),
                    )
                    hatchSegmentsDrawn++
                  }
                }
                visibleCount++
              } else {
                deferredBoundaryHatches.add(entity)
              }
            }
            is CadEntity.HatchLine -> {
              if (lod != LodLevel.DETAIL || hatchSegmentsDrawn >= MAX_HATCH_SEGMENTS_PER_FRAME) continue
              val s = entity.start
              val e = entity.end
              if ((s.x < wbMinX && e.x < wbMinX) ||
                (s.x > wbMaxX && e.x > wbMaxX) ||
                (s.y < wbMinY && e.y < wbMinY) ||
                (s.y > wbMaxY && e.y > wbMaxY)
              ) {
                continue
              }
              val hatchArgb = HatchFillGeometry.ensureContrastArgb(baseArgb, darkBackground, 165)
              val hBuilder = obtainBucket(hatchLineBuckets, hatchArgb)
              hBuilder.addSegment(
                (s.x - cx).toFloat(),
                (s.y - cy).toFloat(),
                (e.x - cx).toFloat(),
                (e.y - cy).toFloat(),
              )
              hatchSegmentsDrawn++
              visibleCount++
            }
            is CadEntity.Polyline -> {
              if (lod != LodLevel.DETAIL || hatchSegmentsDrawn >= MAX_HATCH_SEGMENTS_PER_FRAME) continue
              val hatchArgb = HatchFillGeometry.ensureContrastArgb(baseArgb, darkBackground, 165)
              val hBuilder = obtainBucket(hatchLineBuckets, hatchArgb)
              val pts = entity.points
              val count = pts.size
              val segCount = if (entity.closed && count > 2) count else count - 1
              for (pIdx in 0 until segCount) {
                if (hatchSegmentsDrawn >= MAX_HATCH_SEGMENTS_PER_FRAME) break
                val a = pts[pIdx]
                val b = pts[(pIdx + 1) % count]
                if ((a.x < wbMinX && b.x < wbMinX) ||
                  (a.x > wbMaxX && b.x > wbMaxX) ||
                  (a.y < wbMinY && b.y < wbMinY) ||
                  (a.y > wbMaxY && b.y > wbMaxY)
                ) {
                  continue
                }
                hBuilder.addSegment(
                  (a.x - cx).toFloat(),
                  (a.y - cy).toFloat(),
                  (b.x - cx).toFloat(),
                  (b.y - cy).toFloat(),
                )
                hatchSegmentsDrawn++
              }
              visibleCount++
            }
            else -> Unit
          }
        }

        // Pass 2: Draw non-solid / unsupported / SPLINE-sampled HATCH boundaries without synthetic stripes.
        // Skip soft tint fill if an identical SOLID fill already covers the exact same bounds.
        for (i in deferredBoundaryHatches.indices) {
          val entity = deferredBoundaryHatches[i]
          val spanPx = entity.bounds.maxSpan() * ppu
          val minOverviewSpan = if (entity.hasSplineBoundary) 2.0 else 6.0
          if (lod == LodLevel.OVERVIEW && spanPx < minOverviewSpan) continue

          val baseArgb = AciColors.toArgb(doc.resolveAciColor(entity), darkBackground)
          val overlapKey = HatchFillGeometry.computeOverlapKey(
            entity.bounds,
            entity.loop.size,
            entity.layer.hashCode(),
          )
          val overlapsSolid = overlapKey in drawnSolidFillKeys
          val effectiveFillAlpha = if (entity.hasSplineBoundary) splineFillAlpha else softFillAlpha
          val effectiveOutlineAlpha = if (entity.hasSplineBoundary) splineBoundaryAlpha else boundaryAlpha

          if (!overlapsSolid && fillTrianglesDrawn < MAX_FILL_TRIANGLES_PER_FRAME) {
            val fillArgb = HatchFillGeometry.ensureContrastArgb(baseArgb, darkBackground, effectiveFillAlpha)
            val fBuilder = obtainBucket(fillBuckets, fillArgb)
            fillTrianglesDrawn += HatchFillGeometry.triangulatePolygon(
              entity.loop,
              cx,
              cy,
              (MAX_FILL_TRIANGLES_PER_FRAME - fillTrianglesDrawn).coerceAtMost(512),
            ) { x1, y1, x2, y2, x3, y3 ->
              fBuilder.addTriangle(x1, y1, x2, y2, x3, y3)
            }
          }

          if (!overlapsSolid && hatchSegmentsDrawn < MAX_HATCH_SEGMENTS_PER_FRAME) {
            val outlineArgb = HatchFillGeometry.ensureContrastArgb(baseArgb, darkBackground, effectiveOutlineAlpha)
            val hBuilder = obtainBucket(hatchLineBuckets, outlineArgb)
            val pts = entity.loop
            val count = pts.size
            for (pIdx in 0 until count) {
              if (hatchSegmentsDrawn >= MAX_HATCH_SEGMENTS_PER_FRAME) break
              val a = pts[pIdx]
              val b = pts[(pIdx + 1) % count]
              if ((a.x < wbMinX && b.x < wbMinX) ||
                (a.x > wbMaxX && b.x > wbMaxX) ||
                (a.y < wbMinY && b.y < wbMinY) ||
                (a.y > wbMaxY && b.y > wbMaxY)
              ) {
                continue
              }
              hBuilder.addSegment(
                (a.x - cx).toFloat(),
                (a.y - cy).toFloat(),
                (b.x - cx).toFloat(),
                (b.y - cy).toFloat(),
              )
              hatchSegmentsDrawn++
            }
          }
          visibleCount++
        }
      }

      // Draw order: 1) solid/pattern fills -> 2) pattern scanlines -> 3) crisp main geometry
      fillBuckets.forEach { (color, builder) ->
        if (builder.size > 0) {
          drawBucketMode(builder, color, GLES20.GL_TRIANGLES, 1f)
          drawCalls++
        }
      }
      hatchLineBuckets.forEach { (color, builder) ->
        if (builder.size > 0) {
          drawBucketMode(builder, color, GLES20.GL_LINES, 1.25f)
          drawCalls++
        }
      }
      val mainWidth = if (lod == LodLevel.DETAIL) 2.2f else 1.6f
      colorBuckets.forEach { (color, builder) ->
        if (builder.size > 0) {
          drawBucketMode(builder, color, GLES20.GL_LINES, mainWidth)
          drawCalls++
        }
      }
    }

    GLES20.glDisableVertexAttribArray(posHandle)

    val frameTimeMs = (System.nanoTime() - frameStartNs) / 1_000_000f
    val culledPct = if (totalCount > 0) {
      (((totalCount - visibleCount).coerceAtLeast(0).toDouble() / totalCount) * 100.0).toInt()
    } else {
      0
    }

    val nowMs = System.currentTimeMillis()
    if (nowMs - lastTelemetryPostMs >= 16L || visibleCount < 500) {
      lastTelemetryPostMs = nowMs
      val telemetry = RenderTelemetry(
        visibleEntityCount = visibleCount,
        totalEntityCount = totalCount,
        culledVerticesPercent = culledPct,
        lodLevel = lod,
        pixelsPerWorldUnit = snap.pixelsPerUnit,
        zoomPercent = snap.zoomPercent,
        frameTimeMs = frameTimeMs,
        drawCallCount = drawCalls,
        cameraCenter = com.paftacad.cadcore.PointD(snap.centerX, snap.centerY),
      )
      onTelemetryUpdate(telemetry, snap, reusableVisibleTexts.toList())
    }
  }

  private fun buildGrid(
    builder: FloatArrayBuilder,
    worldBounds: com.paftacad.cadcore.RectD,
    snap: CameraSnapshot,
  ) {
    val targetPxSpacing = 96.0
    val rawStep = targetPxSpacing / snap.pixelsPerUnit.coerceAtLeast(1e-6)
    val power = 10.0.pow(floor(log10(rawStep)))
    val normalized = rawStep / power
    val step = when {
      normalized < 2.0 -> power
      normalized < 5.0 -> 2.0 * power
      else -> 5.0 * power
    }

    val cx = snap.centerX
    val cy = snap.centerY
    val startX = floor(worldBounds.minX / step) * step
    val endX = ceil(worldBounds.maxX / step) * step
    val startY = floor(worldBounds.minY / step) * step
    val endY = ceil(worldBounds.maxY / step) * step

    var x = startX
    var guard = 0
    while (x <= endX && guard++ < 80) {
      val fx = (x - cx).toFloat()
      builder.addSegment(fx, (worldBounds.minY - cy).toFloat(), fx, (worldBounds.maxY - cy).toFloat())
      x += step
    }
    var y = startY
    guard = 0
    while (y <= endY && guard++ < 80) {
      val fy = (y - cy).toFloat()
      builder.addSegment((worldBounds.minX - cx).toFloat(), fy, (worldBounds.maxX - cx).toFloat(), fy)
      y += step
    }
  }

  private fun obtainBucket(argb: Int): FloatArrayBuilder {
    return colorBuckets.getOrPut(argb) { FloatArrayBuilder(2048) }
  }

  private fun obtainBucket(
    map: HashMap<Int, FloatArrayBuilder>,
    argb: Int,
  ): FloatArrayBuilder {
    return map.getOrPut(argb) { FloatArrayBuilder(2048) }
  }

  private fun drawBucket(builder: FloatArrayBuilder, argb: Int, lineWidth: Float) {
    drawBucketMode(builder, argb, GLES20.GL_LINES, lineWidth)
  }

  private fun drawBucketMode(
    builder: FloatArrayBuilder,
    argb: Int,
    mode: Int,
    lineWidth: Float,
  ) {
    val floatCount = builder.size
    if (floatCount <= 0) return

    if (vertexBuffer.capacity() < floatCount) {
      vertexBuffer = allocateFloatBuffer((floatCount * 1.5f).toInt().coerceAtLeast(64 * 1024))
    }
    vertexBuffer.position(0)
    vertexBuffer.put(builder.data, 0, floatCount)
    vertexBuffer.position(0)

    if (mode == GLES20.GL_LINES) {
      GLES20.glLineWidth(lineWidth)
    }
    GLES20.glUniform4f(
      colorHandle,
      Color.red(argb) / 255f,
      Color.green(argb) / 255f,
      Color.blue(argb) / 255f,
      Color.alpha(argb) / 255f,
    )
    GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
    GLES20.glDrawArrays(mode, 0, floatCount / 2)
  }

  private fun compileShader(type: Int, code: String): Int {
    val shader = GLES20.glCreateShader(type)
    GLES20.glShaderSource(shader, code)
    GLES20.glCompileShader(shader)
    return shader
  }

  private fun allocateFloatBuffer(capacity: Int): FloatBuffer {
    return ByteBuffer.allocateDirect(capacity * 4)
      .order(ByteOrder.nativeOrder())
      .asFloatBuffer()
  }
}
