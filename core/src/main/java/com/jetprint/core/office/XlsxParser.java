package com.jetprint.core.office;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * XLSX 解析：sharedStrings + styles + 每个 worksheet。
 * 覆盖：文本/数字/布尔/日期（按内置 numFmt 判断）、粗体、对齐、列宽、行高。
 * 不覆盖：公式重算（读缓存值）、合并单元格、条件格式、图表。
 */
public final class XlsxParser {

    private XlsxParser() {
    }

    public static Xlsx.Workbook parse(OfficePackage pkg) throws IOException {
        List<String> shared = readSharedStrings(pkg);
        StyleTable styles = readStyles(pkg);

        Xlsx.Workbook wb = new Xlsx.Workbook();
        XmlNode workbook = pkg.xml("xl/workbook.xml");
        Map<String, String> rels = pkg.rels("xl/_rels/workbook.xml.rels", "xl");
        XmlNode sheets = workbook.child("sheets");
        if (sheets == null) {
            return wb;
        }
        for (XmlNode sheet : sheets.childrenNamed("sheet")) {
            String name = sheet.attr("name", "Sheet");
            String rid = sheet.attr("id");
            String path = rid == null ? null : rels.get(rid);
            if (path == null || !pkg.has(path)) {
                continue;
            }
            Xlsx.Sheet parsed = parseSheet(pkg, path, name, shared, styles);
            wb.sheets.add(parsed);
        }
        return wb;
    }

    private static List<String> readSharedStrings(OfficePackage pkg) throws IOException {
        List<String> list = new ArrayList<>();
        if (!pkg.has("xl/sharedStrings.xml")) {
            return list;
        }
        XmlNode root = pkg.xml("xl/sharedStrings.xml");
        for (XmlNode si : root.childrenNamed("si")) {
            StringBuilder sb = new StringBuilder();
            for (XmlNode t : si.findAll("t")) {
                sb.append(t.textContent());
            }
            list.add(sb.toString());
        }
        return list;
    }

    /** fontId → 是否粗体；xfIndex → (bold, numFmtId)。 */
    private static final class StyleTable {
        final List<Boolean> fontBold = new ArrayList<>();
        final List<int[]> xf = new ArrayList<>(); // {fontId, numFmtId}

        boolean bold(int xfIndex) {
            if (xfIndex < 0 || xfIndex >= xf.size()) {
                return false;
            }
            int fontId = xf.get(xfIndex)[0];
            return fontId >= 0 && fontId < fontBold.size() && fontBold.get(fontId);
        }

        int numFmt(int xfIndex) {
            if (xfIndex < 0 || xfIndex >= xf.size()) {
                return 0;
            }
            return xf.get(xfIndex)[1];
        }
    }

    private static StyleTable readStyles(OfficePackage pkg) throws IOException {
        StyleTable table = new StyleTable();
        if (!pkg.has("xl/styles.xml")) {
            return table;
        }
        XmlNode styles = pkg.xml("xl/styles.xml");
        XmlNode fonts = styles.child("fonts");
        if (fonts != null) {
            for (XmlNode font : fonts.childrenNamed("font")) {
                table.fontBold.add(font.child("b") != null);
            }
        }
        XmlNode cellXfs = styles.child("cellXfs");
        if (cellXfs != null) {
            for (XmlNode xf : cellXfs.childrenNamed("xf")) {
                table.xf.add(new int[]{xf.intAttr("fontId", -1), xf.intAttr("numFmtId", 0)});
            }
        }
        return table;
    }

    private static Xlsx.Sheet parseSheet(
            OfficePackage pkg,
            String path,
            String name,
            List<String> shared,
            StyleTable styles
    ) throws IOException {
        Xlsx.Sheet sheet = new Xlsx.Sheet();
        sheet.name = name;
        XmlNode root = pkg.xml(path);

        XmlNode cols = root.child("cols");
        if (cols != null) {
            for (XmlNode col : cols.childrenNamed("col")) {
                int min = col.intAttr("min", 1);
                int max = col.intAttr("max", min);
                double width = col.doubleAttr("width", 8.43);
                for (int c = min; c <= Math.min(max, min + 200); c++) {
                    sheet.columnWidthChars.put(c - 1, width);
                }
            }
        }

        XmlNode data = root.child("sheetData");
        if (data == null) {
            return sheet;
        }
        for (XmlNode rowNode : data.childrenNamed("row")) {
            Xlsx.Row row = new Xlsx.Row();
            row.index = rowNode.intAttr("r", sheet.rows.size() + 1);
            double ht = rowNode.doubleAttr("ht", 0);
            if (ht > 0) {
                row.heightPt = ht;
                row.customHeight = rowNode.attr("customHeight") != null;
            }
            for (XmlNode c : rowNode.childrenNamed("c")) {
                String ref = c.attr("r", "");
                int colIndex = columnIndex(ref);
                String type = c.attr("t", "n");
                int styleIndex = c.intAttr("s", -1);

                Xlsx.Cell cell = new Xlsx.Cell();
                cell.column = colIndex;
                cell.bold = styles.bold(styleIndex);

                XmlNode v = c.child("v");
                String raw = v == null ? null : v.textContent();

                switch (type) {
                    case "s": {
                        int idx = raw == null ? -1 : (int) Double.parseDouble(raw);
                        cell.text = (idx >= 0 && idx < shared.size()) ? shared.get(idx) : "";
                        cell.type = Xlsx.CellType.TEXT;
                        break;
                    }
                    case "inlineStr": {
                        XmlNode is = c.child("is");
                        cell.text = is == null ? "" : is.textContent();
                        cell.type = Xlsx.CellType.TEXT;
                        break;
                    }
                    case "str": {
                        cell.text = raw == null ? "" : raw;
                        cell.type = Xlsx.CellType.TEXT;
                        break;
                    }
                    case "b": {
                        cell.text = "1".equals(raw) ? "TRUE" : "FALSE";
                        cell.type = Xlsx.CellType.BOOL;
                        cell.align = TextAlign.CENTER;
                        break;
                    }
                    case "e": {
                        cell.text = raw == null ? "#ERR" : raw;
                        cell.type = Xlsx.CellType.TEXT;
                        break;
                    }
                    case "d": {
                        cell.text = raw == null ? "" : raw;
                        cell.type = Xlsx.CellType.DATE;
                        break;
                    }
                    default: {
                        if (raw == null) {
                            cell.text = "";
                            cell.type = Xlsx.CellType.TEXT;
                        } else {
                            int fmt = styles.numFmt(styleIndex);
                            if (isDateFormat(fmt)) {
                                cell.text = formatExcelDate(Double.parseDouble(raw));
                                cell.type = Xlsx.CellType.DATE;
                            } else {
                                cell.text = formatNumber(Double.parseDouble(raw));
                                cell.type = Xlsx.CellType.NUMBER;
                            }
                            if (cell.type == Xlsx.CellType.NUMBER) {
                                cell.align = TextAlign.RIGHT;
                            }
                        }
                        break;
                    }
                }
                if (!cell.text.isEmpty()) {
                    row.cells.add(cell);
                    sheet.maxColumn = Math.max(sheet.maxColumn, colIndex);
                }
            }
            sheet.rows.add(row);
        }
        return sheet;
    }

    private static boolean isDateFormat(int numFmtId) {
        return (numFmtId >= 14 && numFmtId <= 22) || (numFmtId >= 45 && numFmtId <= 47);
    }

    private static String formatNumber(double value) {
        if (Math.abs(value - Math.rint(value)) < 1e-9) {
            return String.valueOf((long) Math.rint(value));
        }
        return String.format(java.util.Locale.US, "%.2f", value);
    }

    /** Excel 序列日期 → yyyy-MM-dd（1900 基准，含 1900-02-29 的历史 bug）。 */
    private static String formatExcelDate(double serial) {
        long days = (long) Math.floor(serial);
        java.util.Calendar cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        cal.clear();
        cal.set(1899, java.util.Calendar.DECEMBER, 30);
        cal.add(java.util.Calendar.DAY_OF_MONTH, (int) days);
        return String.format(
                java.util.Locale.US, "%04d-%02d-%02d",
                cal.get(java.util.Calendar.YEAR),
                cal.get(java.util.Calendar.MONTH) + 1,
                cal.get(java.util.Calendar.DAY_OF_MONTH)
        );
    }

    /** "BC12" → 54（0 起）。 */
    public static int columnIndex(String ref) {
        int col = 0;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                col = col * 26 + (c - 'A' + 1);
            } else if (c >= 'a' && c <= 'z') {
                col = col * 26 + (c - 'a' + 1);
            } else {
                break;
            }
        }
        return Math.max(0, col - 1);
    }

    public static String columnName(int index) {
        StringBuilder sb = new StringBuilder();
        int n = index + 1;
        while (n > 0) {
            int rem = (n - 1) % 26;
            sb.insert(0, (char) ('A' + rem));
            n = (n - 1) / 26;
        }
        return sb.toString();
    }
}
