package com.jetprint.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * PCL5 光栅编码器 —— 本项目的核心。
 *
 * 输出结构（每页）：
 * <pre>
 *   ESC E                     复位
 *   ESC &l#A                  纸张（A4=26）
 *   ESC &l#O                  方向（0 纵向 / 1 横向）
 *   ESC &l#S                  单双面（0/1/2）
 *   ESC &l#X                  份数
 *   ESC &l0E                  上边距 0
 *   ESC *t600R                光栅分辨率
 *   ── 每页 ──
 *   ESC *r1A                  开始光栅图形（左边界对齐）
 *   ESC *b0M                  不使用压缩
 *   循环： ESC *b<行字节数>W + 该行数据
 *   ESC *rB                   结束光栅图形
 *   0x0C                      换页（出纸）
 *   ── 结束 ──
 *   ESC E
 * </pre>
 * 端点若支持 PJL，会在最外层再包一层 UEL + @PJL ENTER LANGUAGE=PCL，
 * 这样即使打印机默认语言是 PostScript 也会被强制切到 PCL。
 */
public final class Pcl5Encoder implements PdlEncoder {

    private static final byte ESC = 0x1B;

    private final OutputStream out;
    private final JobOptions options;
    private final PrintLogger log;

    private int pagesWritten;
    private long payloadBytes;
    private long lastPayloadMark;
    private boolean headerWritten;

    public Pcl5Encoder(OutputStream out, JobOptions options, PrintLogger log) {
        this.out = out;
        this.options = options;
        this.log = log;
    }

    public void writeHeader() throws IOException {
        if (headerWritten) {
            throw new IllegalStateException("header 已写过");
        }
        headerWritten = true;
        if (options.usePjl()) {
            StringBuilder sb = new StringBuilder();
            sb.append("\u001B%-12345X@PJL JOB NAME=\"JetPrint\"\r\n");
            // 双面：PJL 与 PCL 双保险（不同固件对哪一层生效不完全一致）
            if (options.duplex() == JobOptions.Duplex.SIMPLEX) {
                sb.append("@PJL SET DUPLEX=OFF\r\n");
            } else {
                sb.append("@PJL SET DUPLEX=ON\r\n");
                sb.append("@PJL SET BINDING=")
                        .append(options.duplex() == JobOptions.Duplex.LONG_EDGE ? "LONGEDGE" : "SHORTEDGE")
                        .append("\r\n");
            }
            sb.append("@PJL ENTER LANGUAGE=PCL\r\n");
            ascii(sb.toString());
            log.d("PCL", "PJL 头已写入（强制 PCL 语言，双面=" + options.duplex().label() + "）");
        }
        out.write(ESC);
        out.write('E');
        command("&l" + options.paper().pclCode() + "A");
        command("&l" + options.orientation().pclCode() + "O");
        command("&l" + options.duplex().pclCode() + "S");
        command("&l" + options.copies() + "X");
        command("&l0E");
        command("*t" + options.outputDpi() + "R");
        log.i("PCL", "任务头：" + options);
    }

    public void writePage(RasterPage page) throws IOException {
        if (!headerWritten) {
            writeHeader();
        }
        int expectedRowBytes = options.outputRowBytes();
        if (page.rowBytes() != expectedRowBytes) {
            log.w("PCL", "页面行宽与纸张不匹配：page=" + page.rowBytes() + "B, expect=" + expectedRowBytes + "B");
        }
        command("&l0E");
        command("&l" + options.duplex().pclCode() + "S"); // 每页重申一次双面设置，兼容"只在页首生效"的固件
        command("*t" + options.outputDpi() + "R");
        command("*r1A");
        command("*b" + options.compression().pclCode() + "M");
        command("*b0Y"); // 相对移动 0，确保从当前行开始

        int rows = page.heightPx();
        byte[] previousRow = null;
        long rawBytes = 0;
        for (int y = 0; y < rows; y++) {
            byte[] row = page.row(y);
            rawBytes += row.length;
            byte[] payload;
            if (options.compression() == JobOptions.Compression.DELTA_ROW) {
                payload = com.jetprint.core.compression.DeltaRowEncoder.encode(previousRow, row);
                previousRow = row;
            } else {
                payload = row;
            }
            command("*b" + payload.length + "W");
            out.write(payload);
            payloadBytes += payload.length;
        }
        command("*rB");
        out.write(0x0C); // FF
        pagesWritten++;
        if (rawBytes > 0 && options.compression() == JobOptions.Compression.DELTA_ROW) {
            log.d("PCL", "页 " + pagesWritten + " 压缩比：原始 " + rawBytes + " B → 编码 "
                    + (payloadBytes - lastPayloadMark) + " B（"
                    + String.format(java.util.Locale.US, "%.1f%%", 100.0
                    * (payloadBytes - lastPayloadMark) / rawBytes) + "）");
        }
        lastPayloadMark = payloadBytes;
        log.d("PCL", "页 " + pagesWritten + " 完成：" + rows + " 行 × " + expectedRowBytes + " 字节");
    }

    public void writeTrailer() throws IOException {
        out.write(ESC);
        out.write('E');
        if (options.usePjl()) {
            ascii("\u001B%-12345X@PJL EOJ\r\n");
        }
        out.flush();
        log.i("PCL", "任务结束：共 " + pagesWritten + " 页，光栅净荷 " + payloadBytes + " 字节（"
                + String.format(java.util.Locale.US, "%.2f", payloadBytes / 1024.0 / 1024.0) + " MiB）");
    }

    public int pagesWritten() {
        return pagesWritten;
    }
    public long payloadBytes() {
        return payloadBytes;
    }

    private void command(String body) throws IOException {
        out.write(ESC);
        ascii(body);
    }

    private void ascii(String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
    }
}
