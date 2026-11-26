# PrintHand 功能对照表

对照对象：PrintHand Mobile Print（Dynamix USA, LLC，闭源商业软件，支持 6,580 款机型 / 70 品牌）。
本项目的定位不是"复刻它"，而是**在 P2055d 这一款机型上把核心链路做扎实**，其余能力标出差距与路线。

| 能力 | PrintHand | JetPrint 现状 | 备注 / 路线 |
|---|---|---|---|
| USB OTG 直连打印 | ✅（Android 6.0+ USB host） | ✅ | 都是 UsbManager + Bulk，不 root |
| 网络打印 RAW 9100 | ✅ | ✅ | P2055dn/x 或打印服务器 |
| IPP / IPP Everywhere | ✅ | ❌ | 需实现 IPP 1.1（Print-Job + attributes），见 roadmap |
| Wi-Fi Direct | ✅ | ❌ | 需 `WifiP2pManager` + 打印机 WPA 流程 |
| 蓝牙（ESC/POS 小票） | ✅ | ❌ | 与激光机无关，优先级低 |
| mDNS/Bonjour 自动发现 | ✅ | ❌ | 可用 `NsdManager` 监听 `_pdl-datastream._tcp` |
| 厂商驱动库（多品牌） | ✅ 6580 款 | ⚠️ PCL5 家族通用（6 条内置 profile）+ ESC/POS 热敏 2 条 | 加 PCL5 机型=改一条 profile；非 PCL/ESC-POS 需新编码器，见 PRINTER-SUPPORT.md |
| PDF 打印 | ✅ | ✅ | PdfRenderer |
| 图片打印 | ✅ | ✅ | BitmapFactory + 等比缩放 |
| Office（doc/xls/ppt） | ✅ 内置解析 | ✅ docx/xlsx/pptx 原生解析（.doc/.xls/.ppt 不支持） | 自己解 OOXML；字体回落见 OFFICE-NOTES |
| 网页打印 | ✅ | ❌ | 可用 WebView 离屏绘制，见 roadmap |
| 邮件/联系人/短信打印 | ✅ | ❌ | 系统 `ACTION_SEND` 已注册，PDF/图片/文本可直接进来 |
| 双面 | ✅ | ✅ 自动双面（长边/短边）+ 奇数页补白 | PJL 与 PCL 双层下发，每页重申；P2055d 内置双面器 |
| 打印压缩 | 未公开 | ✅ Delta Row（3%–7%） | 未做 CCITT G4，理由见 PCL-NOTES 第 7 节 |
| 份数 / 页码范围 | ✅ | ✅ | `1-3,7` / `all` / `5-` |
| N-up 拼版 | ✅ | ✅ 2-up/4-up（PDF） | 图片/文本源单页，拼版无意义 |
| 缩放 / 适应页面 | ✅ | ✅ 等比居中 | 未做"缩放百分比"手调 |
| 纸张尺寸选择 | ✅ | ✅ A4/Letter/Legal/A5 | A5 的 PCL 码为 25，部分老固件可能忽略 |
| 打印质量（dpi） | ✅ | ✅ 600 / 300 | 见 PCL-NOTES 的分辨率策略 |
| 打印队列 / 历史 | ✅ | ✅ 最近 100 条 + 每任务日志 | 不做多任务并发队列（一次一个前台任务） |
| 任务取消 | ✅ | ✅ 通知栏按钮 / 历史区按钮 | 在每张之间检查取消标志（块传输不可中断） |
| 远程/云打印 | ✅ | ❌ | 与"本地直连"目标无关 |
| 扫描（MFP） | ✅ | ❌ | 需要 eSCL/WSD，另一条产品线 |
| 打印完成回读 | 部分 | ❌ | PCL 单向；可加 `@PJL USTATUS DEVICE` 轮询 |
| 日志与可排查性 | 不公开 | ✅ 强 | 全局日志 + 每任务日志 + PC 侧自检日志 |
| 开源 | ❌（闭源，仅 SDK 示例） | ✅ 本项目源码全在仓库内 | — |

## 结论

- **P2055d 这一款**：JetPrint 的核心链路（渲染 → PCL5 编码 → OTG 传输）已闭环，且可离线自证。
- **PrintHand 的护城河**：不是"能不能打"，而是 6,580 款机型的驱动库 + IPP/蓝牙/云/扫描的覆盖面。
  这部分需要长期堆工程量，不存在"一个仓库写完"的可能。
- 若后续要扩，优先级建议：
  1. IPP over 9100 / IPP Everywhere（覆盖绝大多数现代网络打印机）；
  2. 打印完成回读（`@PJL USTATUS`）与失败重试；
  3. WebView → 位图的网页打印；
  4. CCITT G4 压缩（体积降 4–10 倍）；
  5. 更多 PCL5 机型参数表（P2035/P2055dn/x 之外）。
