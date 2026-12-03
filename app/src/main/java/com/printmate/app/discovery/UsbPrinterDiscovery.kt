package com.printmate.app.discovery

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import com.printmate.app.model.ConnectionType
import com.printmate.app.model.PrinterDevice
import com.printmate.app.model.PrinterProtocol

class UsbPrinterDiscovery(context: Context) {

    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager

    fun discoverUsbPrinters(): List<PrinterDevice> {
        val result = mutableListOf<PrinterDevice>()
        for (device in usbManager.deviceList.values) {
            val isPrinterClass = isPrinterDevice(device)
            val label = buildDeviceName(device)
            val protocol = guessUsbProtocol(label)
            val tag = if (isPrinterClass) "USB Printer Class" else "USB Device (OTG)"
            result.add(
                PrinterDevice(
                    id = "usb_${device.vendorId}_${device.productId}_${device.deviceId}",
                    name = label,
                    connectionType = ConnectionType.USB,
                    protocol = protocol,
                    usbVendorId = device.vendorId,
                    usbProductId = device.productId,
                    subtitle = "$tag • VID:%04X PID:%04X".format(device.vendorId, device.productId)
                )
            )
        }
        return result.sortedByDescending { it.subtitle.startsWith("USB Printer Class") }
    }

    fun findUsbDevice(vendorId: Int, productId: Int): UsbDevice? {
        return usbManager.deviceList.values.firstOrNull {
            it.vendorId == vendorId && it.productId == productId
        }
    }

    fun hasPermission(device: UsbDevice): Boolean = usbManager.hasPermission(device)

    fun requestPermission(device: UsbDevice) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
        val intent = PendingIntent.getBroadcast(
            appContext,
            0,
            Intent(ACTION_USB_PERMISSION),
            flags
        )
        usbManager.requestPermission(device, intent)
    }

    private fun isPrinterDevice(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_PRINTER) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_PRINTER) {
                return true
            }
        }
        return false
    }

    private fun buildDeviceName(device: UsbDevice): String {
        val mfg = device.manufacturerName?.trim().orEmpty()
        val prod = device.productName?.trim().orEmpty()
        val combined = listOf(mfg, prod).filter { it.isNotEmpty() }.joinToString(" ")
        return combined.ifEmpty { "USB Printer (${"%04X:%04X".format(device.vendorId, device.productId)})" }
    }

    private fun guessUsbProtocol(name: String): PrinterProtocol {
        val lower = name.lowercase()
        return when {
            lower.contains("58") || lower.contains("pos") || lower.contains("thermal") || lower.contains("xprinter") || lower.contains("rpp") ->
                PrinterProtocol.ESCPOS_58MM
            lower.contains("80") -> PrinterProtocol.ESCPOS_80MM
            else -> PrinterProtocol.PCL_RASTER
        }
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.printmate.app.USB_PERMISSION"
    }
}
