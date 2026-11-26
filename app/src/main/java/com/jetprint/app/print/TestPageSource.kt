package com.jetprint.app.print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.jetprint.core.PrintLogger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 内置自检页：不用选文件就能验证"手机 → OTG → P2055d"整条链路。
 * 画的内容刻意覆盖：细线（1/2/4/8px）、灰度渐变、表格对齐、小字可读性、四角定位标记。
 */
class TestPageSource(
    private val context: Context,
    private val log: PrintLogger
) : DocumentSource {

    override val pageCount: Int = 1

    override val kindLabel: String = "内置自检页"

    override fun renderPage(index: Int, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        val margin = width * 0.05f

        // 四角定位标记：打印偏移/缩放一眼可见
        val mark = width * 0.02f
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = width / 600f
        listOf(
            0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f
        ).forEach { (fx, fy) ->
            val cx = margin + (width - margin * 2) * fx
            val cy = margin + (height - margin * 2) * fy
            canvas.drawLine(cx - mark, cy, cx + mark, cy, ink)
            canvas.drawLine(cx, cy - mark, cx, cy + mark, ink)
        }

        // 外框
        ink.strokeWidth = width / 400f
        canvas.drawRect(margin, margin, width - margin, height - margin, ink)

        var y = margin + height * 0.06f
        ink.style = Paint.Style.FILL
        ink.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        ink.textSize = height * 0.030f
        canvas.drawText("JetPrint 自检页", margin + width * 0.02f, y, ink)

        y += height * 0.035f
        ink.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        ink.textSize = height * 0.016f
        val lines = listOf(
            "目标机型：HP LaserJet P2055d（PCL5c）",
            "输出：600 dpi 光栅 · 纸张 A4 · 由手机 OTG 直连发送",
            "生成时间：" + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()),
            "设备：" + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL +
                    " · Android " + android.os.Build.VERSION.RELEASE
        )
        lines.forEach { line ->
            canvas.drawText(line, margin + width * 0.02f, y, ink)
            y += height * 0.022f
        }

        // 灰度渐变
        y += height * 0.02f
        canvas.drawText("灰度 16 级（判断二值化/抖动是否正常）", margin + width * 0.02f, y, ink)
        y += height * 0.012f
        val barH = height * 0.045f
        val barW = (width - margin * 2 - width * 0.04f) / 16f
        for (i in 0 until 16) {
            val v = 255 - i * 17
            ink.color = Color.rgb(v, v, v)
            canvas.drawRect(
                margin + width * 0.02f + i * barW, y,
                margin + width * 0.02f + (i + 1) * barW, y + barH, ink
            )
        }
        ink.color = Color.BLACK
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = width / 1200f
        canvas.drawRect(margin + width * 0.02f, y, margin + width * 0.02f + 16 * barW, y + barH, ink)
        ink.style = Paint.Style.FILL
        y += barH + height * 0.03f

        // 线宽阶梯
        canvas.drawText("线宽 1 / 2 / 4 / 8 px（判断有没有丢行）", margin + width * 0.02f, y, ink)
        y += height * 0.012f
        intArrayOf(1, 2, 4, 8).forEachIndexed { i, w ->
            ink.style = Paint.Style.STROKE
            ink.strokeWidth = w * (width / 2480f).coerceAtLeast(1f)
            val ly = y + i * height * 0.018f
            canvas.drawLine(margin + width * 0.02f, ly, width - margin - width * 0.02f, ly, ink)
        }
        ink.style = Paint.Style.FILL
        y += height * 0.09f

        // 表格
        val cols = 4
        val rows = 3
        val cellW = (width - margin * 2 - width * 0.04f) / cols
        val cellH = height * 0.020f
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = width / 1200f
        for (r in 0..rows) {
            canvas.drawLine(
                margin + width * 0.02f, y + r * cellH,
                margin + width * 0.02f + cols * cellW, y + r * cellH, ink
            )
        }
        for (c in 0..cols) {
            canvas.drawLine(
                margin + width * 0.02f + c * cellW, y,
                margin + width * 0.02f + c * cellW, y + rows * cellH, ink
            )
        }
        ink.style = Paint.Style.FILL
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                canvas.drawText(
                    "R${r}C$c",
                    margin + width * 0.03f + c * cellW,
                    y + cellH * 0.7f + r * cellH,
                    ink
                )
            }
        }
        y += rows * cellH + height * 0.03f

        // 小字
        ink.textSize = height * 0.008f
        repeat(3) { i ->
            canvas.drawText(
                "小字测试 0123456789 — 300dpi 渲染后 2 倍放大到 600dpi，用于检查文字边缘是否可辨认。",
                margin + width * 0.02f, y + i * height * 0.014f, ink
            )
        }

        ink.textSize = height * 0.009f
        canvas.drawText(
            "JetPrint · 本页由 App 本地绘制与编码，不经过任何服务器",
            margin + width * 0.02f, height - margin - height * 0.02f, ink
        )

        log.i("TEST", "内置自检页渲染完成 ${width}×${height}")
        return bitmap
    }

    override fun close() { /* nothing */ }
}
