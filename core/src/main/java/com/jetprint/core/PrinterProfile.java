package com.jetprint.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 打印机能力表：决定"这台机器用什么 PDL、能不能双面、纸多宽、要不要先灌固件"。
 *
 * 支持新机型的成本取决于它属于哪一类：
 *   - PCL5/PCL5e/PCL5c/PCL6 激光机 → 加一条 profile；
 *   - ESC/POS 热敏机 → 加一条 profile（已内置编码器）；
 *   - 主机型 GDI（HP 1020/1018/1005/1000）→ 需先下发固件 + ZjStream（已内置，见 docs/ZJS-1020.md）；
 *   - HP P1005~P1008/P1505（XQX）→ 需 XQX 编码器（未做）；
 *   - 纯 PostScript、Canon CAPT、Brother 私有 → 各自实现（未做）。
 */
public final class PrinterProfile {

    public enum Pdl { PCL5, ESC_POS, ZJS }

    private final String id;
    private final String displayName;
    private final String pdlLabel;
    private final Pdl pdl;
    private final int maxDpi;
    private final boolean duplexUnit;
    private final boolean hostBased;
    private final int minMarginMm;
    private final int rollWidthDots;
    private final boolean cutter;
    private final String firmwareName;
    private final String note;

    public PrinterProfile(
            String id,
            String displayName,
            String pdlLabel,
            Pdl pdl,
            int maxDpi,
            boolean duplexUnit,
            boolean hostBased,
            int minMarginMm,
            int rollWidthDots,
            boolean cutter,
            String firmwareName,
            String note
    ) {
        this.id = id;
        this.displayName = displayName;
        this.pdlLabel = pdlLabel;
        this.pdl = pdl;
        this.maxDpi = maxDpi;
        this.duplexUnit = duplexUnit;
        this.hostBased = hostBased;
        this.minMarginMm = minMarginMm;
        this.rollWidthDots = rollWidthDots;
        this.cutter = cutter;
        this.firmwareName = firmwareName;
        this.note = note;
    }

    public String id() { return id; }

    public String displayName() { return displayName; }

    public String pdlLabel() { return pdlLabel; }

    public Pdl pdl() { return pdl; }

    public int maxDpi() { return maxDpi; }

    public boolean duplexUnit() { return duplexUnit; }

    public boolean hostBased() { return hostBased; }

    public int minMarginMm() { return minMarginMm; }

    public int rollWidthDots() { return rollWidthDots; }

    public boolean cutter() { return cutter; }

    /** 需要先下发的固件文件名（空字符串表示不需要）。 */
    public String firmwareName() { return firmwareName; }

    public boolean needsFirmware() { return !firmwareName.isEmpty(); }

    public String note() { return note; }

    @Override
    public String toString() {
        return displayName + " (" + pdlLabel + ", " + maxDpi + "dpi"
                + (duplexUnit ? ", 双面" : "") + ")";
    }

    // ---------------- PCL5 激光机 ----------------

    public static final PrinterProfile HP_LASERJET_P2055D = new PrinterProfile(
            "hp-lj-p2055d", "HP LaserJet P2055d", "PCL5c", Pdl.PCL5,
            600, true, false, 4, 0, false, "", "目标机型；内置双面器");

    public static final PrinterProfile HP_LASERJET_P2055DN = new PrinterProfile(
            "hp-lj-p2055dn", "HP LaserJet P2055dn", "PCL5c", Pdl.PCL5,
            600, true, false, 4, 0, false, "", "同系列，带网口（可走 9100）");

    public static final PrinterProfile HP_LASERJET_P2035 = new PrinterProfile(
            "hp-lj-p2035", "HP LaserJet P2035", "PCL5e", Pdl.PCL5,
            600, false, false, 4, 0, false, "", "无内置双面器");

    public static final PrinterProfile HP_LASERJET_M404DN = new PrinterProfile(
            "hp-lj-m404dn", "HP LaserJet M404dn", "PCL5c/PCL6", Pdl.PCL5,
            600, true, false, 4, 0, false, "", "现代机型，PCL5 兼容");

    public static final PrinterProfile KYOCERA_P2040DN = new PrinterProfile(
            "kyocera-p2040dn", "Kyocera ECOSYS P2040dn", "PCL5e/PCL6", Pdl.PCL5,
            600, true, false, 5, 0, false, "", "日系 PCL 机型，通用档");

    public static final PrinterProfile GENERIC_PCL5 = new PrinterProfile(
            "generic-pcl5", "通用 PCL5 / PCL6 激光机", "PCL5", Pdl.PCL5,
            600, false, false, 5, 0, false, "", "任何吃 PCL5 光栅的机器都可以先按这个试打");

    // ---------------- 主机型（GDI）HP 1020 系：ZjStream + 固件 ----------------

    public static final PrinterProfile HP_LASERJET_1020 = new PrinterProfile(
            "hp-lj-1020", "HP LaserJet 1020", "ZjStream", Pdl.ZJS,
            600, false, true, 4, 0, false, "sihp1020.dl", "经典主机型；插线后需先灌固件");

    public static final PrinterProfile HP_LASERJET_1018 = new PrinterProfile(
            "hp-lj-1018", "HP LaserJet 1018", "ZjStream", Pdl.ZJS,
            600, false, true, 4, 0, false, "sihp1018.dl", "主机型；固件 sihp1018.dl");

    public static final PrinterProfile HP_LASERJET_1005 = new PrinterProfile(
            "hp-lj-1005", "HP LaserJet 1005", "ZjStream", Pdl.ZJS,
            600, false, true, 4, 0, false, "sihp1005.dl", "主机型；固件 sihp1005.dl");

    public static final PrinterProfile HP_LASERJET_1000 = new PrinterProfile(
            "hp-lj-1000", "HP LaserJet 1000", "ZjStream", Pdl.ZJS,
            600, false, true, 4, 0, false, "sihp1000.dl", "主机型；固件 sihp1000.dl");

    // ---------------- ESC/POS 热敏 ----------------

    public static final PrinterProfile ESCPOS_58 = new PrinterProfile(
            "escpos-58", "热敏小票机 58mm（ESC/POS）", "ESC/POS", Pdl.ESC_POS,
            203, false, false, 0, 384, false, "", "常见 58mm 卷，384 点宽，无切刀");

    public static final PrinterProfile ESCPOS_80 = new PrinterProfile(
            "escpos-80", "热敏小票机 80mm（ESC/POS）", "ESC/POS", Pdl.ESC_POS,
            203, false, false, 0, 576, true, "", "常见 80mm 卷，576 点宽，带切刀");

    private static final List<PrinterProfile> ALL = new ArrayList<>();

    static {
        ALL.add(HP_LASERJET_1020);
        ALL.add(HP_LASERJET_1018);
        ALL.add(HP_LASERJET_1005);
        ALL.add(HP_LASERJET_1000);
        ALL.add(HP_LASERJET_P2055D);
        ALL.add(HP_LASERJET_P2055DN);
        ALL.add(HP_LASERJET_P2035);
        ALL.add(HP_LASERJET_M404DN);
        ALL.add(KYOCERA_P2040DN);
        ALL.add(GENERIC_PCL5);
        ALL.add(ESCPOS_58);
        ALL.add(ESCPOS_80);
    }

    public static List<PrinterProfile> all() {
        return new ArrayList<>(ALL);
    }

    /** 1020 家族（ZjStream + 固件），供 "1020 Print" 这个 APK 过滤显示。 */
    public static List<PrinterProfile> zjsFamily() {
        List<PrinterProfile> out = new ArrayList<>();
        for (PrinterProfile p : ALL) {
            if (p.pdl == Pdl.ZJS) {
                out.add(p);
            }
        }
        return out;
    }

    public static PrinterProfile byId(String id) {
        if (id != null) {
            for (PrinterProfile p : ALL) {
                if (p.id.equals(id)) {
                    return p;
                }
            }
        }
        return HP_LASERJET_P2055D;
    }
}
