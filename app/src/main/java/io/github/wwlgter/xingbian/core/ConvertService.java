package io.github.wwlgter.xingbian.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import io.github.wwlgter.xingbian.MainActivity;

/**
 * 转换期间的前台服务。
 *
 * <p>没有它会怎样：视频转码要几分钟到几十分钟，用户切到微信、或者系统内存紧张，
 * 进程被杀，转了一半的文件直接报废，而且没有任何提示。这是「任意大小文件」的硬前提。
 *
 * <p>用 Java 写而不是 Kotlin：{@link Queue} 是 Java，Java 先于 Kotlin 编译，
 * Java 里引用同模块的 Kotlin 类会报 cannot find symbol。
 */
public class ConvertService extends Service implements Queue.Listener {

    private static final String CHANNEL = "convert";
    private static final int NOTIFY_ID = 1001;

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, ConvertService.class);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, ConvertService.class));
    }

    private Queue queue;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        createChannel();
        // 必须在 5 秒内进入前台，否则系统会抛 ANR
        startForegroundCompat(buildNotification(null));
        queue = Queue.get(this);
        queue.addListener(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (queue != null) queue.removeListener(this);
        queue = null;
        super.onDestroy();
    }

    @Override public void onTaskChanged(Task t) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFY_ID, buildNotification(t));
    }

    @Override public void onQueueIdle(int ok, int fail, int skipped) {
        stopForegroundCompat();
        stopSelf();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "转换进度", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification(Task t) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(open)
                .setOngoing(t != null)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW);

        if (t == null) {
            b.setContentTitle("形变").setContentText("准备中");
        } else {
            b.setContentTitle(t.item.name)
                    .setContentText(t.percent + "% · " + t.presetName)
                    .setProgress(100, Math.max(0, Math.min(100, t.percent)), false);
        }
        return b.build();
    }

    private void startForegroundCompat(Notification n) {
        if (Build.VERSION.SDK_INT >= 29) {
            // Android 14 起必须声明类型，且要和 manifest 里的一致
            startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFY_ID, n);
        }
    }

    private void stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
        else stopForeground(true);
    }
}
