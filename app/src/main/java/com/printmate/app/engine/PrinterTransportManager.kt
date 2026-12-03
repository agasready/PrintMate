package com.printmate.app.engine

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.graphics.Bitmap
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbManager
import com.printmate.app.discovery.UsbPrinterDiscovery
import com.printmate.app.model.ConnectionType
import com.printmate.app.model.PrintSettings
import com.printmate.app.model.PrinterDevice
import com.printmate.app.model.PrinterProtocol
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

object PrinterTransportManager {

    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    data class PrintResult(val success: Boolean, val message: String)

    fun printBitmaps(
        context: Context,
        printer: PrinterDevice,
        pages: List<Bitmap>,
        settings: PrintSettings,
        jobTitle: String
    ): PrintResult {
        if (pages.isEmpty()) return PrintResult(false, "No pages to print")

        val protocol = if (settings.protocolOverride != PrinterProtocol.AUTO) {
            settings.protocolOverride
        } else {
            printer.effectiveProtocol()
        }

        return when (printer.connectionType) {
            ConnectionType.WIFI -> printOverWifi(printer, protocol, pages, settings, jobTitle)
            ConnectionType.USB -> printOverUsb(context, printer, protocol, pages, settings)
            ConnectionType.BLUETOOTH -> printOverBluetooth(context, printer, protocol, pages, settings)
        }
    }

    fun printRawPdfBytes(
        context: Context,
        printer: PrinterDevice,
        pdfBytes: ByteArray,
        jobTitle: String,
        copies: Int = 1
    ): PrintResult {
        return when (printer.connectionType) {
            ConnectionType.WIFI -> {
                val protocol = printer.effectiveProtocol()
                if (protocol == PrinterProtocol.RAW_9100 || printer.port == 9100) {
                    sendTcpRaw(printer.host, printer.port, pdfBytes)
                } else {
                    val res = IppClient.printJob(
                        host = printer.host,
                        port = printer.port,
                        resourcePath = printer.resourcePath,
                        jobName = jobTitle,
                        documentBytes = pdfBytes,
                        copies = copies
                    )
                    PrintResult(res.success, res.message)
                }
            }
            ConnectionType.USB -> sendUsbBytes(context, printer, pdfBytes)
            ConnectionType.BLUETOOTH -> PrintResult(
                false,
                "Bluetooth thermal printers require rasterized pages"
            )
        }
    }

    fun testWifiConnection(host: String, port: Int, protocol: PrinterProtocol, resourcePath: String): PrintResult {
        return if (protocol == PrinterProtocol.IPP) {
            val res = IppClient.testPrinter(host, port, resourcePath)
            PrintResult(res.success, res.message)
        } else {
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(host, port), 5000)
                }
                PrintResult(true, "Connected to $host:$port")
            } catch (e: Exception) {
                PrintResult(false, e.localizedMessage ?: "Cannot connect to $host:$port")
            }
        }
    }

    private fun printOverWifi(
        printer: PrinterDevice,
        protocol: PrinterProtocol,
        pages: List<Bitmap>,
        settings: PrintSettings,
        jobTitle: String
    ): PrintResult {
        return when (protocol) {
            PrinterProtocol.IPP -> {
                val pdfBytes = BitmapProcessor.buildPdfBytes(pages, settings)
                val res = IppClient.printJob(
                    host = printer.host,
                    port = printer.port,
                    resourcePath = printer.resourcePath,
                    jobName = jobTitle,
                    documentBytes = pdfBytes,
                    copies = settings.copies
                )
                PrintResult(res.success, res.message)
            }
            PrinterProtocol.ESCPOS_58MM -> {
                val data = EscPosEncoder.encodeBitmaps(pages, 384, settings.copies, settings.autoCutThermal)
                sendTcpRaw(printer.host, printer.port, data)
            }
            PrinterProtocol.ESCPOS_80MM -> {
                val data = EscPosEncoder.encodeBitmaps(pages, 576, settings.copies, settings.autoCutThermal)
                sendTcpRaw(printer.host, printer.port, data)
            }
            PrinterProtocol.TSPL_A6 -> {
                val data = TsplEncoder.encodeBitmaps(pages, 100, 150, settings.copies)
                sendTcpRaw(printer.host, printer.port, data)
            }
            PrinterProtocol.CPCL_A6 -> {
                val data = CpclEncoder.encodeBitmaps(pages, 800, 1200, settings.copies)
                sendTcpRaw(printer.host, printer.port, data)
            }
            PrinterProtocol.ZPL_A6 -> {
                val data = ZplEncoder.encodeBitmaps(pages, 800, 1200, settings.copies)
                sendTcpRaw(printer.host, printer.port, data)
            }
            PrinterProtocol.PCL_RASTER -> {
                val data = PclEncoder.encodeBitmaps(pages, settings.copies)
                sendTcpRaw(printer.host, printer.port, data)
            }
            else -> {
                // RAW_9100: send PDF bytes (supported by modern LaserJet/Epson/Brother/Canon)
                val pdfBytes = BitmapProcessor.buildPdfBytes(pages, settings)
                sendTcpRaw(printer.host, printer.port, pdfBytes)
            }
        }
    }

    private fun sendTcpRaw(host: String, port: Int, data: ByteArray): PrintResult {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 8000)
                socket.soTimeout = 30000
                socket.getOutputStream().use { out ->
                    out.write(data)
                    out.flush()
                }
            }
            PrintResult(true, "Sent ${data.size / 1024} KB to $host:$port")
        } catch (e: Exception) {
            PrintResult(false, e.localizedMessage ?: "TCP send error")
        }
    }

    private fun printOverUsb(
        context: Context,
        printer: PrinterDevice,
        protocol: PrinterProtocol,
        pages: List<Bitmap>,
        settings: PrintSettings
    ): PrintResult {
        val bytes = when (protocol) {
            PrinterProtocol.ESCPOS_58MM ->
                EscPosEncoder.encodeBitmaps(pages, 384, settings.copies, settings.autoCutThermal)
            PrinterProtocol.ESCPOS_80MM ->
                EscPosEncoder.encodeBitmaps(pages, 576, settings.copies, settings.autoCutThermal)
            PrinterProtocol.TSPL_A6 ->
                TsplEncoder.encodeBitmaps(pages, 100, 150, settings.copies)
            PrinterProtocol.CPCL_A6 ->
                CpclEncoder.encodeBitmaps(pages, 800, 1200, settings.copies)
            PrinterProtocol.ZPL_A6 ->
                ZplEncoder.encodeBitmaps(pages, 800, 1200, settings.copies)
            PrinterProtocol.IPP, PrinterProtocol.RAW_9100 ->
                BitmapProcessor.buildPdfBytes(pages, settings)
            else ->
                PclEncoder.encodeBitmaps(pages, settings.copies)
        }
        return sendUsbBytes(context, printer, bytes)
    }

    private fun sendUsbBytes(context: Context, printer: PrinterDevice, data: ByteArray): PrintResult {
        val usbManager = context.applicationContext.getSystemService(Context.USB_SERVICE) as UsbManager
        val discovery = UsbPrinterDiscovery(context)
        val device = discovery.findUsbDevice(printer.usbVendorId, printer.usbProductId)
            ?: return PrintResult(false, "USB printer disconnected. Please reconnect OTG cable.")

        if (!usbManager.hasPermission(device)) {
            discovery.requestPermission(device)
            return PrintResult(false, "USB permission requested. Tap Allow, then press Print again.")
        }

        // Find printer interface and bulk OUT endpoint
        var targetInterface = if (device.interfaceCount > 0) device.getInterface(0) else null
        var bulkOut: UsbEndpoint? = null

        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                    ep.direction == UsbConstants.USB_DIR_OUT
                ) {
                    targetInterface = iface
                    bulkOut = ep
                    if (iface.interfaceClass == UsbConstants.USB_CLASS_PRINTER) break
                }
            }
            if (bulkOut != null && targetInterface?.interfaceClass == UsbConstants.USB_CLASS_PRINTER) break
        }

        if (targetInterface == null || bulkOut == null) {
            return PrintResult(false, "No USB bulk OUT endpoint found on device.")
        }

        val connection = usbManager.openDevice(device)
            ?: return PrintResult(false, "Failed to open USB device.")

        return try {
            if (!connection.claimInterface(targetInterface, true)) {
                return PrintResult(false, "Could not claim USB printer interface.")
            }
            val chunkSize = 16384
            var offset = 0
            while (offset < data.size) {
                val len = minOf(chunkSize, data.size - offset)
                val chunk = data.copyOfRange(offset, offset + len)
                val transferred = connection.bulkTransfer(bulkOut, chunk, len, 10000)
                if (transferred < 0) {
                    return PrintResult(false, "USB transfer failed at byte $offset")
                }
                offset += transferred
            }
            PrintResult(true, "Printed ${data.size / 1024} KB via USB OTG")
        } catch (e: Exception) {
            PrintResult(false, e.localizedMessage ?: "USB print error")
        } finally {
            runCatching { connection.releaseInterface(targetInterface) }
            runCatching { connection.close() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun printOverBluetooth(
        context: Context,
        printer: PrinterDevice,
        protocol: PrinterProtocol,
        pages: List<Bitmap>,
        settings: PrintSettings
    ): PrintResult {
        // Resolve effective Bluetooth protocol cleanly (respect explicit override, else match paper size)
        val effectiveBtProtocol = when {
            settings.protocolOverride != PrinterProtocol.AUTO -> settings.protocolOverride
            settings.paperSize == com.printmate.app.model.PaperSize.A6 ||
                settings.paperSize == com.printmate.app.model.PaperSize.THERMAL_A6 -> PrinterProtocol.ZPL_A6
            settings.paperSize == com.printmate.app.model.PaperSize.THERMAL_80MM -> PrinterProtocol.ESCPOS_80MM
            else -> protocol
        }

        val manager = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter ?: return PrintResult(false, "Bluetooth not available")
        if (!adapter.isEnabled) return PrintResult(false, "Please enable Bluetooth")

        val btDevice = runCatching { adapter.getRemoteDevice(printer.bluetoothAddress) }.getOrNull()
            ?: return PrintResult(false, "Invalid Bluetooth address: ${printer.bluetoothAddress}")

        var socket: android.bluetooth.BluetoothSocket? = null
        return try {
            runCatching { adapter.cancelDiscovery() }
            val activeSocket = try {
                btDevice.createRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
            } catch (primary: Exception) {
                // Fallback for thermal printers that reject standard SDP UUID lookup
                val fallbackMethod = btDevice.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                (fallbackMethod.invoke(btDevice, 1) as android.bluetooth.BluetoothSocket).also { it.connect() }
            }
            socket = activeSocket
            val out = activeSocket.outputStream
            var totalBytes = 0

            when (effectiveBtProtocol) {
                PrinterProtocol.TSPL_A6 -> {
                    val jobHeader = TsplEncoder.buildJobHeader(100, 150)
                    out.write(jobHeader)
                    out.flush()
                    totalBytes += jobHeader.size
                    for (page in pages) {
                        val pageBytes = TsplEncoder.encodePage(page, 100, 150, settings.copies)
                        writePacedChunks(out, pageBytes)
                        totalBytes += pageBytes.size
                    }
                }
                PrinterProtocol.ZPL_A6 -> {
                    for (page in pages) {
                        val pageBytes = ZplEncoder.encodePage(page, 800, 1200, settings.copies)
                        writePacedChunks(out, pageBytes)
                        totalBytes += pageBytes.size
                    }
                }
                PrinterProtocol.CPCL_A6 -> {
                    val data = CpclEncoder.encodeBitmaps(pages, 800, 1200, settings.copies)
                    writePacedChunks(out, data)
                    totalBytes = data.size
                }
                PrinterProtocol.ESCPOS_80MM -> {
                    val data = EscPosEncoder.encodeBitmaps(pages, 576, settings.copies, settings.autoCutThermal)
                    writePacedChunks(out, data)
                    totalBytes = data.size
                }
                else -> {
                    val data = EscPosEncoder.encodeBitmaps(pages, 384, settings.copies, settings.autoCutThermal)
                    writePacedChunks(out, data)
                    totalBytes = data.size
                }
            }

            out.flush()
            Thread.sleep(350) // Short drain before closing RFCOMM socket
            PrintResult(true, "Printed ${pages.size} page(s) (${totalBytes / 1024} KB) via ${effectiveBtProtocol.label}")
        } catch (e: Exception) {
            PrintResult(false, e.localizedMessage ?: "Bluetooth connection failed")
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun writePacedChunks(out: java.io.OutputStream, data: ByteArray) {
        // Full-speed Bluetooth Classic RFCOMM streaming (hardware credit flow control)
        val chunkSize = 2048
        var offset = 0
        while (offset < data.size) {
            val len = minOf(chunkSize, data.size - offset)
            out.write(data, offset, len)
            offset += len
        }
        out.flush()
    }
}
