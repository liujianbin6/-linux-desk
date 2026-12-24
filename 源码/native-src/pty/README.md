# libpty.so 原生终端库

源码 `pty.c`（GPL-3.0，随包交付），实现 com.linuxdesk.PtyNative 约定签名：
openPty（posix_openpt/grantpt/unlockpt + TIOCSWINSZ）、execInPty
（fork + setsid + TIOCSCTTY + dup2 从端到 0/1/2 + 关继承 fd + execve，
返回 com.linuxdesk.PtyProcess 包装 pid）、setWinSize（TIOCSWINSZ）、write、close；
另 PtyProcess.nativeWaitPid/nativeKill（waitpid、SIGTERM/SIGKILL）。
终端检测到 libpty.so 后自动切真 PTY（PtySession），vim/htop 等全屏程序可用。

构建：`./build-libpty.sh`，产物 native/jniLibs/arm64-v8a/libpty.so。
- 有 Android NDK 时用 NDK clang（aarch64-linux-android28）；
- 本机无 NDK（SDK 只有 build-tools/platforms），改用 zig cc 0.14.1 交叉编译
  （官方 https://ziglang.org/download/0.14.1/zig-x86_64-linux-0.14.1.tar.xz，
  49086504 B，sha256 24aeeec8af16c381934a6cd7d95c807a8cb2cf7df9fa40d359aa884195c4716c）：
  zig 的 glibc 头文件编译（arm64 上 TIOCSWINSZ/TIOCSCTTY/O_CLOEXEC/信号常量与 bionic 一致，
  errno 经 -DLINUXDESK_BIONIC_STUB 改走 bionic *__errno()），再 -nostdlib 链接自生成
  stub libc.so，产物 DT_NEEDED 只有 libc.so、无 GLIBC 版本引用。
- 当前产物：7312 B，ELF aarch64 stripped，SONAME libpty.so，
  sha256 b5ff644ed2f762ae90a9c2a22722128ceac93e17b531abb667e8172df20f3f9e，
  导出 7 个 JNI 符号，未定义符号全部为 bionic libc 常规函数。

验证（宿主 x86_64 同源码 gcc 编译 + JDK17 实跑）：openPty(100,40) 后 sh 里
stty size=40 100、tty=/dev/pts/1、exit 7 正确回收；setWinSize(132,43) 后
stty size=43 132、write 输入执行 exit 3；destroy(SIGTERM) 后 waitFor=143。
真机 arm64 未测（符号/ELF 已核，bionic 函数均为 API 28 前已有）。
