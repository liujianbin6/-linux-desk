package com.linuxdesk;

import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.lang.reflect.Field;

/**
 * PTY JNI 接口约定（libpty.so 由原生组件一路实现，签名不可改）：
 *   int openPty(int cols, int rows)            返回主端 fd，失败 -1
 *   Process execInPty(int fd, String[] argv, String[] envp)
 *        fork 后子进程 setsid + TIOCSCTTY + dup2 从端到 0/1/2 + execve；
 *        父进程返回包装 pid 的 Process（可用 destroy/waitFor）
 *   void setWinSize(int fd, int cols, int rows)  TIOCSWINSZ
 *   void write(int fd, byte[] data)
 *   void close(int fd)
 * 组件未就位时 available()=false，终端降级管道模式。
 */
public final class PtyNative {
    private static Boolean loaded = null;
    private static String loadError = "";
    private PtyNative() {}
    public static synchronized boolean available() {
        if (loaded == null) {
            try { System.loadLibrary("pty"); loaded = true; loadError = ""; }
            catch (Throwable t) {
                loaded = false;
                loadError = t.getClass().getSimpleName() + ": " + t.getMessage();
            }
        }
        return loaded;
    }
    /** libpty.so 延迟加载失败原因（终端页中文降级提示用）。 */
    public static synchronized String loadError() {
        available();
        return loadError;
    }
    public static native int openPty(int cols, int rows);
    public static native Process execInPty(int fd, String[] argv, String[] envp);
    public static native void setWinSize(int fd, int cols, int rows);
    public static native void write(int fd, byte[] data);
    public static native void close(int fd);

    static FileInputStream inputStream(int fd) {
        FileDescriptor descriptor = new FileDescriptor();
        Exception last = null;
        for (String name : new String[]{"descriptor", "fd"}) { // Android libcore / OpenJDK 字段名
            try {
                Field f = FileDescriptor.class.getDeclaredField(name);
                f.setAccessible(true);
                f.setInt(descriptor, fd);
                last = null;
                break;
            } catch (Exception e) { last = e; }
        }
        if (last != null) throw new IllegalStateException("无法包装 PTY fd", last);
        return new FileInputStream(descriptor);
    }
}
