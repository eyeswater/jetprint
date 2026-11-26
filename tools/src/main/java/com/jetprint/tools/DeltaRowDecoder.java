package com.jetprint.tools;

/**
 * Delta Row 解码器：只用于自检（把编码结果还原成像素行再和源数据逐字节比对）。
 * 与 {@link com.jetprint.core.compression.DeltaRowEncoder} 一一对应。
 */
public final class DeltaRowDecoder {

    private DeltaRowDecoder() {
    }

    public static byte[] decode(byte[] previous, byte[] encoded, int rowBytes) {
        byte[] prev = previous == null ? new byte[rowBytes] : previous;
        byte[] out = new byte[rowBytes];
        System.arraycopy(prev, 0, out, 0, rowBytes);

        int pos = 0;
        int i = 0;
        while (i < encoded.length) {
            int cmd = encoded[i++] & 0xFF;
            if (cmd < 32) {
                pos += cmd + 1;                      // 沿用上一行
                if (pos > rowBytes) {
                    throw new IllegalStateException("重复段越过行尾");
                }
            } else {
                int len = cmd - 31;                  // 替换段
                if (i + len > encoded.length || pos + len > rowBytes) {
                    throw new IllegalStateException("替换段越界");
                }
                System.arraycopy(encoded, i, out, pos, len);
                i += len;
                pos += len;
            }
        }
        return out;
    }
}
