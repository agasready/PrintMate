package com.printmate.app.model

import org.json.JSONObject

enum class ConnectionType(val label: String) {
    WIFI("Wi-Fi"),
    USB("USB OTG"),
    BLUETOOTH("Bluetooth")
}

enum class PrinterProtocol(val label: String) {
    AUTO("Auto Detect"),
    IPP("IPP / AirPrint (PDF)"),
    RAW_9100("Raw TCP 9100 (PDF/PCL)"),
    PCL_RASTER("PCL Raster (Inkjet/Laser)"),
    ESCPOS_58MM("ESC/POS Thermal 58mm"),
    ESCPOS_80MM("ESC/POS Thermal 80mm"),
    ZPL_A6("ZPL Label A6 (Fast RLE - NokoPrint)"),
    TSPL_A6("TSPL Label A6 (100x150mm)"),
    CPCL_A6("CPCL Label A6 (100x150mm)")
}

data class PrinterDevice(
    val id: String,
    val name: String,
    val connectionType: ConnectionType,
    val protocol: PrinterProtocol = PrinterProtocol.AUTO,
    val host: String = "",
    val port: Int = 631,
    val resourcePath: String = "/ipp/print",
    val usbVendorId: Int = 0,
    val usbProductId: Int = 0,
    val bluetoothAddress: String = "",
    val subtitle: String = ""
) {
    fun displayAddress(): String = when (connectionType) {
        ConnectionType.WIFI -> "$host:$port (${protocol.label})"
        ConnectionType.USB -> subtitle.ifEmpty { "USB VID:%04X PID:%04X".format(usbVendorId, usbProductId) }
        ConnectionType.BLUETOOTH -> bluetoothAddress
    }

    fun effectiveProtocol(): PrinterProtocol {
        if (protocol != PrinterProtocol.AUTO) return protocol
        return when (connectionType) {
            ConnectionType.BLUETOOTH -> PrinterProtocol.ESCPOS_58MM
            ConnectionType.USB -> {
                val lower = name.lowercase()
                if (lower.contains("thermal") || lower.contains("pos") || lower.contains("58") || lower.contains("rpp") || lower.contains("xprinter")) {
                    PrinterProtocol.ESCPOS_58MM
                } else if (lower.contains("80")) {
                    PrinterProtocol.ESCPOS_80MM
                } else {
                    PrinterProtocol.PCL_RASTER
                }
            }
            ConnectionType.WIFI -> {
                if (port == 9100) PrinterProtocol.RAW_9100 else PrinterProtocol.IPP
            }
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("connectionType", connectionType.name)
        put("protocol", protocol.name)
        put("host", host)
        put("port", port)
        put("resourcePath", resourcePath)
        put("usbVendorId", usbVendorId)
        put("usbProductId", usbProductId)
        put("bluetoothAddress", bluetoothAddress)
        put("subtitle", subtitle)
    }

    companion object {
        fun fromJson(obj: JSONObject): PrinterDevice = PrinterDevice(
            id = obj.optString("id"),
            name = obj.optString("name", "Printer"),
            connectionType = runCatching { ConnectionType.valueOf(obj.optString("connectionType")) }
                .getOrDefault(ConnectionType.WIFI),
            protocol = runCatching { PrinterProtocol.valueOf(obj.optString("protocol")) }
                .getOrDefault(PrinterProtocol.AUTO),
            host = obj.optString("host", ""),
            port = obj.optInt("port", 631),
            resourcePath = obj.optString("resourcePath", "/ipp/print"),
            usbVendorId = obj.optInt("usbVendorId", 0),
            usbProductId = obj.optInt("usbProductId", 0),
            bluetoothAddress = obj.optString("bluetoothAddress", ""),
            subtitle = obj.optString("subtitle", "")
        )
    }
}

enum class PaperSize(
    val label: String,
    val widthPt: Int,
    val heightPt: Int,
    val thermalDotsWidth: Int = 0
) {
    A4("A4 (210 x 297 mm)", 595, 842),
    A5("A5 (148 x 210 mm)", 420, 595),
    A6("A6 (105 x 148 mm)", 298, 420),
    LETTER("Letter (8.5 x 11 in)", 612, 792),
    LEGAL("Legal (8.5 x 14 in)", 612, 1008),
    PHOTO_4X6("Photo 4 x 6 in", 288, 432),
    THERMAL_58MM("Thermal 58mm Receipt", 164, 500, 384),
    THERMAL_80MM("Thermal 80mm Receipt", 226, 600, 576),
    THERMAL_A6("Thermal A6 / 100x150mm Label", 284, 425, 800)
}

enum class ColorMode(val label: String) {
    COLOR("Color"),
    GRAYSCALE("Grayscale"),
    BW_DITHERED("B&W Dithered (Crisp)")
}

enum class ScaleMode(val label: String) {
    FIT("Fit to Page"),
    FILL("Fill Page (Crop)"),
    ACTUAL("Actual Size")
}

data class PrintSettings(
    val paperSize: PaperSize = PaperSize.A4,
    val copies: Int = 1,
    val landscape: Boolean = false,
    val colorMode: ColorMode = ColorMode.COLOR,
    val scaleMode: ScaleMode = ScaleMode.FIT,
    val pageRange: String = "",
    val protocolOverride: PrinterProtocol = PrinterProtocol.AUTO,
    val autoCutThermal: Boolean = true
)

data class PrintJobRecord(
    val id: String,
    val title: String,
    val printerName: String,
    val pageCount: Int,
    val copies: Int,
    val timestamp: Long,
    val success: Boolean,
    val message: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("printerName", printerName)
        put("pageCount", pageCount)
        put("copies", copies)
        put("timestamp", timestamp)
        put("success", success)
        put("message", message)
    }

    companion object {
        fun fromJson(obj: JSONObject): PrintJobRecord = PrintJobRecord(
            id = obj.optString("id"),
            title = obj.optString("title", "Document"),
            printerName = obj.optString("printerName", "Printer"),
            pageCount = obj.optInt("pageCount", 1),
            copies = obj.optInt("copies", 1),
            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
            success = obj.optBoolean("success", true),
            message = obj.optString("message", "")
        )
    }
}
