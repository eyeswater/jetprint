package com.jetprint.app.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jetprint.app.Logs
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var files by remember { mutableStateOf(Logs.listLogs()) }
    var viewing by remember { mutableStateOf<File?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("日志 · ${Logs.logDir().absolutePath}") },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text("返回", color = Color.White) }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = Color.White
                )
            )
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { files = Logs.listLogs() }) { Text("刷新") }
                OutlinedButton(onClick = {
                    val all = files.take(5).joinToString("\n\n") { f ->
                        "===== ${f.name} =====\n" + Logs.readLog(f)
                    }
                    share(context, "JetPrint 日志", all.ifBlank { "（没有日志）" })
                }) { Text("分享最近的日志") }
                OutlinedButton(onClick = {
                    Logs.clearAll()
                    files = Logs.listLogs()
                }) { Text("清空") }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            if (files.isEmpty()) {
                Text("还没有日志文件", fontSize = 13.sp, color = Color(0xFF5F6368))
            }
            LazyColumn(Modifier.fillMaxWidth()) {
                items(files) { file ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { viewing = file }
                            .padding(vertical = 8.dp)
                    ) {
                        Text(file.name, fontSize = 13.sp)
                        Text(
                            "${file.length()} 字节 · " +
                                    SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(file.lastModified())),
                            fontSize = 11.sp,
                            color = Color(0xFF5F6368)
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    viewing?.let { file ->
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text(file.name, fontSize = 14.sp) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        Logs.readLog(file),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    share(context, file.name, Logs.readLog(file))
                }) { Text("分享") }
            },
            dismissButton = {
                TextButton(onClick = { viewing = null }) { Text("关闭") }
            }
        )
    }
}

private fun share(context: android.content.Context, subject: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(intent, "分享日志"))
}
