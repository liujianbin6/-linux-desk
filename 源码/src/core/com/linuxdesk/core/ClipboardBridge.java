package com.linuxdesk.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/**
 * 剪贴板文件桥（借 Local Desktop 文件桥思路重写）：guest 与宿主共用目录
 * ~/.linuxdesk-clipboard/，文本 clip.txt、图片 clip.png，旁带 clip.meta（来源/时间/哈希）。
 * 去重靠内容哈希（自己写的不再回读），32MB 上限，敏感内容（私钥等）拦截不外传。
 */
public final class ClipboardBridge {
    public static final long MAX_BYTES = 32L << 20;
    public static final String DIR_NAME = ".linuxdesk-clipboard";
    private final File dir;
    private String lastHash = "";

    public ClipboardBridge(File guestHome) { this.dir = new File(guestHome, DIR_NAME); }
    public File dir() { return dir; }
    public File textFile() { return new File(dir, "clip.txt"); }
    public File imageFile() { return new File(dir, "clip.png"); }
    private File metaFile() { return new File(dir, "clip.meta"); }

    public static boolean isSensitive(String text) {
        if (text == null) return false;
        return text.contains("-----BEGIN") && text.contains("PRIVATE KEY-----");
    }
    public static boolean withinLimit(long bytes) { return bytes >= 0 && bytes <= MAX_BYTES; }

    /** 宿主 -> guest 写文本。@return 是否真的写入（去重/敏感/超限返回 false）。 */
    public synchronized boolean writeText(String text, String source) throws IOException {
        if (text == null || isSensitive(text)) return false;
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (!withinLimit(bytes.length)) return false;
        String hash = Sha256.ofBytes(bytes);
        if (hash.equals(lastHash) && textFile().isFile()) return false;
        dir.mkdirs();
        Files.write(textFile().toPath(), bytes);
        writeMeta(source, "text", hash);
        lastHash = hash;
        return true;
    }
    /** guest -> 宿主读文本；内容没变返回 null。 */
    public synchronized String readTextIfChanged() throws IOException {
        if (!textFile().isFile() || !withinLimit(textFile().length())) return null;
        byte[] bytes = Files.readAllBytes(textFile().toPath());
        String hash = Sha256.ofBytes(bytes);
        if (hash.equals(lastHash)) return null;
        lastHash = hash;
        String text = new String(bytes, StandardCharsets.UTF_8);
        return isSensitive(text) ? null : text;
    }
    public synchronized boolean writeImagePng(byte[] png, String source) throws IOException {
        if (png == null || !withinLimit(png.length)) return false;
        String hash = Sha256.ofBytes(png);
        if (hash.equals(lastHash) && imageFile().isFile()) return false;
        dir.mkdirs();
        Files.write(imageFile().toPath(), png);
        writeMeta(source, "image", hash);
        lastHash = hash;
        return true;
    }
    public synchronized byte[] readImageIfChanged() throws IOException {
        if (!imageFile().isFile() || !withinLimit(imageFile().length())) return null;
        byte[] bytes = Files.readAllBytes(imageFile().toPath());
        String hash = Sha256.ofBytes(bytes);
        if (hash.equals(lastHash)) return null;
        lastHash = hash;
        return bytes;
    }
    private void writeMeta(String source, String kind, String hash) throws IOException {
        String meta = "source=" + source + "\nkind=" + kind + "\nhash=" + hash
                    + "\ntime=" + System.currentTimeMillis() + "\n";
        Files.write(metaFile().toPath(), meta.getBytes(StandardCharsets.UTF_8));
    }
    /** guest 侧同步脚本（xclip 轮询，桌面启动时后台跑；无 xclip 时静默退出）。 */
    public static String guestSyncScript() {
        return "#!/bin/sh\n"
            + "# Linux桌面 剪贴板同步（guest 侧）\n"
            + "DIR=\"$HOME/" + DIR_NAME + "\"; mkdir -p \"$DIR\"\n"
            + "command -v xclip >/dev/null 2>&1 || exit 0\n"
            + "LAST=\"\"\n"
            + "while true; do\n"
            + "  CUR=$(xclip -selection clipboard -o 2>/dev/null | sha256sum | cut -d' ' -f1)\n"
            + "  if [ -n \"$CUR\" ] && [ \"$CUR\" != \"$LAST\" ]; then\n"
            + "    xclip -selection clipboard -o > \"$DIR/clip.txt\" 2>/dev/null; LAST=\"$CUR\"\n"
            + "  fi\n"
            + "  if [ -f \"$DIR/clip.txt\" ]; then\n"
            + "    FH=$(sha256sum \"$DIR/clip.txt\" | cut -d' ' -f1)\n"
            + "    if [ \"$FH\" != \"$LAST\" ]; then xclip -selection clipboard -i \"$DIR/clip.txt\" 2>/dev/null; LAST=\"$FH\"; fi\n"
            + "  fi\n"
            + "  sleep 1\n"
            + "done\n";
    }
}
