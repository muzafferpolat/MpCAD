package com.paftacad.pdfviewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable

data class PdfPageMeta(
  val pageIndex: Int,
  val widthPt: Float,
  val heightPt: Float,
)

/**
 * Thread-safe wrapper around Android's PdfRenderer.
 * Enforces single-page-open mutex discipline, low-RAM OOM recovery, base-layer instant preview,
 * and clipped high-resolution tile rendering.
 */
class PdfTileEngine(
  context: Context,
  uri: Uri,
  forceLowRamMode: Boolean = false,
) : Closeable {

  val cache = PdfTileCache(context, forceLowRamMode)

  private val mutex = Mutex()
  private var pfd: ParcelFileDescriptor? = null
  private var renderer: PdfRenderer? = null

  var pageCount: Int = 0
    private set
  private val pageMetaCache = HashMap<Int, PdfPageMeta>()

  init {
    val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
      ?: throw IllegalStateException("PDF dosya tanımlayıcısı açılamadı.")
    pfd = descriptor
    val pdf = PdfRenderer(descriptor)
    renderer = pdf
    pageCount = pdf.pageCount
  }

  suspend fun getPageMeta(pageIndex: Int): PdfPageMeta = mutex.withLock {
    pageMetaCache[pageIndex]?.let { return@withLock it }
    val pdf = renderer ?: throw IllegalStateException("PdfRenderer kapalı.")
    val safeIndex = pageIndex.coerceIn(0, (pdf.pageCount - 1).coerceAtLeast(0))
    val meta = pdf.openPage(safeIndex).use { page ->
      PdfPageMeta(
        pageIndex = safeIndex,
        widthPt = page.width.toFloat(),
        heightPt = page.height.toFloat(),
      )
    }
    pageMetaCache[safeIndex] = meta
    meta
  }

  /**
   * Renders a lightweight full-page preview bitmap so zooming/panning never flashes blank white.
   */
  suspend fun renderBasePreview(pageIndex: Int, maxDimensionPx: Int = 1024): Bitmap? =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val pdf = renderer ?: return@withLock null
        if (pdf.pageCount <= 0) return@withLock null
        val safeIndex = pageIndex.coerceIn(0, pdf.pageCount - 1)
        try {
          pdf.openPage(safeIndex).use { page ->
            val aspect = page.width.toFloat() / page.height.coerceAtLeast(1).toFloat()
            val targetW: Int
            val targetH: Int
            if (aspect >= 1f) {
              targetW = maxDimensionPx.coerceAtMost(1280)
              targetH = (targetW / aspect).toInt().coerceAtLeast(1)
            } else {
              targetH = maxDimensionPx.coerceAtMost(1280)
              targetW = (targetH * aspect).toInt().coerceAtLeast(1)
            }
            val bmp = Bitmap.createBitmap(targetW, targetH, cache.bitmapConfig)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
          }
        } catch (_: OutOfMemoryError) {
          cache.evictAll()
          null
        }
      }
    }

  /**
   * Renders a single clipped tile at high resolution using an affine matrix transform.
   */
  suspend fun renderTile(tileRect: PdfTileRect, pageMeta: PdfPageMeta): Bitmap? =
    withContext(Dispatchers.IO) {
      cache.get(tileRect.key)?.let { return@withContext it }

      mutex.withLock {
        // Re-check inside lock to avoid duplicate renders during fast prefetch
        cache.get(tileRect.key)?.let { return@withLock it }
        val pdf = renderer ?: return@withLock null

        val bmp = try {
          Bitmap.createBitmap(
            tileRect.tileBitmapWidth,
            tileRect.tileBitmapHeight,
            cache.bitmapConfig,
          )
        } catch (_: OutOfMemoryError) {
          cache.trimToHalf()
          try {
            Bitmap.createBitmap(
              tileRect.tileBitmapWidth,
              tileRect.tileBitmapHeight,
              Bitmap.Config.RGB_565,
            )
          } catch (_: OutOfMemoryError) {
            cache.evictAll()
            return@withLock null
          }
        }

        try {
          bmp.eraseColor(Color.WHITE)
          pdf.openPage(tileRect.key.pageIndex).use { page ->
            val matrix = Matrix().apply {
              val sx = tileRect.tileBitmapWidth.toFloat() / tileRect.pageWidthPx.coerceAtLeast(1e-3f)
              val sy = tileRect.tileBitmapHeight.toFloat() / tileRect.pageHeightPx.coerceAtLeast(1e-3f)
              postTranslate(-tileRect.pageLeftPx, -tileRect.pageTopPx)
              postScale(sx, sy)
            }
            page.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
          }
          cache.put(tileRect.key, bmp)
          bmp
        } catch (_: Throwable) {
          null
        }
      }
    }

  fun onTrimMemory() {
    cache.trimToHalf()
  }

  override fun close() {
    try {
      renderer?.close()
    } catch (_: Throwable) {
    }
    renderer = null
    try {
      pfd?.close()
    } catch (_: Throwable) {
    }
    pfd = null
    cache.evictAll()
  }
}
