package com.printmate.app.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class PrinterRepository(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("printmate_prefs", Context.MODE_PRIVATE)

    fun getSelectedPrinter(): PrinterDevice? {
        val raw = prefs.getString(KEY_SELECTED_PRINTER, null) ?: return null
        return runCatching { PrinterDevice.fromJson(JSONObject(raw)) }.getOrNull()
    }

    fun setSelectedPrinter(printer: PrinterDevice) {
        prefs.edit().putString(KEY_SELECTED_PRINTER, printer.toJson().toString()).apply()
        savePrinter(printer)
    }

    fun getSavedPrinters(): List<PrinterDevice> {
        val raw = prefs.getString(KEY_SAVED_PRINTERS, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { PrinterDevice.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun savePrinter(printer: PrinterDevice) {
        val list = getSavedPrinters().toMutableList()
        val existingIdx = list.indexOfFirst { it.id == printer.id }
        if (existingIdx >= 0) {
            list[existingIdx] = printer
        } else {
            list.add(0, printer)
        }
        val arr = JSONArray()
        list.take(20).forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_SAVED_PRINTERS, arr.toString()).apply()
    }

    fun removeSavedPrinter(printerId: String) {
        val list = getSavedPrinters().filterNot { it.id == printerId }
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_SAVED_PRINTERS, arr.toString()).apply()
        if (getSelectedPrinter()?.id == printerId) {
            prefs.edit().remove(KEY_SELECTED_PRINTER).apply()
        }
    }

    fun getRecentJobs(): List<PrintJobRecord> {
        val raw = prefs.getString(KEY_RECENT_JOBS, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { PrintJobRecord.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    fun addJobRecord(record: PrintJobRecord) {
        val list = getRecentJobs().toMutableList()
        list.add(0, record)
        val arr = JSONArray()
        list.take(30).forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_RECENT_JOBS, arr.toString()).apply()
    }

    fun clearRecentJobs() {
        prefs.edit().remove(KEY_RECENT_JOBS).apply()
    }

    fun getDefaultPaperSize(): PaperSize {
        val name = prefs.getString(KEY_DEFAULT_PAPER_SIZE, PaperSize.A6.name)
        return runCatching { PaperSize.valueOf(name ?: PaperSize.A6.name) }.getOrDefault(PaperSize.A6)
    }

    fun setDefaultPaperSize(paperSize: PaperSize) {
        prefs.edit().putString(KEY_DEFAULT_PAPER_SIZE, paperSize.name).apply()
    }

    fun getDefaultProtocol(): PrinterProtocol {
        val name = prefs.getString(KEY_DEFAULT_PROTOCOL, PrinterProtocol.AUTO.name)
        return runCatching { PrinterProtocol.valueOf(name ?: PrinterProtocol.AUTO.name) }
            .getOrDefault(PrinterProtocol.AUTO)
    }

    fun setDefaultProtocol(protocol: PrinterProtocol) {
        prefs.edit().putString(KEY_DEFAULT_PROTOCOL, protocol.name).apply()
    }

    companion object {
        private const val KEY_SELECTED_PRINTER = "selected_printer"
        private const val KEY_SAVED_PRINTERS = "saved_printers"
        private const val KEY_RECENT_JOBS = "recent_jobs"
        private const val KEY_DEFAULT_PAPER_SIZE = "default_paper_size"
        private const val KEY_DEFAULT_PROTOCOL = "default_protocol"
    }
}
