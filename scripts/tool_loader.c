#define _GNU_SOURCE
#include <android/dlext.h>
#include <dlfcn.h>
#include <dirent.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <link.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <signal.h>
#include <limits.h>
#include <stdarg.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <ucontext.h>
#include <unwind.h>

/*
 * Generic in-process loader for downloaded toolchain packs.
 *
 * The tiny executable stays inside the APK's nativeLibraryDir (the only place Android allows
 * execve). Downloaded payloads live in app-private storage and are never exec'd directly;
 * this loader maps them into this process instead:
 *   - `type=dynamic`: the tool ELF (PIE/shared-style) and its pack libraries are loaded with
 *     android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD) from memfd copies, then `main` is called
 *     directly when it is exported (our self-built tools link -Wl,--export-dynamic-symbol=main);
 *     otherwise the bionic _start GOT main pointer is recovered like the server loader.
 *   - `type=static`: a static PIE ELF is mapped segment-by-segment in anonymous memory and entered
 *     at e_entry with a crafted argc/argv/envp/auxv stack.
 *
 * A tool is selected by argv[0]'s basename (wrapper symlinks in local-opencode/bin -> this
 * executable). `<OC_TOOLCHAINS_DIR>/tools/<name>.conf` is a small line-based config:
 *   binary=packs/<pack>/bin/<tool>      (relative to OC_TOOLCHAINS_DIR, or absolute)
 *   type=dynamic|static|script          (default dynamic)
 *   interpreter=python3|bash|/abs/path  (for type=script: execvp interpreter with script path)
 *   preload=packs/<pack>/lib/libX.so    (repeatable, loaded RTLD_GLOBAL before main)
 *   arg=<arg>                           (repeatable, prepended for driver invocations)
 *   env=KEY=VALUE                       (repeatable, set before loading)
 * Paths may contain ${ROOT}, expanded to OC_TOOLCHAINS_DIR.
 */

#define MAX_ITEMS 64
#define MAX_LINE 4096

struct Config {
  char *binary;
  int type_static;
  int type_script;
  char *interpreter;
  char *preloads[MAX_ITEMS];
  int n_preloads;
  char *args[MAX_ITEMS];
  int n_args;
};

static const char *g_root;
static const char *g_cmd;
static int g_loaded_main;
static char g_files_dir[PATH_MAX];
static char g_bin_dir[PATH_MAX];
static char g_tmp_dir[PATH_MAX];
static char g_prog_path[PATH_MAX];

static long raw_write_fd(int fd, const void *buf, long len) {
#if defined(__aarch64__)
  register long x8 asm("x8") = 64; register long x0 asm("x0") = fd;
  register long x1 asm("x1") = (long)buf; register long x2 asm("x2") = len;
  asm volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
  return x0;
#else
  return write(fd, buf, len);
#endif
}
static int raw_open_ro(const char *p) {
#if defined(__aarch64__)
  register long x8 asm("x8") = 56; register long x0 asm("x0") = -100;
  register long x1 asm("x1") = (long)p; register long x2 asm("x2") = 0; register long x3 asm("x3") = 0;
  asm volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
  return (int)x0;
#else
  return open(p, O_RDONLY);
#endif
}
static long raw_read_fd(int fd, void *buf, long len) {
#if defined(__aarch64__)
  register long x8 asm("x8") = 63; register long x0 asm("x0") = fd;
  register long x1 asm("x1") = (long)buf; register long x2 asm("x2") = len;
  asm volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
  return x0;
#else
  return read(fd, buf, len);
#endif
}
static void raw_close_fd(int fd) {
#if defined(__aarch64__)
  register long x8 asm("x8") = 57; register long x0 asm("x0") = fd;
  asm volatile("svc #0" : "+r"(x0) : "r"(x8) : "memory");
#else
  close(fd);
#endif
}
static void crash_write(const char *s) { if (s) raw_write_fd(2, s, (long)strlen(s)); }
static void crash_hex(uintptr_t v) {
  char b[20]; int i = 0;
  b[i++] = '0'; b[i++] = 'x';
  char tmp[16]; int n = 0;
  if (!v) tmp[n++] = '0';
  while (v) { tmp[n++] = "0123456789abcdef"[v & 15]; v >>= 4; }
  while (n) b[i++] = tmp[--n];
  raw_write_fd(2, b, i);
}
struct BtCtx { int n; };
static _Unwind_Reason_Code crash_bt_cb(struct _Unwind_Context *ctx, void *arg) {
  struct BtCtx *c = (struct BtCtx *)arg;
  uintptr_t pc = _Unwind_GetIP(ctx);
  crash_write("  #"); crash_hex((uintptr_t)c->n); crash_write(" "); crash_hex(pc); crash_write("\n");
  c->n++;
  return c->n >= 32 ? _URC_END_OF_STACK : _URC_NO_REASON;
}
static void crash_handler(int sig, siginfo_t *si, void *ucv) {
  ucontext_t *u = (ucontext_t *)ucv;
  uintptr_t pc = 0, lr = 0, sp = 0, fp = 0;
#if defined(__aarch64__)
  pc = (uintptr_t)u->uc_mcontext.pc; lr = (uintptr_t)u->uc_mcontext.regs[30];
  sp = (uintptr_t)u->uc_mcontext.sp; fp = (uintptr_t)u->uc_mcontext.regs[29];
#endif
  crash_write("OCBT signal="); crash_hex((uintptr_t)sig);
  crash_write(" addr="); crash_hex((uintptr_t)si->si_addr);
  crash_write(" pc="); crash_hex(pc); crash_write(" lr="); crash_hex(lr);
  crash_write(" sp="); crash_hex(sp); crash_write(" fp="); crash_hex(fp); crash_write("\n");
  struct BtCtx c = {0};
  _Unwind_Backtrace(crash_bt_cb, &c);
  int fd = raw_open_ro("/proc/self/maps");
  if (fd >= 0) {
    char mbuf[4096]; long n; int lines = 0;
    while ((n = raw_read_fd(fd, mbuf, sizeof mbuf)) > 0 && lines < 300) {
      long start = 0;
      for (long i = 0; i < n; i++) {
        if (mbuf[i] == '\n') {
          if (lines < 300) { raw_write_fd(2, "MAP ", 4); raw_write_fd(2, mbuf + start, i - start + 1); lines++; }
          start = i + 1;
        }
      }
    }
    raw_close_fd(fd);
  }
  _exit(128 + sig);
}
static void sigsys_handler(int sig, siginfo_t *si, void *ucv) {
  (void)sig; (void)si;
#if defined(__aarch64__)
  ucontext_t *u = (ucontext_t *)ucv;
  long sysno = (long)u->uc_mcontext.regs[8];
  uint32_t insn = *(const uint32_t *)u->uc_mcontext.pc;
  if ((insn & 0xffe0001fu) == 0xd4000001u) u->uc_mcontext.pc += 4;
  /* Android app seccomp blocks set_robust_list (99) with SIGSYS; static glibc/GHC RTS
   * only uses it as an optional optimization, so report success. Other blocked calls -> ENOSYS. */
  u->uc_mcontext.regs[0] = (sysno == 99) ? 0 : (uintptr_t)-38;
#endif
}
static void install_sigsys_handler(void) {
  struct sigaction sa; memset(&sa, 0, sizeof sa);
  sa.sa_sigaction = sigsys_handler; sa.sa_flags = SA_SIGINFO;
  sigemptyset(&sa.sa_mask);
  sigaction(SIGSYS, &sa, NULL);
}
static void install_crash_handler(void) {
  install_sigsys_handler();
  if (!getenv("OC_DEBUG_CRASH")) return;
  struct sigaction sa; memset(&sa, 0, sizeof sa);
  sa.sa_sigaction = crash_handler; sa.sa_flags = SA_SIGINFO | SA_RESETHAND;
  sigemptyset(&sa.sa_mask);
  sigaction(SIGSEGV, &sa, NULL); sigaction(SIGBUS, &sa, NULL); sigaction(SIGABRT, &sa, NULL);
}

static void die(const char *cmd, const char *msg) {
  fprintf(stderr, "%s: %s\n", cmd, msg);
}

static const char *base_name(const char *p) {
  const char *s = strrchr(p, '/');
  return s ? s + 1 : p;
}

static int path_exists(const char *p) {
  struct stat st;
  return p && stat(p, &st) == 0 && S_ISREG(st.st_mode);
}

static const char *oc_map_path(const char *path, char *buf, size_t cap) {
  if (!path || !*path) return path;
  if (!strcmp(path, "/tmp") || !strncmp(path, "/tmp/", 5)) {
    const char *tmp = getenv("TMPDIR");
    if (!tmp || !*tmp) tmp = g_tmp_dir;
    if (!tmp || !*tmp) return path;
    snprintf(buf, cap, "%s%s", tmp, path + 4);
    return buf;
  }
  if (!strcmp(path, "/bin") || !strncmp(path, "/bin/", 5)) {
    snprintf(buf, cap, "/system/bin%s", path + 4);
    return buf;
  }
  if (!strcmp(path, "/usr/bin") || !strncmp(path, "/usr/bin/", 9)) {
    const char *bin = g_bin_dir[0] ? g_bin_dir : getenv("OC_TOOLCHAIN_BIN");
    if (!bin || !*bin) return path;
    snprintf(buf, cap, "%s%s", bin, path + 8);
    return buf;
  }
  return path;
}

#define OC_EXPORT __attribute__((visibility("default")))

OC_EXPORT int open(const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) {
    va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap);
  }
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_openat, AT_FDCWD, p, flags, mode);
}

OC_EXPORT int open64(const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) {
    va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap);
  }
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_openat, AT_FDCWD, p, flags, mode);
}

OC_EXPORT int __open_2(const char *path, int flags) { return open(path, flags); }

OC_EXPORT int openat(int dirfd, const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) {
    va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap);
  }
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_openat, dirfd, p, flags, mode);
}

OC_EXPORT int openat64(int dirfd, const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) {
    va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap);
  }
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_openat, dirfd, p, flags, mode);
}

OC_EXPORT int __openat_2(int dirfd, const char *path, int flags) { return openat(dirfd, path, flags); }

OC_EXPORT int access(const char *path, int mode) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_faccessat, AT_FDCWD, p, mode);
}

OC_EXPORT int faccessat(int dirfd, const char *path, int mode, int flags) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  (void)flags;
  return (int)syscall(SYS_faccessat, dirfd, p, mode);
}

OC_EXPORT int stat(const char *path, struct stat *st) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_newfstatat, AT_FDCWD, p, st, 0);
}

OC_EXPORT int lstat(const char *path, struct stat *st) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_newfstatat, AT_FDCWD, p, st, AT_SYMLINK_NOFOLLOW);
}

OC_EXPORT int fstatat(int dirfd, const char *path, struct stat *st, int flags) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_newfstatat, dirfd, p, st, flags);
}

OC_EXPORT int stat64(const char *path, struct stat64 *st) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_newfstatat, AT_FDCWD, p, st, 0);
}

OC_EXPORT int lstat64(const char *path, struct stat64 *st) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_newfstatat, AT_FDCWD, p, st, AT_SYMLINK_NOFOLLOW);
}

OC_EXPORT int fstatat64(int dirfd, const char *path, struct stat64 *st, int flags) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_newfstatat, dirfd, p, st, flags);
}

OC_EXPORT FILE *fopen(const char *path, const char *mode) {
  if (!mode) { errno = EINVAL; return NULL; }
  int flags;
  switch (mode[0]) {
    case 'r': flags = (strchr(mode, '+') ? O_RDWR : O_RDONLY) | O_CLOEXEC; break;
    case 'w': flags = (strchr(mode, '+') ? O_RDWR : O_WRONLY) | O_CREAT | O_TRUNC | O_CLOEXEC; break;
    case 'a': flags = (strchr(mode, '+') ? O_RDWR : O_WRONLY) | O_CREAT | O_APPEND | O_CLOEXEC; break;
    default: errno = EINVAL; return NULL;
  }
  int fd = open(path, flags, 0666);
  if (fd < 0) return NULL;
  FILE *f = fdopen(fd, mode);
  if (!f) close(fd);
  return f;
}

OC_EXPORT FILE *fopen64(const char *path, const char *mode) { return fopen(path, mode); }

OC_EXPORT DIR *opendir(const char *path) {
  int fd = open(path, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
  if (fd < 0) return NULL;
  DIR *d = fdopendir(fd);
  if (!d) close(fd);
  return d;
}

OC_EXPORT int unlink(const char *path) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_unlinkat, AT_FDCWD, p, 0);
}

OC_EXPORT int unlinkat(int dirfd, const char *path, int flags) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_unlinkat, dirfd, p, flags);
}

OC_EXPORT int mkdir(const char *path, mode_t mode) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_mkdirat, AT_FDCWD, p, mode);
}

OC_EXPORT int mkdirat(int dirfd, const char *path, mode_t mode) {
  char mapped[PATH_MAX];
  const char *p = oc_map_path(path, mapped, sizeof mapped);
  return (int)syscall(SYS_mkdirat, dirfd, p, mode);
}

OC_EXPORT int rename(const char *oldpath, const char *newpath) {
  char oldm[PATH_MAX], newm[PATH_MAX];
  const char *o = oc_map_path(oldpath, oldm, sizeof oldm);
  const char *n = oc_map_path(newpath, newm, sizeof newm);
  return (int)syscall(SYS_renameat, AT_FDCWD, o, AT_FDCWD, n);
}

/* In-process tools (Perl, CMake, ...) must not see the loader stub as their own executable.
 * Linux/Android tools commonly readlink("/proc/self/exe") to discover $^X / current_exe;
 * report the multicall wrapper path in local-opencode/bin/<tool> instead. */
OC_EXPORT ssize_t readlink(const char *path, char *buf, size_t size) {
  if (path && !strcmp(path, "/proc/self/exe") && g_prog_path[0]) {
    size_t n = strlen(g_prog_path);
    if (n > size) n = size;
    if (n && buf) memcpy(buf, g_prog_path, n);
    return (ssize_t)n;
  }
  return (ssize_t)syscall(SYS_readlinkat, AT_FDCWD, path, buf, size);
}

OC_EXPORT ssize_t readlinkat(int dirfd, const char *path, char *buf, size_t size) {
  if ((dirfd == AT_FDCWD || dirfd < 0) && path && !strcmp(path, "/proc/self/exe") && g_prog_path[0])
    return readlink(path, buf, size);
  return (ssize_t)syscall(SYS_readlinkat, dirfd, path, buf, size);
}

static char *expand_root(const char *value) {
  const char *pat = "${ROOT}";
  const size_t plen = strlen(pat);
  const size_t rlen = strlen(g_root);
  size_t cap = strlen(value) + 1;
  for (const char *p = value; (p = strstr(p, pat)); p += plen) cap += rlen;
  char *out = malloc(cap + rlen);
  if (!out) return NULL;
  char *w = out;
  const char *p = value;
  while (1) {
    const char *hit = strstr(p, pat);
    if (!hit) { strcpy(w, p); break; }
    size_t n = (size_t)(hit - p);
    memcpy(w, p, n); w += n;
    memcpy(w, g_root, rlen); w += rlen;
    p = hit + plen;
  }
  return out;
}

static char *resolve_path(const char *value) {
  char *expanded = expand_root(value);
  if (!expanded) return NULL;
  if (expanded[0] == '/') return expanded;
  size_t n = strlen(g_root) + 1 + strlen(expanded) + 1;
  char *out = malloc(n);
  if (!out) { free(expanded); return NULL; }
  snprintf(out, n, "%s/%s", g_root, expanded);
  free(expanded);
  return out;
}

static int read_config(const char *path, struct Config *cfg) {
  FILE *f = fopen(path, "r");
  if (!f) return -1;
  char line[MAX_LINE];
  while (fgets(line, sizeof line, f)) {
    char *nl = strpbrk(line, "\r\n");
    if (nl) *nl = 0;
    char *s = line;
    while (*s == ' ' || *s == '\t') s++;
    if (!*s || *s == '#') continue;
    if (strncmp(s, "binary=", 7) == 0) {
      free(cfg->binary);
      cfg->binary = resolve_path(s + 7);
    } else if (strcmp(s, "type=static") == 0) {
      cfg->type_static = 1;
    } else if (strcmp(s, "type=dynamic") == 0) {
      cfg->type_static = 0;
    } else if (strcmp(s, "type=script") == 0) {
      cfg->type_script = 1;
    } else if (strncmp(s, "interpreter=", 12) == 0) {
      free(cfg->interpreter);
      cfg->interpreter = strdup(s + 12);
    } else if (strncmp(s, "preload=", 8) == 0) {
      if (cfg->n_preloads < MAX_ITEMS) {
        char *p = resolve_path(s + 8);
        if (p) cfg->preloads[cfg->n_preloads++] = p;
      }
    } else if (strncmp(s, "arg=", 4) == 0) {
      if (cfg->n_args < MAX_ITEMS) cfg->args[cfg->n_args++] = expand_root(s + 4);
    } else if (strncmp(s, "env=", 4) == 0) {
      char *assign = expand_root(s + 4);
      if (assign) {
        char *eq = strchr(assign, '=');
        if (eq) { *eq = 0; setenv(assign, eq + 1, 1); }
        free(assign);
      }
    }
  }
  fclose(f);
  return cfg->binary ? 0 : -1;
}

/* Copy a regular file into an anonymous memfd. The linker maps from this fd; no file in
 * app-private storage is ever executed or mmap(PROT_EXEC)'d by SELinux. */
static int file_to_memfd(const char *path, const char *mfd_name, off_t *out_size, int cloexec) {
  int in = open(path, O_RDONLY | O_CLOEXEC);
  if (in < 0) { fprintf(stderr, "%s: open %s: %s\n", g_cmd, path, strerror(errno)); return -1; }
  struct stat st;
  if (fstat(in, &st) || !S_ISREG(st.st_mode)) { close(in); return -1; }
  int mfd = memfd_create(mfd_name, cloexec ? MFD_CLOEXEC : 0);
  if (mfd < 0) { fprintf(stderr, "%s: memfd_create: %s\n", g_cmd, strerror(errno)); close(in); return -1; }
  if (ftruncate(mfd, st.st_size)) { close(in); close(mfd); return -1; }
  char *buf = malloc(1 << 20);
  if (!buf) { close(in); close(mfd); return -1; }
  off_t total = 0;
  while (1) {
    ssize_t n = read(in, buf, 1 << 20);
    if (n < 0) { if (errno == EINTR) continue; break; }
    if (n == 0) break;
    ssize_t off = 0;
    while (off < n) {
      ssize_t w = write(mfd, buf + off, (size_t)(n - off));
      if (w < 0) { if (errno == EINTR) continue; break; }
      off += w;
    }
    if (off != n) { total = -1; break; }
    total += n;
  }
  free(buf);
  close(in);
  if (total != st.st_size) { close(mfd); return -1; }
  lseek(mfd, 0, SEEK_SET);
  *out_size = st.st_size;
  return mfd;
}

static void *dlopen_pack_file(const char *path, const char *link_name) {
  off_t size = 0;
  int fd = file_to_memfd(path, "octool", &size, 1);
  if (fd < 0) return NULL;
  android_dlextinfo ext;
  memset(&ext, 0, sizeof ext);
  ext.flags = ANDROID_DLEXT_USE_LIBRARY_FD;
  ext.library_fd = (uint64_t)fd;
  dlerror();
  void *h = android_dlopen_ext(link_name, RTLD_NOW | RTLD_GLOBAL, &ext);
  close(fd);
  if (!h) fprintf(stderr, "%s: dlopen %s: %s\n", g_cmd, link_name, dlerror() ? dlerror() : "failed");
  return h;
}

/* --- dlopen interposer for tools that load plugins from app storage ---
 * rustc loads procedural-macro crates with dlopen() from the cargo target directory (app-private
 * files, which SELinux/W^X does not let bionic mmap PROT_EXEC directly). Intercept dlopen and map
 * such files from a memfd, like the pack binaries themselves. System/app libraries pass through. */
static void *(*g_real_dlopen)(const char *, int);

static int should_redirect_dlopen(const char *path) {
  if (!path || path[0] != '/') return 0;
  if (!strncmp(path, "/system/", 8) || !strncmp(path, "/apex/", 6) ||
      !strncmp(path, "/vendor/", 8) || !strncmp(path, "/product/", 9) ||
      !strncmp(path, "/odm/", 5) || !strncmp(path, "/data/app/", 10) ||
      !strncmp(path, "/memfd:", 7))
    return 0;
  struct stat st;
  if (stat(path, &st) || !S_ISREG(st.st_mode)) return 0;
  return 1;
}

static void *dlopen_from_memfd(const char *path, int flags) {
  off_t size = 0;
  int fd = file_to_memfd(path, "octool_lib", &size, 1);
  if (fd < 0) return NULL;
  android_dlextinfo ext;
  memset(&ext, 0, sizeof ext);
  ext.flags = ANDROID_DLEXT_USE_LIBRARY_FD;
  ext.library_fd = (uint64_t)fd;
  dlerror();
  void *h = android_dlopen_ext(path, flags, &ext);
  close(fd);
  if (!h) fprintf(stderr, "oc-dlopen %s: %s\n", path, dlerror() ? dlerror() : "failed");
  return h;
}

__attribute__((visibility("default")))
void *dlopen(const char *filename, int flags) {
  if (should_redirect_dlopen(filename)) return dlopen_from_memfd(filename, flags);
  if (!g_real_dlopen) g_real_dlopen = (void *(*)(const char *, int))dlsym(RTLD_NEXT, "dlopen");
  if (g_real_dlopen) return g_real_dlopen(filename, flags);
  return android_dlopen_ext(filename, flags, NULL);
}

/* --- static PIE mapping (same approach as zstd_cli_loader) --- */
static uintptr_t align_down2(uintptr_t x, uintptr_t a) { return x & ~(a - 1); }
static uintptr_t align_up2(uintptr_t x, uintptr_t a) { return (x + a - 1) & ~(a - 1); }
static int prot_of(uint32_t flags) {
  int p = 0;
  if (flags & PF_R) p |= PROT_READ;
  if (flags & PF_W) p |= PROT_WRITE;
  if (flags & PF_X) p |= PROT_EXEC;
  return p;
}
static void jump_to_entry(uintptr_t sp, uintptr_t entry) __attribute__((noreturn));
static void jump_to_entry(uintptr_t sp, uintptr_t entry) {
  /* Linux starts a static executable with general registers zeroed (x0=0 is the rtld_fini
   * argument glibc passes to __libc_start_main and registers with __cxa_atexit). Loader
   * leftovers in x0 caused a bogus atexit handler (= stack address) and SIGSEGV at exit. */
  __asm__ volatile(
    "mov x16, %1\n"
    "mov sp, %0\n"
    "mov x0, xzr\n mov x1, xzr\n mov x2, xzr\n mov x3, xzr\n"
    "mov x4, xzr\n mov x5, xzr\n mov x6, xzr\n mov x7, xzr\n"
    "mov x8, xzr\n mov x9, xzr\n mov x10, xzr\n mov x11, xzr\n"
    "mov x12, xzr\n mov x13, xzr\n mov x14, xzr\n mov x15, xzr\n"
    "mov x17, xzr\n mov x18, xzr\n mov x19, xzr\n mov x20, xzr\n"
    "mov x21, xzr\n mov x22, xzr\n mov x23, xzr\n mov x24, xzr\n"
    "mov x25, xzr\n mov x26, xzr\n mov x27, xzr\n mov x28, xzr\n"
    "mov x29, xzr\n mov x30, xzr\n"
    "br x16\n"
    : : "r"(sp), "r"(entry) : "memory");
  __builtin_unreachable();
}

static int run_static(const char *path, int argc, char **argv, char **envp) {
  int fd = open(path, O_RDONLY | O_CLOEXEC);
  if (fd < 0) { fprintf(stderr, "%s: open %s: %s\n", g_cmd, path, strerror(errno)); return 127; }
  struct stat st;
  if (fstat(fd, &st)) { close(fd); return 127; }
  unsigned char *file = mmap(NULL, (size_t)st.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
  close(fd);
  if (file == MAP_FAILED) { perror("mmap static"); return 127; }
  const Elf64_Ehdr *eh = (const Elf64_Ehdr *)file;
  if (memcmp(eh->e_ident, ELFMAG, SELFMAG) || eh->e_ident[EI_CLASS] != ELFCLASS64 || eh->e_machine != EM_AARCH64) {
    fprintf(stderr, "%s: not an aarch64 ELF payload\n", g_cmd); return 127;
  }
  const Elf64_Phdr *ph = (const Elf64_Phdr *)(file + eh->e_phoff);
  uintptr_t min_v = UINTPTR_MAX, max_v = 0, max_align = 4096;
  for (int i = 0; i < eh->e_phnum; i++) {
    if (ph[i].p_type == PT_INTERP) {
      fprintf(stderr, "%s: dynamic ELF in static tool config\n", g_cmd); return 127;
    }
    if (ph[i].p_type != PT_LOAD) continue;
    uintptr_t s = ph[i].p_vaddr, e = s + ph[i].p_memsz;
    if (s < min_v) min_v = s;
    if (e > max_v) max_v = e;
    if (ph[i].p_align > max_align) max_align = ph[i].p_align;
  }
  uintptr_t min_page = align_down2(min_v, 4096), max_page = align_up2(max_v, 4096);
  size_t span = max_page - min_page;
  int fixed_exec = (eh->e_type == ET_EXEC);
  uintptr_t base = 0;
  if (!fixed_exec) {
    void *raw = mmap(NULL, span + max_align, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (raw == MAP_FAILED) { perror("mmap reserve"); return 127; }
    base = align_up2((uintptr_t)raw + min_v, max_align) - min_v;
    if ((uintptr_t)raw < base) munmap(raw, base - (uintptr_t)raw);
    uintptr_t end_reserved = (uintptr_t)raw + span + max_align;
    if (base + span < end_reserved) munmap((void *)(base + span), end_reserved - (base + span));
  }
  for (int i = 0; i < eh->e_phnum; i++) {
    if (ph[i].p_type != PT_LOAD) continue;
    uintptr_t seg_s = align_down2(base + ph[i].p_vaddr, 4096);
    uintptr_t seg_e = align_up2(base + ph[i].p_vaddr + ph[i].p_memsz, 4096);
    void *m = mmap((void *)seg_s, seg_e - seg_s, PROT_READ | PROT_WRITE,
                   MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0);
    if (m == MAP_FAILED) { perror("mmap seg"); return 127; }
    if (ph[i].p_filesz) memcpy((void *)(base + ph[i].p_vaddr), file + ph[i].p_offset, ph[i].p_filesz);
  }
  uintptr_t phdr_addr = 0;
  for (int i = 0; i < eh->e_phnum; i++) {
    if (ph[i].p_type == PT_LOAD && eh->e_phoff >= ph[i].p_offset &&
        eh->e_phoff < ph[i].p_offset + ph[i].p_filesz) {
      phdr_addr = base + (uintptr_t)(ph[i].p_vaddr + (eh->e_phoff - ph[i].p_offset));
    }
  }
  for (int i = 0; i < eh->e_phnum; i++) {
    if (ph[i].p_type != PT_LOAD) continue;
    uintptr_t seg_s = align_down2(base + ph[i].p_vaddr, 4096);
    uintptr_t seg_e = align_up2(base + ph[i].p_vaddr + ph[i].p_memsz, 4096);
    if (mprotect((void *)seg_s, seg_e - seg_s, prot_of(ph[i].p_flags))) { perror("mprotect"); return 127; }
  }
  uintptr_t entry_point = base + eh->e_entry;
  int envc = 0; while (envp && envp[envc]) envc++;
  int afd = open("/proc/self/auxv", O_RDONLY);
  if (afd < 0) { perror("auxv"); return 127; }
  size_t au_raw[256]; ssize_t an = read(afd, au_raw, sizeof au_raw); close(afd);
  if (an <= 0) return 127;
  size_t aux[512]; int ac = 0;
  for (int i = 0; i + 1 < an / (ssize_t)sizeof(size_t); i += 2) {
    size_t t = au_raw[i], v = au_raw[i + 1];
    if (t == AT_NULL) break;
    if (t == AT_PHDR) v = phdr_addr;
    else if (t == AT_PHENT) v = eh->e_phentsize;
    else if (t == AT_PHNUM) v = eh->e_phnum;
    else if (t == AT_PAGESZ) v = 4096;
    else if (t == AT_BASE) v = 0;
    else if (t == AT_ENTRY) v = entry_point;
    else if (t == AT_EXECFN) v = (size_t)argv[0];
    else if (t == AT_SECURE) v = 0;
    aux[ac++] = t; aux[ac++] = v;
  }
  aux[ac++] = AT_NULL; aux[ac++] = 0;
  munmap(file, (size_t)st.st_size);
  size_t stack_sz = 8 * 1024 * 1024;
  char *stk = mmap(NULL, stack_sz, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  if (stk == MAP_FAILED) { perror("mmap stack"); return 127; }
  uintptr_t top = (uintptr_t)(stk + stack_sz) & ~15ULL;
  uintptr_t *sp = (uintptr_t *)(top - (size_t)(1 + argc + 1 + envc + 1) * 8 - (size_t)ac * 8);
  sp = (uintptr_t *)((uintptr_t)sp & ~15ULL);
  uintptr_t *w = sp;
  *w++ = (uintptr_t)argc;
  for (int i = 0; i < argc; i++) *w++ = (uintptr_t)argv[i];
  *w++ = 0;
  for (int i = 0; i < envc; i++) *w++ = (uintptr_t)envp[i];
  *w++ = 0;
  for (int i = 0; i < ac; i++) *w++ = aux[i];
  jump_to_entry((uintptr_t)sp, entry_point);
}

/* --- dynamic main discovery --- */
struct MainSearch {
  const char *needle;
  uintptr_t base;
  uintptr_t min_v;
  uintptr_t max_v;
  int found_base;
};

static int find_main_phdr(struct dl_phdr_info *info, size_t sz, void *data) {
  (void)sz;
  struct MainSearch *s = (struct MainSearch *)data;
  if (!info->dlpi_name || !strstr(info->dlpi_name, s->needle)) return 0;
  s->base = info->dlpi_addr;
  s->found_base = 1;
  uintptr_t lo = UINTPTR_MAX, hi = 0;
  for (int i = 0; i < info->dlpi_phnum; i++) {
    const Elf64_Phdr *p = (const Elf64_Phdr *)&info->dlpi_phdr[i];
    if (p->p_type != PT_LOAD) continue;
    uintptr_t a = p->p_vaddr + info->dlpi_addr;
    uintptr_t b = a + p->p_memsz;
    if (a < lo) lo = a;
    if (b > hi) hi = b;
  }
  s->min_v = lo;
  s->max_v = hi;
  return 1;
}

/* Fallback for tools that don't export `main`: bionic's crt1 passes main in x2 to
 * __libc_start_main; recover the GOT slot loaded into x2 from `_start` instructions. */
static uintptr_t find_main_from_entry(uintptr_t base, uintptr_t min_v, uintptr_t max_v) {
  (void)min_v; (void)max_v;
  uintptr_t entry = base + ((const Elf64_Ehdr *)base)->e_entry;
  const uint32_t *ins = (const uint32_t *)entry;
  uintptr_t page2 = 0;
  int have_page = 0;
  for (int i = 0; i < 120; i++) {
    uint32_t w = ins[i];
    if (w == 0) break;
    if ((w & 0x9F000000u) == 0x90000000u && (w & 31u) == 2u) { // adrp x2, label
      int64_t immlo = (int64_t)((w >> 29) & 3u);
      int64_t immhi = (int64_t)((w >> 5) & 0x7ffffu);
      int64_t imm = ((immhi << 2) | immlo) << 12;
      if (imm & (1ll << 32)) imm |= ~((1ll << 33) - 1);
      uintptr_t pc = (entry + (uintptr_t)i * 4u) & ~(uintptr_t)0xfff;
      page2 = pc + (uintptr_t)imm;
      have_page = 1;
    } else if (have_page && (w & 0xFFC00000u) == 0xF9400000u &&
               ((w >> 5) & 31u) == 2u && (w & 31u) == 2u) { // ldr x2, [x2, #imm12]
      uint64_t imm12 = (w >> 10) & 0xfffu;
      uintptr_t slot = page2 + imm12 * 8u;
      void *p = *(void **)slot;
      if (p) return (uintptr_t)p;
    }
  }
  return 0;
}

static int run_dynamic(const struct Config *cfg, int argc, char **argv, char **envp) {
  for (int i = 0; i < cfg->n_preloads; i++) {
    const char *path = cfg->preloads[i];
    if (!dlopen_pack_file(path, base_name(path))) return 127;
  }
  const char *bin = cfg->binary;
  const char *link = "liboctool_main.so";
  off_t size = 0;
  int fd = file_to_memfd(bin, "octool_main", &size, 1);
  if (fd < 0) return 127;
  android_dlextinfo ext;
  memset(&ext, 0, sizeof ext);
  ext.flags = ANDROID_DLEXT_USE_LIBRARY_FD;
  ext.library_fd = (uint64_t)fd;
  dlerror();
  void *h = android_dlopen_ext(link, RTLD_NOW | RTLD_GLOBAL, &ext);
  close(fd);
  if (!h) { fprintf(stderr, "%s: dlopen main %s: %s\n", g_cmd, bin, dlerror() ? dlerror() : "failed"); return 127; }
  g_loaded_main = 1;
  void *mainp = dlsym(h, "main");
  if (!mainp) {
    struct MainSearch s; memset(&s, 0, sizeof s); s.needle = "memfd:octool_main";
    dl_iterate_phdr(find_main_phdr, &s);
    if (!s.found_base) { fprintf(stderr, "%s: loaded main image base not found\n", g_cmd); return 127; }
    mainp = (void *)find_main_from_entry(s.base, s.min_v, s.max_v);
    if (!mainp) { fprintf(stderr, "%s: main symbol not exported/found in %s\n", g_cmd, bin); return 127; }
  }
  typedef int (*main_fn)(int, char **, char **);
  return ((main_fn)mainp)(argc, argv, envp ? envp : environ);
}

/* --- Go PIE binaries ---
 * Go on Android links an ET_DYN PIE with PT_INTERP and no C `main`. Its entry point is Go's
 * rt0 stub, which reads argc/argv/envp/auxv from the initial stack pointer. Map it like a DSO
 * (relocations via android_dlopen_ext) and enter its e_entry with a fresh Linux-style stack. */
static uint16_t rd16(const unsigned char *p) { return (uint16_t)(p[0] | (p[1] << 8)); }
static uint32_t rd32(const unsigned char *p) {
  return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}
static uint64_t rd64(const unsigned char *p) {
  return (uint64_t)rd32(p) | ((uint64_t)rd32(p + 4) << 32);
}
static int elf_is_go(const char *path) {
  int fd = open(path, O_RDONLY | O_CLOEXEC);
  if (fd < 0) return 0;
  unsigned char eh[64];
  if (read(fd, eh, sizeof eh) != (ssize_t)sizeof eh || memcmp(eh, ELFMAG, SELFMAG) != 0 ||
      eh[4] != ELFCLASS64 || rd16(eh + 18) != EM_AARCH64) { close(fd); return 0; }
  uint64_t shoff = rd64(eh + 40);
  uint16_t shentsize = rd16(eh + 58), shnum = rd16(eh + 60), shstrndx = rd16(eh + 62);
  if (!shoff || !shnum || shstrndx >= shnum || shentsize < 64) { close(fd); return 0; }
  unsigned char *sh = malloc((size_t)shentsize * shnum);
  if (!sh) { close(fd); return 0; }
  if (pread(fd, sh, (size_t)shentsize * shnum, (off_t)shoff) != (ssize_t)((size_t)shentsize * shnum)) { free(sh); close(fd); return 0; }
  const unsigned char *strsh = sh + (size_t)shstrndx * shentsize;
  uint64_t stroff = rd64(strsh + 24), strsize = rd64(strsh + 32);
  char *names = strsize && strsize < (16u << 20) ? malloc((size_t)strsize) : NULL;
  int found = 0;
  if (names && pread(fd, names, (size_t)strsize, (off_t)stroff) == (ssize_t)strsize) {
    for (uint16_t i = 0; i < shnum && !found; i++) {
      uint32_t noff = rd32(sh + (size_t)i * shentsize);
      if (noff < strsize) {
        const char *nm = names + noff;
        if (!strcmp(nm, ".gopclntab") || !strcmp(nm, ".note.go.buildid")) found = 1;
      }
    }
  }
  free(names); free(sh); close(fd);
  return found;
}
static int run_go(const struct Config *cfg, int argc, char **argv, char **envp) {
  for (int i = 0; i < cfg->n_preloads; i++) {
    const char *path = cfg->preloads[i];
    if (!dlopen_pack_file(path, base_name(path))) return 127;
  }
  const char *bin = cfg->binary;
  const char *link = "liboctool_go.so";
  off_t size = 0;
  int fd = file_to_memfd(bin, "octool_go", &size, 1);
  if (fd < 0) return 127;
  android_dlextinfo ext; memset(&ext, 0, sizeof ext);
  ext.flags = ANDROID_DLEXT_USE_LIBRARY_FD; ext.library_fd = (uint64_t)fd;
  dlerror();
  void *h = android_dlopen_ext(link, RTLD_NOW | RTLD_GLOBAL, &ext);
  close(fd);
  if (!h) { const char *e = dlerror(); fprintf(stderr, "%s: load Go image %s: %s\n", g_cmd, bin, e ? e : "failed"); return 127; }
  struct MainSearch ms; memset(&ms, 0, sizeof ms); ms.needle = "octool_go";
  dl_iterate_phdr(find_main_phdr, &ms);
  if (!ms.found_base) { fprintf(stderr, "%s: Go image base not found\n", g_cmd); return 127; }
  uintptr_t base = ms.base;
  /* Go's first PT_LOAD may start at vaddr 0x10000 (offset 0), so the ELF header is not at
   * `base`; read e_entry/phdrs from the file. */
  Elf64_Ehdr eh;
  int efd = open(bin, O_RDONLY | O_CLOEXEC);
  if (efd < 0 || read(efd, &eh, sizeof eh) != (ssize_t)sizeof eh) { if (efd >= 0) close(efd); return 127; }
  Elf64_Phdr phdrs[32];
  int nph = eh.e_phnum > 32 ? 32 : eh.e_phnum;
  if (pread(efd, phdrs, (size_t)nph * sizeof(Elf64_Phdr), (off_t)eh.e_phoff) != (ssize_t)((size_t)nph * sizeof(Elf64_Phdr))) { close(efd); return 127; }
  close(efd);
  uintptr_t entry = base + (uintptr_t)eh.e_entry;
  uintptr_t phdr_addr = 0;
  for (int i = 0; i < nph; i++) {
    if (phdrs[i].p_type == PT_LOAD && eh.e_phoff >= phdrs[i].p_offset &&
        eh.e_phoff < phdrs[i].p_offset + phdrs[i].p_filesz) {
      phdr_addr = base + (uintptr_t)(phdrs[i].p_vaddr + (eh.e_phoff - phdrs[i].p_offset));
    }
  }
  int envc = 0; while (envp && envp[envc]) envc++;
  int afd = open("/proc/self/auxv", O_RDONLY);
  if (afd < 0) { perror("auxv"); return 127; }
  size_t au_raw[256]; ssize_t an = read(afd, au_raw, sizeof au_raw); close(afd);
  if (an <= 0) return 127;
  size_t aux[512]; int ac = 0;
  for (int i = 0; i + 1 < an / (ssize_t)sizeof(size_t); i += 2) {
    size_t t = au_raw[i], v = au_raw[i + 1];
    if (t == AT_NULL) break;
    if (t == AT_PHDR) v = phdr_addr;
    else if (t == AT_PHENT) v = eh.e_phentsize;
    else if (t == AT_PHNUM) v = eh.e_phnum;
    else if (t == AT_PAGESZ) v = 4096;
    else if (t == AT_BASE) v = 0;
    else if (t == AT_ENTRY) v = entry;
    else if (t == AT_EXECFN) v = (size_t)(argv && argc ? argv[0] : bin);
    else if (t == AT_SECURE) v = 0;
    aux[ac++] = t; aux[ac++] = v;
  }
  aux[ac++] = AT_NULL; aux[ac++] = 0;
  /* Keep the initial stack inside the process's pthread stack: runtime/cgo validates
   * pthread_getattr_np() bounds against g0.stackhi (the entry SP). A fresh mmap stack
   * trips "runtime/cgo: bad stack bounds" for cgo/net binaries. */
  char stack_frame[65536] __attribute__((aligned(16)));
  size_t words = 1 + (size_t)argc + 1 + (size_t)envc + 1 + (size_t)ac;
  if (words * sizeof(uintptr_t) + 64 > sizeof(stack_frame)) return 127;
  uintptr_t top = (uintptr_t)(stack_frame + sizeof(stack_frame)) & ~15ULL;
  uintptr_t *sp = (uintptr_t *)(top - words * sizeof(uintptr_t));
  sp = (uintptr_t *)((uintptr_t)sp & ~15ULL);
  uintptr_t *w = sp;
  *w++ = (uintptr_t)argc;
  for (int i = 0; i < argc; i++) *w++ = (uintptr_t)argv[i];
  *w++ = 0;
  for (int i = 0; i < envc; i++) *w++ = (uintptr_t)envp[i];
  *w++ = 0;
  for (int i = 0; i < ac; i++) *w++ = (uintptr_t)aux[i];
  jump_to_entry((uintptr_t)sp, entry);
}

static void setup_default_env(const char *root) {
  snprintf(g_files_dir, sizeof g_files_dir, "%s", root ? root : "");
  char *slash = strrchr(g_files_dir, '/');
  if (slash) *slash = 0;
  snprintf(g_bin_dir, sizeof g_bin_dir, "%s/local-opencode/bin", g_files_dir);
  snprintf(g_tmp_dir, sizeof g_tmp_dir, "%s/local-opencode/tmp", g_files_dir);
  if (!getenv("TMPDIR") || !*getenv("TMPDIR")) setenv("TMPDIR", g_tmp_dir, 1);
  if (!getenv("HOME") || !*getenv("HOME")) {
    char home[PATH_MAX];
    snprintf(home, sizeof home, "%s/local-opencode/home", g_files_dir);
    setenv("HOME", home, 1);
  }
  if (!getenv("LANG") || !*getenv("LANG")) setenv("LANG", "C.UTF-8", 1);
  if (!getenv("LC_ALL") || !*getenv("LC_ALL")) setenv("LC_ALL", "C.UTF-8", 1);
  setenv("OC_TOOLCHAIN_BIN", g_bin_dir, 1);
  if (!getenv("PATH") || !*getenv("PATH")) {
    char path[PATH_MAX * 2];
    snprintf(path, sizeof path, "%s:/system/bin", g_bin_dir);
    setenv("PATH", path, 1);
  }
}

static void set_program_path(const char *arg0) {
  if (!arg0 || !*arg0) arg0 = g_cmd ? g_cmd : "tool";
  if (arg0[0] == '/') {
    snprintf(g_prog_path, sizeof g_prog_path, "%s", arg0);
  } else if (strchr(arg0, '/')) {
    char cwd[PATH_MAX];
    if (getcwd(cwd, sizeof cwd))
      snprintf(g_prog_path, sizeof g_prog_path, "%s/%s", cwd, arg0);
    else
      snprintf(g_prog_path, sizeof g_prog_path, "%s", arg0);
  } else {
    const char *bin = g_bin_dir[0] ? g_bin_dir : getenv("OPENCODE_BIN");
    if (bin && *bin)
      snprintf(g_prog_path, sizeof g_prog_path, "%s/%s", bin, arg0);
    else
      snprintf(g_prog_path, sizeof g_prog_path, "%s", arg0);
  }
  setenv("OC_PROGRAM_NAME", g_prog_path, 1);
  setenv("OC_PROGRAM_PATH", g_prog_path, 1);
}

static int elf_is_static_or_exec(const char *path) {
  int fd = open(path, O_RDONLY | O_CLOEXEC);
  if (fd < 0) return 0;
  Elf64_Ehdr eh;
  int result = 0;
  if (read(fd, &eh, sizeof eh) == (ssize_t)sizeof eh && memcmp(eh.e_ident, ELFMAG, SELFMAG) == 0 &&
      eh.e_ident[EI_CLASS] == ELFCLASS64 && eh.e_machine == EM_AARCH64) {
    if (eh.e_type == ET_EXEC) result = 1;
    else if (eh.e_type == ET_DYN) {
      Elf64_Phdr phdrs[64];
      int n = eh.e_phnum > 64 ? 64 : eh.e_phnum;
      int has_interp = 0;
      if (pread(fd, phdrs, (size_t)n * sizeof(Elf64_Phdr), (off_t)eh.e_phoff) ==
          (ssize_t)((size_t)n * sizeof(Elf64_Phdr))) {
        for (int i = 0; i < n; i++) if (phdrs[i].p_type == PT_INTERP) has_interp = 1;
      }
      if (!has_interp) result = 1;
    }
  }
  close(fd);
  return result;
}

static int run_script_target(const char *bin, int argc, char **argv) {
  int fd = open(bin, O_RDONLY | O_CLOEXEC);
  if (fd < 0) return -1;
  char sample[512];
  ssize_t n = read(fd, sample, sizeof sample - 1);
  close(fd);
  if (n < 0) return -1;
  if (n >= 4 && (unsigned char)sample[0] == 0x7f && sample[1] == 'E' &&
      sample[2] == 'L' && sample[3] == 'F') return -1;
  sample[n] = 0;
  const char *script = (argc > 0 && argv[0] && *argv[0]) ? argv[0] : bin;
  char interp[256] = "";
  char firstarg[256] = "";
  if (n >= 2 && sample[0] == '#' && sample[1] == '!') {
    char *p = sample + 2;
    while (*p == ' ' || *p == '\t') p++;
    char *q = interp;
    while (*p && *p != ' ' && *p != '\t' && *p != '\n' && *p != '\r' && q < interp + sizeof(interp) - 1) *q++ = *p++;
    *q = 0;
    while (*p == ' ' || *p == '\t') p++;
    q = firstarg;
    while (*p && *p != ' ' && *p != '\t' && *p != '\n' && *p != '\r' && q < firstarg + sizeof(firstarg) - 1) *q++ = *p++;
    *q = 0;
  }
  const char *target = "bash";
  if (interp[0]) {
    const char *base = base_name(interp);
    if (!strcmp(base, "env")) {
      if (!firstarg[0]) {
        fprintf(stderr, "%s: #!/usr/bin/env script has no interpreter\n", g_cmd);
        return 127;
      }
      target = firstarg;
    } else if (!strcmp(base, "sh") || !strcmp(base, "bash") || !strcmp(base, "dash")) {
      target = "bash";
    } else {
      target = base;
    }
  }
  char **ea = calloc((size_t)argc + 3, sizeof(char *));
  if (!ea) return 127;
  int k = 0;
  ea[k++] = (char *)target;
  ea[k++] = (char *)script;
  for (int i = 1; i < argc; i++) ea[k++] = argv[i];
  ea[k] = NULL;
  execvp(target, ea);
  fprintf(stderr, "%s: exec %s %s: %s\n", g_cmd, target, script, strerror(errno));
  return 127;
}

static unsigned long g_spawn_seq;
static int run_via_linker64(const char *bin, int argc, char **argv, char **envp) {
  off_t size = 0;
  int mfd = file_to_memfd(bin, "octool_exec", &size, 0);
  if (mfd < 0) return 127;
  const char *tmp = getenv("TMPDIR");
    if (!tmp || !*tmp) tmp = g_tmp_dir;
  if (!tmp || !*tmp) tmp = "/data/local/tmp";
  char dir[PATH_MAX], linkpath[PATH_MAX], fdpath[64];
  snprintf(dir, sizeof dir, "%s/.oclink-%d-%lu", tmp, (int)getpid(), ++g_spawn_seq);
  if (mkdir(dir, 0700) != 0 && errno != EEXIST) snprintf(dir, sizeof dir, "%s", tmp);
  snprintf(fdpath, sizeof fdpath, "/proc/self/fd/%d", mfd);
  const char *prog0 = (argc > 0 && argv[0] && *argv[0]) ? argv[0] : bin;
  const char *base = base_name(prog0);
  if (!base || !*base) base = "prog";
  snprintf(linkpath, sizeof linkpath, "%s/%s", dir, base);
  if (symlink(fdpath, linkpath) != 0) snprintf(linkpath, sizeof linkpath, "%s", fdpath);
  setenv("OC_PROGRAM_NAME", prog0, 1);
  pid_t pid = fork();
  if (pid < 0) {
    int saved = errno;
    close(mfd);
    if (strcmp(dir, tmp) != 0) { unlink(linkpath); rmdir(dir); }
    errno = saved;
    perror("oc-run fork");
    return 127;
  }
  if (pid == 0) {
    char **largv = calloc((size_t)argc + 3, sizeof(char *));
    if (!largv) _exit(127);
    largv[0] = (char *)"/system/bin/linker64";
    largv[1] = linkpath;
    for (int i = 1; i < argc; i++) largv[i + 1] = argv[i];
    largv[argc + 1] = NULL;
    execve("/system/bin/linker64", largv, envp ? envp : environ);
    fprintf(stderr, "%s: exec linker64: %s\n", g_cmd, strerror(errno));
    _exit(127);
  }
  close(mfd);
  int status = 0;
  while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
  unlink(linkpath);
  if (strcmp(dir, tmp) != 0) rmdir(dir);
  if (WIFEXITED(status)) return WEXITSTATUS(status);
  if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
  return 127;
}

int main(int argc, char **argv, char **envp) {
  if (argc < 1 || !argv[0]) return 127;
  install_crash_handler();
  g_root = getenv("OC_TOOLCHAINS_DIR");
  if (!g_root || !*g_root) { fprintf(stderr, "OC_TOOLCHAINS_DIR is not set\n"); return 127; }
  setup_default_env(g_root);
  char cmd_buf[256];
  const char *cmd = base_name(argv[0]);
  char conf[MAX_LINE];
  snprintf(conf, sizeof conf, "%s/tools/%s.conf", g_root, cmd);
  if (!path_exists(conf)) {
    const char *active = getenv("OC_ACTIVE_TOOL");
    if (active && *active) {
      snprintf(cmd_buf, sizeof cmd_buf, "%s", active);
      cmd = cmd_buf;
      snprintf(conf, sizeof conf, "%s/tools/%s.conf", g_root, cmd);
    }
  }
  if (!path_exists(conf)) {
    fprintf(stderr, "%s: no tool config (set OC_TOOLCHAINS_DIR, install a toolchain pack): %s\n", cmd, conf);
    return 127;
  }
  g_cmd = cmd;
  setenv("OC_ACTIVE_TOOL", cmd, 1);
  struct Config cfg; memset(&cfg, 0, sizeof cfg);
  if (read_config(conf, &cfg) != 0) { fprintf(stderr, "%s: bad config %s\n", cmd, conf); return 127; }

  /* `oc-runner <executable> [args...]` (used as cargo's target runner): execute the given dynamic
   * PIE payload instead of the one configured in oc-runner.conf. */
  if (!strcmp(cmd, "oc-runner") || !strcmp(cmd, "oc-run")) {
    if (argc < 2 || !argv[1]) { fprintf(stderr, "oc-runner: missing executable\n"); return 125; }
    free(cfg.binary);
    cfg.binary = strdup(argv[1]);
    argv += 1;
    argc -= 1;
  }

  /* Remember the invoked tool path (for argv[0] and /proc/self/exe emulation). */
  set_program_path(argc > 0 ? argv[0] : cmd);

  /* Script tools (meson/autoconf/automake/...) live in app-private storage, which Android W^X
   * forbids executing directly. Run them through an interpreter already in PATH (bundled bash or
   * the app's standalone python3), passing the pack script path as the first argument. */
  if (cfg.type_script) {
    if (!cfg.interpreter || !*cfg.interpreter) {
      fprintf(stderr, "%s: script config has no interpreter\n", cmd);
      return 127;
    }
    char *interp = expand_root(cfg.interpreter);
    if (!interp) return 127;
    char **eargv = calloc((size_t)argc + cfg.n_args + 3, sizeof(char *));
    if (!eargv) return 127;
    int eo = 0;
    eargv[eo++] = interp;
    for (int i = 0; i < cfg.n_args; i++) eargv[eo++] = cfg.args[i];
    eargv[eo++] = cfg.binary;
    for (int i = 1; i < argc; i++) eargv[eo++] = argv[i];
    eargv[eo] = NULL;
    execvp(interp, eargv);
    fprintf(stderr, "%s: exec %s: %s\n", cmd, interp, strerror(errno));
    return 127;
  }

  /* Prepend pack-specific driver args unless this is a clang -cc1 helper invocation. */
  int is_cc1 = 0;
  for (int i = 1; i < argc; i++) {
    if (!strcmp(argv[i], "-cc1") || !strcmp(argv[i], "-cc1as")) { is_cc1 = 1; break; }
  }
  int extra = (is_cc1 ? 0 : cfg.n_args);
  char **nargv = calloc((size_t)argc + extra + 1, sizeof(char *));
  if (!nargv) return 127;
  int out = 0;
  nargv[out++] = g_prog_path[0] ? g_prog_path : argv[0];
  if (!is_cc1) for (int i = 0; i < cfg.n_args; i++) nargv[out++] = cfg.args[i];
  for (int i = 1; i < argc; i++) nargv[out++] = argv[i];
  nargv[out] = NULL;
  char **env = environ;
  if (cfg.type_static) return run_static(cfg.binary, out, nargv, env);
  if (strcmp(cmd, "oc-run") == 0 || strcmp(cmd, "oc-runner") == 0) {
    int script_result = run_script_target(cfg.binary, out, nargv);
    if (script_result != -1) return script_result;
    if (elf_is_static_or_exec(cfg.binary)) return run_static(cfg.binary, out, nargv, env);
    if (elf_is_go(cfg.binary)) return run_go(&cfg, out, nargv, env);
    return run_via_linker64(cfg.binary, out, nargv, env);
  }
  if (elf_is_go(cfg.binary)) return run_go(&cfg, out, nargv, env);
  return run_dynamic(&cfg, out, nargv, env);
}
