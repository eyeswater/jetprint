package com.jetprint.core;

/**
 * 纸张定义。pclCode 是 PCL5 的 `ESC &l#A` 取值：
 * 2=Letter、3=Legal、26=A4、25=A5（A5 在部分老固件上可能被忽略，见 docs/PCL-NOTES.md）。
 */
public enum PaperSize {

    A4(26, 210, 297, "A4 210×297 mm"),
    LETTER(2, 216, 279, "Letter 8.5×11 in"),
    LEGAL(3, 216, 356, "Legal 8.5×14 in"),
    A5(25, 148, 210, "A5 148×210 mm"),
    /** 热敏卷：宽度取"可打印宽度"，高度只是渲染用的上限（实际按内容裁切）。 */
    ROLL_58(0, 48, 297, "58mm 卷（约 48mm 可打印）"),
    ROLL_80(0, 72, 297, "80mm 卷（约 72mm 可打印）");

    private final int pclCode;
    private final int widthMm;
    private final int heightMm;
    private final String label;

    PaperSize(int pclCode, int widthMm, int heightMm, String label) {
        this.pclCode = pclCode;
        this.widthMm = widthMm;
        this.heightMm = heightMm;
        this.label = label;
    }

    public int pclCode() {
        return pclCode;
    }

    public int widthMm() {
        return widthMm;
    }

    public int heightMm() {
        return heightMm;
    }

    public String label() {
        return label;
    }

    /** 横向时的可视宽度（= 纵向高度）。 */
    public int widthMm(JobOptions.Orientation orientation) {
        return orientation == JobOptions.Orientation.LANDSCAPE ? heightMm : widthMm;
    }

    public int heightMm(JobOptions.Orientation orientation) {
        return orientation == JobOptions.Orientation.LANDSCAPE ? widthMm : heightMm;
    }

    public int dotsWide(int dpi, JobOptions.Orientation orientation) {
        return mmToDots(widthMm(orientation), dpi);
    }

    public int dotsHigh(int dpi, JobOptions.Orientation orientation) {
        return mmToDots(heightMm(orientation), dpi);
    }

    /** 每行像素数换算成字节数（1bpp）。 */
    public int rowBytes(int dpi, JobOptions.Orientation orientation) {
        return (dotsWide(dpi, orientation) + 7) / 8;
    }

    public static int mmToDots(int mm, int dpi) {
        return (int) Math.round(mm / 25.4d * dpi);
    }
}
