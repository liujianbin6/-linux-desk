package com.linuxdesk.core;

import java.util.*;

/** 极简 JSON 解析/生成（manifest 用）：对象/数组/字符串/数字/布尔/null。 */
public final class Json {
    private final String s; private int p;
    private Json(String s) { this.s = s == null ? "" : s; }

    public static Object parse(String text) {
        Json j = new Json(text); j.ws();
        Object v = j.value(); j.ws();
        if (j.p != j.s.length()) throw new IllegalArgumentException("JSON 尾部多余内容 @" + j.p);
        return v;
    }
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object v = parse(text);
        if (!(v instanceof Map)) throw new IllegalArgumentException("JSON 根不是对象");
        return (Map<String, Object>) v;
    }
    public static String str(Map<String, Object> m, String k, String def) {
        Object v = m == null ? null : m.get(k);
        return v instanceof String ? (String) v : def;
    }
    public static long lng(Map<String, Object> m, String k, long def) {
        Object v = m == null ? null : m.get(k);
        return v instanceof Number ? ((Number) v).longValue() : def;
    }
    @SuppressWarnings("unchecked")
    public static List<Object> arr(Map<String, Object> m, String k) {
        Object v = m == null ? null : m.get(k);
        return v instanceof List ? (List<Object>) v : Collections.emptyList();
    }
    public static String quote(String v) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : v.toCharArray()) {
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    private void ws() { while (p < s.length() && " \t\r\n".indexOf(s.charAt(p)) >= 0) p++; }
    private Object value() {
        if (p >= s.length()) throw new IllegalArgumentException("JSON 意外结束");
        char c = s.charAt(p);
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return string();
        if (c == 't') { expect("true"); return Boolean.TRUE; }
        if (c == 'f') { expect("false"); return Boolean.FALSE; }
        if (c == 'n') { expect("null"); return null; }
        return number();
    }
    private void expect(String lit) {
        if (!s.startsWith(lit, p)) throw new IllegalArgumentException("JSON 期望 " + lit + " @" + p);
        p += lit.length();
    }
    private Map<String, Object> object() {
        Map<String, Object> m = new LinkedHashMap<>(); p++; ws();
        if (p < s.length() && s.charAt(p) == '}') { p++; return m; }
        while (true) {
            ws(); String k = string(); ws();
            if (p >= s.length() || s.charAt(p) != ':') throw new IllegalArgumentException("JSON 缺冒号 @" + p);
            p++; ws(); m.put(k, value()); ws();
            if (p < s.length() && s.charAt(p) == ',') { p++; continue; }
            if (p < s.length() && s.charAt(p) == '}') { p++; return m; }
            throw new IllegalArgumentException("JSON 对象未闭合 @" + p);
        }
    }
    private List<Object> array() {
        List<Object> l = new ArrayList<>(); p++; ws();
        if (p < s.length() && s.charAt(p) == ']') { p++; return l; }
        while (true) {
            ws(); l.add(value()); ws();
            if (p < s.length() && s.charAt(p) == ',') { p++; continue; }
            if (p < s.length() && s.charAt(p) == ']') { p++; return l; }
            throw new IllegalArgumentException("JSON 数组未闭合 @" + p);
        }
    }
    private String string() {
        if (p >= s.length() || s.charAt(p) != '"') throw new IllegalArgumentException("JSON 期望字符串 @" + p);
        p++; StringBuilder sb = new StringBuilder();
        while (p < s.length()) {
            char c = s.charAt(p++);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                if (p >= s.length()) break;
                char e = s.charAt(p++);
                switch (e) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u': sb.append((char) Integer.parseInt(s.substring(p, p + 4), 16)); p += 4; break;
                    default: throw new IllegalArgumentException("JSON 转义错误 \\" + e);
                }
            } else sb.append(c);
        }
        throw new IllegalArgumentException("JSON 字符串未闭合");
    }
    private Number number() {
        int start = p;
        while (p < s.length() && "-+0123456789.eE".indexOf(s.charAt(p)) >= 0) p++;
        if (start == p) throw new IllegalArgumentException("JSON 数字错误 @" + p);
        String t = s.substring(start, p);
        try { return (t.contains(".") || t.contains("e") || t.contains("E")) ? (Number) Double.parseDouble(t) : (Number) Long.parseLong(t); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("JSON 数字错误 " + t); }
    }
}
