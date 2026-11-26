# JetPrint / 1020 Print

用手机的 USB OTG 口直接驱动打印机：**不 root、不装厂商 App、不联网上传**。
自己渲染页面、自己生成打印机语言，把字节流从 USB 或网络送到机器里。

一份源码，两个 APK：

| APK | 包名 | 面向机型 |
|---|---|---|
| **JetPrint** | `com.jetprint.app` | PCL5/PCL6 激光机（HP P2055d、M404dn、Kyocera…）、ESC/POS 热敏小票机、HP 1020 系列 |
| **1020 Print** | `com.jetprint.app1020` | 只做 HP LaserJet 1020 / 1018 / 1005 / 1000（需要先下发固件） |

两个 APK 编译自同一套代码，通用功能永远同步；差异只有 `BuildConfig.IS_1020` 一个常量。

---

## 它怎么工作

打印机的"方言"不一样，所以中间那层编码器也不一样。三条链路：

```
                ┌─ PDF / 图片 / 文本 / docx·xlsx·pptx ─┐
                │         （全部在手机本地解析）        │
                └───────────────┬──────────────────────┘
                                ↓ 渲染成 1bpp 位图（300dpi，可选 600）
                    ┌───────────┴───────────┬───────────────────┐
                    ↓                       ↓                   ↓
              Pcl5Encoder              ZjsEncoder          EscPosEncoder
           （HP P2055d 这类          （HP 1020 这类          （58/80mm 热敏机）
            PCL5/PCL6 激光机）        主机型 GDI 打印机）
                    ↓                       ↓                   ↓
                    └───────────┬───────────┴───────────────────┘
                                ↓
                   USB Host(OTG) / TCP 9100 / 导出文件
```

三句话概括：

- **PCL5 激光机**：发"位图 + 纸张/双面/份数"命令，打印机自己解释。支持自动双面、奇数页补白。
- **HP 1020 系**：机器出厂没有页面描述语言，插线后要先把 `sihpXXXX.dl` 固件灌进去，再用 ZjStream 喂位图。
- **热敏机**：`GS v 0` 光栅位图 + 走纸 + 切纸，按内容高度裁切，不浪费纸。

页面渲染是"300dpi 渲染 + 2 倍放大到 600dpi 输出"：内存只要 8 MB 灰度而不是 139 MB 位图，
几何仍是 600dpi。传输前用 Delta Row 压缩，文字页一页从 4.36 MB 压到 0.14–0.33 MB。

## 能做什么

- PDF、图片（jpg/png/webp/bmp）、纯文本
- **Office 原生解析**：docx / xlsx / pptx（自己解 OOXML，不依赖 WPS/Office）
- 内置自检页：装上就能打一张，用来验证链路
- 自动双面（长边/短边装订）+ 奇数页补空白
- 份数、页码范围（`1-3,7`、`all`、`5-`）、纵向/横向、2-up/4-up 拼版
- Delta Row 压缩、二值化阈值、Bayer 抖动、**照片模式（Floyd–Steinberg 误差扩散）**
- 任务历史、每任务独立日志、日志可查看/分享
- 前台服务 + 进度通知 + 取消

## 快速开始

环境：JDK 17、Android SDK 34（build-tools 34.0.0）、Gradle 8.9。

```bash
# 构建两个 APK
./gradlew :app:assembleDebug
# 产物：
#   app/build/outputs/apk/standard/debug/app-standard-debug.apk   （JetPrint）
#   app/build/outputs/apk/p1020/debug/app-p1020-debug.apk         （1020 Print）

# 安装
adb install -r app/build/outputs/apk/standard/debug/app-standard-debug.apk
```

用 OTG 线把打印机接到手机 → 打开 App → 「打印目标」里选中它 → 授权 USB →
「内置自检页」→「开始打印」。

> HP 1020 系列要先导入固件：App 内「固件」区导入 `sihp1020.dl`。
> 固件不随仓库分发，见 `docs/ZJS-1020.md` 的获取步骤。

## 自检（不需要打印机）

这是本项目的主要质量保证手段 —— 每个编码器的产物都能被机器验证：

```bash
./gradlew :tools:run          # 编码器自检：PCL5 / ESC-POS / Delta Row / 双面 / 照片模式
./gradlew :tools:officeTest   # Office 解析自检（用 testdata 里的样本）
./gradlew :tools:zjsCompare   # 把 ZjStream 报文与本机编译的 foo2zjs 逐字节比对
./gradlew :tools:inspect -Pfile=xxx.pcl -Pbytes=-1   # 校验任意产物结构
```

结果写入 `logs/`（已被 .gitignore 忽略），失败时进程退出码非 0。

## 目录结构

```
app/      Android 应用（Kotlin + Compose）：界面、前台服务、USB/网络/文件三种传输
core/     纯 JVM（Java，零第三方依赖）：PCL5 / ZjStream / ESC-POS 编码器、位图与压缩
tools/    命令行自检与校验器（JVM），以及给打印机发字节流的小脚本
docs/     各主题的说明文档
testdata/ docx/xlsx/pptx 样本（由脚本生成）
```

`core` 刻意不依赖 Android：同一份编码器既能在手机里跑，也能在 PC 上用 `gradle` 验证。

## 想加一台新机型？

- **PCL5 / PCL6 / ESC-POS 家族**：在 `core/.../PrinterProfile.java` 加一条常量，填 PDL、dpi、是否双面、卷宽即可，UI 自动出现。
- **主机型 / 私有协议**：需要新的编码器，代价见 `docs/PRINTER-SUPPORT.md`。

## 已知限制

- HP P1005~P1008、P1505 用的是 XQX 协议，尚未实现（它们不在支持列表里）。
- HP 1020 的平面数据目前是**未压缩**的（foo2zjs 用 JBIG1），真机出纸未验证，见 `docs/ZJS-1020.md`。
- Epson L 系列（ESC/P-R）不支持，原因与工作量见 `docs/PRINTER-SUPPORT.md`。
- 机型靠手动选择，USB 层拿不到具体型号。

## 协议

**0BSD** —— 可以商用、闭源再分发，甚至不需要保留版权声明。详见 `LICENSE`。
第三方参考与商标说明见 `NOTICE.md`。
