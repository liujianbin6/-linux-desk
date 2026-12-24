package com.linuxdesk;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Environment;
import android.os.Process;
import com.linuxdesk.core.CrashLog;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 启动防御：最早安装未捕获异常处理器；崩溃先落盘 crash.log，再拉中文错误页。
 * 日志写三处（能写则写）：应用外部目录、内部目录、下载/Linux桌面/crash.log。
 * v2.5 崩溃必留痕：未捕获异常、native 信号/进程死亡（ApplicationExitInfo 历史
 * 退出原因 + binder 死亡检测）、:xserver 死亡、guest 桌面退出、音频异常，
 * 全部落中文记录进 crash-history.log（保留最近 10 条），主页/诊断页一键复制。
 * native 信号无法在 Java 层装信号处理器，靠进程死亡检测+历史退出原因留痕。
 */
public final class CrashGuard {
    private CrashGuard() {}

    public static final String EXTRA_CRASH_TEXT = "linuxdesk_crash_text";
    public static final String EXTRA_CRASH_STAGE = "linuxdesk_crash_stage";
    private static volatile boolean installed = false;
    private static volatile Context appContext;

    public static synchronized void install(Context context) {
        if (context == null) return;
        appContext = context.getApplicationContext() != null
            ? context.getApplicationContext() : context;
        if (installed) return;
        installed = true;
        final Thread.UncaughtExceptionHandler previous =
            Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            String text = "";
            try {
                text = record(appContext, "未捕获异常", thread, error);
            } catch (Throwable ignored) {
                // 落盘失败也不能挡住错误页
                try {
                    text = CrashLog.format("未捕获异常", processName(appContext),
                        versionName(appContext), versionCode(appContext),
                        Build.VERSION.SDK_INT, Build.MODEL, thread, error,
                        System.currentTimeMillis());
                } catch (Throwable ignored2) {}
            }
            boolean launched = false;
            try {
                launched = launchErrorPage(appContext, text, "未捕获异常");
            } catch (Throwable ignored) {}
            if (!launched && previous != null) {
                previous.uncaughtException(thread, error);
                return;
            }
            // 错误页在 :crash 独立进程；本进程干净退出，避免系统弹英文崩溃框后跳回桌面无痕迹
            Process.killProcess(Process.myPid());
            System.exit(10);
        });
    }

    /** 记录一次已捕获异常，返回完整日志文本。任何一步失败都不抛。 */
    public static String record(Context context, String stage, Thread thread, Throwable error) {
        Context ctx = context == null ? appContext : context;
        String text = CrashLog.format(stage, processName(ctx), versionName(ctx),
            versionCode(ctx), Build.VERSION.SDK_INT, Build.MODEL, thread, error,
            System.currentTimeMillis());
        if (ctx != null) {
            for (File f : logFiles(ctx)) writeQuietly(f, text);
            appendHistoryQuietly(ctx, text);
        }
        return text;
    }

    /**
     * 记录一次非异常型死亡/异常事件（进程死亡、guest 退出、音频重启异常）：
     * 中文记录落 crash.log + 历史，返回完整文本。任何一步失败都不抛。
     */
    public static String recordEvent(Context context, String stage, String reason, String logTail) {
        Context ctx = context == null ? appContext : context;
        String text = CrashLog.formatEvent(stage, processName(ctx), versionName(ctx),
            versionCode(ctx), Build.VERSION.SDK_INT, Build.MODEL, reason, logTail,
            System.currentTimeMillis());
        if (ctx != null) {
            for (File f : logFiles(ctx)) writeQuietly(f, text);
            appendHistoryQuietly(ctx, text);
        }
        return text;
    }

    private static synchronized void appendHistoryQuietly(Context ctx, String record) {
        try {
            File f = new File(ctx.getFilesDir(), CrashLog.HISTORY_FILE_NAME);
            String existing = "";
            if (f.isFile() && f.length() > 0 && f.length() < 1024 * 1024)
                existing = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    StandardCharsets.UTF_8);
            writeQuietly(f, CrashLog.appendHistory(existing, record));
            try {
                File ext = ctx.getExternalFilesDir(null);
                if (ext != null) writeQuietly(new File(ext, CrashLog.HISTORY_FILE_NAME),
                    CrashLog.appendHistory(existing, record));
            } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
    }

    /** 崩溃历史全文（最近 10 条），主页/诊断页一键复制用。 */
    public static String readHistory(Context ctx) {
        if (ctx == null) return "";
        try {
            File f = new File(ctx.getFilesDir(), CrashLog.HISTORY_FILE_NAME);
            if (f.isFile() && f.length() > 0)
                return new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    StandardCharsets.UTF_8);
        } catch (Throwable ignored) {}
        return readLatest(ctx);
    }
    public static int historyCount(Context ctx) {
        return CrashLog.historyCount(readHistory(ctx));
    }

    /**
     * 回收上次进程退出原因（API 30+ ApplicationExitInfo）：native 崩溃/信号杀/
     * 低内存/ANR 这类 Java 处理器抓不到的死亡，下次启动主进程时补记中文记录。
     * 按时间戳去重，只记异常退出；自行退出（重启桌面/关错误页）不记。
     */
    public static void checkPreviousExits(Context context) {
        try {
            if (context == null || Build.VERSION.SDK_INT < 30) return;
            Context ctx = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
            if (!ctx.getPackageName().equals(processName(ctx))) return; // 只主进程回收，防多进程重复
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return;
            SharedPreferences prefs = ctx.getSharedPreferences("crash_guard", Context.MODE_PRIVATE);
            long seen = prefs.getLong("last_exit_ts", 0);
            long newest = seen;
            java.util.List<android.app.ApplicationExitInfo> exits =
                am.getHistoricalProcessExitReasons(ctx.getPackageName(), 0, 8);
            if (exits == null) return;
            for (android.app.ApplicationExitInfo e : exits) {
                long ts = e.getTimestamp();
                if (ts <= seen) continue;
                if (ts > newest) newest = ts;
                if (!CrashLog.isAbnormalExit(e.getReason())) continue;
                String desc = e.getDescription();
                recordEvent(ctx, "上次进程退出回收（" + e.getProcessName() + "）",
                    CrashLog.exitReasonChinese(e.getReason())
                        + "，状态码 " + e.getStatus()
                        + (desc == null || desc.isEmpty() ? "" : "，系统说明：" + desc)
                        + "，退出时间 " + new java.util.Date(ts),
                    "");
            }
            if (newest > seen) prefs.edit().putLong("last_exit_ts", newest).apply();
        } catch (Throwable ignored) {}
    }

    public static List<File> logFiles(Context ctx) {
        List<File> out = new ArrayList<>();
        try {
            File ext = ctx.getExternalFilesDir(null);
            if (ext != null) out.add(new File(ext, CrashLog.FILE_NAME));
        } catch (Throwable ignored) {}
        try {
            out.add(new File(ctx.getFilesDir(), CrashLog.FILE_NAME));
        } catch (Throwable ignored) {}
        try {
            File downloads = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
            if (downloads != null)
                out.add(new File(new File(downloads, CrashLog.DOWNLOAD_DIR_NAME),
                    CrashLog.FILE_NAME));
        } catch (Throwable ignored) {}
        return out;
    }

    public static String readLatest(Context ctx) {
        if (ctx == null) return "";
        for (File f : logFiles(ctx)) {
            try {
                if (f.isFile() && f.length() > 0) {
                    int cap = 256 * 1024;
                    byte[] data = new byte[(int) Math.min(cap, f.length())];
                    int n;
                    try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                        n = in.read(data);
                    }
                    return CrashLog.truncate(new String(data, 0, Math.max(0, n),
                        StandardCharsets.UTF_8));
                }
            } catch (Throwable ignored) {}
        }
        return "";
    }

    private static boolean launchErrorPage(Context ctx, String text, String stage) {
        if (ctx == null) return false;
        long now = System.currentTimeMillis();
        long last = 0;
        SharedPreferences prefs = null;
        try {
            prefs = ctx.getSharedPreferences("crash_guard", Context.MODE_PRIVATE);
            last = prefs.getLong("last_error_page_ms", 0);
        } catch (Throwable ignored) {}
        if (!CrashLog.shouldLaunchErrorPage(processName(ctx), last, now)) return false;
        Intent intent = new Intent(ctx, CrashActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
            | Intent.FLAG_ACTIVITY_CLEAR_TASK
            | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        intent.putExtra(EXTRA_CRASH_TEXT, CrashLog.truncate(text));
        intent.putExtra(EXTRA_CRASH_STAGE, stage);
        ctx.startActivity(intent);
        try {
            if (prefs != null) prefs.edit().putLong("last_error_page_ms", now).apply();
        } catch (Throwable ignored) {}
        return true;
    }

    private static void writeQuietly(File file, String text) {
        try {
            File parent = file.getParentFile();
            if (parent != null) parent.mkdirs();
            try (FileOutputStream out = new FileOutputStream(file, false)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (Throwable ignored) {}
    }

    public static String processName(Context ctx) {
        try {
            int pid = Process.myPid();
            if (ctx != null) {
                ActivityManager am = (ActivityManager) ctx.getSystemService(
                    Context.ACTIVITY_SERVICE);
                if (am != null) {
                    List<ActivityManager.RunningAppProcessInfo> procs =
                        am.getRunningAppProcesses();
                    if (procs != null) {
                        for (ActivityManager.RunningAppProcessInfo p : procs)
                            if (p.pid == pid) return p.processName;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return ctx == null ? "未知" : ctx.getPackageName();
    }

    private static String versionName(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return info.versionName;
        } catch (Throwable ignored) {
            return "1.3";
        }
    }

    private static int versionCode(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return (int) info.getLongVersionCode();
        } catch (Throwable ignored) {
            return 3;
        }
    }
}
