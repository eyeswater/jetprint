package com.jetprint.tools;

import com.jetprint.core.FilePrintLogger;
import com.jetprint.core.office.Docx;
import com.jetprint.core.office.DocxParser;
import com.jetprint.core.office.OfficePackage;
import com.jetprint.core.office.Pptx;
import com.jetprint.core.office.PptxParser;
import com.jetprint.core.office.Xlsx;
import com.jetprint.core.office.XlsxParser;

import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

/**
 * Office 解析自检：拿 python-docx / openpyxl / python-pptx 生成的样本，
 * 在 PC 上跑一遍解析器，核对"能读出多少东西"，并把抽取出的文本落盘供人眼比对。
 *
 * 为什么要在 PC 上单独测：core 里的解析器是纯 Java（SAX），Android 与 JVM 共用；
 * 先在 JVM 上验数据抽取正确，再上真机验渲染，出了问题能一眼分清是"解析错"还是"排版错"。
 */
public final class OfficeTest {

    private static int passed;
    private static int failed;
    private static final StringBuilder EXTRACT = new StringBuilder();

    public static void main(String[] args) throws Exception {
        File root = new File("").getAbsoluteFile();
        File dataDir = new File(root, args.length > 0 ? args[0] : "testdata");
        File logsDir = new File(root, "logs");
        logsDir.mkdirs();
        FilePrintLogger log = new FilePrintLogger(new File(logsDir, "office-test.log"));
        log.banner("Office 解析自检");
        log.i("OFFICE", "样本目录 " + dataDir.getAbsolutePath());

        testDocx(new File(dataDir, "sample.docx"), log);
        testXlsx(new File(dataDir, "sample.xlsx"), log);
        testPptx(new File(dataDir, "sample.pptx"), log);

        File extract = new File(logsDir, "office-extract.txt");
        Files.write(extract.toPath(), EXTRACT.toString().getBytes("UTF-8"));
        log.i("OFFICE", "抽取文本已写入 " + extract.getAbsolutePath());

        log.i("OFFICE", "──────────────");
        log.i("OFFICE", "通过 " + passed + " 项，失败 " + failed + " 项");
        log.close();
        System.out.println("office: passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void testDocx(File file, FilePrintLogger log) throws Exception {
        log.i("DOCX", "解析 " + file.getName() + "（" + file.length() + " 字节）");
        try (OfficePackage pkg = OfficePackage.read(Files.readAllBytes(file.toPath()))) {
            Docx.Document doc = DocxParser.parse(pkg);
            int paragraphs = 0;
            int tables = 0;
            int images = 0;
            int chars = 0;
            int boldRuns = 0;
            int headings = 0;
            for (Docx.Block block : doc.blocks) {
                if (block.type == Docx.Block.Type.PARAGRAPH) {
                    paragraphs++;
                    if (block.paragraph.headingLevel > 0) {
                        headings++;
                    }
                    chars += block.paragraph.plainText().length();
                    for (Docx.Run run : block.paragraph.runs) {
                        if (run.bold) {
                            boldRuns++;
                        }
                        if (run.isImage) {
                            images++;
                        }
                    }
                } else if (block.type == Docx.Block.Type.TABLE) {
                    tables++;
                }
            }
            log.i("DOCX", "块=" + doc.blocks.size() + " 段落=" + paragraphs + " 表格=" + tables
                    + " 图片=" + images + " 字符=" + chars + " 粗体片段=" + boldRuns + " 标题=" + headings
                    + " 页面=" + fmt(doc.pageWidthPt) + "×" + fmt(doc.pageHeightPt) + "pt"
                    + " 边距=" + fmt(doc.marginLeftPt) + "/" + fmt(doc.marginTopPt));

            EXTRACT.append("===== DOCX =====\n");
            for (Docx.Block block : doc.blocks) {
                if (block.type == Docx.Block.Type.PARAGRAPH) {
                    EXTRACT.append(block.paragraph.plainText()).append('\n');
                } else if (block.type == Docx.Block.Type.TABLE) {
                    for (Docx.Row row : block.table.rows) {
                        for (Docx.Cell cell : row.cells) {
                            for (Docx.Paragraph p : cell.paragraphs) {
                                EXTRACT.append('[').append(p.plainText()).append("] ");
                            }
                        }
                        EXTRACT.append('\n');
                    }
                }
            }
            EXTRACT.append('\n');

            check(log, "DOCX 段落数 ≥ 120", paragraphs >= 120);
            check(log, "DOCX 识别到 1 个表格", tables == 1);
            check(log, "DOCX 表格 3×3", countTableCells(doc) == 9);
            check(log, "DOCX 有标题块（Heading1）", headings >= 1);
            check(log, "DOCX 中文可抽取", containsText(doc, "JetPrint Office 测试文档"));
            check(log, "DOCX 粗体片段被识别", boldRuns >= 1);
            check(log, "DOCX 页面尺寸合理（≥300pt）", doc.pageWidthPt > 300 && doc.pageHeightPt > 300);
            check(log, "DOCX 分页符被识别", hasPageBreak(doc));
        }
    }

    private static void testXlsx(File file, FilePrintLogger log) throws Exception {
        log.i("XLSX", "解析 " + file.getName() + "（" + file.length() + " 字节）");
        try (OfficePackage pkg = OfficePackage.read(Files.readAllBytes(file.toPath()))) {
            Xlsx.Workbook wb = XlsxParser.parse(pkg);
            Xlsx.Sheet sheet = wb.sheets.isEmpty() ? null : wb.sheets.get(0);
            if (sheet == null) {
                check(log, "XLSX 至少一张工作表", false);
                return;
            }
            int numbers = 0;
            int rightAligned = 0;
            for (Xlsx.Row row : sheet.rows) {
                for (Xlsx.Cell cell : row.cells) {
                    if (cell.type == Xlsx.CellType.NUMBER) {
                        numbers++;
                        if (cell.align == com.jetprint.core.office.TextAlign.RIGHT) {
                            rightAligned++;
                        }
                    }
                }
            }
            log.i("XLSX", "工作表=" + wb.sheets.size() + " 名称=" + sheet.name
                    + " 行=" + sheet.rows.size() + " 最大列=" + XlsxParser.columnName(sheet.maxColumn)
                    + " 数字单元格=" + numbers + " A列宽=" + fmt(sheet.columnWidth(0)));

            EXTRACT.append("===== XLSX (").append(sheet.name).append(") =====\n");
            for (int i = 0; i < Math.min(8, sheet.rows.size()); i++) {
                Xlsx.Row row = sheet.rows.get(i);
                StringBuilder sb = new StringBuilder("row ").append(row.index).append(": ");
                for (Xlsx.Cell cell : row.cells) {
                    sb.append(XlsxParser.columnName(cell.column)).append('=').append(cell.text).append("  ");
                }
                EXTRACT.append(sb).append('\n');
            }
            EXTRACT.append('\n');

            check(log, "XLSX 行数 ≥ 50", sheet.rows.size() >= 50);
            check(log, "XLSX 首行为 4 列文本", sheet.rows.get(0).cells.size() == 4);
            check(log, "XLSX 数字单元格存在且右对齐", numbers > 20 && rightAligned == numbers);
            check(log, "XLSX 共享字符串解出中文表头",
                    sheet.rows.get(0).cells.get(0).text.equals("产品"));
            check(log, "XLSX 列宽被读入（A 列 18 字符）",
                    Math.abs(sheet.columnWidth(0) - 18.0) < 0.6);
        }
    }

    private static void testPptx(File file, FilePrintLogger log) throws Exception {
        log.i("PPTX", "解析 " + file.getName() + "（" + file.length() + " 字节）");
        try (OfficePackage pkg = OfficePackage.read(Files.readAllBytes(file.toPath()))) {
            Pptx.Deck deck = PptxParser.parse(pkg);
            int shapes = 0;
            int paragraphs = 0;
            StringBuilder allText = new StringBuilder();
            for (Pptx.Slide slide : deck.slides) {
                shapes += slide.shapes.size();
                for (Pptx.Shape shape : slide.shapes) {
                    for (Pptx.Paragraph p : shape.paragraphs) {
                        paragraphs++;
                        for (Pptx.Run run : p.runs) {
                            allText.append(run.text);
                        }
                    }
                }
            }
            log.i("PPTX", "幻灯片=" + deck.slides.size() + " 形状=" + shapes + " 段落=" + paragraphs
                    + " 尺寸=" + fmt(deck.widthPt) + "×" + fmt(deck.heightPt) + "pt");

            EXTRACT.append("===== PPTX =====\n").append(allText).append("\n\n");

            check(log, "PPTX 幻灯片数 = 2", deck.slides.size() == 2);
            check(log, "PPTX 每页都有形状", deck.slides.size() == 2
                    && deck.slides.get(0).shapes.size() >= 1 && deck.slides.get(1).shapes.size() >= 1);
            check(log, "PPTX 抽到标题文字", allText.toString().contains("JetPrint PPTX 测试"));
            check(log, "PPTX 抽到正文文字", allText.toString().contains("要点一"));
            check(log, "PPTX 尺寸接近 10×7.5in", Math.abs(deck.widthPt - 720) < 6 && Math.abs(deck.heightPt - 540) < 6);
        }
    }

    private static int countTableCells(Docx.Document doc) {
        for (Docx.Block block : doc.blocks) {
            if (block.type == Docx.Block.Type.TABLE) {
                int n = 0;
                for (Docx.Row row : block.table.rows) {
                    n += row.cells.size();
                }
                return n;
            }
        }
        return 0;
    }

    private static boolean hasPageBreak(Docx.Document doc) {
        for (Docx.Block block : doc.blocks) {
            if (block.type == Docx.Block.Type.PAGE_BREAK) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsText(Docx.Document doc, String needle) {
        for (Docx.Block block : doc.blocks) {
            if (block.type == Docx.Block.Type.PARAGRAPH
                    && block.paragraph.plainText().contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static String fmt(double v) {
        return String.format(Locale.US, "%.1f", v);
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

    private OfficeTest() {
    }
}
