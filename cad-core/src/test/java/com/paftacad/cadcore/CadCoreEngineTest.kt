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

      // Viewport culling check: querying only first 4m bay should return fewer entities than full doc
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
  fun dwgInspector_identifiesAc1032VersionHonestly() = runTest {
    val fakeDwg = "AC1032\u0000\u0000\u0000\u0000\u0001\u0002\u0003\u0004\u0005\u0006".toByteArray(Charsets.US_ASCII)
    val result = DefaultDwgInspector().read(
      ByteArrayInputStream(fakeDwg),
      "statik_temel.dwg",
      "content://dwg/1",
      fakeDwg.size.toLong(),
    )

    assertTrue(result is DwgInspectionResult.UnsupportedFormat)
    val unsupported = result as DwgInspectionResult.UnsupportedFormat
    assertEquals(DwgVersion.R2018, unsupported.version)
    assertEquals("AC1032", unsupported.rawHeaderCode)
    assertFalse(DefaultDwgInspector().supportsNativeGeometry)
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
    assertTrue(result is DwgInspectionResult.Corrupted)
  }
}
