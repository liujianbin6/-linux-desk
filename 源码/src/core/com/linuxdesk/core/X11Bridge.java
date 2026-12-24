package com.linuxdesk.core;

import java.util.*;

/**
 * 桌面模式对接接口层（lorie / termux-x11 集成约定）：
 * - X server 独立进程（:xserver），宿主同 UID，无后台降频；
 * - lorie Java 类由原生组件一路确认后放入 app 源码（com.termux.x11.*），
 *   本层约定启动参数、socket 路径、输入事件转发接口，app 层以反射对接，
 *   类不存在时降级为占位页并如实报缺口，不假装桌面已起。
 * - guest 经 /tmp/.X11-unix/X0 socket 连 DISPLAY=:0。
 */
public final class X11Bridge {
    private X11Bridge() {}
    public static final String LORIE_VIEW_CLASS = "com.termux.x11.LorieView";
    public static final String LORIE_ENTRY_CLASS = "com.termux.x11.CmdEntryPoint";
    public static final String LORIE_LIB = "Xlorie";
    public static final int DISPLAY_NUMBER = 0;

    public static String display() { return ":" + DISPLAY_NUMBER; }
    /** guest 内 socket 路径。 */
    public static String guestSocketPath() { return "/tmp/.X11-unix/X" + DISPLAY_NUMBER; }
    /** 宿主侧 socket 目录（bind 到 guest /tmp/.X11-unix）。 */
    public static String hostSocketDir(String filesDir) { return filesDir + "/tmp/.X11-unix"; }
    /**
     * X server 进程 TMPDIR 必须落在 rootfs/tmp（v2.2 真机教训）：
     * lorieStartServer 按 dirname(TMPDIR) 推导字体与 xkb 路径
     * （<parent>/usr/share/fonts/X11、<parent>/usr/share/X11/xkb），
     * TMPDIR 在 filesDir/tmp 时 parent 无 usr，字体/xkb 全落空，
     * X server 线程致命退出、:xserver 进程死、桌面页只剩「已断开」。
     * TMPDIR=rootfs/tmp 时 parent=rootfs，推导直达 guest 的 usr。
     */
    public static String xserverTmpDir(String rootfsPath) { return rootfsPath + "/tmp"; }
    /** X socket 目录与 TMPDIR 同根（rootfs/tmp/.X11-unix）。 */
    public static String hostSocketDirForRootfs(String rootfsPath) {
        return xserverTmpDir(rootfsPath) + "/.X11-unix";
    }
    /** guest 桌面日志（guest /tmp 经 proot bind 宿主 tmp，宿主侧同名文件可读尾部）。 */
    public static final String GUEST_DESKTOP_LOG = "linuxdesk-desktop.log";

    /**
     * guest 桌面进程命令行判定（v2.4 防双开叠加）：重启只杀 proot 父进程，
     * guest 内 XFCE 子进程成孤儿继续占 screen 0，新一套报
     * "Another desktop manager is already running"（v2.3 真机日志）。
     * 宿主扫 /proc 按此判定整树终止；只认 XFCE 会话组件与桌面脚本，
     * 不误杀用户终端里的普通程序。
     */
    public static boolean isGuestDesktopCmdline(String cmdline) {
        if (cmdline == null) return false;
        String c = cmdline.replace('\0', ' ');
        for (String name : new String[]{"linuxdesk-desktop", "startxfce4", "xfce4-session",
                "xfwm4", "xfdesktop", "xfce4-panel", "xfsettingsd", "xfconfd"})
            if (c.contains(name)) return true;
        return false;
    }

    /** lorie 启动参数（CmdEntryPoint.start(String[]) 约定）。 */
    public static String[] serverArgs(int width, int height, int dpi) {
        // 上游 CmdEntryPoint 等价启动（原生一路实查）：分辨率由 LorieView/Surface 决定，
        // 不走 shell-loader 路径（nightly .so 烘焙 com.termux.x11，直接 JNI 启动）。
        return new String[]{display(), "-nolock"};
    }

    /** 分辨率适配：按设置缩放百分比算桌面分辨率（偶数对齐，X 要求）。 */
    public static int[] scaledResolution(int screenW, int screenH, int scalePercent) {
        int s = Math.max(50, Math.min(100, scalePercent));
        int w = screenW * s / 100, h = screenH * s / 100;
        return new int[]{w & ~1, h & ~1};
    }
    /** DPI 估算：按屏幕密度，桌面常用 96 起步，高分屏放大。 */
    public static int suggestedDpi(float density) {
        int dpi = Math.round(96 * Math.max(1f, density / 2f));
        return Math.max(96, Math.min(240, dpi));
    }

    /** 输入事件转发接口（触摸双模式共用；lorie 就位后由其 InputStub 实现）。 */
    public interface InputForwarder {
        void pointerMove(int x, int y);
        void pointerButton(int button, boolean down); // 1左 2中 3右 4/5滚轮
        void keyEvent(int keysym, boolean down);
        void textInput(String text);
    }

    /** 触摸双模式指针数学：直触=落点即指针；触控板=滑动增量移动、轻点左键、双指右键/滚动。 */
    public static final class PointerMath {
        private int px, py;
        private final int maxX, maxY;
        public PointerMath(int startX, int startY, int maxX, int maxY) {
            px = startX; py = startY; this.maxX = maxX; this.maxY = maxY;
        }
        public int x() { return px; } public int y() { return py; }
        public int[] direct(float touchX, float touchY, float viewW, float viewH) {
            px = clamp((int) (touchX / Math.max(1f, viewW) * maxX), maxX);
            py = clamp((int) (touchY / Math.max(1f, viewH) * maxY), maxY);
            return new int[]{px, py};
        }
        public int[] trackpad(float dx, float dy, float sensitivity) {
            px = clamp(px + Math.round(dx * sensitivity), maxX);
            py = clamp(py + Math.round(dy * sensitivity), maxY);
            return new int[]{px, py};
        }
        private static int clamp(int v, int max) { return Math.max(0, Math.min(max, v)); }
    }

    /** 集成缺口自检文案（doctor 页与桌面页共用）。 */
    public static List<String> integrationChecklist(boolean lorieClassPresent, boolean lorieLibPresent,
                                                    boolean prootPresent, boolean pulsePresent,
                                                    boolean virglPresent) {
        List<String> r = new ArrayList<>();
        r.add("X server（lorie 库 libXlorie.so）：" + (lorieLibPresent ? "已就位" : "未就位（等原生组件一路）"));
        r.add("X server Java 类（com.termux.x11）：" + (lorieClassPresent ? "已就位" : "未就位（等原生组件一路确认后并入）"));
        r.add("proot（libproot.so）：" + (prootPresent ? "已就位" : "未就位"));
        r.add("PulseAudio（libpulseaudio.so）：" + (pulsePresent ? "已就位" : "未就位（无声，其余可用）"));
        r.add("virgl（libvirgl_test_server.so）：" + (virglPresent ? "已就位" : "未就位（非高通走软件渲染）"));
        return r;
    }
}
