package com.linuxdesk.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/**
 * 多容器管理逻辑：容器目录布局、列表扫描、导入导出配置、占用统计。
 * 布局：<base>/containers/<name>/rootfs、<base>/containers/<name>/container.yaml、
 *       <base>/public（跨容器共享）、<base>/backups。
 */
public final class ContainerOps {
    private ContainerOps() {}
    public static File containersDir(File base) { return new File(base, "containers"); }
    public static File containerDir(File base, String name) { return new File(containersDir(base), name); }
    public static File rootfsDir(File base, String name) { return new File(containerDir(base, name), "rootfs"); }
    public static File configFile(File base, String name) { return new File(containerDir(base, name), "container.yaml"); }
    public static File publicDir(File base) { return new File(base, "public"); }
    public static File backupsDir(File base) { return new File(base, "backups"); }
    public static File stateFile(File base, String name) { return new File(containerDir(base, name), "setup.state"); }

    /**
     * 已安装判定只查固定路径，禁止为状态渲染遍历 rootfs。
     * rootfs 内含指向共享存储的链接和 guest 权限目录，递归遍历会抛
     * UncheckedIOException/AccessDenied 并阻塞或崩掉主页。
     */
    public static boolean isInstalled(File base, String name) {
        File rootfs = rootfsDir(base, name);
        return new File(rootfs, "bin/bash").exists() || new File(rootfs, "usr/bin/bash").exists();
    }

    /** 配置完成判定同样只查固定标记文件，不递归。 */
    public static boolean isConfigured(File base, String name) {
        return new File(rootfsDir(base, name), "etc/linuxdesk-configured").isFile();
    }

    public static List<ContainerConfig> list(File base) {
        List<ContainerConfig> out = new ArrayList<>();
        File dir = containersDir(base);
        File[] kids = dir.listFiles();
        if (kids != null) {
            Arrays.sort(kids, Comparator.comparing(File::getName));
            for (File k : kids) {
                if (!k.isDirectory()) continue;
                File cfg = configFile(base, k.getName());
                ContainerConfig c;
                if (cfg.isFile()) {
                    try { c = ContainerConfig.parse(new String(Settings.readAll(cfg), StandardCharsets.UTF_8)); }
                    catch (IOException e) { c = new ContainerConfig(); c.name = k.getName(); }
                } else { c = new ContainerConfig(); c.name = k.getName(); c.title = k.getName(); }
                out.add(c);
            }
        }
        return out;
    }

    public static void saveConfig(File base, ContainerConfig c) throws IOException {
        File f = configFile(base, c.name);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), c.serialize().getBytes(StandardCharsets.UTF_8));
    }
    /** 导出配置为可分享文本；导入时校验后落盘。 */
    public static String exportConfig(ContainerConfig c) { return c.serialize(); }
    public static ContainerConfig importConfig(File base, String yamlText) throws IOException {
        ContainerConfig c = ContainerConfig.parse(yamlText);
        List<String> problems = c.problems();
        if (!problems.isEmpty()) throw new IOException("容器配置不合法：" + String.join("；", problems));
        saveConfig(base, c);
        return c;
    }

    /**
     * 目录占用统计：不跟随符号链接；无权限/竞态消失的条目跳过。
     * Files.walk 的迭代失败会以 UncheckedIOException 逃逸（真机 home/user/Android
     * AccessDenied 崩主页），故统一用 walkFileTree + visitFileFailed 防御。
     * 调用方仍应在后台线程执行，避免大 rootfs 阻塞渲染。
     */
    public static long dirSize(File dir) {
        if (dir == null) return 0;
        Path root = dir.toPath();
        final long[] total = {0};
        try {
            if (Files.isSymbolicLink(root) || !Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return 0;
            if (Files.isRegularFile(root, LinkOption.NOFOLLOW_LINKS)) {
                try { return Files.size(root); } catch (IOException | RuntimeException ignored) { return 0; }
            }
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult visitFile(Path p, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile() && !attrs.isSymbolicLink()) total[0] += attrs.size();
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path p, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult postVisitDirectory(Path p, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException | RuntimeException ignored) {
            // 统计失败只影响占用数字，绝不向渲染层抛错。
        }
        return total[0];
    }

    /**
     * 递归删除：不跟随符号链接（链接只删本体，不碰目标）；无权限条目跳过，
     * 不让 UncheckedIOException 逃逸。删除不彻底时由调用方按目录仍存在提示。
     */
    public static void deleteRecursively(File f) throws IOException {
        if (f == null) return;
        Path root = f.toPath();
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            Files.deleteIfExists(root);
            return;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult visitFile(Path p, BasicFileAttributes attrs) {
                    try { Files.deleteIfExists(p); } catch (IOException | RuntimeException ignored) {}
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFileFailed(Path p, IOException exc) {
                    // 无权限目录不深入；尝试删条目本体，失败跳过。
                    try { Files.deleteIfExists(p); } catch (IOException | RuntimeException ignored) {}
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult postVisitDirectory(Path p, IOException exc) {
                    try { Files.deleteIfExists(p); } catch (IOException | RuntimeException ignored) {}
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException | RuntimeException ignored) {
            // 与旧行为一致：尽力删除，不因单个无权限条目中断整棵树。
        }
    }
    /** 新容器名校验 + 不重名。 */
    public static String validateNewName(File base, String name) {
        if (name == null || !name.matches("[a-z0-9][a-z0-9_-]*"))
            return "名字只能用小写字母、数字、-、_，且以字母或数字开头";
        if (containerDir(base, name).exists()) return "已经有同名容器了";
        return null;
    }
}
