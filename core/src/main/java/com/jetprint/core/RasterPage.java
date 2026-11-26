package com.jetprint.core;

/**
 * 一页已二值化的光栅：按行提供 1bpp 数据（bit=1 表示黑）。
 * 让调用方可以逐行流式输出，避免把整份文档驻留内存。
 *
 * 约定：heightPx() 返回的是"输出行数"，即已经按 {@link JobOptions#scaleFactor()}
 * 折算过的行数（300dpi 渲染、600dpi 输出时，一行源数据要输出两次）。
 */
public interface RasterPage {

    /** 渲染分辨率下的像素宽。 */
    int widthPx();

    /** 输出行数（已含分辨率放大）。 */
    int heightPx();

    /** 输出分辨率下每行应写出的字节数。 */
    int rowBytes();

    /** 取第 index 行的 1bpp 数据，长度等于 {@link #rowBytes()}。 */
    byte[] row(int index);

    /**
     * 输出的点宽（= 行字节数×8 去掉补齐位的精确宽度）。
     * PCL 只关心行字节数，但 ZjStream 需要在报文里写精确像素宽，所以单独暴露。
     */
    default int outputWidthDots() {
        return rowBytes() * 8;
    }
}
