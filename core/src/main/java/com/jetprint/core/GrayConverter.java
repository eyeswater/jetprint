package com.jetprint.core;

/**
 * ARGB → 灰度的整数近似（BT.601 系数 ×256）：77R + 150G + 29B。
 * 纯整数运算，Android 与 JVM 结果一致。
 */
public final class GrayConverter {

    private GrayConverter() {
    }

    public static byte[] toGray(int[] argb, int pixelCount) {
        byte[] gray = new byte[pixelCount];
        for (int i = 0; i < pixelCount; i++) {
            int c = argb[i];
            int a = (c >>> 24) & 0xFF;
            int r = (c >>> 16) & 0xFF;
            int g = (c >>> 8) & 0xFF;
            int b = c & 0xFF;
            int luma = (77 * r + 150 * g + 29 * b) >> 8;
            if (a < 255) {
                // 半透明像素按白底合成：c*a + 255*(255-a)
                luma = (luma * a + 255 * (255 - a)) / 255;
            }
            gray[i] = (byte) luma;
        }
        return gray;
    }
}
