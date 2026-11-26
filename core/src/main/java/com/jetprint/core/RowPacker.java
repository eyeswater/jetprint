package com.jetprint.core;

/**
 * 灰度 → 1bpp 的打包工具：
 *  - 阈值二值化（默认），或用 8×8 Bayer 有序抖动处理照片；
 *  - 1:2 分辨率放大（300dpi 渲染 → 600dpi 输出），保证页面几何是 600dpi 而内存只需 300dpi。
 */
public final class RowPacker {

    /** 8×8 Bayer 矩阵（0..63）。 */
    private static final int[][] BAYER = {
            {0, 32, 8, 40, 2, 34, 10, 42},
            {48, 16, 56, 24, 50, 18, 58, 26},
            {12, 44, 4, 36, 14, 46, 6, 38},
            {60, 28, 52, 20, 62, 30, 54, 22},
            {3, 35, 11, 43, 1, 33, 9, 41},
            {51, 19, 59, 27, 49, 17, 57, 25},
            {15, 47, 7, 39, 13, 45, 5, 37},
            {63, 31, 55, 23, 61, 29, 53, 21}
    };

    /** EXPAND[b] = 把 b 的每一位复制一遍得到 16 bit，例：0b1000_0001 → 0b1100_0000_0011_0000。 */
    private static final int[] EXPAND = new int[256];

    static {
        for (int value = 0; value < 256; value++) {
            int out = 0;
            for (int bit = 7; bit >= 0; bit--) {
                int v = (value >> bit) & 1;
                out = (out << 1) | v;
                out = (out << 1) | v;
            }
            EXPAND[value] = out;
        }
    }

    private RowPacker() {
    }

    /**
     * 把一行灰度（0=黑，255=白）打成 1bpp。
     *
     * @param gray      灰度行，长度至少 widthPx
     * @param widthPx   有效像素数
     * @param threshold 阈值，灰度小于它判为黑
     * @param dither    是否叠加 Bayer 抖动
     * @param y         行号（抖动矩阵按行取值）
     */
    public static byte[] packRow(byte[] gray, int widthPx, int threshold, boolean dither, int y) {
        int bytes = (widthPx + 7) / 8;
        byte[] out = new byte[bytes];
        int rowBias = dither ? (y & 7) : 0;
        for (int x = 0; x < widthPx; x++) {
            int luma = gray[x] & 0xFF;
            int limit = threshold;
            if (dither) {
                int m = BAYER[rowBias][x & 7];
                limit = threshold + (m - 32) * 2;
            }
            // 白点不置位；黑点置位
            if (luma >= limit) {
                continue;
            }
            out[x >> 3] |= (byte) (0x80 >>> (x & 7));
        }
        return out;
    }

    /**
     * 把 1bpp 行按 2 倍做水平像素复制（最近邻放大）。
     *
     * @param src      源行
     * @param srcBytes 源行有效字节数
     * @param dstBytes 目标行字节数（≥ ceil(srcBytes*2)，不足部分补 0）
     */
    public static byte[] expandRow2x(byte[] src, int srcBytes, int dstBytes) {
        byte[] out = new byte[dstBytes];
        int limit = Math.min(srcBytes, dstBytes / 2 + 1);
        int o = 0;
        for (int i = 0; i < limit && o < dstBytes; i++) {
            int wide = EXPAND[src[i] & 0xFF];
            out[o++] = (byte) ((wide >> 8) & 0xFF);
            if (o < dstBytes) {
                out[o++] = (byte) (wide & 0xFF);
            }
        }
        return out;
    }

    /** 供自检使用的矩阵取值。 */
    public static int bayer(int x, int y) {
        return BAYER[y & 7][x & 7];
    }
}
