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
  char b[PATH_MAX];
  return (int)syscall(SYS_faccessat, AT_FDCWD, oc_map(path, b, sizeof b), mode);
}
int __wrap_faccessat(int dirfd, const char *path, int mode, int flags) {
  char b[PATH_MAX]; (void)flags;
  return (int)syscall(SYS_faccessat, dirfd, oc_map(path, b, sizeof b), mode);
}
int __wrap_stat(const char *path, struct stat *st) {
  char b[PATH_MAX];
  return (int)syscall(SYS_newfstatat, AT_FDCWD, oc_map(path, b, sizeof b), st, 0);
}
int __wrap_lstat(const char *path, struct stat *st) {
  char b[PATH_MAX];
  return (int)syscall(SYS_newfstatat, AT_FDCWD, oc_map(path, b, sizeof b), st, AT_SYMLINK_NOFOLLOW);
}
int __wrap_fstatat(int dirfd, const char *path, struct stat *st, int flags) {
  char b[PATH_MAX];
  return (int)syscall(SYS_newfstatat, dirfd, oc_map(path, b, sizeof b), st, flags);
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
