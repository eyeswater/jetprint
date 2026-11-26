package com.jetprint.core.office;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** XLSX 的语义模型：工作表 → 行 → 单元格（值 + 少量样式）。 */
public final class Xlsx {

    public enum CellType { TEXT, NUMBER, BOOL, DATE }

    public static final class Cell {
        public int column;
        public String text = "";
        public CellType type = CellType.TEXT;
        public boolean bold;
        public TextAlign align = TextAlign.LEFT;
        public int color = 0xFF000000;
    }

    public static final class Row {
        public int index;         // 1 起
        public double heightPt = 14.0;
        public boolean customHeight;
        public final List<Cell> cells = new ArrayList<>();
    }

    public static final class Sheet {
        public String name = "Sheet1";
        public final List<Row> rows = new ArrayList<>();
        /** 列宽，单位是"字符数"（Excel 默认 8.43）。 */
        public final Map<Integer, Double> columnWidthChars = new LinkedHashMap<>();
        public int maxColumn;

        public double columnWidth(int col) {
            Double w = columnWidthChars.get(col);
            return w == null ? 8.43 : w;
        }
    }

    public static final class Workbook {
        public final List<Sheet> sheets = new ArrayList<>();
    }
}
