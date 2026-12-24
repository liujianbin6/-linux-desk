/* libpty.so - PTY JNI for com.linuxdesk.PtyNative (GPL-3.0, part of LinuxDesk).
 *
 * Interface (fixed by PtyNative.java):
 *   int     openPty(int cols, int rows)                       master fd or -1
 *   Process execInPty(int fd, String[] argv, String[] envp)   fork+setsid+TIOCSCTTY+execve
 *   void    setWinSize(int fd, int cols, int rows)            TIOCSWINSZ
 *   void    write(int fd, byte[] data)
 *   void    close(int fd)
 * Plus PtyProcess helpers: nativeWaitPid / nativeKill.
 * Uses posix_openpt/grantpt/unlockpt/ptsname_r (bionic + glibc both provide them),
 * so the same source builds for Android arm64 and for host-side tests.
 */
#define _GNU_SOURCE
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>
#ifdef LINUXDESK_BIONIC_STUB
/* Built with zig cc against a stub libc.so (no NDK sysroot): bionic errno is
 * *__errno(), not glibc's __errno_location(). All other symbols/constants used
 * here (TIOCSWINSZ/TIOCSCTTY/O_CLOEXEC/signals) match bionic on arm64. */
#undef errno
extern int *__errno(void);
#define errno (*__errno())
#endif
#include <dirent.h>

static void set_winsize(int fd, int cols, int rows) {
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ioctl(fd, TIOCSWINSZ, &ws);
}

JNIEXPORT jint JNICALL
Java_com_linuxdesk_PtyNative_openPty(JNIEnv *env, jclass cls, jint cols, jint rows) {
    (void)env; (void)cls;
    int master = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (master < 0) return -1;
    if (grantpt(master) != 0 || unlockpt(master) != 0) {
        close(master);
        return -1;
    }
    set_winsize(master, cols, rows);
    return master;
}

JNIEXPORT jobject JNICALL
Java_com_linuxdesk_PtyNative_execInPty(JNIEnv *env, jclass cls, jint fd,
                                       jobjectArray argv, jobjectArray envp) {
    (void)cls;
    char slave_name[128];
    if (ptsname_r(fd, slave_name, sizeof(slave_name)) != 0) return NULL;

    jsize argc = (*env)->GetArrayLength(env, argv);
    jsize envc = envp ? (*env)->GetArrayLength(env, envp) : 0;
    char **cargv = calloc((size_t)argc + 1, sizeof(char *));
    char **cenvp = calloc((size_t)envc + 1, sizeof(char *));
    if (!cargv || !cenvp) { free(cargv); free(cenvp); return NULL; }
    for (jsize i = 0; i < argc; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, argv, i);
        const char *utf = s ? (*env)->GetStringUTFChars(env, s, NULL) : NULL;
        cargv[i] = utf ? strdup(utf) : strdup("");
        if (utf) (*env)->ReleaseStringUTFChars(env, s, utf);
        if (s) (*env)->DeleteLocalRef(env, s);
    }
    for (jsize i = 0; i < envc; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, envp, i);
        const char *utf = s ? (*env)->GetStringUTFChars(env, s, NULL) : NULL;
        cenvp[i] = utf ? strdup(utf) : strdup("");
        if (utf) (*env)->ReleaseStringUTFChars(env, s, utf);
        if (s) (*env)->DeleteLocalRef(env, s);
    }

    pid_t pid = fork();
    if (pid < 0) {
        for (jsize i = 0; i < argc; i++) free(cargv[i]);
        for (jsize i = 0; i < envc; i++) free(cenvp[i]);
        free(cargv); free(cenvp);
        return NULL;
    }
    if (pid == 0) {
        /* Child: new session, slave becomes controlling terminal on 0/1/2. */
        setsid();
        int slave = open(slave_name, O_RDWR);
        if (slave < 0) _exit(127);
        ioctl(slave, TIOCSCTTY, 0);
        dup2(slave, STDIN_FILENO);
        dup2(slave, STDOUT_FILENO);
        dup2(slave, STDERR_FILENO);
        if (slave > STDERR_FILENO) close(slave);
        close(fd);
        /* Close every other inherited fd so the guest does not hold host sockets. */
        DIR *d = opendir("/proc/self/fd");
        if (d) {
            int fds[4096], n = 0, dfd = dirfd(d);
            struct dirent *e;
            while ((e = readdir(d)) != NULL && n < 4096) {
                int v = atoi(e->d_name);
                if (v > 2 && v != dfd) fds[n++] = v;
            }
            closedir(d);
            for (int i = 0; i < n; i++) close(fds[i]);
        } else {
            for (int i = 3; i < 8192; i++) close(i);
        }
        signal(SIGPIPE, SIG_DFL);
        signal(SIGCHLD, SIG_DFL);
        execve(cargv[0], cargv, cenvp);
        _exit(127);
    }
    for (jsize i = 0; i < argc; i++) free(cargv[i]);
    for (jsize i = 0; i < envc; i++) free(cenvp[i]);
    free(cargv); free(cenvp);

    jclass proc_cls = (*env)->FindClass(env, "com/linuxdesk/PtyProcess");
    if (!proc_cls) return NULL;
    jmethodID ctor = (*env)->GetMethodID(env, proc_cls, "<init>", "(I)V");
    if (!ctor) return NULL;
    return (*env)->NewObject(env, proc_cls, ctor, (jint)pid);
}

JNIEXPORT void JNICALL
Java_com_linuxdesk_PtyNative_setWinSize(JNIEnv *env, jclass cls, jint fd, jint cols, jint rows) {
    (void)env; (void)cls;
    set_winsize(fd, cols, rows);
}

JNIEXPORT void JNICALL
Java_com_linuxdesk_PtyNative_write(JNIEnv *env, jclass cls, jint fd, jbyteArray data) {
    (void)cls;
    jsize len = (*env)->GetArrayLength(env, data);
    jbyte *buf = (*env)->GetByteArrayElements(env, data, NULL);
    if (!buf) return;
    jsize off = 0;
    while (off < len) {
        ssize_t n = write(fd, buf + off, (size_t)(len - off));
        if (n < 0) {
            if (errno == EINTR) continue;
            break;
        }
        off += (jsize)n;
    }
    (*env)->ReleaseByteArrayElements(env, data, buf, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_com_linuxdesk_PtyNative_close(JNIEnv *env, jclass cls, jint fd) {
    (void)env; (void)cls;
    if (fd >= 0) close(fd);
}

/* PtyProcess helpers. waitPid returns exit code (128+signal if killed), or -2 if
 * still running when non-blocking; blocks when block != 0. */
JNIEXPORT jint JNICALL
Java_com_linuxdesk_PtyProcess_nativeWaitPid(JNIEnv *env, jclass cls, jint pid, jboolean block) {
    (void)env; (void)cls;
    int status = 0;
    pid_t r;
    do {
        r = waitpid((pid_t)pid, &status, block ? 0 : WNOHANG);
    } while (r < 0 && errno == EINTR);
    if (r == 0) return -2;
    if (r < 0) return -1; /* already reaped / no child */
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return -1;
}

JNIEXPORT void JNICALL
Java_com_linuxdesk_PtyProcess_nativeKill(JNIEnv *env, jclass cls, jint pid, jint sig) {
    (void)env; (void)cls;
    if (pid > 0) kill((pid_t)pid, sig);
}
