package com.jetprint.app.print.office

import android.graphics.Paint

/** 一段带样式的文字（用于排版计算的中间结构）。 */
data class Style(
    val size: Float,
    val color: Int = 0xFF000000.toInt(),
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false
)

/** 绘制指令：Office 先排版成指令列表，再一次性画到 Bitmap，排版与绘制解耦。 */
sealed class Op {
    data class Text(
        val x: Float,
        val baseline: Float,
        val text: String,
        val style: Style
    ) : Op()

    data class Box(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val strokeWidth: Float = 1f,
        val color: Int = 0xFF000000.toInt(),
        val fillColor: Int = 0
    ) : Op()

    data class Picture(
        val bytes: ByteArray,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) : Op()
}

class LayoutPage(val ops: MutableList<Op> = mutableListOf())

/** 一份文档排好版的结果（尺寸是"排版时的位图像素"）。 */
class Layout(val width: Int, val height: Int, val pages: List<LayoutPage>) {
    val pageCount: Int get() = pages.size
}

/** 共用的文字度量器：把 layout 阶段的测量结果与绘制阶段保持一致。 */
class TextMeasurer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun width(text: String, style: Style): Float {
        apply(style)
        return paint.measureText(text)
    }

    fun apply(style: Style) {
        paint.textSize = style.size
        paint.isFakeBoldText = style.bold
        paint.textSkewX = if (style.italic) -0.25f else 0f
        paint.color = style.color
    }

    /** 行高：字号 × 1.25，Compose/Android 上够用且不会重叠。 */
    fun lineHeight(style: Style): Float = style.size * 1.25f

    /** CJK 字符允许逐字换行，拉丁文按空格断词。 */
    fun isBreakable(ch: Char): Boolean {
        if (ch == ' ' || ch == '\t') return true
        if (ch == '-' || ch == '/') return true
        val block = Character.UnicodeBlock.of(ch)
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
                block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
                block == Character.UnicodeBlock.HIRAGANA ||
                block == Character.UnicodeBlock.KATAKANA ||
                block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
                block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
                block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
    }
}
