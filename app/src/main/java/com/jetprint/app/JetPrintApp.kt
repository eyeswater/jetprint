package com.jetprint.app

import android.app.Application
import android.content.Context
import com.jetprint.app.data.Prefs
import com.jetprint.core.FilePrintLogger
import com.jetprint.core.NullLogger
import com.jetprint.core.PrintLogger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * JetPrint 全局入口：初始化日志系统与设置。
 * 日志落盘在 /data/data/<pkg>/files/logs/，可在 App 内「日志」页查看并分享。
 */
class JetPrintApp : Application() {

    override fun onCreate() {
        super.onCreate()
        Logs.init(this)
        Prefs.init(this)
        com.jetprint.app.print.FirmwareStore.init(this)
        com.jetprint.app.print.JobStore.init(this)
        Logs.get().i(
            "APP",
            "JetPrint 启动 · version=1.1 · flavor=${if (BuildConfig.IS_1020) "p1020" else "standard"}" +
                    " · android=${android.os.Build.VERSION.SDK_INT} · device=${android.os.Build.MODEL}"
        )
    }
}

/** 日志门面：一份全局日志 + 每个任务一份独立日志。 */
object Logs {

    private var logger: PrintLogger = NullLogger.INSTANCE
    private var dir: File = File("/tmp")

    fun init(context: Context) {
        dir = File(context.filesDir, "logs").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        logger = try {
            FilePrintLogger(File(dir, "jetprint-$stamp.log"))
        } catch (t: Throwable) {
            NullLogger.INSTANCE
        }
    }

    fun get(): PrintLogger = logger

    fun logDir(): File = dir

    /** 每个打印任务单独一份日志，便于"只发某个任务的日志"给人排查。 */
    fun newJobLogger(jobId: String): PrintLogger {
        return try {
            val f = FilePrintLogger(File(dir, "job-$jobId.log"))
            f.banner("打印任务 $jobId")
            f
        } catch (t: Throwable) {
            logger.w("LOG", "创建任务日志失败，回退到全局日志", t)
            logger
        }
    }

    fun listLogs(): List<File> =
        dir.listFiles()?.filter { it.isFile && it.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun readLog(file: File, maxChars: Int = 200_000): String {
        if (!file.exists()) return ""
        val text = file.readText()
        return if (text.length <= maxChars) text else text.takeLast(maxChars)
    }

    fun clearAll() {
        listLogs().forEach { runCatching { it.delete() } }
        get().i("LOG", "已清空日志")
    }
}
