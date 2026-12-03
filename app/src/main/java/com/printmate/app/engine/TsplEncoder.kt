package com.printmate.app.engine

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/**
 * High-speed TSPL/TSPL2 encoder for Xprinter XP-420B (100x150mm, 203 DPI).
 * Uses fast integer luminance threshold (razor-sharp barcodes, <5ms/page),
 * SPEED 6 (152 mm/s max XP-420B speed), and top/bottom blank margin trimming.
 */
object TsplEncoder {

    fun buildJobHeader(widthMm: Int = 100, heightMm: Int = 150): ByteArray {
        val header = buildString {
            append("SIZE $widthMm mm,$heightMm mm\r\n")
            append("GAP 2 mm,0 mm\r\n")
            append("SPEED 6\r\n")
            append("DENSITY 8\r\n")
            append("DIRECTION 1\r\n")
        }
        return header.toByteArray(Charsets.US_ASCII)
    }

    fun encodePage(
        raw: Bitmap,
        widthMm: Int = 100,
        heightMm: Int = 150,
        copies: Int = 1
    ): ByteArray {
        val targetWidth = widthMm * 8
        val maxHeight = heightMm * 8

        val scaled = BitmapProcessor.scaleBitmapToWidth(raw, targetWidth)
        val w = scaled.width
        val h = minOf(scaled.height, maxHeight)
        val widthBytes = (w + 7) / 8
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== raw) scaled.recycle()

        // Fast integer luminance threshold (<3ms/page, razor-sharp text & barcodes)
        var topRow = -1
        var bottomRow = -1
        for (y in 0 until h) {
            val rowOff = y * w
            var rowHasBlack = false
            for (x in 0 until w) {
                val p = pixels[rowOff + x]
                val lum = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
                if (lum < 165) {
                    rowHasBlack = true
                    break
                }
            }
            if (rowHasBlack) {
                if (topRow < 0) topRow = y
                bottomRow = y
            }
        }

        val out = ByteArrayOutputStream(if (topRow >= 0) widthBytes * (bottomRow - topRow + 1) + 64 else 64)
        out.write("CLS\r\n".toByteArray(Charsets.US_ASCII))

        if (topRow >= 0) {
            val trimmedH = bottomRow - topRow + 1
            out.write("BITMAP 0,$topRow,$widthBytes,$trimmedH,0,".toByteArray(Charsets.US_ASCII))

            // TSPL BITMAP mode 0: 0 = black dot, 1 = white dot
            val bitmapData = ByteArray(widthBytes * trimmedH)
            bitmapData.fill(0xFF.toByte())
            for (r in 0 until trimmedH) {
                val srcRow = (topRow + r) * w
                val dstRow = r * widthBytes
                for (x in 0 until w) {
                    val p = pixels[srcRow + x]
                    val lum = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
                    if (lum < 165) {
                        val byteIdx = dstRow + (x shr 3)
                        bitmapData[byteIdx] = (bitmapData[byteIdx].toInt() and (0x80 shr (x and 7)).inv()).toByte()
                    }
                }
            }
            out.write(bitmapData)
            out.write("\r\n".toByteArray(Charsets.US_ASCII))
        }

        out.write("PRINT ${copies.coerceAtLeast(1)},1\r\n".toByteArray(Charsets.US_ASCII))
        return out.toByteArray()
    }

    fun encodeBitmaps(
        bitmaps: List<Bitmap>,
        widthMm: Int = 100,
        heightMm: Int = 150,
        copies: Int = 1
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(buildJobHeader(widthMm, heightMm))
        for (bmp in bitmaps) {
            out.write(encodePage(bmp, widthMm, heightMm, copies))
        }
        return out.toByteArray()
    }
}
