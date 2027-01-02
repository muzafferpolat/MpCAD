package com.example

import android.app.Application
import androidx.room.Room
import com.example.data.AppPreferences
import com.example.data.PaftaDatabase
import com.paftacad.cadcore.RenderDocumentCache
import com.paftacad.cadcore.StreamingDxfParser
import com.paftacad.pdfexporter.VectorPdfExporter
import java.io.File

class PaftaCadApplication : Application() {
  lateinit var database: PaftaDatabase
    private set
  lateinit var preferences: AppPreferences
    private set
  lateinit var renderCache: RenderDocumentCache
    private set
  val dxfParser: StreamingDxfParser = StreamingDxfParser()
  val pdfExporter: VectorPdfExporter = VectorPdfExporter()

  override fun onCreate() {
    super.onCreate()
    database = Room.databaseBuilder(
      this,
      PaftaDatabase::class.java,
      "paftacad_db",
    ).fallbackToDestructiveMigration(true).build()
    preferences = AppPreferences(this)
    renderCache = RenderDocumentCache(
      maxMemoryEntries = 2,
      maxMemoryEntitiesTotal = 300_000,
      metadataCacheDir = File(cacheDir, "doc_meta"),
    )
  }
}
