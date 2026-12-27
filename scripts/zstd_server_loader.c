#define _GNU_SOURCE
#include <android/dlext.h>
#include <dlfcn.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <link.h>
#include <pthread.h>
#include <time.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

extern size_t ZSTD_decompress(void *dst, size_t dstCapacity, const void *src, size_t compressedSize);

struct Footer {
  char magic[8];
  uint64_t offset;
  uint64_t comp_size;
  uint64_t raw_size;
};

static uintptr_t load_base;
static int find_phdr(struct dl_phdr_info *info, size_t sz, void *data) {
  (void)sz; (void)data;
  if (info->dlpi_name && (strstr(info->dlpi_name, "ocserver") || strstr(info->dlpi_name, "/proc/self/fd/"))) {
    load_base = info->dlpi_addr;
    return 1;
  }
  return 0;
}

static uintptr_t find_main(uintptr_t base) {
  const Elf64_Ehdr *eh = (const Elf64_Ehdr *)base;
  if (memcmp(eh->e_ident, ELFMAG, SELFMAG) || eh->e_machine != EM_AARCH64) return 0;
  uintptr_t entry = base + eh->e_entry;
  const uint32_t *ins = (const uint32_t *)entry;
  uintptr_t page2 = 0;
  int have_page = 0;
  for (int i = 0; i < 80; i++) {
    uint32_t w = ins[i];
    if (w == 0) break;
    if ((w & 0x9F000000u) == 0x90000000u && (w & 31u) == 2u) { // adrp x2
      int64_t immlo = (w >> 29) & 3u;
      int64_t immhi = (w >> 5) & 0x7ffffu;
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

static int path_dir(const char *path, char *dir, size_t cap) {
  const char *slash = strrchr(path, '/');
  if (!slash) { if (cap < 2) return -1; dir[0] = '.'; dir[1] = 0; return 0; }
  size_t n = (size_t)(slash - path);
  if (!n) n = 1;
  if (n >= cap) return -1;
  memcpy(dir, path, n); dir[n] = 0; return 0;
}

static int trim_exec_segments(struct dl_phdr_info *info, size_t sz, void *data) {
  (void)sz; (void)data;
  if (!info->dlpi_name ||
      !(strstr(info->dlpi_name, "ocserver") || strstr(info->dlpi_name, "/proc/self/fd/")))
    return 0;
  for (int i = 0; i < info->dlpi_phnum; i++) {
    const Elf64_Phdr *p = &info->dlpi_phdr[i];
    if (p->p_type != PT_LOAD || (p->p_flags & PF_W) || p->p_filesz == 0) continue;
    uintptr_t start = (info->dlpi_addr + p->p_vaddr) & ~(uintptr_t)0xfff;
    uintptr_t end = (info->dlpi_addr + p->p_vaddr + p->p_filesz + 0xfff) & ~(uintptr_t)0xfff;
    if (end > start) madvise((void *)start, end - start, MADV_DONTNEED);
  }
  return 0;
}

static void *idle_trim_thread(void *arg) {
  (void)arg;
  struct timespec wait = { .tv_sec = 8, .tv_nsec = 0 };
  for (;;) {
    nanosleep(&wait, NULL);
    dl_iterate_phdr(trim_exec_segments, NULL);
    wait.tv_sec = 5;
  }
  return NULL;
}

static int run_server_image(void *handle, int argc, char **argv, char **envp) {
  load_base = 0;
  dl_iterate_phdr(find_phdr, NULL);
  if (!load_base) { fprintf(stderr, "loaded image base not found\n"); return 127; }
  uintptr_t mainp = find_main(load_base);
  if (!mainp) { fprintf(stderr, "server main not found\n"); return 127; }
  // Drop clean executable page mappings; they fault back cheaply from the page cache on demand.
  dl_iterate_phdr(trim_exec_segments, NULL);
  pthread_t trimmer;
  if (pthread_create(&trimmer, NULL, idle_trim_thread, NULL) == 0) pthread_detach(trimmer);
  typedef int (*main_fn)(int, char **, char **);
  return ((main_fn)mainp)(argc, argv, envp);
}

int main(int argc, char **argv, char **envp) {
  char exe[4096], dir[4096], payload[4096];
  ssize_t n = readlink("/proc/self/exe", exe, sizeof exe - 1);
  if (n <= 0) { perror("readlink /proc/self/exe"); return 127; }
  exe[n] = 0;
  if (path_dir(exe, dir, sizeof dir)) return 127;
  snprintf(payload, sizeof payload, "%s/libopencode_server_payload.so", dir);
  int fd = open(payload, O_RDONLY);
  if (fd < 0) { perror("open server payload"); return 127; }
  struct stat st;
  if (fstat(fd, &st)) { perror("fstat payload"); return 127; }
  unsigned char *map = mmap(NULL, (size_t)st.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
  if (map == MAP_FAILED) { perror("mmap payload"); return 127; }
  close(fd);
  if ((size_t)st.st_size < sizeof(struct Footer)) { fprintf(stderr, "payload too small\n"); return 127; }
  struct Footer f;
  memcpy(&f, map + st.st_size - sizeof f, sizeof f);
  if (memcmp(f.magic, "OCZSTD1", 8) != 0) { fprintf(stderr, "bad payload magic\n"); return 127; }
  if (f.offset + f.comp_size > (uint64_t)st.st_size - sizeof f) { fprintf(stderr, "bad payload bounds\n"); return 127; }
  // Preferred: decompress into a regular file in TMPDIR, fsync it, unlink the directory entry
  // and load it through the open fd. File-backed executable pages are clean and reclaimable by
  // the kernel (unlike dirty memfd pages), which keeps the mapped server's PSS much lower.
  const char *tmp = getenv("TMPDIR");
  if (!tmp || !*tmp) tmp = "/tmp";
  char tmp_path[4096];
  int tmp_ok = snprintf(tmp_path, sizeof tmp_path, "%s/ocserver-XXXXXX", tmp) > 0 &&
               (size_t)snprintf(NULL, 0, "%s/ocserver-XXXXXX", tmp) < sizeof tmp_path;
  int tfd = tmp_ok ? mkstemp(tmp_path) : -1;
  if (tfd >= 0) unlink(tmp_path);
  if (tfd >= 0) {
    void *fdst = MAP_FAILED;
    size_t zr_file = 0;
    if (ftruncate(tfd, (off_t)f.raw_size) == 0) {
      fdst = mmap(NULL, (size_t)f.raw_size, PROT_READ | PROT_WRITE, MAP_SHARED, tfd, 0);
      if (fdst != MAP_FAILED) {
        zr_file = ZSTD_decompress(fdst, (size_t)f.raw_size, map + f.offset, (size_t)f.comp_size);
        munmap(fdst, (size_t)f.raw_size);
      }
    }
    if (zr_file == (size_t)f.raw_size && fsync(tfd) == 0) {
      lseek(tfd, 0, SEEK_SET);
      android_dlextinfo fext;
      memset(&fext, 0, sizeof fext);
      fext.flags = ANDROID_DLEXT_USE_LIBRARY_FD;
      fext.library_fd = tfd;
      void *fh = android_dlopen_ext("libopencode_server.so", RTLD_NOW | RTLD_GLOBAL, &fext);
      if (fh) {
        close(tfd);
        munmap(map, (size_t)st.st_size);
        return run_server_image(fh, argc, argv, envp);
      }
      fprintf(stderr, "file-backed server load failed (%s); falling back to memfd\n", dlerror());
    } else {
      fprintf(stderr, "temporary server file unavailable (errno=%d); falling back to memfd\n", errno);
    }
    close(tfd);
  }

  int mfd = memfd_create("ocserver", MFD_CLOEXEC);
  if (mfd < 0) { perror("memfd_create"); return 127; }
  if (ftruncate(mfd, (off_t)f.raw_size)) { perror("ftruncate"); return 127; }
  void *dst = mmap(NULL, (size_t)f.raw_size, PROT_READ | PROT_WRITE, MAP_SHARED, mfd, 0);
  if (dst == MAP_FAILED) { perror("mmap memfd"); return 127; }
  size_t zr = ZSTD_decompress(dst, (size_t)f.raw_size, map + f.offset, (size_t)f.comp_size);
  if (zr != (size_t)f.raw_size) {
    fprintf(stderr, "zstd decompress failed: %zu (expected %llu)\n", zr, (unsigned long long)f.raw_size);
    return 127;
  }
  munmap(dst, (size_t)f.raw_size);
  munmap(map, (size_t)st.st_size);
  lseek(mfd, 0, SEEK_SET);
  android_dlextinfo ext;
  memset(&ext, 0, sizeof ext);
  ext.flags = ANDROID_DLEXT_USE_LIBRARY_FD;
  ext.library_fd = mfd;
  void *h = android_dlopen_ext("libopencode_server.so", RTLD_NOW | RTLD_GLOBAL, &ext);
  if (!h) { fprintf(stderr, "dlopen memfd failed: %s\n", dlerror()); return 127; }
  return run_server_image(h, argc, argv, envp);
}
