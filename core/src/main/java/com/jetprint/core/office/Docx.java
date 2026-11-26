package com.jetprint.core.office;

import java.util.ArrayList;
import java.util.List;

/**
 * DOCX 的语义模型（不含排版）：段落、表格、图片、分页符 + 页面尺寸/页边距。
 * 真正的换行与分页在渲染端做（那里才有字体度量）。
 */
public final class Docx {

    public static final class Run {
        public String text = "";
        public boolean bold;
        public boolean italic;
        public boolean underline;
        public double sizePt = 10.5;
        public int color = 0xFF000000; // ARGB
        public String fontName = "sans";
        public boolean isImage;
        public byte[] image;
        public double imageWidthPt;
        public double imageHeightPt;
    }

    public static final class Paragraph {
        public final List<Run> runs = new ArrayList<>();
        public TextAlign align = TextAlign.LEFT;
        public boolean listItem;
        public int listLevel;
        public int headingLevel; // 0 = 正文，1..6 = Heading
        public double spaceBeforePt;
        public double spaceAfterPt = 2;
        public double lineSpacing = 1.15;
        public double indentLeftPt;

        public String plainText() {
            StringBuilder sb = new StringBuilder();
            for (Run r : runs) {
                if (!r.isImage) {
                    sb.append(r.text);
                }
            }
            return sb.toString();
        }
    }

    public static final class Cell {
        public final List<Paragraph> paragraphs = new ArrayList<>();
        public int colSpan = 1;
    }

    public static final class Row {
        public final List<Cell> cells = new ArrayList<>();
        public boolean header;
    }

    public static final class Table {
        public final List<Row> rows = new ArrayList<>();
        public double widthPt;
    }

    public static final class Block {
        public enum Type { PARAGRAPH, TABLE, IMAGE, PAGE_BREAK }

        public Type type = Type.PARAGRAPH;
        public Paragraph paragraph;
        public Table table;
        public byte[] image;
        public double imageWidthPt;
        public double imageHeightPt;
    }

    public static final class Document {
        public final List<Block> blocks = new ArrayList<>();
        public double pageWidthPt = 595.0;   // A4
        public double pageHeightPt = 842.0;
        public double marginTopPt = 72.0;
        public double marginBottomPt = 72.0;
        public double marginLeftPt = 72.0;
        public double marginRightPt = 72.0;

        public double contentWidthPt() {
            return Math.max(72.0, pageWidthPt - marginLeftPt - marginRightPt);
        }

        public double contentHeightPt() {
            return Math.max(72.0, pageHeightPt - marginTopPt - marginBottomPt);
        }
    }
}
