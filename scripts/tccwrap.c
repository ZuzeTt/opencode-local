/*
 * Tiny CLI launcher for the bundled TinyCC (tcc) Android arm64 runtime.
 *
 * The Termux tcc build hardcodes /data/data/com.termux/files/usr paths, so this wrapper injects
 * the app's private runtime directory (-B/-I/-L) and Android's crt objects when linking.
 * The runtime directory and real tcc binary come from OPENCODE_TCC_RUNTIME / OPENCODE_TCC_BIN,
 * which LocalServerRuntime puts into the local OpenCode server environment.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static int has_arg(int argc, char **argv, const char *needle) {
  for (int i = 1; i < argc; i++) {
    if (strcmp(argv[i], needle) == 0) return 1;
  }
  return 0;
}

int main(int argc, char **argv) {
  const char *rt = getenv("OPENCODE_TCC_RUNTIME");
  const char *bin = getenv("OPENCODE_TCC_BIN");
  if (!rt || !*rt || !bin || !*bin) {
    fprintf(stderr, "tcc: OPENCODE_TCC_RUNTIME/OPENCODE_TCC_BIN are not set\n");
    return 127;
  }

  char bpath[1024], inc1[1024], inc2[1024], libdir[1024];
  char crt_begin[1024], crt_end[1024], crt_begin_so[1024], crt_end_so[1024];
  snprintf(bpath, sizeof bpath, "-B%s/lib/tcc", rt);
  snprintf(inc1, sizeof inc1, "-I%s/include", rt);
  snprintf(inc2, sizeof inc2, "-I%s/include/aarch64-linux-android", rt);
  snprintf(libdir, sizeof libdir, "-L%s/lib", rt);
  snprintf(crt_begin, sizeof crt_begin, "%s/lib/crtbegin_dynamic.o", rt);
  snprintf(crt_end, sizeof crt_end, "%s/lib/crtend_android.o", rt);
  snprintf(crt_begin_so, sizeof crt_begin_so, "%s/lib/crtbegin_so.o", rt);
  snprintf(crt_end_so, sizeof crt_end_so, "%s/lib/crtend_so.o", rt);

  int run = has_arg(argc, argv, "-run");
  int compile_only = has_arg(argc, argv, "-c") || has_arg(argc, argv, "-E") || has_arg(argc, argv, "-S");
  int shared = has_arg(argc, argv, "-shared");
  int info = argc <= 1 || has_arg(argc, argv, "-v") || has_arg(argc, argv, "-vv") ||
             has_arg(argc, argv, "--version") || has_arg(argc, argv, "-h") ||
             has_arg(argc, argv, "-help") || has_arg(argc, argv, "--help") ||
             has_arg(argc, argv, "-dumpversion") || has_arg(argc, argv, "-print-search-dirs");

  char **av = calloc((size_t)argc + 32, sizeof(char *));
  if (!av) {
    fprintf(stderr, "tcc: out of memory\n");
    return 127;
  }
  int n = 0;
  av[n++] = (char *)bin;
  av[n++] = bpath;
  av[n++] = inc1;
  av[n++] = inc2;
  if (!run && !compile_only && !info) {
    av[n++] = "-nostdlib";
    av[n++] = libdir;
    av[n++] = "-L/system/lib64";
  }
  for (int i = 1; i < argc; i++) av[n++] = argv[i];
  if (!run && !compile_only && !info) {
    if (shared) {
      av[n++] = crt_begin_so;
      av[n++] = crt_end_so;
    } else {
      av[n++] = crt_begin;
      av[n++] = crt_end;
    }
    av[n++] = "-lc";
    av[n++] = "-lm";
    av[n++] = "-ldl";
  }
  av[n] = NULL;

  execv(bin, av);
  perror("tcc: execv");
  return 127;
}
