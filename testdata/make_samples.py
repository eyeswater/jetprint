#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 Office 解析自检用的样本文件（docx / xlsx / pptx）。

用法：
    pip install python-docx openpyxl python-pptx
    python testdata/make_samples.py

产物（与本目录里的样本一致，可随时重新生成）：
    sample.docx  125 段落 + 3×3 表格 + 分页符（用于分页/换行/字体回落测试）
    sample.xlsx  59 行 × 4 列（文本/数字混排，用于网格与列宽测试）
    sample.pptx  2 张幻灯片（标题 + 正文，用于整页缩放测试）
    short.docx   单页文档（用于"自动双面 + 奇数页补白"测试）
"""
import os

import docx
import openpyxl
from pptx import Presentation

HERE = os.path.dirname(os.path.abspath(__file__))


def make_docx():
    d = docx.Document()
    d.add_heading("JetPrint Office 测试文档", level=1)
    d.add_paragraph("普通段落：这是用于验证 DOCX 解析与分页的中文内容。")

    p = d.add_paragraph()
    r = p.add_run("加粗片段")
    r.bold = True
    r2 = p.add_run(" + 斜体片段")
    r2.italic = True
    r3 = p.add_run(" + 红字")
    r3.font.color.rgb = docx.shared.RGBColor(0xC0, 0x00, 0x00)
    r3.font.size = docx.shared.Pt(16)

    table = d.add_table(rows=3, cols=3)
    for i in range(3):
        for j in range(3):
            table.cell(i, j).text = "R%dC%d" % (i, j)

    for i in range(120):
        d.add_paragraph("第 %d 行：The quick brown fox jumps over the lazy dog. 0123456789。" % (i + 1))

    d.add_page_break()
    d.add_paragraph("第二页（page break 之后）")
    d.save(os.path.join(HERE, "sample.docx"))


def make_short_docx():
    d = docx.Document()
    d.add_heading("单页双面测试", level=1)
    d.add_paragraph("这一页用于验证：开启自动双面后，奇数页会补一张白页，保证第二页在背面。")
    d.save(os.path.join(HERE, "short.docx"))


def make_xlsx():
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "数据"
    ws["A1"], ws["B1"], ws["C1"], ws["D1"] = "产品", "数量", "单价", "备注"
    for i in range(2, 60):
        ws["A%d" % i] = "型号-%03d" % i
        ws["B%d" % i] = i * 3
        ws["C%d" % i] = round(i * 1.25, 2)
        ws["D%d" % i] = "说明文字" if i % 5 == 0 else ""
    ws.column_dimensions["A"].width = 18
    ws.column_dimensions["B"].width = 10
    wb.save(os.path.join(HERE, "sample.xlsx"))


def make_pptx():
    prs = Presentation()
    s1 = prs.slides.add_slide(prs.slide_layouts[0])
    s1.shapes.title.text = "JetPrint PPTX 测试"
    s1.placeholders[1].text = "副标题：验证幻灯片解析与缩放"

    s2 = prs.slides.add_slide(prs.slide_layouts[1])
    s2.shapes.title.text = "第二页"
    tf = s2.placeholders[1].text_frame
    tf.text = "要点一：文本形状"
    for t in ["要点二：自动换行测试 " * 2, "要点三：字号与颜色"]:
        tf.add_paragraph().text = t
    prs.save(os.path.join(HERE, "sample.pptx"))


if __name__ == "__main__":
    make_docx()
    make_short_docx()
    make_xlsx()
    make_pptx()
    for name in ("sample.docx", "short.docx", "sample.xlsx", "sample.pptx"):
        path = os.path.join(HERE, name)
        print("%-14s %7d bytes" % (name, os.path.getsize(path)))
