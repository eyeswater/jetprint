package com.jetprint.core.office;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * DOCX 解析：word/document.xml → 段落 / 表格 / 图片 / 分页符。
 *
 * 覆盖范围（够"看文档"用）：
 *   - 段落对齐、粗体斜体下划线、字号、颜色、字体名；
 *   - Heading 级别（用于加大字号与加粗）、项目符号列表（用圆点近似）、缩进；
 *   - 表格（含列宽按内容均分，合并单元格只保留首格文本）；
 *   - 内嵌图片（drawing → blip → rels → media）；
 *   - 分页符 w:br type="page"、页面尺寸与页边距（twips → pt）。
 * 不覆盖：脚注尾注、域代码、文本框、SmartArt、复杂编号样式、浮动图片环绕。
 */
public final class DocxParser {

    private static final double TWIPS_PER_PT = 20.0;
    private static final double EMU_PER_PT = 12700.0;

    private DocxParser() {
    }

    public static Docx.Document parse(OfficePackage pkg) throws IOException {
        Docx.Document doc = new Docx.Document();
        XmlNode root = pkg.xml("word/document.xml");
        XmlNode body = root.child("body");
        if (body == null) {
            throw new IOException("document.xml 里没有 body");
        }
        Map<String, String> rels = pkg.rels("word/_rels/document.xml.rels", "word");

        for (XmlNode node : body.children) {
            if ("sectPr".equals(node.name)) {
                readSection(node, doc);
                continue;
            }
            if ("p".equals(node.name)) {
                Docx.Paragraph para = readParagraph(node, pkg, rels);
                boolean pageBreak = para.runs.removeIf(r -> r.isImage && r.text.equals("\u0000break"));
                if (para.runs.isEmpty() && para.plainText().isEmpty() && !pageBreak) {
                    // 空段落保留（用于间距）
                }
                Docx.Block block = new Docx.Block();
                block.type = Docx.Block.Type.PARAGRAPH;
                block.paragraph = para;
                doc.blocks.add(block);
                if (pageBreak) {
                    Docx.Block br = new Docx.Block();
                    br.type = Docx.Block.Type.PAGE_BREAK;
                    doc.blocks.add(br);
                }
                continue;
            }
            if ("tbl".equals(node.name)) {
                Docx.Block block = new Docx.Block();
                block.type = Docx.Block.Type.TABLE;
                block.table = readTable(node, pkg, rels);
                doc.blocks.add(block);
            }
        }
        return doc;
    }

    private static void readSection(XmlNode sectPr, Docx.Document doc) {
        XmlNode pgSz = sectPr.child("pgSz");
        if (pgSz != null) {
            double w = pgSz.doubleAttr("w", 11906) / TWIPS_PER_PT;
            double h = pgSz.doubleAttr("h", 16838) / TWIPS_PER_PT;
            if (w > 100 && h > 100) {
                doc.pageWidthPt = w;
                doc.pageHeightPt = h;
            }
        }
        XmlNode pgMar = sectPr.child("pgMar");
        if (pgMar != null) {
            doc.marginTopPt = pgMar.doubleAttr("top", 1417) / TWIPS_PER_PT;
            doc.marginBottomPt = pgMar.doubleAttr("bottom", 1417) / TWIPS_PER_PT;
            doc.marginLeftPt = pgMar.doubleAttr("left", 1417) / TWIPS_PER_PT;
            doc.marginRightPt = pgMar.doubleAttr("right", 1417) / TWIPS_PER_PT;
        }
    }

    private static Docx.Paragraph readParagraph(XmlNode p, OfficePackage pkg, Map<String, String> rels) {
        Docx.Paragraph para = new Docx.Paragraph();
        XmlNode pPr = p.child("pPr");
        if (pPr != null) {
            XmlNode jc = pPr.child("jc");
            if (jc != null) {
                para.align = switchAlign(jc.attr("val", "left"));
            }
            XmlNode style = pPr.child("pStyle");
            if (style != null) {
                String val = style.attr("val", "");
                para.headingLevel = headingLevel(val);
            }
            XmlNode numPr = pPr.child("numPr");
            if (numPr != null) {
                para.listItem = true;
                XmlNode ilvl = numPr.child("ilvl");
                para.listLevel = ilvl == null ? 0 : ilvl.intAttr("val", 0);
            }
            XmlNode spacing = pPr.child("spacing");
            if (spacing != null) {
                para.spaceBeforePt = spacing.doubleAttr("before", 0) / TWIPS_PER_PT;
                para.spaceAfterPt = spacing.doubleAttr("after", 0) / TWIPS_PER_PT;
                double line = spacing.doubleAttr("line", 0);
                if (line > 0) {
                    // line 通常以 240 = 单倍行距
                    para.lineSpacing = Math.max(1.0, line / 240.0);
                }
            }
            XmlNode ind = pPr.child("ind");
            if (ind != null) {
                para.indentLeftPt = ind.doubleAttr("left", ind.doubleAttr("start", 0)) / TWIPS_PER_PT;
            }
        }
        if (para.headingLevel > 0) {
            double[] sizes = {0, 20, 17, 15, 13.5, 12, 11};
            double size = sizes[Math.min(para.headingLevel, 6)];
            Docx.Run run = new Docx.Run();
            run.bold = true;
            run.sizePt = size;
            run.text = "";
            para.runs.add(run);
            para.spaceBeforePt = Math.max(para.spaceBeforePt, 8);
            para.spaceAfterPt = Math.max(para.spaceAfterPt, 4);
        }

        for (XmlNode child : p.children) {
            if ("r".equals(child.name)) {
                readRun(child, para, pkg, rels);
            } else if ("bookmarkStart".equals(child.name) || "bookmarkEnd".equals(child.name)) {
                // 忽略
            }
        }
        return para;
    }

    private static void readRun(XmlNode r, Docx.Paragraph para, OfficePackage pkg, Map<String, String> rels) {
        Docx.Run run = new Docx.Run();
        XmlNode rPr = r.child("rPr");
        if (rPr != null) {
            run.bold = flag(rPr.child("b"), true);
            run.italic = flag(rPr.child("i"), true);
            run.underline = flag(rPr.child("u"), true);
            XmlNode sz = rPr.child("sz");
            if (sz != null) {
                run.sizePt = sz.doubleAttr("val", 21) / 2.0;
            }
            XmlNode color = rPr.child("color");
            if (color != null) {
                run.color = parseColor(color.attr("val", "000000"));
            }
            XmlNode fonts = rPr.child("rFonts");
            if (fonts != null) {
                String f = fonts.attr("eastAsia", fonts.attr("ascii", null));
                if (f != null) {
                    run.fontName = f;
                }
            }
        }

        StringBuilder text = new StringBuilder();
        boolean sawBreak = false;
        for (XmlNode child : r.children) {
            switch (child.name) {
                case "t":
                    text.append(child.textContent());
                    break;
                case "tab":
                    text.append("    ");
                    break;
                case "br": {
                    String type = child.attr("type", "textWrapping");
                    if ("page".equals(type)) {
                        sawBreak = true;
                    } else {
                        text.append('\n');
                    }
                    break;
                }
                case "drawing":
                case "pict": {
                    // 先把已积累的文本写出，再追加图片
                    if (text.length() > 0) {
                        Docx.Run before = copyOf(run);
                        before.text = text.toString();
                        para.runs.add(before);
                        text.setLength(0);
                    }
                    Docx.Run imageRun = readImage(child, pkg, rels);
                    if (imageRun != null) {
                        para.runs.add(imageRun);
                    }
                    break;
                }
                default:
                    break;
            }
        }
        if (text.length() > 0) {
            run.text = text.toString();
            para.runs.add(run);
        }
        if (sawBreak) {
            Docx.Run marker = new Docx.Run();
            marker.isImage = true;
            marker.text = "\u0000break";
            para.runs.add(marker);
        }
    }

    private static Docx.Run copyOf(Docx.Run src) {
        Docx.Run r = new Docx.Run();
        r.bold = src.bold;
        r.italic = src.italic;
        r.underline = src.underline;
        r.sizePt = src.sizePt;
        r.color = src.color;
        r.fontName = src.fontName;
        return r;
    }

    private static Docx.Run readImage(XmlNode drawing, OfficePackage pkg, Map<String, String> rels) {
        List<XmlNode> blips = drawing.findAll("blip");
        if (blips.isEmpty()) {
            return null;
        }
        String embed = blips.get(0).attr("embed");
        if (embed == null) {
            return null;
        }
        String path = rels.get(embed);
        if (path == null) {
            return null;
        }
        byte[] data = pkg.file(path);
        if (data == null) {
            return null;
        }
        Docx.Run run = new Docx.Run();
        run.isImage = true;
        run.image = data;
        XmlNode extent = drawing.child("extent");
        if (extent != null) {
            run.imageWidthPt = extent.doubleAttr("cx", 0) / EMU_PER_PT;
            run.imageHeightPt = extent.doubleAttr("cy", 0) / EMU_PER_PT;
        }
        if (run.imageWidthPt <= 0) {
            run.imageWidthPt = 200;
            run.imageHeightPt = 150;
        }
        return run;
    }

    private static Docx.Table readTable(XmlNode tbl, OfficePackage pkg, Map<String, String> rels) {
        Docx.Table table = new Docx.Table();
        for (XmlNode tr : tbl.childrenNamed("tr")) {
            Docx.Row row = new Docx.Row();
            for (XmlNode tc : tr.childrenNamed("tc")) {
                Docx.Cell cell = new Docx.Cell();
                XmlNode gridSpan = tc.child("tcPr") == null ? null : tc.child("tcPr").child("gridSpan");
                if (gridSpan != null) {
                    cell.colSpan = gridSpan.intAttr("val", 1);
                }
                for (XmlNode p : tc.childrenNamed("p")) {
                    cell.paragraphs.add(readParagraph(p, pkg, rels));
                }
                row.cells.add(cell);
            }
            table.rows.add(row);
        }
        return table;
    }

    private static boolean flag(XmlNode node, boolean whenPresent) {
        if (node == null) {
            return false;
        }
        String val = node.attr("val");
        if (val == null) {
            return whenPresent;
        }
        return !("0".equals(val) || "false".equals(val) || "none".equals(val));
    }

    private static TextAlign switchAlign(String val) {
        switch (val) {
            case "center":
                return TextAlign.CENTER;
            case "right":
            case "end":
                return TextAlign.RIGHT;
            case "both":
            case "distribute":
                return TextAlign.JUSTIFY;
            default:
                return TextAlign.LEFT;
        }
    }

    private static int headingLevel(String styleVal) {
        String v = styleVal.toLowerCase();
        if (v.startsWith("heading")) {
            String digits = v.replaceAll("[^0-9]", "");
            if (!digits.isEmpty()) {
                return Math.min(6, Integer.parseInt(digits));
            }
        }
        if (v.equals("title")) {
            return 1;
        }
        return 0;
    }

    static int parseColor(String hex) {
        try {
            String h = hex.replace("#", "").trim();
            if (h.length() == 6) {
                return 0xFF000000 | Integer.parseInt(h, 16);
            }
            if (h.length() == 8) {
                return (int) Long.parseLong(h, 16);
            }
        } catch (NumberFormatException ignored) {
            // 交给默认色
        }
        return 0xFF000000;
    }
}
