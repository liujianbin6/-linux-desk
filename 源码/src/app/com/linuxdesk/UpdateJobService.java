package com.linuxdesk;

import android.app.*;
import android.app.job.*;
import android.content.*;
import com.linuxdesk.core.*;

/** 定时更新检查（JobScheduler）：按设置间隔查 Debian 13 镜像索引日期，有更新发通知。 */
public final class UpdateJobService extends JobService {
    private static final int JOB_ID = 4201;
    public static final String CHANNEL = "linuxdesk_update";

    public static void schedule(Context ctx, String interval) {
        try {
            scheduleInternal(ctx, interval);
        } catch (Throwable t) {
            CrashGuard.record(ctx, "定时更新调度", Thread.currentThread(), t);
        }
    }

    private static void scheduleInternal(Context ctx, String interval) {
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        if (js == null) return;
        long period = UpdatePolicy.periodMs(interval);
        if (period < 0) { js.cancel(JOB_ID); return; }
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, UpdateJobService.class))
            .setPeriodic(period)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .build();
        js.schedule(job);
    }

    @Override public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            try { check(); } catch (Throwable t) {
                CrashGuard.record(UpdateJobService.this, "定时更新检查", Thread.currentThread(), t);
            }
            jobFinished(params, false);
        }, "update-check").start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { return true; }

    private void check() throws Exception {
        AppEnv env = new AppEnv(this);
        if (!UpdatePolicy.due(env.settings.updateInterval, env.settings.lastUpdateCheck,
                System.currentTimeMillis())) return;
        java.util.List<String> urls = new java.util.ArrayList<>();
        for (DebianMirror.Line line : DebianMirror.LINES) urls.add(line.inReleaseUrl("trixie"));
        String text = Downloader.fetchText(urls, 10000);
        String date = DebianIndex.parseInReleaseDate(text);
        String known = env.settings.mirrorReleaseDate;
        env.settings.lastUpdateCheck = System.currentTimeMillis();
        if (!date.isEmpty()) env.settings.mirrorReleaseDate = date;
        env.saveSettings();
        if (!date.isEmpty() && !known.isEmpty() && !date.equals(known)) notifyUpdate(date);
    }
    static String currentVersion(AppEnv env) {
        try {
            java.io.File cfg = ContainerOps.configFile(env.baseDir(), env.container());
            if (cfg.isFile())
                return ContainerConfig.parse(new String(
                    java.nio.file.Files.readAllBytes(cfg.toPath()), "UTF-8")).version;
        } catch (Exception ignored) {}
        return "1.0.0";
    }
    private void notifyUpdate(String date) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "系统更新",
                NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
            .setContentTitle("Debian 13 有软件更新")
            .setContentText("镜像索引已更新（" + date + "），打开终端点「更新系统」升级")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build();
        nm.notify(2, n);
    }
}
