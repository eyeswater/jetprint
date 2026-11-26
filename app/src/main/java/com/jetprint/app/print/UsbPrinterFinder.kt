package com.jetprint.app.print

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import com.jetprint.app.Logs
import com.jetprint.app.print.transport.UsbChannel
import com.jetprint.core.PrintLogger
import com.jetprint.core.PrinterProfile
import java.io.IOException

/**
 * USB 打印机发现与权限管理。
 * 只认 bInterfaceClass = 7（Printer）的设备，所以插 U 盘/键鼠不会被误列。
 */
object UsbPrinterFinder {

    const val ACTION_PERMISSION = "com.jetprint.app.USB_PERMISSION"

    fun manager(context: Context): UsbManager =
        context.getSystemService(Context.USB_SERVICE) as UsbManager

    fun isPrinter(device: UsbDevice): Boolean {
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_PRINTER) {
                return true
            }
        }
        return false
    }

    fun list(context: Context): List<UsbDevice> =
        runCatching { manager(context).deviceList.values.filter { isPrinter(it) } }
            .getOrDefault(emptyList())

    fun toTarget(device: UsbDevice): PrinterTarget = PrinterTarget(
        id = "usb:" + device.deviceName,
        name = buildName(device),
        kind = PrinterTarget.Kind.USB,
        profileId = PrinterProfile.HP_LASERJET_P2055D.id(),
        address = "",
        usbDeviceName = device.deviceName,
        vendorId = device.vendorId,
        productId = device.productId
    )

    private fun buildName(device: UsbDevice): String {
        val vid = String.format("%04X", device.vendorId)
        val pid = String.format("%04X", device.productId)
        val brand = when (device.vendorId) {
            0x03F0 -> "HP"
            0x04B8 -> "Epson"
            0x04A9 -> "Canon"
            0x04F9 -> "Brother"
            else -> "USB"
        }
        return "$brand 打印机 [$vid:$pid]"
    }

    fun hasPermission(context: Context, device: UsbDevice): Boolean =
        runCatching { manager(context).hasPermission(device) }.getOrDefault(false)

    fun requestPermission(context: Context, device: UsbDevice) {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        val intent = Intent(ACTION_PERMISSION).setPackage(context.packageName)
        val pi = PendingIntent.getBroadcast(context, 0, intent, flags)
        Logs.get().i("USB", "请求 USB 权限：${device.deviceName}")
        manager(context).requestPermission(device, pi)
    }

    /** 打开通道：claim Printer 接口、拿 Bulk-OUT 端点。 */
    fun openChannel(context: Context, device: UsbDevice, log: PrintLogger): UsbChannel {
        val manager = manager(context)
        if (!manager.hasPermission(device)) {
            throw IOException("缺少 USB 权限，请先点『授权 USB』")
        }
        val iface: UsbInterface = (0 until device.interfaceCount)
            .map { device.getInterface(it) }
            .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER }
            ?: device.getInterface(0)

        var endpoint: UsbEndpoint? = null
        for (i in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(i)
            if (ep.direction == UsbConstants.USB_DIR_OUT &&
                ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK
            ) {
                endpoint = ep
                break
            }
        }
        val out = endpoint ?: throw IOException("该设备没有 Bulk-OUT 端点，可能不是标准 Printer Class")

        val connection: UsbDeviceConnection = manager.openDevice(device)
            ?: throw IOException("openDevice 返回 null（权限被回收？）")
        if (!connection.claimInterface(iface, true)) {
            connection.close()
            throw IOException("claimInterface 失败，接口可能被系统打印服务占用")
        }
        log.i(
            "USB",
            "接口 id=${iface.id} class=${iface.interfaceClass} 端点=0x${Integer.toHexString(out.address)} " +
                    "maxPacket=${out.maxPacketSize}"
        )
        return UsbBulkChannel(connection, iface, out, log)
    }
}

/** 真正动手写字节的地方：16KB 分块 + 3 次重试。 */
class UsbBulkChannel(
    private val connection: UsbDeviceConnection,
    private val iface: UsbInterface,
    private val endpoint: UsbEndpoint,
    private val log: PrintLogger
) : UsbChannel {

    private var written = 0L

    override fun describe(): String =
        "USB bulk-out addr=0x${Integer.toHexString(endpoint.address)} maxPacket=${endpoint.maxPacketSize}"

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        val chunkSize = 16 * 1024
        var sent = 0
        while (sent < length) {
            val len = minOf(chunkSize, length - sent)
            var tries = 0
            while (true) {
                val n = connection.bulkTransfer(endpoint, buffer, offset + sent, len, 5000)
                if (n == len) {
                    sent += n
                    written += n
                    break
                }
                tries++
                if (tries >= 3) {
                    throw IOException("USB 传输失败：期望 $len 字节，实际 ${if (n < 0) "超时/STALL" else n}（已写 $written 字节）")
                }
                log.w("USB", "本次 bulkTransfer 返回 $n，重试第 $tries 次")
                if (n > 0) {
                    sent += n
                    written += n
                    break
                }
            }
        }
        if (written > 0 && (written % (256L * 1024)) < chunkSize) {
            log.d("USB", "已发送 $written 字节")
        }
    }

    override fun close() {
        runCatching { connection.releaseInterface(iface) }
        runCatching { connection.close() }
        log.i("USB", "通道关闭，本次共写 $written 字节")
    }
}

/** USB 权限回调：系统把结果塞回这个 receiver。 */
class UsbPermissionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UsbPrinterFinder.ACTION_PERMISSION) return
        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
        val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
        Logs.get().i("USB", "权限回调 granted=$granted device=${device?.deviceName}")
        UsbPermissionBus.publish(granted, device?.deviceName ?: "")
    }
}

/** 权限结果总线（UI 订阅）。 */
object UsbPermissionBus {
    @Volatile
    var lastGranted: Boolean? = null
        private set

    private val listeners = mutableListOf<(Boolean, String) -> Unit>()

    fun publish(granted: Boolean, deviceName: String) {
        lastGranted = granted
        listeners.toList().forEach { runCatching { it(granted, deviceName) } }
    }

    fun addListener(listener: (Boolean, String) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (Boolean, String) -> Unit) {
        listeners.remove(listener)
    }
}

