package com.jetprint.core.compression;

import java.io.ByteArrayOutputStream;

/**
 * PCL "Delta Row"（ESC*b3M）编码器。
 *
 * 数据格式（每个字节是一条命令）：
 *   0x00–0x1F（0–31）：后续 (命令+1) 个字节沿用上一行相同位置的数据（跳过，不发送内容）
 *   0x20–0xFF（32–255）：后续 (命令-31) 个字节是替换数据（原始字节紧跟其后）
 *
 * 相对"整行原样发送"的 621 B/行，文字页面通常能压到 20–80 B/行（白行只占 20 字节）。
 * 注意：参考行是第一行的"全 0 缓冲"，所以首页第一行必须按全 0 计算。
 */
public final class DeltaRowEncoder {

    private static final int MAX_LITERAL = 224; // 255-31
    private static final int MAX_REPEAT = 32;   // 31+1

    private DeltaRowEncoder() {
    }

    /**
     * @param previous 参考行（首页第一行传 null 或全 0）
     * @param current  当前行
     */
    public static byte[] encode(byte[] previous, byte[] current) {
        int n = current.length;
        byte[] prev = previous;
        if (prev == null) {
            prev = new byte[n];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(n / 4 + 8);

        int i = 0;
        while (i < n) {
            boolean same = current[i] == prev[i];
            if (same) {
                int run = 1;
                while (i + run < n && run < Integer.MAX_VALUE && current[i + run] == prev[i + run]) {
                    run++;
                }
                int remaining = run;
                while (remaining > 0) {
                    int chunk = Math.min(MAX_REPEAT, remaining);
                    out.write(chunk - 1); // 0..31
                    remaining -= chunk;
                }
                i += run;
            } else {
                int run = 1;
                while (i + run < n && current[i + run] != prev[i + run]) {
                    run++;
                }
                int offset = 0;
                while (offset < run) {
                    int chunk = Math.min(MAX_LITERAL, run - offset);
                    out.write(31 + chunk); // 32..255
                    out.write(current, i + offset, chunk);
                    offset += chunk;
                }
                i += run;
            }
        }
        return out.toByteArray();
    }
}
