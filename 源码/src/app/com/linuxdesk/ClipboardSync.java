package com.linuxdesk;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import com.linuxdesk.core.ClipboardBridge;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** 剪贴板双向同步：安卓剪贴板 <-> 文件桥（文本+图片 PNG，32MB 上限，敏感拦截在 core）。 */
public final class ClipboardSync {
    private final Context ctx;
    private final ClipboardBridge bridge;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private ClipboardManager.OnPrimaryClipChangedListener listener;
    private Thread pollThread;

    public ClipboardSync(Context ctx, File guestHome) {
        this.ctx = ctx.getApplicationContext();
        this.bridge = new ClipboardBridge(guestHome);
    }
    public ClipboardBridge bridge() { return bridge; }

    public void start() {
        if (running.getAndSet(true)) return;
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            listener = this::pushAndroidToGuest;
            cm.addPrimaryClipChangedListener(listener);
        }
        pollThread = new Thread(() -> {
            while (running.get()) {
                try {
                    String text = bridge.readTextIfChanged();
                    if (text != null) setAndroidText(text);
                    byte[] png = bridge.readImageIfChanged();
                    if (png != null) setAndroidImage(png);
                } catch (Exception ignored) {}
                try { Thread.sleep(800); } catch (InterruptedException e) { break; }
            }
        }, "clipboard-poll");
        pollThread.setDaemon(true);
        pollThread.start();
    }
    public void stop() {
        running.set(false);
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && listener != null) cm.removePrimaryClipChangedListener(listener);
        if (pollThread != null) pollThread.interrupt();
    }

    private void pushAndroidToGuest() {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            ClipData.Item item = clip.getItemAt(0);
            CharSequence text = item.getText();
            if (text != null && text.length() > 0) {
                bridge.writeText(text.toString(), "android");
                return;
            }
            Uri uri = item.getUri();
            if (uri != null) {
                try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                    if (in == null) return;
                    Bitmap bmp = BitmapFactory.decodeStream(in);
                    if (bmp == null) return;
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, b);
                    bridge.writeImagePng(b.toByteArray(), "android");
                }
            }
        } catch (Exception ignored) {}
    }
    private void setAndroidText(String text) {
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Linux桌面", text));
    }
    private void setAndroidImage(byte[] png) {
        // 图片进安卓剪贴板需经 FileProvider 暴露 Uri；无 provider 时落盘并提示路径（框架，见说明）
        try {
            File f = new File(ctx.getCacheDir(), "clipboard.png");
            try (OutputStream o = new FileOutputStream(f)) { o.write(png); }
        } catch (IOException ignored) {}
    }
}
