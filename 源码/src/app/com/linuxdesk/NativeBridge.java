package com.linuxdesk;

import android.content.Context;
import java.io.File;
import java.util.*;

/**
 * 原生组件对接层（按原生组件一路实际交付约定，见 native/README.md）：
 * 组件在 APK lib/arm64-v8a/，安装后落在 nativeLibraryDir（W^X 下唯一可执行目录），
 * extractNativeLibs=true 保证解压。可执行文件伪装名 libexec_<真名>.so；
 * 库保留 SONAME（不以 .so 结尾的加 .so 后缀），PulseAudio 模块 libmodule-*.so。
 * 首启在 filesDir 做符号链接农场还原真名，LD_LIBRARY_PATH=<农场lib>:<nativeLibraryDir>，
 * 因二进制 RUNPATH 烘焙 Termux 路径，必须靠真名软链解析 NEEDED。
 */
public final class NativeBridge {
    public static final String PROOT = "libexec_proot.so";
    public static final String PROOT_LOADER = "libexec_proot_loader.so";
    public static final String PROOT_LOADER32 = "libexec_proot_loader32.so";
    public static final String PULSE = "libexec_pulseaudio.so";
    public static final String VIRGL = "libexec_virgl_test_server.so";
    public static final String XLORIE = "libXlorie.so";
    public static final String BUSYBOX = "libexec_busybox.so";
    public static final String PTY = "libpty.so"; // native-src/pty 自编，终端真 PTY

    private final Context ctx;
    public NativeBridge(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    public File nativeDir() { return new File(ctx.getApplicationInfo().nativeLibraryDir); }
    public File lib(String name) { return new File(nativeDir(), name); }
    public boolean present(String name) { return lib(name).isFile(); }
    public String execPath(String name) { return lib(name).getAbsolutePath(); }

    public boolean prootPresent() { return present(PROOT); }
    public boolean pulsePresent() { return present(PULSE); }
    public boolean virglPresent() { return present(VIRGL); }
    public boolean lorieLibPresent() { return present(XLORIE); }
    public boolean busyboxPresent() { return present(BUSYBOX); }
    public boolean ptyPresent() { return present(PTY); }
    public boolean lorieClassPresent() {
        try { Class.forName("com.termux.x11.LorieView"); return true; }
        catch (Throwable t) { return false; }
    }

    public File farmDir() { return new File(ctx.getFilesDir(), "farm"); }
    public File farmLibDir() { return new File(farmDir(), "lib"); }
    public File farmBinDir() { return new File(farmDir(), "bin"); }
    public File farmModulesDir() { return new File(farmDir(), "lib/pulseaudio/modules"); }

    /**
     * 符号链接农场：遍历 nativeLibraryDir 全部 .so 还原真名。
     * libexec_<真名>.so -> bin/<真名>；libmodule-*.so -> lib/pulseaudio/modules/module-*.so；
     * libX.so.Y.so -> lib/libX.so.Y；其余 -> lib/<原名>。另建 ANGLE 别名与 busybox applet 名。
     */
    public File ensureSymlinkFarm(File filesDir) {
        File libDir = farmLibDir(), binDir = farmBinDir(), modDir = farmModulesDir();
        libDir.mkdirs(); binDir.mkdirs(); modDir.mkdirs();
        // 新鲜度戳：农场链接指向当前 nativeLibraryDir 且关键库链接可达则跳过重建；
        // 覆盖安装后目录变化，戳不匹配自动全量重建。
        File stamp = new File(farmDir(), ".native-dir");
        String cur = nativeDir().getAbsolutePath();
        try {
            if (stamp.isFile() && new File(libDir, "libtalloc.so.2").exists()) {
                String old = new String(java.nio.file.Files.readAllBytes(stamp.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
                if (old.equals(cur)) return farmDir();
            }
        } catch (Exception ignored) {}
        File[] files = nativeDir().listFiles();
        if (files != null) {
            for (File f : files) {
                String name = f.getName();
                if (!name.endsWith(".so")) continue;
                File link;
                if (name.startsWith("libexec_")) {
                    link = new File(binDir, name.substring(8, name.length() - 3));
                } else if (name.startsWith("libmodule-")) {
                    link = new File(modDir, name.substring(3));
                } else if (name.matches("lib.+\\.so\\.[0-9.]+\\.so")) {
                    link = new File(libDir, name.substring(0, name.length() - 3));
                } else {
                    link = new File(libDir, name);
                }
                symlink(f.getAbsolutePath(), link);
            }
        }
        // ANGLE dlopen 别名（virgl 用）
        alias(libDir, "libEGL.so.1", "libEGL_angle.so");
        alias(libDir, "libGLESv2.so.2", "libGLESv2_angle.so");
        alias(libDir, "libGLESv1_CM.so.1", "libGLESv1_CM_angle.so");
        // busybox applet 名（bootstrap 用）
        if (present(BUSYBOX)) {
            for (String applet : new String[]{"sh", "cat", "xz", "gzip", "zstd", "tar",
                    "sed", "rm", "unzip", "mkdir", "ln", "chmod"})
                symlink(new File(binDir, "busybox").getAbsolutePath(), new File(binDir, applet));
        }
        try {
            java.nio.file.Files.write(stamp.toPath(),
                cur.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
        return farmDir();
    }
    private void alias(File dir, String aliasName, String targetName) {
        File target = new File(dir, targetName);
        if (target.exists() || isSymlink(target))
            symlink(target.getAbsolutePath(), new File(dir, aliasName));
    }
    private void symlink(String target, File link) {
        try {
            if (link.exists() || isSymlink(link)) link.delete();
            link.getParentFile().mkdirs();
            android.system.Os.symlink(target, link.getAbsolutePath());
        } catch (Exception ignored) {}
    }
    private boolean isSymlink(File f) {
        try { return android.system.Os.readlink(f.getAbsolutePath()) != null; }
        catch (Exception e) { return false; }
    }

    /**
     * 子进程环境：真名农场解析 NEEDED + proot loader 定位。
     * 统一入口：终端/桌面/组装/诊断共用，取环境前先确保农场链接指向当前
     * nativeLibraryDir（覆盖安装后该目录变化，旧链接失效会导致
     * libtalloc.so.2 not found，v2.0 真机终端即此因）。
     */
    public Map<String, String> execEnv() {
        ensureSymlinkFarm(ctx.getFilesDir());
        Map<String, String> m = new LinkedHashMap<>();
        m.put("LD_LIBRARY_PATH", farmLibDir().getAbsolutePath() + ":" + nativeDir().getAbsolutePath());
        m.put("PATH", farmBinDir().getAbsolutePath() + ":/system/bin");
        m.put("TMPDIR", new File(ctx.getFilesDir(), "tmp").getAbsolutePath());
        m.put("HOME", ctx.getFilesDir().getAbsolutePath());
        if (present(PROOT_LOADER)) m.put("PROOT_LOADER", execPath(PROOT_LOADER));
        if (present(PROOT_LOADER32)) m.put("PROOT_LOADER_32", execPath(PROOT_LOADER32));
        File prootTmp = new File(ctx.getFilesDir(), "proot_tmp");
        prootTmp.mkdirs();
        m.put("PROOT_TMP_DIR", prootTmp.getAbsolutePath());
        return m;
    }
    public ProcessBuilder process(List<String> argv) {
        ensureSymlinkFarm(ctx.getFilesDir());
        ProcessBuilder pb = new ProcessBuilder(argv);
        pb.environment().putAll(execEnv());
        pb.redirectErrorStream(true);
        return pb;
    }
}
