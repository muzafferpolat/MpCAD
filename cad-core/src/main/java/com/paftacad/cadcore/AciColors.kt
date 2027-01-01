package com.paftacad.cadcore

import android.graphics.Color

/**
 * Standard AutoCAD Color Index (ACI 1..255) palette with smart dark/light contrast adaptation.
 */
object AciColors {
  private val basePalette: IntArray = IntArray(256) { index ->
    when (index) {
      0 -> Color.rgb(220, 228, 238) // ByBlock
      1 -> Color.rgb(248, 113, 113) // Red
      2 -> Color.rgb(250, 204, 21)  // Yellow
      3 -> Color.rgb(52, 211, 153)  // Green
      4 -> Color.rgb(56, 189, 248)  // Cyan
      5 -> Color.rgb(96, 165, 250)  // Blue
      6 -> Color.rgb(232, 121, 249) // Magenta
      7 -> Color.rgb(232, 240, 248) // White/Black adaptive
      8 -> Color.rgb(122, 140, 158) // Dark Gray
      9 -> Color.rgb(176, 192, 208) // Light Gray
      30 -> Color.rgb(251, 146, 60) // Structural Orange
      40 -> Color.rgb(245, 158, 11) // Engineering Amber
      50 -> Color.rgb(234, 179, 8)
      90 -> Color.rgb(74, 222, 128)
      110 -> Color.rgb(45, 212, 191)
      140 -> Color.rgb(56, 189, 248)
      150 -> Color.rgb(129, 140, 248)
      250 -> Color.rgb(71, 85, 105)
      251 -> Color.rgb(100, 116, 139)
      252 -> Color.rgb(148, 163, 184)
      253 -> Color.rgb(184, 196, 210)
      254 -> Color.rgb(214, 222, 232)
      255 -> Color.rgb(241, 245, 249)
      256 -> Color.rgb(232, 240, 248) // ByLayer fallback
      else -> {
        val hue = ((index * 15) % 360).toFloat()
        val sat = if (index % 2 == 0) 0.78f else 0.52f
        val value = if (index % 10 >= 6) 0.65f else 0.92f
        Color.HSVToColor(floatArrayOf(hue, sat, value))
      }
    }
  }

  fun toArgb(aciIndex: Int, darkBackground: Boolean = true): Int {
    val safeIndex = aciIndex.coerceIn(0, 255)
    if (safeIndex == 7 || safeIndex == 0 || aciIndex == 256) {
      return if (darkBackground) Color.rgb(228, 238, 248) else Color.rgb(18, 28, 42)
    }
    val raw = basePalette[safeIndex]
    if (!darkBackground) {
      val hsv = FloatArray(3)
      Color.colorToHSV(raw, hsv)
      hsv[2] = (hsv[2] * 0.62f).coerceIn(0.18f, 0.72f)
      hsv[1] = (hsv[1] * 1.15f).coerceIn(0f, 1f)
      return Color.HSVToColor(hsv)
    }
    return raw
  }

  fun toMonochrome(darkBackground: Boolean): Int {
    return if (darkBackground) Color.rgb(230, 238, 246) else Color.rgb(15, 23, 36)
  }

  fun toBlueprintColor(aciIndex: Int): Int {
    val safeIndex = aciIndex.coerceIn(0, 255)
    return when (safeIndex) {
      1, 30, 40 -> Color.rgb(252, 211, 77) // Amber callouts on blueprint
      3 -> Color.rgb(134, 239, 172)
      8, 9, 250, 251, 252 -> Color.rgb(125, 180, 224)
      else -> Color.rgb(235, 246, 255)
    }
  }
}
