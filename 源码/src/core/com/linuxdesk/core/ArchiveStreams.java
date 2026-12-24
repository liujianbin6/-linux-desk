package com.linuxdesk.core;

import io.airlift.compress.zstd.ZstdInputStream;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;
import org.tukaani.xz.XZInputStream;

/**
 * 归档解压流（纯 Java，禁止走 busybox 子进程）。
 *
 * 教训（v1.3 真机）：deb 成员解压走 busybox xz 子进程，首个包 debconf 即报
 * 「软件包缺 control」——子进程在真机上没产出 tar 流（stderr 合并进 stdout 后
 * 被当 tar 解析），而错误被吞成缺 control。busybox 是 Termux 分体构建
 * （stub + libbusybox.so，RUNPATH 烘焙 Termux 路径，靠符号链接农场+LD_LIBRARY_PATH
 * 解析），且无 zstd applet，整条链在真机上不可靠。
 * 改纯 Java：gz=JDK、xz=XZ for Java（org.tukaani，公共领域）、
 * zst=aircompressor（io.airlift，Apache-2.0，纯 Java 实现）。
 */
public final class ArchiveStreams {
    private ArchiveStreams() {}

    /** 按 DebPackage.compressionOf 的返回值包装解压流；不支持的格式抛带格式名的 IOException。 */
    public static InputStream open(InputStream raw, String compression) throws IOException {
        InputStream in = raw instanceof BufferedInputStream ? raw : new BufferedInputStream(raw);
        switch (compression) {
            case "none":
                return in;
            case "gz":
                return new GZIPInputStream(in);
            case "xz":
                return new XZInputStream(in);
            case "zst":
                return new ZstdInputStream(in);
            default:
                throw new IOException("不支持的压缩格式：" + compression
                    + "（支持 gz/xz/zst；Debian 13 官方包只用这三种）");
        }
    }

    /** 按文件名后缀判断并包装（手动导入 tar.xz/tar.zst/tar.gz/tar 用）。 */
    public static InputStream openByName(InputStream raw, String fileName) throws IOException {
        String name = fileName.toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".tar.gz") || name.endsWith(".tgz")) return open(raw, "gz");
        if (name.endsWith(".tar.xz")) return open(raw, "xz");
        if (name.endsWith(".tar.zst")) return open(raw, "zst");
        if (name.endsWith(".tar")) return open(raw, "none");
        throw new IOException("不认识的压缩格式：" + fileName + "（支持 tar / tar.gz / tar.xz / tar.zst）");
    }
}
