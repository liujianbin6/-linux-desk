package com.linuxdesk;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.system.Os;
import com.linuxdesk.core.X11Bridge;
import com.termux.x11.CmdEntryPoint;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * X server 独立进程（:xserver）：直接 JNI 启动 vendor 的 com.termux.x11.CmdEntryPoint
 * （libXlorie.so nightly 烘焙 APPLICATION_ID=com.termux.x11，不走 shell-loader 路径，
 * 见 native/README.md）。UI 进程 bind 本服务拿到 CmdEntryPoint binder（ICmdEntryInterface），
 * 经 getXConnection/getLogcatOutput/windowChanged 与 LorieView 对接；native knock 时的
 * ACTION_START 广播仍按上游链路发给 LorieApp$Receiver（pendingConnections 兜底）。
 * native 无干净停机接口，停止 = 杀 :xserver 进程（上游同款）。
 *
 * v2.2 真机修复：TMPDIR 必须落在 rootfs/tmp。lorieStartServer 按 dirname(TMPDIR)
 * 推导字体/xkb 路径（<parent>/usr/share/fonts/X11、<parent>/usr/share/X11/xkb），
 * 旧版 TMPDIR=filesDir/tmp 时 parent 无 usr，X server 线程致命退出拖死 :xserver，
 * 桌面页只剩黑屏「已断开」。状态落盘 xserver-status.txt 供桌面诊断区读。
 */
public final class XServerService extends Service {
    public static final String ACTION_START = "com.linuxdesk.XSERVER_START";
    public static final String ACTION_STOP = "com.linuxdesk.XSERVER_STOP";
    private volatile boolean started = false;
    private volatile String status = "未启动";
    // entry 急切创建：onBind 绝不返回 null。Android 对 onBind 返回 null 的绑定
    // 不回调 onServiceConnected，视图会永远等不到 binder（v2.3 真机实证链）。
    // CmdEntryPoint 构造只建 Intent，native start 在 loadLibrary 之后单独调用。
    private final CmdEntryPoint entry = new CmdEntryPoint();
    private HandlerThread thread;
    private Handler handler;
    private volatile int startAttempts = 0;
    private volatile boolean runningOk = false;
    // v2.5 心跳：状态文件每 10 秒刷新 pid+时间，诊断/自检据此判 :xserver 存活
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (runningOk) setStatus("X server 运行中 " + X11Bridge.display()
                + "，pid " + android.os.Process.myPid() + "，心跳正常");
            if (handler != null) handler.postDelayed(this, 10_000);
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            setStatus("已停止");
            stopSelf();
            // native X server 无停机接口，杀本进程（:xserver）即停服
            android.os.Process.killProcess(android.os.Process.myPid());
            return START_NOT_STICKY;
        }
        int w = intent == null ? 1920 : intent.getIntExtra("width", 1920);
        int h = intent == null ? 1080 : intent.getIntExtra("height", 1080);
        int dpi = intent == null ? 160 : intent.getIntExtra("dpi", 160);
        startXServer(w, h, dpi);
        return START_STICKY;
    }

    private void setStatus(String s) {
        status = s;
        try {
            AppEnv env = new AppEnv(this);
            Files.write(env.xserverStatusFile().toPath(),
                (s + "\n更新时间 " + new java.util.Date() + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
    }
    public String status() { return status; }

    private synchronized void startXServer(int w, int h, int dpi) {
        if (started) return;
        started = true;
        if (thread == null) {
            thread = new HandlerThread("lorie-xserver");
            thread.start();
            handler = new Handler(thread.getLooper());
        }
        handler.post(() -> startXServerOnThread(w, h, dpi));
    }

    private void startXServerOnThread(int w, int h, int dpi) {
        AppEnv env = new AppEnv(this);
        if (!env.nativeBridge.lorieLibPresent()) {
            setStatus("libXlorie.so 未就位，桌面暂不可用");
            started = false;
            return;
        }
        // 预检：xkb/字体缺失先补装，否则 X server 起不来（v2.2）
        if (env.rootfsReady() && (!env.xkbPresent() || !env.xfontsPresent())) {
            setStatus("缺少 xkb/字体数据，正在补装（走境内源）…");
            String r = env.ensureXkbFonts();
            setStatus(r.startsWith("补装完成") ? "补装完成，启动 X server…"
                : "补装未完成，仍尝试启动 X server：" + firstLine(r));
        }
        try {
            File tmp = env.xserverTmpDir();
            File socketDir = env.x11SocketDir();
            socketDir.mkdirs();
            // X socket 落 $TMPDIR/.X11-unix/X0（rootfs/tmp 下），guest 经 proot bind 同目录连 DISPLAY=:0
            Os.setenv("TMPDIR", tmp.getAbsolutePath(), true);
            Os.setenv("HOME", new File(env.rootfs(), "home/user").getAbsolutePath(), true);
            File runtime = new File(env.tmpDir(), "runtime-user");
            runtime.mkdirs();
            Os.setenv("XDG_RUNTIME_DIR", runtime.getAbsolutePath(), true);
            File xkb = new File(env.rootfs(), "usr/share/X11/xkb");
            if (xkb.isDirectory())
                Os.setenv("XKB_CONFIG_ROOT", xkb.getAbsolutePath(), true);
            else
                setStatus("警告：guest 缺 usr/share/X11/xkb，X server 可能起不来");
            // 清残留 socket/锁，避免上次杀进程后 bind 失败
            new File(socketDir, "X" + X11Bridge.DISPLAY_NUMBER).delete();
            new File(tmp, ".X" + X11Bridge.DISPLAY_NUMBER + "-lock").delete();

            System.loadLibrary(X11Bridge.LORIE_LIB);
            CmdEntryPoint.ctx = this;
            String[] args = X11Bridge.serverArgs(w, h, dpi);
            setStatus("X server 启动中… TMPDIR=" + tmp.getAbsolutePath());
            boolean ok = entry.start(args);
            if (ok) {
                runningOk = true;
                startAttempts = 0;
                setStatus("X server 运行中 " + X11Bridge.display()
                    + "，pid " + android.os.Process.myPid()
                    + "，socket " + new File(socketDir, "X" + X11Bridge.DISPLAY_NUMBER).getAbsolutePath());
                handler.removeCallbacks(heartbeat);
                handler.postDelayed(heartbeat, 10_000);
            } else {
                // v2.5 看门狗：启动返回失败自动重试（限 3 次退避），不黑屏干等
                started = false;
                if (++startAttempts <= 3) {
                    setStatus("X server 启动返回失败，自动重试第 " + startAttempts + " 次…");
                    handler.postDelayed(() -> startXServer(w, h, dpi), 2000L * startAttempts);
                } else {
                    CrashGuard.recordEvent(this, "X server 启动",
                        "libXlorie.so 启动连续失败 " + startAttempts + " 次（多为 TMPDIR/xkb/字体问题）", "");
                    setStatus("X server 启动连续失败，看桌面诊断区并复制诊断发回");
                }
            }
        } catch (Throwable t) {
            CrashGuard.record(this, "X server 启动（libXlorie.so）", Thread.currentThread(), t);
            setStatus("X server 启动异常（libXlorie.so）：" + t.getClass().getSimpleName()
                + " " + t.getMessage());
            started = false;
            if (++startAttempts <= 3)
                handler.postDelayed(() -> startXServer(w, h, dpi), 2000L * startAttempts);
        }
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    @Override public void onDestroy() {
        // 正常停止走 ACTION_STOP 杀进程不经这里；走到这里多为系统回收，留痕
        if (runningOk) {
            try { CrashGuard.recordEvent(this, ":xserver 进程",
                "X server 服务被系统销毁（看门狗将自动拉起重连）", ""); }
            catch (Throwable ignored) {}
        }
        runningOk = false;
        super.onDestroy();
    }

    /** UI 进程 bind 拿 ICmdEntryInterface binder；entry 急切创建，永不返回 null。 */
    @Override public IBinder onBind(Intent intent) {
        if (!started) startXServer(1920, 1080, 160);
        return entry;
    }
}
