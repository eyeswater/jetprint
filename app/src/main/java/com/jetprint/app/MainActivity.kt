package com.jetprint.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.jetprint.app.data.Prefs
import com.jetprint.app.print.JobBus
import com.jetprint.app.print.JobSpec
import com.jetprint.app.print.JobStore
import com.jetprint.app.print.PrintService
import com.jetprint.app.print.PrintSettings
import com.jetprint.app.print.PrinterTarget
import com.jetprint.app.print.UsbPrinterFinder
import com.jetprint.app.ui.AppRoot
import com.jetprint.app.ui.JetPrintTheme
import java.io.File
import java.util.UUID

/**
 * 应用入口。
 *
 * 职责很薄：初始化存储 → 挂 Compose 界面 → 处理调试用的一次性自动跑单。
 * 真正的打印工作在 [com.jetprint.app.print.PrintService]（前台服务）里完成，
 * 这样切到后台也不会被系统杀掉。
 *
 * 调试入口（仅 debug 包可用）：
 * ```
 * adb shell am start -n <pkg>/com.jetprint.app.MainActivity \
 *   --ez autorun true -e autorun_file /sdcard/.../x.docx
 * ```
 * 目标固定为"导出文件"，用来在没有打印机的情况下验证整条链路。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        JobStore.init(this)
        Prefs.init(this)
        JobBus.refreshHistory()
        Logs.get().i("UI", "MainActivity 启动；检测到 USB 打印机 ${UsbPrinterFinder.list(this).size} 台")

        setContent {
            JetPrintTheme {
                AppRoot()
            }
        }

        handleAutoRun(intent)
    }

    /**
     * 调试用自动跑单：adb shell am start -n <pkg>/<activity> -e autorun_file /sdcard/.../x.docx
     * 目标固定为「导出 .pcl 文件」，这样无需真打印机也能在设备上验证
     * 解析 → 排版 → 光栅 → PCL 编码 → 落盘 的整条链路，并在日志里留下证据。
     */
    private fun handleAutoRun(intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        if (intent?.getBooleanExtra("autorun", false) != true) return
        val path = intent.getStringExtra("autorun_file") ?: return
        val file = File(path)
        if (!file.exists()) {
            Logs.get().e("AUTORUN", "文件不存在：$path")
            return
        }
        val settings = PrintSettings(
            duplex = intent.getStringExtra("autorun_duplex") ?: "SIMPLEX",
            padToEven = intent.getBooleanExtra("autorun_pad", true)
        )
        val spec = JobSpec(
            id = "auto" + UUID.randomUUID().toString().substring(0, 6),
            uri = Uri.fromFile(file).toString(),
            fileName = file.name,
            mime = when (file.extension.lowercase()) {
                "pdf" -> "application/pdf"
                "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                else -> "text/plain"
            },
            targetId = PrinterTarget.FILE_TARGET.id,
            targetName = PrinterTarget.FILE_TARGET.name,
            targetKind = PrinterTarget.Kind.FILE.name,
            targetAddress = "",
            targetDeviceName = "",
            profileId = intent.getStringExtra("autorun_profile")
                ?: if (BuildConfig.IS_1020) com.jetprint.core.PrinterProfile.HP_LASERJET_1020.id()
                else PrinterTarget.FILE_TARGET.profileId,
            settings = settings
        )
        Logs.get().i("AUTORUN", "自动测试：${file.name}（${file.length()} 字节）→ 导出 .pcl")
        PrintService.start(this, spec)
    }
}
