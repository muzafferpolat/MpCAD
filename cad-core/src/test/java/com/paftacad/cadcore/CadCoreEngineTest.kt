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
}
