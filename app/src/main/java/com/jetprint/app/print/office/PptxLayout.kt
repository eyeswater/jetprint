package com.jetprint.app.print.office

import com.jetprint.core.PrintLogger
import com.jetprint.core.office.Pptx
import com.jetprint.core.office.TextAlign
import kotlin.math.max
import kotlin.math.min

/**
 * PPTX 排版：每张幻灯片一页，整体按纸张内容区等比缩放并居中。
 * 形状按 EMU 换算后的 pt 坐标定位，文本按形状宽度换行，图片按形状框缩放。
 */
class PptxLayout(private val deck: Pptx.Deck, private val log: PrintLogger) {

    private val measurer = TextMeasurer()

    fun layout(widthPx: Int, heightPx: Int): Layout {
        val margin = min(widthPx, heightPx) * 0.03f
        val scale = min(
            (widthPx - margin * 2) / deck.widthPt.toFloat(),
            (heightPx - margin * 2) / deck.heightPt.toFloat()
        )
        val ox = (widthPx - deck.widthPt.toFloat() * scale) / 2f
        val oy = (heightPx - deck.heightPt.toFloat() * scale) / 2f

        val pages = deck.slides.map { slide ->
            val page = LayoutPage()
            // 幻灯片底色（白底 + 细边框，方便看出边界）
            page.ops.add(
                Op.Box(
                    ox, oy,
                    ox + deck.widthPt.toFloat() * scale, oy + deck.heightPt.toFloat() * scale,
                    strokeWidth = max(1f, scale * 0.6f),
                    color = 0xFF9A9A9A.toInt(),
                    fillColor = 0xFFFFFFFF.toInt()
                )
            )
            for (shape in slide.shapes) {
                val l = ox + shape.xPt.toFloat() * scale
                val t = oy + shape.yPt.toFloat() * scale
                val r = l + shape.wPt.toFloat() * scale
                val b = t + shape.hPt.toFloat() * scale
                when (shape.kind) {
                    Pptx.Shape.Kind.PICTURE -> {
                        shape.image?.let { page.ops.add(Op.Picture(it, l, t, r, b)) }
                    }
                    Pptx.Shape.Kind.TABLE -> drawTable(page, shape, l, t, r, b, scale)
                    Pptx.Shape.Kind.TEXT -> drawTextShape(page, shape, l, t, r, b, scale)
                }
            }
            page
        }
        log.i(
            "PPTX-R",
            "排版完成：${pages.size} 页，幻灯片 ${"%.0f".format(deck.widthPt)}×${"%.0f".format(deck.heightPt)}pt，缩放 ${"%.3f".format(scale)} px/pt"
        )
        return Layout(widthPx, heightPx, pages)
    }

    private fun drawTextShape(
        page: LayoutPage,
        shape: Pptx.Shape,
        l: Float, t: Float, r: Float, b: Float,
        scale: Float
    ) {
        if (shape.fillColor != 0) {
            page.ops.add(Op.Box(l, t, r, b, 0f, fillColor = shape.fillColor))
        }
        val pad = 2f * scale * 4f
        val availW = (r - l - pad * 2).coerceAtLeast(20f)
        val lines = mutableListOf<Pair<List<Pair<String, Style>>, Float>>() // toks, height

        var toks = mutableListOf<Pair<String, Style>>()
        var width = 0f
        var height = 0f
        var align = TextAlign.LEFT

        fun flush() {
            if (toks.isNotEmpty()) {
                lines.add(toks to height)
                toks = mutableListOf()
                width = 0f
                height = 0f
            }
        }

        for (para in shape.paragraphs) {
            align = para.align
            val indentStep = para.level * shape.defaultSizePt * scale * 0.8f
            for (run in para.runs) {
                val size = (if (run.sizePt > 0) run.sizePt else shape.defaultSizePt).toFloat() * scale
                val style = Style(size, run.color, run.bold || shape.boldDefault, run.italic)
                var i = 0
                val text = run.text
                while (i < text.length) {
                    var j = i + 1
                    if (!measurer.isBreakable(text[i])) {
                        while (j < text.length && !measurer.isBreakable(text[j])) j++
                    }
                    val token = text.substring(i, j)
                    val w = measurer.width(token, style)
                    if (width + w + indentStep > availW && toks.isNotEmpty()) {
                        flush()
                    }
                    if (toks.isEmpty() && token.isBlank()) {
                        i = j
                        continue
                    }
                    toks.add(token to style)
                    width += w
                    height = max(height, style.size * 1.25f)
                    i = j
                }
            }
            flush()
        }

        val totalH = lines.sumOf { it.second.toDouble() }.toFloat()
        var y = if (shape.verticalCenter) t + max(pad, (b - t - totalH) / 2f) else t + pad
        for ((lineToks, lineH) in lines) {
            if (y + lineH > b - pad * 0.5f) break
            var x = l + pad
            val lineW = lineToks.sumOf { (tok, st) -> measurer.width(tok, st).toDouble() }.toFloat()
            val effectiveAlign = if (shape.centered) TextAlign.CENTER else align
            when (effectiveAlign) {
                TextAlign.CENTER -> x = l + (r - l - lineW) / 2f
                TextAlign.RIGHT -> x = r - pad - lineW
                else -> Unit
            }
            for ((tok, st) in lineToks) {
                page.ops.add(Op.Text(x, y + st.size * 0.95f, tok, st))
                x += measurer.width(tok, st)
            }
            y += lineH
        }
    }

    private fun drawTable(
        page: LayoutPage,
        shape: Pptx.Shape,
        l: Float, t: Float, r: Float, b: Float,
        scale: Float
    ) {
        val rows = shape.table ?: return
        if (rows.isEmpty()) return
        val cols = rows.maxOf { it.size }.coerceAtLeast(1)
        val cw = (r - l) / cols
        val rh = (b - t) / rows.size
        val fontSize = max(8f, rh * 0.35f)
        for ((ri, row) in rows.withIndex()) {
            for (ci in 0 until cols) {
                val x = l + ci * cw
                val y = t + ri * rh
                page.ops.add(Op.Box(x, y, x + cw, y + rh, max(1f, scale * 0.5f)))
                val text = row.getOrNull(ci) ?: continue
                val style = Style(fontSize)
                if (measurer.width(text, style) <= cw - 6f) {
                    page.ops.add(Op.Text(x + 3f, y + rh * 0.7f, text, style))
                } else {
                    var end = text.length
                    while (end > 1 && measurer.width(text.substring(0, end) + "…", style) > cw - 6f) end--
                    page.ops.add(Op.Text(x + 3f, y + rh * 0.7f, text.substring(0, end) + "…", style))
                }
            }
        }
    }
}
