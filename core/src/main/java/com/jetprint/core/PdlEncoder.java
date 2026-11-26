package com.jetprint.core;

import java.io.IOException;

/**
 * 页面描述语言编码器的统一接口：PCL5 与 ESC/POS 都实现它，
 * 这样打印管线只认接口，换 PDL 不用改流程。
 */
public interface PdlEncoder {

    void writeHeader() throws IOException;

    void writePage(RasterPage page) throws IOException;

    void writeTrailer() throws IOException;

    /** 已输出的页数（用于日志与任务记录）。 */
    int pagesWritten();

    /** 已输出的净荷字节数。 */
    long payloadBytes();
}
