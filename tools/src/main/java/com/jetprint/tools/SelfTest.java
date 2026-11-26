package com.jetprint.tools;

import com.jetprint.core.FilePrintLogger;
import com.jetprint.core.GrayConverter;
import com.jetprint.core.GrayPage;
import com.jetprint.core.JobOptions;
import com.jetprint.core.PageRange;
import com.jetprint.core.PaperSize;
import com.jetprint.core.Pcl5Encoder;
import com.jetprint.core.RowPacker;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 离线自检：不接打印机也能证明"编码出来的 PCL 是正确的"。
 *
 * 步骤：
 *   1) 用 AWT 渲染一张 A4 自检页（300dpi 灰度）→ 保存 PNG 供人眼看；
 *   2) 走 core 的完整链路（GrayConverter → GrayPage → Pcl5Encoder）产出 .pcl；
 *   3) 用 PclInspector 把 .pcl 反向解析，核对页数/行数/行宽/命令结构；
 *   4) 全部结果写 logs/selftest.log，失败时进程退出码非 0。
 */
public final class SelfTest {

    private static final int RENDER_DPI = 300;
    private static final int OUTPUT_DPI = 600;

    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");

        Path root = Paths.get("").toAbsolutePath();
        Path logsDir = root.resolve("logs");
        Path artifacts = logsDir.resolve("artifacts");
        Files.createDirectories(artifacts);

        FilePrintLogger log = new FilePrintLogger(logsDir.resolve("selftest.log").toFile());
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        log.banner("JetPrint 自检 " + stamp);
        log.i("TEST", "工作目录 " + root);
        log.i("TEST", "java.version=" + System.getProperty("java.version")
                + " os=" + System.getProperty("os.name") + " " + System.getProperty("os.arch"));

        JobOptions base = JobOptions.builder()
                .paper(PaperSize.A4)
                .renderDpi(RENDER_DPI)
                .outputDpi(OUTPUT_DPI)
                .threshold(150)
                .build();

        int expectRows = PaperSize.A4.dotsHigh(OUTPUT_DPI, JobOptions.Orientation.PORTRAIT);
        int expectRowBytes = base.outputRowBytes();
        int renderW = base.sheetWidthPx();
        int renderH = base.sheetHeightPx();
        log.i("TEST", "A4: 渲染 " + renderW + "×" + renderH + "px @" + RENDER_DPI
                + "dpi → 输出 " + expectRows + " 行 × " + expectRowBytes + " 字节 @" + OUTPUT_DPI + "dpi");

        // ---------- 1. 位运算与打包基础 ----------
        check(log, "expandRow2x(0xAA) == 0xCC,0xCC",
                java.util.Arrays.equals(RowPacker.expandRow2x(new byte[]{(byte) 0xAA}, 1, 2),
                        new byte[]{(byte) 0xCC, (byte) 0xCC}));

        byte[] blackRow = new byte[16];
        java.util.Arrays.fill(blackRow, (byte) 0);
        check(log, "packRow(全黑 16px) == FF FF",
                java.util.Arrays.equals(RowPacker.packRow(blackRow, 16, 150, false, 0),
                        new byte[]{(byte) 0xFF, (byte) 0xFF}));

        byte[] whiteRow = new byte[16];
        java.util.Arrays.fill(whiteRow, (byte) 255);
        check(log, "packRow(全白 16px) == 00 00",
                java.util.Arrays.equals(RowPacker.packRow(whiteRow, 16, 150, false, 0),
                        new byte[]{(byte) 0x00, (byte) 0x00}));

        byte[] midRow = new byte[8];
        java.util.Arrays.fill(midRow, (byte) 140); // 140 < 150 → 黑
        check(log, "packRow(140 < 阈值150) 判为黑",
                (RowPacker.packRow(midRow, 8, 150, false, 0)[0] & 0xFF) == 0xFF);

        // ---------- 2. 灰度页几何 ----------
        BufferedImage img = renderTestPage(1, 1, renderW, renderH, base);
        Path png = artifacts.resolve("testpage-A4-300dpi.png");
        ImageIO.write(img, "png", png.toFile());
        log.i("TEST", "自检页 PNG: " + png + " (" + Files.size(png) + " 字节)");

        int[] argb = img.getRGB(0, 0, renderW, renderH, null, 0, renderW);
        img.flush();
        byte[] gray = GrayConverter.toGray(argb, renderW * renderH);
        GrayPage page = new GrayPage(gray, renderW, renderH, base);

        check(log, "GrayPage.heightPx() = 渲染行数 × 2", page.heightPx() == renderH * 2);
        check(log, "GrayPage.rowBytes() = 621 (A4@600dpi)", page.rowBytes() == 621);
        byte[] r0 = page.row(0);
        byte[] r1 = page.row(1);
        check(log, "行 0 与行 1 内容相同（垂直 2 倍放大）", java.util.Arrays.equals(r0, r1));
        check(log, "行长度等于 rowBytes", r0.length == page.rowBytes());

        // ---------- 3. 任务一：单页 / 单面 / 1 份 ----------
        Path pcl1 = artifacts.resolve("selftest-A4-600dpi-simplex.pcl");
        JobOptions simplex = base.toBuilder()
                .duplex(JobOptions.Duplex.SIMPLEX)
                .copies(1)
                .compression(JobOptions.Compression.NONE)
                .build();
        long bytes1 = encodeOnePage(pcl1, page, simplex, log);
        log.i("TEST", "任务一产物: " + pcl1 + " (" + bytes1 + " 字节)");

        byte[] data1 = Files.readAllBytes(pcl1);
        PclInspector.Result a = PclInspector.inspect(data1, 1, expectRows, expectRowBytes);
        reportInspection(log, "任务一 单页单面", a, data1.length);
        check(log, "任务一 页数=1", a.pages == 1);
        check(log, "任务一 首页行数=" + expectRows, a.rowsInFirstPage == expectRows);
        check(log, "任务一 行宽=" + expectRowBytes, a.rowBytesInFirstPage == expectRowBytes);
        check(log, "任务一 光栅净荷 = 行数×行宽", a.payloadBytes == (long) expectRows * expectRowBytes);
        check(log, "任务一 纸张命令 ESC&l26A", "ESC&l26A".equals(a.paperCommand));
        check(log, "任务一 分辨率命令 ESC*t600R", "ESC*t600R".equals(a.resolutionCommand));
        check(log, "任务一 单面命令 ESC&l0S", "ESC&l0S".equals(a.duplexCommand));
        check(log, "任务一 份数命令 ESC&l1X", "ESC&l1X".equals(a.copiesCommand));
        check(log, "任务一 含 PJL 语言切换", a.pjlHeader);
        check(log, "任务一无结构问题", a.ok());

        // ---------- 4. 任务二：双页 / 长边双面 / 2 份 / 抖动 ----------
        JobOptions duplex = base.toBuilder()
                .duplex(JobOptions.Duplex.LONG_EDGE)
                .copies(2)
                .dither(true)
                .compression(JobOptions.Compression.NONE)
                .build();
        Path pcl2 = artifacts.resolve("selftest-A4-600dpi-duplex.pcl");
        long bytes2 = encodePages(pcl2, 2, duplex, log);
        log.i("TEST", "任务二产物: " + pcl2 + " (" + bytes2 + " 字节)");

        byte[] data2 = Files.readAllBytes(pcl2);
        PclInspector.Result b = PclInspector.inspect(data2, 2, expectRows, expectRowBytes);
        reportInspection(log, "任务二 双页双面", b, data2.length);
        check(log, "任务二 页数=2", b.pages == 2);
        check(log, "任务二 双面命令 ESC&l1S", "ESC&l1S".equals(b.duplexCommand));
        check(log, "任务二 每页重申双面命令（含头部 1 次 + 每页 1 次 ≥ 2）", b.duplexCommandCount >= 2);
        check(log, "任务二 PJL 里有 @PJL SET DUPLEX=ON", b.pjlDuplexOn);
        check(log, "任务一 单面时未下双面命令", a.duplexCommandCount == 0);
        check(log, "任务二 份数命令 ESC&l2X", "ESC&l2X".equals(b.copiesCommand));
        check(log, "任务二 两页行数相同", b.rowCommands == expectRows * 2);
        check(log, "任务二 无结构问题", b.ok());

        // ---------- 5. Delta Row 压缩（PCL ESC*b3M）----------
        check(log, "DeltaRow 全白行编码 ≤ 24 B",
                com.jetprint.core.compression.DeltaRowEncoder.encode(null, new byte[expectRowBytes]).length <= 24);

        byte[] prevRow = null;
        long deltaBytes = 0;
        int mismatches = 0;
        for (int y = 0; y < page.heightPx(); y++) {
            byte[] row = page.row(y);
            byte[] enc = com.jetprint.core.compression.DeltaRowEncoder.encode(prevRow, row);
            deltaBytes += enc.length;
            byte[] dec = DeltaRowDecoder.decode(prevRow, enc, row.length);
            if (!java.util.Arrays.equals(dec, row)) {
                mismatches++;
            }
            prevRow = row;
        }
        long rawTotal = (long) page.heightPx() * expectRowBytes;
        check(log, "DeltaRow 全页逐行编解码零差异（" + page.heightPx() + " 行）", mismatches == 0);
        double ratio = 100.0 * deltaBytes / rawTotal;
        log.i("TEST", "DeltaRow 体积：原始 " + rawTotal + " B → " + deltaBytes + " B（"
                + String.format(java.util.Locale.US, "%.1f%%", ratio) + "）");
        check(log, "DeltaRow 压缩到原始的 25% 以内（实测 "
                + String.format(java.util.Locale.US, "%.1f%%", ratio) + "）", deltaBytes < rawTotal / 4);

        JobOptions compressedOpts = base.toBuilder()
                .compression(JobOptions.Compression.DELTA_ROW)
                .build();
        Path pcl3 = artifacts.resolve("selftest-A4-600dpi-deltarow.pcl");
        long bytes3 = encodeOnePage(pcl3, page, compressedOpts, log);
        byte[] data3 = Files.readAllBytes(pcl3);
        PclInspector.Result c = PclInspector.inspect(data3, 1, expectRows, -1);
        reportInspection(log, "任务三 DeltaRow", c, data3.length);
        check(log, "任务三 页数=1", c.pages == 1);
        check(log, "任务三 行数=" + expectRows, c.rowsInFirstPage == expectRows);
        check(log, "任务三 文件体积 < 未压缩的 25%", bytes3 < bytes1 / 4);

        // ---------- 6. 页码范围 ----------
        PageRange range = PageRange.parse("1-3,5");
        check(log, "PageRange(\"1-3,5\") 含 3", range.contains(3));
        check(log, "PageRange(\"1-3,5\") 不含 4", !range.contains(4));
        check(log, "PageRange(\"1-3,5\") 含 5", range.contains(5));
        check(log, "PageRange(\"all\") 含 999", PageRange.parse("all").contains(999));
        check(log, "PageRange(\"8-\") 含 1000", PageRange.parse("8-").contains(1000));

        // ---------- 7. ESC/POS（热敏）与机型表 ----------
        check(log, "机型表 12 条且 id 唯一", com.jetprint.core.PrinterProfile.all().size() == 12
                && com.jetprint.core.PrinterProfile.all().stream()
                .map(com.jetprint.core.PrinterProfile::id).distinct().count() == 12);
        check(log, "P2055d 声明内置双面器", com.jetprint.core.PrinterProfile.byId("hp-lj-p2055d").duplexUnit());
        check(log, "P2035 未声明双面器", !com.jetprint.core.PrinterProfile.byId("hp-lj-p2035").duplexUnit());
        check(log, "ESC/POS 80mm：576 点 + 切刀",
                com.jetprint.core.PrinterProfile.byId("escpos-80").rollWidthDots() == 576
                        && com.jetprint.core.PrinterProfile.byId("escpos-80").cutter());
        check(log, "ESC/POS 58mm：384 点",
                com.jetprint.core.PrinterProfile.byId("escpos-58").rollWidthDots() == 384);

        int rollWidth = 384;
        int rollRows = 120;
        int rollBytes = (rollWidth + 7) / 8;
        SimpleRaster strip = new SimpleRaster(rollWidth, rollRows, rollBytes);
        java.io.ByteArrayOutputStream escBuffer = new java.io.ByteArrayOutputStream();
        com.jetprint.core.EscPosEncoder esc =
                new com.jetprint.core.EscPosEncoder(escBuffer, rollWidth, true, log);
        esc.writeHeader();
        esc.writePage(strip);
        esc.writeTrailer();
        byte[] escData = escBuffer.toByteArray();
        log.i("TEST", "ESC/POS 样本：" + escData.length + " 字节（" + rollWidth + "×" + rollRows + " 点）");
        check(log, "ESC/POS 以 ESC @ 初始化开头",
                (escData[0] & 0xFF) == 0x1B && escData[1] == '@');
        int bitmap = indexOfBytes(escData, new byte[]{0x1D, 'v', '0', 0});
        check(log, "ESC/POS 含 GS v 0 位图命令", bitmap >= 0);
        if (bitmap >= 0) {
            int x = (escData[bitmap + 5] & 0xFF) << 8 | (escData[bitmap + 4] & 0xFF);
            int y = (escData[bitmap + 7] & 0xFF) << 8 | (escData[bitmap + 6] & 0xFF);
            check(log, "ESC/POS 位图宽 = " + rollBytes + " 字节", x == rollBytes);
            check(log, "ESC/POS 位图高 = " + rollRows + " 行", y == rollRows);
            long tail = 10; // ESC d 3（页尾走纸）+ ESC d 4（任务尾走纸）+ GS V 1 0（半切）
            long payload = escData.length - (bitmap + 8) - tail;
            check(log, "ESC/POS 像素数据 = " + (rollBytes * rollRows) + " B",
                    payload == (long) rollBytes * rollRows);
        }
        check(log, "ESC/POS 结尾走纸 + 半切", endsWith(escData, new byte[]{0x1B, 'd', 4, 0x1D, 'V', 1, 0}));

        java.io.ByteArrayOutputStream escNoCut = new java.io.ByteArrayOutputStream();
        com.jetprint.core.EscPosEncoder esc2 =
                new com.jetprint.core.EscPosEncoder(escNoCut, rollWidth, false, log);
        esc2.writeHeader();
        esc2.writePage(strip);
        esc2.writeTrailer();
        check(log, "ESC/POS 无切刀机型不发切纸命令",
                !endsWith(escNoCut.toByteArray(), new byte[]{0x1D, 'V', 1, 0}));

        // ---------- 8. 照片模式（Floyd–Steinberg）----------
        int pw = 300;
        int ph = 60;
        byte[] gradient = new byte[pw * ph];
        for (int y = 0; y < ph; y++) {
            for (int x = 0; x < pw; x++) {
                gradient[y * pw + x] = (byte) (x * 255 / (pw - 1)); // 左黑右白的连续渐变
            }
        }
        JobOptions photoOpts = base.toBuilder()
                .outputDpi(300)
                .renderDpi(300)
                .photoMode(true)
                .build();
        com.jetprint.core.GrayPage photoPage = new com.jetprint.core.GrayPage(gradient, pw, ph, photoOpts);
        long photoBlack = countBlackBits(photoPage, pw);
        long photoTotal = (long) photoPage.heightPx() * pw;
        double photoRatio = 100.0 * photoBlack / photoTotal;
        log.i("TEST", "照片模式覆盖率 " + String.format(java.util.Locale.US, "%.1f%%", photoRatio));
        check(log, "照片模式覆盖率≈50%（误差扩散保留中间调）",
                photoRatio > 40.0 && photoRatio < 60.0);

        JobOptions thresholdOpts = base.toBuilder().outputDpi(300).renderDpi(300).build();
        com.jetprint.core.GrayPage hardPage = new com.jetprint.core.GrayPage(gradient, pw, ph, thresholdOpts);
        long hardBlack = countBlackBits(hardPage, pw);
        long hardTotal = (long) hardPage.heightPx() * pw;
        double hardRatio = 100.0 * hardBlack / hardTotal;
        log.i("TEST", "阈值模式覆盖率 " + String.format(java.util.Locale.US, "%.1f%%", hardRatio));
        check(log, "阈值模式与照片模式覆盖率不同（说明走了不同路径）",
                Math.abs(hardRatio - photoRatio) > 1.0);

        // ---------- 9. 收尾 ----------
        log.i("TEST", "──────────────────────────────");
        log.i("TEST", "通过 " + passed + " 项，失败 " + failed + " 项");
        if (failed == 0) {
            log.i("TEST", "结论：PASS —— 编码器自检全部通过，产物可直接送往打印机或 9100 端口");
        } else {
            log.e("TEST", "结论：FAIL —— 有 " + failed + " 项未通过，见上文");
        }
        log.close();

        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        System.out.println("log   : " + logsDir.resolve("selftest.log"));
        System.out.println("png   : " + png);
        System.out.println("pcl 1 : " + pcl1 + "  (" + bytes1 + " bytes)");
        System.out.println("pcl 2 : " + pcl2 + "  (" + bytes2 + " bytes)");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static long encodeOnePage(Path out, GrayPage page, JobOptions options, FilePrintLogger log)
            throws IOException {
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out.toFile()), 1 << 16)) {
            CountingOutputStream counting = new CountingOutputStream(os);
            Pcl5Encoder encoder = new Pcl5Encoder(counting, options, log);
            encoder.writeHeader();
            long t0 = System.nanoTime();
            encoder.writePage(page);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            encoder.writeTrailer();
            counting.flush();
            log.i("TEST", "编码耗时 " + ms + " ms（单页），输出 " + counting.count() + " 字节");
            return counting.count();
        }
    }

    private static long encodePages(Path out, int pageCount, JobOptions options, FilePrintLogger log)
            throws IOException {
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out.toFile()), 1 << 16)) {
            CountingOutputStream counting = new CountingOutputStream(os);
            Pcl5Encoder encoder = new Pcl5Encoder(counting, options, log);
            encoder.writeHeader();
            long t0 = System.nanoTime();
            for (int p = 1; p <= pageCount; p++) {
                BufferedImage img = renderTestPage(p, pageCount, options.sheetWidthPx(), options.sheetHeightPx(), options);
                int[] argb = img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
                img.flush();
                byte[] gray = GrayConverter.toGray(argb, options.sheetWidthPx() * options.sheetHeightPx());
                encoder.writePage(new GrayPage(gray, options.sheetWidthPx(), options.sheetHeightPx(), options));
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            encoder.writeTrailer();
            counting.flush();
            log.i("TEST", "编码耗时 " + ms + " ms（" + pageCount + " 页，含 AWT 渲染），输出 "
                    + counting.count() + " 字节");
            return counting.count();
        }
    }

    private static void reportInspection(FilePrintLogger log, String title, PclInspector.Result r, long fileBytes) {
        log.i("INSPECT", title + "：文件 " + fileBytes + " B，页 " + r.pages + "，行命令 " + r.rowCommands
                + "，首页 " + r.rowsInFirstPage + " 行 × " + r.rowBytesInFirstPage + " B，净荷 "
                + r.payloadBytes + " B");
        log.i("INSPECT", "  纸张 " + r.paperCommand + " / 方向与份数 " + r.copiesCommand
                + " / 双面 " + r.duplexCommand + " / 分辨率 " + r.resolutionCommand
                + " / PJL " + r.pjlHeader);
        if (!r.ok()) {
            for (String p : r.problems) {
                log.e("INSPECT", "  问题：" + p);
            }
        }
    }

    private static void check(FilePrintLogger log, String name, boolean condition) {
        if (condition) {
            passed++;
            log.i("CHECK", "PASS  " + name);
        } else {
            failed++;
            log.e("CHECK", "FAIL  " + name);
        }
    }

    // ------------------------------------------------------------------
    // 自检页绘制（AWT，无外网依赖）
    // ------------------------------------------------------------------
    private static BufferedImage renderTestPage(int pageNo, int totalPages, int w, int h, JobOptions options) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.BLACK);

        int margin = Math.round(w * 0.05f); // 约 10mm

        // 外框 + 角标，用来判断是否有裁切/偏移
        g.setStroke(new BasicStroke(3f));
        g.drawRect(margin, margin, w - margin * 2, h - margin * 2);
        g.setStroke(new BasicStroke(1f));
        g.drawLine(margin, margin + 40, w - margin, margin + 40);

        Font fTitle = cjkFont(Font.BOLD, 92);
        Font fBig = cjkFont(Font.BOLD, 52);
        Font fBody = cjkFont(Font.PLAIN, 34);
        Font fSmall = cjkFont(Font.PLAIN, 22);

        g.setFont(fTitle);
        g.drawString("JetPrint 自检页", margin + 30, margin + 150);

        g.setFont(fBig);
        g.drawString("目标机型：HP LaserJet P2055d / PCL5 光栅", margin + 30, margin + 250);

        g.setFont(fBody);
        String[] info = {
                "页面：" + pageNo + " / " + totalPages,
                "纸张：" + options.paper().label(),
                "渲染：" + options.renderDpi() + " dpi（手机端）",
                "输出：" + options.outputDpi() + " dpi（PCL 光栅）",
                "双面：" + options.duplex().label() + "    份数：" + options.copies(),
                "阈值：" + options.threshold() + "    抖动：" + (options.dither() ? "Bayer 8×8" : "关闭"),
                "生成时间：" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
        };
        int y = margin + 340;
        for (String line : info) {
            g.drawString(line, margin + 40, y);
            y += 52;
        }

        // 灰度渐变（检验二值与抖动）
        y += 20;
        g.drawString("灰度渐变 16 级（检验阈值/抖动）：", margin + 40, y);
        y += 24;
        int barW = (w - margin * 2 - 80) / 16;
        for (int i = 0; i < 16; i++) {
            int v = 255 - i * 17;
            g.setColor(new Color(v, v, v));
            g.fillRect(margin + 40 + i * barW, y, barW, 90);
        }
        g.setColor(Color.BLACK);
        g.drawRect(margin + 40, y, barW * 16, 90);
        y += 150;

        // 细线阶梯（1/2/4/8 px），检验光栅是否丢行
        g.drawString("线宽阶梯（1/2/4/8 px）：", margin + 40, y);
        y += 20;
        int[] widths = {1, 2, 4, 8};
        for (int i = 0; i < widths.length; i++) {
            g.setStroke(new BasicStroke(widths[i]));
            g.drawLine(margin + 40, y + i * 40, w - margin - 40, y + i * 40);
        }
        g.setStroke(new BasicStroke(1f));
        y += 200;

        // 表格
        g.drawString("表格与对齐：", margin + 40, y);
        y += 20;
        int cw = (w - margin * 2 - 80) / 4;
        int rh = 60;
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                int x = margin + 40 + c * cw;
                g.drawRect(x, y + r * rh, cw, rh);
                g.setFont(fSmall);
                g.drawString("R" + r + "C" + c, x + 10, y + r * rh + 34);
            }
        }
        y += rh * 4 + 60;

        // 小字密集区（检验 300dpi → 600dpi 的可读性）
        g.setFont(fSmall);
        for (int i = 0; i < 6; i++) {
            g.drawString("小字测试 0123456789 —— 这一段用于检查 300dpi 渲染经 2 倍放大后是否仍可辨认。",
                    margin + 40, y + i * 34);
        }

        // 页脚
        g.setFont(fSmall);
        g.drawString("JetPrint · 手机 OTG / 网络直连打印 · 本页由自检程序绘制", margin + 40, h - margin - 40);
        g.dispose();
        return img;
    }

    private static Font cjkFont(int style, int size) {
        String[] candidates = {"Microsoft YaHei", "微软雅黑", "SimSun", "Noto Sans CJK SC", Font.SANS_SERIF};
        for (String name : candidates) {
            Font f = new Font(name, style, size);
            if (f.canDisplay('打')) {
                return f;
            }
        }
        return new Font(Font.SANS_SERIF, style, size);
    }

    /** 统计写出字节数，用于核对"净荷 = 行数×行宽"这条等式。 */
    private static final class CountingOutputStream extends OutputStream {
        private final OutputStream delegate;
        private long count;

        CountingOutputStream(OutputStream delegate) {
            this.delegate = delegate;
        }

        long count() {
            return count;
        }

        @Override
        public void write(int b) throws IOException {
            delegate.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            delegate.write(b, off, len);
            count += len;
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }

    /** 只统计前 widthPx 位，忽略行尾补齐位。 */
    private static long countBlackBits(com.jetprint.core.RasterPage page, int widthPx) {
        long black = 0;
        for (int y = 0; y < page.heightPx(); y++) {
            byte[] row = page.row(y);
            for (int x = 0; x < widthPx; x++) {
                if ((row[x >> 3] & (0x80 >>> (x & 7))) != 0) {
                    black++;
                }
            }
        }
        return black;
    }

    private static int indexOfBytes(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int k = 0; k < needle.length; k++) {
                if (haystack[i + k] != needle[k]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static boolean endsWith(byte[] data, byte[] tail) {
        if (data.length < tail.length) {
            return false;
        }
        for (int i = 0; i < tail.length; i++) {
            if (data[data.length - tail.length + i] != tail[i]) {
                return false;
            }
        }
        return true;
    }

    /** 自检用的极简光栅：横向竖条纹，便于核对行宽与行数。 */
    private static final class SimpleRaster implements com.jetprint.core.RasterPage {
        private final int widthPx;
        private final int rows;
        private final int rowBytes;

        SimpleRaster(int widthPx, int rows, int rowBytes) {
            this.widthPx = widthPx;
            this.rows = rows;
            this.rowBytes = rowBytes;
        }

        @Override
        public int widthPx() {
            return widthPx;
        }

        @Override
        public int heightPx() {
            return rows;
        }

        @Override
        public int rowBytes() {
            return rowBytes;
        }

        @Override
        public byte[] row(int index) {
            byte[] r = new byte[rowBytes];
            if (index % 10 == 0) {
                java.util.Arrays.fill(r, (byte) 0xFF);
            }
            return r;
        }
    }

    private SelfTest() {
    }

    private static void unused(ByteArrayOutputStream s, File f) {
        // 保留占位，避免误删 import（工具类不参与构建路径）
    }
}
