# Linux桌面 v2.5 发布说明

免 Root，在安卓手机上跑完整 Debian 13 + XFCE 图形桌面。中文界面，点开能用，常用操作做成按钮。

- 安装包：`LinuxDesk_v2.5.apk`，约 28 MB，arm64-v8a，minSdk 28 / targetSdk 34，versionCode 16 / versionName 2.5。
- 系统不在 APK 里预置：首次启动从清华大学开源软件镜像站（主线路）下载 Debian 官方软件包，在手机本地组装完整系统；中科大、阿里云、Debian 官方为兜底线路，自动竞速与切换。下载约 600 MB，建议 Wi-Fi；装好占用约 2.2 GB。
- 系统与数据全部在手机本地，不托管、不上传、不依赖任何云盘或代码仓库账号。

## 功能清单

- 终端 + 桌面双模式：真 PTY 多会话终端（扩展键栏、常用操作按钮）；XFCE 桌面内嵌显示与全屏模式，触摸双模式（直触 / 触控板），横竖屏，附加键栏可隐藏，悬浮退出按钮。
- 完整 Debian 13 arm64 用户空间：XFCE 4.20、Firefox ESR、开发与运维工具预装（git、vim、build-essential、python3、openssh 等，以组装清单为准），中文 locale 与字体，apt 可继续装任意 Debian 软件。
- 文件桥：桌面内可见手机共享存储（Android 图标），SAF 文档提供者与系统分享互通；剪贴板文本双向同步；PulseAudio 音频桥。
- 多容器、备份/恢复（tar.gz + sha256 校验）、重置、配置导入导出、一键装软件。
- 设置：6 套主题、图形档位、apt 源切换（境内镜像 / 官方）、定时检查更新、保活引导。
- 稳定性：崩溃必留中文日志一键复制；X server / 桌面 / 音频看门狗自愈；卡死自动恢复；诊断页中文报告与一键稳定性自检。

## 安装步骤

1. 安装 `LinuxDesk_v2.5.apk`（允许安装未知来源应用）。
2. 打开 app，按中文引导点「开始安装」；首次组装需联网下载约 600 MB，不要重复点，进度与日志在安装页可见，中断后点开始可续跑，不用重下。
3. 显示「Linux 系统已就绪」后，点「终端」进命令行，点「桌面」进 XFCE 图形界面；首次进桌面会先做图形探针（约几十秒）再出画面。
4. 预置账号：普通用户 `user`（sudo 免密），`user` 与 `root` 初始密码均为 `linuxdesk`，装好后请立即在终端用 `passwd` 修改。
5. 按 app 内保活引导设置电池不限制 / 自启动管理，避免系统杀后台进程。

## 图形档位说明

启动时自动探针实测，设置页可手动切换（重启桌面生效）：

| 档位 | 说明 |
|---|---|
| turnip | 高通 Adreno 硬件加速（Mesa turnip + zink）。探针实测 Vulkan 枚举通过才启用。 |
| virgl | virglrenderer + ANGLE 转发，探针实测通过才启用。 |
| llvmpipe | 软件渲染兜底，最稳、最费电，桌面保证能起。 |

探针不通自动降档（turnip → virgl → llvmpipe），结论落盘记忆，本机后续默认用能通的档；手动改档清记忆重新探测。真机实证：荣耀 X70（Adreno 810）上 turnip 与 virgl 均不通，定档 llvmpipe 软件渲染，XFCE 桌面正常出图。桌面卡顿或花屏时在设置里降一档再重启桌面。

## 已知限制

- 与安卓共用同一 Linux 内核（proot 用户空间翻译），无真 systemd、无内核模块加载；依赖 systemd 的服务需改用手动启动方式。
- 软件渲染（llvmpipe）费电且帧率有限，图形密集应用体验受限；硬件加速档依赖机型 GPU 与驱动支持程度。
- 机型兼容未全覆盖：目前仅在荣耀 X70（骁龙 6 Gen4 / Adreno 810 / Android 16 / MagicOS 10）真机完整走通；其他机型、安卓版本与厂商系统（进程限制、杀后台策略）可能有差异。
- 麦克风 guest 侧、打印透传、剪贴板图片 guest→安卓方向尚未完成。
- 首次组装依赖镜像站可用性与网络质量；镜像不可达时组装会中断，恢复后可续跑。

## 真机验证范围（如实写）

已在荣耀 X70 真机实测通过：清华镜像设备端组装全流程（下载、索引校验、最小系统引导、桌面与工具安装、中文配置）、主页已就绪状态、终端命令行、XFCE 桌面画面（llvmpipe 定档）、图形探针降档、桌面视图连接。

尚未真机验证：v2.5 长稳运行与崩溃自愈实走、横屏旋转布局、键栏收起与退出按钮手感、卡死自愈实走、桌面帧率、音频延迟、sudo 真机全流程、麦克风 guest 侧、其他机型兼容性。离线验证（构建机）：Verify 459/459、check_ui 379/379、apksigner v2+v3、badging 核对。离线验证不等于真机可用，以上未测项请自行评估。

## 版权与许可证

本项目为老刘的个人项目。自有部分——总体方案、清华镜像设备端组装流水线、中文界面、整合与真机适配——为项目作者成果；app 整体以 GPLv3 发布（因内含 termux-x11 lorie 组件），随包附对应源码（`源码/` 目录）。

底层开源组件逐项如下，各归其原作者与许可证，许可证全文在发布包 `许可证/` 目录与 APK 内 `assets/licenses/`：

| 组件 | 用途 | 许可证 | 来源 |
|---|---|---|---|
| proot 5.1.107.105 | 免 Root 用户空间容器 | GPL-2.0-or-later | Termux 官方仓库；上游 https://github.com/proot-me/proot |
| libtalloc 2.6.0 | proot 依赖 | GPL-3.0 | Termux 官方仓库；上游 Samba 项目 |
| libandroid-shmem 0.7 | proot 依赖 | BSD 3-Clause | Termux 官方仓库 |
| termux-x11 / lorie | X server 与桌面显示（Java 层 vendor + libXlorie.so） | GPL-3.0 | https://github.com/termux/termux-x11 |
| virglrenderer 1.3.0 | virgl 图形档 | MIT（含 libepoxy MIT、gl4es 声明） | Termux 官方仓库；上游 https://gitlab.freedesktop.org/virgl/virglrenderer |
| ANGLE 2.1.24923 | GLES 转发 | BSD 3-Clause / Apache-2.0 | Termux 官方仓库；上游 https://github.com/google/angle |
| PulseAudio 17.0 | 音频桥及模块与依赖闭包 | GPL-2.0（依赖含 LGPL、BSD、Apache-2.0 等，逐项见原生组件清单） | Termux 官方仓库；上游 https://www.freedesktop.org/wiki/Software/PulseAudio/ |
| BusyBox 1.38.0 | 引导工具 | GPL-2.0 | Termux 官方仓库；上游 https://busybox.net/ |
| dbus 1.16.6（libdbus） | PulseAudio 依赖 | GPL-2.0 / AFL-2.1 | Termux 官方仓库 |
| XZ for Java（org.tukaani:xz） | deb 成员 xz 解压 | 公共领域 | Maven Central |
| aircompressor（io.airlift） | deb 成员 zstd 解压 | Apache-2.0 | Maven Central |
| AndroidX / Kotlin 等 Java 依赖 | lorie Java 层依赖 | Apache-2.0 等 | Google Maven / Maven Central，清单见 `源码/vendor-deps/DEPS.md` |
| Debian 13 软件包（含 XFCE、Firefox ESR、Mesa 等） | guest 系统，首启从镜像下载组装，不随 APK 分发 | 各包自有许可证，见 guest 内 `/usr/share/doc/*/copyright` | Debian 官方仓库及镜像 |
| Mozilla CA 证书束（cacert.pem） | guest https 验签种子 | MPL-2.0（Mozilla） | https://curl.se/ca/cacert.pem |

GPL 组件对应源码获取方式：本包 `源码/` 含 app 自有源码与 vendor 的 lorie Java 层源码；proot、PulseAudio、BusyBox、termux-x11 等原生组件的版本、官方下载地址与 sha256 逐项列在 `源码/native/README.md`，可按表从官方渠道获取对应版本源码（Termux 官方仓库 https://packages.termux.dev/ 、termux-x11 GitHub 仓库）。原生组件 .so 本体在 APK 内，源码包不重复附带大文件。

清华大学开源软件镜像站仅为公开的软件包下载源，本项目与清华大学无任何隶属、合作或背书关系；Debian、XFCE、Firefox 等名称归其各自权利方。

## 包内容

- `LinuxDesk_v2.5.apk`：安装包。
- `发布说明.md`：本文件。
- `说明.md`：详细使用与版本说明。
- `方法文档摘录.md`：方案与组装方法摘录。
- `源码/`：app + core + lorie vendor 源码、资源、测试、构建脚本（build.sh）、原生组件清单与许可证、依赖清单。构建需 JDK 17 + Android SDK build-tools 34；签名密钥不在包内，build.sh 从环境变量读取口令，自行生成 keystore 后构建的 APK 与官方包签名不同，不能覆盖安装官方包。
- `许可证/`：各组件许可证全文。

本发布包不含任何签名密钥、keystore 或令牌。


注：本仓库只发布源码与说明，不含自建 app 安装包；图标 PNG 等二进制资源未随快照推送，构建时按 源码/ 内说明生成。
