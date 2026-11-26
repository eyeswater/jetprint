package com.jetprint.app.print

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.jetprint.core.GrayConverter
import com.jetprint.core.GrayPage
import com.jetprint.core.JobOptions
import com.jetprint.core.PrintLogger

/**
 * 位图 → 1bpp 灰度页。逐行取像素，避免再分配一个整页 int[]（A4@300dpi 要 34 MB）。
 */
object Rendering {

    fun toGrayPage(bitmap: Bitmap, options: JobOptions, log: PrintLogger): GrayPage {
        val w = bitmap.width
        val h = bitmap.height
        val gray = ByteArray(w * h)
        val row = IntArray(w)
        var black = 0
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            val line = GrayConverter.toGray(row, w)
            System.arraycopy(line, 0, gray, y * w, w)
        }
        // 统计一下墨量，便于在日志里判断"是不是白纸"
        for (i in gray.indices step 37) {
            if ((gray[i].toInt() and 0xFF) < options.threshold()) black++
        }
        val sample = gray.size / 37
        log.d("RENDER", "生成灰度页 ${w}×${h}（放大 ×${options.scaleFactor()} → ${h * options.scaleFactor()} 行），" +
                "抽样黑点率 ${if (sample > 0) black * 100 / sample else 0}%")
        return GrayPage(gray, w, h, options)
    }

    /** 空白页：双面打印补页用（全白 = 灰度 0xFF）。 */
    fun blankPage(options: JobOptions): GrayPage {
        val w = options.sheetWidthPx()
        val h = options.sheetHeightPx()
        val gray = ByteArray(w * h)
        java.util.Arrays.fill(gray, 0xFF.toByte())
        log0("RENDER", "生成空白补页 ${w}×${h}")
        return GrayPage(gray, w, h, options)
    }

    private fun log0(tag: String, msg: String) {
        // 补页很少发生，直接用全局日志，避免给 Rendering 增加依赖
        com.jetprint.app.Logs.get().d(tag, msg)
    }

    /**
     * 把一批页合成一张纸（N-up 拼版）。
     * pages 为源文档页索引；只有 1 页时直接整页渲染。
     */
    fun composeSheet(
        source: DocumentSource,
        pages: List<Int>,
        options: JobOptions,
        log: PrintLogger
    ): GrayPage {
        val sheetW = options.sheetWidthPx()
        val sheetH = options.sheetHeightPx()
        if (pages.size <= 1) {
            val single = source.renderPage(pages.firstOrNull() ?: 0, sheetW, sheetH)
            val grayPage = toGrayPage(single, options, log)
            single.recycle()
            return grayPage
        }

        val sheet = Bitmap.createBitmap(sheetW, sheetH, Bitmap.Config.ARGB_8888)
        sheet.eraseColor(Color.WHITE)
        val canvas = Canvas(sheet)
        val cols = options.nUp().cols()
        val rows = options.nUp().rows()
        val cellW = sheetW / cols
        val cellH = sheetH / rows
        pages.forEachIndexed { index, pageIndex ->
            val col = index % cols
            val row = index / cols
            if (row >= rows) return@forEachIndexed
            val cell = source.renderPage(pageIndex, cellW, cellH)
            canvas.drawBitmap(cell, (col * cellW).toFloat(), (row * cellH).toFloat(), null)
            cell.recycle()
        }
        val grayPage = toGrayPage(sheet, options, log)
        sheet.recycle()
        return grayPage
    }
}
