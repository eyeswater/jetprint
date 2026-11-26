package com.jetprint.app.print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.jetprint.core.PrintLogger
import java.io.Closeable
import java.io.FileNotFoundException
import java.io.IOException

/**
 * 把各种来源（PDF / 图片 / 文本 / 网页另存）统一成"按页渲染位图"。
 * 渲染尺寸由调用方给（单元格尺寸或整页尺寸），保证 N-up 拼版也能复用同一套代码。
 */
interface DocumentSource : Closeable {
    val pageCount: Int
    val kindLabel: String

    /** 让数据源按目标页面尺寸完成排版（Office 需要，PDF/图片/文本无需实现）。 */
    fun prepare(widthPx: Int, heightPx: Int) {
        // 默认什么都不做
    }

    /** 渲染第 index 页（0 起）到 width×height 的白底位图。 */
    fun renderPage(index: Int, width: Int, height: Int): Bitmap
}

/** PDF：PdfRenderer 逐页渲染，按目标位图尺寸缩放。 */
class PdfSource(context: Context, uri: Uri, private val log: PrintLogger) : DocumentSource {

    private val pfd: ParcelFileDescriptor
    private val renderer: PdfRenderer

    init {
        pfd = openPfd(context, uri)
        renderer = PdfRenderer(pfd)
        log.i("PDF", "打开 PDF 成功，页数=${renderer.pageCount}")
    }

    override val pageCount: Int get() = renderer.pageCount

    override val kindLabel: String get() = "PDF"

    override fun renderPage(index: Int, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val page = renderer.openPage(index)
        try {
            // 计算等比缩放，居中放置
            val pageRatio = page.width.toFloat() / page.height.toFloat()
            val boxRatio = width.toFloat() / height.toFloat()
            val drawW: Int
            val drawH: Int
            if (pageRatio > boxRatio) {
                drawW = width
                drawH = (width / pageRatio).toInt()
            } else {
                drawH = height
                drawW = (height * pageRatio).toInt()
            }
            val left = (width - drawW) / 2
            val top = (height - drawH) / 2
            val target = Bitmap.createBitmap(drawW, drawH, Bitmap.Config.ARGB_8888)
            target.eraseColor(Color.WHITE)
            page.render(target, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            canvas.drawBitmap(target, left.toFloat(), top.toFloat(), null)
            target.recycle()
        } finally {
            page.close()
        }
        return bitmap
    }

    override fun close() {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }

    private fun openPfd(context: Context, uri: Uri): ParcelFileDescriptor {
        if (uri.scheme == "file") {
            val path = uri.path ?: throw FileNotFoundException("无效路径：$uri")
            return ParcelFileDescriptor.open(java.io.File(path), ParcelFileDescriptor.MODE_READ_ONLY)
        }
        return context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw FileNotFoundException("无法打开 PDF：$uri")
    }
}

/** 图片：单页，等比缩放居中。 */
class ImageSource(context: Context, uri: Uri, private val log: PrintLogger) : DocumentSource {

    private val bitmap: Bitmap

    init {
        val opts = android.graphics.BitmapFactory.Options()
        opts.inJustDecodeBounds = true
        context.contentResolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, opts)
        } ?: throw IOException("无法打开图片：$uri")
        val sample = calculateSample(opts.outWidth, opts.outHeight)
        val decodeOpts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        bitmap = context.contentResolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: throw IOException("图片解码失败：$uri")
        log.i("IMG", "图片 ${bitmap.width}×${bitmap.height}，采样 1/$sample")
    }

    private fun calculateSample(w: Int, h: Int): Int {
        var sample = 1
        // 目标上限：A4@300dpi 量级
        while (w / sample > 3000 || h / sample > 3000) {
            sample *= 2
            if (sample > 8) break
        }
        return sample
    }

    override val pageCount: Int get() = 1

    override val kindLabel: String get() = "图片"

    override fun renderPage(index: Int, width: Int, height: Int): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val srcRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
        val boxRatio = width.toFloat() / height.toFloat()
        val rect = if (srcRatio > boxRatio) {
            val w = width.toFloat()
            RectF(0f, (height - w / srcRatio) / 2f, w, (height + w / srcRatio) / 2f)
        } else {
            val h = height.toFloat()
            RectF((width - h * srcRatio) / 2f, 0f, (width + h * srcRatio) / 2f, h)
        }
        canvas.drawBitmap(bitmap, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    override fun close() {
        runCatching { bitmap.recycle() }
    }
}

/** 纯文本：StaticLayout 排版，超出部分自动分页。 */
class TextSource(context: Context, uri: Uri, private val log: PrintLogger) : DocumentSource {

    private val pages: List<StaticLayout>

    init {
        val text = context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
            ?: throw IOException("无法读取文本：$uri")
        val paint = TextPaint().apply {
            isAntiAlias = true
            color = Color.BLACK
            textSize = 42f // 约 10.5pt @300dpi
        }
        val width = 2100 // 预留边距后的行宽（像素 @300dpi 近似）
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(6f, 1f)
            .setIncludePad(true)
        pages = listOf(builder.build())
        log.i("TXT", "文本 ${text.length} 字符，已排版")
    }

    override val pageCount: Int get() = pages.size

    override val kindLabel: String get() = "文本"

    override fun renderPage(index: Int, width: Int, height: Int): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val margin = width / 20f
        canvas.save()
        canvas.translate(margin, margin)
        pages[index].draw(canvas)
        canvas.restore()
        return out
    }

    override fun close() { /* nothing */ }
}

object DocumentSources {

    fun open(context: Context, uri: Uri, mime: String?, name: String, log: PrintLogger): DocumentSource {
        // 内置自检页：uri = test://selftest
        if (uri.scheme == "test") {
            return TestPageSource(context, log)
        }
        val lower = name.lowercase()
        if (lower.endsWith(".docx") || lower.endsWith(".xlsx") || lower.endsWith(".pptx")) {
            return com.jetprint.app.print.office.OfficeSource(context, uri, name, log)
        }
        val isPdf = mime == "application/pdf" || lower.endsWith(".pdf")
        val isImage = mime?.startsWith("image/") == true ||
                lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".bmp")
        return when {
            isPdf -> PdfSource(context, uri, log)
            isImage -> ImageSource(context, uri, log)
            else -> TextSource(context, uri, log)
        }
    }
}
