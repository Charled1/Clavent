/*
 * Preloaded into Claude Code when it runs without proot (runtime/Direct.kt). Android's app seccomp filter traps
 * syscalls bionic never makes (faccessat2, fchmodat2, openat2, futex_waitv, ...) with SIGSYS, which kills the process.
 * glibc only falls back to the older call when the new one fails with ENOSYS, so this handler turns each such SIGSYS
 * into that failure and logs the syscall number once to stderr.
 *
 * The kernel kills outright when the trapping thread has SIGSYS blocked or a different handler, and runtimes block
 * all signals in worker threads (and install their own handlers). So SIGSYS is kept out of every signal mask set
 * through libc, and its handler stays ours.
 *
 * Built in the Ubuntu rootfs: gcc -O2 -s -shared -fPIC -o libglibc-enosys.so glibc_enosys.c -ldl
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <signal.h>
#include <string.h>
#include <ucontext.h>
#include <unistd.h>

static volatile unsigned char seen[1024];

static void say(const char *what, int nr) {
    char buf[64];
    int n = (int) strlen(what);
    memcpy(buf, what, n);
    int d = 1000;
    while (d > 1 && nr < d) d /= 10;
    for (; d > 0; d /= 10) buf[n++] = (char) ('0' + (nr / d) % 10);
    buf[n++] = '\n';
    (void) !write(2, buf, n);
}

static void on_sigsys(int sig, siginfo_t *si, void *ctx) {
    (void) sig;
    ucontext_t *uc = (ucontext_t *) ctx;
    uc->uc_mcontext.regs[0] = (unsigned long) -ENOSYS;
    int nr = si->si_syscall;
    if (nr >= 0 && nr < 1024 && !seen[nr]) { seen[nr] = 1; say("seccomp: ENOSYS for syscall ", nr); }
}

typedef int (*sigaction_fn)(int, const struct sigaction *, struct sigaction *);
typedef int (*mask_fn)(int, const sigset_t *, sigset_t *);

static sigaction_fn real_sigaction(void) {
    static sigaction_fn f;
    if (!f) f = (sigaction_fn) dlsym(RTLD_NEXT, "sigaction");
    return f;
}

int sigaction(int sig, const struct sigaction *act, struct sigaction *old) {
    if (sig == SIGSYS && act) {
        if (old) memset(old, 0, sizeof *old);
        return 0; /* keep ours */
    }
    return real_sigaction()(sig, act, old);
}

static const sigset_t *without_sigsys(int how, const sigset_t *set, sigset_t *copy) {
    if (!set || how == SIG_UNBLOCK || !sigismember(set, SIGSYS)) return set;
    *copy = *set;
    sigdelset(copy, SIGSYS);
    return copy;
}

int sigprocmask(int how, const sigset_t *set, sigset_t *old) {
    static mask_fn f;
    if (!f) f = (mask_fn) dlsym(RTLD_NEXT, "sigprocmask");
    sigset_t copy;
    return f(how, without_sigsys(how, set, &copy), old);
}

int pthread_sigmask(int how, const sigset_t *set, sigset_t *old) {
    static mask_fn f;
    if (!f) f = (mask_fn) dlsym(RTLD_NEXT, "pthread_sigmask");
    sigset_t copy;
    return f(how, without_sigsys(how, set, &copy), old);
}

__attribute__((constructor)) static void install(void) {
    struct sigaction sa;
    memset(&sa, 0, sizeof sa);
    sa.sa_sigaction = on_sigsys;
    sa.sa_flags = SA_SIGINFO | SA_NODEFER;
    real_sigaction()(SIGSYS, &sa, NULL);
    sigset_t s;
    sigemptyset(&s);
    sigaddset(&s, SIGSYS);
    pthread_sigmask(SIG_UNBLOCK, &s, NULL);
}
