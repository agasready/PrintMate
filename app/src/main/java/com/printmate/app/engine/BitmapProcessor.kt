package com.printmate.app.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.printmate.app.model.ColorMode
import com.printmate.app.model.PaperSize
import com.printmate.app.model.PrintSettings
import com.printmate.app.model.ScaleMode
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

object BitmapProcessor {

    fun parsePageRange(rangeText: String, totalPages: Int): List<Int> {
        if (totalPages <= 0) return emptyList()
        val trimmed = rangeText.trim()
        if (trimmed.isEmpty()) return (0 until totalPages).toList()

        val result = linkedSetOf<Int>()
        for (part in trimmed.split(",")) {
            val token = part.trim()
            if (token.isEmpty()) continue
            if (token.contains("-")) {
                val bounds = token.split("-")
                val start = bounds.getOrNull(0)?.trim()?.toIntOrNull() ?: continue
                val end = bounds.getOrNull(1)?.trim()?.toIntOrNull() ?: continue
                val lo = min(start, end).coerceIn(1, totalPages)
                val hi = max(start, end).coerceIn(1, totalPages)
                for (p in lo..hi) result.add(p - 1)
            } else {
                val p = token.toIntOrNull() ?: continue
                if (p in 1..totalPages) result.add(p - 1)
            }
        }
        return if (result.isEmpty()) (0 until totalPages).toList() else result.toList()
    }

    fun renderPageForPreview(source: Bitmap, settings: PrintSettings, maxWidthPx: Int = 900): Bitmap {
        val (pageW, pageH) = getTargetPixelDimensions(settings.paperSize, settings.landscape, maxWidthPx)
        val canvasBitmap = Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (settings.colorMode == ColorMode.GRAYSCALE) {
            val cm = ColorMatrix().apply { setSaturation(0f) }
            paint.colorFilter = ColorMatrixColorFilter(cm)
        }

        val margin = if (settings.paperSize.thermalDotsWidth > 0) 0f else pageW * 0.04f
        val availW = pageW - margin * 2
        val availH = pageH - margin * 2

        val srcW = source.width.toFloat()
        val srcH = source.height.toFloat()

        val scale = when (settings.scaleMode) {
            ScaleMode.FIT -> min(availW / srcW, availH / srcH)
            ScaleMode.FILL -> max(availW / srcW, availH / srcH)
            ScaleMode.ACTUAL -> min(1f, min(availW / srcW, availH / srcH))
        }

        val drawW = srcW * scale
        val drawH = srcH * scale
        val left = margin + (availW - drawW) / 2f
        val top = margin + (availH - drawH) / 2f

        val destRect = RectF(left, top, left + drawW, top + drawH)
        canvas.save()
        canvas.clipRect(margin, margin, pageW - margin, pageH - margin)
        canvas.drawBitmap(source, null, destRect, paint)
        canvas.restore()

        return if (settings.colorMode == ColorMode.BW_DITHERED) {
            val dithered = toFloydSteinbergMonochrome(canvasBitmap)
            canvasBitmap.recycle()
            dithered
        } else {
            canvasBitmap
        }
    }

    fun buildPdfBytes(pages: List<Bitmap>, settings: PrintSettings): ByteArray {
        val doc = PdfDocument()
        try {
            val baseW = if (settings.landscape) settings.paperSize.heightPt else settings.paperSize.widthPt
            val baseH = if (settings.landscape) settings.paperSize.widthPt else settings.paperSize.heightPt

            pages.forEachIndexed { idx, bmp ->
                val pageInfo = PdfDocument.PageInfo.Builder(baseW, baseH, idx + 1).create()
                val page = doc.startPage(pageInfo)
                val rendered = renderPageForPreview(bmp, settings, maxWidthPx = baseW * 2)
                val dest = RectF(0f, 0f, baseW.toFloat(), baseH.toFloat())
                page.canvas.drawBitmap(rendered, null, dest, Paint(Paint.FILTER_BITMAP_FLAG))
                rendered.recycle()
                doc.finishPage(page)
            }

            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            return out.toByteArray()
        } finally {
            doc.close()
        }
    }

    fun renderTextToBitmaps(
        text: String,
        fontSizeSp: Float,
        bold: Boolean,
        align: Layout.Alignment,
        thermalWidthPx: Int = 0
    ): List<Bitmap> {
        val isThermal = thermalWidthPx > 0
        val widthPx = if (isThermal) thermalWidthPx else 1240
        val padding = if (isThermal) 12 else 72

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = if (isThermal) fontSizeSp * 1.6f else fontSizeSp * 2.4f
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.MONOSPACE
        }

        val contentWidth = (widthPx - padding * 2).coerceAtLeast(100)
        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, textPaint, contentWidth)
            .setAlignment(align)
            .setLineSpacing(4f, 1.15f)
            .build()

        if (isThermal) {
            val heightPx = (layout.height + padding * 2).coerceAtLeast(80)
            val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            canvas.translate(padding.toFloat(), padding.toFloat())
            layout.draw(canvas)
            return listOf(bmp)
        }

        // Paginate onto A4-ratio pages
        val pageHeight = 1754
        val usableHeight = pageHeight - padding * 2
        val bitmaps = mutableListOf<Bitmap>()
        var yOffset = 0
        while (yOffset < layout.height || bitmaps.isEmpty()) {
            val bmp = Bitmap.createBitmap(widthPx, pageHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            canvas.save()
            canvas.clipRect(padding, padding, widthPx - padding, pageHeight - padding)
            canvas.translate(padding.toFloat(), (padding - yOffset).toFloat())
            layout.draw(canvas)
            canvas.restore()
            bitmaps.add(bmp)
            yOffset += usableHeight
            if (layout.height <= 0) break
        }
        return bitmaps
    }

    fun toFloydSteinbergMonochrome(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = FloatArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            gray[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        val outPixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                val oldVal = gray[idx]
                val newVal = if (oldVal < 128f) 0f else 255f
                val err = oldVal - newVal
                outPixels[idx] = if (newVal == 0f) Color.BLACK else Color.WHITE

                if (x + 1 < w) gray[idx + 1] += err * 7f / 16f
                if (y + 1 < h) {
                    if (x > 0) gray[idx + w - 1] += err * 3f / 16f
                    gray[idx + w] += err * 5f / 16f
                    if (x + 1 < w) gray[idx + w + 1] += err * 1f / 16f
                }
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, w, 0, 0, w, h)
        }
    }

    fun scaleBitmapToWidth(source: Bitmap, targetWidth: Int): Bitmap {
        if (source.width == targetWidth) return source
        val ratio = targetWidth.toFloat() / source.width.toFloat()
        val targetHeight = (source.height * ratio).toInt().coerceAtLeast(1)
        val matrix = Matrix().apply { postScale(ratio, ratio) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun getTargetPixelDimensions(
        paperSize: PaperSize,
        landscape: Boolean,
        maxWidthPx: Int
    ): Pair<Int, Int> {
        if (paperSize.thermalDotsWidth > 0) {
            val w = min(paperSize.thermalDotsWidth, maxWidthPx)
            val h = (w * paperSize.heightPt) / paperSize.widthPt
            return w to h
        }
        val wPt = if (landscape) paperSize.heightPt else paperSize.widthPt
        val hPt = if (landscape) paperSize.widthPt else paperSize.heightPt
        val hPx = (maxWidthPx.toFloat() * hPt / wPt).toInt().coerceAtLeast(100)
        return maxWidthPx to hPx
    }
}
