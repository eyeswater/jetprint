package com.jetprint.tools;

import java.util.ArrayList;
import java.util.List;

/**
 * PCL5 逆向校验器：把编码器产出的字节流重新解析一遍，逐条核对命令结构。
 * 这是本项目在没有真机时最主要的正确性证据（见 logs/selftest.log）。
 */
public final class PclInspector {

    public static final class Result {
        public boolean pjlHeader;
        public boolean resetAtStart;
        public boolean rasterStart;
        public boolean rasterEnd;
        public int pages;
        public int rowCommands;
        public int rowsInFirstPage;
        public int rowBytesInFirstPage;
        public int duplexCommandCount;
        public boolean pjlDuplexOn;
        public long payloadBytes;
        public final List<String> problems = new ArrayList<>();
        public String paperCommand = "";
        public String duplexCommand = "";
        public String copiesCommand = "";
        public String resolutionCommand = "";

        public boolean ok() {
            return problems.isEmpty();
        }
    }

    private PclInspector() {
    }

    public static Result inspect(byte[] data, int expectedPages, int expectedRowsPerPage, int expectedRowBytes) {
        Result r = new Result();
        int n = data.length;
        int i = 0;

        // 1) 可选 PJL 外壳
        if (n > 9 && (data[0] & 0xFF) == 0x1B && data[1] == '%') {
            r.pjlHeader = true;
            int uel = indexOf(data, "@PJL ENTER LANGUAGE=PCL".getBytes(), 0);
            if (uel < 0) {
                r.problems.add("PJL 头里缺少 @PJL ENTER LANGUAGE=PCL");
            }
        }

        int currentPageRows = 0;
        int pageIndex = 0;
        boolean inRaster = false;

        while (i < n) {
            int b = data[i] & 0xFF;
            if (b != 0x1B) {
                if (b == 0x0C) {
                    // FF：一页结束
                    pageIndex++;
                    if (pageIndex == 1) {
                        r.rowsInFirstPage = currentPageRows;
                    } else if (currentPageRows != expectedRowsPerPage) {
                        r.problems.add("第 " + pageIndex + " 页行数 " + currentPageRows + " ≠ 期望 " + expectedRowsPerPage);
                    }
                    if (inRaster) {
                        r.problems.add("第 " + pageIndex + " 页在 ESC*rB 之前就出现了换页符");
                    }
                    currentPageRows = 0;
                    inRaster = false;
                    i++;
                    continue;
                }
                i++;
                continue;
            }

            // 2) 解析一条 ESC 命令：ESC + 参数 + 结束大写字母
            int j = i + 1;
            StringBuilder cmd = new StringBuilder("ESC");
            while (j < n) {
                char c = (char) (data[j] & 0xFF);
                cmd.append(c);
                j++;
                if (c >= 'A' && c <= 'Z') {
                    break;
                }
                if (j - i > 16) {
                    break;
                }
            }
            String command = cmd.toString();

            if (command.equals("ESCE")) {
                if (r.pages == 0 && !r.pjlHeader) {
                    r.resetAtStart = true;
                } else if (r.pages == 0 && r.pjlHeader) {
                    r.resetAtStart = true;
                }
            } else if (command.startsWith("ESC&l") && command.endsWith("A")) {
                r.paperCommand = command;
            } else if (command.startsWith("ESC&l") && command.endsWith("S")) {
                r.duplexCommand = command;
                String value = command.substring(5, command.length() - 1);
                if (!value.isEmpty() && !"0".equals(value)) {
                    r.duplexCommandCount++;
                }
            } else if (command.startsWith("ESC&l") && command.endsWith("X")) {
                r.copiesCommand = command;
            } else if (command.startsWith("ESC*t") && command.endsWith("R")) {
                r.resolutionCommand = command;
            } else if (command.endsWith("r1A")) {
                r.rasterStart = true;
                inRaster = true;
            } else if (command.endsWith("rB")) {
                r.rasterEnd = true;
                inRaster = false;
            } else if (command.startsWith("ESC*b") && command.endsWith("W")) {
                int len;
                try {
                    // 命令形如 ESC*b621W，参数在 "ESC*b" 之后、"W" 之前
                    len = Integer.parseInt(command.substring(5, command.length() - 1));
                } catch (NumberFormatException ex) {
                    r.problems.add("无法解析的字节数命令: " + command);
                    break;
                }
                if (len <= 0) {
                    r.problems.add("行长度为 0: " + command);
                }
                if (j + len > n) {
                    r.problems.add("行数据被截断: " + command + "，剩余 " + (n - j) + " 字节");
                    break;
                }
                r.rowCommands++;
                r.payloadBytes += len;
                currentPageRows++;
                if (r.rowCommands == 1) {
                    r.rowBytesInFirstPage = len;
                } else if (pageIndex == 0 && expectedRowBytes > 0 && len != expectedRowBytes) {
                    r.problems.add("第 " + r.rowCommands + " 行行宽 " + len + " ≠ 期望 " + expectedRowBytes);
                }
                j += len;
            }
            if (j <= i) {
                r.problems.add("解析器停滞于偏移 " + i);
                break;
            }
            i = j;
        }

        if (pageIndex > 0 && currentPageRows > 0) {
            // 最后一页没有 FF 结尾
            r.problems.add("最后一页缺少换页符");
        }
        r.pages = pageIndex;
        if (expectedPages > 0 && r.pages != expectedPages) {
            r.problems.add("页数 " + r.pages + " ≠ 期望 " + expectedPages);
        }
        if (r.rowsInFirstPage != expectedRowsPerPage) {
            r.problems.add("首页行数 " + r.rowsInFirstPage + " ≠ 期望 " + expectedRowsPerPage);
        }
        if (expectedRowBytes > 0 && r.rowBytesInFirstPage != expectedRowBytes) {
            r.problems.add("首页行宽 " + r.rowBytesInFirstPage + " ≠ 期望 " + expectedRowBytes);
        }
        if (!r.rasterStart) {
            r.problems.add("缺少 ESC*r1A（开始光栅图形）");
        }
        if (!r.rasterEnd) {
            r.problems.add("缺少 ESC*rB（结束光栅图形）");
        }
        if (!r.resetAtStart && r.pjlHeader) {
            r.problems.add("PJL 之后缺少 ESCC E 复位");
        }
        r.pjlDuplexOn = indexOf(data, "@PJL SET DUPLEX=ON".getBytes(), 0) >= 0;
        return r;
    }

    private static int indexOf(byte[] haystack, byte[] needle, int from) {
        outer:
        for (int i = from; i <= haystack.length - needle.length; i++) {
            for (int k = 0; k < needle.length; k++) {
                if (haystack[i + k] != needle[k]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
