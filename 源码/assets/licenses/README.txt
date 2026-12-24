Linux桌面 开源组件许可证与源码要约（随包附带）

本 app 自有代码与下列组件以进程分离方式通信（exec/socket）：
- proot（GPL-2.0-or-later）：独立可执行文件 libproot.so 随包分发
- PulseAudio（GPL-2.0）：独立进程 libpulseaudio.so
- Mesa / virglrenderer（MIT）：图形加速组件
- termux-x11 lorie（GPLv3）：X server 独立进程（:xserver）
各组件许可证全文与对应源码获取方式由原生组件包一并提供，集成时补齐本目录。
rootfs 内 Debian 软件包各归其许可证。
- XZ for Java（org.tukaani:xz，公共领域）：deb 成员 xz 纯 Java 解压
- aircompressor（io.airlift，Apache-2.0）：deb 成员 zstd 纯 Java 解压
