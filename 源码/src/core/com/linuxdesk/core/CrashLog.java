package com.linuxdesk.core;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 崩溃日志纯逻辑：格式化、截断、是否允许拉起错误页（防崩溃循环）。core 可测。 */
public final class CrashLog {
    private CrashLog() {}

    public static final String FILE_NAME = "crash.log";
    public static final String DOWNLOAD_DIR_NAME = "Linux桌面";
    public static final int MAX_CHARS = 120_000;
    public static final long RELAUNCH_GUARD_MS = 15_000L;

    public static String format(String stage, String processName, String versionName,
                                int versionCode, int sdkInt, String model,
                                Thread thread, Throwable error, long nowMs) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        pw.println("Linux桌面崩溃日志");
        pw.println("时间：" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(nowMs)));
        pw.println("版本：" + safe(versionName) + " (" + versionCode + ")");
        pw.println("阶段：" + safe(stage));
        pw.println("进程：" + safe(processName));
        pw.println("线程：" + (thread == null ? "未知" : thread.getName()));
        pw.println("Android SDK：" + sdkInt);
        pw.println("设备：" + safe(model));
        pw.println();
        if (error == null) {
            pw.println("未知错误（无异常对象）");
        } else {
            error.printStackTrace(pw);
        }
        pw.flush();
        return truncate(sw.toString());
    }

    public static String truncate(String text) {
        if (text == null) return "";
        if (text.length() <= MAX_CHARS) return text;
        return text.substring(0, MAX_CHARS) + "\n…（日志过长，已截断）\n";
    }

    /**
     * 是否允许崩溃后拉起中文错误页：
     * 错误页自身进程（:crash）绝不再拉；短时间内重复崩溃只拉一次，防循环闪退。
     */
    public static boolean shouldLaunchErrorPage(String processName, long lastLaunchMs, long nowMs) {
        if (processName != null && processName.endsWith(":crash")) return false;
        if (lastLaunchMs > 0 && nowMs >= lastLaunchMs && nowMs - lastLaunchMs < RELAUNCH_GUARD_MS)
            return false;
        return true;
    }

    public static String chineseSummary(Throwable error) {
        if (error == null) return "未知错误";
        String msg = error.getMessage();
        String name = error.getClass().getSimpleName();
        if (error instanceof UnsatisfiedLinkError)
            return "原生组件加载失败（" + name + "）" + (msg == null ? "" : "：" + msg);
        if (error instanceof NoClassDefFoundError || error instanceof ClassNotFoundException)
            return "组件类缺失（" + name + "）" + (msg == null ? "" : "：" + msg);
        return name + (msg == null || msg.isEmpty() ? "" : "：" + msg);
    }

    // ---- v2.5 崩溃必留痕：进程死亡/信号/guest 退出统一中文记录 + 历史保留 ----

    public static final String HISTORY_FILE_NAME = "crash-history.log";
    public static final String RECORD_SEPARATOR = "\n==== 记录分隔 ====\n";
    public static final int MAX_HISTORY_RECORDS = 10;

    /**
     * 非异常型死亡记录（native 信号、:xserver 进程死亡、guest 桌面退出、音频异常）：
     * 时间/阶段/进程/原因/日志尾部齐全，落盘后主页与诊断页可一键复制。
     */
    public static String formatEvent(String stage, String processName, String versionName,
                                     int versionCode, int sdkInt, String model,
                                     String reason, String logTail, long nowMs) {
        StringBuilder sb = new StringBuilder();
        sb.append("Linux桌面崩溃/死亡记录\n");
        sb.append("时间：").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .format(new Date(nowMs))).append('\n');
        sb.append("版本：").append(safe(versionName)).append(" (").append(versionCode).append(")\n");
        sb.append("阶段：").append(safe(stage)).append('\n');
        sb.append("进程：").append(safe(processName)).append('\n');
        sb.append("原因：").append(safe(reason)).append('\n');
        sb.append("Android SDK：").append(sdkInt).append('\n');
        sb.append("设备：").append(safe(model)).append('\n');
        if (logTail != null && !logTail.trim().isEmpty())
            sb.append("日志尾部：\n").append(Stability.tail(logTail.trim(), 4000)).append('\n');
        return truncate(sb.toString());
    }

    /** 历史文件追加一条并只保留最近 MAX_HISTORY_RECORDS 条（防爆存储）。 */
    public static String appendHistory(String existing, String record) {
        String all = (existing == null || existing.trim().isEmpty())
            ? record : existing + RECORD_SEPARATOR + record;
        String[] parts = all.split(java.util.regex.Pattern.quote(RECORD_SEPARATOR));
        if (parts.length <= MAX_HISTORY_RECORDS) return all;
        StringBuilder sb = new StringBuilder();
        for (int i = parts.length - MAX_HISTORY_RECORDS; i < parts.length; i++) {
            if (sb.length() > 0) sb.append(RECORD_SEPARATOR);
            sb.append(parts[i]);
        }
        return sb.toString();
    }
    public static int historyCount(String history) {
        if (history == null || history.trim().isEmpty()) return 0;
        return history.split(java.util.regex.Pattern.quote(RECORD_SEPARATOR)).length;
    }

    /**
     * ApplicationExitInfo 退出原因码中文（API 30+ 历史退出记录，native 崩溃靠它留痕）。
     * 码值与 android.app.ApplicationExitInfo 常量一致，core 不依赖 Android 类。
     */
    public static String exitReasonChinese(int reason) {
        switch (reason) {
            case 1: return "进程自行退出";
            case 2: return "被信号杀死（native 崩溃或系统杀进程）";
            case 3: return "内存不足被系统杀掉（低内存）";
            case 4: return "Java 未捕获异常崩溃";
            case 5: return "native 代码崩溃（信号，如 SIGSEGV/SIGABRT）";
            case 6: return "无响应（ANR）被系统杀掉";
            case 7: return "初始化失败";
            case 8: return "权限变更被杀";
            case 9: return "资源占用过高被系统杀掉";
            case 10: return "用户请求停止";
            case 11: return "用户强行停止";
            case 12: return "依赖进程死亡连带退出";
            case 13: return "其他原因退出";
            default: return "未知原因退出（码 " + reason + "）";
        }
    }
    /** 是否值得记崩溃记录：自行退出/用户停止不记（重启桌面、关错误页都会产生）。 */
    public static boolean isAbnormalExit(int reason) {
        return reason == 2 || reason == 3 || reason == 4 || reason == 5 || reason == 6
            || reason == 7 || reason == 9 || reason == 12;
    }
    /** 子进程退出码中文：128+信号 为被信号杀死。 */
    public static String exitCodeChinese(int exitCode) {
        if (exitCode == 0) return "正常退出（码 0）";
        if (exitCode > 128 && exitCode < 160) {
            int sig = exitCode - 128;
            String name;
            switch (sig) {
                case 6: name = "SIGABRT"; break;
                case 9: name = "SIGKILL（多为系统杀进程/内存不足）"; break;
                case 11: name = "SIGSEGV（native 段错误）"; break;
                case 15: name = "SIGTERM"; break;
                default: name = "信号 " + sig; break;
            }
            return "被" + name + "杀死（退出码 " + exitCode + "）";
        }
        return "异常退出（码 " + exitCode + "）";
    }

    private static String safe(String s) {
        return s == null || s.isEmpty() ? "未知" : s;
    }
}
