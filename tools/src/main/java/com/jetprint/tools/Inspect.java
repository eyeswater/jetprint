package com.jetprint.tools;

import java.io.File;
import java.nio.file.Files;

/**
 * 命令行校验器：对任意 .pcl 文件跑一遍 PclInspector。
 * 用途：把手机导出的 .pcl 拉回电脑，验证设备端产物结构是否和 PC 端一致。
 *
 * 用法： gradle :tools:inspect -Pfile=path/to/file.pcl [-Prows=7016] [-Pbytes=621]
 */
public final class Inspect {

    public static void main(String[] args) throws Exception {
        String path = args.length > 0 ? args[0] : "logs/artifacts/selftest-A4-600dpi-simplex.pcl";
        int rows = args.length > 1 ? Integer.parseInt(args[1]) : 7016;
        int rowBytes = args.length > 2 ? Integer.parseInt(args[2]) : 621;

        File file = new File(path);
        if (!file.exists()) {
            System.out.println("INSPECT FAIL 文件不存在: " + file.getAbsolutePath());
            System.exit(1);
        }
        byte[] data = Files.readAllBytes(file.toPath());
        PclInspector.Result r = PclInspector.inspect(data, -1, rows, rowBytes);

        System.out.println("file      : " + file.getAbsolutePath() + " (" + data.length + " B)");
        System.out.println("pjl       : " + r.pjlHeader);
        System.out.println("pages     : " + r.pages);
        System.out.println("rows      : " + r.rowCommands + " (首页 " + r.rowsInFirstPage + " × " + r.rowBytesInFirstPage + " B)");
        System.out.println("payload   : " + r.payloadBytes + " B");
        System.out.println("paper     : " + r.paperCommand + "  duplex=" + r.duplexCommand
                + "  copies=" + r.copiesCommand + "  dpi=" + r.resolutionCommand);
        if (r.problems.isEmpty()) {
            System.out.println("verdict   : OK");
        } else {
            System.out.println("verdict   : PROBLEMS");
            for (String p : r.problems) {
                System.out.println("  - " + p);
            }
            System.exit(1);
        }
    }

    private Inspect() {
    }
}
