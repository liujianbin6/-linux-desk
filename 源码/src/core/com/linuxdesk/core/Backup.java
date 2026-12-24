package com.linuxdesk.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/**
 * 容器备份/恢复/重置：tar.gz 打包（自研 ustar 写入）+ manifest + sha256 校验。
 * 备份包内含 linuxdesk-backup.properties（容器名/版本/时间/文件数），恢复先验 sha 再安全解包。
 * 符号链接按链接打包（相对目标），特殊文件跳过，缓存目录可排除。
 */
public final class Backup {
    private Backup() {}
    public interface Progress { void onFile(String rel, long done, long total); }

    public static final String MANIFEST_NAME = "linuxdesk-backup.properties";
    public static final Set<String> DEFAULT_EXCLUDES = new HashSet<>(Arrays.asList(
        "var/cache/apt/archives", "tmp", "root/.cache", "home/user/.cache"));

    public static final class Result {
        public File archive; public String sha256; public int files; public long bytes;
        public String describe() {
            return "备份完成：" + archive.getName() + "（" + DownloadPlan.Progress.humanBytes(archive.length())
                 + "，" + files + " 个文件）\nsha256：" + sha256;
        }
    }

    public static Result create(File containerRoot, File outArchive, String containerName,
                                String version, Progress progress) throws IOException {
        List<Path> entries = new ArrayList<>();
        Path root = containerRoot.toPath();
        // 不跟随符号链接；无权限/竞态消失条目跳过，避免 Files.walk 迭代期
        // UncheckedIOException（AccessDenied）逃逸。链接本体仍按链接打包。
        Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult preVisitDirectory(Path p, BasicFileAttributes attrs) {
                if (p.equals(root)) return FileVisitResult.CONTINUE;
                String rel = root.relativize(p).toString().replace('\\', '/');
                for (String ex : DEFAULT_EXCLUDES)
                    if (rel.equals(ex) || rel.startsWith(ex + "/")) return FileVisitResult.SKIP_SUBTREE;
                entries.add(p);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path p, BasicFileAttributes attrs) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                for (String ex : DEFAULT_EXCLUDES)
                    if (rel.equals(ex) || rel.startsWith(ex + "/")) return FileVisitResult.CONTINUE;
                entries.add(p);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFileFailed(Path p, IOException exc) {
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path p, IOException exc) {
                return FileVisitResult.CONTINUE;
            }
        });
        entries.sort(Comparator.comparing(p -> root.relativize(p).toString()));
        long total = 0;
        for (Path p : entries) if (Files.isRegularFile(p) && !Files.isSymbolicLink(p)) total += Files.size(p);

        File parent = outArchive.getParentFile(); if (parent != null) parent.mkdirs();
        Result r = new Result(); r.archive = outArchive;
        long done = 0;
        try (OutputStream fos = new BufferedOutputStream(new FileOutputStream(outArchive));
             GZIPOutputStream gz = new GZIPOutputStream(fos)) {
            String manifest = "container=" + containerName + "\nversion=" + version
                + "\ncreated=" + System.currentTimeMillis() + "\nformat=1\n";
            writeEntry(gz, MANIFEST_NAME, manifest.getBytes(StandardCharsets.UTF_8), 0644, '0', null);
            for (Path p : entries) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                if (Files.isSymbolicLink(p)) {
                    String target = Files.readSymbolicLink(p).toString();
                    // 绝对链接改相对保证可搬移
                    String safe = SafeExtract.safeSymlinkTarget(rel, target);
                    if (safe != null) writeEntry(gz, rel, new byte[0], 0777, '2', safe);
                } else if (Files.isDirectory(p)) {
                    writeEntry(gz, rel + "/", new byte[0], 0755, '5', null);
                } else if (Files.isRegularFile(p)) {
                    long size = Files.size(p);
                    writeHeader(gz, rel, size, modeOf(p), '0', null);
                    try (InputStream in = new BufferedInputStream(Files.newInputStream(p))) {
                        byte[] buf = new byte[1 << 16]; int n;
                        while ((n = in.read(buf)) > 0) gz.write(buf, 0, n);
                    }
                    writePadding(gz, size);
                    r.files++; r.bytes += size; done += size;
                    if (progress != null) progress.onFile(rel, done, total);
                }
            }
            gz.write(new byte[1024]); // tar 结束双零块
        }
        r.sha256 = Sha256.ofFile(outArchive);
        // sha256 旁车文件
        try (OutputStream o = new FileOutputStream(new File(outArchive.getPath() + ".sha256"))) {
            o.write((r.sha256 + "  " + outArchive.getName() + "\n").getBytes(StandardCharsets.UTF_8));
        }
        return r;
    }

    /** 恢复：先验 sha256（旁车或传入），再安全解包到目标目录。返回解包报告。 */
    public static SafeExtract.Report restore(File archive, String expectedSha256, File destRoot,
                                             SafeExtract.Progress progress) throws IOException {
        String expected = expectedSha256;
        if (expected == null) {
            File sidecar = new File(archive.getPath() + ".sha256");
            if (sidecar.isFile()) {
                String text = new String(Settings.readAll(sidecar), StandardCharsets.UTF_8).trim();
                expected = text.split("\\s+")[0];
            }
        }
        if (expected != null && !Sha256.verifyFile(archive, expected))
            throw new IOException("备份包 sha256 校验失败，文件可能损坏，已停止恢复");
        return SafeExtract.extractTarGz(archive, destRoot, progress);
    }

    /** 重置计划：保留什么、删什么（纯逻辑，执行在 app 层且需二次确认）。 */
    public static List<String> resetPlan(String containerName) {
        return Arrays.asList(
            "将删除容器「" + containerName + "」的全部系统文件和个人文件",
            "备份包和 public 共享目录不会被删",
            "删除后重新走首启引导下载系统（约几百 MB）",
            "此操作不可撤销，建议先备份");
    }

    private static int modeOf(Path p) {
        try {
            Set<java.nio.file.attribute.PosixFilePermission> perms = Files.getPosixFilePermissions(p);
            int mode = 0;
            java.nio.file.attribute.PosixFilePermission[] all = java.nio.file.attribute.PosixFilePermission.values();
            int[] bits = {0400, 0200, 0100, 0040, 0020, 0010, 0004, 0002, 0001};
            for (int i = 0; i < bits.length; i++) if (perms.contains(all[i])) mode |= bits[i];
            return mode == 0 ? 0644 : mode;
        } catch (Exception e) { return 0644; }
    }
    private static void writeEntry(OutputStream out, String name, byte[] data, int mode, char type, String link) throws IOException {
        writeHeader(out, name, data.length, mode, type, link);
        out.write(data);
        writePadding(out, data.length);
    }
    private static void writeHeader(OutputStream out, String name, long size, int mode, char type, String link) throws IOException {
        byte[] h = new byte[512];
        String prefix = "";
        String shortName = name;
        if (name.getBytes(StandardCharsets.UTF_8).length > 100) {
            int cut = name.lastIndexOf('/', name.length() - 2);
            // 找能让两段都放下的切分点
            for (int i = name.length() - 1; i > 0; i--) {
                if (name.charAt(i) == '/') {
                    String pre = name.substring(0, i), rest = name.substring(i + 1);
                    if (pre.getBytes(StandardCharsets.UTF_8).length <= 155
                            && rest.getBytes(StandardCharsets.UTF_8).length <= 100) {
                        prefix = pre; shortName = rest; cut = i; break;
                    }
                }
            }
            if (prefix.isEmpty()) throw new IOException("路径太长无法打包：" + name);
        }
        putStr(h, 0, 100, shortName);
        putOctal(h, 100, 8, mode);
        putOctal(h, 108, 8, 1000);
        putOctal(h, 116, 8, 1000);
        putOctal(h, 124, 12, size);
        putOctal(h, 136, 12, System.currentTimeMillis() / 1000);
        Arrays.fill(h, 148, 156, (byte) ' ');
        h[156] = (byte) type;
        if (link != null) putStr(h, 157, 100, link);
        putStr(h, 257, 6, "ustar");
        h[263] = '0'; h[264] = '0';
        putStr(h, 265, 32, "user");
        putStr(h, 297, 32, "user");
        if (!prefix.isEmpty()) putStr(h, 345, 155, prefix);
        long sum = 0; for (byte b : h) sum += b & 0xFF;
        String chk = String.format(Locale.ROOT, "%06o", sum);
        putStr(h, 148, 7, chk);
        h[155] = ' ';
        out.write(h);
    }
    private static void putStr(byte[] h, int off, int len, String v) {
        byte[] b = v.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(b, 0, h, off, Math.min(len, b.length));
    }
    private static void putOctal(byte[] h, int off, int len, long v) {
        String s = String.format(Locale.ROOT, "%0" + (len - 1) + "o", v);
        putStr(h, off, len - 1, s);
        h[off + len - 1] = 0;
    }
    private static void writePadding(OutputStream out, long size) throws IOException {
        long pad = ((size + 511) / 512) * 512 - size;
        if (pad > 0) out.write(new byte[(int) pad]);
    }
}
