package com.linuxdesk.core;

import java.util.*;

/**
 * 音频宿主进程自愈（借 Andronix 音频自愈思路）：PulseAudio 宿主进程拉起、
 * 退避重启（1s→2s→…→60s 封顶，稳定运行 60s 后退避清零）、模块安全化参数。
 * guest 零配置：PULSE_SERVER=127.0.0.1:4713 已由 proot 环境注入。
 */
public final class AudioSupervisor {
    public static final int PULSE_PORT = 4713;
    private int failures = 0;
    private int totalRestarts = 0;
    private long startedAt = 0;
    private long giveUpAtMs = 0;
    /** 连续失败停手后的冷却：冷却满自动清零重试（自愈，不永久无声，v2.5）。 */
    public static final long COOLDOWN_MS = 5 * 60_000L;

    public void onStarted(long nowMs) { startedAt = nowMs; }
    /** 进程退出后下次重启等待毫秒；稳定运行满 60s 视为健康，退避清零。 */
    public long onExited(long nowMs) {
        if (startedAt > 0 && nowMs - startedAt >= 60_000) failures = 0;
        long delay = backoffMs(failures);
        failures++;
        totalRestarts++;
        if (giveUp()) giveUpAtMs = nowMs;
        return delay;
    }
    public int totalRestarts() { return totalRestarts; }
    /** 重启计数异常（连续失败>=3）判定：宿主据此落崩溃记录+诊断明示。 */
    public boolean restartAnomaly() { return failures >= 3; }
    /** 停手冷却是否已满：满则清零允许再试（音频自愈闭环）。 */
    public boolean cooldownExpired(long nowMs) {
        return giveUp() && giveUpAtMs > 0 && nowMs - giveUpAtMs >= COOLDOWN_MS;
    }
    public void resetAfterCooldown() { failures = 0; giveUpAtMs = 0; }
    public static long backoffMs(int failureCount) {
        long d = 1000L << Math.min(failureCount, 6);
        return Math.min(d, 60_000L);
    }
    public int failures() { return failures; }
    /** 连续失败太多（>=8）判定音频组件缺失/损坏，提示用户而不是无限重启。 */
    public boolean giveUp() { return failures >= 8; }
    public String statusChinese(boolean running) {
        if (running) return "音频服务运行中（桌面和终端里直接出声）";
        if (giveUp()) return "音频服务多次启动失败，冷却 5 分钟后自动再试；其余功能不受影响";
        return "音频服务重启中（连续第 " + failures + " 次，累计自愈 " + totalRestarts + " 次）";
    }

    /** PulseAudio 启动参数（宿主进程，自有配置：dl-search-path 指向农场 modules）。 */
    public static List<String> pulseArgs(String pulseBinary, String modulesDir, String defaultPa) {
        List<String> a = new ArrayList<>();
        a.add(pulseBinary);
        a.add("--daemonize=no");
        a.add("--exit-idle-time=-1");
        a.add("--disallow-exit=yes");
        a.add("--dl-search-path=" + modulesDir);
        a.add("-F"); a.add(defaultPa);
        a.add("--log-target=stderr");
        return a;
    }
    /** 自有 default.pa（AAudio sink + TCP 仅本机 + always-sink）。 */
    public static String defaultPa() {
        return "# Linux桌面 PulseAudio 配置（app 生成）\n"
            + "load-module module-aaudio-sink\n"
            + "load-module module-native-protocol-tcp auth-ip-acl=127.0.0.1 auth-anonymous=1 port=" + PULSE_PORT + "\n"
            + "load-module module-always-sink\n"
            + "load-module module-suspend-on-idle\n"
            + "set-default-sink aaudio\n";
    }
    public static Map<String, String> pulseEnv(String runtimeDir, String homeDir) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("HOME", homeDir);
        m.put("XDG_RUNTIME_DIR", runtimeDir);
        m.put("PULSE_RUNTIME_PATH", runtimeDir + "/pulse");
        m.put("TMPDIR", runtimeDir);
        return m;
    }

    /** 麦克风 socket 桥协议框架：48kHz/16bit/单声道 PCM，帧头魔数+长度。 */
    public static final class MicBridge {
        public static final int SAMPLE_RATE = 48000, CHANNELS = 1, BITS = 16;
        public static final byte[] MAGIC = {'L', 'D', 'M', 'C'};
        public static byte[] frameHeader(int pcmBytes) {
            byte[] h = new byte[8];
            System.arraycopy(MAGIC, 0, h, 0, 4);
            h[4] = (byte) (pcmBytes >>> 24); h[5] = (byte) (pcmBytes >>> 16);
            h[6] = (byte) (pcmBytes >>> 8); h[7] = (byte) pcmBytes;
            return h;
        }
        /** 解析帧头，返回 PCM 字节数；魔数不对返回 -1。 */
        public static int parseFrameHeader(byte[] h) {
            if (h == null || h.length < 8) return -1;
            for (int i = 0; i < 4; i++) if (h[i] != MAGIC[i]) return -1;
            int len = ((h[4] & 0xFF) << 24) | ((h[5] & 0xFF) << 16) | ((h[6] & 0xFF) << 8) | (h[7] & 0xFF);
            return len < 0 || len > (1 << 20) ? -1 : len;
        }
        public static String guestNote() {
            return "麦克风桥：宿主 AudioRecord 采集 PCM 经 Unix socket 送入 guest，"
                 + "guest 侧需 pipewire/pulse 的 socket source 接入（框架已备，guest 侧模块待原生组件一路确认）。";
        }
    }
}
