#define _GNU_SOURCE
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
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
  uint64_t index_off;
  uint64_t index_size;
  uint64_t reserved;
};

static uintptr_t align_down(uintptr_t x, uintptr_t a) { return x & ~(a - 1); }
static uintptr_t align_up(uintptr_t x, uintptr_t a) { return (x + a - 1) & ~(a - 1); }
static int prot_of(uint32_t flags) {
  int p = 0;
  if (flags & PF_R) p |= PROT_READ;
  if (flags & PF_W) p |= PROT_WRITE;
  if (flags & PF_X) p |= PROT_EXEC;
  return p;
}
static void jump_to_entry(uintptr_t sp, uintptr_t entry) __attribute__((noreturn));
static void jump_to_entry(uintptr_t sp, uintptr_t entry) {
  __asm__ volatile("mov sp, %0\n br %1\n" : : "r"(sp), "r"(entry) : "memory");
  __builtin_unreachable();
}

static int path_dir(const char *path, char *dir, size_t cap) {
  const char *slash = strrchr(path, '/');
  if (!slash) { if (cap < 2) return -1; dir[0] = '.'; dir[1] = 0; return 0; }
  size_t n = (size_t)(slash - path);
  if (!n) n = 1;
  if (n >= cap) return -1;
  memcpy(dir, path, n); dir[n] = 0; return 0;
}

static const char *base_name(const char *p) {
  const char *s = strrchr(p, '/');
  return s ? s + 1 : p;
}

int main(int argc, char **argv, char **envp) {
  if (argc < 1 || !argv[0]) return 127;
  const char *cmd = base_name(argv[0]);
  const char *override = getenv("OC_PAYLOAD");
  if (override && *override) cmd = override;
  char exe[4096], dir[4096], container[4096];
  ssize_t n = readlink("/proc/self/exe", exe, sizeof exe - 1);
  if (n <= 0) { perror("readlink /proc/self/exe"); return 127; }
  exe[n] = 0;
  if (path_dir(exe, dir, sizeof dir)) return 127;
  const char *cpath = getenv("OC_PAYLOAD_CONTAINER");
  if (cpath && *cpath) snprintf(container, sizeof container, "%s", cpath);
  else snprintf(container, sizeof container, "%s/libcli_payloads.so", dir);
  int fd = open(container, O_RDONLY);
  if (fd < 0) { fprintf(stderr, "%s: cannot open payload container: %s\n", cmd, strerror(errno)); return 127; }
  struct stat st;
  if (fstat(fd, &st) || st.st_size < (off_t)sizeof(struct Footer)) { fprintf(stderr, "%s: bad payload container\n", cmd); return 127; }
  const unsigned char *map = mmap(NULL, (size_t)st.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
  if (map == MAP_FAILED) { perror("mmap container"); return 127; }
  close(fd);
  struct Footer f;
  memcpy(&f, map + st.st_size - sizeof f, sizeof f);
  if (memcmp(f.magic, "OCZCLI1", 8) != 0) { fprintf(stderr, "%s: bad container magic\n", cmd); return 127; }
  if (f.index_off + f.index_size > (uint64_t)st.st_size - sizeof f) { fprintf(stderr, "%s: bad index bounds\n", cmd); return 127; }
  char *idx = malloc((size_t)f.index_size + 1);
  if (!idx) return 127;
  memcpy(idx, map + f.index_off, (size_t)f.index_size);
  idx[f.index_size] = 0;
  uint64_t off = 0, zsize = 0, rawsize = 0;
  char *save = NULL;
  for (char *line = strtok_r(idx, "\n", &save); line; line = strtok_r(NULL, "\n", &save)) {
    char name[128];
    if (sscanf(line, "%127s %llu %llu %llu", name, (unsigned long long *)&off,
               (unsigned long long *)&zsize, (unsigned long long *)&rawsize) == 4 && strcmp(name, cmd) == 0) {
      break;
    }
    off = zsize = rawsize = 0;
  }
  if (!off || !zsize || !rawsize) { fprintf(stderr, "%s: no such payload in container\n", cmd); return 127; }
  if (off + zsize > (uint64_t)st.st_size - sizeof f) { fprintf(stderr, "%s: bad payload bounds\n", cmd); return 127; }
  unsigned char *file = malloc((size_t)rawsize);
  if (!file) return 127;
  size_t zr = ZSTD_decompress(file, (size_t)rawsize, map + off, (size_t)zsize);
  if (zr != (size_t)rawsize) {
    fprintf(stderr, "%s: zstd decompress failed: %zu (expected %llu)\n", cmd, zr, (unsigned long long)rawsize);
    return 127;
  }
  munmap((void *)map, (size_t)st.st_size);
  free(idx);

  const Elf64_Ehdr *eh = (const Elf64_Ehdr *)file;
  if (memcmp(eh->e_ident, ELFMAG, SELFMAG) || eh->e_ident[EI_CLASS] != ELFCLASS64 || eh->e_machine != EM_AARCH64) {
    fprintf(stderr, "%s: not an aarch64 ELF payload\n", cmd); return 127;
  }
  const Elf64_Phdr *ph = (const Elf64_Phdr *)(file + eh->e_phoff);
  uintptr_t min_v = UINTPTR_MAX, max_v = 0, max_align = 4096;
  for (int i = 0; i < eh->e_phnum; i++) {
    if (ph[i].p_type != PT_LOAD) continue;
    uintptr_t s = ph[i].p_vaddr, e = s + ph[i].p_memsz;
    if (s < min_v) min_v = s;
    if (e > max_v) max_v = e;
    if (ph[i].p_align > max_align) max_align = ph[i].p_align;
  }
  uintptr_t min_page = align_down(min_v, 4096);
  uintptr_t max_page = align_up(max_v, 4096);
  size_t span = max_page - min_page;
  void *raw = mmap(NULL, span + max_align, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  if (raw == MAP_FAILED) { perror("mmap reserve"); return 127; }
  uintptr_t base = align_up((uintptr_t)raw + min_v, max_align) - min_v;
  if ((uintptr_t)raw < base) munmap(raw, base - (uintptr_t)raw);
  uintptr_t end_reserved = (uintptr_t)raw + span + max_align;
  if (base + span < end_reserved) munmap((void *)(base + span), end_reserved - (base + span));
  for (int i = 0; i < eh->e_phnum; i++) {
    if (ph[i].p_type != PT_LOAD) continue;
    uintptr_t seg_s = align_down(base + ph[i].p_vaddr, 4096);
    uintptr_t seg_e = align_up(base + ph[i].p_vaddr + ph[i].p_memsz, 4096);
    void *m = mmap((void *)seg_s, seg_e - seg_s, PROT_READ | PROT_WRITE,
                   MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0);
    if (m == MAP_FAILED) { perror("mmap seg"); return 127; }
    if (ph[i].p_filesz) memcpy((void *)(base + ph[i].p_vaddr), file + ph[i].p_offset, ph[i].p_filesz);
  }
  for (int i = 0; i < eh->e_phnum; i++) {
    if (ph[i].p_type != PT_LOAD) continue;
    uintptr_t seg_s = align_down(base + ph[i].p_vaddr, 4096);
    uintptr_t seg_e = align_up(base + ph[i].p_vaddr + ph[i].p_memsz, 4096);
    if (mprotect((void *)seg_s, seg_e - seg_s, prot_of(ph[i].p_flags))) { perror("mprotect"); return 127; }
  }
  uintptr_t entry_point = base + eh->e_entry;
  /* GNU make ignores SHELL from the environment and defaults to /bin/sh, which is Android
   * mksh and cannot execute app-private scripts/binaries under W^X. Pass our bundled bash as
   * a command-line SHELL=... variable so recipes run through the patched bash fallback. */
  if (strcmp(cmd, "make") == 0) {
    const char *sh = getenv("SHELL");
    if (!sh || !*sh) sh = "bash";
    size_t sl = strlen(sh) + 8;
    char *assign = malloc(sl);
    if (assign) {
      snprintf(assign, sl, "SHELL=%s", sh);
      char **nv = calloc((size_t)argc + 2, sizeof(char *));
      if (nv) {
        nv[0] = argv[0];
        nv[1] = assign;
        for (int i = 1; i < argc; i++) nv[i + 1] = argv[i];
        argv = nv;
        argc++;
      }
    }
  }
  int envc = 0; while (envp[envc]) envc++;
  int afd = open("/proc/self/auxv", O_RDONLY);
  if (afd < 0) { perror("auxv"); return 127; }
  size_t au_raw[256]; ssize_t an = read(afd, au_raw, sizeof au_raw); close(afd);
  if (an <= 0) return 127;
  size_t aux[512]; int ac = 0;
  for (int i = 0; i + 1 < an / (ssize_t)sizeof(size_t); i += 2) {
    size_t t = au_raw[i], v = au_raw[i + 1];
    if (t == AT_NULL) break;
    if (t == AT_PHDR) v = base + eh->e_phoff;
    else if (t == AT_PHENT) v = eh->e_phentsize;
    else if (t == AT_PHNUM) v = eh->e_phnum;
    else if (t == AT_PAGESZ) v = 4096;
    else if (t == AT_BASE) v = 0;
    else if (t == AT_ENTRY) v = base + eh->e_entry;
    else if (t == AT_EXECFN) v = (size_t)argv[0];
    else if (t == AT_SECURE) v = 0;
    aux[ac++] = t; aux[ac++] = v;
  }
  aux[ac++] = AT_NULL; aux[ac++] = 0;
  size_t stack_sz = 1024 * 1024;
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
  free(file);
  jump_to_entry((uintptr_t)sp, entry_point);
}
