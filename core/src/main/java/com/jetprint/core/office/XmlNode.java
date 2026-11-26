package com.jetprint.core.office;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 XML 树。Office 文件全是 XML 包，用 SAX 建一棵小树再遍历，
 * 比手写流式状态机可靠得多，也避免依赖 Android 的 XmlPullParser（core 要能在 PC 上跑）。
 */
public final class XmlNode {

    public final String name;
    public final Map<String, String> attributes = new LinkedHashMap<>();
    public final List<XmlNode> children = new ArrayList<>();
    public final StringBuilder text = new StringBuilder();

    public XmlNode(String name) {
        this.name = name;
    }

    /** 按本地名取第一个子节点（忽略命名空间前缀）。 */
    public XmlNode child(String localName) {
        for (XmlNode c : children) {
            if (c.name.equals(localName)) {
                return c;
            }
        }
        return null;
    }

    public List<XmlNode> childrenNamed(String localName) {
        List<XmlNode> out = new ArrayList<>();
        for (XmlNode c : children) {
            if (c.name.equals(localName)) {
                out.add(c);
            }
        }
        return out;
    }

    /** 递归收集所有指定名字的节点。 */
    public void collect(String localName, List<XmlNode> out) {
        for (XmlNode c : children) {
            if (c.name.equals(localName)) {
                out.add(c);
            }
            c.collect(localName, out);
        }
    }

    public List<XmlNode> findAll(String localName) {
        List<XmlNode> out = new ArrayList<>();
        collect(localName, out);
        return out;
    }

    public String attr(String localName) {
        return attributes.get(localName);
    }

    public String attr(String localName, String fallback) {
        String v = attributes.get(localName);
        return v == null ? fallback : v;
    }

    public int intAttr(String localName, int fallback) {
        String v = attributes.get(localName);
        if (v == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public double doubleAttr(String localName, double fallback) {
        String v = attributes.get(localName);
        if (v == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** 节点自身及其后代的纯文本（多用于 w:t / a:t）。 */
    public String textContent() {
        StringBuilder sb = new StringBuilder();
        appendText(sb);
        return sb.toString();
    }

    private void appendText(StringBuilder sb) {
        sb.append(text);
        for (XmlNode c : children) {
            c.appendText(sb);
        }
    }

    public String textTrimmed() {
        return textContent().trim();
    }

    /** 属性里带命名空间的引用（r:id / r:embed）会被存成 "id" / "embed"。 */
    public String refAttr(String localName) {
        return attributes.get(localName);
    }

    @Override
    public String toString() {
        return "<" + name + " " + attributes + ">";
    }
}
