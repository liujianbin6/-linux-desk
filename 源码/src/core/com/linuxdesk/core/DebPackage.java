package com.linuxdesk.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * .deb 包解析（ar 容器）：成员清单（debian-binary / control.tar.* / data.tar.*）、
 * control 字段解析、dpkg status stanza 合成（解包后标 unpacked，交 dpkg --configure -a 配置）。
 * 解压本身由 app 层做（gz 纯 Java，xz/zstd 走 busybox 流），本类只给纯逻辑。
 */
public final class DebPackage {
    private DebPackage() {}

    public static final class Member {
        public String name = "";
        public long offset = 0; // 数据起始偏移（文件内）
        public long size = 0;
    }

    /** 解析 ar 头，返回成员清单；格式不对抛 IOException。 */
    public static List<Member> listMembers(File deb) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(deb, "r")) {
            byte[] magic = new byte[8];
            raf.readFully(magic);
            if (!"!<arch>\n".equals(new String(magic, StandardCharsets.US_ASCII)))
                throw new IOException("不是 .deb 包（ar 魔数不对）：" + deb.getName());
            List<Member> out = new ArrayList<>();
            long pos = 8;
            while (pos + 60 <= raf.length()) {
                raf.seek(pos);
                byte[] hdr = new byte[60];
                raf.readFully(hdr);
                String name = new String(hdr, 0, 16, StandardCharsets.US_ASCII).trim();
                if (name.endsWith("/")) name = name.substring(0, name.length() - 1);
                String sizeText = new String(hdr, 48, 10, StandardCharsets.US_ASCII).trim();
                long size;
                try { size = Long.parseLong(sizeText); }
                catch (NumberFormatException e) { throw new IOException("deb 成员大小损坏：" + deb.getName()); }
                Member m = new Member();
                m.name = name; m.offset = pos + 60; m.size = size;
                out.add(m);
                pos += 60 + size + (size % 2);
            }
            return out;
        }
    }
    public static Member findMember(List<Member> members, String prefix) {
        for (Member m : members) if (m.name.startsWith(prefix)) return m;
        return null;
    }
    /** 成员数据流（调用方负责关闭；限长读取）。 */
    public static InputStream memberStream(File deb, Member m) throws IOException {
        FileInputStream in = new FileInputStream(deb);
        long skipped = 0;
        while (skipped < m.offset) {
            long s = in.skip(m.offset - skipped);
            if (s <= 0) { if (in.read() < 0) break; s = 1; }
            skipped += s;
        }
        return new FilterInputStream(in) {
            private long left = m.size;
            @Override public int read() throws IOException {
                if (left <= 0) return -1;
                int r = super.read();
                if (r >= 0) left--;
                return r;
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (left <= 0) return -1;
                int r = super.read(b, off, (int) Math.min(len, left));
                if (r > 0) left -= r;
                return r;
            }
        };
    }
    /** 压缩方式：gz/xz/zst/none（按成员名后缀）。 */
    public static String compressionOf(String memberName) {
        if (memberName.endsWith(".gz")) return "gz";
        if (memberName.endsWith(".xz")) return "xz";
        if (memberName.endsWith(".zst")) return "zst";
        if (memberName.endsWith(".bz2")) return "bz2";
        if (memberName.endsWith(".lzma")) return "lzma";
        return "none";
    }

    /** 从未压缩 tar 流里读 control 目录文件（control/conffiles/postinst 等），返回 名->内容。 */
    public static Map<String, byte[]> readControlTar(InputStream tar) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        byte[] header = new byte[512];
        String longName = null;
        while (true) {
            int got = readFully(tar, header);
            if (got < 512) break;
            boolean zero = true;
            for (byte b : header) if (b != 0) { zero = false; break; }
            if (zero) break;
            String name = tarStr(header, 0, 100);
            long size = tarOctal(header, 124, 12);
            char type = (char) header[156];
            String prefix = tarStr(header, 345, 155);
            if (!prefix.isEmpty()) name = prefix + "/" + name;
            if (type == 'L') {
                longName = new String(readData(tar, size), StandardCharsets.UTF_8).trim();
                continue;
            }
            if (longName != null) { name = longName; longName = null; }
            byte[] data = readData(tar, size);
            if (type == '0' || type == '\0') {
                String base = name.contains("/") ? name.substring(name.lastIndexOf('/') + 1) : name;
                if (!base.isEmpty()) out.put(base, data);
            }
        }
        return out;
    }
    private static String tarStr(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.UTF_8).trim();
    }
    private static long tarOctal(byte[] b, int off, int len) {
        String s = tarStr(b, off, len).trim();
        if (s.isEmpty()) return 0;
        try { return Long.parseLong(s, 8); } catch (NumberFormatException e) { return 0; }
    }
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
        long left = size;
        byte[] buf = new byte[8192];
        while (left > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (r < 0) throw new EOFException("control.tar 提前结束");
            b.write(buf, 0, r);
            left -= r;
        }
        long pad = ((size + 511) / 512) * 512 - size;
        while (pad > 0) {
            long s = in.skip(pad);
            if (s <= 0) { if (in.read() < 0) break; s = 1; }
            pad -= s;
        }
        return b.toByteArray();
    }

    /** dpkg info 目录要落的文件（control 本体不落，合成进 status）。 */
    public static final String[] INFO_FILES = {
        "conffiles", "md5sums", "preinst", "postinst", "prerm", "postrm",
        "config", "templates", "triggers", "shlibs", "symbols", "diversions"
    };
    public static boolean isMaintainerScript(String name) {
        return name.equals("preinst") || name.equals("postinst") || name.equals("prerm")
            || name.equals("postrm") || name.equals("config");
    }

    /**
     * 合成 dpkg status stanza：control 字段原样保留（去掉索引专有字段），
     * Package 行后插入 Status: install ok unpacked，交 dpkg --configure -a 完成配置。
     * conffiles 字段由 dpkg 自行维护，此处不合成（info/<pkg>.conffiles 已落盘）。
     */
    public static String statusStanza(String controlText) {
        StringBuilder sb = new StringBuilder();
        for (String line : controlText.replace("\r\n", "\n").split("\n")) {
            if (line.startsWith("Filename:") || line.startsWith("Size:")
                || line.startsWith("SHA256:") || line.startsWith("SHA1:")
                || line.startsWith("SHA512:") || line.startsWith("MD5sum:")
                || line.startsWith("Status:")) continue;
            sb.append(line).append('\n');
            if (line.startsWith("Package:"))
                sb.append("Status: install ok unpacked\n");
        }
        return sb.toString().trim();
    }
}
