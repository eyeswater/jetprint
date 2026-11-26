package com.jetprint.app.print

import android.content.Context
import android.net.Uri
import com.jetprint.app.Logs
import java.io.File

/**
 * 主机型打印机（HP 1020 系）的固件仓库。
 *
 * 为什么需要它：1020/1018/1005/1000 出厂只带一个"接收固件"的引导程序，
 * 每次上电后必须先由主机把 sihpXXXX.dl（HP 的下载格式，foo2zjs 的 arm2hpdl 从 .img 转出）
 * 灌进打印机，它才会变成一台打印机。
 *
 * 本项目**不分发**这个固件（属于 HP 的版权物），只在用户导入后存到应用私有目录。
 * 获取方式：`./getweb 1020` 得到 sihp1020.img，再 `./arm2hpdl sihp1020.img > sihp1020.dl`。
 */
object FirmwareStore {

    private lateinit var dir: File

    fun init(context: Context) {
        dir = File(context.filesDir, "firmware").apply { mkdirs() }
    }

    fun dir(): File = dir

    fun fileFor(name: String): File = File(dir, name)

    fun isReady(name: String): Boolean = fileFor(name).let { it.exists() && it.length() > 0 }

    fun sizeOf(name: String): Long = fileFor(name).let { if (it.exists()) it.length() else 0L }

    fun load(name: String): ByteArray? = runCatching {
        fileFor(name).takeIf { it.exists() }?.readBytes()
    }.getOrNull()

    /** 从 SAF 选择的文件复制成目标固件名，返回落地文件。 */
    fun import(context: Context, uri: Uri, targetName: String): File {
        val dst = fileFor(targetName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            dst.outputStream().use { output -> input.copyTo(output) }
        } ?: error("无法读取所选文件")
        Logs.get().i("FW", "固件已导入：${dst.name}（${dst.length()} 字节）")
        return dst
    }

    fun list(): List<File> = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: emptyList()

    fun delete(name: String) {
        fileFor(name).delete()
        Logs.get().w("FW", "固件已删除：$name")
    }
}
