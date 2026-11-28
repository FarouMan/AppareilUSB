package com.example.abx.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.abx.core.UsbDeviceSummary
import com.example.abx.core.UsbEndpointInfo
import com.example.abx.core.UsbHostDiagnostics
import com.example.abx.core.UsbInterfaceInfo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class AdbUsbEndpointSelection(
    val device: UsbDevice,
    val usbInterface: UsbInterface,
    val epIn: UsbEndpoint,
    val epOut: UsbEndpoint
)

sealed interface UsbEvent {
    data class Attached(val device: UsbDevice) : UsbEvent
    data class Detached(val device: UsbDevice) : UsbEvent
    data class PermissionResult(val device: UsbDevice?, val granted: Boolean) : UsbEvent
}

class UsbHostController(private val context: Context) {

    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val _diagnostics = MutableStateFlow(scanNow())
    val diagnostics: StateFlow<UsbHostDiagnostics> = _diagnostics.asStateFlow()

    private val _events = MutableSharedFlow<UsbEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<UsbEvent> = _events.asSharedFlow()

    private var registeredReceiver: BroadcastReceiver? = null

    fun startMonitoring() {
        if (registeredReceiver != null) {
            refresh()
            return
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                when (intent.action) {
                    ACTION_USB_PERMISSION -> {
                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        refresh()
                        _events.tryEmit(UsbEvent.PermissionResult(device, granted))
                    }
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                        refresh()
                        if (device != null) _events.tryEmit(UsbEvent.Attached(device))
                    }
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        refresh()
                        if (device != null) _events.tryEmit(UsbEvent.Detached(device))
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        registeredReceiver = receiver
        refresh()
    }

    fun stopMonitoring() {
        registeredReceiver?.let {
            runCatching { context.unregisterReceiver(it) }
            registeredReceiver = null
        }
    }

    fun refresh(): UsbHostDiagnostics {
        val snap = scanNow()
        _diagnostics.value = snap
        return snap
    }

    fun requestPermission(device: UsbDevice) {
        val manager = usbManager ?: return
        val intent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getBroadcast(context, device.deviceId, intent, flags)
        manager.requestPermission(device, pendingIntent)
    }

    fun getUsbManager(): UsbManager? = usbManager

    fun findAdbSelection(device: UsbDevice): AdbUsbEndpointSelection? {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (isAdbInterface(intf)) {
                var epIn: UsbEndpoint? = null
                var epOut: UsbEndpoint? = null
                for (e in 0 until intf.endpointCount) {
                    val ep = intf.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        if (ep.direction == UsbConstants.USB_DIR_IN) epIn = ep
                        else if (ep.direction == UsbConstants.USB_DIR_OUT) epOut = ep
                    }
                }
                if (epIn != null && epOut != null) {
                    return AdbUsbEndpointSelection(device, intf, epIn, epOut)
                }
            }
        }
        return null
    }

    private fun scanNow(): UsbHostDiagnostics {
        val hostSupported = context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
        val manager = usbManager
        val list = if (hostSupported && manager != null) {
            runCatching {
                manager.deviceList.values.map { dev -> summarizeDevice(manager, dev) }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val guidance = when {
            !hostSupported ->
                "Ce matériel/ROM ne déclare pas la fonctionnalité android.hardware.usb.host."
            list.isEmpty() ->
                "Aucun périphérique USB détecté. Sur Redmi Note 11 (MIUI/HyperOS), activez Paramètres > Paramètres supplémentaires > Connexion OTG avant de brancher l'adaptateur."
            list.none { it.isAdbCapable } ->
                "Périphérique(s) USB détecté(s), mais aucune interface ADB (0xFF/0x42/0x01). Activez le débogage USB et passez le téléphone cible en mode Transfert de fichiers (MTP)."
            list.any { it.isAdbCapable && !it.hasPermission } ->
                "Cible ADB détectée ! Accordez la permission USB Android pour ouvrir le transport Bulk."
            else ->
                "Cible(s) ADB prête(s) sur bus USB Host."
        }

        return UsbHostDiagnostics(
            isUsbHostFeatureSupported = hostSupported,
            attachedDevices = list,
            otgGuidanceMessage = guidance
        )
    }

    private fun summarizeDevice(manager: UsbManager, dev: UsbDevice): UsbDeviceSummary {
        val interfaces = (0 until dev.interfaceCount).map { idx ->
            val intf = dev.getInterface(idx)
            val eps = (0 until intf.endpointCount).map { epIdx ->
                val ep = intf.getEndpoint(epIdx)
                UsbEndpointInfo(
                    address = ep.address,
                    directionLabel = if (ep.direction == UsbConstants.USB_DIR_IN) "IN" else "OUT",
                    typeLabel = when (ep.type) {
                        UsbConstants.USB_ENDPOINT_XFER_BULK -> "BULK"
                        UsbConstants.USB_ENDPOINT_XFER_INT -> "INT"
                        UsbConstants.USB_ENDPOINT_XFER_ISOC -> "ISOC"
                        else -> "CTRL"
                    },
                    maxPacketSize = ep.maxPacketSize
                )
            }
            UsbInterfaceInfo(
                id = intf.id,
                interfaceClass = intf.interfaceClass,
                interfaceSubclass = intf.interfaceSubclass,
                interfaceProtocol = intf.interfaceProtocol,
                isAdbInterface = isAdbInterface(intf),
                endpoints = eps
            )
        }
        val hasPerm = runCatching { manager.hasPermission(dev) }.getOrDefault(false)
        val serial = if (hasPerm) runCatching { dev.serialNumber }.getOrNull() else null
        return UsbDeviceSummary(
            deviceId = dev.deviceId,
            deviceName = dev.deviceName,
            vendorId = dev.vendorId,
            productId = dev.productId,
            manufacturerName = dev.manufacturerName,
            productName = dev.productName,
            serialNumber = serial,
            hasPermission = hasPerm,
            isAdbCapable = interfaces.any { it.isAdbInterface },
            interfaces = interfaces,
            rawDevice = dev
        )
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.example.abx.USB_PERMISSION"
        private const val ADB_CLASS = UsbConstants.USB_CLASS_VENDOR_SPEC // 255 / 0xFF
        private const val ADB_SUBCLASS = 0x42 // 66
        private const val ADB_PROTOCOL = 0x01 // 1

        fun isAdbInterface(intf: UsbInterface): Boolean =
            intf.interfaceClass == ADB_CLASS &&
                intf.interfaceSubclass == ADB_SUBCLASS &&
                intf.interfaceProtocol == ADB_PROTOCOL
    }
}
