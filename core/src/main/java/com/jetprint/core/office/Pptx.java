package com.jetprint.core.office;

import java.util.ArrayList;
import java.util.List;

/** PPTX 的语义模型：幻灯片尺寸（EMU 已换算成 pt）+ 形状列表。 */
public final class Pptx {

    public static final class Run {
        public String text = "";
        public boolean bold;
        public boolean italic;
        public double sizePt;
        public int color = 0xFF000000;
    }

    public static final class Paragraph {
        public final List<Run> runs = new ArrayList<>();
        public TextAlign align = TextAlign.LEFT;
        public int level;
    }

    public static final class Shape {
        public enum Kind { TEXT, PICTURE, TABLE }

        public Kind kind = Kind.TEXT;
        public double xPt;
        public double yPt;
        public double wPt;
        public double hPt;
        public final List<Paragraph> paragraphs = new ArrayList<>();
        public byte[] image;
        public int fillColor = 0;          // 0 = 无填充
        public boolean boldDefault;
        public double defaultSizePt = 18;
        public List<List<String>> table;   // TABLE 时使用
        public boolean centered;
        public boolean verticalCenter;
    }

    public static final class Slide {
        public final List<Shape> shapes = new ArrayList<>();
    }

    public static final class Deck {
        public final List<Slide> slides = new ArrayList<>();
        public double widthPt = 720;   // 10in
        public double heightPt = 540;  // 7.5in
    }
}
