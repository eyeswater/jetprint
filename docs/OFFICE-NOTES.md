# Office 原生解析笔记（docx / xlsx / pptx）

## 1. 为什么"原生解析"，而不是让 Office App 转 PDF

Android 上没有免费的 Office 渲染栈（LibreOffice 移植体积/许可证都不合适，Apache POI 在 Android 上依赖不全）。
把 docx 直接交给系统"打印"通常要求设备上有 WPS/Office 并支持导出 PDF —— 那就不是"我们打印"了。

本项目的做法：**自己解析 OOXML**（本质是 ZIP + XML），解析放在 `core`（纯 Java，PC 上可回归），
排版/绘制放在 App（需要字体度量）。这样链路上没有第三方 App、没有联网、没有转换服务。

## 2. 解析覆盖范围

| 格式 | 已支持 | 不支持（会退化，不会崩） |
|---|---|---|
| DOCX | 段落/对齐/缩进、粗体/斜体/下划线/字号/颜色、Heading 1–6、项目符号（•）、表格（含列宽均分、colSpan 只留首格）、内嵌图片、分页符、页面尺寸与页边距 | 脚注尾注、域代码（页码/目录）、文本框、SmartArt、图表、浮动图片环绕、多栏、精确编号样式 |
| XLSX | 多工作表（取第一张）、共享字符串、数字/布尔/日期（内置 numFmt 14–22、45–47）、粗体、数字右对齐、列宽、行高、分页（每页重复列字母表头） | 公式重算（读缓存值）、合并单元格、条件格式、图片、图表、透视表、自定义 numFmt 细节 |
| PPTX | 幻灯片数/尺寸（EMU→pt）、文本框（换行/对齐/字号/粗体/颜色/垂直居中）、图片、表格（等比网格） | 母版/占位符继承的样式、组合形状、SmartArt、图表、动画、备注页 |

解析器入口：
```
core/src/main/java/com/jetprint/core/office/
  OfficePackage.java   ZIP 解包（带 24MB/条目、160MB 总量上限，防压缩炸弹）
  XmlReader.java       SAX → XmlNode 小树（Android 与 JVM 都有 SAX，所以能共用）
  DocxParser.java      document.xml → 段落/表格/图片/分页
  XlsxParser.java      workbook/sharedStrings/styles/worksheet
  PptxParser.java      presentation + slide 形状
```

## 3. 字体问题：你担心的那点确实存在

**事实**：docx 里写的是 `w:rFonts w:eastAsia="宋体"`、`w:ascii="Calibri"` 这类字体名。
Android 上通常只有 Roboto / Noto Sans CJK，**没有宋体、没有 Calibri、没有微软雅黑**。
所以：

1. **字形会变**：同一段文字用不同字体，字宽不同 → 一行能放下的字数不同 → 换行点与 Word 不完全一致。
   这不会导致内容丢失，但页数可能与 Word 差 0～1 页（长文档更明显）。
2. **字体缺失不会报错**：`Typeface.create("宋体")` 在 Android 上会静默回落到默认字体，所以我们统一显式回落，
   避免不同 ROM 表现不一致。
3. **字号/行距是准的**：我们按 pt 换算成 px（`pxPerPt = 目标宽度 / 文档页宽`），
   行高用「字号 × 1.3」近似 Word 的单倍行距，视觉上接近。
4. **嵌入字体（可选增强）**：docx 可以把字体嵌进包里（`word/fonts/*.odttf`，混淆过的 EOT 变体）。
   理论上可以解出并用 `Typeface.createFromFile` 加载，但 odttf 需要按 GUID 做 XOR 解混淆，
   且体积会让 APK 暴涨 —— 目前列为 roadmap，不做。

**结论**：Office 打印在本项目里的定位是"内容准确、版式近似"。如果要求**像素级还原**，
正确做法是让 Office/WPS 导出 PDF 再走我们的 PDF 通道（PDF 自带字体子集，不存在替换问题）。

## 4. 排版实现要点

- **DOCX**：`DocxLayout` 先按文档页宽算出 `pxPerPt`，再用 `Paint.measureText` 逐 token 换行
  （CJK 逐字可断、拉丁按空格/连字符断词），行尾越界就把整行推到下一页；表格按列均分、行高取单元格最大行；
  图片按原始比例缩到内容宽度，放不下就换页。
- **XLSX**：列宽（"字符数"）× 字号 × 0.55 ≈ 像素；超宽文本截断加省略号（完整值仍在解析结果里）；
  每页重画列字母表头，方便对照原件。
- **PPTX**：整页等比缩放到纸张内容区并居中；形状按 EMU 坐标映射；文本按形状宽度换行，超出形状高度就截断
  （避免溢出到别人的框里）。

## 5. 怎么验证（不接打印机）

```powershell
# 生成样本（python-docx / openpyxl / python-pptx）
# 已放在 testdata\sample.docx / sample.xlsx / sample.pptx / short.docx
gradle :tools:officeTest        # 18 项断言：段落数、表格、中文、粗体、共享字符串、列宽、幻灯片…
gradle :tools:run               # 编码器自检 37 项
```

抽取出的文本会写到 `logs/office-extract.txt`，可以直接和原文档对读。

真机验证（不用打印机，导出 .pcl 后拉回来校验）：

```powershell
adb shell am start -n com.jetprint.app.debug/com.jetprint.app.MainActivity `
  --ez autorun true -e autorun_file /sdcard/Android/data/com.jetprint.app.debug/files/sample.docx
adb exec-out run-as com.jetprint.app.debug cat files/logs/job-xxxx.log
gradle :tools:inspect -Pfile=logs/artifacts/device-sample.pcl -Pbytes=-1
```

## 6. 已知限制（写在这里，免得踩坑时意外）

- 只支持 `.docx/.xlsx/.pptx`；老的 `.doc/.xls/.ppt`（二进制格式）不支持，会走"按文本读"的兜底分支（等于乱码），
  建议在 Office 里另存为 OOXML。
- 单文件解析上限：单条目 24 MB、展开总量 160 MB。
- 上百页的 DOCX 排版在手机上约 1–3 秒（含测量），不占内存尖峰（逐页渲染）。
