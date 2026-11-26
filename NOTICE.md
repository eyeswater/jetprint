# 第三方说明（NOTICE）

本仓库的代码（`app/`、`core/`、`tools/`）由本项目独立实现，以 **0BSD** 发布。

## 参考与对照的开源项目

| 项目 | 协议 | 与本仓库的关系 |
|---|---|---|
| [foo2zjs](https://github.com/OpenPrinting/foo2zjs) | GPLv2 | **仅作为协议参考与验证目标**。`core/zjs/` 里的 ZjStream 报文结构（记录头、item 布局、命令取值）依据其公开的头文件与源码行为重新实现；`tools/setup-foo2zjs.cmd` 会在**你的本机**获取并编译它，用于逐字节比对。本仓库**不包含**也没有链接 foo2zjs 的代码。 |
| [Ghostscript](https://ghostscript.com/) | AGPL | 未使用。本项目的栅格化由 Android 原生 API + 自写位图管线完成。 |
| AndroidX / Compose | Apache-2.0 | 通过 Gradle 依赖引入，未修改。 |

## 商标

- HP、LaserJet、PCL 是 HP Inc. 的商标；
- Epson、ESC/POS、ESC/P-R 是 Seiko Epson 的商标；
- PrintHand 是 Dynamix USA, LLC 的产品名。

本仓库仅出于**说明兼容性**的目的提及这些名称，与上述公司无任何隶属或授权关系。

## 打印机固件

HP 1020 系列所需的 `sihpXXXX.dl` 属于 HP 的版权物，本仓库**不分发**。
获取方式见 `docs/ZJS-1020.md`（用 foo2zjs 的 `getweb` + `arm2hpdl` 从 HP 官方镜像转换）。
