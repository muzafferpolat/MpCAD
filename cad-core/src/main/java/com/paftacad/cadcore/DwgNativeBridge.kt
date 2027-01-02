package com.paftacad.cadcore

/**
 * Callback receiver invoked by the native LibreDWG JNI wrapper (`dwg_jni.cpp`) while streaming
 * parsed DWG geometry into JVM/Kotlin models without holding raw C structs in memory.
 */
interface DwgGeometrySink {
  fun onLayer(name: String, aciColor: Int, isVisible: Boolean, isFrozen: Boolean)
  fun onLine(layer: String, aciColor: Int, x1: Double, y1: Double, x2: Double, y2: Double)
  fun onPolyline(layer: String, aciColor: Int, coordsXY: DoubleArray, closed: Boolean)
  fun onPolylineWithBulges(
    layer: String,
    aciColor: Int,
    coordsXY: DoubleArray,
    bulges: DoubleArray,
    closed: Boolean,
  ) = onPolyline(layer, aciColor, coordsXY, closed)
  fun onArc(layer: String, aciColor: Int, cx: Double, cy: Double, radius: Double, startAngleDeg: Double, endAngleDeg: Double)
  fun onCircle(layer: String, aciColor: Int, cx: Double, cy: Double, radius: Double)
  fun onText(layer: String, aciColor: Int, x: Double, y: Double, height: Double, rotationDeg: Double, value: String)
  fun onTextEx(
    layer: String,
    aciColor: Int,
    x: Double,
    y: Double,
    height: Double,
    rotationDeg: Double,
    value: String,
    isMText: Boolean,
  ) = onText(layer, aciColor, x, y, height, rotationDeg, value)
  fun onTextStyled(
    layer: String,
    aciColor: Int,
    x: Double,
    y: Double,
    height: Double,
    rotationDeg: Double,
    value: String,
    isMText: Boolean,
    widthFactor: Double,
    horizAlign: Int,
    vertAlign: Int,
    attachment: Int,
    rectWidth: Double,
  ) = onTextEx(layer, aciColor, x, y, height, rotationDeg, value, isMText)
  fun onInsert(layer: String, aciColor: Int, blockName: String, x: Double, y: Double, scaleX: Double, scaleY: Double, rotationDeg: Double)
  fun onHatchSegment(layer: String, aciColor: Int, x1: Double, y1: Double, x2: Double, y2: Double) = Unit
  fun onHatchBoundary(
    layer: String,
    aciColor: Int,
    coordsXY: DoubleArray,
    isSolidFill: Boolean,
    patternName: String,
    patternAngleDeg: Double,
    patternScale: Double,
    isDouble: Boolean,
  ) = Unit
  fun onHatchBoundaryEx(
    layer: String,
    aciColor: Int,
    coordsXY: DoubleArray,
    isSolidFill: Boolean,
    patternName: String,
    patternAngleDeg: Double,
    patternScale: Double,
    isDouble: Boolean,
    hasSplineBoundary: Boolean,
  ) = onHatchBoundary(layer, aciColor, coordsXY, isSolidFill, patternName, patternAngleDeg, patternScale, isDouble)
  fun onSolid(layer: String, aciColor: Int, coordsXY: DoubleArray) = Unit
  fun onHeaderInfo(
    insUnitsCode: Int,
    extMinX: Double,
    extMinY: Double,
    extMaxX: Double,
    extMaxY: Double,
    hasValidExtents: Boolean,
  ) = Unit
  fun onDiagnosticSummary(summary: String, blocksExpanded: Int) = Unit
  fun onSkipBreakdown(
    blocksSkippedMissingHeader: Int,
    blocksSkippedEmpty: Int,
    blocksSkippedMaxDepth: Int,
    blocksSkippedCycle: Int,
    anonBlocksExpanded: Int,
    hatchSplineFallback: Int,
    hatchSkippedSpline: Int,
    hatchSkippedBounds: Int,
    hatchSkippedQuota: Int,
  ) = Unit
  fun onSummary(unsupportedSkipped: Int, proxySkipped: Int, isExperimentalPartial: Boolean) = Unit
  fun onExtendedSummary(
    unsupportedSkipped: Int,
    proxySkipped: Int,
    hatchCount: Int,
    solidCount: Int,
    hatchSkipped: Int,
    isExperimentalPartial: Boolean,
  ) = onSummary(unsupportedSkipped, proxySkipped, isExperimentalPartial)
}

/**
 * Safe Kotlin accumulator implementing [DwgGeometrySink] that builds a unified [RenderDocument]
 * + [Quadtree] compatible with `:renderer-gl`.
 * Keeps `HATCH` and `SOLID` fills in a separate quota-bounded list and computes outlier-safe
 * bounds strictly from valid primary geometry cross-checked against DWG `EXTMIN`/`EXTMAX`.
 */
class CadDocumentSinkBuilder(
  private val fileName: String,
  private val sourceUri: String,
  private val fileSizeBytes: Long,
  private val maxEntities: Int = 250_000,
  private val maxHatchEntities: Int = 120_000,
) : DwgGeometrySink {

  private val layers = linkedMapOf<String, CadLayer>("0" to CadLayer("0", aciColor = 7, isVisible = true))
  private val layerCounts = hashMapOf<String, Int>()
  private val entities = ArrayList<CadEntity>(1024)
  private val hatchEntities = ArrayList<CadEntity>(512)
  private var primaryBounds = RectD.EMPTY
  private var fallbackBounds = RectD.EMPTY
  private var entityBounds = RectD.EMPTY
  private var hatchBounds = RectD.EMPTY
  private var headerExtents: RectD? = null
  private var headerUnits: CadUnit = CadUnit.MILLIMETERS
  private var hasHeaderUnits = false
  private var nextId = 1
  private var truncated = false

  var lines = 0; private set
  var polylines = 0; private set
  var arcs = 0; private set
  var circles = 0; private set
  var texts = 0; private set
  var inserts = 0; private set
  var hatches = 0; private set
  var solids = 0; private set
  var hatchSkipped = 0; private set
  var unsupportedSkipped = 0; private set
  var proxySkipped = 0; private set
  var blocksExpanded = 0; private set
  var anonBlocksExpanded = 0; private set
  var blocksSkippedMissingHeader = 0; private set
  var blocksSkippedEmpty = 0; private set
  var blocksSkippedMaxDepth = 0; private set
  var blocksSkippedCycle = 0; private set
  var hatchSplineFallback = 0; private set
  var hatchSkippedSpline = 0; private set
  var hatchSkippedBounds = 0; private set
  var hatchSkippedQuota = 0; private set
  var diagnosticSummary = ""; private set
  var isExperimentalPartial = false; private set

  override fun onHeaderInfo(
    insUnitsCode: Int,
    extMinX: Double,
    extMinY: Double,
    extMaxX: Double,
    extMaxY: Double,
    hasValidExtents: Boolean,
  ) {
    if (insUnitsCode > 0) {
      headerUnits = CadUnit.fromDxfCode(insUnitsCode)
      hasHeaderUnits = true
    }
    if (hasValidExtents &&
      isReasonableCoord(extMinX) && isReasonableCoord(extMinY) &&
      isReasonableCoord(extMaxX) && isReasonableCoord(extMaxY) &&
      extMaxX > extMinX && extMaxY > extMinY
    ) {
      val rect = RectD(extMinX, extMinY, extMaxX, extMaxY)
      if (rect.width < MAX_VALID_SPAN && rect.height < MAX_VALID_SPAN) {
        headerExtents = rect
      }
    }
  }

  override fun onDiagnosticSummary(summary: String, blocksExpanded: Int) {
    this.diagnosticSummary = summary
    this.blocksExpanded = blocksExpanded.coerceAtLeast(0)
  }

  override fun onSkipBreakdown(
    blocksSkippedMissingHeader: Int,
    blocksSkippedEmpty: Int,
    blocksSkippedMaxDepth: Int,
    blocksSkippedCycle: Int,
    anonBlocksExpanded: Int,
    hatchSplineFallback: Int,
    hatchSkippedSpline: Int,
    hatchSkippedBounds: Int,
    hatchSkippedQuota: Int,
  ) {
    this.blocksSkippedMissingHeader = blocksSkippedMissingHeader.coerceAtLeast(0)
    this.blocksSkippedEmpty = blocksSkippedEmpty.coerceAtLeast(0)
    this.blocksSkippedMaxDepth = blocksSkippedMaxDepth.coerceAtLeast(0)
    this.blocksSkippedCycle = blocksSkippedCycle.coerceAtLeast(0)
    this.anonBlocksExpanded = anonBlocksExpanded.coerceAtLeast(0)
    this.hatchSplineFallback = maxOf(this.hatchSplineFallback, hatchSplineFallback.coerceAtLeast(0))
    this.hatchSkippedSpline = maxOf(this.hatchSkippedSpline, hatchSkippedSpline.coerceAtLeast(0))
    this.hatchSkippedBounds = maxOf(this.hatchSkippedBounds, hatchSkippedBounds.coerceAtLeast(0))
    this.hatchSkippedQuota = maxOf(this.hatchSkippedQuota, hatchSkippedQuota.coerceAtLeast(0))
  }

  override fun onLayer(name: String, aciColor: Int, isVisible: Boolean, isFrozen: Boolean) {
    val cleanName = CadTextNormalizer.normalizeLayerName(name)
    layers[cleanName] = CadLayer(
      name = cleanName,
      aciColor = kotlin.math.abs(aciColor).coerceIn(1, 255),
      isVisible = isVisible && !isFrozen,
      isFrozen = isFrozen,
    )
  }

  override fun onLine(layer: String, aciColor: Int, x1: Double, y1: Double, x2: Double, y2: Double) {
    if (!isReasonableCoord(x1) || !isReasonableCoord(y1) || !isReasonableCoord(x2) || !isReasonableCoord(y2)) return
    val cleanLayer = CadTextNormalizer.normalizeLayerName(layer)
    if (addEntity(CadEntity.Line(nextId++, cleanLayer, aciColor, PointD(x1, y1), PointD(x2, y2)))) {
      lines++
    }
  }

  override fun onPolyline(layer: String, aciColor: Int, coordsXY: DoubleArray, closed: Boolean) {
    onPolylineWithBulges(layer, aciColor, coordsXY, DoubleArray(0), closed)
  }

  override fun onPolylineWithBulges(
    layer: String,
    aciColor: Int,
    coordsXY: DoubleArray,
    bulges: DoubleArray,
    closed: Boolean,
  ) {
    if (coordsXY.size < 4) return
    val pts = ArrayList<PointD>(coordsXY.size / 2)
    var i = 0
    while (i + 1 < coordsXY.size) {
      val px = coordsXY[i]
      val py = coordsXY[i + 1]
      if (isReasonableCoord(px) && isReasonableCoord(py)) {
        pts.add(PointD(px, py))
      }
      i += 2
    }
    if (pts.size < 2) return
    val bulgeList = if (bulges.any { it.isFinite() && kotlin.math.abs(it) > 1e-6 }) bulges.toList() else emptyList()
    val cleanLayer = CadTextNormalizer.normalizeLayerName(layer)
    if (addEntity(CadEntity.Polyline(nextId++, cleanLayer, aciColor, pts, closed, bulgeList))) {
      polylines++
    }
  }

  override fun onArc(
    layer: String,
    aciColor: Int,
    cx: Double,
    cy: Double,
    radius: Double,
    startAngleDeg: Double,
    endAngleDeg: Double,
  ) {
    if (radius <= 0.0 || !radius.isFinite() || radius > MAX_VALID_SPAN) return
    if (!isReasonableCoord(cx) || !isReasonableCoord(cy)) return
    val cleanLayer = CadTextNormalizer.normalizeLayerName(layer)
    if (addEntity(CadEntity.Arc(nextId++, cleanLayer, aciColor, PointD(cx, cy), radius, startAngleDeg, endAngleDeg))) {
      arcs++
    }
  }

  override fun onCircle(layer: String, aciColor: Int, cx: Double, cy: Double, radius: Double) {
    if (radius <= 0.0 || !radius.isFinite() || radius > MAX_VALID_SPAN) return
    if (!isReasonableCoord(cx) || !isReasonableCoord(cy)) return
    val cleanLayer = CadTextNormalizer.normalizeLayerName(layer)
    if (addEntity(CadEntity.Circle(nextId++, cleanLayer, aciColor, PointD(cx, cy), radius))) {
      circles++
    }
  }

  override fun onText(
    layer: String,
    aciColor: Int,
    x: Double,
    y: Double,
    height: Double,
    rotationDeg: Double,
    value: String,
  ) {
    val likelyMText = value.contains('\\') || value.contains('{') || value.contains('}')
    onTextEx(layer, aciColor, x, y, height, rotationDeg, value, likelyMText)
  }

  override fun onTextEx(
    layer: String,
    aciColor: Int,
    x: Double,
    y: Double,
    height: Double,
    rotationDeg: Double,
    value: String,
    isMText: Boolean,
  ) {
    onTextStyled(
      layer = layer,
      aciColor = aciColor,
      x = x,
      y = y,
      height = height,
      rotationDeg = rotationDeg,
      value = value,
      isMText = isMText,
      widthFactor = 1.0,
      horizAlign = 0,
      vertAlign = 0,
      attachment = if (isMText) 1 else 7,
      rectWidth = 0.0,
    )
  }

  override fun onTextStyled(
    layer: String,
    aciColor: Int,
    x: Double,
    y: Double,
    height: Double,
    rotationDeg: Double,
    value: String,
    isMText: Boolean,
    widthFactor: Double,
    horizAlign: Int,
    vertAlign: Int,
    attachment: Int,
    rectWidth: Double,
  ) {
    if (!isReasonableCoord(x) || !isReasonableCoord(y)) return
    val normalized = CadTextNormalizer.normalize(value, isMText = isMText)
    if (normalized.isBlank()) return
    val cleanLayer = CadTextNormalizer.normalizeLayerName(layer)
    val safeHeight = if (height.isFinite() && height > 0.001) height else 10.0
    val safeWidthFactor = if (widthFactor.isFinite() && widthFactor > 0.05) widthFactor.coerceIn(0.2, 4.0) else 1.0
    if (addEntity(
        CadEntity.Text(
          id = nextId++,
          layer = cleanLayer,
          colorIndex = aciColor,
          position = PointD(x, y),
          height = safeHeight,
          text = normalized,
          rotationDeg = if (rotationDeg.isFinite()) rotationDeg else 0.0,
          isMText = isMText,
          widthFactor = safeWidthFactor,
          horizAlign = horizAlign,
          vertAlign = vertAlign,
          attachment = attachment,
          rectWidth = if (rectWidth.isFinite() && rectWidth > 0.0) rectWidth else 0.0,
        ),
      )
    ) {
      texts++
    }
  }

  override fun onInsert(
    layer: String,
    aciColor: Int,
    blockName: String,
    x: Double,
    y: Double,
    scaleX: Double,
    scaleY: Double,
    rotationDeg: Double,
  ) {
    if (!isReasonableCoord(x) || !isReasonableCoord(y)) return
    val cleanLayer = CadTextNormalizer.normalizeLayerName(layer)
    val cleanBlock = CadTextNormalizer.normalizeLayerName(blockName.ifBlank { "BLOCK" })
    if (addEntity(CadEntity.Insert(nextId++, cleanLayer, aciColor, cleanBlock, PointD(x, y), scaleX, scaleY, rotationDeg))) {
      inserts++
    }
  }

  override fun onHatchSegment(layer: String, aciColor: Int, x1: Double, y1: Double, x2: Double, y2: Double) {
    if (!isReasonableCoord(x1) || !isReasonableCoord(y1) || !isReasonableCoord(x2) || !isReasonableCoord(y2)) {
      hatchSkipped++
      hatchSkippedBounds++
      return
    }
    val ext = headerExtents
    if (ext != null) {
      val maxSegLen = maxOf(ext.width, ext.height) * 4.0
      val dx = x2 - x1
      val dy = y2 - y1
      if (dx * dx + dy * dy > maxSegLen * maxSegLen && maxSegLen > 1.0) {
        hatchSkipped++
        hatchSkippedBounds++
        return
      }
    }
    val cleanLayer = CadTextNormalizer.normalizeLayerName(layer)
    if (addHatchEntity(CadEntity.HatchLine(nextId++, cleanLayer, aciColor, PointD(x1, y1), PointD(x2, y2)))) {
      hatches++
    } else {
      hatchSkipped++
      hatchSkippedQuota++
    }
  }

  private val solidSignatureSet = HashSet<Long>(512)

  private fun computeLoopSignature(layer: String, pts: List<PointD>): Long {
    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    for (p in pts) {
      if (p.x < minX) minX = p.x
      if (p.y < minY) minY = p.y
      if (p.x > maxX) maxX = p.x
      if (p.y > maxY) maxY = p.y
    }
    var h = 1125899906842597L
    h = 31L * h + layer.hashCode().toLong()
    h = 31L * h + pts.size.toLong()
    h = 31L * h + Math.round(minX * 10.0)
    h = 31L * h + Math.round(minY * 10.0)
    h = 31L * h + Math.round(maxX * 10.0)
    h = 31L * h + Math.round(maxY * 10.0)
    return h
  }

  override fun onHatchBoundary(
    layer: String,
    aciColor: Int,
    coordsXY: DoubleArray,
    isSolidFill: Boolean,
    patternName: String,
    patternAngleDeg: Double,
    patternScale: Double,
    isDouble: Boolean,
  ) {
    onHatchBoundaryEx(
      layer = layer,
      aciColor = aciColor,
      coordsXY = coordsXY,
      isSolidFill = isSolidFill,
      patternName = patternName,
      patternAngleDeg = patternAngleDeg,
      patternScale = patternScale,
      isDouble = isDouble,
      hasSplineBoundary = false,
    )
  }

  override fun onHatchBoundaryEx(
    layer: String,
    aciColor: Int,
    coordsXY: DoubleArray,
    isSolidFill: Boolean,
    patternName: String,
    patternAngleDeg: Double,
    patternScale: Double,
    isDouble: Boolean,
    hasSplineBoundary: Boolean,
  ) {
    if (coordsXY.size < 6) {
      hatchSkipped++
      return
    }
    val pts = ArrayList<PointD>(coordsXY.size / 2)
    val ext = headerExtents
    val maxSegLen = if (ext != null) maxOf(ext.width, ext.height) * 4.0 else 0.0
    var i = 0
    while (i + 1 < coordsXY.size) {
      val px = coordsXY[i]
      val py = coordsXY[i + 1]
      if (!isReasonableCoord(px) || !isReasonableCoord(py)) {
        hatchSkipped++
        hatchSkippedBounds++
        return
      }
      if (pts.isNotEmpty() && maxSegLen > 1.0) {
        val prev = pts[pts.size - 1]
        val dx = px - prev.x
        val dy = py - prev.y
        if (dx * dx + dy * dy > maxSegLen * maxSegLen) {
          hatchSkipped++
          hatchSkippedBounds++
          return
        }
      }
      pts.add(PointD(px, py))
      i += 2
    }
    if (pts.size < 3) {
      hatchSkipped++
      return
    }
    val cleanLayer = CadTextNormalizer.normalizeLayerName(layer)
    val rawTrimmed = patternName.trim()
    val cleanPattern = if (rawTrimmed.isNotEmpty()) {
      CadTextNormalizer.normalizeLayerName(rawTrimmed)
    } else if (isSolidFill) {
      "SOLID"
    } else {
      ""
    }
    val effectiveSolid = isSolidFill || cleanPattern.equals("SOLID", ignoreCase = true)
    val safeAngle = if (patternAngleDeg.isFinite()) patternAngleDeg else 0.0
    val safeScale = if (patternScale.isFinite() && patternScale > 0.0) patternScale else 0.0
    val hasPatternData = !effectiveSolid && cleanPattern.isNotEmpty() && safeScale > 0.0

    // Prevent identical overlapping SOLID polygons from stacking double opacity
    if (effectiveSolid) {
      val sig = computeLoopSignature(cleanLayer, pts)
      if (!solidSignatureSet.add(sig)) {
        hatchSkipped++
        return
      }
    }

    val fillEntity = CadEntity.HatchFill(
      id = nextId++,
      layer = cleanLayer,
      colorIndex = aciColor,
      loop = pts,
      patternName = cleanPattern,
      isSolidFill = effectiveSolid,
      fillStyle = resolveHatchFillStyle(cleanPattern, effectiveSolid),
      patternAngleDeg = safeAngle,
      patternScale = safeScale,
      isDoubleHatch = isDouble,
      hasPatternData = hasPatternData,
      hasSplineBoundary = hasSplineBoundary,
    )
    if (addHatchEntity(fillEntity)) {
      if (hasSplineBoundary) hatchSplineFallback++
      if (effectiveSolid) solids++ else hatches++
    } else {
      hatchSkipped++
      hatchSkippedQuota++
    }
  }

  override fun onSolid(layer: String, aciColor: Int, coordsXY: DoubleArray) {
    if (coordsXY.size < 6) return
    val pts = ArrayList<PointD>(coordsXY.size / 2)
    var i = 0
    while (i + 1 < coordsXY.size) {
      val px = coordsXY[i]
      val py = coordsXY[i + 1]
      if (!isReasonableCoord(px) || !isReasonableCoord(py)) {
        hatchSkipped++
        hatchSkippedBounds++
        return
      }
      pts.add(PointD(px, py))
      i += 2
    }
    if (pts.size < 3) return
    val cleanLayer = CadTextNormalizer.normalizeLayerName(layer)
    val sig = computeLoopSignature(cleanLayer, pts)
    if (!solidSignatureSet.add(sig)) {
      hatchSkipped++
      return
    }
    val fillEntity = CadEntity.HatchFill(
      id = nextId++,
      layer = cleanLayer,
      colorIndex = aciColor,
      loop = pts,
      patternName = "SOLID",
      isSolidFill = true,
      fillStyle = HatchFillStyle.SOLID,
      patternAngleDeg = 0.0,
      patternScale = 0.0,
      isDoubleHatch = false,
      hasPatternData = false,
      hasSplineBoundary = false,
    )
    if (addHatchEntity(fillEntity)) {
      solids++
    } else {
      hatchSkipped++
      hatchSkippedQuota++
    }
  }

  override fun onSummary(unsupportedSkipped: Int, proxySkipped: Int, isExperimentalPartial: Boolean) {
    this.unsupportedSkipped = unsupportedSkipped.coerceAtLeast(0)
    this.proxySkipped = proxySkipped.coerceAtLeast(0)
    this.isExperimentalPartial = this.isExperimentalPartial || isExperimentalPartial
  }

  override fun onExtendedSummary(
    unsupportedSkipped: Int,
    proxySkipped: Int,
    hatchCount: Int,
    solidCount: Int,
    hatchSkipped: Int,
    isExperimentalPartial: Boolean,
  ) {
    this.unsupportedSkipped = unsupportedSkipped.coerceAtLeast(0)
    this.proxySkipped = proxySkipped.coerceAtLeast(0)
    this.hatches = maxOf(this.hatches, hatchCount.coerceAtLeast(0))
    this.solids = maxOf(this.solids, solidCount.coerceAtLeast(0))
    this.hatchSkipped = maxOf(this.hatchSkipped, hatchSkipped.coerceAtLeast(0))
    this.isExperimentalPartial = this.isExperimentalPartial || isExperimentalPartial
  }

  private fun addEntity(entity: CadEntity): Boolean {
    if (entities.size >= maxEntities) {
      truncated = true
      return false
    }
    entities.add(entity)
    registerLayerAndBounds(
      entity = entity,
      isPrimaryGeometry = entity is CadEntity.Line ||
        entity is CadEntity.Polyline ||
        entity is CadEntity.Arc ||
        entity is CadEntity.Circle,
      isHatchLayer = false,
    )
    return true
  }

  private fun addHatchEntity(entity: CadEntity): Boolean {
    if (hatchEntities.size >= maxHatchEntities) {
      return false
    }
    hatchEntities.add(entity)
    registerLayerAndBounds(entity = entity, isPrimaryGeometry = false, isHatchLayer = true)
    return true
  }

  private fun registerLayerAndBounds(entity: CadEntity, isPrimaryGeometry: Boolean, isHatchLayer: Boolean) {
    layerCounts[entity.layer] = (layerCounts[entity.layer] ?: 0) + 1
    if (entity.layer !in layers) {
      layers[entity.layer] = CadLayer(entity.layer, aciColor = 7, isVisible = true)
    }
    val b = entity.bounds
    if (!b.isEmpty &&
      isReasonableCoord(b.minX) && isReasonableCoord(b.minY) &&
      isReasonableCoord(b.maxX) && isReasonableCoord(b.maxY)
    ) {
      if (isHatchLayer) {
        hatchBounds = hatchBounds.union(b)
      } else {
        entityBounds = entityBounds.union(b)
      }
      if (isPrimaryGeometry) {
        primaryBounds = primaryBounds.union(b)
      } else {
        fallbackBounds = fallbackBounds.union(b)
      }
    }
  }

  private fun computeValidatedBounds(): RectD {
    val ext = headerExtents
    val geom = if (!primaryBounds.isEmpty) primaryBounds else fallbackBounds
    if (geom.isEmpty) {
      return ext ?: RectD(0.0, 0.0, 20000.0, 2400.0)
    }
    if (ext == null) return geom

    val geomSpan = maxOf(geom.width, geom.height)
    val extSpan = maxOf(ext.width, ext.height)
    // If rendered geometry looks collapsed relative to valid DWG EXTMIN/EXTMAX, use EXTMIN/EXTMAX
    if (extSpan > 0.0 && geomSpan < extSpan * 0.15) {
      return ext
    }
    // If geometry is within 10x of EXTMIN/EXTMAX, prefer actual rendered geometry bounds
    if (geomSpan <= extSpan * 10.0) {
      return geom
    }
    // Otherwise clamp runaway outlier coordinates to valid header extents
    return ext
  }

  fun counts(): DwgEntityCounts = DwgEntityCounts(
    lines = lines,
    polylines = polylines,
    arcs = arcs,
    circles = circles,
    texts = texts,
    inserts = inserts,
    layers = layers.size,
    hatches = hatches,
    solids = solids,
    hatchSkipped = hatchSkipped,
    unsupportedSkipped = unsupportedSkipped,
    proxySkipped = proxySkipped,
    blocksExpanded = blocksExpanded,
    anonBlocksExpanded = anonBlocksExpanded,
    blocksSkippedMissingHeader = blocksSkippedMissingHeader,
    blocksSkippedEmpty = blocksSkippedEmpty,
    blocksSkippedMaxDepth = blocksSkippedMaxDepth,
    blocksSkippedCycle = blocksSkippedCycle,
    hatchSplineFallback = hatchSplineFallback,
    hatchSkippedSpline = hatchSkippedSpline,
    hatchSkippedBounds = hatchSkippedBounds,
    hatchSkippedQuota = hatchSkippedQuota,
    diagnosticSummary = diagnosticSummary,
    isExperimentalPartial = isExperimentalPartial,
  )

  fun buildDocument(
    parseDurationMs: Long,
    units: CadUnit = CadUnit.MILLIMETERS,
    versionLabel: String = "DWG",
  ): RenderDocument {
    val finalizedLayers = layers.mapValues { (name, layer) ->
      layer.copy(entityCount = layerCounts[name] ?: 0)
    }
    val safeBounds = computeValidatedBounds()
    val effectiveUnits = if (hasHeaderUnits) headerUnits else units
    val entityIndexBounds = if (
      !entityBounds.isEmpty &&
      entityBounds.width < MAX_VALID_SPAN &&
      entityBounds.height < MAX_VALID_SPAN
    ) {
      safeBounds.union(entityBounds)
    } else {
      safeBounds
    }
    val hatchIndexBounds = if (
      !hatchBounds.isEmpty &&
      hatchBounds.width < MAX_VALID_SPAN &&
      hatchBounds.height < MAX_VALID_SPAN
    ) {
      hatchBounds
    } else {
      safeBounds
    }
    val spatialIndex = Quadtree(entityIndexBounds, entities)
    val hatchSpatialIndex = if (hatchEntities.isNotEmpty()) Quadtree(hatchIndexBounds, hatchEntities) else null
    val warnings = buildList {
      if (isExperimentalPartial) {
        add("Deneysel/kısmi DWG yükleme modu kullanıldı ($versionLabel).")
      }
      if (diagnosticSummary.isNotBlank()) {
        add("Teşhis: $diagnosticSummary")
      }
      if (hatchSkipped > 0) {
        add("Tarama kotası/filtre: $hatches hatch, $solids solid alındı ($hatchSkipped sınır segmenti atlandı; sınır=$hatchSkippedBounds, spline=$hatchSkippedSpline, kota=$hatchSkippedQuota).")
      }
      if (hatchSplineFallback > 0) {
        add("Spline sınırlı $hatchSplineFallback tarama örnekleme/düşük opaklık yedeğiyle çizildi.")
      }
      if (blocksSkippedMissingHeader > 0 || blocksSkippedEmpty > 0 || blocksSkippedMaxDepth > 0 || blocksSkippedCycle > 0) {
        add("Atlanan blok nedenleri: eksik_header=$blocksSkippedMissingHeader, boş=$blocksSkippedEmpty, derinlik=$blocksSkippedMaxDepth, döngü=$blocksSkippedCycle.")
      }
      if (proxySkipped > 0 || unsupportedSkipped > 0) {
        add("Atlanan nesneler: $unsupportedSkipped desteklenmeyen, $proxySkipped proxy.")
      }
      if (truncated) {
        add("DWG bellek koruması nedeniyle $maxEntities nesne sınırında kesildi.")
      }
    }
    return RenderDocument(
      name = fileName,
      sourceUri = sourceUri,
      format = CadFormat.DWG,
      bounds = safeBounds,
      layers = finalizedLayers,
      entities = entities,
      spatialIndex = spatialIndex,
      hatchEntities = hatchEntities,
      hatchSpatialIndex = hatchSpatialIndex,
      metadata = CadMetadata(
        dxfVersion = versionLabel,
        fileSizeBytes = fileSizeBytes,
        entityCount = entities.size,
        parseDurationMs = parseDurationMs,
        units = effectiveUnits,
        widthMeters = safeBounds.width * effectiveUnits.metersPerUnit,
        heightMeters = safeBounds.height * effectiveUnits.metersPerUnit,
        isTruncated = truncated,
        isExperimentalPartialLoad = isExperimentalPartial,
        unsupportedEntityCount = unsupportedSkipped,
        proxyEntityCount = proxySkipped,
        hatchCount = hatches,
        solidCount = solids,
        hatchSkippedCount = hatchSkipped,
        blocksExpandedCount = blocksExpanded,
        anonBlocksExpandedCount = anonBlocksExpanded,
        blocksSkippedMissingHeader = blocksSkippedMissingHeader,
        blocksSkippedEmpty = blocksSkippedEmpty,
        blocksSkippedMaxDepth = blocksSkippedMaxDepth,
        blocksSkippedCycle = blocksSkippedCycle,
        hatchSplineFallbackCount = hatchSplineFallback,
        hatchSkippedSplineCount = hatchSkippedSpline,
        hatchSkippedBoundsCount = hatchSkippedBounds,
        hatchSkippedQuotaCount = hatchSkippedQuota,
        diagnosticSummary = diagnosticSummary,
        warnings = warnings,
        quadtreeStats = spatialIndex.stats,
      ),
    )
  }

  companion object {
    const val MAX_ABS_COORD = 1e8
    const val MAX_VALID_SPAN = 1e8

    fun isReasonableCoord(value: Double): Boolean {
      return value.isFinite() && kotlin.math.abs(value) < MAX_ABS_COORD
    }
  }
}

/**
 * Isolated JNI bridge to the optional native `libmpcad_dwg.so` library (`cad-core/src/main/cpp`).
 * Fails closed and cleanly when the native library or LibreDWG backend is not bundled.
 */
object DwgNativeBridge {
  const val LIBRARY_NAME = "mpcad_dwg"

  val isLibraryLoaded: Boolean = runCatching {
    System.loadLibrary(LIBRARY_NAME)
    true
  }.getOrDefault(false)

  val isLibreDwgEnabled: Boolean
    get() = isLibraryLoaded && runCatching { nativeIsLibreDwgEnabled() }.getOrDefault(false)

  fun backendVersion(): String {
    if (!isLibraryLoaded) return "Native JNI yüklenmedi (opt-in -PenableNativeDwg=true)"
    return runCatching { nativeGetBackendVersion() }.getOrDefault("Bilinmiyor")
  }

  fun inspectHeader(headerBytes: ByteArray): DwgErrorCode {
    if (!isLibraryLoaded) return DwgErrorCode.NATIVE_LIBRARY_DISABLED
    return runCatching { DwgErrorCode.fromNativeCode(nativeInspectHeader(headerBytes)) }
      .getOrDefault(DwgErrorCode.PARSE_FAILED)
  }

  fun parseFile(filePath: String, maxBytes: Long, sink: DwgGeometrySink): DwgErrorCode {
    if (!isLibraryLoaded) return DwgErrorCode.NATIVE_LIBRARY_DISABLED
    return runCatching { DwgErrorCode.fromNativeCode(nativeParseDwgFile(filePath, maxBytes, sink)) }
      .getOrDefault(DwgErrorCode.PARSE_FAILED)
  }

  @JvmStatic
  private external fun nativeIsLibreDwgEnabled(): Boolean

  @JvmStatic
  private external fun nativeGetBackendVersion(): String

  @JvmStatic
  private external fun nativeInspectHeader(headerBytes: ByteArray): Int

  @JvmStatic
  private external fun nativeParseDwgFile(filePath: String, maxBytes: Long, sink: DwgGeometrySink): Int
}
