package com.paftacad.pdfviewer

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache

data class PdfCacheStats(
  val usedBytes: Long,
  val maxBytes: Long,
  val cachedTiles: Int,
  val hitCount: Int,
  val missCount: Int,
  val evictionCount: Int,
  val isLowRamMode: Boolean,
  val bitmapConfigName: String,
) {
  val usedMb: Float get() = usedBytes / (1024f * 1024f)
  val maxMb: Float get() = maxBytes / (1024f * 1024f)
}

/**
 * Memory-bounded LRU cache for rendered PDF tiles with automatic low-RAM protection
 * (uses ActivityManager.isLowRamDevice and memoryClass to cap budget and switch to RGB_565).
 */
class PdfTileCache(
  context: Context,
  forceLowRamMode: Boolean = false,
) {
  val isLowRamDevice: Boolean
  val maxBytes: Int
  val tileSizePx: Int
  val bitmapConfig: Bitmap.Config

  private var hits = 0
  private var misses = 0
  private var evictions = 0

  private val cache: LruCache<PdfTileKey, Bitmap>

  init {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memClassMb = am?.memoryClass ?: 128
    isLowRamDevice = forceLowRamMode || (am?.isLowRamDevice == true) || memClassMb <= 128
    bitmapConfig = if (isLowRamDevice) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
    tileSizePx = if (isLowRamDevice) 384 else 512

    // Budget: ~1/10th heap on normal devices (max 48 MB), capped strictly at 18 MB on low-RAM devices
    val budgetMb = if (isLowRamDevice) {
      (memClassMb / 10).coerceIn(8, 18)
    } else {
      (memClassMb / 8).coerceIn(16, 48)
    }
    maxBytes = budgetMb * 1024 * 1024

    cache = object : LruCache<PdfTileKey, Bitmap>(maxBytes) {
      override fun sizeOf(key: PdfTileKey, value: Bitmap): Int {
        return value.allocationByteCount.coerceAtLeast(1)
      }

      override fun entryRemoved(
        evicted: Boolean,
        key: PdfTileKey,
        oldValue: Bitmap,
        newValue: Bitmap?,
      ) {
        if (evicted) evictions++
      }
    }
  }

  @Synchronized
  fun get(key: PdfTileKey): Bitmap? {
    val bmp = cache.get(key)
    if (bmp != null && !bmp.isRecycled) {
      hits++
      return bmp
    }
    misses++
    return null
  }

  @Synchronized
  fun put(key: PdfTileKey, bitmap: Bitmap) {
    if (!bitmap.isRecycled) {
      cache.put(key, bitmap)
    }
  }

  @Synchronized
  fun trimToHalf() {
    cache.trimToSize(maxBytes / 2)
  }

  @Synchronized
  fun evictAll() {
    cache.evictAll()
  }

  @Synchronized
  fun stats(): PdfCacheStats = PdfCacheStats(
    usedBytes = cache.size().toLong(),
    maxBytes = maxBytes.toLong(),
    cachedTiles = cache.snapshot().size,
    hitCount = hits,
    missCount = misses,
    evictionCount = evictions,
    isLowRamMode = isLowRamDevice,
    bitmapConfigName = if (bitmapConfig == Bitmap.Config.RGB_565) "RGB_565" else "ARGB_8888",
  )
}
