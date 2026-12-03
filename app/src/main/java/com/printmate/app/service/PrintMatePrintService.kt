package com.printmate.app.service

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import com.printmate.app.engine.PrinterTransportManager
import com.printmate.app.model.ConnectionType
import com.printmate.app.model.PrintJobRecord
import com.printmate.app.model.PrintSettings
import com.printmate.app.model.PrinterDevice
import com.printmate.app.model.PrinterRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID

/**
 * Android System PrintService allowing users to print directly from Chrome,
 * WhatsApp, Gallery, Docs, and any other Android app via PrintMate.
 */
class PrintMatePrintService : PrintService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var repo: PrinterRepository

    override fun onCreate() {
        super.onCreate()
        repo = PrinterRepository(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession {
        return object : PrinterDiscoverySession() {
            override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>) {
                val saved = repo.getSavedPrinters()
                val infos = saved.map { toSystemPrinterInfo(it) }
                if (infos.isNotEmpty()) addPrinters(infos)
            }

            override fun onStopPrinterDiscovery() {}

            override fun onValidatePrinters(printerIds: MutableList<PrinterId>) {}

            override fun onStartPrinterStateTracking(printerId: PrinterId) {
                val device = repo.getSavedPrinters().firstOrNull { it.id == printerId.localId } ?: return
                addPrinters(listOf(toSystemPrinterInfo(device)))
            }

            override fun onStopPrinterStateTracking(printerId: PrinterId) {}

            override fun onDestroy() {}
        }
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        printJob.cancel()
    }

    override fun onPrintJobQueued(printJob: PrintJob) {
        val localId = printJob.info.printerId?.localId
        val printer = repo.getSavedPrinters().firstOrNull { it.id == localId }
            ?: repo.getSelectedPrinter()

        if (printer == null) {
            printJob.fail("No PrintMate printer configured. Open PrintMate to select a printer.")
            return
        }

        val dataFd = printJob.document.data
        if (dataFd == null) {
            printJob.fail("Empty print document")
            return
        }

        printJob.start()
        val jobTitle = printJob.info.label?.ifBlank { "System Print Job" } ?: "System Print Job"
        val copies = printJob.info.copies.coerceAtLeast(1)

        // Copy PDF data to temp file before handing to background coroutine
        val tempPdf = File(cacheDir, "sysprint_${System.currentTimeMillis()}.pdf")
        try {
            FileInputStream(dataFd.fileDescriptor).use { input ->
                FileOutputStream(tempPdf).use { output ->
                    input.copyTo(output)
                }
            }
        } catch (e: Exception) {
            printJob.fail("Failed to read print document: ${e.localizedMessage}")
            return
        } finally {
            runCatching { dataFd.close() }
        }

        serviceScope.launch {
            val result = try {
                if (printer.connectionType == ConnectionType.WIFI) {
                    val pdfBytes = tempPdf.readBytes()
                    PrinterTransportManager.printRawPdfBytes(
                        context = this@PrintMatePrintService,
                        printer = printer,
                        pdfBytes = pdfBytes,
                        jobTitle = jobTitle,
                        copies = copies
                    )
                } else {
                    val bitmaps = renderPdfFileToBitmaps(tempPdf)
                    try {
                        PrinterTransportManager.printBitmaps(
                            context = this@PrintMatePrintService,
                            printer = printer,
                            pages = bitmaps,
                            settings = PrintSettings(copies = copies),
                            jobTitle = jobTitle
                        )
                    } finally {
                        bitmaps.forEach { if (!it.isRecycled) it.recycle() }
                    }
                }
            } finally {
                tempPdf.delete()
            }

            repo.addJobRecord(
                PrintJobRecord(
                    id = UUID.randomUUID().toString(),
                    title = jobTitle,
                    printerName = printer.name,
                    pageCount = 1,
                    copies = copies,
                    timestamp = System.currentTimeMillis(),
                    success = result.success,
                    message = result.message
                )
            )

            withContext(Dispatchers.Main) {
                if (result.success) {
                    printJob.complete()
                } else {
                    printJob.fail(result.message)
                }
            }
        }
    }

    private fun renderPdfFileToBitmaps(file: File): List<Bitmap> {
        val out = mutableListOf<Bitmap>()
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                for (i in 0 until minOf(renderer.pageCount, 30)) {
                    renderer.openPage(i).use { page ->
                        val bmp = Bitmap.createBitmap(
                            (page.width * 2).coerceIn(384, 1600),
                            (page.height * 2).coerceIn(384, 2200),
                            Bitmap.Config.ARGB_8888
                        )
                        val canvas = Canvas(bmp)
                        canvas.drawColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        out.add(bmp)
                    }
                }
            }
        }
        return out
    }

    private fun toSystemPrinterInfo(device: PrinterDevice): PrinterInfo {
        val printerId = generatePrinterId(device.id)
        val caps = PrinterCapabilitiesInfo.Builder(printerId)
            .addMediaSize(PrintAttributes.MediaSize.ISO_A6, true)
            .addMediaSize(PrintAttributes.MediaSize.ISO_A4, false)
            .addMediaSize(PrintAttributes.MediaSize.ISO_A5, false)
            .addMediaSize(PrintAttributes.MediaSize.NA_LETTER, false)
            .addMediaSize(PrintAttributes.MediaSize.NA_INDEX_4X6, false)
            .addResolution(PrintAttributes.Resolution("300dpi", "300 DPI", 300, 300), true)
            .setColorModes(
                PrintAttributes.COLOR_MODE_COLOR or PrintAttributes.COLOR_MODE_MONOCHROME,
                PrintAttributes.COLOR_MODE_COLOR
            )
            .build()

        return PrinterInfo.Builder(printerId, device.name, PrinterInfo.STATUS_IDLE)
            .setDescription("${device.connectionType.label} • ${device.displayAddress()}")
            .setCapabilities(caps)
            .build()
    }
}
