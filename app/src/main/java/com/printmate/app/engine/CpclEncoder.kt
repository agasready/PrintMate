package com.printmate.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream

/**
 * Encodes Bitmaps into CPCL commands (! 0 200 200 ...) for 203 DPI
 * Bluetooth/USB label printers (HPRT, iDPRT, Hanin, Zebra CPCL, Rongta, Kassen, Panda).
 */
object CpclEncoder {

    fun encodeBitmaps(
        bitmaps: List<Bitmap>,
        widthDots: Int = 800,
        maxHeightDots: Int = 1200,
        copies: Int = 1
    ): ByteArray {
        val out = ByteArrayOutputStream()
        for (raw in bitmaps) {
            val scaled = BitmapProcessor.scaleBitmapToWidth(raw, widthDots)
            val mono = BitmapProcessor.toFloydSteinbergMonochrome(scaled)
            if (scaled !== raw) scaled.recycle()

            val w = mono.width
            val h = minOf(mono.height, maxHeightDots)
            val widthBytes = (w + 7) / 8
            val pixels = IntArray(w * h)
            mono.getPixels(pixels, 0, w, 0, 0, w, h)
            mono.recycle()

            val header = buildString {
                append("! 0 200 200 $h ${copies.coerceAtLeast(1)}\r\n")
                append("PAGE-WIDTH $w\r\n")
                append("CG $widthBytes $h 0 0 ")
            }
            out.write(header.toByteArray(Charsets.US_ASCII))

            // In CPCL CG command: 1 = black dot, 0 = white dot
            val bitmapData = ByteArray(widthBytes * h)
            for (y in 0 until h) {
                val srcRow = y * w
                val dstRow = y * widthBytes
                for (x in 0 until w) {
                    if (((pixels[srcRow + x] shr 16) and 0xFF) < 128) {
                        val byteIdx = dstRow + (x shr 3)
                        bitmapData[byteIdx] = (bitmapData[byteIdx].toInt() or (0x80 shr (x and 7))).toByte()
                    }
                }
            }
            out.write(bitmapData)
            out.write("\r\nFORM\r\nPRINT\r\n".toByteArray(Charsets.US_ASCII))
        }
        return out.toByteArray()
    }
}
