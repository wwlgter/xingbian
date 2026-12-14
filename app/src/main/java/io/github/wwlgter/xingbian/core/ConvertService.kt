package io.github.wwlgter.xingbian.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.github.wwlgter.xingbian.MainActivity

/**
 * 转换期间的前台服务。
 *
 * 没有它会怎样：视频转码要几分钟到几十分钟，用户切到微信、或者系统内存紧张，
 * 进程被杀，转了一半的文件直接报废，而且没有任何提示。这是「任意大小文件」的硬前提。
 *
 * 有了它，通知栏会一直显示进度，进程优先级提高，用户也能一眼看到还在跑。
 */
class ConvertService : Service(), Queue.Listener {

    companion object {
        private const val CHANNEL = "convert"
        private const val NOTIFY_ID = 1001

        fun start(ctx: Context) {
            val i = Intent(ctx, ConvertService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ConvertService::class.java))
        }
    }

    private var queue: Queue? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        // 必须在 5 秒内进入前台，否则系统会抛 ANR
        startForegroundCompat(buildNotification(null))
        queue = Queue.get(this).also { it.addListener(this) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onDestroy() {
        queue?.removeListener(this)
        queue = null
        super.onDestroy()
    }

    override fun onTaskChanged(t: Task) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFY_ID, buildNotification(t))
    }

    override fun onQueueIdle(ok: Int, fail: Int, skipped: Int) {
        stopForegroundCompat()
        stopSelf()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val ch = NotificationChannel(CHANNEL, "转换进度", NotificationManager.IMPORTANCE_LOW)
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(t: Task?): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(open)
            .setOngoing(t != null)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (t == null) {
            builder.setContentTitle("形变").setContentText("准备中")
        } else {
            builder.setContentTitle(t.item.name)
                .setContentText("${t.percent}% · ${t.presetName}")
                .setProgress(100, t.percent.coerceIn(0, 100), false)
        }
        return builder.build()
    }

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            // Android 14 起必须声明类型，且要和 manifest 里的一致
            startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFY_ID, n)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
    }
}
