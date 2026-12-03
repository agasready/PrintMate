package com.printmate.app.engine

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/**
 * High-speed ZPL II encoder with Zebra ASCII Hex RLE compression (^GFA).
 * Compresses a 120 KB A6 shipping label down to ~8-15 KB for ultra-fast
 * continuous multi-page printing over Bluetooth (same technique as NokoPrint).
 */
object ZplEncoder {

    private val HEX = "0123456789ABCDEF".toCharArray()

    fun encodeBitmaps(
        bitmaps: List<Bitmap>,
        widthDots: Int = 800,
        maxHeightDots: Int = 1200,
        copies: Int = 1
    ): ByteArray {
        val out = ByteArrayOutputStream()
        for (raw in bitmaps) {
            out.write(encodePage(raw, widthDots, maxHeightDots, copies))
        }
        return out.toByteArray()
    }

    fun encodePage(
        raw: Bitmap,
        widthDots: Int = 800,
        maxHeightDots: Int = 1200,
        copies: Int = 1
    ): ByteArray {
        val scaled = BitmapProcessor.scaleBitmapToWidth(raw, widthDots)
        val w = scaled.width
        val h = minOf(scaled.height, maxHeightDots)
        val widthBytes = (w + 7) / 8
        val totalBytes = widthBytes * h
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== raw) scaled.recycle()

        val compressed = StringBuilder(totalBytes / 4 + 128)
        var prevHexRow = ""
        val rowBytes = ByteArray(widthBytes)
        val hexRowChars = CharArray(widthBytes * 2)

        for (y in 0 until h) {
            rowBytes.fill(0)
            val srcRow = y * w
            for (x in 0 until w) {
                val p = pixels[srcRow + x]
                val lum = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
                if (lum < 165) {
                    val bIdx = x shr 3
                    rowBytes[bIdx] = (rowBytes[bIdx].toInt() or (0x80 shr (x and 7))).toByte()
                }
            }
            for (i in 0 until widthBytes) {
                val v = rowBytes[i].toInt() and 0xFF
                hexRowChars[i * 2] = HEX[v ushr 4]
                hexRowChars[i * 2 + 1] = HEX[v and 0x0F]
            }
            val hexRow = String(hexRowChars)
            if (y > 0 && hexRow == prevHexRow) {
                compressed.append(':')
            } else {
                appendCompressedRow(compressed, hexRow)
                prevHexRow = hexRow
            }
        }

        val zpl = buildString(compressed.length + 180) {
            append("~DG000.GRF,").append(totalBytes).append(",").append(widthBytes).append(",")
            append(compressed).append("\r\n")
            append("^XA\r\n")
            append("^MNW\r\n")
            append("^PW").append(w).append("\r\n")
            append("^LL").append(h).append("\r\n")
            append("^POI\r\n")
            append("^FO0,0^XG000.GRF,1,1^FS\r\n")
            append("^PQ").append(copies.coerceAtLeast(1)).append(",0,1,Y\r\n")
            append("^XZ\r\n")
            append("^XA^ID000.GRF^FS^XZ\r\n")
        }
        return zpl.toByteArray(Charsets.US_ASCII)
    }

    private fun appendCompressedRow(sb: StringBuilder, row: String) {
        val len = row.length
        var i = 0
        while (i < len) {
            val ch = row[i]
            var count = 1
            while (i + count < len && row[i + count] == ch) {
                count++
            }
            // Trailing all-white or all-black shorthand
            if (i + count == len && ch == '0') {
                sb.append(',')
                return
            }
            if (i + count == len && ch == 'F') {
                sb.append('!')
                return
            }
            if (count == 1) {
                sb.append(ch)
            } else {
                var rem = count
                while (rem >= 400) {
                    sb.append('z')
                    rem -= 400
                }
                if (rem >= 20) {
                    val twenties = rem / 20
                    sb.append(('g'.code + twenties - 1).toChar())
                    rem %= 20
                }
                if (rem > 0) {
                    sb.append(('G'.code + rem - 1).toChar())
                }
                sb.append(ch)
            }
            i += count
        }
    }
}
