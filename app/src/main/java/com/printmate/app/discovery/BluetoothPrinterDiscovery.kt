package com.printmate.app.discovery

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.printmate.app.model.ConnectionType
import com.printmate.app.model.PrinterDevice
import com.printmate.app.model.PrinterProtocol

class BluetoothPrinterDiscovery(context: Context) {

    private val appContext = context.applicationContext

    fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun getPairedPrinters(): List<PrinterDevice> {
        if (!hasBluetoothPermission()) return emptyList()
        val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()

        return adapter.bondedDevices.orEmpty().map { bt ->
            val name = bt.name?.trim().takeUnless { it.isNullOrEmpty() } ?: "Bluetooth Device"
            val isImaging = bt.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.IMAGING
            val lower = name.lowercase()
            val protocol = when {
                lower.contains("420") || lower.contains("460") || lower.contains("470") || lower.contains("490") ->
                    PrinterProtocol.ZPL_A6
                lower.contains("80") -> PrinterProtocol.ESCPOS_80MM
                else -> PrinterProtocol.AUTO
            }
            PrinterDevice(
                id = "bt_${bt.address}",
                name = name,
                connectionType = ConnectionType.BLUETOOTH,
                protocol = protocol,
                bluetoothAddress = bt.address,
                subtitle = (if (isImaging) "Paired Printer • " else "Paired BT • ") + bt.address
            )
        }.sortedByDescending { it.subtitle.startsWith("Paired Printer") }
    }
}
