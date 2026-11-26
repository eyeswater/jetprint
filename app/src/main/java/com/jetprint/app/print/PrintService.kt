package com.jetprint.app.print

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.gson.Gson
import com.jetprint.app.Logs
import com.jetprint.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 前台 Service 执行打印任务：
 *  - 通知栏显示进度，任务期间不会被系统杀；
 *  - 每任务一份日志（files/logs/job-<id>.log）；
 *  - 结果写入 JobStore 历史。
 */
class PrintService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val canceled = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        JobStore.init(this)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                Logs.get().w("SVC", "收到取消请求")
                canceled.set(true)
                job?.cancel()
                return START_NOT_STICKY
            }
            else -> Unit
        }
        val json = intent?.getStringExtra(EXTRA_SPEC)
        if (json.isNullOrBlank()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val spec = runCatching { Gson().fromJson(json, JobSpec::class.java) }.getOrNull()
        if (spec == null) {
            Logs.get().e("SVC", "任务 JSON 解析失败")
            stopSelf(startId)
            return START_NOT_STICKY
        }

        startForeground(NOTIF_ID, buildNotification("准备打印 ${spec.fileName}", 0, true))
        canceled.set(false)
        job = scope.launch { execute(spec) }
        return START_NOT_STICKY
    }

    private fun execute(spec: JobSpec) {
        val log = Logs.newJobLogger(spec.id)
        val started = System.currentTimeMillis()
        var record = JobRecord(
            id = spec.id,
            fileName = spec.fileName,
            targetName = spec.targetName,
            state = JobState.QUEUED.name,
            createdAt = started,
            logPath = File(Logs.logDir(), "job-${spec.id}.log").absolutePath
        )
        JobStore.update(record)
        JobBus.refreshHistory()
        JobBus.publish(JobStatus(spec.id, JobState.RENDERING, 0, "开始"))

        try {
            log.i("SVC", "任务开始：目标=${spec.targetKind}/${spec.targetAddress}${spec.targetDeviceName} 文件=${spec.fileName}")
            val result = PrintPipeline.run(this, spec, log, { percent, message ->
                notifyProgress(spec.fileName, percent, message)
                JobBus.publish(JobStatus(spec.id, JobState.SENDING, percent, message))
                record = record.copy(state = JobState.SENDING.name, message = message)
                JobStore.update(record)
            }, { canceled.get() })

            record = record.copy(
                state = JobState.DONE.name,
                pages = result.pages,
                bytes = result.bytes,
                finishedAt = System.currentTimeMillis(),
                message = "已发送到 ${result.destination}"
            )
            JobBus.publish(JobStatus(spec.id, JobState.DONE, 100, record.message))
            notifyFinal("打印完成", "${spec.fileName} · ${result.pages} 页 · ${result.bytes} 字节")
            log.i("SVC", "任务成功：${record.message}，耗时 ${(record.finishedAt - started)} ms")
        } catch (t: Throwable) {
            val message = if (canceled.get()) "已取消" else (t.message ?: t.javaClass.simpleName)
            log.e("SVC", "任务失败：$message", t)
            record = record.copy(
                state = JobState.FAILED.name,
                finishedAt = System.currentTimeMillis(),
                message = message
            )
            JobBus.publish(JobStatus(spec.id, JobState.FAILED, 0, message))
            notifyFinal("打印失败", "$message（详情见日志）")
        } finally {
            JobStore.update(record)
            JobBus.refreshHistory()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    // ---------------- 通知 ----------------

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "打印任务", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
    }

    private fun buildNotification(title: String, progress: Int, ongoing: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancel = PendingIntent.getService(
            this, 2,
            Intent(this, PrintService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setContentIntent(open)
            .addAction(0, "取消", cancel)
        if (ongoing) {
            builder.setProgress(100, progress.coerceIn(0, 100), progress <= 0)
        }
        return builder.build()
    }

    private fun notifyProgress(fileName: String, percent: Int, message: String) {
        runCatching {
            NotificationManagerCompat.from(this)
                .notify(NOTIF_ID, buildNotification("打印中：$fileName · $message", percent, true))
        }
    }

    private fun notifyFinal(title: String, text: String) {
        runCatching {
            NotificationManagerCompat.from(this).notify(
                NOTIF_ID_FINAL,
                NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .build()
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "jetprint.jobs"
        private const val NOTIF_ID = 1001
        private const val NOTIF_ID_FINAL = 1002
        const val ACTION_CANCEL = "com.jetprint.app.action.CANCEL"
        private const val EXTRA_SPEC = "spec"

        fun start(context: Context, spec: JobSpec) {
            val intent = Intent(context, PrintService::class.java)
                .putExtra(EXTRA_SPEC, Gson().toJson(spec))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancel(context: Context) {
            context.startService(
                Intent(context, PrintService::class.java).setAction(ACTION_CANCEL)
            )
        }
    }
}
