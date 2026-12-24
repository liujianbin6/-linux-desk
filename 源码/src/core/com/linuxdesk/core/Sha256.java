package com.linuxdesk.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** SHA-256 校验（rootfs/组件/备份必验）。 */
public final class Sha256 {
    private Sha256() {}
    public static String ofBytes(byte[] b) {
        try { return hex(MessageDigest.getInstance("SHA-256").digest(b)); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    public static String ofString(String s) { return ofBytes(s.getBytes(StandardCharsets.UTF_8)); }
    public static String ofFile(File f) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
                byte[] buf = new byte[1 << 16]; int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            return hex(md.digest());
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException(e); }
    }
    public static boolean verifyFile(File f, String expectedHex) throws IOException {
        if (expectedHex == null || expectedHex.trim().length() != 64) return false;
        return ofFile(f).equalsIgnoreCase(expectedHex.trim());
    }
    public static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        return sb.toString();
    }
}
