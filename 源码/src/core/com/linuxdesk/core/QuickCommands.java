package com.linuxdesk.core;

import java.util.*;

/** 常用操作按钮（中文标注，一键命令）。终端页与容器配置共用。 */
public final class QuickCommands {
    private QuickCommands() {}
    /** {中文名, 说明, shell 命令}。命令在 guest 内以普通用户执行，需要时自带 sudo。 */
    public static final String[][] TERMINAL = {
        {"更新系统", "把软件包更新到最新（走境内源）", "sudo apt-get update && sudo apt-get -y upgrade"},
        {"装常用软件", "输入软件名后回车安装", "read -p '要装的软件名: ' p; sudo apt-get install -y \"$p\""},
        {"连服务器 (ssh)", "输入 用户名@服务器地址 后回车", "read -p '用户名@服务器地址: ' h; ssh \"$h\""},
        {"文件管理", "在终端里浏览文件（mc）", "mc || (sudo apt-get install -y mc && mc)"},
        {"看磁盘占用", "哪个目录最占地方", "df -h; echo; du -sh ~/* 2>/dev/null | sort -h"},
        {"看系统状态", "CPU/内存实时状态（htop）", "htop"},
        {"测网络", "ping 一下看看通不通", "ping -c 4 223.5.5.5; echo; curl -I https://mirrors.tuna.tsinghua.edu.cn 2>&1 | head -3"},
        {"我的 IP", "本机与公网 IP", "ip -brief a; echo 公网:; curl -s https://api.ipify.org; echo"},
        {"清理缓存", "清 apt 缓存腾空间", "sudo apt-get clean && sudo apt-get -y autoremove"},
        {"重启桌面", "桌面卡住时点这个", "pkill -f startxfce4; pkill xfce4-session; nohup /usr/local/bin/linuxdesk-desktop >/tmp/desktop.log 2>&1 &"},
    };
    /** 一键装软件库（可选办公包等，不进基础包）。 */
    public static List<String[]> installers() {
        List<String[]> l = new ArrayList<>();
        l.add(new String[]{"装办公软件 LibreOffice", "sudo apt-get update && sudo apt-get install -y libreoffice libreoffice-l10n-zh-cn"});
        l.add(new String[]{"装画图软件 GIMP", "sudo apt-get update && sudo apt-get install -y gimp"});
        l.add(new String[]{"装中文输入法 fcitx5", "sudo apt-get update && sudo apt-get install -y fcitx5 fcitx5-chinese-addons"});
        l.add(new String[]{"装 code-server（浏览器里写代码）", "curl -fsSL https://code-server.dev/install.sh | sh"});
        l.add(new String[]{"装 Docker 替代工具 podman", "sudo apt-get update && sudo apt-get install -y podman"});
        return l;
    }
}
