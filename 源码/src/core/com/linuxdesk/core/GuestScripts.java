package com.linuxdesk.core;

/** 写入 guest 的脚本与配置内容（首启 CONFIGURE 阶段 + FIXES 迁移共用）。 */
public final class GuestScripts {
    private GuestScripts() {}

    public static String resolvConf() {
        return "# Linux桌面 生成\nnameserver 223.5.5.5\nnameserver 8.8.8.8\n";
    }
    /**
     * 桌面启动脚本 v4（v2.5 稳定性加固）：单实例锁防双开、启动前杀净孤儿、
     * 日志轮转、/tmp/.ICE-unix 预建、pm-is-supported 桩、假 system bus 承接
     * systemd/dbus 警告、llvmpipe 下 glx drisw 无害化、退出码落标记供宿主看门狗读。
     * 日志落 /tmp/linuxdesk-desktop.log 供 app 诊断区读尾部。
     */
    public static String desktopScript() {
        return "#!/bin/sh\n"
            + "# Linux桌面 桌面启动 v4（app 生成，稳定性加固）\n"
            + "# 日志轮转：超 2MB 轮转保留两代，防爆存储\n"
            + "for f in /tmp/linuxdesk-desktop.log.1; do [ -f \"$f\" ] && mv -f \"$f\" \"$f.1\" 2>/dev/null; done\n"
            + "if [ -f /tmp/linuxdesk-desktop.log ] && [ $(wc -c < /tmp/linuxdesk-desktop.log) -gt 2097152 ]; then mv -f /tmp/linuxdesk-desktop.log /tmp/linuxdesk-desktop.log.1; fi\n"
            + "exec >>/tmp/linuxdesk-desktop.log 2>&1\n"
            + "echo \"[linuxdesk] 桌面脚本启动 $(date) DISPLAY=${DISPLAY:-}\"\n"
            + "export DISPLAY=:0\n"
            + "export XDG_RUNTIME_DIR=\"/tmp/runtime-$(id -un)\"\n"
            + "mkdir -p \"$XDG_RUNTIME_DIR\"; chmod 700 \"$XDG_RUNTIME_DIR\" 2>/dev/null\n"
            + "# 单实例锁：已有桌面在跑直接退出，防双开叠加 Another desktop manager\n"
            + "if command -v flock >/dev/null 2>&1; then\n"
            + "  exec 9>/tmp/linuxdesk-desktop.lock\n"
            + "  if ! flock -n 9; then echo '[linuxdesk] 已有桌面在跑（单实例锁），本次不重复启动'; exit 0; fi\n"
            + "else\n"
            + "  if ! mkdir /tmp/linuxdesk-desktop.lockdir 2>/dev/null; then echo '[linuxdesk] 已有桌面在跑（锁目录），本次不重复启动'; exit 0; fi\n"
            + "  trap 'rmdir /tmp/linuxdesk-desktop.lockdir 2>/dev/null' EXIT\n"
            + "fi\n"
            + "echo $$ > /tmp/linuxdesk-desktop.pid\n"
            + "# 启动前杀净孤儿 XFCE 组件（锁已拿到，活着的只能是上次残留）\n"
            + "pkill -f 'xfce4-session|xfwm4|xfdesktop|xfce4-panel|xfsettingsd|xfconfd' 2>/dev/null; sleep 1\n"
            + "# /tmp/.ICE-unix：预建+1777，属主警告在 proot 下无害（属主只能是普通用户）\n"
            + "mkdir -p /tmp/.ICE-unix 2>/dev/null; chmod 1777 /tmp/.ICE-unix 2>/dev/null; chown root:root /tmp/.ICE-unix 2>/dev/null || true\n"
            + "# pm-is-supported 缺失给桩：报不支持休眠（proot 本就不能），不再报错\n"
            + "if [ ! -e /usr/bin/pm-is-supported ] && [ -w /usr/bin ]; then printf '#!/bin/sh\\n# Linux桌面桩：proot 不支持休眠/待机\\nexit 1\\n' > /usr/bin/pm-is-supported && chmod +x /usr/bin/pm-is-supported && echo '[linuxdesk] pm-is-supported 桩已放'; fi\n"
            + "# app 降档重试时经 proot env 注入档位，此时不让 graphics.env 覆盖\n"
            + "if [ -z \"$LINUXDESK_GPU_TIER\" ] && [ -f /etc/linuxdesk/graphics.env ]; then . /etc/linuxdesk/graphics.env; fi\n"
            + "echo \"[linuxdesk] 图形档位 ${LINUXDESK_GPU_TIER:-未设置}\"\n"
            + "# 等 X server socket 就绪（最多 60 秒），没就绪不硬起 XFCE\n"
            + "i=0; while [ ! -S /tmp/.X11-unix/X0 ] && [ $i -lt 60 ]; do sleep 1; i=$((i+1)); done\n"
            + "if [ ! -S /tmp/.X11-unix/X0 ]; then echo '[linuxdesk] X socket 60 秒未就绪，桌面退出'; echo \"$(date) exit=1 原因=X socket 未就绪\" > /tmp/linuxdesk-desktop.exit; exit 1; fi\n"
            + "echo '[linuxdesk] X socket 就绪，启动 XFCE'\n"
            + "# 减进程：关掉不需要的自启动（省子进程名额，防 phantom 杀）\n"
            + "mkdir -p \"$HOME/.config/autostart\"\n"
            + "for f in xfce4-power-manager xfce4-screensaver light-locker; do\n"
            + "  printf '[Desktop Entry]\\nHidden=true\\n' > \"$HOME/.config/autostart/$f.desktop\" 2>/dev/null\n"
            + "done\n"
            + "export MOZ_DISABLE_CONTENT_SANDBOX=1\n"
            + "export XDG_CURRENT_DESKTOP=XFCE DESKTOP_SESSION=xfce XDG_SESSION_TYPE=x11\n"
            + "export NO_AT_BRIDGE=1 GTK_USE_PORTAL=0\n"
            + "if [ -z \"$DBUS_SESSION_BUS_ADDRESS\" ]; then\n"
            + "  eval $(dbus-launch --sh-syntax) 2>/dev/null\n"
            + "fi\n"
            + "# 假 system bus：proot 无 systemd，组件连 system bus 失败刷警告；\n"
            + "# 起一个 session 型 dbus-daemon 冒充 system bus 承接连接，调用快速返回无此服务\n"
            + "if command -v dbus-daemon >/dev/null 2>&1 && [ ! -S /tmp/linuxdesk-system-bus.sock ]; then\n"
            + "  cat > /tmp/linuxdesk-system-bus.conf <<'EOF'\n"
            + "<busconfig><type>system</type><listen>unix:path=/tmp/linuxdesk-system-bus.sock</listen>"
            + "<auth>EXTERNAL</auth><policy context=\"default\"><allow user=\"*\"/><allow own=\"*\"/>"
            + "<allow send_destination=\"*\" eavesdrop=\"true\"/><allow eavesdrop=\"true\"/></policy></busconfig>\n"
            + "EOF\n"
            + "  dbus-daemon --config-file=/tmp/linuxdesk-system-bus.conf --fork 2>/dev/null && echo '[linuxdesk] 假 system bus 已起（承接 systemd/dbus 警告）'\n"
            + "fi\n"
            + "[ -S /tmp/linuxdesk-system-bus.sock ] && export DBUS_SYSTEM_BUS_ADDRESS=unix:path=/tmp/linuxdesk-system-bus.sock\n"
            + "# llvmpipe 软件档：强制软件 GL + 关 XFCE 合成器，glx drisw 失败无害化（v2.3/v2.5）\n"
            + "if [ \"$LINUXDESK_GPU_TIER\" = \"llvmpipe\" ]; then\n"
            + "  export LIBGL_ALWAYS_SOFTWARE=1 LIBGL_DRI3_DISABLE=1\n"
            + "  export GALLIUM_DRIVER=swrast MESA_LOADER_DRIVER_OVERRIDE=swrast\n"
            + "  export LIBGL_DRIVERS_PATH=/usr/lib/aarch64-linux-gnu/dri\n"
            + "  xfconf-query -c xfwm4 -p /general/use_compositing -s false 2>/dev/null\n"
            + "  echo '[linuxdesk] llvmpipe 软件渲染，合成器已关，glx drisw 警告无害'\n"
            + "fi\n"
            + "# 不 exec：父脚本留守转发信号、记退出码，宿主看门狗据此自愈/留痕\n"
            + "startxfce4 &\n"
            + "child=$!\n"
            + "trap 'kill -TERM $child 2>/dev/null' TERM INT\n"
            + "wait $child; rc=$?\n"
            + "echo \"[linuxdesk] XFCE 退出码 $rc $(date)\"\n"
            + "echo \"$(date) exit=$rc\" > /tmp/linuxdesk-desktop.exit\n"
            + "exit $rc\n";
    }
    /** pm-is-supported 桩内容（FIXES 写 guest /usr/bin，缺失才写不覆盖真包）。 */
    public static String pmIsSupportedStub() {
        return "#!/bin/sh\n# Linux桌面桩：proot 不支持休眠/待机，报不支持让桌面组件跳过电源管理\nexit 1\n";
    }
    public static String firefoxPrefs() {
        return "// Linux桌面：proot 无 namespace，关沙盒、限进程（防 phantom 超限）\n"
            + "user_pref(\"security.sandbox.content.level\", 0);\n"
            + "user_pref(\"dom.ipc.processCount\", 2);\n"
            + "user_pref(\"browser.tabs.remote.autostart\", true);\n"
            + "user_pref(\"media.navigator.enabled\", true);\n";
    }
    public static String sudoers(String user) {
        return user + " ALL=(ALL) NOPASSWD: ALL\n";
    }
    /** 首次配置时在 guest 里跑的一次性命令（建用户目录、中文 locale 提示等）。 */
    public static String firstConfigCommands(String user) {
        return "mkdir -p /home/" + user + "/Android /home/" + user + "/.linuxdesk-clipboard /public\n"
            + "chown -R " + user + ":" + user + " /home/" + user + " 2>/dev/null || true\n"
            + "echo 'Linux桌面配置完成' > /etc/linuxdesk-configured\n";
    }
    /** FIXES 每条对应的 guest 侧动作说明（app 层按 id 执行写文件）。 */
    public static String fixAction(String fixId) {
        switch (fixId) {
            case "resolv-conf": return "写 /etc/resolv.conf";
            case "apt-cn-source": return "写 /etc/apt/sources.list";
            case "graphics-env": return "写 /etc/linuxdesk/graphics.env + graphics.conf（同内容）";
            case "graphics-conf": return "写 /etc/linuxdesk/graphics.env + graphics.conf（同内容）";
            case "desktop-script": return "写 /usr/local/bin/linuxdesk-desktop 并 chmod +x";
            case "firefox-nosandbox": return "写 Firefox user.js";
            case "sudo-nopasswd": return "写 /etc/sudoers.d/linuxdesk";
            case "clipboard-dir": return "建 ~/.linuxdesk-clipboard";
            case "runtime-dir": return "建 /tmp/runtime-user";
            case "desktop-script-v2": return "写桌面脚本 v2（等 socket/日志/降档）";
            case "xkb-fonts": return "apt 补装 xkb-data + xfonts-base";
            case "desktop-script-v3": return "写桌面脚本 v3（llvmpipe 关合成器+强制软件 GL）";
            case "stability-v4": return "写桌面脚本 v4（单实例锁/杀净孤儿/日志轮转/ICE-unix/pm 桩/假 system bus/退出标记）+ pm-is-supported 桩";
            default: return "未知修复 " + fixId;
        }
    }
}
