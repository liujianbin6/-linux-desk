package com.linuxdesk.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/**
 * 安全解包（自研，借 Andronix 解包器思路重写）：
 * - 防 symlink 穿越：条目路径规范化后必须落在目标根内；已解出的符号链接目录
 *   若指向根外，后续经它写入的条目一律拒绝；符号链接本身只允许相对且解析后在根内，
 *   绝对链接改写为相对（rootfs 可搬移）。
 * - 硬链接转复制：目标在根内且已存在则复制内容，不建硬链接。
 * - 设备/ fifo 等特殊文件跳过并记录（免 Root 建不了，proot 假 /dev 顶上）。
 * 支持 tar / tar.gz 纯 Java；tar.xz / tar.zst 由上层 native tar/busybox 解流后
 * 或先转 tar 再进本类（接口见 app 层 NativeBridge），路径校验规则一致。
 */
public final class SafeExtract {
    private SafeExtract() {}

    public interface Progress { void onEntry(String name, long doneBytes, long totalBytes); }

    public static final class Report {
        public int files, dirs, symlinks, hardlinkCopies, skipped;
        public long bytes;
        public final List<String> rejected = new ArrayList<>();
        public String describe() {
            return "解出文件 " + files + " 个、目录 " + dirs + " 个、符号链接 " + symlinks
                 + " 个、硬链接转复制 " + hardlinkCopies + " 个、跳过特殊文件 " + skipped
                 + " 个、拒绝危险路径 " + rejected.size() + " 个，共 "
                 + DownloadPlan.Progress.humanBytes(bytes);
        }
    }

    /** 路径是否安全落在根内（纯逻辑，可测）。返回规范化相对路径，危险返回 null。 */
    public static String safeRelative(String entryName) {
        if (entryName == null || entryName.isEmpty()) return null;
        String n = entryName.replace('\\', '/');
        if (n.startsWith("/") || n.matches("^[A-Za-z]:.*")) return null;
        Deque<String> parts = new ArrayDeque<>();
        for (String seg : n.split("/")) {
            if (seg.isEmpty() || seg.equals(".")) continue;
            if (seg.equals("..")) {
                if (parts.isEmpty()) return null; // 穿越到根外
                parts.removeLast();
            } else parts.addLast(seg);
        }
        if (parts.isEmpty()) return "";
        return String.join("/", parts);
    }

    /**
     * 符号链接目标是否安全：相对目标按链接所在目录解析后须在根内；
     * 绝对目标视为 rootfs 内绝对路径，改写为相对（返回改写值），
     * 含 .. 穿越根外的返回 null。
     */
    public static String safeSymlinkTarget(String linkRelPath, String target) {
        if (target == null || target.isEmpty()) return null;
        String t = target.replace('\\', '/');
        String dir = linkRelPath.contains("/") ? linkRelPath.substring(0, linkRelPath.lastIndexOf('/')) : "";
        if (t.startsWith("/")) {
            String inner = safeRelative(t.substring(1));
            if (inner == null) return null;
            // 改写为相对：从链接目录回到根再进 inner
            int depth = dir.isEmpty() ? 0 : dir.split("/").length;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < depth; i++) sb.append("../");
            sb.append(inner);
            return sb.length() == 0 ? "." : sb.toString();
        }
        String joined = dir.isEmpty() ? t : dir + "/" + t;
        return safeRelative(joined) == null ? null : t;
    }

    public static Report extractTarGz(File archive, File destRoot, Progress progress) throws IOException {
        try (InputStream in = new GZIPInputStream(new BufferedInputStream(new FileInputStream(archive)))) {
            return extractTar(in, destRoot, archive.length(), progress);
        }
    }
    public static Report extractTar(File archive, File destRoot, Progress progress) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(archive))) {
            return extractTar(in, destRoot, archive.length(), progress);
        }
    }

    public static Report extractTar(InputStream in, File destRoot, long totalBytes, Progress progress) throws IOException {
        Report rep = new Report();
        Path root = destRoot.toPath().toAbsolutePath().normalize();
        Files.createDirectories(root);
        // 记录已建的符号链接（相对路径 -> 解析后相对路径），防经链接目录穿越
        Map<String, String> linkDirs = new HashMap<>();
        byte[] header = new byte[512];
        String longName = null, longLink = null;
        long consumed = 0;
        while (true) {
            int got = readFully(in, header);
            if (got < 512) break;
            consumed += 512;
            if (isZeroBlock(header)) break;
            String name = str(header, 0, 100);
            long size = octal(header, 124, 12);
            int mode = (int) octal(header, 100, 8);
            char type = (char) header[156];
            String link = str(header, 157, 100);
            String prefix = str(header, 345, 155);
            if (!prefix.isEmpty()) name = prefix + "/" + name;
            // pax 扩展头
            if (type == 'x' || type == 'g') {
                byte[] data = readData(in, size); consumed += padded(size);
                Map<String, String> pax = parsePax(data);
                if (pax.containsKey("path")) longName = pax.get("path");
                if (pax.containsKey("linkpath")) longLink = pax.get("linkpath");
                continue;
            }
            if (type == 'L') { longName = new String(readData(in, size), StandardCharsets.UTF_8).trim(); consumed += padded(size); continue; }
            if (type == 'K') { longLink = new String(readData(in, size), StandardCharsets.UTF_8).trim(); consumed += padded(size); continue; }
            if (longName != null) { name = longName; longName = null; }
            if (longLink != null) { link = longLink; longLink = null; }

            String rel = safeRelative(name);
            if (rel == null) {
                rep.rejected.add(name);
                skipData(in, size); consumed += padded(size);
                continue;
            }
            if (rel.isEmpty()) { skipData(in, size); consumed += padded(size); continue; }
            // 经符号链接目录穿越检查：任一祖先是已记录链接且解析出根外 -> 拒绝
            if (escapesViaLink(rel, linkDirs)) {
                rep.rejected.add(name + "（经符号链接穿越）");
                skipData(in, size); consumed += padded(size);
                continue;
            }
            Path target = root.resolve(rel).normalize();
            if (!target.startsWith(root)) {
                rep.rejected.add(name);
                skipData(in, size); consumed += padded(size);
                continue;
            }
            switch (type) {
                case '5': // 目录
                    Files.createDirectories(target);
                    rep.dirs++;
                    skipData(in, size); consumed += padded(size);
                    break;
                case '2': { // 符号链接
                    String safe = safeSymlinkTarget(rel, link);
                    skipData(in, size); consumed += padded(size);
                    if (safe == null) { rep.rejected.add(name + " -> " + link); break; }
                    Files.createDirectories(target.getParent());
                    Files.deleteIfExists(target);
                    try {
                        Files.createSymbolicLink(target, Paths.get(safe));
                        rep.symlinks++;
                        String resolved = safeRelative(joinDir(rel, safe));
                        if (resolved != null) linkDirs.put(rel, resolved);
                    } catch (IOException | UnsupportedOperationException e) {
                        rep.skipped++; // 文件系统不支持符号链接时记录，不中断
                    }
                    break;
                }
                case '1': { // 硬链接转复制
                    skipData(in, size); consumed += padded(size);
                    String srcRel = safeRelative(link);
                    if (srcRel == null) { rep.rejected.add(name + " 硬链接-> " + link); break; }
                    Path src = root.resolve(srcRel).normalize();
                    if (!src.startsWith(root) || !Files.isRegularFile(src)) { rep.skipped++; break; }
                    Files.createDirectories(target.getParent());
                    Files.copy(src, target, StandardCopyOption.REPLACE_EXISTING);
                    rep.hardlinkCopies++; rep.files++;
                    break;
                }
                case '0': case '\0': { // 普通文件
                    Files.createDirectories(target.getParent());
                    if (Files.isSymbolicLink(target)) Files.delete(target);
                    try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(target))) {
                        copyN(in, out, size);
                    }
                    skipPadding(in, size);
                    consumed += padded(size);
                    rep.files++; rep.bytes += size;
                    if (mode != 0) setMode(target, mode);
                    break;
                }
                default: // 设备/fifo 等特殊文件：跳过
                    rep.skipped++;
                    skipData(in, size); consumed += padded(size);
            }
            if (progress != null) progress.onEntry(rel, consumed, totalBytes);
        }
        return rep;
    }

    private static String joinDir(String rel, String target) {
        if (target.startsWith("/")) return target.substring(1);
        String dir = rel.contains("/") ? rel.substring(0, rel.lastIndexOf('/')) : "";
        return dir.isEmpty() ? target : dir + "/" + target;
    }
    private static boolean escapesViaLink(String rel, Map<String, String> linkDirs) {
        String[] segs = rel.split("/");
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < segs.length - 1; i++) {
            if (cur.length() > 0) cur.append('/');
            cur.append(segs[i]);
            String resolved = linkDirs.get(cur.toString());
            if (resolved != null && safeRelative(resolved) == null) return true;
        }
        return false;
    }
    private static void setMode(Path p, int mode) {
        try {
            Set<java.nio.file.attribute.PosixFilePermission> perms = new HashSet<>();
            java.nio.file.attribute.PosixFilePermission[] all = java.nio.file.attribute.PosixFilePermission.values();
            int[] bits = {0400, 0200, 0100, 0040, 0020, 0010, 0004, 0002, 0001};
            for (int i = 0; i < bits.length; i++) if ((mode & bits[i]) != 0) perms.add(all[i]);
            Files.setPosixFilePermissions(p, perms);
        } catch (Exception ignored) { /* 非 POSIX 文件系统忽略 */ }
    }
    private static Map<String, String> parsePax(byte[] data) {
        Map<String, String> m = new HashMap<>();
        String s = new String(data, StandardCharsets.UTF_8);
        int i = 0;
        while (i < s.length()) {
            int sp = s.indexOf(' ', i);
            if (sp < 0) break;
            int len;
            try { len = Integer.parseInt(s.substring(i, sp)); } catch (Exception e) { break; }
            if (len <= 0 || i + len > s.length()) break;
            String rec = s.substring(sp + 1, i + len).trim();
            int eq = rec.indexOf('=');
            if (eq > 0) m.put(rec.substring(0, eq), rec.substring(eq + 1));
            i += len;
        }
        return m;
    }
    private static boolean isZeroBlock(byte[] b) { for (byte x : b) if (x != 0) return false; return true; }
    private static String str(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.UTF_8).trim();
    }
    private static long octal(byte[] b, int off, int len) {
        // GNU base-256 大文件编码
        if ((b[off] & 0x80) != 0) {
            long v = b[off] & 0x7F;
            for (int i = off + 1; i < off + len; i++) v = (v << 8) | (b[i] & 0xFF);
            return v;
        }
        String s = str(b, off, len).trim();
        if (s.isEmpty()) return 0;
        try { return Long.parseLong(s, 8); } catch (NumberFormatException e) { return 0; }
    }
    private static long padded(long size) { return ((size + 511) / 512) * 512; }
    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int n = 0;
        while (n < buf.length) {
            int r = in.read(buf, n, buf.length - n);
            if (r < 0) break;
            n += r;
        }
        return n;
    }
    private static byte[] readData(InputStream in, long size) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        copyN(in, b, size);
        skipPadding(in, size);
        return b.toByteArray();
    }
    private static void copyN(InputStream in, OutputStream out, long n) throws IOException {
        byte[] buf = new byte[1 << 16];
        long left = n;
        while (left > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (r < 0) throw new EOFException("压缩包提前结束");
            out.write(buf, 0, r);
            left -= r;
        }
    }
    private static void skipData(InputStream in, long size) throws IOException {
        copyN(in, new OutputStream() { public void write(int b) {} public void write(byte[] b, int o, int l) {} }, size);
        skipPadding(in, size);
    }
    private static void skipPadding(InputStream in, long size) throws IOException {
        long pad = padded(size) - size;
        while (pad > 0) {
            long skipped = in.skip(pad);
            if (skipped <= 0) { if (in.read() < 0) break; skipped = 1; }
            pad -= skipped;
        }
    }
}
