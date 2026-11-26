package com.jetprint.app.print.office

import android.graphics.BitmapFactory
import com.jetprint.core.PrintLogger
import com.jetprint.core.office.Docx
import com.jetprint.core.office.TextAlign
import kotlin.math.max
import kotlin.math.min

/**
 * DOCX 排版：段落换行、表格、图片、分页。
 *
 * 字体策略：文档里的字体名（宋体/Calibri…）在手机上不一定存在，统一落到系统默认字体，
 * 只保留字号/粗体/斜体/颜色。这会带来行宽与原文档略有差异（正文字数相同但换行点可能不同），
 * 属于"能看到内容、版式近似"的取舍，见 docs/OFFICE-NOTES.md。
 */
class DocxLayout(private val doc: Docx.Document, private val log: PrintLogger) {

    private val measurer = TextMeasurer()
    private val pages = mutableListOf<LayoutPage>()
    private var current = LayoutPage()
    private var y = 0f

    private var left = 0f
    private var right = 0f
    private var top = 0f
    private var bottom = 0f
    private var scale = 1f
    private var sheetW = 0
    private var sheetH = 0

    private data class Tok(val text: String, val style: Style, val width: Float)
    private data class Line(val toks: List<Tok>, val width: Float, val height: Float)

    fun layout(widthPx: Int, heightPx: Int): Layout {
        sheetW = widthPx
        sheetH = heightPx
        scale = widthPx / doc.pageWidthPt.toFloat()
        val mt = doc.marginTopPt.toFloat() * scale
        val mb = doc.marginBottomPt.toFloat() * scale
        left = doc.marginLeftPt.toFloat() * scale
        right = widthPx - doc.marginRightPt.toFloat() * scale
        top = if (mt < heightPx * 0.2f) mt else heightPx * 0.05f
        bottom = if (mb < heightPx * 0.2f) heightPx - mb else heightPx * 0.95f
        if (right - left < 100f) {
            left = widthPx * 0.06f
            right = widthPx * 0.94f
        }

        pages.clear()
        current = LayoutPage()
        y = top

        for (block in doc.blocks) {
            when (block.type) {
                Docx.Block.Type.PAGE_BREAK -> newPage()
                Docx.Block.Type.PARAGRAPH -> layoutParagraph(block.paragraph)
                Docx.Block.Type.TABLE -> layoutTable(block.table)
                Docx.Block.Type.IMAGE -> layoutImage(block.image ?: ByteArray(0), block.imageWidthPt, block.imageHeightPt)
            }
        }
        if (current.ops.isNotEmpty() || pages.isEmpty()) {
            pages.add(current)
        }
        log.i("DOCX-R", "排版完成：${pages.size} 页，页面 ${widthPx}×$heightPx，缩放 ${"%.3f".format(scale)} px/pt")
        return Layout(widthPx, heightPx, pages)
    }

    private fun newPage() {
        pages.add(current)
        current = LayoutPage()
        y = top
    }

    // ---------------- 段落 ----------------

    private fun layoutParagraph(p: Docx.Paragraph) {
        val indent = p.indentLeftPt.toFloat() * scale + if (p.listItem) 18f * scale else 0f
        val availW = (right - left - indent).coerceAtLeast(50f)
        val lines = wrapParagraph(p, availW, p.headingLevel)
        if (lines.isEmpty() && !p.runs.any { it.isImage }) {
            y += 12f
            return
        }
        y += (p.spaceBeforePt.toFloat() * scale)
        if (p.listItem) {
            val bulletSize = (lines.firstOrNull()?.toks?.firstOrNull()?.style?.size ?: (11f * scale))
            current.ops.add(Op.Text(left + 2f * scale, y + bulletSize * 1.05f, "•", Style(bulletSize)))
        }
        for (line in lines) {
            if (y + line.height > bottom) {
                newPage()
            }
            drawLine(line.toks, indent, availW, p.align)
        }
        y += (p.spaceAfterPt.toFloat() * scale)
        // 段落内的图片按块级处理
        for (run in p.runs) {
            if (run.isImage && run.image != null) {
                layoutImage(run.image, run.imageWidthPt, run.imageHeightPt)
            }
        }
    }

    private fun drawLine(toks: List<Tok>, indent: Float, availW: Float, align: TextAlign) {
        if (toks.isEmpty()) return
        val total = toks.sumOf { it.width.toDouble() }.toFloat()
        val height = toks.maxOf { it.style.size } * 1.3f
        var x = left + indent
        when (align) {
            TextAlign.CENTER -> x += (availW - total) / 2f
            TextAlign.RIGHT -> x += (availW - total)
            else -> Unit
        }
        val baseline = y + height * 0.8f
        for (t in toks) {
            current.ops.add(Op.Text(x, baseline, t.text, t.style))
            x += t.width
        }
        y += height
    }

    private fun wrapParagraph(p: Docx.Paragraph, availW: Float, headingLevel: Int): List<Line> {
        val lines = mutableListOf<Line>()
        var toks = mutableListOf<Tok>()
        var width = 0f
        var height = 0f

        fun flush() {
            if (toks.isNotEmpty()) {
                lines.add(Line(toks, width, height))
                toks = mutableListOf()
                width = 0f
                height = 0f
            }
        }

        for (run in p.runs) {
            if (run.isImage) continue
            val style = styleOf(run, headingLevel)
            val text = run.text
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                if (ch == '\n') {
                    flush()
                    i++
                    continue
                }
                var j = i + 1
                if (!measurer.isBreakable(ch) && ch != ' ') {
                    while (j < text.length && !measurer.isBreakable(text[j]) && text[j] != '\n') {
                        j++
                    }
                }
                val token = text.substring(i, j)
                var w = measurer.width(token, style)
                if (w > availW) {
                    // 超长单词：退化为逐字断行
                    var acc = StringBuilder()
                    for (c in token) {
                        val candidate = acc.toString() + c
                        if (measurer.width(candidate, style) > availW && acc.isNotEmpty()) {
                            toks.add(Tok(acc.toString(), style, measurer.width(acc.toString(), style)))
                            width += toks.last().width
                            height = max(height, measurer.lineHeight(style))
                            flush()
                            acc = StringBuilder().append(c)
                        } else {
                            acc.append(c)
                        }
                    }
                    if (acc.isNotEmpty()) {
                        val w2 = measurer.width(acc.toString(), style)
                        toks.add(Tok(acc.toString(), style, w2))
                        width += w2
                        height = max(height, measurer.lineHeight(style))
                    }
                    i = j
                    continue
                }
                if (width + w > availW && toks.isNotEmpty()) {
                    flush()
                }
                // 行首空格丢弃，避免悬挂
                if (toks.isEmpty() && token.isBlank()) {
                    i = j
                    continue
                }
                toks.add(Tok(token, style, w))
                width += w
                height = max(height, measurer.lineHeight(style))
                i = j
            }
        }
        flush()
        return lines
    }

    private fun styleOf(run: Docx.Run, headingLevel: Int): Style {
        val base = run.sizePt.toFloat().coerceIn(4f, 96f) * scale
        val size = if (headingLevel > 0) max(base, headingSize(headingLevel) * scale) else base
        return Style(
            size = size,
            color = run.color,
            bold = run.bold || headingLevel > 0,
            italic = run.italic,
            underline = run.underline
        )
    }

    private fun headingSize(level: Int): Float = when (level) {
        1 -> 20f
        2 -> 17f
        3 -> 15f
        4 -> 13.5f
        5 -> 12f
        else -> 11f
    }

    // ---------------- 表格 ----------------

    private fun layoutTable(table: Docx.Table) {
        if (table.rows.isEmpty()) return
        val cols = table.rows.maxOf { it.cells.size }.coerceAtLeast(1)
        val colW = (right - left) / cols
        val pad = 4f * scale

        for (row in table.rows) {
            val cellLines = row.cells.map { cell ->
                cell.paragraphs.flatMap { p -> wrapParagraph(p, colW - pad * 2, 0) }
            }
            val rowH = cellLines.maxOfOrNull { lines ->
                lines.sumOf { it.height.toDouble() }.toFloat() + pad * 2
            } ?: (14f * scale)

            if (y + rowH > bottom) {
                newPage()
            }
            var x = left
            for (i in 0 until cols) {
                val lines = cellLines.getOrNull(i) ?: emptyList()
                current.ops.add(
                    Op.Box(x, y, x + colW, y + rowH, strokeWidth = max(1f, scale * 0.5f))
                )
                var ty = y + pad
                for (line in lines) {
                    var tx = x + pad
                    if (ty + line.height > y + rowH - pad) break
                    for (t in line.toks) {
                        current.ops.add(Op.Text(tx, ty + line.height * 0.8f, t.text, t.style))
                        tx += t.width
                    }
                    ty += line.height
                }
                x += colW
            }
            y += rowH
        }
        y += 6f * scale
    }

    // ---------------- 图片 ----------------

    private fun layoutImage(bytes: ByteArray, widthPt: Double, heightPt: Double) {
        if (bytes.isEmpty()) return
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val ratio = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            bounds.outHeight.toFloat() / bounds.outWidth.toFloat()
        } else {
            if (widthPt > 0) (heightPt / widthPt).toFloat() else 0.75f
        }
        var w = (if (widthPt > 0) widthPt.toFloat() * scale else (right - left) * 0.8f)
        w = min(w, right - left)
        var h = w * ratio
        val maxH = bottom - top
        if (h > maxH) {
            h = maxH
            w = h / ratio
        }
        if (y + h > bottom) {
            newPage()
        }
        current.ops.add(Op.Picture(bytes, left, y, left + w, y + h))
        y += h + 6f * scale
    }
}
