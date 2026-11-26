package com.jetprint.core.office;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * OOXML 只是个 ZIP 包。这里把条目读进内存（按需、带体积上限），
 * 后续解析器就不用关心解压细节了。docx/xlsx/pptx 共用。
 */
public final class OfficePackage implements Closeable {

    private static final int MAX_ENTRY_BYTES = 24 * 1024 * 1024; // 单条目上限，防炸弹
    private static final int MAX_TOTAL_BYTES = 160 * 1024 * 1024;

    private final Map<String, byte[]> entries = new LinkedHashMap<>();

    public static OfficePackage read(byte[] data) throws IOException {
        OfficePackage pkg = new OfficePackage();
        long total = 0;
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            byte[] buffer = new byte[16384];
            while ((entry = zin.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int n;
                while ((n = zin.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                    if (out.size() > MAX_ENTRY_BYTES) {
                        throw new IOException("条目过大，疑似非 Office 文件：" + entry.getName());
                    }
                }
                total += out.size();
                if (total > MAX_TOTAL_BYTES) {
                    throw new IOException("压缩包展开超过上限，拒绝处理");
                }
                pkg.entries.put(entry.getName(), out.toByteArray());
            }
        }
        if (pkg.entries.isEmpty()) {
            throw new IOException("空压缩包，不是有效的 Office 文件");
        }
        return pkg;
    }

    public boolean has(String name) {
        return entries.containsKey(name);
    }

    public byte[] file(String name) {
        return entries.get(name);
    }

    public List<String> names() {
        return new ArrayList<>(entries.keySet());
    }

    public XmlNode xml(String name) throws IOException {
        byte[] data = entries.get(name);
        if (data == null) {
            throw new IOException("缺少条目：" + name);
        }
        return XmlReader.parse(data);
    }

    /** 解析 `_rels/*.rels`：rId → 目标路径（已按 base 目录归一化）。 */
    public Map<String, String> rels(String relsPath, String baseDir) throws IOException {
        Map<String, String> map = new LinkedHashMap<>();
        byte[] data = entries.get(relsPath);
        if (data == null) {
            return map;
        }
        XmlNode root = XmlReader.parse(data);
        for (XmlNode rel : root.childrenNamed("Relationship")) {
            String id = rel.attr("Id");
            String target = rel.attr("Target");
            if (id == null || target == null) {
                continue;
            }
            map.put(id, normalize(baseDir, target));
        }
        return map;
    }

    private static String normalize(String baseDir, String target) {
        if (target.startsWith("/")) {
            return target.substring(1);
        }
        String path = baseDir.isEmpty() ? target : baseDir + "/" + target;
        // 处理 ../ 
        String[] parts = path.split("/");
        List<String> stack = new ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".")) {
                continue;
            }
            if (part.equals("..")) {
                if (!stack.isEmpty()) {
                    stack.remove(stack.size() - 1);
                }
            } else {
                stack.add(part);
            }
        }
        return String.join("/", stack);
    }

    @Override
    public void close() {
        entries.clear();
    }
}
