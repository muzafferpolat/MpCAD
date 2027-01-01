package com.example.ui.components

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatBytes(bytes: Long): String {
  if (bytes <= 0L) return "—"
  val kb = bytes / 1024.0
  val mb = kb / 1024.0
  return when {
    mb >= 1.0 -> String.format(Locale.US, "%.2f MB", mb)
    kb >= 1.0 -> String.format(Locale.US, "%.1f KB", kb)
    else -> "$bytes B"
  }
}

fun formatRelativeDate(timeMs: Long): String {
  val diff = System.currentTimeMillis() - timeMs
  return when {
    diff < 60_000L -> "Az önce"
    diff < 3_600_000L -> "${diff / 60_000L} dk önce"
    diff < 86_400_000L -> "${diff / 3_600_000L} sa önce"
    else -> SimpleDateFormat("dd MMM HH:mm", Locale.forLanguageTag("tr")).format(Date(timeMs))
  }
}
