package com.linuxdesk.core;

import java.util.ArrayDeque;
import java.util.Deque;

/** 页面栈：返回键逐级退，栈底为首页，退到栈底再按返回才退出 app。 */
public final class NavStack {
    private final Deque<String> stack = new ArrayDeque<>();
    public NavStack(String root) { stack.push(root); }
    public String current() { return stack.peek(); }
    public int depth() { return stack.size(); }
    public void push(String page) { if (!page.equals(stack.peek())) stack.push(page); }
    /** @return true 表示已退一级；false 表示已在栈底（应退出 app）。 */
    public boolean back() {
        if (stack.size() <= 1) return false;
        stack.pop();
        return true;
    }
    public void resetTo(String page) { stack.clear(); stack.push(page); }
    public String[] snapshot() { // 自栈底到栈顶
        String[] a = stack.toArray(new String[0]);
        for (int i = 0, j = a.length - 1; i < j; i++, j--) { String t = a[i]; a[i] = a[j]; a[j] = t; }
        return a;
    }
}
