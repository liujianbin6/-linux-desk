package com.linuxdesk.core;

import java.util.*;

/**
 * 稳定性加固纯逻辑（v2.5）：看门狗限频自愈、日志轮转、内存压力、
 * 分辨率与 llvmpipe 负载平衡、单实例锁判定、guest 已知警告分类、
 * 一键稳定性自检。全部 core 可测，app 层只做执行与落盘。
 */
public final class Stability {
    private Stability() {}

    // ---------- 看门狗：限频重启，连续失败停手报中文，稳定运行清零 ----------
    public enum Decision { RESTART, GIVE_UP }

    public static final class Watchdog {
        public static final int MAX_CONSECUTIVE = 5;
        public static final long STABLE_MS = 120_000L; // 稳定跑满 2 分钟视为健康
        private int totalRestarts;
        private int consecutiveFailures;
        private long lastFailureMs;
        private String lastReason = "";

        public int totalRestarts() { return totalRestarts; }
        public int consecutiveFailures() { return consecutiveFailures; }
        public long lastFailureMs() { return lastFailureMs; }
        public String lastReason() { return lastReason; }

        /** 退避：1s→2s→4s→8s→16s→30s 封顶。 */
        public static long backoffMs(int consecutive) {
            long d = 1000L << Math.min(Math.max(consecutive, 0), 5);
            return Math.min(d, 30_000L);
        }

        /**
         * 记录一次死亡并决定是否自愈重启。
         * ranMs 为本次存活时长：跑满 STABLE_MS 说明是偶发崩溃，连续计数清零后重新计；
         * 短命连续死 MAX_CONSECUTIVE 次判定死循环，停手（GIVE_UP）等用户手动重启/降档，
         * 不无限拉起烧电占进程名额。
         */
        public Decision onDeath(long nowMs, long ranMs, String reason) {
            if (ranMs >= STABLE_MS) consecutiveFailures = 0;
            consecutiveFailures++;
            lastFailureMs = nowMs;
            lastReason = reason == null ? "" : reason;
            if (consecutiveFailures > MAX_CONSECUTIVE) return Decision.GIVE_UP;
            totalRestarts++;
            return Decision.RESTART;
        }
        /** 下次重启前等待毫秒（按当前连续失败数退避）。 */
        public long restartDelayMs() { return backoffMs(consecutiveFailures - 1); }
        /** 用户手动重启/降档后清连续计数（总次数保留进诊断）。 */
        public void resetConsecutive() { consecutiveFailures = 0; }

        public String chineseLine(String name) {
            String s = "看门狗「" + name + "」：自愈重启 " + totalRestarts + " 次";
            if (consecutiveFailures > 0) s += "，连续失败 " + consecutiveFailures + " 次";
            if (!lastReason.isEmpty()) s += "，最近原因：" + lastReason;
            if (consecutiveFailures > MAX_CONSECUTIVE)
                s += "（已停手防死循环，点「重启桌面」可再试）";
            return s;
        }
        public String serialize() {
            return "total=" + totalRestarts + "\nconsecutive=" + consecutiveFailures
                + "\nlastMs=" + lastFailureMs + "\nlastReason="
                + lastReason.replace('\n', ' ') + "\n";
        }
        public static Watchdog parse(String text) {
            Watchdog w = new Watchdog();
            if (text == null) return w;
            for (String line : text.split("\n")) {
                int i = line.indexOf('=');
                if (i <= 0) continue;
                String k = line.substring(0, i).trim(), v = line.substring(i + 1).trim();
                try {
                    switch (k) {
                        case "total": w.totalRestarts = Integer.parseInt(v); break;
                        case "consecutive": w.consecutiveFailures = Integer.parseInt(v); break;
                        case "lastMs": w.lastFailureMs = Long.parseLong(v); break;
                        case "lastReason": w.lastReason = v; break;
                        default: break;
                    }
                } catch (NumberFormatException ignored) {}
            }
            return w;
        }
    }

    // ---------- 单实例锁判定（guest 桌面防双开叠加） ----------
    public enum LockDecision { ACQUIRE, ALREADY_RUNNING, STALE_TAKEOVER }
    /**
     * 锁文件里记 pid；pid 还活着=已有桌面在跑，不许再起；
     * pid 已死/无锁=残留锁，接管。flock 为主、此判定为无 flock 时的兜底与宿主侧判断。
     */
    public static LockDecision lockDecision(boolean lockExists, boolean ownerAlive) {
        if (!lockExists) return LockDecision.ACQUIRE;
        return ownerAlive ? LockDecision.ALREADY_RUNNING : LockDecision.STALE_TAKEOVER;
    }

    // ---------- 日志轮转：防爆存储 ----------
    public static final long MAX_LOG_BYTES = 2L * 1024 * 1024; // 单日志 2MB 轮转
    public static final int LOG_KEEP = 2; // 保留 .1/.2 两代
    public static boolean shouldRotate(long sizeBytes) { return sizeBytes > MAX_LOG_BYTES; }
    /** 取尾部 maxChars 字符（诊断/崩溃记录用，不整文件读进内存的纯逻辑版）。 */
    public static String tail(String text, int maxChars) {
        if (text == null) return "";
        if (text.length() <= maxChars) return text;
        return text.substring(text.length() - maxChars);
    }

    // ---------- 内存压力 ----------
    public enum Pressure { OK, WARN, CRITICAL }
    public static Pressure memoryPressure(long availKb, long totalKb, boolean systemLowMemory) {
        if (systemLowMemory) return Pressure.CRITICAL;
        if (availKb <= 0 || totalKb <= 0) return Pressure.OK; // 读不到不吓人
        double ratio = (double) availKb / (double) totalKb;
        if (ratio < 0.06 || availKb < 400L * 1024) return Pressure.CRITICAL;
        if (ratio < 0.12 || availKb < 800L * 1024) return Pressure.WARN;
        return Pressure.OK;
    }
    public static String memoryChinese(Pressure p, long availKb) {
        String avail = DownloadPlan.Progress.humanBytes(Math.max(0, availKb) * 1024);
        switch (p) {
            case CRITICAL:
                return "内存很紧张（可用 " + avail + "），桌面可能被系统杀掉："
                    + "关掉其他 app、浏览器少开标签，或到设置降桌面分辨率";
            case WARN:
                return "内存偏紧（可用 " + avail + "），桌面卡顿时关掉其他 app 或降分辨率";
            default:
                return "内存充足（可用 " + avail + "）";
        }
    }

    // ---------- 分辨率与 llvmpipe 负载平衡 ----------
    /** llvmpipe 软件渲染像素上限约 200 万（2640x1200 全分辨率 317 万像素软件渲染太重）。 */
    public static final long LLVPIPE_MAX_PIXELS = 2_100_000L;
    /**
     * 实际缩放档：用户手动档（50/75/100）说了算；自动档（0）按图形档平衡——
     * llvmpipe 高分屏自动降到像素上限内（2640x1200→75%），硬件档全分辨率。
     */
    public static int effectiveScalePercent(GraphicsTier.Tier tier, int settingScale,
                                            int screenW, int screenH) {
        if (settingScale >= 50) return Math.min(100, settingScale);
        if (tier != GraphicsTier.Tier.LLVPIPE) return 100;
        long pixels = (long) Math.max(1, screenW) * Math.max(1, screenH);
        if (pixels <= LLVPIPE_MAX_PIXELS) return 100;
        // 75% 像素数为 56%，2640x1200→1980x900=178 万，在上限内
        if (pixels * 56 / 100 <= LLVPIPE_MAX_PIXELS) return 75;
        return 50;
    }
    public static String scaleChinese(int settingScale, int effectiveScale,
                                      GraphicsTier.Tier tier) {
        if (settingScale >= 50) return "桌面分辨率 " + effectiveScale + "%（手动档）";
        return "桌面分辨率 " + effectiveScale + "%（自动平衡"
            + (tier == GraphicsTier.Tier.LLVPIPE && effectiveScale < 100
                ? "：软件渲染降像素保流畅，可在设置改全分辨率" : "") + "）";
    }
    /** lorie displayScale 换算：X 分辨率 = 视图尺寸 × 100/displayScale。 */
    public static int lorieDisplayScale(int effectiveScalePercent) {
        int s = Math.max(50, Math.min(100, effectiveScalePercent));
        return Math.round(10000f / s);
    }

    // ---------- guest 已知警告分类（清零/无害化后诊断区明示） ----------
    public static List<String> classifyGuestWarnings(String logTail) {
        List<String> out = new ArrayList<>();
        if (logTail == null) return out;
        if (logTail.contains(".ICE-unix"))
            out.add("/tmp/.ICE-unix 属主警告：已预建目录并设 1777 权限，proot 下属主只能是普通用户，此警告无害、桌面照常");
        if (logTail.contains("pm-is-supported"))
            out.add("pm-is-supported 缺失：已放桩脚本（报不支持休眠，proot 本就不能休眠），不再报错");
        if (logTail.contains("systemd") || logTail.contains("system bus")
                || logTail.contains("Failed to connect to bus"))
            out.add("systemd/dbus system bus 警告：已给假 system bus 承接连接，proot 无 systemd，此类警告无害");
        if (logTail.contains("failed to create drisw screen"))
            out.add("glx drisw 失败：llvmpipe 软件档已强制软件 GL 并关合成器，此行无害，不影响桌面");
        if (logTail.contains("Another desktop manager is already running"))
            out.add("双桌面管理器叠加：已加单实例锁+启动前杀净，不应再出现；若仍出现点「重启桌面」");
        return out;
    }

    // ---------- X server 卡死（stalled）分级自愈 ----------
    public enum Stall { OK, SOFT_RECOVER, HARD_RECONNECT }
    /** 心跳超时 3 秒软恢复（重送 Surface/唤醒回调，多为 llvmpipe 重帧/GC 假卡死，画面还在）；
     *  10 秒硬重连（断开视图连接重新 knock）。未连接不判卡死。 */
    public static final long STALL_SOFT_MS = 3_000L, STALL_HARD_MS = 10_000L;
    public static Stall stallDecision(boolean connected, long heartbeatAgeMs) {
        if (!connected || heartbeatAgeMs < STALL_SOFT_MS) return Stall.OK;
        return heartbeatAgeMs < STALL_HARD_MS ? Stall.SOFT_RECOVER : Stall.HARD_RECONNECT;
    }
    public static String stallChinese(Stall stall) {
        switch (stall) {
            case SOFT_RECOVER: return "桌面画面暂时卡住，正在自动恢复…";
            case HARD_RECONNECT: return "桌面画面卡住较久，正在自动重连…（不行点右上角退出全屏再进）";
            default: return "";
        }
    }

    // ---------- MagicOS 保活引导（复查口径） ----------
    public static String magicOsGuide() {
        return "荣耀 MagicOS 防杀设置（桌面被杀时按这个查）：\n"
            + "1. 设置→应用→Linux桌面→电池→设为「不限制」；\n"
            + "2. 设置→应用→应用启动管理→Linux桌面→关自动管理，打开「允许自启动/关联启动/后台活动」；\n"
            + "3. 最近任务里长按 Linux桌面卡片→锁定（防一键清理杀掉）；\n"
            + "4. 桌面运行时通知栏有「Linux桌面运行中」前台通知，别划掉它。";
    }

    // ---------- 一键稳定性自检 ----------
    public static final class Inputs {
        public boolean xSocketReady, guestAlive, viewConnected, audioRunning;
        public boolean audioEnabled = true, batteryWhitelisted;
        public long xHeartbeatAgeSec = -1; // -1 未知
        public int guestProcessCount, audioRestarts, crashRecordCount;
        public long memAvailKb, memTotalKb, freeBytes, guestLogBytes;
        public boolean systemLowMemory;
        public String guestWatchdogLine = "", xWatchdogLine = "";
    }

    public static List<Doctor.Check> stabilityChecks(Inputs in) {
        List<Doctor.Check> out = new ArrayList<>();
        out.add(new Doctor.Check("X server",
            in.xSocketReady ? Doctor.Level.OK : Doctor.Level.FAIL,
            in.xSocketReady ? "socket 已就绪"
                + (in.xHeartbeatAgeSec >= 0 ? "，心跳 " + in.xHeartbeatAgeSec + " 秒前" : "")
                : "socket 未就绪（看门狗会自动拉起重连）",
            "等十几秒看是否自愈；仍不行点「重启桌面」，再不行复制诊断发回"));
        out.add(new Doctor.Check("guest 桌面进程（XFCE）",
            in.guestAlive ? Doctor.Level.OK : Doctor.Level.WARN,
            in.guestAlive ? "运行中（相关进程 " + in.guestProcessCount + " 个，单实例锁防双开）"
                : "未运行（进桌面页会自动启动，退出会被看门狗拉起）",
            "进桌面页等画面；连续起不来诊断区会报中文原因"));
        out.add(new Doctor.Check("桌面视图连接",
            in.viewConnected ? Doctor.Level.OK : Doctor.Level.WARN,
            in.viewConnected ? "已连接" : "未连接（断开自动重绑，横竖屏旋转不丢连接）",
            "在桌面页等自动重连；超 30 秒看桌面诊断区原因推断"));
        out.add(new Doctor.Check("音频服务",
            !in.audioEnabled ? Doctor.Level.OK
                : in.audioRunning ? Doctor.Level.OK : Doctor.Level.WARN,
            !in.audioEnabled ? "已关闭（设置里可开）"
                : (in.audioRunning ? "运行中" : "未运行/重启中")
                    + "，累计自愈重启 " + in.audioRestarts + " 次",
            "音频异常会自动退避重启，连续失败会冷却后重试，不拖桌面"));
        Pressure p = memoryPressure(in.memAvailKb, in.memTotalKb, in.systemLowMemory);
        out.add(new Doctor.Check("内存",
            p == Pressure.OK ? Doctor.Level.OK
                : p == Pressure.WARN ? Doctor.Level.WARN : Doctor.Level.FAIL,
            memoryChinese(p, in.memAvailKb),
            "关其他 app、浏览器少开标签，或设置里降桌面分辨率"));
        out.add(new Doctor.Check("可用存储",
            in.freeBytes >= 2L << 30 ? Doctor.Level.OK : Doctor.Level.WARN,
            DownloadPlan.Progress.humanBytes(Math.max(0, in.freeBytes)),
            "建议至少留 2GB，日志已自动轮转不会爆存储"));
        out.add(new Doctor.Check("guest 桌面日志",
            shouldRotate(in.guestLogBytes) ? Doctor.Level.WARN : Doctor.Level.OK,
            DownloadPlan.Progress.humanBytes(Math.max(0, in.guestLogBytes))
                + "（超 2MB 自动轮转，保留两代）",
            "下次启动桌面时自动轮转，无需手动清"));
        out.add(new Doctor.Check("崩溃记录",
            in.crashRecordCount > 0 ? Doctor.Level.WARN : Doctor.Level.OK,
            in.crashRecordCount > 0
                ? "有 " + in.crashRecordCount + " 条崩溃/死亡记录（主页/诊断页可一键复制）"
                : "暂无崩溃记录",
            "复制崩溃记录发给维护者定位"));
        out.add(new Doctor.Check("电池白名单（防 MagicOS 杀进程）",
            in.batteryWhitelisted ? Doctor.Level.OK : Doctor.Level.WARN,
            in.batteryWhitelisted ? "已设为不限制" : "未设置，桌面可能被系统杀掉",
            magicOsGuide()));
        return out;
    }

    public static String stabilityReport(Inputs in) {
        List<Doctor.Check> checks = stabilityChecks(in);
        StringBuilder sb = new StringBuilder("稳定性自检\n");
        int ok = 0, warn = 0, fail = 0;
        for (Doctor.Check c : checks) {
            sb.append(c.line()).append('\n');
            if (c.level == Doctor.Level.OK) ok++;
            else if (c.level == Doctor.Level.WARN) warn++;
            else fail++;
        }
        if (!in.guestWatchdogLine.isEmpty()) sb.append(in.guestWatchdogLine).append('\n');
        if (!in.xWatchdogLine.isEmpty()) sb.append(in.xWatchdogLine).append('\n');
        sb.append("结论：").append(fail > 0 ? "有 " + fail + " 项异常，看门狗自愈中或按上面办法处理"
            : warn > 0 ? "基本稳定，" + warn + " 项提醒（多为未进桌面/未授权）"
            : "全部正常，桌面长稳运行中");
        return sb.toString();
    }
}
