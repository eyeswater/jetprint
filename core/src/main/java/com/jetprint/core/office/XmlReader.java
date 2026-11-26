package com.jetprint.core.office;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * SAX → XmlNode。Android 与 JVM 都自带 SAX，所以 Office 解析代码可以完全放在 core 里，
 * 一边在手机上用，一边在 PC 上用 gradle :tools:run 做回归。
 */
public final class XmlReader {

    private XmlReader() {
    }

    public static XmlNode parse(byte[] data) throws IOException {
        try {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setValidating(false);
            SAXParser parser = factory.newSAXParser();
            Handler handler = new Handler();
            parser.parse(new InputSource(new ByteArrayInputStream(data)), handler);
            return handler.getRoot();
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("XML 解析失败: " + e.getMessage(), e);
        }
    }

    public static XmlNode parse(InputStream in) throws IOException {
        return parse(readAll(in));
    }

    public static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static final class Handler extends DefaultHandler {
        private final Deque<XmlNode> stack = new ArrayDeque<>();
        private XmlNode root;

        XmlNode getRoot() {
            return root;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attrs) {
            String name = (localName == null || localName.isEmpty()) ? stripPrefix(qName) : localName;
            XmlNode node = new XmlNode(name);
            for (int i = 0; i < attrs.getLength(); i++) {
                String an = attrs.getLocalName(i);
                if (an == null || an.isEmpty()) {
                    an = stripPrefix(attrs.getQName(i));
                }
                node.attributes.put(an, attrs.getValue(i));
            }
            if (stack.isEmpty()) {
                root = node;
            } else {
                stack.peek().children.add(node);
            }
            stack.push(node);
        }

        @Override
        public void endElement(String uri, String localName, String qName) {
            if (!stack.isEmpty()) {
                stack.pop();
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (!stack.isEmpty()) {
                stack.peek().text.append(ch, start, length);
            }
        }

        private static String stripPrefix(String qName) {
            int i = qName.indexOf(':');
            return i < 0 ? qName : qName.substring(i + 1);
        }
    }
}
