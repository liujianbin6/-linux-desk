package com.linuxdesk;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.MotionEvent;
import android.widget.FrameLayout;
import com.linuxdesk.core.X11Bridge;
import com.termux.x11.ICmdEntryInterface;
import com.termux.x11.LorieApp;
import com.termux.x11.LorieView;

/**
 * 桌面视图：直接嵌入 vendor 的 com.termux.x11.LorieView 显示 X 桌面。
 * 连接链：bind XServerService（:xserver）拿 ICmdEntryInterface binder →
 * getLogcatOutput/startLogcat、getXConnection/connect(fd)、setHostService 后
 * Surface 经 windowChanged 送 server（LorieView host 补丁）；server 未就绪时
 * 250ms 重试（上游 MainActivity.tryConnect 同款节奏），广播 pendingConnections 兜底。
 * 触摸双模式（直触/触控板）在本层转发 sendMouseEvent；键盘走 LorieView 的
 * InputConnection（IME）+ dispatchKeyEventPreIme 硬件键直转；剪贴板由
 * LorieView native 回调（setClipboardText/requestClipboard）双向同步，
 * reloadPreferences 打开 clipboardEnable 后生效。
 */
public final class DesktopView extends FrameLayout {
    private final AppEnv env;
    private LorieView lorieView;
    private ICmdEntryInterface service;
    private boolean bound = false;
    // 连接状态机诊断（v2.4）：bind 结果/回调/binder 存活/getXConnection 计数全留证
    private String connState = "未绑定";
    private int bindAttempts, connectedCallbacks, xConnNull, xConnOk;
    private String lastConnError = "";
    // v2.5 看门狗：:xserver 死亡回调宿主留痕计数；重绑退避防忙循环；断开自动重绑
    public interface DeathListener { void onXServerDeath(String reason); }
    private DeathListener deathListener;
    public void setDeathListener(DeathListener l) { deathListener = l; }
    private int rebindCount, consecutiveRebinds;
    public int rebindCount() { return rebindCount; }
    private long rebindDelayMs() {
        long d = 1000L << Math.min(consecutiveRebinds, 5);
        return Math.min(d, 30_000L);
    }
    private void scheduleRebind(String reason) {
        rebindCount++;
        consecutiveRebinds++;
        if (deathListener != null) {
            try { deathListener.onXServerDeath(reason); } catch (Throwable ignored) {}
        }
        handler.postDelayed(this::rebindXServer, rebindDelayMs());
    }
    /** 横竖屏旋转后重同步 Surface/连接（视图不重建，连接不丢，v2.5）。 */
    public void onOrientationChanged() {
        pointer = null; // 坐标系变了，指针数学重置
        if (lorieView == null) return;
        try {
            lorieView.requestLayout();
            if (lorieView.connected()) {
                lorieView.sendSurface();
                lorieView.triggerCallback();
            } else {
                tryConnect();
            }
        } catch (Throwable ignored) {}
    }
    // 健康轮询：曾连接后断开（binder 没报死但视图掉线）自动重绑
    private boolean wasConnected = false;
    private final Runnable healthPoll = new Runnable() {
        @Override public void run() {
            if (!isAttachedToWindow()) return;
            boolean now = connected();
            // v2.5 stalled 检测：视图连着但 :xserver binder ping 不通 = 卡死/假死，自动重绑
            if (now && service != null && !service.asBinder().pingBinder()) {
                connState = "X server 卡死（binder ping 不通），自动重绑中";
                statusText = "桌面画面卡住了，正在自动恢复…";
                invalidate();
                service = null;
                if (lorieView != null) {
                    lorieView.setHostService(null);
                    lorieView.connect(-1);
                }
                wasConnected = false;
                scheduleRebind("X server 卡死（stalled，binder ping 不通）");
                handler.postDelayed(this, 5000);
                return;
            }
            if (now) { wasConnected = true; consecutiveRebinds = 0; }
            else if (wasConnected) {
                wasConnected = false;
                connState = "视图连接丢失，自动重绑中";
                scheduleRebind("桌面视图连接丢失（X server 可能已死）");
            }
            handler.postDelayed(this, 5000);
        }
    };
    public String connectionDiag() {
        return "视图连接链：" + connState + "；自动重绑 " + rebindCount + " 次"
            + "；bind 尝试 " + bindAttempts + " 次，onServiceConnected 回调 " + connectedCallbacks + " 次"
            + "；binder " + (service == null ? "无" : service.asBinder().isBinderAlive() ? "存活" : "已死")
            + "；getXConnection 成功 " + xConnOk + " 次/为空 " + xConnNull + " 次"
            + (lastConnError.isEmpty() ? "" : "；最近错误 " + lastConnError);
    }
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String statusText = "";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private X11Bridge.PointerMath pointer;
    private float lastX, lastY;
    private long downTime;
    private int pointers;
    private boolean moved;

    public DesktopView(Context c) {
        super(c);
        env = new AppEnv(c);
        setBackgroundColor(0xFF0B0E14);
        embedLorie();
    }
    public boolean lorieEmbedded() { return lorieView != null; }
    public boolean connected() { return lorieView != null && lorieView.connected(); }
    /** 桌面页「键盘」按钮：切 LorieView 软键盘。 */
    public void toggleKeyboard() {
        if (lorieView != null) {
            lorieView.requestFocus();
            lorieView.toggleKeyboardVisible();
        }
    }

    private void embedLorie() {
        if (!env.nativeBridge.lorieLibPresent()) {
            statusText = "桌面显示组件（libXlorie.so）还没就位\n终端模式可以先用。\n\n"
                + String.join("\n", X11Bridge.integrationChecklist(
                    env.nativeBridge.lorieClassPresent(), env.nativeBridge.lorieLibPresent(),
                    env.nativeBridge.prootPresent(), env.nativeBridge.pulsePresent(),
                    env.nativeBridge.virglPresent()));
            return;
        }
        try {
            lorieView = new LorieView(getContext());
            addView(lorieView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            lorieView.setOnTouchListener((v, e) -> onDesktopTouch(e));
            statusText = "桌面连接中…（X server 启动后自动显示）";
            bindXServer();
        } catch (Throwable t) {
            CrashGuard.record(getContext(), "桌面组件加载（libXlorie.so）", Thread.currentThread(), t);
            statusText = "桌面组件 libXlorie.so 加载失败（"
                + t.getClass().getSimpleName() + "）：" + t.getMessage()
                + "\n终端模式可以先用，日志已保存到 下载/Linux桌面/crash.log";
        }
    }

    public String statusText() { return statusText; }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            connectedCallbacks++;
            connState = binder == null ? "回调到达但 binder 为空" : "binder 已到，连接 X 中";
            if (binder == null) {
                // X server 还在预检/启动，entry 未建：稍后重新 bind 拿 binder
                statusText = "X server 启动中，等待连接…";
                invalidate();
                handler.postDelayed(DesktopView.this::rebindXServer, 1000);
                return;
            }
            connectToService(binder);
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            connState = "binder 断开（:xserver 进程死亡）";
            lastConnError = "onServiceDisconnected " + name;
            service = null;
            if (lorieView != null) {
                lorieView.setHostService(null);
                lorieView.connect(-1);
            }
            statusText = "X server 已断开，正在自动重连…（看门狗自愈，原因看下方诊断区）";
            invalidate();
            scheduleRebind(":xserver 进程死亡（binder 断开）");
        }
    };

    private void rebindXServer() {
        if (lorieView == null || lorieView.connected()) return;
        if (bound) {
            try { getContext().unbindService(connection); } catch (Exception ignored) {}
            bound = false;
        }
        // 先 startService 拉起 :xserver 进程，再 bind
        Intent x = new Intent(getContext(), XServerService.class);
        x.setAction(XServerService.ACTION_START);
        try { getContext().startService(x); } catch (Exception ignored) {}
        bindXServer();
    }

    private void bindXServer() {
        Intent i = new Intent(getContext(), XServerService.class);
        i.setAction(XServerService.ACTION_START);
        bindAttempts++;
        try {
            bound = getContext().bindService(i, connection, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            bound = false;
            lastConnError = "bindService 异常 " + t.getClass().getSimpleName() + " " + t.getMessage();
        }
        connState = bound ? "已 bind，等 onServiceConnected 回调" : "bindService 返回失败";
        if (!bound) statusText = "绑定 X server 服务失败";
    }

    private void connectToService(IBinder binder) {
        service = ICmdEntryInterface.Stub.asInterface(binder);
        // 已直连，清掉广播链路的待处理连接，避免上游 MainActivity 重复连接同一 server
        if (getContext().getApplicationContext() instanceof LorieApp)
            ((LorieApp) getContext().getApplicationContext()).pendingConnections.remove("");
        try {
            if (service != null && service.asBinder().isBinderAlive()) {
                try {
                    service.asBinder().linkToDeath(() -> handler.post(() -> {
                        connState = "binder 死亡（:xserver 进程被杀）";
                        service = null;
                        if (lorieView != null) {
                            lorieView.setHostService(null);
                            lorieView.connect(-1);
                        }
                        statusText = "X server 已断开，正在自动重连…";
                        invalidate();
                        scheduleRebind(":xserver 进程被杀（binder 死亡）");
                    }), 0);
                } catch (Exception ignored) {}
                ParcelFileDescriptor logcat = service.getLogcatOutput();
                if (logcat != null) lorieView.startLogcat(logcat.detachFd());
                lorieView.setHostService(service);
                tryConnect();
            }
        } catch (Exception e) {
            lastConnError = "connectToService " + e.getClass().getSimpleName() + " " + e.getMessage();
            statusText = "连接 X server 失败：" + e.getMessage();
            invalidate();
        }
    }

    private final Runnable connectRetry = this::tryConnect;
    private int connectRetries;
    private long connectStartMs;

    private void tryConnect() {
        if (lorieView == null || lorieView.connected()) {
            statusText = "";
            connectRetries = 0;
            invalidate();
            return;
        }
        if (connectStartMs == 0) connectStartMs = System.currentTimeMillis();
        // 同一 binder 反复拿不到 X 连接（约 5 秒）：解绑重绑拿新 binder，
        // 不拿着死连接干等（v2.3：X 就绪后视图必须自动接上）
        if (++connectRetries >= 20) {
            connectRetries = 0;
            long waited = (System.currentTimeMillis() - connectStartMs) / 1000;
            statusText = waited >= 30
                ? "桌面还没接上（已等 " + waited + " 秒），正在重连…\n原因看下方诊断区"
                : "桌面连接中…（X server 启动后自动显示）";
            invalidate();
            rebindXServer();
            handler.removeCallbacks(connectRetry);
            handler.postDelayed(connectRetry, 1000);
            return;
        }
        try {
            if (service == null) {
                // 服务 binder 还没到：请 native 重新 knock 广播，同时继续重试
                lorieView.requestConnection();
            } else {
                ParcelFileDescriptor fd = service.getXConnection();
                if (fd == null) xConnNull++; else xConnOk++;
                if (fd != null) {
                    connState = "X 连接 fd 已拿到，送 Surface 中";
                    lorieView.connect(fd.detachFd());
                    lorieView.sendSurface();
                    lorieView.triggerCallback();
                    if (getContext().getApplicationContext() instanceof LorieApp)
                        lorieView.reloadPreferences(
                            ((LorieApp) getContext().getApplicationContext()).builtInPrefs);
                    lorieView.requestFocus();
                    statusText = "";
                    invalidate();
                    return;
                }
            }
        } catch (Exception e) {
            lastConnError = "tryConnect " + e.getClass().getSimpleName() + " " + e.getMessage();
            service = null;
        }
        handler.removeCallbacks(connectRetry);
        handler.postDelayed(connectRetry, 250);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (lorieView != null && !bound) bindXServer();
        if (lorieView != null && !lorieView.connected()) tryConnect();
        handler.removeCallbacks(healthPoll);
        handler.postDelayed(healthPoll, 5000);
    }

    @Override protected void onDetachedFromWindow() {
        handler.removeCallbacks(connectRetry);
        handler.removeCallbacks(healthPoll);
        if (bound) {
            try { getContext().unbindService(connection); } catch (Exception ignored) {}
            bound = false;
        }
        if (lorieView != null) lorieView.connect(-1);
        super.onDetachedFromWindow();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (!statusText.isEmpty() && !connected()) {
            paint.setColor(0xFFE6E6E6);
            paint.setTextSize(16 * getResources().getDisplayMetrics().scaledDensity);
            float y = getHeight() / 3f;
            for (String line : statusText.split("\n")) {
                canvas.drawText(line, Ui.dp(getContext(), 20), y, paint);
                y += paint.getTextSize() * 1.5f;
            }
        }
    }

    /** 触摸双模式：直触=落点映射 X 坐标点按；触控板=滑动增量移指针、轻点左键、双指轻点右键。 */
    private boolean onDesktopTouch(MotionEvent e) {
        if (lorieView == null || !lorieView.connected()) return true;
        boolean trackpad = "trackpad".equals(env.settings.touchMode);
        RectF src = lorieView.getInputSourceRect();
        Rect vp = lorieView.getInputViewport();
        int screenW = src.width() > 0 ? (int) src.width() : Math.max(1, getWidth());
        int screenH = src.height() > 0 ? (int) src.height() : Math.max(1, getHeight());
        if (pointer == null)
            pointer = new X11Bridge.PointerMath(screenW / 2, screenH / 2, screenW, screenH);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = e.getX(); lastY = e.getY();
                downTime = System.currentTimeMillis(); pointers = 1; moved = false;
                if (!trackpad) {
                    int[] p = mapDirect(e, vp, src, screenW, screenH);
                    lorieView.sendMouseEvent(p[0], p[1], 1, true, false);
                }
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                pointers = e.getPointerCount();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(e.getX() - lastX) + Math.abs(e.getY() - lastY) > 8) moved = true;
                if (trackpad) {
                    int[] p = pointer.trackpad(e.getX() - lastX, e.getY() - lastY, 1.6f);
                    lorieView.sendMouseEvent(p[0], p[1], 0, false, false);
                } else {
                    int[] p = mapDirect(e, vp, src, screenW, screenH);
                    lorieView.sendMouseEvent(p[0], p[1], 1, true, false);
                }
                lastX = e.getX(); lastY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                long dt = System.currentTimeMillis() - downTime;
                if (trackpad) {
                    if (dt < 250 && !moved) {
                        int button = pointers >= 2 ? 3 : 1;
                        lorieView.sendMouseEvent(pointer.x(), pointer.y(), button, true, false);
                        lorieView.sendMouseEvent(pointer.x(), pointer.y(), button, false, false);
                    }
                } else {
                    int[] p = mapDirect(e, vp, src, screenW, screenH);
                    lorieView.sendMouseEvent(p[0], p[1], 1, false, false);
                }
                return true;
            }
        }
        return true;
    }

    private int[] mapDirect(MotionEvent e, Rect vp, RectF src, int screenW, int screenH) {
        float x = e.getX(), y = e.getY();
        if (vp.width() > 0 && vp.height() > 0 && src.width() > 0) {
            x = src.left + (e.getX() - vp.left) * src.width() / vp.width();
            y = src.top + (e.getY() - vp.top) * src.height() / vp.height();
        }
        return pointer.direct(x, y, screenW, screenH);
    }
}
