# 架构说明

## 1. 模块划分

```
┌──────────────────────────── app (Android, Kotlin/Compose) ─────────────────────────────┐
│  MainActivity / AppRoot(HomeScreen) / LogsScreen        ← 界面与状态（Compose + StateFlow）│
│  PrintService（前台服务、通知、取消）                    ← 任务生命周期                        │
│  PrintPipeline（文档 → 渲染 → 编码 → 传输）              ← 主流程，可脱离 UI 单测               │
│  DocumentSources: PdfSource / ImageSource / TextSource / TestPageSource                  │
│  Rendering（位图 → GrayPage，N-up 拼版）                                                  │
│  transport: UsbTransport(OTG) / SocketTransport(9100) / FileTransport(导出 .pcl)          │
│  JobStore + JobBus + Prefs（JSON/SharedPreferences 持久化）                                │
└───────────────────────────────────────────┬─────────────────────────────────────────────┘
                                            │ 依赖（纯 JVM，可单独编译运行）
┌───────────────────────────────────────────▼─────────────────────────────────────────────┐
│  core (Java 17, 零第三方依赖)                                                             │
│  Pcl5Encoder  — PCL5 光栅编码（本项目的技术核心）                                          │
│  JobOptions   — 纸张/方向/双面/份数/N-up/阈值/抖动/分辨率（不可变 + Builder）                │
│  GrayPage/RasterPage/RowPacker/GrayConverter — 灰度→1bpp、2 倍放大                        │
│  PaperSize / PageRange / PrinterProfile / PrintLogger(FilePrintLogger)                   │
└───────────────────────────────────────────┬─────────────────────────────────────────────┘
                                            │ 被 PC 侧复用
┌───────────────────────────────────────────▼─────────────────────────────────────────────┐
│  tools (JVM CLI)                                                                          │
│  SelfTest      — AWT 画自检页 → 走完整链路 → 产出 .pcl                                      │
│  PclInspector  — 把 .pcl 反向解析，核对命令/页数/行数/行宽                                  │
└───────────────────────────────────────────────────────────────────────────────────────────┘
```

`core` 故意做成纯 Java、零依赖：这样同一份编码器可以在 PC 上用 `gradle :tools:run` 验证，
而不是"写完只能靠肉眼在手机上猜"。

## 2. 一次打印的时序

```
UI: 选文件 + 参数  →  构造 JobSpec(JSON)  →  PrintService.start()
                                              │
PrintService: startForeground(通知) ──────────┤
   execute(spec)                              │
   ├─ Logs.newJobLogger(id)  → files/logs/job-<id>.log
   ├─ PrintPipeline.run()
   │    ├─ DocumentSources.open()      → PdfRenderer / BitmapFactory / StaticLayout
   │    ├─ PageRange.parse("1-3,7")    → 选页
   │    ├─ transport.open()            → claimInterface + Bulk-OUT / Socket / File
   │    ├─ Pcl5Encoder.writeHeader()   → UEL + PJL + ESC E + 纸张/方向/双面/份数/分辨率
   │    ├─ for (sheet in sheets):
   │    │     Rendering.composeSheet() → GrayPage（300dpi 灰度，必要时 N-up 拼版）
   │    │     Pcl5Encoder.writePage()  → 逐行 ESC*b<len>W + 数据
   │    ├─ Pcl5Encoder.writeTrailer()  → ESC*rB 已在每页末尾, 这里补 ESC E + UEL/@PJL EOJ
   │    └─ 返回 Result(pages, bytes, destination)
   ├─ JobStore.update(record) + JobBus.publish(status)
   └─ 通知完成/失败，stopSelf()
```

## 3. 内存策略（关键）

| 阶段 | 数据结构 | A4 用量 |
|---|---|---|
| PDF 页面渲染（300dpi） | `Bitmap` ARGB_8888 2480×3508 | 33.3 MB |
| 灰度化 | `byte[]` 2480×3508 | 8.3 MB |
| 编码输出行缓冲 | 每行 `byte[621]` | 忽略不计 |
| 若按 600dpi 直接渲染（**未采用**） | `Bitmap` 4961×7016 | 139 MB（多数手机会 OOM） |

`Rendering.toGrayPage()` 逐行 `getPixels()` 后再灰度化，避免再分配一个整页 `int[]`（34.8 MB）。
`GrayPage` 用 `scaleFactor=2` 把行号映射回源行（`index/2`），所以 600dpi 输出不需要 600dpi 缓冲。

## 4. USB 通道细节

- 设备过滤：`bInterfaceClass == 7 (Printer)`，所以插 U 盘/键鼠不会误判。
- 端点：取该接口上 `direction == OUT && type == BULK` 的第一个端点。
- 传输：`bulkTransfer(endpoint, buffer, offset, 16KB, 5000ms)`，失败重试 3 次；
  每次返回字节数与请求不等就重试，连续失败抛 `IOException`（服务里转成任务失败 + 日志）。
- 权限：`UsbManager.requestPermission()` + 清单里声明的 `UsbPermissionReceiver`
  （PendingIntent 用 `FLAG_MUTABLE`，Android 12+ 必须）。
- 释放：`releaseInterface()` + `close()` 放在 `UsbBulkChannel.close()`，`finally` 里必调。

为什么不学 `android_usb_printer_demo` 用 `/dev/usb/lp0`：那条路要 root、要内核编 `CONFIG_USB_PRINTER`、
要 remount `/system`，在 2020 年以后的机器上基本走不通；USB Host API 是官方支持且无需特权的路径。

## 5. 任务与日志的边界

- 全局日志：`Logs.get()`（`files/logs/jetprint-<日期>.log`），记录启动、USB 枚举、界面动作。
- 任务日志：`Logs.newJobLogger(jobId)`（`files/logs/job-<id>.log`），Pipeline 与 Encoder 都往里写，
  包含每页行数、行宽、净荷字节、耗时。
- 两者都是 `FilePrintLogger`（core 里的实现，线程安全、逐行 flush，崩溃不丢日志）。
- 日志不会自动清理，App 内「日志」页有「清空」按钮（当前会话可留证，长期使用注意体积）。
