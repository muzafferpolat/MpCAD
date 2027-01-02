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
  fun onInsert(layer: String, aciColor: Int, blockName: String, x: Double, y: Double, scaleX: Double, scaleY: Double, rotationDeg: Double)
  fun onSummary(unsupportedSkipped: Int, proxySkipped: Int, isExperimentalPartial: Boolean) = Unit
}

/**
 * Safe Kotlin accumulator implementing [DwgGeometrySink] that builds a unified [RenderDocument]
 * + [Quadtree] compatible with `:renderer-gl`.
 */
class CadDocumentSinkBuilder(
  private val fileName: String,
  private val sourceUri: String,
  private val fileSizeBytes: Long,
  private val maxEntities: Int = 250_000,
) : DwgGeometrySink {

  private val layers = linkedMapOf<String, CadLayer>("0" to CadLayer("0", aciColor = 7, isVisible = true))
  private val layerCounts = hashMapOf<String, Int>()
  private val entities = ArrayList<CadEntity>(1024)
  private var globalBounds = RectD.EMPTY
  private var nextId = 1
  private var truncated = false

  var lines = 0; private set
  var polylines = 0; private set
  var arcs = 0; private set
  var circles = 0; private set
  var texts = 0; private set
  var inserts = 0; private set
  var unsupportedSkipped = 0; private set
  var proxySkipped = 0; private set
  var isExperimentalPartial = false; private set

  override fun onLayer(name: String, aciColor: Int, isVisible: Boolean, isFrozen: Boolean) {
    val cleanName = name.ifBlank { "0" }
    layers[cleanName] = CadLayer(
      name = cleanName,
      aciColor = kotlin.math.abs(aciColor).coerceIn(1, 255),
      isVisible = isVisible && !isFrozen,
      isFrozen = isFrozen,
    )
  }

  override fun onLine(layer: String, aciColor: Int, x1: Double, y1: Double, x2: Double, y2: Double) {
    if (addEntity(CadEntity.Line(nextId++, layer.ifBlank { "0" }, aciColor, PointD(x1, y1), PointD(x2, y2)))) {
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
      pts.add(PointD(coordsXY[i], coordsXY[i + 1]))
      i += 2
    }
    val bulgeList = if (bulges.any { kotlin.math.abs(it) > 1e-6 }) bulges.toList() else emptyList()
    if (addEntity(CadEntity.Polyline(nextId++, layer.ifBlank { "0" }, aciColor, pts, closed, bulgeList))) {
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
    if (radius <= 0.0) return
    if (addEntity(CadEntity.Arc(nextId++, layer.ifBlank { "0" }, aciColor, PointD(cx, cy), radius, startAngleDeg, endAngleDeg))) {
      arcs++
    }
  }

  override fun onCircle(layer: String, aciColor: Int, cx: Double, cy: Double, radius: Double) {
    if (radius <= 0.0) return
    if (addEntity(CadEntity.Circle(nextId++, layer.ifBlank { "0" }, aciColor, PointD(cx, cy), radius))) {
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
    if (value.isBlank()) return
    if (addEntity(CadEntity.Text(nextId++, layer.ifBlank { "0" }, aciColor, PointD(x, y), height.coerceAtLeast(10.0), value, rotationDeg))) {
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
    if (addEntity(CadEntity.Insert(nextId++, layer.ifBlank { "0" }, aciColor, blockName.ifBlank { "BLOCK" }, PointD(x, y), scaleX, scaleY, rotationDeg))) {
      inserts++
    }
  }

  override fun onSummary(unsupportedSkipped: Int, proxySkipped: Int, isExperimentalPartial: Boolean) {
    this.unsupportedSkipped = unsupportedSkipped.coerceAtLeast(0)
    this.proxySkipped = proxySkipped.coerceAtLeast(0)
    this.isExperimentalPartial = this.isExperimentalPartial || isExperimentalPartial
  }

  private fun addEntity(entity: CadEntity): Boolean {
    if (entities.size >= maxEntities) {
      truncated = true
      return false
    }
    entities.add(entity)
    layerCounts[entity.layer] = (layerCounts[entity.layer] ?: 0) + 1
    if (entity.layer !in layers) {
      layers[entity.layer] = CadLayer(entity.layer, aciColor = 7, isVisible = true)
    }
    if (!entity.bounds.isEmpty &&
      entity.bounds.minX.isFinite() &&
      entity.bounds.minY.isFinite() &&
      entity.bounds.maxX.isFinite() &&
      entity.bounds.maxY.isFinite()
    ) {
      globalBounds = globalBounds.union(entity.bounds)
    }
    return true
  }

  fun counts(): DwgEntityCounts = DwgEntityCounts(
    lines = lines,
    polylines = polylines,
    arcs = arcs,
    circles = circles,
    texts = texts,
    inserts = inserts,
    layers = layers.size,
    unsupportedSkipped = unsupportedSkipped,
    proxySkipped = proxySkipped,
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
    val safeBounds = if (globalBounds.isEmpty) RectD(0.0, 0.0, 20000.0, 2400.0) else globalBounds
    val spatialIndex = Quadtree(safeBounds, entities)
    val warnings = buildList {
      if (isExperimentalPartial) {
        add("Deneysel/kısmi DWG yükleme modu kullanıldı ($versionLabel).")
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
      metadata = CadMetadata(
        dxfVersion = versionLabel,
        fileSizeBytes = fileSizeBytes,
        entityCount = entities.size,
        parseDurationMs = parseDurationMs,
        units = units,
        widthMeters = safeBounds.width * units.metersPerUnit,
        heightMeters = safeBounds.height * units.metersPerUnit,
        isTruncated = truncated,
        isExperimentalPartialLoad = isExperimentalPartial,
        unsupportedEntityCount = unsupportedSkipped,
        proxyEntityCount = proxySkipped,
        warnings = warnings,
        quadtreeStats = spatialIndex.stats,
      ),
    )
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
