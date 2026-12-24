/* Static-musl path shim for OpenCode Local userland tools.
 * Maps /tmp -> $TMPDIR, /bin -> /system/bin, /usr/bin -> $OPENCODE_BIN.
 * Linked into static bash/coreutils with -Wl,--wrap=open,... so Android's read-only
 * /tmp owned by shell is not touched. */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

static const char *oc_map(const char *path, char *buf, size_t cap) {
  if (!path || !*path) return path;
  if (!strcmp(path, "/tmp") || !strncmp(path, "/tmp/", 5)) {
    const char *tmp = getenv("TMPDIR");
    if (!tmp || !*tmp) return path;
    snprintf(buf, cap, "%s%s", tmp, path + 4);
    return buf;
  }
  if (!strcmp(path, "/bin") || !strncmp(path, "/bin/", 5)) {
    snprintf(buf, cap, "/system/bin%s", path + 4);
    return buf;
  }
  if (!strcmp(path, "/usr/bin") || !strncmp(path, "/usr/bin/", 9)) {
    const char *bin = getenv("OPENCODE_BIN");
    if (!bin || !*bin) return path;
    snprintf(buf, cap, "%s%s", bin, path + 8);
    return buf;
  }
  return path;
}

static int oc_system_path(const char *p) {
  return !strncmp(p, "/system/", 8) || !strncmp(p, "/apex/", 6) ||
         !strncmp(p, "/vendor/", 8) || !strncmp(p, "/product/", 9) ||
         !strncmp(p, "/odm/", 5) || !strncmp(p, "/data/app/", 10) ||
         !strncmp(p, "/memfd:", 7) || !strncmp(p, "/dev/", 5) ||
         !strcmp(p, "/bin") || !strncmp(p, "/bin/", 5) ||
         !strncmp(p, "/proc/", 6);
}
static int oc_symlink_native(const char *path) {
  char buf[PATH_MAX];
  ssize_t n = readlink(path, buf, sizeof buf - 1);
  if (n <= 0) return 0;
  buf[n] = 0;
  return !strncmp(buf, "/data/app/", 10);
}
static void oc_boost_stat(const char *path, struct stat *st) {
  if (!st || !S_ISREG(st->st_mode)) return;
  char b[PATH_MAX];
  const char *p = oc_map(path, b, sizeof b);
  if (oc_system_path(p)) return;
  if (syscall(SYS_faccessat, AT_FDCWD, p, R_OK) == 0) st->st_mode |= 0111;
}

int __wrap_open(const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) {
    va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap);
  }
  char b[PATH_MAX];
  return (int)syscall(SYS_openat, AT_FDCWD, oc_map(path, b, sizeof b), flags, mode);
}
int __wrap_open64(const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) {
    va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap);
  }
  char b[PATH_MAX];
  return (int)syscall(SYS_openat, AT_FDCWD, oc_map(path, b, sizeof b), flags, mode);
}
int __wrap_openat(int dirfd, const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) {
    va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap);
  }
  char b[PATH_MAX];
  return (int)syscall(SYS_openat, dirfd, oc_map(path, b, sizeof b), flags, mode);
}
int __wrap_openat64(int dirfd, const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) {
    va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap);
  }
  char b[PATH_MAX];
  return (int)syscall(SYS_openat, dirfd, oc_map(path, b, sizeof b), flags, mode);
}
int __wrap_access(const char *path, int mode) {
  char b[PATH_MAX]; const char *p = oc_map(path, b, sizeof b);
  int r = (int)syscall(SYS_faccessat, AT_FDCWD, p, mode);
  if (r != 0 && (mode & X_OK) && !oc_system_path(p) &&
      syscall(SYS_faccessat, AT_FDCWD, p, R_OK) == 0) return 0;
  return r;
}
int __wrap_faccessat(int dirfd, const char *path, int mode, int flags) {
  char b[PATH_MAX]; (void)flags; const char *p = oc_map(path, b, sizeof b);
  int r = (int)syscall(SYS_faccessat, dirfd, p, mode);
  if (r != 0 && (mode & X_OK) && !oc_system_path(p) &&
      syscall(SYS_faccessat, dirfd, p, R_OK) == 0) return 0;
  return r;
}
int __wrap_stat(const char *path, struct stat *st) {
  char b[PATH_MAX]; const char *p = oc_map(path, b, sizeof b);
  int r = (int)syscall(SYS_newfstatat, AT_FDCWD, p, st, 0);
  if (r == 0) oc_boost_stat(path, st);
  return r;
}
int __wrap_lstat(const char *path, struct stat *st) {
  char b[PATH_MAX]; const char *p = oc_map(path, b, sizeof b);
  int r = (int)syscall(SYS_newfstatat, AT_FDCWD, p, st, AT_SYMLINK_NOFOLLOW);
  if (r == 0) oc_boost_stat(path, st);
  return r;
}
int __wrap_fstatat(int dirfd, const char *path, struct stat *st, int flags) {
  char b[PATH_MAX]; const char *p = oc_map(path, b, sizeof b);
  int r = (int)syscall(SYS_newfstatat, dirfd, p, st, flags);
  if (r == 0) oc_boost_stat(path, st);
  return r;
}
FILE *__wrap_fopen(const char *path, const char *mode) {
  if (!mode) { errno = EINVAL; return NULL; }
  int flags;
  switch (mode[0]) {
    case 'r': flags = (strchr(mode, '+') ? O_RDWR : O_RDONLY) | O_CLOEXEC; break;
    case 'w': flags = (strchr(mode, '+') ? O_RDWR : O_WRONLY) | O_CREAT | O_TRUNC | O_CLOEXEC; break;
    case 'a': flags = (strchr(mode, '+') ? O_RDWR : O_WRONLY) | O_CREAT | O_APPEND | O_CLOEXEC; break;
    default: errno = EINVAL; return NULL;
  }
  int fd = __wrap_open(path, flags, 0666);
  if (fd < 0) return NULL;
  FILE *f = fdopen(fd, mode);
  if (!f) close(fd);
  return f;
}
FILE *__wrap_fopen64(const char *path, const char *mode) { return __wrap_fopen(path, mode); }
DIR *__wrap_opendir(const char *path) {
  int fd = __wrap_open(path, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0);
  if (fd < 0) return NULL;
  DIR *d = fdopendir(fd);
  if (!d) close(fd);
  return d;
}
int __wrap_unlink(const char *path) {
  char b[PATH_MAX];
  return (int)syscall(SYS_unlinkat, AT_FDCWD, oc_map(path, b, sizeof b), 0);
}
int __wrap_unlinkat(int dirfd, const char *path, int flags) {
  char b[PATH_MAX];
  return (int)syscall(SYS_unlinkat, dirfd, oc_map(path, b, sizeof b), flags);
}
int __wrap_mkdir(const char *path, mode_t mode) {
  char b[PATH_MAX];
  return (int)syscall(SYS_mkdirat, AT_FDCWD, oc_map(path, b, sizeof b), mode);
}
int __wrap_mkdirat(int dirfd, const char *path, mode_t mode) {
  char b[PATH_MAX];
  return (int)syscall(SYS_mkdirat, dirfd, oc_map(path, b, sizeof b), mode);
}
int __wrap_rename(const char *oldp, const char *newp) {
  char a[PATH_MAX], b[PATH_MAX];
  return (int)syscall(SYS_renameat, AT_FDCWD, oc_map(oldp, a, sizeof a), AT_FDCWD, oc_map(newp, b, sizeof b));
}
int __wrap_renameat(int ofd, const char *oldp, int nfd, const char *newp) {
  char a[PATH_MAX], b[PATH_MAX];
  return (int)syscall(SYS_renameat, ofd, oc_map(oldp, a, sizeof a), nfd, oc_map(newp, b, sizeof b));
}

extern char **environ;
struct oc_target { int kind; char interp[256]; char first[256]; };
static int oc_classify(const char *path, struct oc_target *ti) {
  memset(ti, 0, sizeof *ti);
  if (!path || !*path || oc_system_path(path) || oc_symlink_native(path)) return 0;
  char b[PATH_MAX];
  const char *p = oc_map(path, b, sizeof b);
  if (oc_system_path(p) || oc_symlink_native(path)) return 0;
  struct stat st;
  if (syscall(SYS_newfstatat, AT_FDCWD, p, &st, 0) != 0 || !S_ISREG(st.st_mode)) return 0;
  int fd = (int)syscall(SYS_openat, AT_FDCWD, p, O_RDONLY | O_CLOEXEC, 0);
  if (fd < 0) return 0;
  char sample[512];
  ssize_t n = (ssize_t)syscall(SYS_read, fd, sample, sizeof sample - 1);
  syscall(SYS_close, fd);
  if (n <= 0) return 0;
  sample[n] = 0;
  if (n >= 4 && (unsigned char)sample[0] == 0x7f && sample[1] == 'E' && sample[2] == 'L' && sample[3] == 'F') {
    ti->kind = 1; return 1;
  }
  ti->kind = 2;
  if (n >= 2 && sample[0] == '#' && sample[1] == '!') {
    char *s2 = sample + 2;
    while (*s2 == ' ' || *s2 == '\t') s2++;
    char *q = ti->interp;
    while (*s2 && *s2 != ' ' && *s2 != '\t' && *s2 != '\n' && *s2 != '\r' && q < ti->interp + sizeof(ti->interp) - 1) *q++ = *s2++;
    *q = 0;
    while (*s2 == ' ' || *s2 == '\t') s2++;
    q = ti->first;
    while (*s2 && *s2 != ' ' && *s2 != '\t' && *s2 != '\n' && *s2 != '\r' && q < ti->first + sizeof(ti->first) - 1) *q++ = *s2++;
    *q = 0;
  }
  return 1;
}
static int oc_find_bin(const char *name, char *out, size_t cap) {
  if (!name || !*name) return 0;
  const char *bin = getenv("OPENCODE_BIN");
  if (bin && *bin) {
    snprintf(out, cap, "%s/%s", bin, name);
    if (syscall(SYS_faccessat, AT_FDCWD, out, X_OK) == 0) return 1;
  }
  if (strchr(name, '/')) { snprintf(out, cap, "%s", name); return syscall(SYS_faccessat, AT_FDCWD, out, X_OK) == 0; }
  const char *path = getenv("PATH");
  if (!path) return 0;
  char cand[PATH_MAX];
  const char *p = path;
  while (*p) {
    const char *e = strchr(p, ':');
    size_t len = e ? (size_t)(e - p) : strlen(p);
    if (len == 0) snprintf(cand, sizeof cand, "./%s", name);
    else if (len < sizeof(cand) - strlen(name) - 2) snprintf(cand, sizeof cand, "%.*s/%s", (int)len, p, name);
    else cand[0] = 0;
    if (cand[0] && syscall(SYS_faccessat, AT_FDCWD, cand, X_OK) == 0) { snprintf(out, cap, "%s", cand); return 1; }
    if (!e) break;
    p = e + 1;
  }
  return 0;
}
static char *oc_dup(const char *s) { size_t n = strlen(s) + 1; char *p = malloc(n); if (p) memcpy(p, s, n); return p; }
static int oc_do_exec(const char *path, char *const argv[], char *const envp[]) {
  struct oc_target ti;
  if (!oc_classify(path, &ti)) return (int)syscall(SYS_execve, path, argv, envp);
  size_t n = 0; if (argv) while (argv[n]) n++;
  char target[PATH_MAX];
  int k = 0;
  char **na = calloc(n + 4, sizeof(char *));
  if (!na) { errno = ENOMEM; return -1; }
  const char *script = path;
  if (ti.kind == 1) {
    if (!oc_find_bin("oc-run", target, sizeof target)) { free(na); errno = ENOENT; return -1; }
    na[k++] = oc_dup(target); na[k++] = oc_dup(path);
  } else {
    const char *base = ti.interp[0] ? strrchr(ti.interp, '/') : NULL;
    base = ti.interp[0] ? (base ? base + 1 : ti.interp) : "";
    if (!ti.interp[0]) {
      if (!oc_find_bin("bash", target, sizeof target)) snprintf(target, sizeof target, "/system/bin/sh");
    } else if (!strcmp(base, "env")) {
      if (!oc_find_bin(ti.first, target, sizeof target)) { free(na); errno = ENOENT; return -1; }
    } else if (!strcmp(base, "sh") || !strcmp(base, "bash") || !strcmp(base, "dash")) {
      if (!oc_find_bin("bash", target, sizeof target)) snprintf(target, sizeof target, "/system/bin/sh");
    } else if (!strncmp(ti.interp, "/system/", 8) || !strncmp(ti.interp, "/apex/", 6)) {
      snprintf(target, sizeof target, "%s", ti.interp);
    } else if (!oc_find_bin(base, target, sizeof target)) {
      if (syscall(SYS_faccessat, AT_FDCWD, ti.interp, X_OK) == 0) snprintf(target, sizeof target, "%s", ti.interp);
      else { free(na); errno = ENOENT; return -1; }
    }
    na[k++] = oc_dup(target); na[k++] = oc_dup(script);
  }
  for (size_t i = 1; i < n; i++) na[k++] = oc_dup(argv[i]);
  na[k] = NULL;
  int r = (int)syscall(SYS_execve, target, na, envp);
  int saved = errno;
  for (int i = 0; na[i]; i++) free(na[i]);
  free(na);
  errno = saved;
  return r;
}
int __wrap_execve(const char *path, char *const argv[], char *const envp[]) { return oc_do_exec(path, argv, envp); }
int __wrap_execv(const char *path, char *const argv[]) { return oc_do_exec(path, argv, environ); }
int __wrap_execvp(const char *file, char *const argv[]) {
  if (strchr(file, '/')) return oc_do_exec(file, argv, environ);
  const char *path = getenv("PATH"); if (!path) { errno = ENOENT; return -1; }
  char cand[PATH_MAX];
  const char *p = path; int eacces = 0;
  while (1) {
    const char *e = strchr(p, ':');
    size_t len = e ? (size_t)(e - p) : strlen(p);
    if (len == 0) snprintf(cand, sizeof cand, "./%s", file);
    else if (len < sizeof(cand) - strlen(file) - 2) snprintf(cand, sizeof cand, "%.*s/%s", (int)len, p, file);
    else cand[0] = 0;
    if (cand[0]) {
      struct stat st;
      if (syscall(SYS_newfstatat, AT_FDCWD, cand, &st, 0) == 0 && S_ISREG(st.st_mode)) {
        if (oc_do_exec(cand, argv, environ) == 0) return 0;
        if (errno == EACCES) eacces = 1;
        else if (errno != ENOENT && errno != ENOTDIR) return -1;
      }
    }
    if (!e) break;
    p = e + 1;
  }
  errno = eacces ? EACCES : ENOENT; return -1;
}
