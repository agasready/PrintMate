package com.printmate.app.engine

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream

/**
 * Encodes Bitmaps into standard HP PCL 3/5 monochrome raster graphics (150 DPI)
 * for USB OTG and LAN inkjet/laser printers that do not accept direct PDF.
 */
object PclEncoder {

    fun encodeBitmaps(bitmaps: List<Bitmap>, copies: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        // ESC E: Printer Reset
        out.write("\u001BE".toByteArray(Charsets.US_ASCII))
        // Set copies: ESC & l <n> X
        out.write("\u001B&l${copies.coerceAtLeast(1)}X".toByteArray(Charsets.US_ASCII))

        for (raw in bitmaps) {
            // 150 DPI A4 width (~1180 dots) balances print quality and transfer speed
            val scaled = BitmapProcessor.scaleBitmapToWidth(raw, 1180)
            val mono = BitmapProcessor.toFloydSteinbergMonochrome(scaled)
            if (scaled !== raw) scaled.recycle()

            val width = mono.width
            val height = mono.height
            val widthBytes = (width + 7) / 8

            // Set raster resolution 150 DPI: ESC * t 150 R
            out.write("\u001B*t150R".toByteArray(Charsets.US_ASCII))
            // Start raster graphics at left margin: ESC * r 0 A
            out.write("\u001B*r0A".toByteArray(Charsets.US_ASCII))
            // Uncompressed mode: ESC * b 0 M
            out.write("\u001B*b0M".toByteArray(Charsets.US_ASCII))

            val rowHeader = "\u001B*b${widthBytes}W".toByteArray(Charsets.US_ASCII)
            val row = ByteArray(widthBytes)

            for (y in 0 until height) {
                row.fill(0)
                for (x in 0 until width) {
                    val isBlack = Color.red(mono.getPixel(x, y)) < 128
                    if (isBlack) {
                        row[x / 8] = (row[x / 8].toInt() or (0x80 shr (x % 8))).toByte()
                    }
                }
                out.write(rowHeader)
                out.write(row)
            }

            mono.recycle()
            // End raster graphics: ESC * r B
            out.write("\u001B*rB".toByteArray(Charsets.US_ASCII))
            // Form Feed
            out.write(0x0C)
        }

        // Final Reset
        out.write("\u001BE".toByteArray(Charsets.US_ASCII))
        return out.toByteArray()
    }
}
