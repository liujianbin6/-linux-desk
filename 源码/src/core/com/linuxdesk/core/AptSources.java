package com.linuxdesk.core;

/** apt 源切换：境内镜像（清华/中科大）与官方源，Debian 13 trixie。 */
public final class AptSources {
    private AptSources() {}
    public static final String CODENAME = "trixie";
    private static final String COMPONENTS = "main contrib non-free non-free-firmware";

    public static String sourcesList(String which) {
        String base, security;
        if ("official".equals(which)) {
            base = "http://deb.debian.org/debian";
            security = "http://deb.debian.org/debian-security";
        } else { // cn：清华为主，中科大为备（写两行，apt 自动用可达的）
            base = "https://mirrors.tuna.tsinghua.edu.cn/debian";
            security = "https://mirrors.tuna.tsinghua.edu.cn/debian-security";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("# Linux桌面 生成（").append("official".equals(which) ? "官方源" : "境内镜像源").append("，在 app 设置里切换）\n");
        sb.append("deb ").append(base).append(' ').append(CODENAME).append(' ').append(COMPONENTS).append('\n');
        sb.append("deb ").append(base).append(' ').append(CODENAME).append("-updates ").append(COMPONENTS).append('\n');
        sb.append("deb ").append(security).append(' ').append(CODENAME).append("-security ").append(COMPONENTS).append('\n');
        if (!"official".equals(which)) {
            sb.append("# 备用：中科大镜像\n");
            sb.append("# deb https://mirrors.ustc.edu.cn/debian ").append(CODENAME).append(' ').append(COMPONENTS).append('\n');
        }
        return sb.toString();
    }
    public static String chineseName(String which) {
        return "official".equals(which) ? "官方源（deb.debian.org）" : "境内镜像（清华源，推荐）";
    }
}
