package com.jetprint.core.zjs;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * ZjStream（Zenographics）容器写入器 —— HP LaserJet 1020/1018/1005/1000 这类"主机型"打印机的语言。
 *
 * 结构与常量来自 foo2zjs 的 zjs.h / foo2zjs.c（GPLv2），本项目只复刻**报文结构**：
 *
 *   ZJ_HEADER（16 字节，全部大端）
 *     u32 size      含头部的总长
 *     u32 type      ZJT_START_DOC(0)/START_PAGE(2)/END_PAGE(3)/RAW_IMAGE(8)/START_PLANE(9)/END_PLANE(10)/END_DOC(1)
 *     u32 items     该记录里的 item 个数
 *     u16 reserved  各类型自用（HP1020：START_DOC 用 0x24，START_PAGE 用 0x9c）
 *     u16 signature 固定 0x5A5A ('ZZ')
 *
 *   ZJ_ITEM_UINT32（12 字节）
 *     u32 size(12)  u16 item  u8 type(1=UINT32)  u8 param(0)  u32 value
 *
 * 注意：foo2zjs 的平面数据用 JBIG1 压缩（ITU T.82），本项目暂未移植 JBIG 编码器，
 * 因此平面部分走 ZJT_RAW_IMAGE（未压缩）—— 结构合法但未在真机验证，详见 docs/ZJS-1020.md。
 */
public final class ZjsWriter {

    // ZJ_TYPE
    public static final int T_START_DOC = 0;
    public static final int T_END_DOC = 1;
    public static final int T_START_PAGE = 2;
    public static final int T_END_PAGE = 3;
    public static final int T_RAW_IMAGE = 8;
    public static final int T_START_PLANE = 9;
    public static final int T_END_PLANE = 10;

    // ZJI_*（仅列出本类用到的）
    public static final int I_PAGECOUNT = 0;
    public static final int I_DMCOLLATE = 1;
    public static final int I_DMDUPLEX = 2;
    public static final int I_DMPAPER = 3;
    public static final int I_DMCOPIES = 4;
    public static final int I_DMDEFAULTSOURCE = 5;
    public static final int I_DMMEDIATYPE = 6;
    public static final int I_NBIE = 7;
    public static final int I_RESOLUTION_X = 8;
    public static final int I_RESOLUTION_Y = 9;
    public static final int I_OFFSET_X = 10;
    public static final int I_OFFSET_Y = 11;
    public static final int I_RASTER_X = 12;
    public static final int I_RASTER_Y = 13;
    public static final int I_VIDEO_BPP = 16;
    public static final int I_VIDEO_X = 17;
    public static final int I_VIDEO_Y = 18;
    public static final int I_PLANE = 20;
    public static final int I_ECONOMODE = 23;

    private static final int SIG = 0x5A5A;

    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream(1 << 16);

    public byte[] toByteArray() {
        return buffer.toByteArray();
    }

    public void reset() {
        buffer.reset();
    }

    public int size() {
        return buffer.size();
    }

    /** 写一条 ZJ 记录头。 */
    public void chunk(int type, int reserved, int items, int payloadSize) {
        be32(16 + payloadSize);
        be32(type);
        be32(items);
        be16(reserved);
        be16(SIG);
    }

    /** 写一个 UINT32 item。 */
    public void itemUint32(int item, long value) {
        be32(12);
        be16(item);
        buffer.write(1); // ZJIT_UINT32
        buffer.write(0); // param
        be32(value);
    }

    public void bytes(byte[] data, int offset, int length) {
        buffer.write(data, offset, length);
    }

    public void bytes(byte[] data) {
        buffer.write(data, 0, data.length);
    }

    public void ascii(String text) {
        byte[] b = text.getBytes(StandardCharsets.US_ASCII);
        buffer.write(b, 0, b.length);
    }

    public void raw(int value) {
        buffer.write(value & 0xFF);
    }

    private void be32(long v) {
        buffer.write((int) ((v >> 24) & 0xFF));
        buffer.write((int) ((v >> 16) & 0xFF));
        buffer.write((int) ((v >> 8) & 0xFF));
        buffer.write((int) (v & 0xFF));
    }

    private void be16(int v) {
        buffer.write((v >> 8) & 0xFF);
        buffer.write(v & 0xFF);
    }
}
