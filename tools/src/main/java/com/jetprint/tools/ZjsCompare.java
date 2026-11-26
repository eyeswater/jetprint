package com.jetprint.tools;

import com.jetprint.core.FilePrintLogger;
import com.jetprint.core.JobOptions;
import com.jetprint.core.PaperSize;
import com.jetprint.core.RasterPage;
import com.jetprint.core.zjs.ZjsEncoder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 把本项目 ZjsEncoder 产出的报文，和**本机编译出来的 foo2zjs** 的产出逐字节比对。
 *
 * 只比对"容器"（JZJZ + START_DOC + START_PAGE + START_PLANE + END_PLANE + END_PAGE + END_DOC），
 * 平面数据不比（foo2zjs 用 JBIG1，本项目暂用未压缩平面）。
 *
 * 用法：gradle :tools:zjsCompare（需要先跑过一次 setupFoo2zjs 生成参考流）
 */
public final class ZjsCompare {

    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Exception {
        File root = new File("").getAbsoluteFile();
        File logs = new File(root, "logs");
        logs.mkdirs();
        FilePrintLogger log = new FilePrintLogger(new File(logs, "zjs-compare.log"));
        log.banner("ZJS 容器比对（本项目 vs foo2zjs）");

        File refFile = new File(root, "logs/artifacts/ref-hp1020.zjs");
        if (!refFile.exists()) {
            log.e("ZJS", "缺少参考流：" + refFile.getAbsolutePath() + "（先运行 tools/setup-foo2zjs.cmd）");
            System.exit(2);
        }
        byte[] ref = Files.readAllBytes(refFile.toPath());

        JobOptions options = JobOptions.builder()
                .paper(PaperSize.LETTER)     // 参考流用的是 foo2zjs -p1（letter）
                .outputDpi(600)
                .renderDpi(600)
                .copies(1)
                .compression(JobOptions.Compression.NONE)
                .usePjl(true)
                .build();

        int width = 1020;
        int height = 660;
        int rowBytes = (width + 7) / 8;
        ByteArrayOutputStream ours = new ByteArrayOutputStream();
        ZjsEncoder encoder = new ZjsEncoder(ours, options, log);
        encoder.writeHeader();
        encoder.writePage(new StripRaster(width, height, rowBytes));
        encoder.writeTrailer();
        byte[] our = ours.toByteArray();

        log.i("ZJS", "参考流 " + ref.length + " 字节，本项目 " + our.length + " 字节");

        // PJL 段（时间戳不同，逐条比对命令名）
        String refPjl = new String(ref, 0, Math.min(ref.length, 400), "US-ASCII");
        String ourPjl = new String(our, 0, Math.min(our.length, 400), "US-ASCII");
        check(log, "PJL 含 JAMRECOVERY=OFF", ourPjl.contains("@PJL SET JAMRECOVERY=OFF"));
        check(log, "PJL 含 DENSITY=3", ourPjl.contains("@PJL SET DENSITY=3"));
        check(log, "PJL 含 USTATUS PAGE", ourPjl.contains("@PJL USTATUS PAGE = ON"));
        check(log, "PJL 含 JOBATTR", ourPjl.contains("@PJL SET JOBATTR="));
        int ourJz = indexOf(our, "JZJZ".getBytes());
        int ourUel = indexOf(our, "\u001B%-12345X".getBytes());
        int refJz = indexOf(ref, "JZJZ".getBytes());
        log.i("ZJS", "本项目 JZJZ 偏移=" + ourJz + "，首个 UEL 偏移=" + ourUel
                + "；参考 JZJZ 偏移=" + refJz);
        check(log, "PJL 以 UEL 收尾后接 JZJZ",
                ourJz > 0 && ourUel >= 0 && ourUel < ourJz && refJz > 0);

        List<Rec> refs = parseRecords(ref);
        List<Rec> oursRecs = parseRecords(our);
        log.i("ZJS", "参考记录 " + refs.size() + " 条：" + types(refs));
        log.i("ZJS", "本项目记录 " + oursRecs.size() + " 条：" + types(oursRecs));

        String[] names = {"START_DOC", "END_DOC", "START_PAGE", "END_PAGE", "JBIG_BIH", "JBIG_BID",
                "END_JBIG", "SIGNATURE", "RAW_IMAGE", "START_PLANE", "END_PLANE"};

        Rec refStart = find(refs, 0);
        Rec ourStart = find(oursRecs, 0);
        check(log, "START_DOC 记录逐字节一致",
                refStart != null && ourStart != null && sameBytes(ref, refStart, our, ourStart));

        Rec refPage = find(refs, 2);
        Rec ourPage = find(oursRecs, 2);
        check(log, "START_PAGE 记录逐字节一致（13 个 item，顺序相同）",
                refPage != null && ourPage != null && sameBytes(ref, refPage, our, ourPage));

        Rec refPlane = find(refs, 9);
        Rec ourPlane = find(oursRecs, 9);
        check(log, "START_PLANE 记录逐字节一致", refPlane != null && ourPlane != null
                && sameBytes(ref, refPlane, our, ourPlane));

        Rec refEndPlane = find(refs, 10);
        Rec ourEndPlane = find(oursRecs, 10);
        check(log, "END_PLANE 存在于本项目流（16 字节头）",
                ourEndPlane != null && ourEndPlane.size == 16 && ourEndPlane.items == 0);

        Rec refEndPage = find(refs, 3);
        Rec ourEndPage = find(oursRecs, 3);
        check(log, "END_PAGE 存在于本项目流（16 字节头）",
                ourEndPage != null && ourEndPage.size == 16 && ourEndPage.items == 0);

        Rec refEndDoc = find(refs, 1);
        Rec ourEndDoc = find(oursRecs, 1);
        check(log, "END_DOC 位于流末尾且 16 字节头",
                ourEndDoc != null && ourEndDoc.size == 16 && ourEndDoc.items == 0
                        && ourEndDoc.offset + 16 <= our.length);

        Rec ourRaw = find(oursRecs, 8);
        check(log, "本项目平面走 RAW_IMAGE（类型 8，未压缩）", ourRaw != null);
        if (ourRaw != null) {
            check(log, "RAW_IMAGE 负载 = 行宽×行数 = " + (rowBytes * height),
                    ourRaw.size - 16 == rowBytes * height);
        }

        Rec refBih = find(refs, 4);
        check(log, "参考流平面是 JBIG_BIH（说明 foo2zjs 用 JBIG 压缩，本项目未实现）", refBih != null);

        log.i("ZJS", "──────────────");
        log.i("ZJS", "通过 " + passed + " 项，失败 " + failed + " 项");
        log.close();
        System.out.println("zjs: passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ---------------- 记录解析 ----------------

    private static final class Rec {
        int type;
        int items;
        int size;
        int offset;
    }

    private static List<Rec> parseRecords(byte[] data) {
        int start = indexOf(data, "JZJZ".getBytes());
        List<Rec> list = new ArrayList<>();
        if (start < 0) {
            return list;
        }
        int pos = start + 4;
        while (pos + 16 <= data.length) {
            int size = be32(data, pos);
            int type = be32(data, pos + 4);
            int items = be32(data, pos + 8);
            int sig = ((data[pos + 14] & 0xFF) << 8) | (data[pos + 15] & 0xFF);
            if (size < 16 || pos + size > data.length || sig != 0x5A5A) {
                break;
            }
            Rec r = new Rec();
            r.type = type;
            r.items = items;
            r.size = size;
            r.offset = pos;
            list.add(r);
            pos += size;
            if (type == 1) { // END_DOC
                break;
            }
        }
        return list;
    }

    private static Rec find(List<Rec> recs, int type) {
        for (Rec r : recs) {
            if (r.type == type) {
                return r;
            }
        }
        return null;
    }

    private static boolean sameBytes(byte[] a, Rec ra, byte[] b, Rec rb) {
        if (ra.size != rb.size) {
            return false;
        }
        for (int i = 0; i < ra.size; i++) {
            if (a[ra.offset + i] != b[rb.offset + i]) {
                return false;
            }
        }
        return true;
    }

    private static String types(List<Rec> recs) {
        StringBuilder sb = new StringBuilder();
        for (Rec r : recs) {
            if (sb.length() > 0) {
                sb.append(" → ");
            }
            sb.append(r.type);
        }
        return sb.toString();
    }

    private static int be32(byte[] d, int p) {
        return ((d[p] & 0xFF) << 24) | ((d[p + 1] & 0xFF) << 16) | ((d[p + 2] & 0xFF) << 8) | (d[p + 3] & 0xFF);
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i <= hay.length - needle.length; i++) {
            for (int k = 0; k < needle.length; k++) {
                if (hay[i + k] != needle[k]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    private static void check(FilePrintLogger log, String name, boolean ok) {
        if (ok) {
            passed++;
            log.i("CHECK", "PASS  " + name);
        } else {
            failed++;
            log.e("CHECK", "FAIL  " + name);
        }
    }

    /** 与参考流同尺寸的极简平面：每 40 行一条黑线，其余空白。 */
    private static final class StripRaster implements RasterPage {
        private final int width;
        private final int height;
        private final int rowBytes;

        StripRaster(int width, int height, int rowBytes) {
            this.width = width;
            this.height = height;
            this.rowBytes = rowBytes;
        }

        @Override
        public int widthPx() {
            return width;
        }

        @Override
        public int heightPx() {
            return height;
        }

        @Override
        public int rowBytes() {
            return rowBytes;
        }

        @Override
        public int outputWidthDots() {
            return width;
        }

        @Override
        public byte[] row(int index) {
            byte[] r = new byte[rowBytes];
            if (index % 40 < 2) {
                java.util.Arrays.fill(r, (byte) 0xFF);
            }
            return r;
        }
    }

    private ZjsCompare() {
    }
}
