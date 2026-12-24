/* LD_PRELOAD compatibility shim for Android child processes (mksh, Python, Perl, dynamic CLI).
 * - emulates execve/execvp/execvpe/execl/posix_spawn/fexecve for app-private targets:
 *   ELF -> run through OC_BIN/oc-run, scripts (#! or text) -> execute via interpreter/bash;
 * - maps /tmp -> $TMPDIR, /bin -> /system/bin, /usr/bin -> $OPENCODE_BIN on path lookups. */
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <spawn.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <unistd.h>

extern char **environ;

static const char *map_path(const char *path, char *buf, size_t cap) {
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

static int system_path(const char *p);
static int oc_boost_stat(const char *path, struct stat *st) {
  if (!st || !S_ISREG(st->st_mode)) return 0;
  char b[PATH_MAX];
  const char *p = map_path(path, b, sizeof b);
  if (system_path(p)) return 0;
  if (syscall(SYS_faccessat, AT_FDCWD, p, R_OK) == 0) {
    st->st_mode |= 0111;
    return 1;
  }
  return 0;
}

/* --- libc path wrappers --- */
int open(const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap); }
  char b[PATH_MAX];
  return (int)syscall(SYS_openat, AT_FDCWD, map_path(path, b, sizeof b), flags, mode);
}
int open64(const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap); }
  char b[PATH_MAX];
  return (int)syscall(SYS_openat, AT_FDCWD, map_path(path, b, sizeof b), flags, mode);
}
int __open_2(const char *path, int flags) { return open(path, flags); }
int openat(int dirfd, const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap); }
  char b[PATH_MAX];
  return (int)syscall(SYS_openat, dirfd, map_path(path, b, sizeof b), flags, mode);
}
int openat64(int dirfd, const char *path, int flags, ...) {
  mode_t mode = 0;
  if (flags & (O_CREAT | O_TMPFILE)) { va_list ap; va_start(ap, flags); mode = (mode_t)va_arg(ap, int); va_end(ap); }
  char b[PATH_MAX];
  return (int)syscall(SYS_openat, dirfd, map_path(path, b, sizeof b), flags, mode);
}
int __openat_2(int dirfd, const char *path, int flags) { return openat(dirfd, path, flags); }
int access(const char *path, int mode) {
  char b[PATH_MAX]; const char *p = map_path(path, b, sizeof b);
  int r = (int)syscall(SYS_faccessat, AT_FDCWD, p, mode);
  if (r != 0 && (mode & X_OK) && !system_path(p) &&
      syscall(SYS_faccessat, AT_FDCWD, p, R_OK) == 0) return 0;
  return r;
}
int faccessat(int dirfd, const char *path, int mode, int flags) {
  char b[PATH_MAX]; (void)flags; const char *p = map_path(path, b, sizeof b);
  int r = (int)syscall(SYS_faccessat, dirfd, p, mode);
  if (r != 0 && (mode & X_OK) && !system_path(p) &&
      syscall(SYS_faccessat, dirfd, p, R_OK) == 0) return 0;
  return r;
}
int stat(const char *path, struct stat *st) {
  char b[PATH_MAX]; const char *p = map_path(path, b, sizeof b);
  int r = (int)syscall(SYS_newfstatat, AT_FDCWD, p, st, 0);
  if (r == 0) oc_boost_stat(path, st);
  return r;
}
int lstat(const char *path, struct stat *st) {
  char b[PATH_MAX]; const char *p = map_path(path, b, sizeof b);
  int r = (int)syscall(SYS_newfstatat, AT_FDCWD, p, st, AT_SYMLINK_NOFOLLOW);
  if (r == 0) oc_boost_stat(path, st);
  return r;
}
int fstatat(int dirfd, const char *path, struct stat *st, int flags) {
  char b[PATH_MAX]; const char *p = map_path(path, b, sizeof b);
  int r = (int)syscall(SYS_newfstatat, dirfd, p, st, flags);
  if (r == 0) oc_boost_stat(path, st);
  return r;
}
FILE *fopen(const char *path, const char *mode) {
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
FILE *fopen64(const char *path, const char *mode) { return fopen(path, mode); }
DIR *opendir(const char *path) {
  int fd = open(path, O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0);
  if (fd < 0) return NULL;
  DIR *d = fdopendir(fd);
  if (!d) close(fd);
  return d;
}
int unlink(const char *path) { char b[PATH_MAX]; return (int)syscall(SYS_unlinkat, AT_FDCWD, map_path(path, b, sizeof b), 0); }
int unlinkat(int fd, const char *path, int flags) { char b[PATH_MAX]; return (int)syscall(SYS_unlinkat, fd, map_path(path, b, sizeof b), flags); }
int mkdir(const char *path, mode_t mode) { char b[PATH_MAX]; return (int)syscall(SYS_mkdirat, AT_FDCWD, map_path(path, b, sizeof b), mode); }
int mkdirat(int fd, const char *path, mode_t mode) { char b[PATH_MAX]; return (int)syscall(SYS_mkdirat, fd, map_path(path, b, sizeof b), mode); }
int rename(const char *o, const char *n) { char a[PATH_MAX], b[PATH_MAX]; return (int)syscall(SYS_renameat, AT_FDCWD, map_path(o,a,sizeof a), AT_FDCWD, map_path(n,b,sizeof b)); }
int renameat(int ofd, const char *o, int nfd, const char *n) { char a[PATH_MAX], b[PATH_MAX]; return (int)syscall(SYS_renameat, ofd, map_path(o,a,sizeof a), nfd, map_path(n,b,sizeof b)); }

/* --- exec emulation --- */
struct target_info { int kind; char interp[256]; char first[256]; };

static int system_path(const char *p) {
  return !strncmp(p, "/system/", 8) || !strncmp(p, "/apex/", 6) ||
         !strncmp(p, "/vendor/", 8) || !strncmp(p, "/product/", 9) ||
         !strncmp(p, "/odm/", 5) || !strncmp(p, "/data/app/", 10) ||
         !strncmp(p, "/memfd:", 7) || !strncmp(p, "/dev/", 5) ||
         !strcmp(p, "/bin") || !strncmp(p, "/bin/", 5) ||
         !strncmp(p, "/proc/", 6);
}
static int is_symlink_to_native(const char *path) {
  char buf[PATH_MAX];
  ssize_t n = readlink(path, buf, sizeof buf - 1);
  if (n <= 0) return 0;
  buf[n] = 0;
  return !strncmp(buf, "/data/app/", 10);
}
static int classify(const char *path, struct target_info *ti) {
  memset(ti, 0, sizeof *ti);
  if (!path || !*path) return 0;
  char b[PATH_MAX];
  const char *p = map_path(path, b, sizeof b);
  if (system_path(path) || system_path(p)) return 0;
  if (is_symlink_to_native(path)) return 0;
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
    ti->kind = 1;
    return 1;
  }
  /* Treat readable non-ELF files as scripts/text (shell can run them). */
  ti->kind = 2;
  if (n >= 2 && sample[0] == '#' && sample[1] == '!') {
    char *s = sample + 2;
    while (*s == ' ' || *s == '\t') s++;
    char *q = ti->interp;
    while (*s && *s != ' ' && *s != '\t' && *s != '\n' && *s != '\r' && q < ti->interp + sizeof(ti->interp) - 1) *q++ = *s++;
    *q = 0;
    while (*s == ' ' || *s == '\t') s++;
    q = ti->first;
    while (*s && *s != ' ' && *s != '\t' && *s != '\n' && *s != '\r' && q < ti->first + sizeof(ti->first) - 1) *q++ = *s++;
    *q = 0;
  }
  return 1;
}

static int find_in_path(const char *name, char *out, size_t cap) {
  if (!name || !*name) return 0;
  const char *openbin = getenv("OPENCODE_BIN");
  if (openbin && *openbin) {
    snprintf(out, cap, "%s/%s", openbin, name);
    if (syscall(SYS_faccessat, AT_FDCWD, out, X_OK) == 0) return 1;
  }
  if (strchr(name, '/')) {
    snprintf(out, cap, "%s", name);
    return syscall(SYS_faccessat, AT_FDCWD, out, X_OK) == 0;
  }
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
    if (cand[0] && syscall(SYS_faccessat, AT_FDCWD, cand, X_OK) == 0) {
      snprintf(out, cap, "%s", cand);
      return 1;
    }
    if (!e) break;
    p = e + 1;
  }
  return 0;
}

static char *dup_str(const char *s) { size_t n = strlen(s) + 1; char *p = malloc(n); if (p) memcpy(p, s, n); return p; }
static size_t argv_len(char *const argv[]) { size_t n = 0; if (argv) while (argv[n]) n++; return n; }

/* Build target + argv for emulated execution. Caller frees *out_argv (and strings are allocated). */
static int build_emulated(const char *path, char *const argv[], const struct target_info *ti,
                          char *target, size_t tcap, char ***out_argv) {
  size_t n = argv_len(argv);
  if (ti->kind == 1) {
    if (!find_in_path("oc-run", target, tcap)) { errno = ENOENT; return -1; }
    char **na = calloc(n + 3, sizeof(char *));
    if (!na) { errno = ENOMEM; return -1; }
    na[0] = dup_str(target);
    na[1] = dup_str(path);
    for (size_t i = 1; i < n; i++) na[i + 1] = dup_str(argv[i]);
    na[n + 1] = NULL;
    *out_argv = na;
    return 0;
  }
  const char *interp = ti->interp;
  const char *first = ti->first;
  const char *base = interp[0] ? strrchr(interp, '/') : NULL;
  base = interp[0] ? (base ? base + 1 : interp) : "";
  const char *script = path;
  if (!interp[0]) {
    if (!find_in_path("bash", target, tcap)) snprintf(target, tcap, "/system/bin/sh");
  } else if (!strcmp(base, "env")) {
    if (!first[0]) { errno = ENOENT; return -1; }
    if (!find_in_path(first, target, tcap)) { errno = ENOENT; return -1; }
  } else if (!strcmp(base, "sh") || !strcmp(base, "bash") || !strcmp(base, "dash")) {
    if (!find_in_path("bash", target, tcap)) snprintf(target, tcap, "/system/bin/sh");
  } else if (!strncmp(interp, "/system/", 8) || !strncmp(interp, "/apex/", 6)) {
    snprintf(target, tcap, "%s", interp);
  } else {
    if (!find_in_path(base, target, tcap)) {
      if (syscall(SYS_faccessat, AT_FDCWD, interp, X_OK) == 0) snprintf(target, tcap, "%s", interp);
      else { errno = ENOENT; return -1; }
    }
  }
  char **na = calloc(n + 3, sizeof(char *));
  if (!na) { errno = ENOMEM; return -1; }
  na[0] = dup_str(target);
  na[1] = dup_str(script);
  for (size_t i = 1; i < n; i++) na[i + 1] = dup_str(argv[i]);
  na[n + 1] = NULL;
  *out_argv = na;
  return 0;
}

static int (*real_execve_fn)(const char *, char *const[], char *const[]) = NULL;
static int real_execve(const char *p, char *const a[], char *const e[]) {
  if (!real_execve_fn) real_execve_fn = (int (*)(const char *, char *const[], char *const[]))dlsym(RTLD_NEXT, "execve");
  if (!real_execve_fn) { errno = ENOSYS; return -1; }
  return real_execve_fn(p, a, e);
}

static int emulate_or_execve(const char *path, char *const argv[], char *const envp[]) {
  struct target_info ti;
  if (!classify(path, &ti)) return real_execve(path, argv, envp);
  char target[PATH_MAX]; char **na = NULL;
  if (build_emulated(path, argv, &ti, target, sizeof target, &na) != 0) return -1;
  int r = real_execve(target, na, envp);
  int saved = errno;
  if (na) { for (size_t i = 0; na[i]; i++) free(na[i]); free(na); }
  errno = saved;
  return r;
}

int execve(const char *path, char *const argv[], char *const envp[]) {
  return emulate_or_execve(path, argv, envp);
}

static const char *env_get(char *const envp[], const char *key) {
  if (!envp) return NULL;
  size_t kl = strlen(key);
  for (size_t i = 0; envp[i]; i++)
    if (!strncmp(envp[i], key, kl) && envp[i][kl] == '=') return envp[i] + kl + 1;
  return NULL;
}

static int search_exec(const char *file, char *const argv[], char *const envp[], const char *path) {
  if (strchr(file, '/')) return emulate_or_execve(file, argv, envp);
  if (!path) path = getenv("PATH");
  if (!path) { errno = ENOENT; return -1; }
  int got_eacces = 0;
  char cand[PATH_MAX];
  const char *p = path;
  while (1) {
    const char *e = strchr(p, ':');
    size_t len = e ? (size_t)(e - p) : strlen(p);
    if (len == 0) snprintf(cand, sizeof cand, "./%s", file);
    else if (len < sizeof(cand) - strlen(file) - 2) snprintf(cand, sizeof cand, "%.*s/%s", (int)len, p, file);
    else cand[0] = 0;
    if (cand[0]) {
      struct stat st;
      if (syscall(SYS_newfstatat, AT_FDCWD, cand, &st, 0) == 0 && S_ISREG(st.st_mode)) {
        if (emulate_or_execve(cand, argv, envp) == 0) return 0;
        if (errno == EACCES) got_eacces = 1;
        else if (errno != ENOENT && errno != ENOTDIR) return -1;
      }
    }
    if (!e) break;
    p = e + 1;
  }
  errno = got_eacces ? EACCES : ENOENT;
  return -1;
}

int execvp(const char *file, char *const argv[]) { return search_exec(file, argv, environ, getenv("PATH")); }
int execvpe(const char *file, char *const argv[], char *const envp[]) { return search_exec(file, argv, envp, env_get(envp, "PATH")); }
int execv(const char *path, char *const argv[]) { return emulate_or_execve(path, argv, environ); }
int execl(const char *path, const char *arg, ...) {
  va_list ap; va_start(ap, arg);
  size_t cap = 16, n = 0; char **av = calloc(cap, sizeof(char *));
  char *a = (char *)arg;
  while (a) { if (n + 2 > cap) { cap *= 2; av = realloc(av, cap * sizeof(char *)); } av[n++] = a; a = va_arg(ap, char *); }
  av[n] = NULL; va_end(ap);
  int r = execv(path, av); free(av); return r;
}
int execlp(const char *file, const char *arg, ...) {
  va_list ap; va_start(ap, arg);
  size_t cap = 16, n = 0; char **av = calloc(cap, sizeof(char *));
  char *a = (char *)arg;
  while (a) { if (n + 2 > cap) { cap *= 2; av = realloc(av, cap * sizeof(char *)); } av[n++] = a; a = va_arg(ap, char *); }
  av[n] = NULL; va_end(ap);
  int r = execvp(file, av); free(av); return r;
}
int execle(const char *path, const char *arg, ...) {
  va_list ap; va_start(ap, arg);
  size_t cap = 16, n = 0; char **av = calloc(cap, sizeof(char *));
  char *a = (char *)arg;
  while (a) { if (n + 2 > cap) { cap *= 2; av = realloc(av, cap * sizeof(char *)); } av[n++] = a; a = va_arg(ap, char *); }
  av[n] = NULL;
  char **envp = va_arg(ap, char **);
  va_end(ap);
  int r = emulate_or_execve(path, av, envp); free(av); return r;
}

static int (*real_spawn_fn)(pid_t *, const char *, const posix_spawn_file_actions_t *, const posix_spawnattr_t *, char *const[], char *const[]) = NULL;
static int (*real_spawnp_fn)(pid_t *, const char *, const posix_spawn_file_actions_t *, const posix_spawnattr_t *, char *const[], char *const[]) = NULL;
static int get_real_spawn(int p) {
  if (!p && !real_spawn_fn) real_spawn_fn = (int (*)(pid_t *, const char *, const posix_spawn_file_actions_t *, const posix_spawnattr_t *, char *const[], char *const[]))dlsym(RTLD_NEXT, "posix_spawn");
  if (p && !real_spawnp_fn) real_spawnp_fn = (int (*)(pid_t *, const char *, const posix_spawn_file_actions_t *, const posix_spawnattr_t *, char *const[], char *const[]))dlsym(RTLD_NEXT, "posix_spawnp");
  return p ? (real_spawnp_fn != NULL) : (real_spawn_fn != NULL);
}
static int spawn_emulated(pid_t *pid, const char *path, const posix_spawn_file_actions_t *fa, const posix_spawnattr_t *attr, char *const argv[], char *const envp[]) {
  struct target_info ti;
  if (!classify(path, &ti)) return -1;
  char target[PATH_MAX]; char **na = NULL;
  if (build_emulated(path, argv, &ti, target, sizeof target, &na) != 0) return errno;
  if (!get_real_spawn(0)) return ENOSYS;
  int r = real_spawn_fn(pid, target, fa, attr, na, envp);
  if (na) { for (size_t i = 0; na[i]; i++) free(na[i]); free(na); }
  return r;
}
int posix_spawn(pid_t *pid, const char *path, const posix_spawn_file_actions_t *fa, const posix_spawnattr_t *attr, char *const argv[], char *const envp[]) {
  struct target_info ti;
  if (classify(path, &ti)) {
    int r = spawn_emulated(pid, path, fa, attr, argv, envp);
    if (r != -1) return r;
  }
  if (!get_real_spawn(0)) return ENOSYS;
  return real_spawn_fn(pid, path, fa, attr, argv, envp);
}
int posix_spawnp(pid_t *pid, const char *file, const posix_spawn_file_actions_t *fa, const posix_spawnattr_t *attr, char *const argv[], char *const envp[]) {
  if (strchr(file, '/')) return posix_spawn(pid, file, fa, attr, argv, envp);
  const char *path = env_get(envp, "PATH"); if (!path) path = getenv("PATH");
  if (path) {
    char cand[PATH_MAX];
    const char *p = path;
    while (1) {
      const char *e = strchr(p, ':');
      size_t len = e ? (size_t)(e - p) : strlen(p);
      if (len == 0) snprintf(cand, sizeof cand, "./%s", file);
      else if (len < sizeof(cand) - strlen(file) - 2) snprintf(cand, sizeof cand, "%.*s/%s", (int)len, p, file);
      else cand[0] = 0;
      if (cand[0]) {
        struct target_info ti;
        if (classify(cand, &ti)) return spawn_emulated(pid, cand, fa, attr, argv, envp);
      }
      if (!e) break;
      p = e + 1;
    }
  }
  if (!get_real_spawn(1)) return ENOSYS;
  return real_spawnp_fn(pid, file, fa, attr, argv, envp);
}
int fexecve(int fd, char *const argv[], char *const envp[]) {
  char link[64], path[PATH_MAX];
  snprintf(link, sizeof link, "/proc/self/fd/%d", fd);
  ssize_t n = readlink(link, path, sizeof path - 1);
  if (n > 0 && path[0] == '/') {
    path[n] = 0;
    struct target_info ti;
    if (classify(path, &ti)) return emulate_or_execve(path, argv, envp);
  }
  static int (*real_fexecve_fn)(int, char *const[], char *const[]) = NULL;
  if (!real_fexecve_fn) real_fexecve_fn = (int (*)(int, char *const[], char *const[]))dlsym(RTLD_NEXT, "fexecve");
  if (real_fexecve_fn) return real_fexecve_fn(fd, argv, envp);
  errno = ENOSYS; return -1;
}
