package com.jetprint.app.print.office

import com.jetprint.core.PrintLogger
import com.jetprint.core.office.TextAlign
import com.jetprint.core.office.Xlsx
import com.jetprint.core.office.XlsxParser
import kotlin.math.max
import kotlin.math.min

/**
 * XLSX 排版：按列宽/行高画网格，超出页高就换页（每页重复表头列字母）。
 * 数字右对齐、文本左对齐、粗体保留；长文本按列宽截断并加省略号（完整内容在导出/日志里可查）。
 */
class XlsxLayout(private val sheet: Xlsx.Sheet, private val log: PrintLogger) {

    private val measurer = TextMeasurer()

    fun layout(widthPx: Int, heightPx: Int): Layout {
        val pages = mutableListOf<LayoutPage>()
        val margin = widthPx * 0.04f
        val fontSize = max(9f, widthPx / 120f)
        val cellPad = fontSize * 0.35f

        // 列宽：Excel 的"字符数"换算成像素（经验系数 0.55*字号）
        val cols = (sheet.maxColumn + 1).coerceAtLeast(1)
        val rawWidths = FloatArray(cols) { c ->
            (sheet.columnWidth(c).toFloat() * fontSize * 0.55f).coerceIn(fontSize * 2f, widthPx * 0.45f)
        }
        val avail = widthPx - margin * 2
        val totalRaw = rawWidths.sum().coerceAtLeast(1f)
        val colScale = if (totalRaw > avail) avail / totalRaw else 1f
        val colX = FloatArray(cols + 1)
        colX[0] = margin
        for (c in 0 until cols) {
            colX[c + 1] = colX[c] + rawWidths[c] * colScale
        }

        val headerH = fontSize * 1.8f
        val bottom = heightPx - margin

        var page = LayoutPage()
        var y = margin
        fun newPage() {
            pages.add(page)
            page = LayoutPage()
            y = margin
        }

        fun drawHeader() {
            var x = colX[0]
            for (c in 0 until cols) {
                val w = colX[c + 1] - colX[c]
                page.ops.add(
                    Op.Box(x, y, x + w, y + headerH, 1f, 0xFF444444.toInt(), 0xFFF0F0F0.toInt())
                )
                val label = XlsxParser.columnName(c)
                val style = Style(fontSize * 0.9f, 0xFF333333.toInt(), bold = true)
                val tw = measurer.width(label, style)
                page.ops.add(Op.Text(x + (w - tw) / 2f, y + headerH * 0.72f, label, style))
                x += w
            }
            y += headerH
        }

        drawHeader()

        for (row in sheet.rows) {
            val rowH = max(row.heightPt.toFloat() * (fontSize / 11f) * 1.35f, fontSize * 1.6f)
            if (y + rowH > bottom) {
                newPage()
                drawHeader()
            }
            var x = colX[0]
            for (c in 0 until cols) {
                val w = colX[c + 1] - colX[c]
                page.ops.add(Op.Box(x, y, x + w, y + rowH, 1f, 0xFF9A9A9A.toInt()))
                x += w
            }
            for (cell in row.cells) {
                if (cell.column >= cols) continue
                val cx = colX[cell.column]
                val cw = colX[cell.column + 1] - cx
                val style = Style(fontSize, cell.color, bold = cell.bold)
                val text = fitText(cell.text, style, cw - cellPad * 2)
                if (text.isEmpty()) continue
                val tw = measurer.width(text, style)
                val tx = when (cell.align) {
                    TextAlign.RIGHT -> cx + cw - cellPad - tw
                    TextAlign.CENTER -> cx + (cw - tw) / 2f
                    else -> cx + cellPad
                }
                page.ops.add(Op.Text(tx, y + rowH * 0.72f, text, style))
            }
            y += rowH
        }
        pages.add(page)
        log.i("XLSX-R", "排版完成：${pages.size} 页，${sheet.rows.size} 行 × $cols 列，字号 ${"%.1f".format(fontSize)}px")
        return Layout(widthPx, heightPx, pages)
    }

    private fun fitText(text: String, style: Style, maxWidth: Float): String {
        if (text.isEmpty() || maxWidth <= 0) return ""
        if (measurer.width(text, style) <= maxWidth) return text
        val ellipsis = "…"
        var end = text.length
        while (end > 1 && measurer.width(text.substring(0, end) + ellipsis, style) > maxWidth) {
            end--
        }
        return if (end <= 1) "" else text.substring(0, end) + ellipsis
    }
}
