package com.linuxdesk;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * libpty.so execInPty 返回的 Process 包装（pid 由 native 构造注入）。
 * 终端 IO 走 PTY 主端 fd（PtyNative.write / inputStream），本类只管生命周期：
 * waitFor/exitValue 经 native waitpid，destroy 发 SIGTERM、destroyForcibly 发 SIGKILL。
 */
public final class PtyProcess extends Process {
    private final int pid;
    private volatile int exitCode = -2; // -2 运行中

    public PtyProcess(int pid) { this.pid = pid; }
    @Override public long pid() { return pid; }

    private static native int nativeWaitPid(int pid, boolean block);
    private static native void nativeKill(int pid, int sig);

    @Override public int waitFor() {
        if (exitCode == -2) {
            int code = nativeWaitPid(pid, true);
            exitCode = code == -1 ? 0 : code;
        }
        return exitCode;
    }
    @Override public int exitValue() {
        if (exitCode == -2) {
            int code = nativeWaitPid(pid, false);
            if (code == -2) throw new IllegalThreadStateException("进程仍在运行 pid=" + pid);
            exitCode = code == -1 ? 0 : code;
        }
        return exitCode;
    }
    @Override public boolean isAlive() {
        if (exitCode != -2) return false;
        try { exitValue(); return false; }
        catch (IllegalThreadStateException e) { return true; }
    }
    @Override public void destroy() { nativeKill(pid, 15); }          // SIGTERM
    @Override public Process destroyForcibly() { nativeKill(pid, 9); return this; } // SIGKILL
    @Override public boolean supportsNormalTermination() { return true; }

    // IO 走 PTY fd，不经 Process 流；返回空流避免调用方 NPE。
    @Override public OutputStream getOutputStream() {
        return new OutputStream() { @Override public void write(int b) {} };
    }
    @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
    @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
}
