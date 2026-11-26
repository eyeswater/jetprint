package com.jetprint.core.zjs;

import com.jetprint.core.JobOptions;
import com.jetprint.core.PaperSize;
import com.jetprint.core.PdlEncoder;
import com.jetprint.core.PrintLogger;
import com.jetprint.core.RasterPage;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * HP LaserJet 1020 系的 ZjStream 作业编码器。
 *
 * 报文头/条目顺序严格照抄 foo2zjs（MODEL_HP1020 分支），已用 tools 里的 ZjsCompare
 * 与本机编译出的 foo2zjs 输出逐字节比对（除平面数据外）。
 *
 * ⚠ 平面数据：foo2zjs 用 JBIG1；本项目暂发 ZJT_RAW_IMAGE（未压缩），
 *    结构合法但未经真机验证。见 docs/ZJS-1020.md 的"已知缺口"。
 */
public final class ZjsEncoder implements PdlEncoder {

    /** foo2zjs 里 -p 的纸码：1=letter 5=legal 9=A4 11=A5 13=B5。 */
    private static final int PAPER_LETTER = 1;
    private static final int PAPER_LEGAL = 5;
    private static final int PAPER_A4 = 9;
    private static final int PAPER_A5 = 11;

    private final OutputStream out;
    private final JobOptions options;
    private final PrintLogger log;
    private final ZjsWriter w = new ZjsWriter();

    private int pages;
    private long payload;

    public ZjsEncoder(OutputStream out, JobOptions options, PrintLogger log) {
        this.out = out;
        this.options = options;
        this.log = log;
    }

    @Override
    public void writeHeader() throws IOException {
        // PJL 头与 foo2zjs 完全一致（含 USTATUS，某些固件靠它决定是否回读状态）
        StringBuilder pjl = new StringBuilder();
        pjl.append("\u001B%-12345X@PJL JOB\r\n");
        pjl.append("@PJL SET JAMRECOVERY=OFF\r\n");
        pjl.append("@PJL SET DENSITY=").append(3).append("\r\n");
        pjl.append("@PJL SET ECONOMODE=OFF\r\n");
        pjl.append("@PJL SET RET=MEDIUM\r\n");
        pjl.append("@PJL INFO STATUS\r\n");
        pjl.append("@PJL USTATUS DEVICE = ON\r\n");
        pjl.append("@PJL USTATUS JOB = ON\r\n");
        pjl.append("@PJL USTATUS PAGE = ON\r\n");
        pjl.append("@PJL USTATUS TIMED = 30\r\n");
        pjl.append("@PJL SET JOBATTR=\"JobAttr4=").append(timestamp()).append('"');
        out.write(pjl.toString().getBytes(StandardCharsets.US_ASCII));
        out.write(0);
        out.write("\u001B%-12345X".getBytes(StandardCharsets.US_ASCII));

        // "JZJZ" 魔数（大端标记）
        out.write(new byte[]{'J', 'Z', 'J', 'Z'});

        w.chunk(ZjsWriter.T_START_DOC, 0x24, 3, 3 * 12);
        w.itemUint32(ZjsWriter.I_DMCOLLATE, 0);
        w.itemUint32(ZjsWriter.I_DMDUPLEX, 1);      // 1 = 单面（1020 无双面器）
        w.itemUint32(ZjsWriter.I_PAGECOUNT, 0);     // 未知页数

        flush();
        log.i("ZJS", "作业头已写入（PJL + JZJZ + START_DOC），纸码=" + paperCode() + " 分辨率="
                + options.outputDpi() + "dpi");
    }

    @Override
    public void writePage(RasterPage page) throws IOException {
        int width = page.outputWidthDots();
        int height = page.heightPx();
        int rowBytes = page.rowBytes();

        // START_PAGE：13 个 item，顺序与 foo2zjs 的 MODEL_HP1020 分支一致
        w.chunk(ZjsWriter.T_START_PAGE, 0x9C, 13, 13 * 12);
        w.itemUint32(ZjsWriter.I_ECONOMODE, 0);
        w.itemUint32(ZjsWriter.I_VIDEO_X, width);
        w.itemUint32(ZjsWriter.I_VIDEO_Y, height);
        w.itemUint32(ZjsWriter.I_VIDEO_BPP, 1);
        w.itemUint32(ZjsWriter.I_RASTER_X, width);
        w.itemUint32(ZjsWriter.I_RASTER_Y, height);
        w.itemUint32(ZjsWriter.I_NBIE, 1);
        w.itemUint32(ZjsWriter.I_RESOLUTION_X, options.outputDpi());
        w.itemUint32(ZjsWriter.I_RESOLUTION_Y, options.outputDpi());
        w.itemUint32(ZjsWriter.I_DMDEFAULTSOURCE, 7); // 7 = auto
        w.itemUint32(ZjsWriter.I_DMCOPIES, options.copies());
        w.itemUint32(ZjsWriter.I_DMPAPER, paperCode());
        w.itemUint32(ZjsWriter.I_DMMEDIATYPE, 1);     // 1 = plain

        // START_PLANE + 原始平面 + END_PLANE
        w.chunk(ZjsWriter.T_START_PLANE, 0, 1, 12);
        w.itemUint32(ZjsWriter.I_PLANE, 4);           // 4 = K（单色）
        int dataSize = rowBytes * height;
        w.chunk(ZjsWriter.T_RAW_IMAGE, 0, 0, dataSize);
        for (int y = 0; y < height; y++) {
            byte[] row = page.row(y);
            w.bytes(row);
            payload += row.length;
        }
        w.chunk(ZjsWriter.T_END_PLANE, 0, 0, 0);

        // END_PAGE
        w.chunk(ZjsWriter.T_END_PAGE, 0, 0, 0);

        pages++;
        flush();
        log.d("ZJS", "页 " + pages + "：" + height + " 行 × " + rowBytes + " B（原始平面）");
    }

    @Override
    public void writeTrailer() throws IOException {
        w.chunk(ZjsWriter.T_END_DOC, 0, 0, 0);
        flush();
        out.write("\u001B%-12345X@PJL EOJ\n".getBytes(StandardCharsets.US_ASCII));
        out.write("\u001B%-12345X".getBytes(StandardCharsets.US_ASCII));
        out.flush();
        log.i("ZJS", "作业结束：共 " + pages + " 页，平面数据 " + payload + " 字节");
    }

    @Override
    public int pagesWritten() {
        return pages;
    }

    @Override
    public long payloadBytes() {
        return payload;
    }

    private void flush() throws IOException {
        if (w.size() > 0) {
            out.write(w.toByteArray());
            w.reset();
        }
    }

    private int paperCode() {
        PaperSize paper = options.paper();
        switch (paper) {
            case LETTER:
                return PAPER_LETTER;
            case LEGAL:
                return PAPER_LEGAL;
            case A5:
                return PAPER_A5;
            case A4:
            default:
                return PAPER_A4;
        }
    }

    private static String timestamp() {
        return new java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US)
                .format(new java.util.Date());
    }
}
