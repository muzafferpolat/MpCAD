package com.paftacad.cadcore

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream

class CadCoreEngineTest {

  @Test
  fun streamingParser_parsesSample20mStripAndQuadtreeCulls() = runTest {
    val tempFile = File.createTempFile("pafta_test_", ".dxf")
    try {
      SampleDxfGenerator.generate20mStructuralStrip(tempFile)
      val doc = FileInputStream(tempFile).use { stream ->
        StreamingDxfParser().parse(stream, "test_20m.dxf", "file://test", tempFile.length())
      }

      assertTrue("Expected > 200 entities", doc.metadata.entityCount > 200)
      assertTrue("Expected >= 8 layers", doc.layers.size >= 8)
      assertTrue("Expected width ~20m", doc.metadata.widthMeters in 19.5..22.5)
      assertEquals("AC1027", doc.metadata.dxfVersion)
      assertEquals(CadUnit.MILLIMETERS, doc.metadata.units)

      val bayQuery = doc.spatialIndex.query(RectD(0.0, 0.0, 4000.0, 2200.0))
      assertTrue("Bay query must return entities", bayQuery.isNotEmpty())
      assertTrue(
        "Spatial index should cull outside entities (${bayQuery.size} vs ${doc.metadata.entityCount})",
        bayQuery.size < doc.metadata.entityCount,
      )
    } finally {
      tempFile.delete()
    }
  }

  @Test
  fun libreDwgReader_reportsNativeDisabledForAc1032() = runTest {
    val fakeDwg = "AC1032\u0000\u0000\u0000\u0000\u0001\u0002\u0003\u0004\u0005\u0006".toByteArray(Charsets.US_ASCII)
    val result = LibreDwgNativeReader().read(
      ByteArrayInputStream(fakeDwg),
      "statik_temel.dwg",
      "content://dwg/1",
      fakeDwg.size.toLong(),
    )

    assertTrue(result is DwgParseResult.UnsupportedOrFailed)
    val unsupported = result as DwgParseResult.UnsupportedOrFailed
    assertEquals(DwgVersion.R2018, unsupported.version)
    assertEquals("AC1032", unsupported.rawHeaderCode)
    assertEquals(DwgErrorCode.NATIVE_LIBRARY_DISABLED, unsupported.errorCode)
    assertFalse(LibreDwgNativeReader().supportsNativeGeometry)
  }

  @Test
  fun libreDwgReader_allowsAc1021ExperimentalModeWhenNativeDisabled() = runTest {
    val ac1021 = "AC1021\u0000\u0000\u0000\u0000\u0001\u0002".toByteArray(Charsets.US_ASCII)
    val result = LibreDwgNativeReader().read(
      ByteArrayInputStream(ac1021),
      "eski_2007.dwg",
      "content://dwg/2007",
      ac1021.size.toLong(),
    )

    assertTrue(result is DwgParseResult.UnsupportedOrFailed)
    val failed = result as DwgParseResult.UnsupportedOrFailed
    assertEquals(DwgVersion.R2007, failed.version)
    assertTrue(failed.version.isExperimental)
    assertEquals(DwgErrorCode.NATIVE_LIBRARY_DISABLED, failed.errorCode)
  }

  @Test
  fun libreDwgReader_allows88MbSheetAndRejectsAbove120Mb() = runTest {
    val size88Mb = (88.36 * 1024.0 * 1024.0).toLong()
    val ac1021 = "AC1021\u0000\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII)
    val ac1021Result = LibreDwgNativeReader().read(
      ByteArrayInputStream(ac1021),
      "statik_88mb.dwg",
      "content://dwg/88mb_2007",
      size88Mb,
    )
    assertTrue(ac1021Result is DwgParseResult.UnsupportedOrFailed)
    assertEquals(
      DwgErrorCode.NATIVE_LIBRARY_DISABLED,
      (ac1021Result as DwgParseResult.UnsupportedOrFailed).errorCode,
    )

    val ac1032 = "AC1032\u0000\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII)
    val ac1032TooLarge = LibreDwgNativeReader().read(
      ByteArrayInputStream(ac1032),
      "dev_pafta.dwg",
      "content://dwg/large",
      125L * 1024L * 1024L,
    )
    assertTrue(ac1032TooLarge is DwgParseResult.FileTooLarge)
    assertEquals(
      LibreDwgNativeReader.DEFAULT_MAX_DIRECT_BYTES,
      (ac1032TooLarge as DwgParseResult.FileTooLarge).maxSupportedBytes,
    )

    val customLimitResult = LibreDwgNativeReader(maxFileSizeBytes = 10L * 1024L * 1024L).read(
      ByteArrayInputStream(ac1032),
      "orta_pafta.dwg",
      "content://dwg/custom",
      12L * 1024L * 1024L,
    )
    assertTrue(customLimitResult is DwgParseResult.FileTooLarge)
  }

  @Test
  fun dwgInspector_reportsCorruptedHeaderGracefully() = runTest {
    val garbage = "NOTDWG1234".toByteArray(Charsets.US_ASCII)
    val result = DefaultDwgInspector().read(
      ByteArrayInputStream(garbage),
      "bozuk.dwg",
      "content://dwg/2",
      garbage.size.toLong(),
    )
    assertTrue(result is DwgParseResult.Corrupted)
    assertEquals(DwgErrorCode.CORRUPT_HEADER, (result as DwgParseResult.Corrupted).errorCode)
  }

  @Test
  fun sinkBuilder_assemblesAllSupportedEntitiesBulgesAndSummary() {
    val sink = CadDocumentSinkBuilder("sample.dwg", "file://sample.dwg", 1024L)
    sink.onLayer("KOLON", 4, isVisible = true, isFrozen = false)
    sink.onLine("KOLON", 4, 0.0, 0.0, 1000.0, 0.0)
    sink.onPolylineWithBulges(
      "KOLON",
      4,
      doubleArrayOf(0.0, 0.0, 500.0, 0.0, 500.0, 500.0),
      doubleArrayOf(0.5, 0.0, 0.0),
      true,
    )
    sink.onArc("KOLON", 2, 100.0, 100.0, 50.0, 0.0, 90.0)
    sink.onCircle("KOLON", 1, 200.0, 200.0, 40.0)
    sink.onText("KOLON", 7, 10.0, 20.0, 50.0, 0.0, "S101")
    sink.onInsert("KOLON", 3, "KOLON_BLOK", 250.0, 250.0, 2.0, 1.5, 45.0)
    sink.onSummary(unsupportedSkipped = 14, proxySkipped = 3, isExperimentalPartial = true)

    val counts = sink.counts()
    assertEquals(1, counts.lines)
    assertEquals(1, counts.polylines)
    assertEquals(1, counts.arcs)
    assertEquals(1, counts.circles)
    assertEquals(1, counts.texts)
    assertEquals(1, counts.inserts)
    assertEquals(6, counts.totalEntities)
    assertEquals(14, counts.unsupportedSkipped)
    assertEquals(3, counts.proxySkipped)
    assertEquals(17, counts.totalSkipped)
    assertTrue(counts.isExperimentalPartial)

    val doc = sink.buildDocument(parseDurationMs = 12L, versionLabel = "AC1021")
    assertEquals(CadFormat.DWG, doc.format)
    assertEquals(6, doc.metadata.entityCount)
    assertTrue(doc.isPartialLoad)
    assertEquals(17, doc.skippedCount)
    assertTrue(doc.layers.containsKey("KOLON"))

    val cache = RenderDocumentCache(maxMemoryEntries = 1)
    cache.put(doc)
    val hit = cache.get(doc.sourceUri, doc.metadata.fileSizeBytes)
    assertTrue(hit != null)
    assertEquals(doc.name, hit?.name)
    assertEquals(17, cache.getMetadata(doc.sourceUri, doc.metadata.fileSizeBytes)?.let { it.unsupportedCount + it.proxyCount })
  }

  @Test
  fun textNormalizer_decodesTurkishCp1254UnicodeMTextAndSymbols() {
    // Raw CP1254 bytes for "İZDÜŞÜMÜ" and "Sıva+Boya"
    val cp1254Izdusumu = byteArrayOf(0xDD.toByte(), 'Z'.code.toByte(), 'D'.code.toByte(), 0xDC.toByte(), 0xDE.toByte(), 0xDC.toByte(), 'M'.code.toByte(), 0xDC.toByte())
    assertEquals("İZDÜŞÜMÜ", CadTextNormalizer.decodeUtf8OrCp1254(cp1254Izdusumu))

    val cp1254Siva = byteArrayOf('S'.code.toByte(), 0xFD.toByte(), 'v'.code.toByte(), 'a'.code.toByte(), '+'.code.toByte(), 'B'.code.toByte(), 'o'.code.toByte(), 'y'.code.toByte(), 'a'.code.toByte())
    assertEquals("Sıva+Boya", CadTextNormalizer.decodeUtf8OrCp1254(cp1254Siva))

    // Valid UTF-8 stays intact
    assertEquals("İZDÜŞÜMÜ ĞğŞşÇçÖöÜü", CadTextNormalizer.decodeUtf8OrCp1254("İZDÜŞÜMÜ ĞğŞşÇçÖöÜü".toByteArray(Charsets.UTF_8)))

    // \U+XXXX and \M+5XXXX
    assertEquals("İZDÜŞÜMÜ", CadTextNormalizer.normalize("\\U+0130ZD\\U+00DC\\U+015E\\U+00DCM\\U+00DC"))
    assertEquals("Sıva+Boya", CadTextNormalizer.normalize("S\\M+500FDva+Boya"))

    // %%c, %%p, %%d + MTEXT formatting strip
    val rawMText = "{\\fArial|b1|i0|c162|p34;\\C2;S\\M+500FDva+Boya\\P%%c12 %%p5 %%d90\\LAlt\\l}"
    assertEquals("Sıva+Boya Ø12 ±5 °90Alt", CadTextNormalizer.normalize(rawMText, isMText = true))

    // Malformed escapes degrade safely without throwing
    assertEquals("\\U+ZZZZ \\M+5", CadTextNormalizer.normalize("\\U+ZZZZ \\M+5", isMText = true))
  }

  @Test
  fun sinkBuilder_separatesHatchAndSolidQuotaAndPersistsCacheV2() {
    val cacheDir = File.createTempFile("mpcad_cache_", "").apply {
      delete()
      mkdirs()
    }
    try {
      val sink = CadDocumentSinkBuilder(
        fileName = "1646-10.dwg",
        sourceUri = "content://dwg/1646",
        fileSizeBytes = 12_345L,
        maxEntities = 10,
        maxHatchEntities = 3,
      )
      sink.onLayer("0", 7, isVisible = true, isFrozen = false)
      sink.onLayer("TARAMA", 8, isVisible = true, isFrozen = false)
      sink.onLayer("YAZI", 2, isVisible = true, isFrozen = false)
      sink.onLayer("S\\M+500FDva", 3, isVisible = true, isFrozen = false)

      sink.onLine("YAZI", 2, 0.0, 0.0, 500.0, 0.0)
      sink.onTextEx("YAZI", 2, 10.0, 20.0, 50.0, 0.0, "{\\fTahoma|c162;S\\M+500FDva+Boya %%c16}", isMText = true)

      // Add 2 hatch lines + 1 solid + 2 overflow hatches (quota = 3)
      sink.onHatchSegment("TARAMA", 8, 0.0, 0.0, 100.0, 100.0)
      sink.onHatchSegment("TARAMA", 8, 200.0, 200.0, 300.0, 300.0)
      sink.onSolid("TARAMA", 8, doubleArrayOf(0.0, 0.0, 50.0, 0.0, 50.0, 50.0, 0.0, 50.0))
      sink.onHatchSegment("TARAMA", 8, 500.0, 500.0, 600.0, 600.0)
      sink.onHatchSegment("TARAMA", 8, 700.0, 700.0, 800.0, 800.0)

      sink.onExtendedSummary(
        unsupportedSkipped = 4,
        proxySkipped = 2,
        hatchCount = 2,
        solidCount = 1,
        hatchSkipped = 2,
        isExperimentalPartial = false,
      )

      val doc = sink.buildDocument(parseDurationMs = 25L, versionLabel = "AC1018")
      assertEquals(4, doc.layers.size)
      assertTrue(doc.layers.containsKey("Sıva"))
      assertEquals(2, doc.entities.size)
      assertEquals(3, doc.hatchEntities.size)
      assertEquals(2, doc.metadata.hatchCount)
      assertEquals(1, doc.metadata.solidCount)
      assertEquals(2, doc.metadata.hatchSkippedCount)
      assertEquals(4, doc.metadata.unsupportedEntityCount)
      assertEquals(2, doc.metadata.proxyEntityCount)
      assertEquals(6, doc.skippedCount)

      val textEntity = doc.entities.filterIsInstance<CadEntity.Text>().single()
      assertEquals("Sıva+Boya Ø16", textEntity.text)

      // Hatch spatial index culls entities outside viewport bounds
      val culled = doc.hatchSpatialIndex?.query(RectD(190.0, 190.0, 310.0, 310.0)).orEmpty()
      assertEquals(1, culled.size)

      // Disk cache v2 persists separated hatch/solid/unsupported/proxy counts
      val writerCache = RenderDocumentCache(maxMemoryEntries = 1, metadataCacheDir = cacheDir)
      writerCache.put(doc)
      val readerCache = RenderDocumentCache(maxMemoryEntries = 1, metadataCacheDir = cacheDir)
      val meta = readerCache.getMetadata(doc.sourceUri, doc.metadata.fileSizeBytes)
      assertTrue(meta != null)
      assertEquals(2, meta?.hatchCount)
      assertEquals(1, meta?.solidCount)
      assertEquals(2, meta?.hatchSkippedCount)
      assertEquals(4, meta?.unsupportedCount)
      assertEquals(2, meta?.proxyCount)
    } finally {
      cacheDir.deleteRecursively()
    }
  }

  @Test
  fun sinkBuilder_validatesBoundsFiltersExplodedHatchesAndStoresStyledText() {
    val cacheDir = File.createTempFile("mpcad_cache_v3_", "").apply {
      delete()
      mkdirs()
    }
    try {
      val sink = CadDocumentSinkBuilder(
        fileName = "1646-10_on_izin.dwg",
        sourceUri = "content://dwg/1646_v3",
        fileSizeBytes = 19_000_000L,
      )
      // Real sheet is 45m x 32m in cm (INSUNITS=5 -> 4500 x 3200)
      sink.onHeaderInfo(
        insUnitsCode = 5,
        extMinX = 0.0,
        extMinY = 0.0,
        extMaxX = 4500.0,
        extMaxY = 3200.0,
        hasValidExtents = true,
      )
      // Only a tiny collapsed line arrived (153 x 9 -> 1.53m x 0.09m if unvalidated)
      sink.onLine("AKS", 1, 100.0, 100.0, 253.0, 109.0)
      // Exploded hatch segment far outside valid sheet span -> must go to hatchSkipped
      sink.onHatchSegment("TARAMA", 8, 0.0, 0.0, 500_000.0, 0.0)
      // Valid hatch segment stays in hatchEntities
      sink.onHatchSegment("TARAMA", 8, 10.0, 10.0, 50.0, 50.0)
      // Styled rotated Turkish text with widthFactor
      sink.onTextStyled(
        layer = "YAZI",
        aciColor = 2,
        x = 500.0,
        y = 600.0,
        height = 25.0,
        rotationDeg = 90.0,
        value = "İZDÜŞÜMÜ",
        isMText = false,
        widthFactor = 0.8,
        horizAlign = 1,
        vertAlign = 2,
        attachment = 7,
        rectWidth = 0.0,
      )
      sink.onDiagnosticSummary("blk=42 exp=18 ins=20 dim=5/5 ldr=3 pl2d=12 vtx=120 ell=2 spl=0 prx=0 htc=1(atla:1) sld=0 oth=0", 18)

      val doc = sink.buildDocument(parseDurationMs = 80L, versionLabel = "AC1018")
      // Bounds fall back to validated EXTMIN/EXTMAX instead of collapsing to 1.53m x 0.09m
      assertEquals(CadUnit.CENTIMETERS, doc.metadata.units)
      assertEquals(45.0, doc.metadata.widthMeters, 0.01)
      assertEquals(32.0, doc.metadata.heightMeters, 0.01)
      assertEquals(1, doc.metadata.hatchCount)
      assertEquals(1, doc.metadata.hatchSkippedCount)
      assertEquals(18, doc.metadata.blocksExpandedCount)
      assertTrue(doc.metadata.diagnosticSummary.contains("exp=18"))

      val txt = doc.entities.filterIsInstance<CadEntity.Text>().single()
      assertEquals("İZDÜŞÜMÜ", txt.text)
      assertEquals(90.0, txt.rotationDeg, 1e-4)
      assertEquals(0.8, txt.widthFactor, 1e-4)
      assertEquals(1, txt.horizAlign)
      assertEquals(2, txt.vertAlign)

      val writer = RenderDocumentCache(maxMemoryEntries = 1, metadataCacheDir = cacheDir)
      writer.put(doc)
      val reader = RenderDocumentCache(maxMemoryEntries = 1, metadataCacheDir = cacheDir)
      val meta = reader.getMetadata(doc.sourceUri, doc.metadata.fileSizeBytes)
      assertEquals(18, meta?.blocksExpandedCount)
      assertTrue(meta?.diagnosticSummary?.contains("pl2d=12") == true)
    } finally {
      cacheDir.deleteRecursively()
    }
  }

  @Test
  fun sinkBuilder_separatesSolidAndPatternHatchBoundaries() {
    val sink = CadDocumentSinkBuilder(
      fileName = "perde_kolon.dwg",
      sourceUri = "content://dwg/perde",
      fileSizeBytes = 19_000_000L,
    )
    sink.onHeaderInfo(5, 0.0, 0.0, 5000.0, 3000.0, hasValidExtents = true)
    sink.onLine("AKS", 1, 0.0, 0.0, 2000.0, 0.0)
    // Solid fill hatch for column/shear wall -> must count as solid
    sink.onHatchBoundary(
      layer = "PERDE",
      aciColor = 8,
      coordsXY = doubleArrayOf(0.0, 0.0, 200.0, 0.0, 200.0, 30.0, 0.0, 30.0),
      isSolidFill = true,
      patternName = "SOLID",
      patternAngleDeg = 0.0,
      patternScale = 0.0,
      isDouble = false,
    )
    // Duplicate SOLID hatch over exact same column/shear wall -> must be deduplicated
    sink.onHatchBoundary(
      layer = "PERDE",
      aciColor = 8,
      coordsXY = doubleArrayOf(0.0, 0.0, 200.0, 0.0, 200.0, 30.0, 0.0, 30.0),
      isSolidFill = true,
      patternName = "SOLID",
      patternAngleDeg = 0.0,
      patternScale = 0.0,
      isDouble = false,
    )
    // Pattern hatch (ANSI31) -> preserves exact metadata, renders as BOUNDARY_ONLY (no fake stripes)
    sink.onHatchBoundary(
      layer = "DUVAR",
      aciColor = 7,
      coordsXY = doubleArrayOf(300.0, 0.0, 600.0, 0.0, 600.0, 20.0, 300.0, 20.0),
      isSolidFill = false,
      patternName = "ANSI31",
      patternAngleDeg = 45.0,
      patternScale = 2.0,
      isDouble = false,
    )
    // Missing pattern name non-solid hatch -> must NOT invent "ANSI31"
    sink.onHatchBoundary(
      layer = "KOLON",
      aciColor = 3,
      coordsXY = doubleArrayOf(700.0, 0.0, 760.0, 0.0, 760.0, 60.0, 700.0, 60.0),
      isSolidFill = false,
      patternName = "",
      patternAngleDeg = 0.0,
      patternScale = 0.0,
      isDouble = false,
    )
    // Exploded boundary loop exceeding 4x EXTMIN/EXTMAX -> must go to hatchSkipped
    sink.onHatchBoundary(
      layer = "TARAMA",
      aciColor = 8,
      coordsXY = doubleArrayOf(0.0, 0.0, 900_000.0, 0.0, 900_000.0, 100.0),
      isSolidFill = true,
      patternName = "SOLID",
      patternAngleDeg = 0.0,
      patternScale = 0.0,
      isDouble = false,
    )

    val doc = sink.buildDocument(parseDurationMs = 40L, versionLabel = "AC1018")
    assertEquals(1, doc.metadata.solidCount)
    assertEquals(2, doc.metadata.hatchCount)
    assertEquals(2, doc.metadata.hatchSkippedCount)

    val fills = doc.hatchEntities.filterIsInstance<CadEntity.HatchFill>()
    assertEquals(3, fills.size)
    assertEquals(HatchFillStyle.SOLID, fills[0].fillStyle)
    assertTrue(fills[0].isSolidFill)
    assertEquals(HatchFillStyle.BOUNDARY_ONLY, fills[1].fillStyle)
    assertEquals("ANSI31", fills[1].patternName)
    assertTrue(fills[1].hasPatternData)
    assertEquals(HatchFillStyle.BOUNDARY_ONLY, fills[2].fillStyle)
    assertEquals("", fills[2].patternName)
    assertTrue(!fills[2].hasPatternData)
    assertEquals(1, doc.hatchSpatialIndex?.query(RectD(10.0, 5.0, 190.0, 25.0))?.size)
  }

  @Test
  fun sinkBuilder_tracksSplineFallbackAndSkipBreakdownAndPersistsCacheV4() {
    val cacheDir = File.createTempFile("mpcad_cache_v4_", "").apply {
      delete()
      mkdirs()
    }
    try {
      val sink = CadDocumentSinkBuilder(
        fileName = "1646-10_spline.dwg",
        sourceUri = "content://dwg/1646_v4",
        fileSizeBytes = 19_200_000L,
        maxHatchEntities = 10,
      )
      sink.onHeaderInfo(5, 0.0, 0.0, 4000.0, 3000.0, hasValidExtents = true)
      sink.onLine("AKS", 1, 0.0, 0.0, 1000.0, 0.0)
      sink.onTextStyled(
        layer = "YAZI",
        aciColor = 2,
        x = 200.0,
        y = 300.0,
        height = 18.0,
        rotationDeg = 0.0,
        value = "{\\fArial|c162;Blok İçi MTEXT %%c14}",
        isMText = true,
        widthFactor = 1.0,
        horizAlign = 0,
        vertAlign = 0,
        attachment = 1,
        rectWidth = 120.0,
      )
      // Spline-bounded HATCH must stay in hatchEntities with hasSplineBoundary=true
      sink.onHatchBoundaryEx(
        layer = "PEYZAJ",
        aciColor = 3,
        coordsXY = doubleArrayOf(10.0, 10.0, 120.0, 15.0, 140.0, 80.0, 40.0, 95.0),
        isSolidFill = false,
        patternName = "",
        patternAngleDeg = 0.0,
        patternScale = 0.0,
        isDouble = false,
        hasSplineBoundary = true,
      )
      sink.onDiagnosticSummary("blk=12(dolu:9,anon:4) exp=9", 9)
      sink.onSkipBreakdown(
        blocksSkippedMissingHeader = 3,
        blocksSkippedEmpty = 2,
        blocksSkippedMaxDepth = 1,
        blocksSkippedCycle = 1,
        anonBlocksExpanded = 4,
        hatchSplineFallback = 1,
        hatchSkippedSpline = 2,
        hatchSkippedBounds = 5,
        hatchSkippedQuota = 7,
      )

      val doc = sink.buildDocument(parseDurationMs = 55L, versionLabel = "AC1018")
      val counts = sink.counts()
      val splineFill = doc.hatchEntities.filterIsInstance<CadEntity.HatchFill>().single()
      assertTrue(splineFill.hasSplineBoundary)
      assertEquals(HatchFillStyle.BOUNDARY_ONLY, splineFill.fillStyle)
      assertEquals(1, counts.hatchSplineFallback)
      assertEquals(2, counts.hatchSkippedSpline)
      assertEquals(5, counts.hatchSkippedBounds)
      assertEquals(7, counts.hatchSkippedQuota)
      assertEquals(3, counts.blocksSkippedMissingHeader)
      assertEquals(2, counts.blocksSkippedEmpty)
      assertEquals(1, counts.blocksSkippedMaxDepth)
      assertEquals(1, counts.blocksSkippedCycle)
      assertEquals(4, counts.anonBlocksExpanded)

      assertEquals(1, doc.metadata.hatchSplineFallbackCount)
      assertEquals(3, doc.metadata.blocksSkippedMissingHeader)
      assertEquals(4, doc.metadata.anonBlocksExpandedCount)
      assertTrue(doc.metadata.warnings.any { it.contains("eksik_header=3") })
      assertTrue(doc.metadata.warnings.any { it.contains("Spline sınırlı 1 tarama") })
      assertEquals("Blok İçi MTEXT Ø14", doc.entities.filterIsInstance<CadEntity.Text>().single().text)

      // Cache v4 persists and restores all new breakdown counters
      val writer = RenderDocumentCache(maxMemoryEntries = 1, metadataCacheDir = cacheDir)
      writer.put(doc)
      val reader = RenderDocumentCache(maxMemoryEntries = 1, metadataCacheDir = cacheDir)
      val meta = reader.getMetadata(doc.sourceUri, doc.metadata.fileSizeBytes)
      assertEquals(4, meta?.anonBlocksExpandedCount)
      assertEquals(3, meta?.blocksSkippedMissingHeader)
      assertEquals(2, meta?.blocksSkippedEmpty)
      assertEquals(1, meta?.blocksSkippedMaxDepth)
      assertEquals(1, meta?.blocksSkippedCycle)
      assertEquals(1, meta?.hatchSplineFallbackCount)
      assertEquals(2, meta?.hatchSkippedSplineCount)
      assertEquals(5, meta?.hatchSkippedBoundsCount)
      assertEquals(7, meta?.hatchSkippedQuotaCount)
    } finally {
      cacheDir.deleteRecursively()
    }
  }
}
