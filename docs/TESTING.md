# 测试手册

## A. 无打印机时的验证（先做这个）

```powershell
$env:JAVA_HOME='<JDK17>'; $env:GRADLE_USER_HOME='<GRADLE_USER_HOME>'
cd .
& <gradle.bat> :tools:run          # 期望 BUILD SUCCESSFUL，末尾 passed=28 failed=0
```

会得到两个证据：

- `logs\selftest.log`：28 项检查逐条 PASS（位运算、几何、命令结构、页码范围）；
- `logs\artifacts\*.pcl`：真实可打印的字节流（4.4 MB / 8.8 MB）。

把 .pcl 打到打印机（有网络打印服务器或 P2055dn 时）：

```powershell
.\tools\send-pcl.ps1 -Host 192.168.1.50 -Port 9100 -File .\logs\artifacts\selftest-A4-600dpi-simplex.pcl
```

或 Linux/macOS：`nc 192.168.1.50 9100 < selftest-A4-600dpi-simplex.pcl`

## B. 手机 + P2055d 真机验证

```powershell
adb devices
adb install -r app\build\outputs\apk\debug\app-debug.apk
# 插上 OTG 线后看 USB 枚举
adb logcat -c ; adb logcat | Select-String -Pattern 'JetPrint|USB|PCL|USB_PERMISSION'
```

在 App 里依次点：目标 → 授权 USB → 内置自检页 → 开始打印。

期望日志（`files/logs/job-<id>.log`）：

```
[PCL] 任务头：JobOptions{A4 210×297 mm, out=600dpi, render=300dpi, 单面, copies=1, 纵向, ...}
[PCL] 页 1 完成：7016 行 × 621 字节
[PCL] 任务结束：共 1 页，光栅净荷 4356936 字节（4.16 MiB）
[USB] 接口 id=0 class=7 端点=0x01 maxPacket=512
[USB] 通道关闭，本次共写 4406196 字节
[PIPE] 任务完成：1 页，4406196 字节 → USB bulk-out ...
```

把日志取出到 PC：

```powershell
adb shell run-as com.jetprint.app.debug ls files/logs
adb shell "run-as com.jetprint.app.debug cat files/logs/job-xxxxxxxx.log" > job.log
# 或直接用 App 内「日志 → 分享」发到微信/邮件
```

## B2. 真机自动跑单（不需要打印机）

用 Intent 额外参数让 App 自己在设备上跑一遍"解析 → 排版 → 光栅 → PCL"：

```powershell
$adb = '<ANDROID_SDK>\platform-tools\adb.exe'
$pkg = 'com.jetprint.app.debug'
$dev = '<你的设备序列号>'

# 把样本推到 App 私有外部目录（不需要任何存储权限）
& $adb -s $dev shell "mkdir -p /sdcard/Android/data/$pkg/files"
& $adb -s $dev push testdata\sample.docx "/sdcard/Android/data/$pkg/files/sample.docx"

# 单面跑一单
& $adb -s $dev shell "am start -n $pkg/com.jetprint.app.MainActivity --ez autorun true -e autorun_file /sdcard/Android/data/$pkg/files/sample.docx"

# 双面（长边）+ 奇数页补白
& $adb -s $dev shell "am start -n $pkg/com.jetprint.app.MainActivity --ez autorun true --es autorun_duplex LONG_EDGE --ez autorun_pad true -e autorun_file /sdcard/Android/data/$pkg/files/short.docx"

# 取日志与产物
& $adb -s $dev shell "run-as $pkg ls -t files/logs"
& $adb -s $dev exec-out run-as $pkg cat files/logs/job-xxxxxxxx.log
& $adb -s $dev shell "ls -l /sdcard/Android/data/$pkg/files/export"
& $adb -s $dev pull "/sdcard/Android/data/$pkg/files/export/short-xxxx.pcl" logs/artifacts/device.pcl

# 结构化校验手机产物
gradle :tools:inspect -Pfile=logs/artifacts/device.pcl -Pbytes=-1
```

期望：日志里出现 `自动双面：总张数 1 为奇数，已补 1 张空白页 → 2 张`、
`PCL 任务结束：共 2 页`，`inspect` 输出 `pages : 2` 且 `verdict : OK`。

## C. 分层定位法（出问题时按这个顺序砍）

1. **编码层**：`gradle :tools:run` 是否 28/28 PASS？不过 → 改代码，不要怀疑打印机。
2. **传输层**：导出 .pcl 后 `send-pcl.ps1` 走 9100 能打出来吗？能 → USB 通道问题（权限/线/接口占用）。
3. **USB 层**：`adb logcat | grep USB_PERMISSION` 有没有 `granted=true`；没有 → 权限流程问题。
4. **渲染层**：把 .pcl 用第三方 PCL 预览器（Ghostscript `gs -sDEVICE=png16m`）打开看图像是否正确。
5. **机型层**：纸张/方向/双面命令是否与实际装纸一致（见 `docs/PCL-NOTES.md` 第 6 节表）。

## D. 回归检查清单

- [ ] `gradle :tools:run` 全绿
- [ ] `gradle :app:assembleDebug` 成功，APK 可安装
- [ ] 内置自检页能打（细线不断、渐变有层次、四角标记完整）
- [ ] PDF 3 页文档，页码 `1-3` 与 `2` 结果符合预期
- [ ] 双面长边：第 2 页在纸张背面且方向正确
- [ ] 份数=2：出两张
- [ ] 目标选「导出 .pcl」时，文件出现在 `Android/data/.../files/export/`
- [ ] 任务历史里有记录，`job-<id>.log` 内容完整
- [ ] 拔出 OTG 后点打印：提示"打印机已断开"，不崩溃
