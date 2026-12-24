package com.linuxdesk.core;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 终端屏幕模型 + VT/ANSI 解析（纯 Java，可测）：字符网格、SGR 颜色（16/256/真彩）、
 * 光标移动、擦除、滚动区域、备用屏幕、回滚缓冲、OSC 52 剪贴板、文本选择提取。
 * 宽字符（CJK）占两格。安卓层只负责把网格画到 Canvas 并转发输入。
 */
public final class TerminalScreen {
    public static final class Cell {
        public char ch = ' ';
        public int fg = -1, bg = -1; // -1 默认；0-255 调色板；>=0x1000000 真彩 RGB
        public boolean bold, underline, inverse, wideTail;
        Cell copy() { Cell c = new Cell(); c.ch = ch; c.fg = fg; c.bg = bg; c.bold = bold; c.underline = underline; c.inverse = inverse; c.wideTail = wideTail; return c; }
        void reset() { ch = ' '; fg = -1; bg = -1; bold = underline = inverse = wideTail = false; }
    }
    public interface ClipboardSink { void onOsc52(String text); }
    public ClipboardSink clipboardSink;
    public String title = "";

    private int cols, rows;
    private Cell[][] grid;
    private Cell[][] altGrid;
    private boolean altActive = false;
    private int cx, cy, savedX, savedY;
    private int scrollTop, scrollBottom;
    private int curFg = -1, curBg = -1;
    private boolean curBold, curUnderline, curInverse;
    private boolean cursorVisible = true;
    private final Deque<Cell[]> scrollback = new ArrayDeque<>();
    private static final int MAX_SCROLLBACK = 2000;

    // 解析状态
    private enum State { GROUND, ESC, CSI, OSC, CHARSET }
    private State state = State.GROUND;
    private final StringBuilder csiBuf = new StringBuilder();
    private final StringBuilder oscBuf = new StringBuilder();
    private boolean escIntermediate = false;

    public TerminalScreen(int cols, int rows) { resize(cols, rows); }

    public int cols() { return cols; }
    public int rows() { return rows; }
    public int cursorX() { return cx; }
    public int cursorY() { return cy; }
    public boolean cursorVisible() { return cursorVisible; }
    public boolean altActive() { return altActive; }
    public int scrollbackSize() { return scrollback.size(); }
    public Cell cellAt(int x, int y) { return grid[y][x]; }
    public List<Cell[]> scrollbackLines() { return new ArrayList<>(scrollback); }

    public synchronized void resize(int newCols, int newRows) {
        newCols = Math.max(10, newCols); newRows = Math.max(2, newRows);
        Cell[][] ng = newGrid(newCols, newRows);
        if (grid != null) {
            for (int y = 0; y < Math.min(rows, newRows); y++)
                for (int x = 0; x < Math.min(cols, newCols); x++) ng[y][x] = grid[y][x];
        }
        grid = ng; cols = newCols; rows = newRows;
        if (altGrid != null) altGrid = newGrid(newCols, newRows);
        cx = Math.min(cx, cols - 1); cy = Math.min(cy, rows - 1);
        scrollTop = 0; scrollBottom = rows - 1;
    }
    private Cell[][] newGrid(int c, int r) {
        Cell[][] g = new Cell[r][c];
        for (int y = 0; y < r; y++) for (int x = 0; x < c; x++) g[y][x] = new Cell();
        return g;
    }

    public synchronized void feed(byte[] bytes, int off, int len) {
        feed(new String(bytes, off, len, StandardCharsets.UTF_8));
    }
    public synchronized void feed(String s) {
        for (int i = 0; i < s.length(); i++) feedChar(s.charAt(i));
    }

    private void feedChar(char ch) {
        switch (state) {
            case ESC:
                state = State.GROUND;
                switch (ch) {
                    case '[': state = State.CSI; csiBuf.setLength(0); return;
                    case ']': state = State.OSC; oscBuf.setLength(0); return;
                    case '(': case ')': case '*': case '+': state = State.CHARSET; return;
                    case '7': savedX = cx; savedY = cy; return;
                    case '8': cx = clamp(savedX, cols); cy = clamp(savedY, rows); return;
                    case 'M': reverseIndex(); return;
                    case 'D': lineFeed(); return;
                    case 'E': cx = 0; lineFeed(); return;
                    case 'c': fullReset(); return;
                    case '=': case '>': return; // 应用键盘模式，忽略
                    default: return;
                }
            case CHARSET:
                state = State.GROUND; return;
            case CSI:
                if (ch >= 0x40 && ch <= 0x7E) { handleCsi(ch, csiBuf.toString()); state = State.GROUND; }
                else csiBuf.append(ch);
                return;
            case OSC:
                if (ch == 0x07) { handleOsc(oscBuf.toString()); state = State.GROUND; }
                else if (ch == 0x1B) { /* 等待 \ 终止，简化：直接结束 */ handleOsc(oscBuf.toString()); state = State.ESC; }
                else oscBuf.append(ch);
                return;
            default: // GROUND
                switch (ch) {
                    case 0x1B: state = State.ESC; return;
                    case '\r': cx = 0; return;
                    case '\n': case 0x0B: case 0x0C: lineFeed(); return;
                    case '\b': if (cx > 0) cx--; return;
                    case '\t': cx = Math.min(cols - 1, (cx / 8 + 1) * 8); return;
                    case 0x07: return;
                    default:
                        if (ch >= 0x20) putChar(ch);
                }
        }
    }

    private void putChar(char ch) {
        int w = isWide(ch) ? 2 : 1;
        if (cx + w > cols) { cx = 0; lineFeed(); }
        Cell c = grid[cy][cx];
        c.ch = ch; c.fg = curFg; c.bg = curBg; c.bold = curBold; c.underline = curUnderline; c.inverse = curInverse; c.wideTail = false;
        if (w == 2 && cx + 1 < cols) {
            Cell tail = grid[cy][cx + 1];
            tail.ch = ' '; tail.wideTail = true; tail.fg = curFg; tail.bg = curBg;
        }
        cx += w;
        if (cx >= cols) { cx = 0; lineFeed(); }
    }
    public static boolean isWide(char ch) {
        return (ch >= 0x1100 && ch <= 0x115F) || (ch >= 0x2E80 && ch <= 0xA4CF)
            || (ch >= 0xAC00 && ch <= 0xD7A3) || (ch >= 0xF900 && ch <= 0xFAFF)
            || (ch >= 0xFE30 && ch <= 0xFE6F) || (ch >= 0xFF00 && ch <= 0xFF60);
    }

    private void lineFeed() {
        if (cy == scrollBottom) scrollUp(1);
        else if (cy < rows - 1) cy++;
    }
    private void reverseIndex() {
        if (cy == scrollTop) scrollDown(1);
        else if (cy > 0) cy--;
    }
    private void scrollUp(int n) {
        for (int i = 0; i < n; i++) {
            if (!altActive && scrollTop == 0) {
                scrollback.addLast(grid[0]);
                while (scrollback.size() > MAX_SCROLLBACK) scrollback.removeFirst();
            }
            for (int y = scrollTop; y < scrollBottom; y++) grid[y] = grid[y + 1];
            grid[scrollBottom] = newRow();
        }
    }
    private void scrollDown(int n) {
        for (int i = 0; i < n; i++) {
            for (int y = scrollBottom; y > scrollTop; y--) grid[y] = grid[y - 1];
            grid[scrollTop] = newRow();
        }
    }
    private Cell[] newRow() {
        Cell[] r = new Cell[cols];
        for (int x = 0; x < cols; x++) r[x] = new Cell();
        return r;
    }
    private void fullReset() {
        grid = newGrid(cols, rows); cx = cy = 0;
        curFg = curBg = -1; curBold = curUnderline = curInverse = false;
        scrollTop = 0; scrollBottom = rows - 1; cursorVisible = true;
        if (altActive) { altActive = false; altGrid = null; }
    }
    private static int clamp(int v, int limit) { return Math.max(0, Math.min(limit - 1, v)); }

    private void handleOsc(String osc) {
        int semi = osc.indexOf(';');
        if (semi < 0) return;
        String code = osc.substring(0, semi), rest = osc.substring(semi + 1);
        if (code.equals("0") || code.equals("1") || code.equals("2")) title = rest;
        else if (code.equals("52")) {
            int semi2 = rest.indexOf(';');
            if (semi2 >= 0 && clipboardSink != null) {
                try {
                    String text = new String(Base64.getDecoder().decode(rest.substring(semi2 + 1)), StandardCharsets.UTF_8);
                    clipboardSink.onOsc52(text);
                } catch (Exception ignored) {}
            }
        }
    }

    private void handleCsi(char fin, String params) {
        boolean priv = params.startsWith("?");
        String p = priv ? params.substring(1) : params;
        String[] parts = p.isEmpty() ? new String[0] : p.split(";", -1);
        java.util.function.IntFunction<Integer> arg = i -> {
            if (i >= parts.length || parts[i].isEmpty()) return 0;
            try { return Integer.parseInt(parts[i]); } catch (Exception e) { return 0; }
        };
        int n = Math.max(1, arg.apply(0));
        switch (fin) {
            case 'A': cy = Math.max(scrollTop, cy - n); break;
            case 'B': cy = Math.min(scrollBottom, cy + n); break;
            case 'C': case 'a': cx = Math.min(cols - 1, cx + n); break;
            case 'D': cx = Math.max(0, cx - n); break;
            case 'E': cy = Math.min(rows - 1, cy + n); cx = 0; break;
            case 'F': cy = Math.max(0, cy - n); cx = 0; break;
            case 'G': case '`': cx = clamp(arg.apply(0) - 1, cols); break;
            case 'd': cy = clamp(arg.apply(0) - 1, rows); break;
            case 'H': case 'f':
                cy = clamp(arg.apply(0) - 1, rows);
                cx = clamp((parts.length > 1 ? arg.apply(1) : 1) - 1, cols);
                break;
            case 'J': eraseDisplay(arg.apply(0)); break;
            case 'K': eraseLine(arg.apply(0)); break;
            case 'L': insertLines(n); break;
            case 'M': deleteLines(n); break;
            case 'P': deleteChars(n); break;
            case '@': insertChars(n); break;
            case 'X': for (int i = 0; i < n && cx + i < cols; i++) grid[cy][cx + i].reset(); break;
            case 'S': scrollUp(n); break;
            case 'T': scrollDown(n); break;
            case 'r':
                scrollTop = clamp(arg.apply(0) - 1, rows);
                scrollBottom = clamp((parts.length > 1 && arg.apply(1) > 0 ? arg.apply(1) : rows) - 1, rows);
                if (scrollBottom < scrollTop) { int t = scrollTop; scrollTop = scrollBottom; scrollBottom = t; }
                cx = 0; cy = scrollTop;
                break;
            case 's': savedX = cx; savedY = cy; break;
            case 'u': cx = clamp(savedX, cols); cy = clamp(savedY, rows); break;
            case 'm': sgr(parts); break;
            case 'h': case 'l': {
                boolean set = fin == 'h';
                for (int i = 0; i < Math.max(1, parts.length); i++) {
                    int mode = arg.apply(i);
                    if (priv && mode == 25) cursorVisible = set;
                    if (priv && (mode == 1049 || mode == 47 || mode == 1047)) switchAlt(set);
                }
                break;
            }
            default: break; // 其余忽略（设备属性应答等由上层处理）
        }
    }
    private void switchAlt(boolean toAlt) {
        if (toAlt && !altActive) {
            altGrid = grid; grid = newGrid(cols, rows); altActive = true;
            savedX = cx; savedY = cy; cx = cy = 0;
        } else if (!toAlt && altActive) {
            grid = altGrid; altGrid = null; altActive = false;
            cx = clamp(savedX, cols); cy = clamp(savedY, rows);
        }
    }
    private void eraseDisplay(int mode) {
        if (mode == 0) { eraseLine(0); for (int y = cy + 1; y < rows; y++) clearRow(y); }
        else if (mode == 1) { eraseLine(1); for (int y = 0; y < cy; y++) clearRow(y); }
        else { for (int y = 0; y < rows; y++) clearRow(y); if (mode == 3) scrollback.clear(); }
    }
    private void eraseLine(int mode) {
        int from = mode == 0 ? cx : 0;
        int to = mode == 1 ? cx : cols - 1;
        for (int x = from; x <= to && x < cols; x++) grid[cy][x].reset();
    }
    private void clearRow(int y) { for (int x = 0; x < cols; x++) grid[y][x].reset(); }
    private void insertLines(int n) {
        for (int i = 0; i < n; i++) {
            for (int y = scrollBottom; y > cy; y--) grid[y] = grid[y - 1];
            grid[cy] = newRow();
        }
    }
    private void deleteLines(int n) {
        for (int i = 0; i < n; i++) {
            for (int y = cy; y < scrollBottom; y++) grid[y] = grid[y + 1];
            grid[scrollBottom] = newRow();
        }
    }
    private void deleteChars(int n) {
        for (int x = cx; x < cols; x++) {
            if (x + n < cols) grid[cy][x] = grid[cy][x + n].copy(); else grid[cy][x].reset();
        }
    }
    private void insertChars(int n) {
        for (int x = cols - 1; x >= cx; x--) {
            if (x - n >= cx) grid[cy][x] = grid[cy][x - n].copy(); else grid[cy][x].reset();
        }
    }
    private void sgr(String[] parts) {
        if (parts.length == 0) parts = new String[]{"0"};
        for (int i = 0; i < parts.length; i++) {
            int code;
            try { code = parts[i].isEmpty() ? 0 : Integer.parseInt(parts[i]); } catch (Exception e) { continue; }
            if (code == 0) { curFg = curBg = -1; curBold = curUnderline = curInverse = false; }
            else if (code == 1) curBold = true;
            else if (code == 4) curUnderline = true;
            else if (code == 7) curInverse = true;
            else if (code == 22) curBold = false;
            else if (code == 24) curUnderline = false;
            else if (code == 27) curInverse = false;
            else if (code >= 30 && code <= 37) curFg = code - 30;
            else if (code >= 40 && code <= 47) curBg = code - 40;
            else if (code >= 90 && code <= 97) curFg = code - 90 + 8;
            else if (code >= 100 && code <= 107) curBg = code - 100 + 8;
            else if (code == 39) curFg = -1;
            else if (code == 49) curBg = -1;
            else if ((code == 38 || code == 48) && i + 1 < parts.length) {
                int kind = parseOr(parts[i + 1], -1);
                int value = -1, consumed = 0;
                if (kind == 5 && i + 2 < parts.length) { value = parseOr(parts[i + 2], -1); consumed = 2; }
                else if (kind == 2 && i + 4 < parts.length) {
                    int r = parseOr(parts[i + 2], 0), g = parseOr(parts[i + 3], 0), b = parseOr(parts[i + 4], 0);
                    value = 0x1000000 | (r << 16) | (g << 8) | b; consumed = 4;
                }
                if (value >= 0) { if (code == 38) curFg = value; else curBg = value; }
                i += consumed;
            }
        }
    }
    private static int parseOr(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    /** 提取选中文本（行列为网格坐标，含回滚时由上层换算）。 */
    public synchronized String extractText(int x1, int y1, int x2, int y2) {
        if (y1 > y2 || (y1 == y2 && x1 > x2)) { int tx = x1, ty = y1; x1 = x2; y1 = y2; x2 = tx; y2 = ty; }
        StringBuilder sb = new StringBuilder();
        for (int y = Math.max(0, y1); y <= Math.min(rows - 1, y2); y++) {
            int from = y == y1 ? Math.max(0, x1) : 0;
            int to = y == y2 ? Math.min(cols - 1, x2) : cols - 1;
            StringBuilder line = new StringBuilder();
            for (int x = from; x <= to; x++) {
                Cell c = grid[y][x];
                if (!c.wideTail) line.append(c.ch);
            }
            sb.append(line.toString().replaceAll(" +$", ""));
            if (y < y2) sb.append('\n');
        }
        return sb.toString();
    }
    /** 当前屏纯文本（调试/doctor 用）。 */
    public synchronized String dumpText() { return extractText(0, 0, cols - 1, rows - 1); }
}
