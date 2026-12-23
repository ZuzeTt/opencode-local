#define _GNU_SOURCE
#include <android/dlext.h>
#include <dlfcn.h>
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
  if (info->dlpi_name && strstr(info->dlpi_name, "memfd:ocserver")) {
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
  dl_iterate_phdr(find_phdr, NULL);
  if (!load_base) { fprintf(stderr, "loaded image base not found\n"); return 127; }
  uintptr_t mainp = find_main(load_base);
  if (!mainp) { fprintf(stderr, "server main not found\n"); return 127; }
  typedef int (*main_fn)(int, char **, char **);
  int rc = ((main_fn)mainp)(argc, argv, envp);
  return rc;
}
