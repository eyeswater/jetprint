package com.jetprint.app.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jetprint.app.BuildConfig
import com.jetprint.app.Logs
import com.jetprint.app.data.Prefs
import com.jetprint.app.print.JobBus
import com.jetprint.app.print.JobSpec
import com.jetprint.app.print.JobState
import com.jetprint.app.print.PrintService
import com.jetprint.app.print.PrinterTarget
import com.jetprint.app.print.UsbPermissionBus
import com.jetprint.app.print.UsbPrinterFinder
import com.jetprint.core.PaperSize
import com.jetprint.core.PrinterProfile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 主界面（Compose）。
 *
 * 界面分四块，对应一次打印要做的决策：
 *   1. 打印目标：USB 打印机 / 手工添加的网络打印机 / 导出文件；以及机型（决定 PDL 与能力）
 *   2. 待打印文件：系统文件选择器、内置自检页
 *   3. 打印参数：纸张、自动双面、份数、分辨率、压缩、照片模式、页码
 *   4. 最近任务：状态、字节数、取消
 *
 * 状态全部用 `remember` 持有；任务本身由 [com.jetprint.app.print.PrintService] 执行，
 * 界面通过 [com.jetprint.app.print.JobBus] 的 StateFlow 观察进度。
 */
private data class PickedFile(val uri: Uri, val name: String, val mime: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot() {
    val context = LocalContext.current
    var showLogs by remember { mutableStateOf(false) }

    if (showLogs) {
        LogsScreen(onBack = { showLogs = false })
        return
    }

    val status by JobBus.status.collectAsState()
    val history by JobBus.history.collectAsState()

    var settings by remember { mutableStateOf(Prefs.settings) }
    var targetId by remember { mutableStateOf(Prefs.lastTarget?.id) }
    var picked by remember { mutableStateOf<PickedFile?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var netDialog by remember { mutableStateOf(false) }
    var profileDialog by remember { mutableStateOf(false) }
    var profileId by remember {
        mutableStateOf(
            Prefs.lastTarget?.profileId ?: if (BuildConfig.IS_1020) {
                PrinterProfile.HP_LASERJET_1020.id()
            } else {
                PrinterProfile.HP_LASERJET_P2055D.id()
            }
        )
    }
    // 1020 Print 这个 APK 只显示 ZjStream 机型；JetPrint 显示全部
    val profiles = if (BuildConfig.IS_1020) PrinterProfile.zjsFamily() else PrinterProfile.all()
    val profile = PrinterProfile.byId(profileId)
    val usbTargets = remember { mutableStateListOf<PrinterTarget>() }

    fun refreshUsb() {
        usbTargets.clear()
        usbTargets.addAll(UsbPrinterFinder.list(context).map { UsbPrinterFinder.toTarget(it) })
        Logs.get().d("UI", "USB 列表刷新：${usbTargets.size} 台")
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val name = queryDisplayName(context, uri)
            val mime = context.contentResolver.getType(uri) ?: guessMime(name)
            picked = PickedFile(uri, name, mime)
            Logs.get().i("UI", "已选择文件：$name（$mime）")
        }
    }

    val fwPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val target = PrinterProfile.byId(profileId).firmwareName()
            runCatching {
                com.jetprint.app.print.FirmwareStore.import(context, uri, target)
            }.onSuccess { f ->
                message = "固件已导入：${f.name}（${f.length() / 1024} KB）"
            }.onFailure { t ->
                message = "固件导入失败：${t.message}"
                Logs.get().e("FW", "固件导入失败", t)
            }
        }
    }

    DisposableEffect(Unit) {
        refreshUsb()
        val listener: (Boolean, String) -> Unit = { granted, device ->
            message = if (granted) "USB 已授权（$device），可以打印" else "USB 授权被拒绝"
            refreshUsb()
        }
        UsbPermissionBus.addListener(listener)
        onDispose { UsbPermissionBus.removeListener(listener) }
    }

    val allTargets = usbTargets + Prefs.networkTargets + PrinterTarget.FILE_TARGET
    val current = allTargets.firstOrNull { it.id == targetId }

    fun startPrint() {
        val file = picked
        if (file == null) {
            message = "先选择要打印的文件"
            return
        }
        val target = current
        if (target == null) {
            message = "先选择打印目标"
            return
        }
        Prefs.settings = settings
        Prefs.lastTarget = target

        if (target.kind == PrinterTarget.Kind.USB) {
            val device = UsbPrinterFinder.manager(context).deviceList.values
                .firstOrNull { it.deviceName == target.usbDeviceName }
            if (device == null) {
                message = "打印机已断开，请重新插拔 OTG"
                return
            }
            if (!UsbPrinterFinder.hasPermission(context, device)) {
                UsbPrinterFinder.requestPermission(context, device)
                message = "系统会弹窗询问 USB 权限，允许后再点一次打印"
                return
            }
        }

        val spec = JobSpec(
            id = UUID.randomUUID().toString().substring(0, 8),
            uri = file.uri.toString(),
            fileName = file.name,
            mime = file.mime,
            targetId = target.id,
            targetName = target.name,
            targetKind = target.kind.name,
            targetAddress = target.address,
            targetDeviceName = target.usbDeviceName,
            profileId = profileId,
            settings = settings
        )
        PrintService.start(context, spec)
        message = "任务已提交：${file.name}"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("JetPrint", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = Color.White,
                    actionIconContentColor = Color.White
                ),
                actions = {
                    TextButton(onClick = { showLogs = true }) {
                        Text("日志", color = Color.White)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 状态条
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (status?.state) {
                        JobState.RENDERING -> "渲染中 ${status?.progress ?: 0}%"
                        JobState.SENDING -> "发送中 ${status?.progress ?: 0}%"
                        JobState.DONE -> "上一任务已完成"
                        JobState.FAILED -> "上一任务失败：${status?.message}"
                        JobState.QUEUED -> "排队中"
                        null -> "空闲"
                    },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (status != null && status?.state != JobState.DONE && status?.state != JobState.FAILED) {
                LinearProgressIndicator(
                    progress = { (status?.progress ?: 0) / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            status?.message?.takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 12.sp, color = Color(0xFF5F6368))
            }

            // 打印目标
            SectionCard("1 · 打印目标") {
                allTargets.forEach { target ->
                    TargetRow(
                        target = target,
                        selected = target.id == targetId,
                        onClick = {
                            targetId = target.id
                            Prefs.lastTarget = target
                        }
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    OutlinedButton(onClick = { refreshUsb() }) { Text("刷新 USB") }
                    OutlinedButton(onClick = { netDialog = true }) { Text("加网络打印机") }
                    current?.takeIf { it.kind == PrinterTarget.Kind.USB }?.let {
                        OutlinedButton(onClick = {
                            val device = UsbPrinterFinder.manager(context).deviceList.values
                                .firstOrNull { d -> d.deviceName == it.usbDeviceName }
                            if (device != null) UsbPrinterFinder.requestPermission(context, device)
                        }) { Text("授权 USB") }
                    }
                }
                Text(
                    "提示：P2055d 是 USB 机型，插 OTG 线后首次会弹权限；" +
                            "P2055dn/x 可以走 9100 端口。",
                    fontSize = 11.sp,
                    color = Color(0xFF5F6368),
                    modifier = Modifier.padding(top = 6.dp)
                )
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("机型：${profile.displayName()}", fontSize = 13.sp)
                        Text(
                            "${profile.pdlLabel()} · ${profile.note()}",
                            fontSize = 11.sp,
                            color = Color(0xFF5F6368)
                        )
                    }
                    OutlinedButton(onClick = { profileDialog = true }) { Text("选择机型") }
                }

                // 主机型（1020 系）专用：固件导入
                if (profile.needsFirmware()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    val fwName = profile.firmwareName()
                    var fwSize by remember(fwName) {
                        mutableStateOf(com.jetprint.app.print.FirmwareStore.sizeOf(fwName))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "固件：$fwName",
                                fontSize = 13.sp,
                                color = if (fwSize > 0) Color(0xFF1B5E20) else Color(0xFF9C2727)
                            )
                            Text(
                                if (fwSize > 0) "已就绪（${fwSize / 1024} KB），每次插线会自动下发"
                                else "未导入——1020 系必须先灌固件才能打印",
                                fontSize = 11.sp,
                                color = Color(0xFF5F6368)
                            )
                        }
                        OutlinedButton(onClick = { fwPicker.launch(arrayOf("*/*")) }) { Text("导入 .dl") }
                    }
                    Text(
                        "获取方式（电脑上）：foo2zjs 目录里执行 ./getweb 1020 得到 sihp1020.img，\n" +
                                "再 ./arm2hpdl sihp1020.img > sihp1020.dl，把 .dl 传手机后在这里导入。",
                        fontSize = 10.sp,
                        color = Color(0xFF80868B)
                    )
                }
            }

            // 文件
            SectionCard("2 · 待打印文件") {
                Text(picked?.name ?: "尚未选择", fontSize = 14.sp)
                picked?.let {
                    Text("${it.mime} · ${it.uri}", fontSize = 10.sp, color = Color(0xFF5F6368))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        picker.launch(
                            arrayOf(
                                "application/pdf",
                                "image/*",
                                "text/plain",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                            )
                        )
                    }) { Text("选择文件") }
                    OutlinedButton(onClick = {
                        picked = PickedFile(
                            Uri.parse("test://selftest"),
                            "JetPrint 自检页",
                            "application/x-jetprint-test"
                        )
                        message = "已选好内置自检页，点「开始打印」即可验证链路"
                    }) { Text("内置自检页") }
                    OutlinedButton(onClick = { picked = null }) { Text("清除") }
                }
            }

            // 参数
            SectionCard("3 · 打印参数") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("纸张", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    PaperSize.values().forEach { paper ->
                        ChoiceChip(
                            label = paper.name,
                            selected = settings.paper == paper.name,
                            onClick = { settings = settings.copy(paper = paper.name) }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("自动双面", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    ChoiceChip("关闭", settings.duplex == "SIMPLEX") { settings = settings.copy(duplex = "SIMPLEX") }
                    ChoiceChip("长边装订", settings.duplex == "LONG_EDGE") { settings = settings.copy(duplex = "LONG_EDGE") }
                    ChoiceChip("短边装订", settings.duplex == "SHORT_EDGE") { settings = settings.copy(duplex = "SHORT_EDGE") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("末页补空白", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    Switch(
                        checked = settings.padToEven,
                        enabled = settings.duplex != "SIMPLEX",
                        onCheckedChange = { settings = settings.copy(padToEven = it) }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "奇数页时补一张白页，最后一页始终在正面",
                        fontSize = 11.sp,
                        color = Color(0xFF5F6368)
                    )
                }
                val duplexAvailable = profile.duplexUnit()
                if (!duplexAvailable) {
                    Text(
                        "注意：${profile.displayName()} 未声明双面器，双面设置可能被打印机忽略。",
                        fontSize = 11.sp,
                        color = Color(0xFF9C2727)
                    )
                }
                if (profile.pdl() == PrinterProfile.Pdl.ESC_POS) {
                    Text(
                        "热敏机模式：纸张/分辨率自动切到 ${profile.rollWidthDots()} 点宽 / 203dpi，" +
                                "内容按实际高度裁切后再走纸${if (profile.cutter()) "并半切" else ""}。",
                        fontSize = 11.sp,
                        color = Color(0xFF5F6368)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("方向", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    ChoiceChip("纵向", !settings.landscape) { settings = settings.copy(landscape = false) }
                    ChoiceChip("横向", settings.landscape) { settings = settings.copy(landscape = true) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("拼版", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    ChoiceChip("1 页", settings.nUp == 1) { settings = settings.copy(nUp = 1) }
                    ChoiceChip("2 页", settings.nUp == 2) { settings = settings.copy(nUp = 2) }
                    ChoiceChip("4 页", settings.nUp == 4) { settings = settings.copy(nUp = 4) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("份数", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    Stepper(settings.copies, 1, 99) { settings = settings.copy(copies = it) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("分辨率", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    ChoiceChip("600dpi", settings.outputDpi == 600) {
                        settings = settings.copy(outputDpi = 600, renderDpi = 300)
                    }
                    ChoiceChip("300dpi", settings.outputDpi == 300) {
                        settings = settings.copy(outputDpi = 300, renderDpi = 300)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Bayer 抖动", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    Switch(
                        checked = settings.dither,
                        onCheckedChange = { settings = settings.copy(dither = it) }
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("阈值 ${settings.threshold}", fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("阈值", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    Stepper(settings.threshold, 40, 240, step = 10) {
                        settings = settings.copy(threshold = it)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Delta Row 压缩", fontSize = 13.sp, modifier = Modifier.width(120.dp))
                    Switch(
                        checked = settings.deltaRow,
                        onCheckedChange = { settings = settings.copy(deltaRow = it) }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("（文字页可压到 ~4%，白行只占 20 B）", fontSize = 11.sp, color = Color(0xFF5F6368))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("照片模式", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    Switch(
                        checked = settings.photoMode,
                        onCheckedChange = { settings = settings.copy(photoMode = it) }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Floyd–Steinberg 误差扩散，灰度过渡更自然",
                        fontSize = 11.sp,
                        color = Color(0xFF5F6368)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("页码", fontSize = 13.sp, modifier = Modifier.width(92.dp))
                    OutlinedTextField(
                        value = settings.pageRange,
                        onValueChange = { settings = settings.copy(pageRange = it) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    "页码示例：all、1-3、1-3,7、5- ；输出 600dpi 时手机只渲染 300dpi 再 2 倍放大，" +
                            "A4 单页约 4.36 MB 光栅数据。",
                    fontSize = 11.sp,
                    color = Color(0xFF5F6368)
                )
            }

            Button(
                onClick = { startPrint() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                enabled = picked != null && current != null
            ) {
                Text("开始打印", fontSize = 16.sp)
            }
            message?.let {
                Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }

            // 历史
            SectionCard("4 · 最近任务") {
                if (history.isEmpty()) {
                    Text("还没有任务", fontSize = 12.sp, color = Color(0xFF5F6368))
                } else {
                    history.take(8).forEachIndexed { index, record ->
                        if (index > 0) HorizontalDivider()
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text("${record.fileName} → ${record.targetName}", fontSize = 13.sp)
                            Text(
                                "${record.state} · ${record.pages} 页 · ${record.bytes} 字节 · " +
                                        timeText(record.createdAt),
                                fontSize = 11.sp,
                                color = Color(0xFF5F6368)
                            )
                            if (record.message.isNotBlank()) {
                                Text(record.message, fontSize = 11.sp, color = Color(0xFF5F6368))
                            }
                        }
                    }
                    OutlinedButton(onClick = {
                        PrintService.cancel(context)
                        message = "已请求取消当前任务"
                    }) { Text("取消当前任务") }
                }
            }

            Text(
                "JetPrint · 不开源依赖、不联网上传：所有渲染与编码都在本机完成，日志在 " +
                        "${Logs.logDir().absolutePath}",
                fontSize = 10.sp,
                color = Color(0xFF80868B),
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
            )
        }
    }

    if (profileDialog) {
        AlertDialog(
            onDismissRequest = { profileDialog = false },
            title = { Text("选择打印机型") },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    profiles.forEach { p ->                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    profileId = p.id()
                                    profileDialog = false
                                    message = "机型已切换为 ${p.displayName()}"
                                    Logs.get().i("UI", "切换机型：${p.displayName()}（${p.pdlLabel()}）")
                                }
                                .padding(vertical = 8.dp)
                        ) {
                            Text(p.displayName(), fontSize = 13.sp)
                            Text(
                                "${p.pdlLabel()} · ${p.note()}",
                                fontSize = 11.sp,
                                color = Color(0xFF5F6368)
                            )
                        }
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { profileDialog = false }) { Text("关闭") }
            }
        )
    }

    if (netDialog) {
        NetworkDialog(
            onDismiss = { netDialog = false },
            onAdd = { host, port ->
                val target = PrinterTarget(
                    id = "net:$host:$port",
                    name = "网络打印机 $host:$port",
                    kind = PrinterTarget.Kind.NETWORK,
                    address = "$host:$port"
                )
                Prefs.addNetworkTarget(target)
                targetId = target.id
                Prefs.lastTarget = target
                netDialog = false
                message = "已添加 ${target.name}"
            }
        )
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            content()
        }
    }
}

@Composable
private fun TargetRow(target: PrinterTarget, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                RoundedCornerShape(8.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (selected) "●" else "○", color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(target.name, fontSize = 13.sp)
            Text(target.describe(), fontSize = 11.sp, color = Color(0xFF5F6368))
        }
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 12.sp,
        color = if (selected) Color.White else MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(end = 6.dp)
            .background(
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                RoundedCornerShape(16.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

@Composable
private fun Stepper(value: Int, min: Int, max: Int, step: Int = 1, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { onChange((value - step).coerceAtLeast(min)) }) { Text("−") }
        Text(
            "$value",
            modifier = Modifier.padding(horizontal = 12.dp),
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp
        )
        OutlinedButton(onClick = { onChange((value + step).coerceAtMost(max)) }) { Text("+") }
    }
}

@Composable
private fun NetworkDialog(onDismiss: () -> Unit, onAdd: (String, Int) -> Unit) {
    var host by remember { mutableStateOf("192.168.1.100") }
    var port by remember { mutableStateOf("9100") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加网络打印机") },
        text = {
            Column {
                OutlinedTextField(
                    value = host, onValueChange = { host = it },
                    label = { Text("IP 地址") }, singleLine = true
                )
                OutlinedTextField(
                    value = port, onValueChange = { port = it },
                    label = { Text("端口（JetDirect 默认 9100）") }, singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(host.trim(), port.trim().toIntOrNull() ?: 9100) }) {
                Text("添加")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    var name = uri.lastPathSegment ?: "document"
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) {
                name = cursor.getString(index) ?: name
            }
        }
    }
    return name
}

private fun guessMime(name: String): String = when {
    name.endsWith(".pdf", true) -> "application/pdf"
    name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
    name.endsWith(".png", true) -> "image/png"
    else -> "text/plain"
}

private fun timeText(epoch: Long): String =
    SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(epoch))
