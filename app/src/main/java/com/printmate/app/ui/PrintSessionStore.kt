package com.printmate.app.ui

import android.graphics.Bitmap
import com.printmate.app.model.PaperSize

/**
 * Holds the active document bitmaps in memory when launching PrintPreviewActivity
 * to avoid Android Binder TransactionTooLargeException.
 */
object PrintSessionStore {
    var jobTitle: String = "Document"
    var sourceBitmaps: List<Bitmap> = emptyList()
    var suggestedPaperSize: PaperSize? = null

    fun setPages(title: String, bitmaps: List<Bitmap>, paperSize: PaperSize? = null) {
        clear()
        jobTitle = title
        sourceBitmaps = bitmaps
        suggestedPaperSize = paperSize
    }

    fun clear() {
        sourceBitmaps.forEach {
            if (!it.isRecycled) it.recycle()
        }
        sourceBitmaps = emptyList()
        suggestedPaperSize = null
    }
}
