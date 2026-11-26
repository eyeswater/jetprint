package com.jetprint.app.print

import android.content.Context
import android.net.Uri
import com.jetprint.app.Logs
import com.jetprint.app.print.transport.FileTransport
import com.jetprint.app.print.transport.SocketTransport
import com.jetprint.app.print.transport.Transport
import com.jetprint.app.print.transport.TransportOutputStream
import com.jetprint.app.print.transport.UsbTransport
import com.jetprint.core.PageRange
import com.jetprint.core.Pcl5Encoder
import com.jetprint.core.PrintLogger
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 打印主流程：文档 → 逐页渲染 → PCL5 编码 → 传输。
 * 与 UI/Service 解耦，方便单独测试。
 */
object PrintPipeline {

    data class Result(val pages: Int, val bytes: Long, val destination: String)

    fun run(
        context: Context,
        spec: JobSpec,
        log: PrintLogger,
        onProgress: (percent: Int, message: String) -> Unit,
        isCanceled: () -> Boolean = { false }
    ): Result {
        val profile = spec.profile()
        val requested = spec.settings.toJobOptions()
        // 热敏卷：纸张/分辨率/双面/压缩全部按 profile 强制，避免用户设置冲突
        val options = if (profile.pdl() == com.jetprint.core.PrinterProfile.Pdl.ESC_POS) {
            requested.toBuilder()
                .paper(
                    if (profile.rollWidthDots() >= 576) com.jetprint.core.PaperSize.ROLL_80
                    else com.jetprint.core.PaperSize.ROLL_58
                )
                .outputDpi(203)
                .renderDpi(203)
                .duplex(com.jetprint.core.JobOptions.Duplex.SIMPLEX)
                .compression(com.jetprint.core.JobOptions.Compression.NONE)
                .build()
        } else {
            requested
        }
        val usesRoll = profile.pdl() == com.jetprint.core.PrinterProfile.Pdl.ESC_POS
        val range = PageRange.parse(spec.settings.pageRange)
        log.i("PIPE", "任务 ${spec.id}：${spec.fileName} → ${spec.targetName}（机型 ${profile.displayName()} / ${profile.pdlLabel()}）")
        log.i("PIPE", "参数：$options，页码范围=$range")

        val source = DocumentSources.open(context, Uri.parse(spec.uri), spec.mime, spec.fileName, log)
        var transport: Transport? = null
        try {
            source.prepare(options.sheetWidthPx(), options.sheetHeightPx())
            val selectedPages = (0 until source.pageCount).filter { range.contains(it + 1) }
            if (selectedPages.isEmpty()) {
                throw IOException("页码范围 $range 在 ${source.pageCount} 页中没有任何命中")
            }
            val perSheet = options.nUp().perSheet().coerceAtLeast(1)
            val sheetsBase: List<List<Int>> = if (source.pageCount == 1) {
                listOf(selectedPages)
            } else {
                selectedPages.chunked(perSheet)
            }
            // 自动双面：张数为奇数时补一张空白页，让最后一页始终落在正面
            val sheets = ArrayList<List<Int>?>(sheetsBase)
            if (options.duplex() != com.jetprint.core.JobOptions.Duplex.SIMPLEX &&
                options.padToEven() && sheets.size % 2 == 1
            ) {
                sheets.add(null)
                log.i("PIPE", "自动双面：总张数 " + sheetsBase.size + " 为奇数，已补 1 张空白页 → " + sheets.size + " 张")
            }
            log.i(
                "PIPE",
                "源类型=${source.kindLabel} 总页=${source.pageCount} 选中=${selectedPages.size} 张数=${sheets.size}" +
                        " 双面=${options.duplex().label()}"
            )

            transport = createTransport(context, spec, log)
            onProgress(1, "连接打印机")
            transport.open()
            log.i("PIPE", "通道：${transport.description}")

            // 主机型（1020 系）：先灌固件，再发作业
            if (profile.needsFirmware()) {
                if (spec.targetKind == PrinterTarget.Kind.FILE.name) {
                    log.w("PIPE", "导出模式：跳过固件下发（${profile.firmwareName()}）")
                } else {
                    val firmware = FirmwareStore.load(profile.firmwareName())
                    if (firmware == null || firmware.isEmpty()) {
                        throw IOException(
                            "缺少固件 ${profile.firmwareName()}：请在 App 的「固件」区导入，" +
                                    "或用 foo2zjs 的 ./getweb 1020 + arm2hpdl 生成"
                        )
                    }
                    onProgress(2, "下发固件 ${firmware.size / 1024} KB")
                    log.i("ZJS", "下发固件 ${profile.firmwareName()}（${firmware.size} 字节）")
                    transport.write(firmware, 0, firmware.size)
                    log.i("ZJS", "固件已发送，等待打印机重启（1.2s）")
                    Thread.sleep(1200)
                }
            }

            val counting = CountingOutputStream(TransportOutputStream(transport))
            val encoder: com.jetprint.core.PdlEncoder = when (profile.pdl()) {
                com.jetprint.core.PrinterProfile.Pdl.ESC_POS ->
                    com.jetprint.core.EscPosEncoder(counting, profile.rollWidthDots(), profile.cutter(), log)
                com.jetprint.core.PrinterProfile.Pdl.ZJS ->
                    com.jetprint.core.zjs.ZjsEncoder(counting, options, log)
                else -> Pcl5Encoder(counting, options, log)
            }
            encoder.writeHeader()

            sheets.forEachIndexed { index, pages ->
                if (isCanceled()) throw IOException("任务已取消")
                onProgress(
                    2 + (index * 90 / sheets.size),
                    if (pages == null) "补空白页 ${index + 1}/${sheets.size}" else "渲染第 ${index + 1}/${sheets.size} 张"
                )
                val grayPage = if (pages == null) {
                    Rendering.blankPage(options)
                } else {
                    Rendering.composeSheet(source, pages, options, log)
                }
                // 热敏卷：按内容裁掉尾部空白，避免每页都吐一整条纸
                val finalPage = if (usesRoll) {
                    val contentHeight = grayPage.trimmedHeight(options.threshold())
                    if (contentHeight > 0 && contentHeight < grayPage.sourceHeightPx()) {
                        val withMargin = (contentHeight + 24).coerceAtMost(grayPage.sourceHeightPx())
                        log.d("PIPE", "热敏裁切：${grayPage.sourceHeightPx()} 行 → $withMargin 行")
                        grayPage.crop(withMargin)
                    } else {
                        grayPage
                    }
                } else {
                    grayPage
                }
                encoder.writePage(finalPage)
                onProgress(
                    2 + ((index + 1) * 90 / sheets.size),
                    "已送出第 ${index + 1}/${sheets.size} 张"
                )
            }

            encoder.writeTrailer()
            counting.flush()
            transport.close()
            onProgress(100, "完成")

            val result = Result(encoder.pagesWritten(), counting.count(), transport.description)
            log.i("PIPE", "任务完成：${result.pages} 页，${result.bytes} 字节 → ${result.destination}")
            return result
        } catch (t: Throwable) {
            log.e("PIPE", "任务失败", t)
            throw t
        } finally {
            runCatching { transport?.close() }
            runCatching { source.close() }
        }
    }

    private fun createTransport(context: Context, spec: JobSpec, log: PrintLogger): Transport {
        return when (spec.targetKind) {
            PrinterTarget.Kind.NETWORK.name -> {
                val hostPort = spec.targetAddress.split(":")
                val host = hostPort[0]
                val port = hostPort.getOrNull(1)?.toIntOrNull() ?: 9100
                SocketTransport(host, port, log)
            }
            PrinterTarget.Kind.FILE.name -> {
                val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "export")
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val base = spec.fileName.substringBeforeLast('.').ifBlank { "print" }
                    .replace(Regex("[^A-Za-z0-9一-龥_-]"), "_")
                val ext = when (spec.profile().pdl()) {
                    com.jetprint.core.PrinterProfile.Pdl.ZJS -> "zjs"
                    com.jetprint.core.PrinterProfile.Pdl.ESC_POS -> "escpos"
                    else -> "pcl"
                }
                FileTransport(File(dir, "$base-$stamp.$ext"))
            }
            else -> {
                val manager = UsbPrinterFinder.manager(context)
                val device = manager.deviceList.values.firstOrNull { it.deviceName == spec.targetDeviceName }
                    ?: throw IOException("USB 打印机已断开：${spec.targetDeviceName}")
                UsbTransport({ UsbPrinterFinder.openChannel(context, device, log) }, log)
            }
        }
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        private var total = 0L
        fun count(): Long = total
        override fun write(b: Int) {
            delegate.write(b); total++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len); total += len
        }

        override fun flush() {
            delegate.flush()
        }

        override fun close() {
            delegate.close()
        }
    }
}
