package com.linuxdesk;

import android.content.Context;
import android.graphics.*;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.*;
import com.linuxdesk.core.KeyEncoder;
import com.linuxdesk.core.TerminalScreen;
import java.nio.charset.StandardCharsets;

/**
 * 终端视图：Canvas 渲染 TerminalScreen 网格（含回滚滚动）、软键盘输入、
 * 长按文本选择（拖动选区，松手回调复制）、点按聚焦弹键盘。
 */
public final class TerminalView extends View {
    public interface Host {
        void onInput(byte[] data);
        void onResize(int cols, int rows);
        void onCopySelection(String text);
    }
    private final TerminalScreen screen = new TerminalScreen(80, 24);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint();
    private Host host;
    private float cellW, cellH, baseline;
    private int scrollOffset = 0; // 回滚上翻行数
    private boolean selecting = false;
    private int selX1, selY1, selX2, selY2;
    private float downX, downY, lastY;
    private long downTime;
    private boolean ctrlArmed = false, altArmed = false;

    // 16 色调色板（xterm）
    private static final int[] PALETTE = {
        0xFF000000, 0xFFCD0000, 0xFF00CD00, 0xFFCDCD00, 0xFF0000EE, 0xFFCD00CD, 0xFF00CDCD, 0xFFE5E5E5,
        0xFF7F7F7F, 0xFFFF0000, 0xFF00FF00, 0xFFFFFF00, 0xFF5C5CFF, 0xFFFF00FF, 0xFF00FFFF, 0xFFFFFFFF};

    public TerminalView(Context c) {
        super(c);
        setFocusable(true);
        setFocusableInTouchMode(true);
        paint.setTypeface(Typeface.MONOSPACE);
        setFontSizeSp(14);
        setBackgroundColor(0xFF0B0E14);
    }
    public void setHost(Host h) { host = h; }
    public TerminalScreen screen() { return screen; }
    public void setCtrlArmed(boolean v) { ctrlArmed = v; }
    public void setAltArmed(boolean v) { altArmed = v; }

    public void setFontSizeSp(int sp) {
        float px = sp * getResources().getDisplayMetrics().scaledDensity;
        paint.setTextSize(px);
        cellW = paint.measureText("M");
        Paint.FontMetrics fm = paint.getFontMetrics();
        cellH = (fm.descent - fm.ascent) * 1.05f;
        baseline = -fm.ascent;
        requestLayout();
        updateGridSize();
    }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        updateGridSize();
    }
    private void updateGridSize() {
        if (getWidth() == 0 || cellW == 0) return;
        int cols = Math.max(20, (int) (getWidth() / cellW));
        int rows = Math.max(6, (int) (getHeight() / cellH));
        if (cols != screen.cols() || rows != screen.rows()) {
            screen.resize(cols, rows);
            if (host != null) host.onResize(cols, rows);
        }
    }

    public void feed(byte[] data, int len) {
        synchronized (screen) { screen.feed(data, 0, len); }
        scrollOffset = 0;
        postInvalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        synchronized (screen) {
            int rows = screen.rows(), cols = screen.cols();
            java.util.List<TerminalScreen.Cell[]> back = screen.scrollbackLines();
            int totalLines = back.size() + rows;
            int startLine = Math.max(0, totalLines - rows - scrollOffset);
            for (int y = 0; y < rows; y++) {
                int lineIdx = startLine + y;
                TerminalScreen.Cell[] line = lineIdx < back.size() ? back.get(lineIdx) : null;
                int screenY = lineIdx - back.size();
                for (int x = 0; x < cols; x++) {
                    TerminalScreen.Cell cell = line != null
                        ? (x < line.length ? line[x] : null)
                        : screen.cellAt(x, screenY);
                    if (cell == null) continue;
                    float left = x * cellW, top = y * cellH;
                    int bg = resolve(cell.bg, true);
                    int fg = resolve(cell.fg, false);
                    if (cell.inverse) { int t = bg; bg = fg; fg = t; }
                    boolean selected = selecting && inSelection(x, screenY);
                    if (selected) bg = 0xFF3A5A8C;
                    if (bg != 0xFF0B0E14) {
                        bgPaint.setColor(bg);
                        canvas.drawRect(left, top, left + cellW * (cell.wideTail ? 1 : 1) + 1, top + cellH, bgPaint);
                    }
                    if (cell.ch != ' ' && !cell.wideTail) {
                        paint.setColor(fg);
                        paint.setFakeBoldText(cell.bold);
                        paint.setUnderlineText(cell.underline);
                        canvas.drawText(String.valueOf(cell.ch), left, top + baseline, paint);
                    }
                }
            }
            if (screen.cursorVisible() && scrollOffset == 0) {
                bgPaint.setColor(0xAAFFFFFF);
                float left = screen.cursorX() * cellW, top = screen.cursorY() * cellH;
                canvas.drawRect(left, top + cellH - 3, left + cellW, top + cellH, bgPaint);
            }
        }
    }
    private boolean inSelection(int x, int y) {
        int y1 = Math.min(selY1, selY2), y2 = Math.max(selY1, selY2);
        if (y < y1 || y > y2) return false;
        int x1 = y == selY1 ? selX1 : 0, x2 = y == selY2 ? selX2 : screen.cols() - 1;
        if (selY1 > selY2) { x1 = y == selY2 ? selX2 : 0; x2 = y == selY1 ? selX1 : screen.cols() - 1; }
        return x >= Math.min(x1, x2) && x <= Math.max(x1, x2);
    }
    private int resolve(int v, boolean isBg) {
        if (v < 0) return isBg ? 0xFF0B0E14 : 0xFFE6E6E6;
        if (v >= 0x1000000) return 0xFF000000 | (v & 0xFFFFFF);
        if (v < 16) return PALETTE[v];
        if (v < 232) {
            int n = v - 16, r = n / 36, g = (n % 36) / 6, b = n % 6;
            return 0xFF000000 | ((r == 0 ? 0 : r * 40 + 55) << 16) | ((g == 0 ? 0 : g * 40 + 55) << 8) | (b == 0 ? 0 : b * 40 + 55);
        }
        int gray = 8 + (v - 232) * 10;
        return 0xFF000000 | (gray << 16) | (gray << 8) | gray;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x; downY = lastY = y; downTime = System.currentTimeMillis();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (selecting) {
                    selX2 = cellX(x); selY2 = cellY(y);
                    invalidate();
                } else if (System.currentTimeMillis() - downTime > 450
                        && Math.abs(x - downX) < cellW && Math.abs(y - downY) < cellH) {
                    selecting = true;
                    selX1 = selX2 = cellX(x); selY1 = selY2 = cellY(y);
                    invalidate();
                } else {
                    float dy = y - lastY;
                    int lines = (int) (dy / cellH);
                    if (lines != 0) {
                        scrollOffset = Math.max(0, Math.min(screen.scrollbackSize(), scrollOffset + lines));
                        lastY = y;
                        invalidate();
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (selecting) {
                    String text;
                    synchronized (screen) { text = screen.extractText(selX1, selY1, selX2, selY2); }
                    selecting = false;
                    invalidate();
                    if (host != null && !text.trim().isEmpty()) host.onCopySelection(text);
                } else if (System.currentTimeMillis() - downTime < 300
                        && Math.abs(x - downX) < cellW * 2 && Math.abs(y - downY) < cellH * 2) {
                    requestFocus();
                    InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT);
                }
                return true;
        }
        return super.onTouchEvent(e);
    }
    private int cellX(float x) { return Math.max(0, Math.min(screen.cols() - 1, (int) (x / cellW))); }
    private int cellY(float y) { return Math.max(0, Math.min(screen.rows() - 1, (int) (y / cellH))); }

    @Override public boolean onCheckIsTextEditor() { return true; }
    @Override public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI;
        return new BaseInputConnection(this, false) {
            @Override public boolean commitText(CharSequence text, int newCursorPosition) {
                sendText(text.toString());
                return true;
            }
            @Override public boolean deleteSurroundingText(int before, int after) {
                for (int i = 0; i < before; i++) sendBytes(new byte[]{0x7F});
                return true;
            }
            @Override public boolean sendKeyEvent(KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) return handleKey(event);
                return true;
            }
        };
    }
    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        return handleKey(event) || super.onKeyDown(keyCode, event);
    }
    private boolean handleKey(KeyEvent event) {
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_ENTER: sendBytes(new byte[]{'\r'}); return true;
            case KeyEvent.KEYCODE_DEL: sendBytes(new byte[]{0x7F}); return true;
            case KeyEvent.KEYCODE_TAB: sendBytes(new byte[]{'\t'}); return true;
            case KeyEvent.KEYCODE_ESCAPE: sendBytes(new byte[]{0x1B}); return true;
            case KeyEvent.KEYCODE_DPAD_UP: sendBytes(KeyEncoder.encode("↑")); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: sendBytes(KeyEncoder.encode("↓")); return true;
            case KeyEvent.KEYCODE_DPAD_LEFT: sendBytes(KeyEncoder.encode("←")); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: sendBytes(KeyEncoder.encode("→")); return true;
            default:
                int unicode = event.getUnicodeChar(event.getMetaState());
                if (unicode > 0) {
                    if (event.isCtrlPressed()) sendBytes(KeyEncoder.withCtrl(String.valueOf((char) unicode)));
                    else sendText(String.valueOf((char) unicode));
                    return true;
                }
                return false;
        }
    }
    private void sendText(String text) {
        if (ctrlArmed) { sendBytes(KeyEncoder.withCtrl(text)); ctrlArmed = false; return; }
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        if (altArmed) { b = KeyEncoder.withAlt(b); altArmed = false; }
        sendBytes(b);
    }
    private void sendBytes(byte[] b) { if (host != null) host.onInput(b); }
}
