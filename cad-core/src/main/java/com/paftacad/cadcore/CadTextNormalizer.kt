package com.paftacad.cadcore

/**
 * Pure-Kotlin normalizer for AutoCAD `TEXT`, `MTEXT`, and `LAYER` names.
 * Handles:
 * - `\U+XXXX` Unicode escapes
 * - `\M+5XXXX` (Windows-1254 / Turkish) and other `\M+nXXXX` multibyte escapes
 * - `%%c`/`%%C` -> `Ø`, `%%p`/`%%P` -> `±`, `%%d`/`%%D` -> `°`, `%%NNN` (CP1254), and `%%u`/`%%o`/`%%k`
 * - MTEXT formatting codes (`\P`, `\f...|;`, `\H...;`, `\C...;`, `\S...^...;`, `\L/\l/\O/\o/\K/\k`, `{`, `}`, `~`)
 * - Safe fallback on malformed escape sequences or control characters
 */
object CadTextNormalizer {

  /**
   * Standard Windows-1254 (CP1254, Turkish) mapping for byte values `0x80..0xFF`.
   * Matches AutoCAD codepage `c162` used in legacy Turkish AC1015/AC1018 DWG/DXF files.
   */
  private val CP1254_TABLE = charArrayOf(
    // 0x80..0x8F
    '\u20AC', '\u003F', '\u201A', '\u0192', '\u201E', '\u2026', '\u2020', '\u2021',
    '\u02C6', '\u2030', '\u0160', '\u2039', '\u0152', '\u003F', '\u003F', '\u003F',
    // 0x90..0x9F
    '\u003F', '\u2018', '\u2019', '\u201C', '\u201D', '\u2022', '\u2013', '\u2014',
    '\u02DC', '\u2122', '\u0161', '\u203A', '\u0153', '\u003F', '\u003F', '\u0178',
    // 0xA0..0xAF
    '\u00A0', '\u00A1', '\u00A2', '\u00A3', '\u00A4', '\u00A5', '\u00A6', '\u00A7',
    '\u00A8', '\u00A9', '\u00AA', '\u00AB', '\u00AC', '\u00AD', '\u00AE', '\u00AF',
    // 0xB0..0xBF
    '\u00B0', '\u00B1', '\u00B2', '\u00B3', '\u00B4', '\u00B5', '\u00B6', '\u00B7',
    '\u00B8', '\u00B9', '\u00BA', '\u00BB', '\u00BC', '\u00BD', '\u00BE', '\u00BF',
    // 0xC0..0xCF
    '\u00C0', '\u00C1', '\u00C2', '\u00C3', '\u00C4', '\u00C5', '\u00C6', '\u00C7',
    '\u00C8', '\u00C9', '\u00CA', '\u00CB', '\u00CC', '\u00CD', '\u00CE', '\u00CF',
    // 0xD0..0xDF (Turkish: 0xD0=Ğ, 0xDD=İ, 0xDE=Ş)
    '\u011E', '\u00D1', '\u00D2', '\u00D3', '\u00D4', '\u00D5', '\u00D6', '\u00D7',
    '\u00D8', '\u00D9', '\u00DA', '\u00DB', '\u00DC', '\u0130', '\u015E', '\u00DF',
    // 0xE0..0xEF
    '\u00E0', '\u00E1', '\u00E2', '\u00E3', '\u00E4', '\u00E5', '\u00E6', '\u00E7',
    '\u00E8', '\u00E9', '\u00EA', '\u00EB', '\u00EC', '\u00ED', '\u00EE', '\u00EF',
    // 0xF0..0xFF (Turkish: 0xF0=ğ, 0xFD=ı, 0xFE=ş)
    '\u011F', '\u00F1', '\u00F2', '\u00F3', '\u00F4', '\u00F5', '\u00F6', '\u00F7',
    '\u00F8', '\u00F9', '\u00FA', '\u00FB', '\u00FC', '\u0131', '\u015F', '\u00FF',
  )

  fun decodeCp1254Byte(byteValue: Int): Char {
    val b = byteValue and 0xFF
    return if (b < 0x80) b.toChar() else CP1254_TABLE[b - 0x80]
  }

  /**
   * Decodes raw byte array preferring valid UTF-8 and falling back to Windows-1254 for invalid
   * legacy CAD single-byte sequences (so Turkish letters survive without turning into `?`).
   */
  fun decodeUtf8OrCp1254(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""
    val sb = StringBuilder(bytes.size)
    var i = 0
    while (i < bytes.size) {
      val b0 = bytes[i].toInt() and 0xFF
      if (b0 < 0x80) {
        sb.append(b0.toChar())
        i++
      } else if ((b0 and 0xE0) == 0xC0 && i + 1 < bytes.size) {
        val b1 = bytes[i + 1].toInt() and 0xFF
        if ((b1 and 0xC0) == 0x80 && b0 >= 0xC2) {
          val cp = ((b0 and 0x1F) shl 6) or (b1 and 0x3F)
          sb.append(cp.toChar())
          i += 2
        } else {
          sb.append(decodeCp1254Byte(b0))
          i++
        }
      } else if ((b0 and 0xF0) == 0xE0 && i + 2 < bytes.size) {
        val b1 = bytes[i + 1].toInt() and 0xFF
        val b2 = bytes[i + 2].toInt() and 0xFF
        if ((b1 and 0xC0) == 0x80 && (b2 and 0xC0) == 0x80) {
          val cp = ((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F)
          if (cp >= 0x0800 && cp !in 0xD800..0xDFFF) {
            sb.append(cp.toChar())
          } else {
            sb.append('?')
          }
          i += 3
        } else {
          sb.append(decodeCp1254Byte(b0))
          i++
        }
      } else if ((b0 and 0xF8) == 0xF0 && i + 3 < bytes.size) {
        val b1 = bytes[i + 1].toInt() and 0xFF
        val b2 = bytes[i + 2].toInt() and 0xFF
        val b3 = bytes[i + 3].toInt() and 0xFF
        if ((b1 and 0xC0) == 0x80 && (b2 and 0xC0) == 0x80 && (b3 and 0xC0) == 0x80) {
          val cp = ((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12) or ((b2 and 0x3F) shl 6) or (b3 and 0x3F)
          if (cp in 0x10000..0x10FFFF) {
            sb.appendCodePoint(cp)
          } else {
            sb.append('?')
          }
          i += 4
        } else {
          sb.append(decodeCp1254Byte(b0))
          i++
        }
      } else {
        sb.append(decodeCp1254Byte(b0))
        i++
      }
    }
    return sb.toString()
  }

  /**
   * Normalizes a CAD `TEXT` or `MTEXT` string into clean displayable UTF-8 text.
   */
  fun normalize(raw: String, isMText: Boolean = true): String {
    if (raw.isEmpty()) return ""
    val out = StringBuilder(raw.length)
    var i = 0
    val len = raw.length

    while (i < len) {
      val ch = raw[i]

      // Handle %% control sequences (TEXT & MTEXT)
      if (ch == '%' && i + 1 < len && raw[i + 1] == '%' && i + 2 < len) {
        val next = raw[i + 2]
        when (next) {
          'c', 'C' -> { out.append('Ø'); i += 3; continue }
          'd', 'D' -> { out.append('°'); i += 3; continue }
          'p', 'P' -> { out.append('±'); i += 3; continue }
          'u', 'U', 'o', 'O', 'k', 'K' -> { i += 3; continue }
          '%' -> { out.append('%'); i += 3; continue }
          in '0'..'9' -> {
            val endDigits = (i + 2 until (i + 5).coerceAtMost(len)).takeWhile { raw[it].isDigit() }
            if (endDigits.size == 3) {
              val code = raw.substring(i + 2, i + 5).toIntOrNull()
              if (code != null && code in 32..255) {
                out.append(decodeCp1254Byte(code))
                i += 5
                continue
              }
            }
          }
        }
      }

      // Handle backslash escape sequences (\U+XXXX, \M+5XXXX, MTEXT formatting)
      if (ch == '\\' && i + 1 < len) {
        val code = raw[i + 1]
        when {
          // \U+XXXX Unicode escape
          (code == 'U' || code == 'u') && i + 6 < len && raw[i + 2] == '+' -> {
            val hex = raw.substring(i + 3, i + 7)
            val cp = parseHex(hex)
            if (cp != null && cp >= 0x20 && cp !in 0xD800..0xDFFF) {
              out.append(cp.toChar())
              i += 7
              continue
            }
          }
          // \M+nXXXX multibyte / codepage escape (n=5 is Turkish / Windows-1254)
          (code == 'M' || code == 'm') && i + 2 < len && raw[i + 2] == '+' && i + 3 < len -> {
            val cpDigit = raw[i + 3]
            if (cpDigit.isDigit()) {
              val hexStart = i + 4
              if (hexStart + 4 <= len) {
                val hex4 = raw.substring(hexStart, hexStart + 4)
                val val4 = parseHex(hex4)
                if (val4 != null) {
                  out.append(decodeMultibyteEscape(cpDigit, val4))
                  i = hexStart + 4
                  continue
                }
              }
              if (hexStart + 2 <= len) {
                val hex2 = raw.substring(hexStart, hexStart + 2)
                val val2 = parseHex(hex2)
                if (val2 != null) {
                  out.append(decodeMultibyteEscape(cpDigit, val2))
                  i = hexStart + 2
                  continue
                }
              }
            }
          }
          // Escaped literal characters
          code == '\\' || code == '{' || code == '}' -> {
            if (isMText || code == '\\') {
              out.append(code)
              i += 2
              continue
            }
          }
          // MTEXT paragraph & inline formatting commands
          isMText && code == 'P' -> {
            out.append(' ')
            i += 2
            continue
          }
          isMText && code == 'p' -> {
            val semi = raw.indexOf(';', i + 2)
            if (semi > i + 2 && semi - i <= 48) {
              i = semi + 1
            } else {
              out.append(' ')
              i += 2
            }
            continue
          }
          isMText && code == 'S' -> {
            val semi = raw.indexOf(';', i + 2)
            if (semi > i + 2) {
              val stacked = raw.substring(i + 2, semi)
                .replace('^', '/')
                .replace('#', '/')
              out.append(stacked)
              i = semi + 1
              continue
            }
          }
          isMText && code in "fFHCcWQTAa" -> {
            val semi = raw.indexOf(';', i + 2)
            if (semi > i + 2) {
              i = semi + 1
              continue
            }
          }
          isMText && code in "LlOoKk" -> {
            i += 2
            continue
          }
          isMText && code == '~' -> {
            out.append(' ')
            i += 2
            continue
          }
        }
      }

      if (isMText && (ch == '{' || ch == '}')) {
        i++
        continue
      }

      if (isMText && ch == '~') {
        out.append(' ')
        i++
        continue
      }

      // Normalize control characters and C1 bytes (if accidentally decoded as ISO-8859-1)
      when {
        ch == '\r' || ch == '\n' || ch == '\t' -> out.append(' ')
        ch.code in 0x00..0x1F || ch.code == 0x7F -> Unit
        ch.code in 0x80..0x9F -> out.append(decodeCp1254Byte(ch.code))
        ch.isHighSurrogate() || ch.isLowSurrogate() -> out.append('?')
        else -> out.append(ch)
      }
      i++
    }

    return collapseSpaces(out)
  }

  /**
   * Cleans a DWG/DXF layer name (decodes `\U+...` / `\M+5...` / control chars without stripping
   * legitimate braces or formatting).
   */
  fun normalizeLayerName(raw: String): String {
    val cleaned = normalize(raw, isMText = false)
    return cleaned.ifBlank { "0" }
  }

  private fun decodeMultibyteEscape(codepageDigit: Char, value: Int): Char {
    return when {
      // AutoCAD codepage 5 (and ANSI/Turkish low bytes) -> Windows-1254
      codepageDigit == '5' && value in 0x00..0xFF -> decodeCp1254Byte(value)
      codepageDigit == '5' && value in 0x0100..0xD7FF -> value.toChar()
      value in 0x20..0x7E -> value.toChar()
      value in 0xA0..0xFF -> decodeCp1254Byte(value)
      value in 0x0100..0xD7FF -> value.toChar()
      else -> '?'
    }
  }

  private fun parseHex(s: String): Int? {
    var result = 0
    for (c in s) {
      val digit = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> 10 + (c - 'a')
        in 'A'..'F' -> 10 + (c - 'A')
        else -> return null
      }
      result = (result shl 4) or digit
    }
    return result
  }

  private fun collapseSpaces(sb: StringBuilder): String {
    if (sb.isEmpty()) return ""
    val res = StringBuilder(sb.length)
    var prevSpace = true // trims leading spaces
    for (idx in 0 until sb.length) {
      val c = sb[idx]
      if (c == ' ') {
        if (!prevSpace) {
          res.append(' ')
          prevSpace = true
        }
      } else {
        res.append(c)
        prevSpace = false
      }
    }
    if (res.isNotEmpty() && res[res.length - 1] == ' ') {
      res.setLength(res.length - 1)
    }
    return res.toString()
  }
}
