package com.linuxdesk;

import android.app.*;
import android.content.Intent;
import android.os.*;

/** 前台服务 + 唤醒锁保活（终端/桌面运行期间）。注：防不了 phantom killer，靠引导解除。 */
public final class KeepAliveService extends Service {
    public static final String CHANNEL = "linuxdesk_keepalive";
    private PowerManager.WakeLock wakeLock;

    @Override public void onCreate() {
        super.onCreate();
        try { CrashGuard.install(this); } catch (Throwable ignored) {}
        try { startForegroundSafely(); }
        catch (Throwable t) {
            CrashGuard.record(this, "保活前台服务", Thread.currentThread(), t);
            stopSelf();
        }
    }

    private void startForegroundSafely() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Linux桌面运行中",
                NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("终端/桌面运行期间保持后台不被杀");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
            .setContentTitle("Linux桌面运行中")
            .setContentText("终端/桌面在后台运行，点这里回来")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();
        // Android 14+ 前台服务必须带类型：manifest 已声明 specialUse，运行时同步传类型
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, 0);
        } else {
            startForeground(1, n);
        }
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "linuxdesk:keepalive");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        }
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }
    @Override public void onDestroy() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
