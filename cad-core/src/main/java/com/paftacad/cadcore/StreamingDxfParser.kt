package com.paftacad.cadcore

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import kotlin.math.max

data class ParseProgress(
  val bytesRead: Long,
  val totalBytes: Long,
  val entitiesParsed: Int,
  val layersFound: Int,
  val currentSection: String,
)

/**
 * Streaming ASCII DXF parser running on Dispatchers.IO.
 * Reads group-code/value pairs sequentially with a 64 KB buffer — never loads the entire file
 * string into RAM at once.
 */
class StreamingDxfParser(
  private val maxEntityLimit: Int = 250_000,
  private val maxHatchLimit: Int = 80_000,
) {
  suspend fun parse(
    inputStream: InputStream,
    displayName: String,
    sourceUri: String,
    fileSizeBytes: Long = 0L,
    onProgress: ((ParseProgress) -> Unit)? = null,
  ): RenderDocument = withContext(Dispatchers.IO) {
    val startNs = System.nanoTime()
    val layers = linkedMapOf<String, CadLayer>()
    layers["0"] = CadLayer(name = "0", aciColor = 7, isVisible = true)

    val layerCounts = hashMapOf<String, Int>()
    val entities = ArrayList<CadEntity>(2048)
    val hatchEntities = ArrayList<CadEntity>(512)
    val warnings = ArrayList<String>()

    var dxfVersion = "AC1015"
    var insUnitsCode = 4 // Default millimeters for Turkish structural CAD
    var globalBounds = RectD.EMPTY
    var bytesRead = 0L
    var lastProgressReportNs = startNs
    var entityIdCounter = 1
    var isTruncated = false
    var unsupportedCount = 0
    var proxyCount = 0
    var hatchCount = 0
    var solidCount = 0
    var hatchSkippedCount = 0

    val reader = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8), 64 * 1024)
    reader.use { br ->
      var currentSection = ""
      var pendingHeaderVar = ""

      // Active entity state
      var entityType = ""
      var layerName = "0"
      var colorIndex = 256
      var x1 = 0.0; var y1 = 0.0
      var x2 = 0.0; var y2 = 0.0
      var x3 = 0.0; var y3 = 0.0
      var x4 = 0.0; var y4 = 0.0
      var hasCorner3 = false
      var hasCorner4 = false
      var radius = 0.0
      var startAngle = 0.0; var endAngle = 360.0
      var textHeight = 120.0
      var textValue = ""
      var textWidthFactor = 1.0
      var textHorizAlign = 0
      var textVertAlign = 0
      var mtextAttachment = 1
      var mtextRectWidth = 0.0
      var hasTextAlignPt = false
      var rotationDeg = 0.0
      var blockName = ""
      var insertScaleX = 1.0
      var insertScaleY = 1.0
      var polyClosed = false
      var polyPoints: ArrayList<PointD>? = null
      var polyBulges: ArrayList<Double>? = null
      var pendingPolyX: Double? = null
      var pendingPolyBulge: Double = 0.0
      var inLegacyPolyline = false
      var legacyPolyLayer = "0"
      var legacyPolyColor = 256
      var legacyPolyClosed = false
      var legacyPolyPoints: ArrayList<PointD>? = null
      var legacyPolyBulges: ArrayList<Double>? = null

      // Active LAYER table entry state
      var inLayerEntry = false
      var tableType = ""
      var pendingLayerName = ""
      var pendingLayerColor = 7
      var pendingLayerFlags = 0

      // Hatch boundary state (lightweight line approximation)
      var hatchLines: ArrayList<Pair<PointD, PointD>>? = null
      var hatchPrevX: Double? = null
      var hatchPrevY: Double? = null

      fun commitLayerIfPending() {
        if (inLayerEntry && pendingLayerName.isNotEmpty()) {
          val normalizedLayer = CadTextNormalizer.normalizeLayerName(pendingLayerName)
          val isOff = pendingLayerColor < 0
          val isFrozen = (pendingLayerFlags and 1) != 0
          layers[normalizedLayer] = CadLayer(
            name = normalizedLayer,
            aciColor = kotlin.math.abs(pendingLayerColor).coerceIn(1, 255),
            isVisible = !isOff && !isFrozen,
            entityCount = layerCounts[normalizedLayer] ?: 0,
            isFrozen = isFrozen,
          )
        }
        inLayerEntry = false
        pendingLayerName = ""
        pendingLayerColor = 7
        pendingLayerFlags = 0
      }

      fun registerLayerAndBounds(entity: CadEntity) {
        layerCounts[entity.layer] = (layerCounts[entity.layer] ?: 0) + 1
        if (entity.layer !in layers) {
          layers[entity.layer] = CadLayer(name = entity.layer, aciColor = 7, isVisible = true)
        }
        if (!entity.bounds.isEmpty &&
          entity.bounds.minX.isFinite() &&
          entity.bounds.minY.isFinite() &&
          entity.bounds.maxX.isFinite() &&
          entity.bounds.maxY.isFinite()
        ) {
          globalBounds = globalBounds.union(entity.bounds)
        }
      }

      fun recordEntity(entity: CadEntity) {
        if (entities.size >= maxEntityLimit) {
          isTruncated = true
          return
        }
        entities.add(entity)
        registerLayerAndBounds(entity)
      }

      fun recordHatchEntity(entity: CadEntity): Boolean {
        if (hatchEntities.size >= maxHatchLimit) {
          hatchSkippedCount++
          return false
        }
        hatchEntities.add(entity)
        registerLayerAndBounds(entity)
        return true
      }

      fun isFineLayer(name: String): Boolean {
        val upper = name.uppercase()
        return upper.contains("TARAMA") ||
          upper.contains("HATCH") ||
          upper.contains("ETRIYE") ||
          upper.contains("STIRRUP") ||
          upper.contains("DETAY")
      }

      fun flushPendingVertex() {
        val px = pendingPolyX
        if (px != null && polyPoints != null) {
          polyPoints!!.add(PointD(px, y1))
          polyBulges?.add(pendingPolyBulge)
          pendingPolyX = null
          pendingPolyBulge = 0.0
        }
      }

      fun commitEntityIfPending() {
        if (entityType.isEmpty()) return
        val fine = isFineLayer(layerName)
        when (entityType) {
          "LINE" -> {
            val entity = CadEntity.Line(
              id = entityIdCounter++,
              layer = layerName,
              colorIndex = colorIndex,
              start = PointD(x1, y1),
              end = PointD(x2, y2),
              isFineDetail = fine,
            )
            recordEntity(entity)
          }
          "LWPOLYLINE" -> {
            flushPendingVertex()
            val pts = polyPoints
            if (pts != null && pts.size >= 2) {
              val blgs = polyBulges?.takeIf { list -> list.any { kotlin.math.abs(it) > 1e-6 } } ?: emptyList()
              recordEntity(
                CadEntity.Polyline(
                  id = entityIdCounter++,
                  layer = layerName,
                  colorIndex = colorIndex,
                  points = pts,
                  closed = polyClosed,
                  bulges = blgs,
                  isFineDetail = fine,
                ),
              )
            }
          }
          "POLYLINE" -> {
            inLegacyPolyline = true
            legacyPolyLayer = layerName
            legacyPolyColor = colorIndex
            legacyPolyClosed = polyClosed
            legacyPolyPoints = ArrayList()
            legacyPolyBulges = ArrayList()
          }
          "VERTEX" -> {
            if (inLegacyPolyline) {
              legacyPolyPoints?.add(PointD(x1, y1))
              legacyPolyBulges?.add(pendingPolyBulge)
            }
          }
          "SEQEND" -> {
            if (inLegacyPolyline) {
              val pts = legacyPolyPoints
              if (pts != null && pts.size >= 2) {
                val blgs = legacyPolyBulges?.takeIf { list -> list.any { kotlin.math.abs(it) > 1e-6 } } ?: emptyList()
                recordEntity(
                  CadEntity.Polyline(
                    id = entityIdCounter++,
                    layer = legacyPolyLayer,
                    colorIndex = legacyPolyColor,
                    points = pts,
                    closed = legacyPolyClosed,
                    bulges = blgs,
                    isFineDetail = isFineLayer(legacyPolyLayer),
                  ),
                )
              }
              inLegacyPolyline = false
              legacyPolyPoints = null
              legacyPolyBulges = null
            }
          }
          "CIRCLE" -> {
            if (radius > 0.0) {
              recordEntity(
                CadEntity.Circle(
                  id = entityIdCounter++,
                  layer = layerName,
                  colorIndex = colorIndex,
                  center = PointD(x1, y1),
                  radius = radius,
                  isFineDetail = fine,
                ),
              )
            }
          }
          "ARC" -> {
            if (radius > 0.0) {
              recordEntity(
                CadEntity.Arc(
                  id = entityIdCounter++,
                  layer = layerName,
                  colorIndex = colorIndex,
                  center = PointD(x1, y1),
                  radius = radius,
                  startAngleDeg = startAngle,
                  endAngleDeg = endAngle,
                  isFineDetail = fine,
                ),
              )
            }
          }
          "TEXT", "MTEXT" -> {
            val isMText = entityType == "MTEXT"
            val cleaned = CadTextNormalizer.normalize(textValue, isMText = isMText)
            if (cleaned.isNotBlank()) {
              val useAlign = !isMText && (textHorizAlign != 0 || textVertAlign != 0) && hasTextAlignPt
              val px = if (useAlign) x2 else x1
              val py = if (useAlign) y2 else y1
              recordEntity(
                CadEntity.Text(
                  id = entityIdCounter++,
                  layer = layerName,
                  colorIndex = colorIndex,
                  position = PointD(px, py),
                  height = max(textHeight, 10.0),
                  text = cleaned,
                  rotationDeg = rotationDeg,
                  isMText = isMText,
                  widthFactor = if (isMText) 1.0 else textWidthFactor.coerceIn(0.2, 4.0),
                  horizAlign = if (isMText) 0 else textHorizAlign,
                  vertAlign = if (isMText) 0 else textVertAlign,
                  attachment = if (isMText) mtextAttachment else 7,
                  rectWidth = if (isMText) mtextRectWidth else 0.0,
                  isFineDetail = true,
                ),
              )
            }
          }
          "INSERT" -> {
            recordEntity(
              CadEntity.Insert(
                id = entityIdCounter++,
                layer = layerName,
                colorIndex = colorIndex,
                blockName = blockName.ifBlank { "BLOCK" },
                position = PointD(x1, y1),
                scaleX = if (insertScaleX == 0.0) 1.0 else insertScaleX,
                scaleY = if (insertScaleY == 0.0) 1.0 else insertScaleY,
                rotationDeg = rotationDeg,
                isFineDetail = fine,
              ),
            )
          }
          "POINT" -> {
            recordEntity(
              CadEntity.Point(
                id = entityIdCounter++,
                layer = layerName,
                colorIndex = colorIndex,
                location = PointD(x1, y1),
              ),
            )
          }
          "SOLID" -> {
            // DXF SOLID stores corners in bowtie order (1, 2, 4, 3 for closed perimeter)
            val pts = when {
              hasCorner3 && hasCorner4 -> listOf(PointD(x1, y1), PointD(x2, y2), PointD(x4, y4), PointD(x3, y3))
              hasCorner3 -> listOf(PointD(x1, y1), PointD(x2, y2), PointD(x3, y3))
              else -> listOf(PointD(x1, y1), PointD(x2, y2), PointD(x1, y2))
            }
            if (recordHatchEntity(
                CadEntity.Polyline(
                  id = entityIdCounter++,
                  layer = layerName,
                  colorIndex = colorIndex,
                  points = pts,
                  closed = true,
                  isFineDetail = true,
                ),
              )
            ) {
              solidCount++
            }
          }
          "HATCH" -> {
            val lines = hatchLines
            if (lines != null && lines.isNotEmpty()) {
              for ((s, e) in lines) {
                if (recordHatchEntity(
                    CadEntity.HatchLine(
                      id = entityIdCounter++,
                      layer = layerName,
                      colorIndex = colorIndex,
                      start = s,
                      end = e,
                    ),
                  )
                ) {
                  hatchCount++
                }
              }
            }
          }
          "ACAD_PROXY_ENTITY" -> proxyCount++
          else -> {
            if (entityType != "ENDSEC" && entityType != "EOF") {
              unsupportedCount++
            }
          }
        }
        entityType = ""
        layerName = "0"
        colorIndex = 256
        x1 = 0.0; y1 = 0.0; x2 = 0.0; y2 = 0.0
        x3 = 0.0; y3 = 0.0; x4 = 0.0; y4 = 0.0
        hasCorner3 = false; hasCorner4 = false
        radius = 0.0; startAngle = 0.0; endAngle = 360.0
        textHeight = 120.0; textValue = ""; rotationDeg = 0.0
        textWidthFactor = 1.0; textHorizAlign = 0; textVertAlign = 0
        mtextAttachment = 1; mtextRectWidth = 0.0; hasTextAlignPt = false
        blockName = ""; insertScaleX = 1.0; insertScaleY = 1.0
        polyClosed = false; polyPoints = null; polyBulges = null
        pendingPolyX = null; pendingPolyBulge = 0.0
        hatchLines = null; hatchPrevX = null; hatchPrevY = null
      }

      var lineCount = 0
      while (true) {
        val codeLine = br.readLine() ?: break
        val valueLine = br.readLine() ?: break
        bytesRead += codeLine.length + valueLine.length + 2L
        lineCount += 2

        if (lineCount % 1024 == 0) {
          currentCoroutineContext().ensureActive()
          val nowNs = System.nanoTime()
          if (onProgress != null && nowNs - lastProgressReportNs > 60_000_000L) {
            lastProgressReportNs = nowNs
            onProgress(
              ParseProgress(
                bytesRead = bytesRead,
                totalBytes = fileSizeBytes,
                entitiesParsed = entities.size,
                layersFound = layers.size,
                currentSection = currentSection.ifEmpty { "BAŞLIK" },
              ),
            )
          }
        }

        val code = codeLine.trim().toIntOrNull() ?: continue
        val value = valueLine.trim()

        if (code == 0) {
          when (currentSection) {
            "TABLES" -> {
              commitLayerIfPending()
              when (value) {
                "ENDSEC" -> {
                  currentSection = ""
                  tableType = ""
                }
                "TABLE" -> tableType = ""
                "ENDTAB" -> tableType = ""
                "LAYER" -> inLayerEntry = (tableType == "LAYER")
              }
            }
            "ENTITIES" -> {
              commitEntityIfPending()
              if (value == "ENDSEC") {
                currentSection = ""
              } else {
                entityType = value
                if (value == "LWPOLYLINE") {
                  polyPoints = ArrayList(8)
                  polyBulges = ArrayList(8)
                } else if (value == "HATCH") {
                  hatchLines = ArrayList(16)
                }
              }
            }
            else -> {
              if (value == "ENDSEC") {
                currentSection = ""
              } else if (value == "EOF") {
                break
              }
            }
          }
          continue
        }

        if (code == 2 && currentSection.isEmpty()) {
          currentSection = value.uppercase()
          continue
        }

        when (currentSection) {
          "HEADER" -> {
            if (code == 9) {
              pendingHeaderVar = value.uppercase()
            } else {
              when (pendingHeaderVar) {
                "\$ACADVER" -> if (code == 1) dxfVersion = value
                "\$INSUNITS" -> if (code == 70) insUnitsCode = value.toIntOrNull() ?: insUnitsCode
              }
            }
          }
          "TABLES" -> {
            if (!inLayerEntry && code == 2) {
              tableType = value.uppercase()
            } else if (inLayerEntry) {
              when (code) {
                2 -> pendingLayerName = value
                62 -> pendingLayerColor = value.toIntOrNull() ?: 7
                70 -> pendingLayerFlags = value.toIntOrNull() ?: 0
              }
            }
          }
          "ENTITIES" -> {
            when (code) {
              8 -> layerName = CadTextNormalizer.normalizeLayerName(value)
              62 -> colorIndex = value.toIntOrNull() ?: 256
              10 -> {
                val v = value.toDoubleOrNull() ?: 0.0
                if (entityType == "LWPOLYLINE") {
                  flushPendingVertex()
                  pendingPolyX = v
                } else if (entityType == "HATCH") {
                  hatchPrevX = v
                } else {
                  x1 = v
                }
              }
              2 -> if (entityType == "INSERT") blockName = value
              20 -> {
                val v = value.toDoubleOrNull() ?: 0.0
                if (entityType == "LWPOLYLINE") {
                  val px = pendingPolyX
                  if (px != null) {
                    polyPoints?.add(PointD(px, v))
                    polyBulges?.add(0.0)
                    pendingPolyX = null
                    pendingPolyBulge = 0.0
                  }
                } else if (entityType == "HATCH") {
                  val px = hatchPrevX
                  if (px != null) {
                    hatchPrevY = v
                  }
                } else {
                  y1 = v
                }
              }
              11 -> {
                val v = value.toDoubleOrNull() ?: 0.0
                if (entityType == "HATCH") {
                  val sx = hatchPrevX; val sy = hatchPrevY
                  if (sx != null && sy != null) {
                    x2 = v
                  }
                } else {
                  x2 = v
                  if (entityType == "TEXT") hasTextAlignPt = true
                }
              }
              21 -> {
                val v = value.toDoubleOrNull() ?: 0.0
                if (entityType == "HATCH") {
                  val sx = hatchPrevX; val sy = hatchPrevY
                  if (sx != null && sy != null) {
                    hatchLines?.add(PointD(sx, sy) to PointD(x2, v))
                    hatchPrevX = null; hatchPrevY = null
                  }
                } else {
                  y2 = v
                  if (entityType == "TEXT") hasTextAlignPt = true
                }
              }
              12 -> {
                if (entityType == "SOLID") {
                  x3 = value.toDoubleOrNull() ?: 0.0
                  hasCorner3 = true
                }
              }
              22 -> {
                if (entityType == "SOLID") {
                  y3 = value.toDoubleOrNull() ?: 0.0
                }
              }
              13 -> {
                if (entityType == "SOLID") {
                  x4 = value.toDoubleOrNull() ?: 0.0
                  hasCorner4 = true
                }
              }
              23 -> {
                if (entityType == "SOLID") {
                  y4 = value.toDoubleOrNull() ?: 0.0
                }
              }
              40 -> {
                val v = value.toDoubleOrNull() ?: 0.0
                if (entityType == "TEXT" || entityType == "MTEXT") textHeight = v
                else radius = v
              }
              41 -> {
                val v = value.toDoubleOrNull() ?: 1.0
                when (entityType) {
                  "INSERT" -> insertScaleX = v
                  "TEXT" -> textWidthFactor = v
                  "MTEXT" -> mtextRectWidth = v
                }
              }
              42 -> {
                val v = value.toDoubleOrNull() ?: 0.0
                when (entityType) {
                  "LWPOLYLINE" -> {
                    val blgs = polyBulges
                    if (pendingPolyX != null) {
                      pendingPolyBulge = v
                    } else if (blgs != null && blgs.isNotEmpty()) {
                      blgs[blgs.lastIndex] = v
                    }
                  }
                  "VERTEX" -> pendingPolyBulge = v
                  "INSERT" -> insertScaleY = v
                }
              }
              50 -> {
                val v = value.toDoubleOrNull() ?: 0.0
                if (entityType == "TEXT" || entityType == "MTEXT" || entityType == "INSERT") rotationDeg = v
                else startAngle = v
              }
              51 -> endAngle = value.toDoubleOrNull() ?: 360.0
              70 -> {
                val flag = value.toIntOrNull() ?: 0
                if (entityType == "LWPOLYLINE" || entityType == "POLYLINE") {
                  polyClosed = (flag and 1) != 0
                }
              }
              71 -> {
                if (entityType == "MTEXT") {
                  mtextAttachment = (value.toIntOrNull() ?: 1).coerceIn(1, 9)
                }
              }
              72 -> {
                if (entityType == "TEXT") {
                  textHorizAlign = value.toIntOrNull() ?: 0
                }
              }
              73 -> {
                if (entityType == "TEXT") {
                  textVertAlign = value.toIntOrNull() ?: 0
                }
              }
              1, 3 -> {
                if (entityType == "TEXT" || entityType == "MTEXT") {
                  textValue += value
                }
              }
            }
          }
        }
      }

      commitLayerIfPending()
      commitEntityIfPending()
    }

    if (hatchSkippedCount > 0) {
      warnings.add("Tarama kotası uygulandı: $hatchCount hatch, $solidCount solid alındı ($hatchSkippedCount sınır segmenti atlandı).")
    }
    if (unsupportedCount > 0 || proxyCount > 0) {
      warnings.add("Atlanan nesneler: $unsupportedCount desteklenmeyen, $proxyCount proxy.")
    }
    if (isTruncated) {
      warnings.add("Dosya bellek güvenliği nedeniyle $maxEntityLimit nesne sınırında kesildi.")
    }

    val finalizedLayers = layers.mapValues { (name, layer) ->
      layer.copy(entityCount = layerCounts[name] ?: 0)
    }

    val safeBounds = if (globalBounds.isEmpty) RectD(0.0, 0.0, 20000.0, 2500.0) else globalBounds
    val spatialIndex = Quadtree(safeBounds, entities)
    val hatchSpatialIndex = if (hatchEntities.isNotEmpty()) Quadtree(safeBounds, hatchEntities) else null
    val unit = CadUnit.fromDxfCode(insUnitsCode)
    val durationMs = (System.nanoTime() - startNs) / 1_000_000L

    onProgress?.invoke(
      ParseProgress(
        bytesRead = max(bytesRead, fileSizeBytes),
        totalBytes = max(bytesRead, fileSizeBytes),
        entitiesParsed = entities.size,
        layersFound = finalizedLayers.size,
        currentSection = "TAMAMLANDI",
      ),
    )

    RenderDocument(
      name = displayName,
      sourceUri = sourceUri,
      format = CadFormat.DXF,
      bounds = safeBounds,
      layers = finalizedLayers,
      entities = entities,
      spatialIndex = spatialIndex,
      hatchEntities = hatchEntities,
      hatchSpatialIndex = hatchSpatialIndex,
      metadata = CadMetadata(
        dxfVersion = dxfVersion,
        fileSizeBytes = if (fileSizeBytes > 0L) fileSizeBytes else bytesRead,
        entityCount = entities.size,
        parseDurationMs = durationMs,
        units = unit,
        widthMeters = safeBounds.width * unit.metersPerUnit,
        heightMeters = safeBounds.height * unit.metersPerUnit,
        isTruncated = isTruncated,
        unsupportedEntityCount = unsupportedCount,
        proxyEntityCount = proxyCount,
        hatchCount = hatchCount,
        solidCount = solidCount,
        hatchSkippedCount = hatchSkippedCount,
        warnings = warnings,
        quadtreeStats = spatialIndex.stats,
      ),
    )
  }
}
