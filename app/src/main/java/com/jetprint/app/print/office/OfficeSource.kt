package com.jetprint.app.print.office

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import com.jetprint.app.print.DocumentSource
import com.jetprint.core.PrintLogger
import com.jetprint.core.office.DocxParser
import com.jetprint.core.office.OfficePackage
import com.jetprint.core.office.PptxParser
import com.jetprint.core.office.XlsxParser
import java.io.IOException

/**
 * Office（docx/xlsx/pptx）原生解析 + 渲染。
 *
 * 解析在 core 里（纯 Java，PC 上已用 testdata 验过抽取正确），
 * 排版/绘制在这里（需要 android.graphics 的字体度量）。
 * 字体一律落到系统默认字体 —— 这是与 Word/Excel 视觉差异的主要来源，见 docs/OFFICE-NOTES.md。
 */
class OfficeSource(
    private val context: Context,
    uri: Uri,
    private val fileName: String,
    private val log: PrintLogger
) : DocumentSource {

    enum class Kind { DOCX, XLSX, PPTX }

    private val kind: Kind
    private val bytes: ByteArray
    private var layout: Layout? = null
    private val bitmapCache = HashMap<Int, Bitmap>()

    init {
        val lower = fileName.lowercase()
        kind = when {
            lower.endsWith(".docx") -> Kind.DOCX
            lower.endsWith(".xlsx") -> Kind.XLSX
            lower.endsWith(".pptx") -> Kind.PPTX
            else -> throw IOException("不支持的 Office 扩展名：$fileName（只支持 docx/xlsx/pptx）")
        }
        bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("无法读取文件：$uri")
        log.i("OFFICE", "载入 ${kind.name} ${fileName}（${bytes.size} 字节）")
    }

    override val pageCount: Int
        get() = layout?.pageCount ?: 1

    override val kindLabel: String
        get() = "${kind.name} 原生解析"

    override fun prepare(widthPx: Int, heightPx: Int) {
        if (layout == null) {
            layout = buildLayout(widthPx, heightPx)
            log.i("OFFICE", "排版结果：${layout?.pageCount ?: 0} 页")
        }
    }

    private fun buildLayout(widthPx: Int, heightPx: Int): Layout {
        val started = System.currentTimeMillis()
        val l = OfficePackage.read(bytes).use { pkg ->
            when (kind) {
                Kind.DOCX -> {
                    val doc = DocxParser.parse(pkg)
                    log.i(
                        "OFFICE",
                        "DOCX：块 ${doc.blocks.size}，页面 ${"%.0f".format(doc.pageWidthPt)}×${"%.0f".format(doc.pageHeightPt)}pt，边距 ${"%.0f".format(doc.marginLeftPt)}pt"
                    )
                    DocxLayout(doc, log).layout(widthPx, heightPx)
                }
                Kind.XLSX -> {
                    val wb = XlsxParser.parse(pkg)
                    val sheet = wb.sheets.firstOrNull() ?: throw IOException("工作簿里没有工作表")
                    log.i("OFFICE", "XLSX：工作表「${sheet.name}」${sheet.rows.size} 行，最大列 ${sheet.maxColumn + 1}")
                    XlsxLayout(sheet, log).layout(widthPx, heightPx)
                }
                Kind.PPTX -> {
                    val deck = PptxParser.parse(pkg)
                    log.i("OFFICE", "PPTX：${deck.slides.size} 张幻灯片")
                    PptxLayout(deck, log).layout(widthPx, heightPx)
                }
            }
        }
        log.i("OFFICE", "排版耗时 ${System.currentTimeMillis() - started} ms")
        return l
    }

    override fun renderPage(index: Int, width: Int, height: Int): Bitmap {
        prepare(width, height)
        val layout = layout ?: throw IOException("排版未完成")
        val page = layout.pages.getOrNull(index) ?: throw IOException("页索引越界：$index / ${layout.pageCount}")

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val scaleX = width.toFloat() / layout.width
        val scaleY = height.toFloat() / layout.height
        canvas.save()
        canvas.scale(scaleX, scaleY)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (op in page.ops) {
            when (op) {
                is Op.Text -> {
                    paint.reset()
                    paint.isAntiAlias = true
                    paint.textSize = op.style.size
                    paint.isFakeBoldText = op.style.bold
                    paint.textSkewX = if (op.style.italic) -0.25f else 0f
                    paint.color = op.style.color
                    canvas.drawText(op.text, op.x, op.baseline, paint)
                    if (op.style.underline) {
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = (op.style.size * 0.06f).coerceAtLeast(1f)
                        val w = paint.measureText(op.text)
                        val uy = op.baseline + op.style.size * 0.12f
                        canvas.drawLine(op.x, uy, op.x + w, uy, paint)
                    }
                }
                is Op.Box -> {
                    paint.reset()
                    paint.isAntiAlias = true
                    if (op.fillColor != 0) {
                        paint.style = Paint.Style.FILL
                        paint.color = op.fillColor
                        canvas.drawRect(op.left, op.top, op.right, op.bottom, paint)
                    }
                    if (op.strokeWidth > 0f) {
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = op.strokeWidth
                        paint.color = op.color
                        canvas.drawRect(op.left, op.top, op.right, op.bottom, paint)
                    }
                }
                is Op.Picture -> {
                    val bmp = decode(op.bytes)
                    if (bmp != null) {
                        paint.reset()
                        paint.isAntiAlias = true
                        paint.isFilterBitmap = true
                        canvas.drawBitmap(bmp, null, RectF(op.left, op.top, op.right, op.bottom), paint)
                    }
                }
            }
        }
        canvas.restore()
        log.d("OFFICE", "渲染第 ${index + 1}/${layout.pageCount} 页（${width}×${height}）")
        return bitmap
    }

    private fun decode(data: ByteArray): Bitmap? {
        val key = data.contentHashCode()
        bitmapCache[key]?.let { if (!it.isRecycled) return it }
        return try {
            BitmapFactory.decodeByteArray(data, 0, data.size)?.also { bitmapCache[key] = it }
        } catch (t: Throwable) {
            log.w("OFFICE", "图片解码失败：${t.message}")
            null
        }
    }

    override fun close() {
        bitmapCache.values.forEach { runCatching { it.recycle() } }
        bitmapCache.clear()
    }
}
