package com.jetprint.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 页码范围解析：支持 "1-3,5,8-"、"all"、"" 与单个数字。
 * 内部按 1 起始的区间保存，便于判断某页是否要打印。
 */
public final class PageRange {

    private final List<int[]> ranges;

    private PageRange(List<int[]> ranges) {
        this.ranges = ranges;
    }

    public static PageRange all() {
        List<int[]> list = new ArrayList<>();
        list.add(new int[]{1, Integer.MAX_VALUE});
        return new PageRange(list);
    }

    public static PageRange parse(String spec) {
        if (spec == null) {
            return all();
        }
        String s = spec.trim().toLowerCase(Locale.US);
        if (s.isEmpty() || s.equals("all") || s.equals("全部") || s.equals("-")) {
            return all();
        }
        List<int[]> list = new ArrayList<>();
        for (String part : s.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            int dash = p.indexOf('-');
            try {
                if (dash < 0) {
                    int n = Integer.parseInt(p);
                    if (n > 0) {
                        list.add(new int[]{n, n});
                    }
                } else {
                    String left = p.substring(0, dash).trim();
                    String right = p.substring(dash + 1).trim();
                    int lo = left.isEmpty() ? 1 : Integer.parseInt(left);
                    int hi = right.isEmpty() ? Integer.MAX_VALUE : Integer.parseInt(right);
                    if (lo <= 0) {
                        lo = 1;
                    }
                    if (hi < lo) {
                        int tmp = lo;
                        lo = hi;
                        hi = tmp;
                    }
                    list.add(new int[]{lo, hi});
                }
            } catch (NumberFormatException ignored) {
                // 忽略非法片段，保持与桌面打印驱动一致的"宽容"行为
            }
        }
        if (list.isEmpty()) {
            return all();
        }
        return new PageRange(list);
    }

    /** pageNo 从 1 开始。 */
    public boolean contains(int pageNo) {
        for (int[] r : ranges) {
            if (pageNo >= r[0] && pageNo <= r[1]) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (int[] r : ranges) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(r[0]);
            if (r[1] != r[0]) {
                sb.append('-');
                if (r[1] != Integer.MAX_VALUE) {
                    sb.append(r[1]);
                }
            }
        }
        return sb.toString();
    }
}
