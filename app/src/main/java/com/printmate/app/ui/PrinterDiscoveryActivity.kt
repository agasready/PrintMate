package com.printmate.app.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.tabs.TabLayout
import com.printmate.app.R
import com.printmate.app.databinding.ActivityPrinterDiscoveryBinding
import com.printmate.app.databinding.ItemPrinterBinding
import com.printmate.app.discovery.BluetoothPrinterDiscovery
import com.printmate.app.discovery.UsbPrinterDiscovery
import com.printmate.app.discovery.WifiPrinterDiscovery
import com.printmate.app.engine.PrinterTransportManager
import com.printmate.app.model.ConnectionType
import com.printmate.app.model.PrinterDevice
import com.printmate.app.model.PrinterProtocol
import com.printmate.app.model.PrinterRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PrinterDiscoveryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPrinterDiscoveryBinding
    private lateinit var repo: PrinterRepository
    private lateinit var wifiDiscovery: WifiPrinterDiscovery
    private lateinit var usbDiscovery: UsbPrinterDiscovery
    private lateinit var btDiscovery: BluetoothPrinterDiscovery

    private val wifiList = mutableListOf<PrinterDevice>()
    private var currentTab = 0

    private lateinit var adapter: PrinterListAdapter

    private val btPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (currentTab == 2) scanBluetooth()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPrinterDiscoveryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbar.setNavigationOnClickListener { finish() }

        repo = PrinterRepository(this)
        usbDiscovery = UsbPrinterDiscovery(this)
        btDiscovery = BluetoothPrinterDiscovery(this)
        wifiDiscovery = WifiPrinterDiscovery(this) { device ->
            runOnUiThread {
                if (wifiList.none { it.id == device.id }) {
                    wifiList.add(device)
                    if (currentTab == 0) renderWifiList()
                }
            }
        }

        adapter = PrinterListAdapter(
            selectedIdProvider = { repo.getSelectedPrinter()?.id },
            onSelect = { device -> selectPrinter(device) }
        )

        binding.rvPrinters.layoutManager = LinearLayoutManager(this)
        binding.rvPrinters.adapter = adapter

        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                currentTab = tab.position
                refreshCurrentTab()
            }
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {
                refreshCurrentTab()
            }
        })

        binding.btnRescan.setOnClickListener { refreshCurrentTab() }
        binding.fabAddManual.setOnClickListener { showManualIpDialog() }

        refreshCurrentTab()
    }

    override fun onDestroy() {
        super.onDestroy()
        wifiDiscovery.stopDiscovery()
    }

    private fun refreshCurrentTab() {
        wifiDiscovery.stopDiscovery()
        when (currentTab) {
            0 -> {
                binding.fabAddManual.show()
                scanWifi()
            }
            1 -> {
                binding.fabAddManual.hide()
                scanUsb()
            }
            2 -> {
                binding.fabAddManual.hide()
                scanBluetooth()
            }
        }
    }

    private fun scanWifi() {
        wifiList.clear()
        val savedWifi = repo.getSavedPrinters().filter { it.connectionType == ConnectionType.WIFI }
        wifiList.addAll(savedWifi)
        renderWifiList()

        binding.progressScan.visibility = View.VISIBLE
        binding.tvScanStatus.text = "Scanning Wi-Fi network (mDNS / IPP / 9100)..."
        wifiDiscovery.startDiscovery()
    }

    private fun renderWifiList() {
        adapter.submit(wifiList.toList())
        binding.tvEmptyPrinters.visibility = if (wifiList.isEmpty()) View.VISIBLE else View.GONE
        binding.tvEmptyPrinters.text =
            "No Wi-Fi printers discovered yet.\nMake sure your phone & printer are on the same Wi-Fi, or tap 'Add IP Manually'."
    }

    private fun scanUsb() {
        binding.progressScan.visibility = View.GONE
        val devices = usbDiscovery.discoverUsbPrinters()
        binding.tvScanStatus.text = "USB OTG devices detected: ${devices.size}"
        adapter.submit(devices)
        binding.tvEmptyPrinters.visibility = if (devices.isEmpty()) View.VISIBLE else View.GONE
        binding.tvEmptyPrinters.text =
            "No USB printers detected.\nConnect your printer using a USB OTG adapter, then tap Scan."
    }

    private fun scanBluetooth() {
        binding.progressScan.visibility = View.GONE
        if (!btDiscovery.hasBluetoothPermission()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                btPermLauncher.launch(
                    arrayOf(
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_SCAN
                    )
                )
            }
            binding.tvScanStatus.text = "Bluetooth permission required"
            adapter.submit(emptyList())
            binding.tvEmptyPrinters.visibility = View.VISIBLE
            binding.tvEmptyPrinters.text = "Grant Bluetooth permission to list paired printers."
            return
        }

        val devices = btDiscovery.getPairedPrinters()
        binding.tvScanStatus.text = "Paired Bluetooth devices: ${devices.size}"
        adapter.submit(devices)
        binding.tvEmptyPrinters.visibility = if (devices.isEmpty()) View.VISIBLE else View.GONE
        binding.tvEmptyPrinters.text =
            "No paired Bluetooth printers found.\nPair your thermal printer in Android Bluetooth Settings first."
    }

    private fun selectPrinter(device: PrinterDevice) {
        if (device.connectionType == ConnectionType.USB) {
            val usbDev = usbDiscovery.findUsbDevice(device.usbVendorId, device.usbProductId)
            if (usbDev != null && !usbDiscovery.hasPermission(usbDev)) {
                usbDiscovery.requestPermission(usbDev)
                Toast.makeText(this, "Requested USB permission for ${device.name}", Toast.LENGTH_SHORT).show()
            }
        }
        repo.setSelectedPrinter(device)
        Toast.makeText(this, "Selected: ${device.name}", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun showManualIpDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(52, 24, 52, 12)
        }
        val etName = EditText(this).apply { hint = "Printer Name (e.g. Office HP)" }
        val etHost = EditText(this).apply { hint = "IP Address (e.g. 192.168.1.50)" }
        val etPort = EditText(this).apply {
            hint = "Port (631 for IPP, 9100 for Raw)"
            setText("631")
        }
        val etPath = EditText(this).apply {
            hint = "IPP Path (default /ipp/print)"
            setText("/ipp/print")
        }
        val protocols = listOf(
            PrinterProtocol.IPP,
            PrinterProtocol.RAW_9100,
            PrinterProtocol.PCL_RASTER,
            PrinterProtocol.ESCPOS_58MM,
            PrinterProtocol.ESCPOS_80MM
        )
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@PrinterDiscoveryActivity,
                android.R.layout.simple_spinner_dropdown_item,
                protocols.map { it.label }
            )
        }

        container.addView(etName)
        container.addView(etHost)
        container.addView(etPort)
        container.addView(etPath)
        container.addView(spinner)

        AlertDialog.Builder(this)
            .setTitle("Add Wi-Fi / LAN Printer")
            .setView(container)
            .setPositiveButton("Save & Test") { _, _ ->
                val host = etHost.text.toString().trim()
                if (host.isEmpty()) {
                    Toast.makeText(this, "Please enter an IP address", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val protocol = protocols[spinner.selectedItemPosition]
                val defaultPort = if (protocol == PrinterProtocol.IPP) 631 else 9100
                val port = etPort.text.toString().trim().toIntOrNull() ?: defaultPort
                val name = etName.text.toString().trim().ifEmpty { "Wi-Fi Printer ($host)" }
                val path = etPath.text.toString().trim().ifEmpty { "/ipp/print" }

                val device = PrinterDevice(
                    id = "wifi_${host}_${port}_${protocol.name}",
                    name = name,
                    connectionType = ConnectionType.WIFI,
                    protocol = protocol,
                    host = host,
                    port = port,
                    resourcePath = path,
                    subtitle = "$host:$port • ${protocol.label}"
                )
                repo.setSelectedPrinter(device)
                Toast.makeText(this, "Testing connection to $host:$port...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        PrinterTransportManager.testWifiConnection(host, port, protocol, path)
                    }
                    Toast.makeText(
                        this@PrinterDiscoveryActivity,
                        if (res.success) "Connected! ${res.message}" else "Saved (offline): ${res.message}",
                        Toast.LENGTH_LONG
                    ).show()
                    finish()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private class PrinterListAdapter(
        private val selectedIdProvider: () -> String?,
        private val onSelect: (PrinterDevice) -> Unit
    ) : RecyclerView.Adapter<PrinterListAdapter.VH>() {

        private var items: List<PrinterDevice> = emptyList()

        fun submit(list: List<PrinterDevice>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val binding = ItemPrinterBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(binding)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.binding.tvName.text = item.name
            holder.binding.tvSubtitle.text = item.subtitle.ifEmpty { item.displayAddress() }
            holder.binding.ivType.setImageResource(
                when (item.connectionType) {
                    ConnectionType.WIFI -> R.drawable.ic_wifi
                    ConnectionType.USB -> R.drawable.ic_usb
                    ConnectionType.BLUETOOTH -> R.drawable.ic_bluetooth
                }
            )
            val isSelected = item.id == selectedIdProvider()
            holder.binding.tvSelectedBadge.visibility = if (isSelected) View.VISIBLE else View.GONE
            holder.itemView.setOnClickListener { onSelect(item) }
        }

        class VH(val binding: ItemPrinterBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
