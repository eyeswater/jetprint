package com.jetprint.app.print.transport

import com.jetprint.core.PrintLogger
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/** 传输通道抽象：USB(OTG) / 网络(9100) / 写文件。 */
interface Transport : Closeable {
    val description: String
    fun open()
    fun write(buffer: ByteArray, offset: Int, length: Int)
}

/** 把 Transport 包成 OutputStream，供 Pcl5Encoder 使用。 */
class TransportOutputStream(private val transport: Transport) : OutputStream() {
    override fun write(b: Int) = transport.write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) = transport.write(b, off, len)
    override fun close() { /* 生命周期由调用方管理 */ }
}

/** 导出为 .pcl 文件：没有打印机时也能验证产物（可拿去 netcat 打到真机）。 */
class FileTransport(private val file: File) : Transport {
    private var stream: OutputStream? = null

    override val description: String get() = "文件 ${file.absolutePath}"

    override fun open() {
        file.parentFile?.mkdirs()
        stream = FileOutputStream(file).buffered(1 shl 16)
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        val s = stream ?: throw IOException("通道未打开")
        s.write(buffer, offset, length)
    }

    override fun close() {
        runCatching { stream?.flush() }
        runCatching { stream?.close() }
        stream = null
    }
}

/** 网络打印：HP JetDirect 的 RAW 9100 端口（P2055dn/x 支持）。 */
class SocketTransport(
    private val host: String,
    private val port: Int,
    private val log: PrintLogger
) : Transport {

    private var socket: Socket? = null
    private var stream: OutputStream? = null

    override val description: String get() = "TCP $host:$port"

    override fun open() {
        val s = Socket()
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(host, port), 8000)
        s.soTimeout = 15000
        socket = s
        stream = s.getOutputStream().buffered(1 shl 16)
        log.i("NET", "已连接 $host:$port")
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        val s = stream ?: throw IOException("SO_KEEPALIVE")
        s.write(buffer, offset, length)
    }

    override fun close() {
        runCatching { stream?.flush() }
        runCatching { stream?.close() }
        runCatching { socket?.close() }
        stream = null
        socket = null
    }
}

/**
 * USB OTG 传输：不 root、不依赖 usblp，直接走 Android USB Host API。
 * 找 bInterfaceClass=7(Printer) 的接口上的 Bulk-OUT 端点，按 16KB 分块 bulkTransfer。
 */
class UsbTransport(
    private val channelFactory: () -> UsbChannel,
    private val log: PrintLogger
) : Transport {

    private var channel: UsbChannel? = null

    override val description: String get() = channel?.describe() ?: "USB"

    override fun open() {
        val ch = channelFactory()
        channel = ch
        log.i("USB", "通道已打开：${ch.describe()}")
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        val ch = channel ?: throw IOException("USB 通道未打开")
        ch.write(buffer, offset, length)
    }

    override fun close() {
        runCatching { channel?.close() }
        channel = null
    }
}

/** 对 UsbDeviceConnection 的薄封装：分块 + 重试 + 计数。 */
interface UsbChannel : Closeable {
    fun describe(): String
    fun write(buffer: ByteArray, offset: Int, length: Int)
}
