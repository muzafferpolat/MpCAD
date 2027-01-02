package com.paftacad.cadcore

import java.io.File
import java.util.LinkedHashMap

data class RenderCacheEntryInfo(
  val key: String,
  val fileName: String,
  val format: CadFormat,
  val fileSizeBytes: Long,
  val entityCount: Int,
  val layerCount: Int,
  val unsupportedCount: Int,
  val proxyCount: Int,
  val hatchCount: Int = 0,
  val solidCount: Int = 0,
  val hatchSkippedCount: Int = 0,
  val blocksExpandedCount: Int = 0,
  val anonBlocksExpandedCount: Int = 0,
  val blocksSkippedMissingHeader: Int = 0,
  val blocksSkippedEmpty: Int = 0,
  val blocksSkippedMaxDepth: Int = 0,
  val blocksSkippedCycle: Int = 0,
  val hatchSplineFallbackCount: Int = 0,
  val hatchSkippedSplineCount: Int = 0,
  val hatchSkippedBoundsCount: Int = 0,
  val hatchSkippedQuotaCount: Int = 0,
  val diagnosticSummary: String = "",
  val isExperimentalPartial: Boolean,
  val widthMeters: Double,
  val heightMeters: Double,
  val parseDurationMs: Long,
  val cachedAtMs: Long,
)

/**
 * Bounded post-parse memory + lightweight disk metadata cache for large (50–120 MB) DWG/DXF files.
 * Allows instant re-opening without re-parsing while remaining safe under Android memory pressure.
 */
class RenderDocumentCache(
  private val maxMemoryEntries: Int = 2,
  private val maxMemoryEntitiesTotal: Int = 300_000,
  private val metadataCacheDir: File? = null,
) {
  private val lock = Any()
  private val memoryCache = object : LinkedHashMap<String, RenderDocument>(4, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RenderDocument>?): Boolean {
      return size > maxMemoryEntries
    }
  }

  private val metaMap = HashMap<String, RenderCacheEntryInfo>()

  fun buildKey(sourceUri: String, fileSizeBytes: Long): String = "${sourceUri}|${fileSizeBytes}"

  fun get(sourceUri: String, fileSizeBytes: Long): RenderDocument? = synchronized(lock) {
    memoryCache[buildKey(sourceUri, fileSizeBytes)]
  }

  fun getMetadata(sourceUri: String, fileSizeBytes: Long): RenderCacheEntryInfo? = synchronized(lock) {
    val key = buildKey(sourceUri, fileSizeBytes)
    metaMap[key] ?: readMetadataFromDisk(key)?.also { metaMap[key] = it }
  }

  fun put(document: RenderDocument) = synchronized(lock) {
    val key = buildKey(document.sourceUri, document.metadata.fileSizeBytes)
    val info = RenderCacheEntryInfo(
      key = key,
      fileName = document.name,
      format = document.format,
      fileSizeBytes = document.metadata.fileSizeBytes,
      entityCount = document.metadata.entityCount,
      layerCount = document.layers.size,
      unsupportedCount = document.metadata.unsupportedEntityCount,
      proxyCount = document.metadata.proxyEntityCount,
      hatchCount = document.metadata.hatchCount,
      solidCount = document.metadata.solidCount,
      hatchSkippedCount = document.metadata.hatchSkippedCount,
      blocksExpandedCount = document.metadata.blocksExpandedCount,
      anonBlocksExpandedCount = document.metadata.anonBlocksExpandedCount,
      blocksSkippedMissingHeader = document.metadata.blocksSkippedMissingHeader,
      blocksSkippedEmpty = document.metadata.blocksSkippedEmpty,
      blocksSkippedMaxDepth = document.metadata.blocksSkippedMaxDepth,
      blocksSkippedCycle = document.metadata.blocksSkippedCycle,
      hatchSplineFallbackCount = document.metadata.hatchSplineFallbackCount,
      hatchSkippedSplineCount = document.metadata.hatchSkippedSplineCount,
      hatchSkippedBoundsCount = document.metadata.hatchSkippedBoundsCount,
      hatchSkippedQuotaCount = document.metadata.hatchSkippedQuotaCount,
      diagnosticSummary = document.metadata.diagnosticSummary,
      isExperimentalPartial = document.metadata.isExperimentalPartialLoad,
      widthMeters = document.metadata.widthMeters,
      heightMeters = document.metadata.heightMeters,
      parseDurationMs = document.metadata.parseDurationMs,
      cachedAtMs = System.currentTimeMillis(),
    )
    metaMap[key] = info
    writeMetadataToDisk(info)

    // Evict older entries if total entity footprint grows too large for 50–120 MB sheets
    var totalEntities = memoryCache.values.sumOf { it.metadata.entityCount } + document.metadata.entityCount
    val iter = memoryCache.entries.iterator()
    while (iter.hasNext() && totalEntities > maxMemoryEntitiesTotal) {
      val evicted = iter.next()
      totalEntities -= evicted.value.metadata.entityCount
      iter.remove()
    }
    memoryCache[key] = document
  }

  fun trim(keepNewest: Boolean = true) = synchronized(lock) {
    if (!keepNewest || memoryCache.size <= 1) {
      if (!keepNewest) memoryCache.clear()
      return
    }
    val lastKey = memoryCache.keys.lastOrNull()
    val iter = memoryCache.entries.iterator()
    while (iter.hasNext()) {
      val entry = iter.next()
      if (entry.key != lastKey) iter.remove()
    }
  }

  fun clear() = synchronized(lock) {
    memoryCache.clear()
    metaMap.clear()
  }

  fun statsSummary(): String = synchronized(lock) {
    val entities = memoryCache.values.sumOf { it.metadata.entityCount }
    "${memoryCache.size} çizim • $entities nesne önbellekte"
  }

  private fun metaFileFor(key: String): File? {
    val dir = metadataCacheDir ?: return null
    val safeHash = key.hashCode().toUInt().toString(16)
    return File(dir, "doc_$safeHash.meta")
  }

  private fun writeMetadataToDisk(info: RenderCacheEntryInfo) {
    val file = metaFileFor(info.key) ?: return
    runCatching {
      file.parentFile?.mkdirs()
      file.writeText(
        buildString {
          appendLine("v=4")
          appendLine("key=${info.key}")
          appendLine("name=${info.fileName}")
          appendLine("format=${info.format.name}")
          appendLine("size=${info.fileSizeBytes}")
          appendLine("entities=${info.entityCount}")
          appendLine("layers=${info.layerCount}")
          appendLine("unsupported=${info.unsupportedCount}")
          appendLine("proxy=${info.proxyCount}")
          appendLine("hatches=${info.hatchCount}")
          appendLine("solids=${info.solidCount}")
          appendLine("hatchSkipped=${info.hatchSkippedCount}")
          appendLine("blocksExpanded=${info.blocksExpandedCount}")
          appendLine("anonBlocksExpanded=${info.anonBlocksExpandedCount}")
          appendLine("blkSkipHdr=${info.blocksSkippedMissingHeader}")
          appendLine("blkSkipEmpty=${info.blocksSkippedEmpty}")
          appendLine("blkSkipDepth=${info.blocksSkippedMaxDepth}")
          appendLine("blkSkipCycle=${info.blocksSkippedCycle}")
          appendLine("htcSplFallback=${info.hatchSplineFallbackCount}")
          appendLine("htcSkipSpl=${info.hatchSkippedSplineCount}")
          appendLine("htcSkipBounds=${info.hatchSkippedBoundsCount}")
          appendLine("htcSkipQuota=${info.hatchSkippedQuotaCount}")
          appendLine("diag=${info.diagnosticSummary.replace('\n', ' ')}")
          appendLine("experimental=${info.isExperimentalPartial}")
          appendLine("w=${info.widthMeters}")
          appendLine("h=${info.heightMeters}")
          appendLine("ms=${info.parseDurationMs}")
          appendLine("at=${info.cachedAtMs}")
        },
      )
    }
  }

  private fun readMetadataFromDisk(key: String): RenderCacheEntryInfo? {
    val file = metaFileFor(key) ?: return null
    if (!file.exists()) return null
    return runCatching {
      val map = file.readLines().mapNotNull { line ->
        val idx = line.indexOf('=')
        if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
      }.toMap()
      val version = map["v"]
      if ((version != "3" && version != "4") || map["key"] != key) return null
      RenderCacheEntryInfo(
        key = key,
        fileName = map["name"].orEmpty(),
        format = runCatching { CadFormat.valueOf(map["format"] ?: "DXF") }.getOrDefault(CadFormat.DXF),
        fileSizeBytes = map["size"]?.toLongOrNull() ?: 0L,
        entityCount = map["entities"]?.toIntOrNull() ?: 0,
        layerCount = map["layers"]?.toIntOrNull() ?: 0,
        unsupportedCount = map["unsupported"]?.toIntOrNull() ?: 0,
        proxyCount = map["proxy"]?.toIntOrNull() ?: 0,
        hatchCount = map["hatches"]?.toIntOrNull() ?: 0,
        solidCount = map["solids"]?.toIntOrNull() ?: 0,
        hatchSkippedCount = map["hatchSkipped"]?.toIntOrNull() ?: 0,
        blocksExpandedCount = map["blocksExpanded"]?.toIntOrNull() ?: 0,
        anonBlocksExpandedCount = map["anonBlocksExpanded"]?.toIntOrNull() ?: 0,
        blocksSkippedMissingHeader = map["blkSkipHdr"]?.toIntOrNull() ?: 0,
        blocksSkippedEmpty = map["blkSkipEmpty"]?.toIntOrNull() ?: 0,
        blocksSkippedMaxDepth = map["blkSkipDepth"]?.toIntOrNull() ?: 0,
        blocksSkippedCycle = map["blkSkipCycle"]?.toIntOrNull() ?: 0,
        hatchSplineFallbackCount = map["htcSplFallback"]?.toIntOrNull() ?: 0,
        hatchSkippedSplineCount = map["htcSkipSpl"]?.toIntOrNull() ?: 0,
        hatchSkippedBoundsCount = map["htcSkipBounds"]?.toIntOrNull() ?: 0,
        hatchSkippedQuotaCount = map["htcSkipQuota"]?.toIntOrNull() ?: 0,
        diagnosticSummary = map["diag"].orEmpty(),
        isExperimentalPartial = map["experimental"]?.toBooleanStrictOrNull() ?: false,
        widthMeters = map["w"]?.toDoubleOrNull() ?: 0.0,
        heightMeters = map["h"]?.toDoubleOrNull() ?: 0.0,
        parseDurationMs = map["ms"]?.toLongOrNull() ?: 0L,
        cachedAtMs = map["at"]?.toLongOrNull() ?: 0L,
      )
    }.getOrNull()
  }
}
