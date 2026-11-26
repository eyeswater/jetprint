package com.jetprint.core;

/**
 * 一次打印任务的参数集合（不可变，用 Builder 构造）。
 * renderDpi 是手机端渲染分辨率，outputDpi 是写进 PCL 的分辨率，两者只能是 1:1 或 1:2。
 */
public final class JobOptions {

    public enum Duplex {
        SIMPLEX(0, "单面"),
        LONG_EDGE(1, "双面·长边翻转"),
        SHORT_EDGE(2, "双面·短边翻转");

        private final int pclCode;
        private final String label;

        Duplex(int pclCode, String label) {
            this.pclCode = pclCode;
            this.label = label;
        }

        public int pclCode() {
            return pclCode;
        }

        public String label() {
            return label;
        }
    }

    public enum Orientation {
        PORTRAIT(0, "纵向"),
        LANDSCAPE(1, "横向");

        private final int pclCode;
        private final String label;

        Orientation(int pclCode, String label) {
            this.pclCode = pclCode;
            this.label = label;
        }

        public int pclCode() {
            return pclCode;
        }

        public String label() {
            return label;
        }
    }

    /** 拼版：1 页 / 2 页竖排 / 4 页 2×2。 */
    public enum NUp {
        ONE(1, 1),
        TWO(1, 2),
        FOUR(2, 2);

        private final int cols;
        private final int rows;

        NUp(int cols, int rows) {
            this.cols = cols;
            this.rows = rows;
        }

        public int cols() {
            return cols;
        }

        public int rows() {
            return rows;
        }

        public int perSheet() {
            return cols * rows;
        }
    }

    /** 光栅压缩方式：0 = 不压缩（ESC*b0M），3 = Delta Row（ESC*b3M）。 */
    public enum Compression {
        NONE(0, "不压缩"),
        DELTA_ROW(3, "Delta Row");

        private final int pclCode;
        private final String label;

        Compression(int pclCode, String label) {
            this.pclCode = pclCode;
            this.label = label;
        }

        public int pclCode() {
            return pclCode;
        }

        public String label() {
            return label;
        }
    }

    private final PaperSize paper;
    private final int outputDpi;
    private final int renderDpi;
    private final Duplex duplex;
    private final int copies;
    private final Orientation orientation;
    private final NUp nUp;
    private final int threshold;
    private final boolean dither;
    private final boolean usePjl;
    private final Compression compression;
    private final boolean padToEven;
    private final boolean photoMode;

    private JobOptions(Builder b) {
        this.paper = b.paper;
        this.outputDpi = b.outputDpi;
        this.renderDpi = b.renderDpi;
        this.duplex = b.duplex;
        this.copies = b.copies;
        this.orientation = b.orientation;
        this.nUp = b.nUp;
        this.threshold = b.threshold;
        this.dither = b.dither;
        this.usePjl = b.usePjl;
        this.compression = b.compression;
        this.padToEven = b.padToEven;
        this.photoMode = b.photoMode;
    }

    public PaperSize paper() { return paper; }

    public int outputDpi() { return outputDpi; }

    public int renderDpi() { return renderDpi; }

    public Duplex duplex() { return duplex; }

    public int copies() { return copies; }

    public Orientation orientation() { return orientation; }

    public NUp nUp() { return nUp; }

    public int threshold() { return threshold; }

    public boolean dither() { return dither; }

    public boolean usePjl() { return usePjl; }

    public Compression compression() { return compression; }

    /** 双面打印时，奇数页是否补一张空白页（让最后一页始终落在正面，装订更整齐）。 */
    public boolean padToEven() { return padToEven; }

    /** 照片模式：用 Floyd–Steinberg 误差扩散代替阈值/有序抖动，灰度层次更自然。 */
    public boolean photoMode() { return photoMode; }

    /** 渲染分辨率相对输出分辨率的放大倍数（1 或 2）。 */
    public int scaleFactor() {
        return outputDpi / renderDpi;
    }

    public int sheetWidthPx() {
        return paper.dotsWide(renderDpi, orientation);
    }

    public int sheetHeightPx() {
        return paper.dotsHigh(renderDpi, orientation);
    }

    public int outputRowBytes() {
        return paper.rowBytes(outputDpi, orientation);
    }

    public Builder toBuilder() {
        return new Builder()
                .paper(paper)
                .outputDpi(outputDpi)
                .renderDpi(renderDpi)
                .duplex(duplex)
                .copies(copies)
                .orientation(orientation)
                .nUp(nUp)
                .threshold(threshold)
                .dither(dither)
                .usePjl(usePjl)
                .compression(compression)
                .padToEven(padToEven)
                .photoMode(photoMode);
    }

    @Override
    public String toString() {
        return "JobOptions{" + paper.label() + ", out=" + outputDpi + "dpi, render=" + renderDpi
                + "dpi, " + duplex.label() + ", copies=" + copies + ", " + orientation.label()
                + ", nup=" + nUp.perSheet() + ", threshold=" + threshold + ", dither=" + dither
                + ", 照片模式=" + photoMode + ", pjl=" + usePjl + ", 压缩=" + compression.label()
                + ", 补空白=" + padToEven + '}';
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private PaperSize paper = PaperSize.A4;
        private int outputDpi = 600;
        private int renderDpi = 300;
        private Duplex duplex = Duplex.SIMPLEX;
        private int copies = 1;
        private Orientation orientation = Orientation.PORTRAIT;
        private NUp nUp = NUp.ONE;
        private int threshold = 150;
        private boolean dither = false;
        private boolean usePjl = true;
        private Compression compression = Compression.DELTA_ROW;
        private boolean padToEven = true;
        private boolean photoMode = false;

        public Builder paper(PaperSize value) { this.paper = value; return this; }

        public Builder outputDpi(int value) { this.outputDpi = value; return this; }

        public Builder renderDpi(int value) { this.renderDpi = value; return this; }

        public Builder duplex(Duplex value) { this.duplex = value; return this; }

        public Builder copies(int value) { this.copies = Math.max(1, Math.min(99, value)); return this; }

        public Builder orientation(Orientation value) { this.orientation = value; return this; }

        public Builder nUp(NUp value) { this.nUp = value; return this; }

        public Builder threshold(int value) { this.threshold = Math.max(1, Math.min(254, value)); return this; }

        public Builder dither(boolean value) { this.dither = value; return this; }

        public Builder usePjl(boolean value) { this.usePjl = value; return this; }

        public Builder compression(Compression value) { this.compression = value; return this; }

        public Builder padToEven(boolean value) { this.padToEven = value; return this; }

        public Builder photoMode(boolean value) { this.photoMode = value; return this; }

        public JobOptions build() {
            if (outputDpi != renderDpi && outputDpi != renderDpi * 2) {
                throw new IllegalArgumentException(
                        "outputDpi 必须是 renderDpi 的 1 倍或 2 倍：render=" + renderDpi + ", output=" + outputDpi);
            }
            if (outputDpi != 203 && outputDpi % 60 != 0) {
                throw new IllegalArgumentException(
                        "outputDpi 只支持 203（热敏）/300/360/600/720/1200 这类值：" + outputDpi);
            }
            return new JobOptions(this);
        }
    }
}
