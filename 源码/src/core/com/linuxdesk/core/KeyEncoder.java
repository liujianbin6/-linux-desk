package com.linuxdesk.core;

import java.nio.charset.StandardCharsets;

/** 扩展键栏与特殊键编码：键名 -> 发往 PTY 的字节序列；Ctrl/Alt 修饰变换。 */
public final class KeyEncoder {
    private KeyEncoder() {}
    /** 扩展键栏两行布局（键名即按钮文字）。 */
    public static final String[][] EXTRA_KEYS = {
        {"ESC", "TAB", "CTRL", "ALT", "←", "↑", "↓", "→", "HOME", "END"},
        {"F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "PGUP", "PGDN"},
    };
    public static byte[] encode(String key) {
        switch (key) {
            case "ESC": return b(0x1B);
            case "TAB": return b('\t');
            case "ENTER": return b('\r');
            case "BS": return b(0x7F);
            case "↑": return esc("[A"); case "↓": return esc("[B");
            case "→": return esc("[C"); case "←": return esc("[D");
            case "HOME": return esc("[H"); case "END": return esc("[F");
            case "PGUP": return esc("[5~"); case "PGDN": return esc("[6~");
            case "DEL": return esc("[3~"); case "INS": return esc("[2~");
            case "F1": return esc("OP"); case "F2": return esc("OQ");
            case "F3": return esc("OR"); case "F4": return esc("OS");
            case "F5": return esc("[15~"); case "F6": return esc("[17~");
            case "F7": return esc("[18~"); case "F8": return esc("[19~");
            case "F9": return esc("[20~"); case "F10": return esc("[21~");
            case "F11": return esc("[23~"); case "F12": return esc("[24~");
            default: return key.getBytes(StandardCharsets.UTF_8);
        }
    }
    /** Ctrl+字母 -> 控制码（Ctrl+C=3 等）；非字母返回原字节。 */
    public static byte[] withCtrl(String text) {
        if (text == null || text.isEmpty()) return new byte[0];
        char c = Character.toUpperCase(text.charAt(0));
        if (c >= 'A' && c <= 'Z') return b(c - 'A' + 1);
        if (c == '[') return b(0x1B);
        if (c == '\\') return b(0x1C);
        if (c == ']') return b(0x1D);
        if (c == ' ') return b(0);
        return text.getBytes(StandardCharsets.UTF_8);
    }
    /** Alt+键 -> ESC 前缀。 */
    public static byte[] withAlt(byte[] base) {
        byte[] out = new byte[base.length + 1];
        out[0] = 0x1B;
        System.arraycopy(base, 0, out, 1, base.length);
        return out;
    }
    private static byte[] b(int v) { return new byte[]{(byte) v}; }
    private static byte[] esc(String tail) { return ("\u001B" + tail).getBytes(StandardCharsets.UTF_8); }
}
