package com.printmate.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream

/**
 * Encodes Bitmaps to standard ESC/POS Raster Bit Image commands (GS v 0)
 * compatible with 58mm (384px) and 80mm (576px) Bluetooth, USB, and Wi-Fi thermal printers.
 */
object EscPosEncoder {

    fun encodeBitmaps(
        bitmaps: List<Bitmap>,
        dotsWidth: Int = 384,
        copies: Int = 1,
        autoCut: Boolean = true
    ): ByteArray {
        val out = ByteArrayOutputStream()
        repeat(copies.coerceAtLeast(1)) {
            // ESC @ (Initialize printer)
            out.write(byteArrayOf(0x1B, 0x40))

            for (raw in bitmaps) {
                val scaled = BitmapProcessor.scaleBitmapToWidth(raw, dotsWidth)
                val mono = BitmapProcessor.toFloydSteinbergMonochrome(scaled)
                if (scaled !== raw) scaled.recycle()

                writeRasterImage(out, mono)
                mono.recycle()

                // Feed 3 lines between pages
                out.write(byteArrayOf(0x1B, 0x64, 0x03))
            }

            // Feed & optional partial cut (GS V 66 0)
            out.write(byteArrayOf(0x1B, 0x64, 0x04))
            if (autoCut) {
                out.write(byteArrayOf(0x1D, 0x56, 0x42, 0x00))
            }
        }
        return out.toByteArray()
    }

    private fun writeRasterImage(out: ByteArrayOutputStream, mono: Bitmap) {
        val width = mono.width
        val height = mono.height
        val widthBytes = (width + 7) / 8

        // Send in horizontal slices of max 256 rows so printer RAM never overflows
        val sliceHeight = 256
        var yStart = 0
        while (yStart < height) {
            val h = minOf(sliceHeight, height - yStart)
            // GS v 0 m xL xH yL yH
            out.write(
                byteArrayOf(
                    0x1D, 0x76, 0x30, 0x00,
                    (widthBytes and 0xFF).toByte(),
                    ((widthBytes shr 8) and 0xFF).toByte(),
                    (h and 0xFF).toByte(),
                    ((h shr 8) and 0xFF).toByte()
                )
            )
            val row = ByteArray(widthBytes)
            for (y in yStart until (yStart + h)) {
                row.fill(0)
                for (x in 0 until width) {
                    val pixel = mono.getPixel(x, y)
                    val isBlack = Color.red(pixel) < 128
                    if (isBlack) {
                        row[x / 8] = (row[x / 8].toInt() or (0x80 shr (x % 8))).toByte()
                    }
                }
                out.write(row)
            }
            yStart += h
        }
    }
}
