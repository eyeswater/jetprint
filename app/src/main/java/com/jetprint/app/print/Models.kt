package com.jetprint.app.print

import com.google.gson.Gson
import com.jetprint.core.JobOptions
import com.jetprint.core.PaperSize
import com.jetprint.core.PrinterProfile

/** 打印目标：USB 打印机、网络打印机，或"只导出 .pcl 文件"用于验证。 */
/**
 * 数据模型集合（全部是可 JSON 化的 data class）：
 *   - [PrinterTarget]：打印目标（USB / 网络 / 导出文件）
 *   - [PrintSettings]：UI 与持久化用的参数 DTO，转成 core 的 [JobOptions]
 *   - [JobRecord]/[JobStatus]：任务历史与运行时状态
 *
 * 为什么不直接用 `JobOptions` 存盘：那是不可变的 Java Builder 对象，
 * Gson 序列化后无法可靠还原；DTO 只做"存/读"，转换集中在 [PrintSettings.toJobOptions]。
 */
data class PrinterTarget(
    val id: String,
    val name: String,
    val kind: Kind,
    val profileId: String = PrinterProfile.HP_LASERJET_P2055D.id(),
    val address: String = "",
    val usbDeviceName: String = "",
    val vendorId: Int = 0,
    val productId: Int = 0
) {
    enum class Kind { USB, NETWORK, FILE }

    fun profile(): PrinterProfile = PrinterProfile.byId(profileId)

    fun describe(): String = when (kind) {
        Kind.USB -> "USB · $usbDeviceName"
        Kind.NETWORK -> "网络 · $address"
        Kind.FILE -> "导出 .pcl 文件"
    }

    companion object {
        const val FILE_TARGET_ID = "file:export"
        val FILE_TARGET = PrinterTarget(
            id = FILE_TARGET_ID,
            name = "导出 .pcl 文件（不打印机）",
            kind = Kind.FILE,
            profileId = PrinterProfile.HP_LASERJET_P2055D.id()
        )
    }
}

/**
 * 可序列化的打印设置（JobOptions 是 core 里的不可变 Java 对象，直接用 Gson 存不住状态，
 * 因此用这个 DTO 做持久化与 UI 绑定，再转成 JobOptions）。
 */
data class PrintSettings(
    val paper: String = PaperSize.A4.name,
    val outputDpi: Int = 600,
    val renderDpi: Int = 300,
    val duplex: String = JobOptions.Duplex.SIMPLEX.name,
    val copies: Int = 1,
    val landscape: Boolean = false,
    val threshold: Int = 150,
    val dither: Boolean = false,
    val nUp: Int = 1,
    val pageRange: String = "all",
    val deltaRow: Boolean = true,
    val padToEven: Boolean = true,
    val photoMode: Boolean = false
) {

    fun toJobOptions(): JobOptions = JobOptions.builder()
        .paper(runCatching { PaperSize.valueOf(paper) }.getOrDefault(PaperSize.A4))
        .outputDpi(outputDpi)
        .renderDpi(renderDpi)
        .duplex(runCatching { JobOptions.Duplex.valueOf(duplex) }.getOrDefault(JobOptions.Duplex.SIMPLEX))
        .copies(copies)
        .orientation(
            if (landscape) JobOptions.Orientation.LANDSCAPE else JobOptions.Orientation.PORTRAIT
        )
        .nUp(
            when (nUp) {
                4 -> JobOptions.NUp.FOUR
                2 -> JobOptions.NUp.TWO
                else -> JobOptions.NUp.ONE
            }
        )
        .threshold(threshold)
        .dither(dither)
        .usePjl(true)
        .compression(
            if (deltaRow) JobOptions.Compression.DELTA_ROW else JobOptions.Compression.NONE
        )
        .padToEven(padToEven)
        .photoMode(photoMode)
        .build()

    companion object {
        private val gson = Gson()

        fun fromJson(json: String?): PrintSettings =
            if (json.isNullOrBlank()) PrintSettings()
            else runCatching { gson.fromJson(json, PrintSettings::class.java) }.getOrDefault(PrintSettings())

        fun toJson(value: PrintSettings): String = gson.toJson(value)
    }
}

/** 任务记录（历史 + 状态展示）。 */
data class JobRecord(
    val id: String,
    val fileName: String,
    val targetName: String,
    val state: String,
    val pages: Int = 0,
    val bytes: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val finishedAt: Long = 0,
    val message: String = "",
    val logPath: String = ""
)

/** 任务运行时状态（通过 JobBus 广播给 UI）。 */
data class JobStatus(
    val id: String,
    val state: JobState,
    val progress: Int = 0,
    val message: String = ""
)

enum class JobState { QUEUED, RENDERING, SENDING, DONE, FAILED }
