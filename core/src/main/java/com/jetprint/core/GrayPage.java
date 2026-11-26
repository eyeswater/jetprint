package com.jetprint.core;

/**
 * 基于 8bit 灰度缓冲的一页光栅。
 *
 * 内存占用 = 宽 × 高 字节（A4@300dpi = 2480×3508 ≈ 8.3 MB），
 * 对比 ARGB 位图（33.3 MB）省 4 倍 —— 这就是默认"300dpi 渲染 + 2 倍放大到 600dpi 输出"的原因。
 * 放大在水平方向按位复制、垂直方向重复行，页面几何仍然是 600dpi，不会被打印机缩小。
 */
public final class GrayPage implements RasterPage {

    private final byte[] gray;
    private final int srcWidthPx;
    private final int srcHeightPx;
    private final int scale;
    private final JobOptions options;
    private final int rowBytes;
    private final int outRows;

    public GrayPage(byte[] gray, int srcWidthPx, int srcHeightPx, JobOptions options) {
        if (gray.length < (long) srcWidthPx * srcHeightPx) {
            throw new IllegalArgumentException("灰度缓冲不足：" + gray.length + " < " + ((long) srcWidthPx * srcHeightPx));
        }
        this.gray = gray;
        this.srcWidthPx = srcWidthPx;
        this.srcHeightPx = srcHeightPx;
        this.scale = options.scaleFactor();
        this.options = options;
        this.rowBytes = options.outputRowBytes();
        this.outRows = srcHeightPx * scale;
    }

    @Override
    public int widthPx() {
        return srcWidthPx;
    }

    @Override
    public int heightPx() {
        return outRows;
    }

    @Override
    public int rowBytes() {
        return rowBytes;
    }

    @Override
    public int outputWidthDots() {
        return srcWidthPx * scale;
    }

    @Override
    public byte[] row(int index) {
        if (index < 0 || index >= outRows) {
            throw new IndexOutOfBoundsException("row " + index + " / " + outRows);
        }
        int srcRow = index / scale;

        byte[] packed;
        if (options.photoMode()) {
            if (fsRows == null) {
                buildFloydSteinberg();
            }
            packed = fsRows[srcRow];
        } else {
            byte[] line = new byte[srcWidthPx];
            System.arraycopy(gray, srcRow * srcWidthPx, line, 0, srcWidthPx);
            packed = RowPacker.packRow(line, srcWidthPx, options.threshold(), options.dither(), srcRow);
        }

        if (scale == 1) {
            return fit(packed, rowBytes);
        }
        return RowPacker.expandRow2x(packed, packed.length, rowBytes);
    }

    private byte[][] fsRows;

    /**
     * Floyd–Steinberg 误差扩散（照片模式）：把量化误差按 7/16、3/16、5/16、1/16
     * 扩散到右、左下、下、右下，灰度过渡比阈值/有序抖动自然得多。
     */
    private void buildFloydSteinberg() {
        int w = srcWidthPx;
        int h = srcHeightPx;
        byte[][] rows = new byte[h][rowBytes];
        float[] cur = new float[w + 2];
        float[] next = new float[w + 2];
        int threshold = options.threshold();
        for (int y = 0; y < h; y++) {
            byte[] packed = rows[y];
            int base = y * w;
            for (int x = 0; x < w; x++) {
                float v = (gray[base + x] & 0xFF) + cur[x + 1];
                if (v < 0f) {
                    v = 0f;
                } else if (v > 255f) {
                    v = 255f;
                }
                boolean black = v < threshold;
                if (black) {
                    packed[x >> 3] |= (byte) (0x80 >>> (x & 7));
                }
                float err = v - (black ? 0f : 255f);
                cur[x + 2] += err * 7f / 16f;
                next[x] += err * 3f / 16f;
                next[x + 1] += err * 5f / 16f;
                next[x + 2] += err * 1f / 16f;
            }
            float[] swap = cur;
            cur = next;
            next = swap;
            java.util.Arrays.fill(next, 0f);
        }
        fsRows = rows;
    }

    private static byte[] fit(byte[] row, int rowBytes) {
        if (row.length == rowBytes) {
            return row;
        }
        byte[] out = new byte[rowBytes];
        System.arraycopy(row, 0, out, 0, Math.min(row.length, rowBytes));
        return out;
    }

    /** 源渲染高度（放大前）。 */
    public int sourceHeightPx() {
        return srcHeightPx;
    }

    /**
     * 从底部往上找第一行"有内容"的行，返回需要的高度（源坐标系）。
     * 热敏小票用：先把页面渲染成固定长度，再按内容裁掉尾部空白。
     */
    public int trimmedHeight(int threshold) {
        for (int y = srcHeightPx - 1; y >= 0; y--) {
            int base = y * srcWidthPx;
            for (int x = 0; x < srcWidthPx; x++) {
                if ((gray[base + x] & 0xFF) < threshold) {
                    return y + 1;
                }
            }
        }
        return 0;
    }

    /** 按源行数裁切，返回新的 GrayPage（不修改原对象）。 */
    public GrayPage crop(int newSrcHeight) {
        int h = Math.max(1, Math.min(srcHeightPx, newSrcHeight));
        byte[] copy = new byte[h * srcWidthPx];
        System.arraycopy(gray, 0, copy, 0, copy.length);
        return new GrayPage(copy, srcWidthPx, h, options);
    }

    /** 直接把 ARGB 像素数组转成灰度页（Android 侧与 PC 自检共用同一条路径）。 */
    public static GrayPage fromArgb(int[] argb, int widthPx, int heightPx, JobOptions options) {
        byte[] gray = GrayConverter.toGray(argb, widthPx * heightPx);
        return new GrayPage(gray, widthPx, heightPx, options);
    }
}
