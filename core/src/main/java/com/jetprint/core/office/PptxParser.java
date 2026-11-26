package com.jetprint.core.office;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * PPTX 解析：presentation.xml 取幻灯片尺寸与顺序，逐页解析 sp / pic / graphicFrame。
 * 坐标单位 EMU → pt（1pt = 12700 EMU），渲染端按纸张尺寸整体缩放。
 * 不覆盖：动画、SmartArt、图表、组合（只取直接子形状）、母版占位符继承的字体色。
 */
public final class PptxParser {

    private static final double EMU_PER_PT = 12700.0;

    private PptxParser() {
    }

    public static Pptx.Deck parse(OfficePackage pkg) throws IOException {
        Pptx.Deck deck = new Pptx.Deck();
        XmlNode presentation = pkg.xml("ppt/presentation.xml");
        XmlNode sldSz = presentation.child("sldSz");
        if (sldSz != null) {
            deck.widthPt = sldSz.doubleAttr("cx", 9144000) / EMU_PER_PT;
            deck.heightPt = sldSz.doubleAttr("cy", 6858000) / EMU_PER_PT;
        }
        Map<String, String> rels = pkg.rels("ppt/_rels/presentation.xml.rels", "ppt");
        XmlNode idList = presentation.child("sldIdLst");
        if (idList == null) {
            return deck;
        }
        for (XmlNode sldId : idList.childrenNamed("sldId")) {
            String rid = sldId.attr("id");
            String path = rid == null ? null : rels.get(rid);
            if (path == null || !pkg.has(path)) {
                continue;
            }
            deck.slides.add(parseSlide(pkg, path));
        }
        return deck;
    }

    private static Pptx.Slide parseSlide(OfficePackage pkg, String path) throws IOException {
        Pptx.Slide slide = new Pptx.Slide();
        String dir = path.substring(0, path.lastIndexOf('/'));
        String file = path.substring(path.lastIndexOf('/') + 1);
        Map<String, String> rels = pkg.rels(dir + "/_rels/" + file + ".rels", dir);

        XmlNode root = pkg.xml(path);
        XmlNode cSld = root.child("cSld");
        XmlNode spTree = cSld == null ? null : cSld.child("spTree");
        if (spTree == null) {
            return slide;
        }
        for (XmlNode node : spTree.children) {
            if ("sp".equals(node.name)) {
                slide.shapes.add(parseShape(node));
            } else if ("pic".equals(node.name)) {
                Pptx.Shape shape = parsePicture(node, pkg, rels);
                if (shape != null) {
                    slide.shapes.add(shape);
                }
            } else if ("graphicFrame".equals(node.name)) {
                Pptx.Shape shape = parseTable(node);
                if (shape != null) {
                    slide.shapes.add(shape);
                }
            }
        }
        return slide;
    }

    private static Pptx.Shape parseShape(XmlNode sp) {
        Pptx.Shape shape = new Pptx.Shape();
        shape.kind = Pptx.Shape.Kind.TEXT;
        readXfrm(sp, shape);

        XmlNode spPr = sp.child("spPr");
        if (spPr != null) {
            XmlNode fill = spPr.child("solidFill");
            if (fill != null) {
                XmlNode srgb = fill.child("srgbClr");
                if (srgb != null) {
                    shape.fillColor = 0xFF000000 | Integer.parseInt(srgb.attr("val", "FFFFFF"), 16);
                }
            }
        }

        XmlNode txBody = sp.child("txBody");
        if (txBody != null) {
            XmlNode bodyPr = txBody.child("bodyPr");
            if (bodyPr != null) {
                String anchor = bodyPr.attr("anchor", "t");
                shape.verticalCenter = "ctr".equals(anchor) || "c".equals(anchor);
            }
            for (XmlNode pNode : txBody.childrenNamed("p")) {
                shape.paragraphs.add(parseParagraph(pNode));
            }
        }
        shape.centered = !shape.paragraphs.isEmpty() &&
                shape.paragraphs.get(0).align == TextAlign.CENTER;
        return shape;
    }

    private static Pptx.Paragraph parseParagraph(XmlNode pNode) {
        Pptx.Paragraph para = new Pptx.Paragraph();
        XmlNode pPr = pNode.child("pPr");
        if (pPr != null) {
            String algn = pPr.attr("algn", "l");
            switch (algn) {
                case "ctr":
                    para.align = TextAlign.CENTER;
                    break;
                case "r":
                    para.align = TextAlign.RIGHT;
                    break;
                case "just":
                    para.align = TextAlign.JUSTIFY;
                    break;
                default:
                    para.align = TextAlign.LEFT;
                    break;
            }
            para.level = pPr.intAttr("lvl", 0);
        }
        for (XmlNode r : pNode.childrenNamed("r")) {
            Pptx.Run run = new Pptx.Run();
            XmlNode t = r.child("t");
            run.text = t == null ? "" : t.textContent();
            XmlNode rPr = r.child("rPr");
            if (rPr != null) {
                run.bold = "1".equals(rPr.attr("b", "0"));
                run.italic = "1".equals(rPr.attr("i", "0"));
                double sz = rPr.doubleAttr("sz", 0);
                if (sz > 0) {
                    run.sizePt = sz / 100.0;
                }
                XmlNode fill = rPr.child("solidFill");
                if (fill != null) {
                    XmlNode srgb = fill.child("srgbClr");
                    if (srgb != null) {
                        run.color = 0xFF000000 | Integer.parseInt(srgb.attr("val", "000000"), 16);
                    }
                }
            }
            para.runs.add(run);
        }
        return para;
    }

    private static Pptx.Shape parsePicture(XmlNode pic, OfficePackage pkg, Map<String, String> rels) {
        XmlNode blipFill = pic.child("blipFill");
        XmlNode blip = blipFill == null ? null : blipFill.child("blip");
        if (blip == null) {
            return null;
        }
        String embed = blip.attr("embed");
        String path = embed == null ? null : rels.get(embed);
        byte[] data = path == null ? null : pkg.file(path);
        if (data == null) {
            return null;
        }
        Pptx.Shape shape = new Pptx.Shape();
        shape.kind = Pptx.Shape.Kind.PICTURE;
        shape.image = data;
        readXfrm(pic, shape);
        return shape;
    }

    private static Pptx.Shape parseTable(XmlNode frame) {
        XmlNode graphic = frame.child("graphic");
        XmlNode graphicData = graphic == null ? null : graphic.child("graphicData");
        XmlNode tbl = graphicData == null ? null : graphicData.child("tbl");
        if (tbl == null) {
            return null;
        }
        Pptx.Shape shape = new Pptx.Shape();
        shape.kind = Pptx.Shape.Kind.TABLE;
        readXfrm(frame, shape);
        shape.table = new ArrayList<>();
        for (XmlNode tr : tbl.childrenNamed("tr")) {
            List<String> row = new ArrayList<>();
            for (XmlNode tc : tr.childrenNamed("tc")) {
                XmlNode txBody = tc.child("txBody");
                StringBuilder sb = new StringBuilder();
                if (txBody != null) {
                    for (XmlNode p : txBody.childrenNamed("p")) {
                        for (XmlNode t : p.findAll("t")) {
                            sb.append(t.textContent());
                        }
                        sb.append(' ');
                    }
                }
                row.add(sb.toString().trim());
            }
            shape.table.add(row);
        }
        return shape;
    }

    private static void readXfrm(XmlNode node, Pptx.Shape shape) {
        XmlNode spPr = node.child("spPr");
        XmlNode xfrm = spPr == null ? null : spPr.child("xfrm");
        if (xfrm == null) {
            return;
        }
        XmlNode off = xfrm.child("off");
        XmlNode ext = xfrm.child("ext");
        if (off != null) {
            shape.xPt = off.doubleAttr("x", 0) / EMU_PER_PT;
            shape.yPt = off.doubleAttr("y", 0) / EMU_PER_PT;
        }
        if (ext != null) {
            shape.wPt = ext.doubleAttr("cx", 0) / EMU_PER_PT;
            shape.hPt = ext.doubleAttr("cy", 0) / EMU_PER_PT;
        }
    }
}
