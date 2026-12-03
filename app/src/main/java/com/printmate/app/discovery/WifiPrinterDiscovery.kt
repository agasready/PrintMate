package com.printmate.app.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.printmate.app.model.ConnectionType
import com.printmate.app.model.PrinterDevice
import com.printmate.app.model.PrinterProtocol
import java.util.concurrent.ConcurrentHashMap

class WifiPrinterDiscovery(
    context: Context,
    private val onPrinterFound: (PrinterDevice) -> Unit
) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val seenIds = ConcurrentHashMap.newKeySet<String>()

    private val serviceTypes = listOf(
        "_ipp._tcp.",
        "_ipps._tcp.",
        "_pdl-datastream._tcp.",
        "_printer._tcp."
    )

    fun startDiscovery() {
        stopDiscovery()
        seenIds.clear()
        runCatching {
            multicastLock = wifiManager?.createMulticastLock("PrintMateMdnsLock")?.apply {
                setReferenceCounted(true)
                acquire()
            }
        }
        for (serviceType in serviceTypes) {
            val listener = createDiscoveryListener(serviceType)
            activeListeners.add(listener)
            runCatching {
                nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            }
        }
    }

    fun stopDiscovery() {
        activeListeners.forEach { listener ->
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        activeListeners.clear()
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }

    private fun createDiscoveryListener(serviceType: String): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveService(serviceInfo, serviceType)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveService(serviceInfo: NsdServiceInfo, serviceType: String) {
        runCatching {
            nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress ?: return
                    val port = if (info.port > 0) info.port else if (serviceType.contains("pdl")) 9100 else 631
                    val rpBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        info.attributes["rp"]
                    } else null
                    val rawRp = rpBytes?.let { String(it, Charsets.UTF_8) }?.trim()?.trimStart('/') ?: "ipp/print"
                    val resourcePath = "/$rawRp"

                    val protocol = when {
                        serviceType.contains("pdl-datastream") || port == 9100 -> PrinterProtocol.RAW_9100
                        else -> PrinterProtocol.IPP
                    }
                    val id = "wifi_${host}_${port}_${protocol.name}"
                    if (seenIds.add(id)) {
                        val device = PrinterDevice(
                            id = id,
                            name = info.serviceName.ifBlank { "Wi-Fi Printer ($host)" },
                            connectionType = ConnectionType.WIFI,
                            protocol = protocol,
                            host = host,
                            port = port,
                            resourcePath = resourcePath,
                            subtitle = "$host:$port • ${protocol.label}"
                        )
                        onPrinterFound(device)
                    }
                }
            })
        }
    }
}
