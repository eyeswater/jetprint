package com.jetprint.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * ESC/POS 光栅编码器（热敏小票机）。
 *
 * 只用到三条命令，全部是"位图打印"，因此和打印机内置字体、汉字库无关：
 *   ESC @            初始化
 *   ESC 3 n          行间距（n/180 英寸）
 *   GS v 0 m xL xH yL yH <data>   光栅位图：x=每行字节数, y=行数, m=0 正常
 *   ESC d n          走纸 n 行
 *   GS V m           切纸（m=0 全切 / 1 半切；无切刀的机器不发）
 *
 * 数据按 1bpp 逐行发送，bit7 是最左像素，1 = 黑，与 PCL 光栅一致。
 */
public final class EscPosEncoder implements PdlEncoder {

    private static final byte ESC = 0x1B;
    private static final byte GS = 0x1D;

    private final OutputStream out;
    private final int widthDots;
    private final boolean cutter;
    private final PrintLogger log;

    private int pages;
    private long payloadBytes;

    public EscPosEncoder(OutputStream out, int widthDots, boolean cutter, PrintLogger log) {
        this.out = out;
        this.widthDots = widthDots;
        this.cutter = cutter;
        this.log = log;
    }

    @Override
    public void writeHeader() throws IOException {
        out.write(ESC);
        out.write('@');                 // ESC @ 初始化
        out.write(ESC);
        out.write('3');
        out.write(24);                  // 行间距 24/180 英寸
        log.i("ESCPOS", "头部已写入：ESC @ + 行距，卷宽 " + widthDots + " 点，切刀=" + cutter);
    }

    @Override
    public void writePage(RasterPage page) throws IOException {
        int rowBytes = page.rowBytes();
        int expected = (widthDots + 7) / 8;
        if (rowBytes != expected) {
            log.w("ESCPOS", "行宽与卷宽不匹配：page=" + rowBytes + "B, 期望=" + expected + "B（将按页面为准）");
        }
        int rows = Math.min(page.heightPx(), 65535);
        if (rows <= 0) {
            return;
        }
        // GS v 0 m xL xH yL yH
        out.write(GS);
        out.write('v');
        out.write('0');
        out.write(0);                    // m = 0 正常
        out.write(rowBytes & 0xFF);
        out.write((rowBytes >> 8) & 0xFF);
        out.write(rows & 0xFF);
        out.write((rows >> 8) & 0xFF);

        for (int y = 0; y < rows; y++) {
            byte[] row = page.row(y);
            out.write(row);
            payloadBytes += row.length;
        }
        // 走纸 3 行，保证内容不被撕口吃掉
        out.write(ESC);
        out.write('d');
        out.write(3);
        pages++;
        log.d("ESCPOS", "页 " + pages + "：" + rows + " 行 × " + rowBytes + " B");
    }

    @Override
    public void writeTrailer() throws IOException {
        out.write(ESC);
        out.write('d');
        out.write(4);                    // 走纸
        if (cutter) {
            out.write(GS);
            out.write('V');
            out.write(1);                // 半切
            out.write(0);
        }
        out.flush();
        log.i("ESCPOS", "任务结束：共 " + pages + " 段，位图 " + payloadBytes + " 字节");
    }

    @Override
    public int pagesWritten() {
        return pages;
    }

    @Override
    public long payloadBytes() {
        return payloadBytes;
    }

    /** 供自检使用：把一段 ASCII 命令写出去（调试/标签用）。 */
    public void writeRawText(String text) throws IOException {
        out.write(ESC);
        out.write('a');
        out.write(0);
        out.write(text.getBytes(StandardCharsets.US_ASCII));
    }
}
