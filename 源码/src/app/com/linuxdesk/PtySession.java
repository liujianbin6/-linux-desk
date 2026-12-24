package com.linuxdesk;

import java.io.*;
import java.util.List;
import java.util.Map;

/**
 * 终端会话：优先真 PTY（libpty.so JNI openpty，原生组件一路提供），
 * 无 PTY 组件时降级为管道模式（shell 可用，vim/htop 等全屏程序受限，UI 如实标注）。
 */
public final class PtySession {
    public interface Listener {
        void onOutput(byte[] data, int len);
        void onExit(int code);
    }
    private final Listener listener;
    private Process process;
    private OutputStream stdin;
    private int ptyFd = -1;
    private volatile boolean running = false;
    public final String name;
    public boolean usingPty = false;

    public PtySession(String name, Listener listener) {
        this.name = name; this.listener = listener;
    }

    public synchronized void start(List<String> argv, Map<String, String> env, int cols, int rows) throws IOException {
        if (PtyNative.available()) {
            try {
                ptyFd = PtyNative.openPty(cols, rows);
                if (ptyFd >= 0) {
                    process = PtyNative.execInPty(ptyFd, argv.toArray(new String[0]),
                        envPairs(env));
                    usingPty = process != null;
                }
            } catch (Throwable t) { usingPty = false; ptyFd = -1; }
        }
        if (!usingPty) {
            ProcessBuilder pb = new ProcessBuilder(argv);
            pb.environment().putAll(env);
            pb.redirectErrorStream(true);
            process = pb.start();
            stdin = process.getOutputStream();
        }
        running = true;
        Thread reader = new Thread(this::readLoop, "pty-reader-" + name);
        reader.setDaemon(true);
        reader.start();
        Thread waiter = new Thread(() -> {
            int code = -1;
            try { code = process.waitFor(); } catch (InterruptedException ignored) {}
            running = false;
            listener.onExit(code);
        }, "pty-wait-" + name);
        waiter.setDaemon(true);
        waiter.start();
    }
    private String[] envPairs(Map<String, String> env) {
        String[] out = new String[env.size()];
        int i = 0;
        for (Map.Entry<String, String> e : env.entrySet()) out[i++] = e.getKey() + "=" + e.getValue();
        return out;
    }
    private void readLoop() {
        try {
            InputStream in = usingPty ? PtyNative.inputStream(ptyFd) : process.getInputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) listener.onOutput(buf, n);
        } catch (IOException ignored) {}
    }
    public void write(byte[] data) {
        try {
            if (usingPty) PtyNative.write(ptyFd, data);
            else if (stdin != null) { stdin.write(data); stdin.flush(); }
        } catch (IOException ignored) {}
    }
    public void resize(int cols, int rows) {
        if (usingPty && ptyFd >= 0) {
            try { PtyNative.setWinSize(ptyFd, cols, rows); } catch (Throwable ignored) {}
        }
    }
    public boolean isRunning() { return running; }
    public void destroy() {
        running = false;
        if (process != null) process.destroy();
        if (ptyFd >= 0) { try { PtyNative.close(ptyFd); } catch (Throwable ignored) {} ptyFd = -1; }
    }
}
