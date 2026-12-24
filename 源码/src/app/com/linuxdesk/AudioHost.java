package com.linuxdesk;

import android.content.Context;
import android.media.*;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import com.linuxdesk.core.AudioSupervisor;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 音频宿主：PulseAudio 进程拉起与退避自愈；麦克风 socket 桥（AudioRecord -> Unix socket PCM）。
 * guest 零配置（PULSE_SERVER 已注入）。组件未就位时如实报状态，不假装出声。
 */
public final class AudioHost {
    private final AppEnv env;
    private final AudioSupervisor supervisor = new AudioSupervisor();
    private Process pulse;
    private final AtomicBoolean wantRunning = new AtomicBoolean(false);
    private Thread watchThread;
    private volatile String lastError = "";

    public AudioHost(Context ctx) { env = new AppEnv(ctx); }
    public boolean isRunning() { return pulse != null && pulse.isAlive(); }
    public int restartCount() { return supervisor.totalRestarts(); }
    public boolean restartAnomaly() { return supervisor.restartAnomaly(); }
    private volatile long pulseStartedMs = 0;
    public String statusChinese() {
        if (!env.nativeBridge.pulsePresent())
            return "音频组件（libexec_pulseaudio.so）未就位，桌面暂无声，其余功能不受影响";
        String s = supervisor.statusChinese(isRunning());
        return lastError.isEmpty() ? s : s + "（" + lastError + "）";
    }

    public synchronized void start() {
        if (!env.settings.audioEnabled || !env.nativeBridge.pulsePresent()) return;
        if (wantRunning.getAndSet(true) && watchThread != null && watchThread.isAlive()) return;
        wantRunning.set(true);
        watchThread = new Thread(this::watchLoop, "pulse-supervisor");
        watchThread.setDaemon(true);
        watchThread.start();
    }
    public synchronized void stop() {
        wantRunning.set(false);
        if (pulse != null) pulse.destroy();
        if (watchThread != null) watchThread.interrupt();
        stopMicBridge();
    }
    private void watchLoop() {
        while (wantRunning.get()) {
            try {
                File runtime = new File(env.tmpDir(), "runtime-user");
                runtime.mkdirs();
                env.nativeBridge.ensureSymlinkFarm(env.baseDir());
                File defaultPa = new File(env.baseDir(), "pulse-default.pa");
                java.nio.file.Files.write(defaultPa.toPath(),
                    AudioSupervisor.defaultPa().getBytes("UTF-8"));
                ProcessBuilder pb = env.nativeBridge.process(AudioSupervisor.pulseArgs(
                    env.nativeBridge.execPath(NativeBridge.PULSE),
                    env.nativeBridge.farmModulesDir().getAbsolutePath(),
                    defaultPa.getAbsolutePath()));
                pb.environment().putAll(AudioSupervisor.pulseEnv(
                    runtime.getAbsolutePath(), env.baseDir().getAbsolutePath()));
                pulse = pb.start();
                pulseStartedMs = System.currentTimeMillis();
                supervisor.onStarted(pulseStartedMs);
                // 排空输出防阻塞
                Thread drain = new Thread(() -> {
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(pulse.getInputStream()))) {
                        String line; while ((line = r.readLine()) != null) lastError = line;
                    } catch (IOException ignored) {}
                }, "pulse-drain");
                drain.setDaemon(true); drain.start();
                pulse.waitFor();
            } catch (Throwable e) {
                lastError = e.getClass().getSimpleName() + ": "
                    + (e.getMessage() == null ? "" : e.getMessage());
            }
            if (!wantRunning.get()) break;
            long delay = supervisor.onExited(System.currentTimeMillis());
            // v2.5：重启计数异常落中文记录；连续失败停手后冷却 5 分钟自动再试，不永久无声
            if (supervisor.restartAnomaly()) {
                try { CrashGuard.recordEvent(env.ctx, "音频服务异常",
                    "PulseAudio 连续重启 " + supervisor.failures() + " 次（累计自愈 "
                        + supervisor.totalRestarts() + " 次），最近输出：" + lastError, ""); }
                catch (Throwable ignored) {}
            }
            if (supervisor.giveUp()) {
                try { Thread.sleep(AudioSupervisor.COOLDOWN_MS); }
                catch (InterruptedException e) { break; }
                if (!wantRunning.get()) break;
                supervisor.resetAfterCooldown();
                continue;
            }
            try { Thread.sleep(delay); } catch (InterruptedException e) { break; }
        }
    }

    // ---- 麦克风 socket 桥框架 ----
    private LocalServerSocket micServer;
    private AudioRecord recorder;
    private final AtomicBoolean micRunning = new AtomicBoolean(false);
    public String micSocketPath() { return new File(env.tmpDir(), "mic.sock").getAbsolutePath(); }

    /** 启动麦克风桥：guest 连 mic.sock 即收到带帧头的 PCM 流。需 RECORD_AUDIO 权限。 */
    public synchronized boolean startMicBridge() {
        if (micRunning.get()) return true;
        try {
            int minBuf = AudioRecord.getMinBufferSize(AudioSupervisor.MicBridge.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            recorder = new AudioRecord(MediaRecorder.AudioSource.MIC,
                AudioSupervisor.MicBridge.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, 8192));
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) return false;
            new File(micSocketPath()).delete();
            micServer = new LocalServerSocket(micSocketPath());
            micRunning.set(true);
            Thread t = new Thread(this::micLoop, "mic-bridge");
            t.setDaemon(true); t.start();
            return true;
        } catch (Exception e) {
            lastError = "麦克风桥启动失败：" + e.getMessage();
            return false;
        }
    }
    private void micLoop() {
        while (micRunning.get()) {
            try (LocalSocket client = micServer.accept();
                 OutputStream out = client.getOutputStream()) {
                recorder.startRecording();
                byte[] buf = new byte[4096];
                while (micRunning.get()) {
                    int n = recorder.read(buf, 0, buf.length);
                    if (n > 0) {
                        out.write(AudioSupervisor.MicBridge.frameHeader(n));
                        out.write(buf, 0, n);
                        out.flush();
                    }
                }
            } catch (IOException e) {
                if (!micRunning.get()) break;
            } finally {
                try { if (recorder != null) recorder.stop(); } catch (Exception ignored) {}
            }
        }
    }
    public synchronized void stopMicBridge() {
        micRunning.set(false);
        try { if (micServer != null) micServer.close(); } catch (IOException ignored) {}
        if (recorder != null) { recorder.release(); recorder = null; }
    }
}
