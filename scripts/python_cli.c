/*
 * Standalone `python` / `python3` CLI launcher for OpenCode Local.
 *
 * The APK's Chaquopy runtime ships `libpython3.14.so` in nativeLibraryDir and its stdlib as
 * `.imy` zip assets which the app extracts to `files/local-opencode/python/` (PYTHONHOME).
 * This tiny PIE executable (in nativeLibraryDir) dlopen()s libpython, sets PYTHONHOME/PYTHONPATH
 * and calls Py_BytesMain(), giving shell/background scripts a real separate CPython process.
 *
 * Android W^X/SELinux blocks bionic from mapping app-private `.so` files directly, so `dlopen`
 * is interposed here and app-private extension modules (extracted lib-dynload .so) are mapped
 * from a memfd with android_dlopen_ext(ANDROID_DLEXT_USE_LIBRARY_FD), like libtool_loader.so.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>
#ifdef __ANDROID__
#include <android/dlext.h>
#endif

#ifdef __ANDROID__
static int file_to_memfd(const char *path, const char *name, off_t *out_size) {
  int in = open(path, O_RDONLY | O_CLOEXEC);
  if (in < 0) return -1;
  struct stat st;
  if (fstat(in, &st) || !S_ISREG(st.st_mode) || st.st_size <= 0) {
    close(in);
    return -1;
  }
  int mfd = (int)syscall(__NR_memfd_create, name, 0);
  if (mfd < 0) { close(in); return -1; }
  char buf[65536];
  off_t total = 0;
  for (;;) {
    ssize_t n = read(in, buf, sizeof buf);
    if (n <= 0) break;
    off_t off = 0;
    while (off < n) {
      ssize_t w = write(mfd, buf + off, (size_t)(n - off));
      if (w <= 0) { close(in); close(mfd); return -1; }
      off += w;
    }
    total += n;
  }
  close(in);
  if (total != st.st_size) { close(mfd); return -1; }
  lseek(mfd, 0, SEEK_SET);
  *out_size = st.st_size;
  return mfd;
}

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
  int fd = file_to_memfd(path, "ocpython_lib", &size);
  if (fd < 0) return NULL;
  android_dlextinfo ext;
  memset(&ext, 0, sizeof ext);
  ext.flags = ANDROID_DLEXT_USE_LIBRARY_FD;
  ext.library_fd = (uint64_t)fd;
  dlerror();
  void *h = android_dlopen_ext(path, flags, &ext);
  close(fd);
  if (!h) fprintf(stderr, "python: dlopen %s: %s\n", path, dlerror() ? dlerror() : "failed");
  return h;
}
#else
static void *(*g_real_dlopen)(const char *, int);
#endif

__attribute__((visibility("default")))
void *dlopen(const char *filename, int flags) {
#ifdef __ANDROID__
  if (should_redirect_dlopen(filename)) return dlopen_from_memfd(filename, flags);
  return android_dlopen_ext(filename, flags, NULL);
#else
  if (!g_real_dlopen) g_real_dlopen = (void *(*)(const char *, int))dlsym(RTLD_NEXT, "dlopen");
  return g_real_dlopen ? g_real_dlopen(filename, flags) : NULL;
#endif
}

static void configure_python_env(void) {
  char home_path[PATH_MAX];
  const char *configured = getenv("OPENCODE_PYTHON_HOME");
  if (configured && *configured) {
    snprintf(home_path, sizeof home_path, "%s", configured);
  } else {
    const char *home = getenv("HOME");
    if (!home || !*home) return;
    snprintf(home_path, sizeof home_path, "%s/../python", home);
  }
  char resolved[PATH_MAX];
  const char *python_home = realpath(home_path, resolved) ? resolved : home_path;
  setenv("PYTHONHOME", python_home, 1);

  // Make packages installed by python_pip (workspace/.pydeps) importable from CLI Python too.
  char parent[PATH_MAX];
  snprintf(parent, sizeof parent, "%s", python_home);
  char *slash = strrchr(parent, '/');
  if (slash) {
    *slash = 0;
    char pydeps[PATH_MAX], pythonpath[PATH_MAX * 2];
    snprintf(pydeps, sizeof pydeps, "%s/workspace/.pydeps", parent);
    const char *old = getenv("PYTHONPATH");
    if (old && *old) snprintf(pythonpath, sizeof pythonpath, "%s:%s", pydeps, old);
    else snprintf(pythonpath, sizeof pythonpath, "%s", pydeps);
    setenv("PYTHONPATH", pythonpath, 1);
  }
}

int main(int argc, char **argv) {
  configure_python_env();
  void *lib = NULL;
  char exe[PATH_MAX];
  ssize_t n = readlink("/proc/self/exe", exe, sizeof exe - 1);
  if (n > 0) {
    exe[n] = 0;
    char *slash = strrchr(exe, '/');
    if (slash) {
      *slash = 0;
      char libpath[PATH_MAX];
      snprintf(libpath, sizeof libpath, "%s/libpython3.14.so", exe);
      lib = dlopen(libpath, RTLD_NOW | RTLD_GLOBAL);
    }
  }
  if (!lib) lib = dlopen("libpython3.14.so", RTLD_NOW | RTLD_GLOBAL);
  if (!lib) {
    fprintf(stderr, "python: failed to load libpython3.14.so: %s\n", dlerror() ? dlerror() : "not found");
    return 127;
  }
  int (*bytes_main)(int, char **) = (int (*)(int, char **))dlsym(lib, "Py_BytesMain");
  if (!bytes_main) {
    fprintf(stderr, "python: Py_BytesMain not found in libpython3.14.so\n");
    return 127;
  }
  return bytes_main(argc, argv);
}
