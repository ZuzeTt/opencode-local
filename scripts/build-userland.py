#!/usr/bin/env python3
"""Bundle selected Termux bionic CLI tools into jniLibs + a symlink manifest.

Input: an extracted Termux prefix (root) containing bin/, lib/, etc/ (from the packages fetched by
scripts/fetch-native.sh). Output:
  - jniLibs/arm64-v8a/libcli_<tool>.so   (executables, renamed so PackageManager extracts them)
  - jniLibs/arm64-v8a/libul_<lib>.so     (needed shared libraries, uniquely renamed)
  - assets/toolchains/userland-map.txt   (BIN <command> <jniLibFile> / LIB <soname> <jniLibFile>)
  - assets/toolchains/cert.pem           (CA bundle for curl/wget/git)
"""

import os
import re
import shutil
import subprocess
import sys

TOOLS = {
    "bash": "bash",
    "coreutils": "coreutils",
    "sed": "sed",
    "gawk": "gawk",
    "find": "find",
    "xargs": "xargs",
    "tar": "tar",
    "xz": "xz",
    "xzdec": "xzdec",
    "zstd": "zstd",
    "diff": "diff",
    "diff3": "diff3",
    "sdiff": "sdiff",
    "cmp": "cmp",
    "jq": "jq",
    "git": "git",
    "curl": "curl",
    "wget": "wget",
    "grep": "grep",
    "gzip": "gzip",
    "bzip2": "bzip2",
}

# Extra git helper executables needed for https remotes and scripts.
GIT_HELPERS = ["git-remote-http", "git-sh-i18n--envsubst"]

SYSTEM_LIBS = {"libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so"}
EXISTING_NATIVE_LIBS = {"libpcre2-8.so"}  # already shipped for ripgrep; same ABI/SONAME


def patch_termux_paths(path):
    """Termux builds embed /data/data/com.termux/files/usr/bin/sh as SHELL_PATH; Android has
    /system/bin/sh. Overwrite the string in place with NUL padding (same length, valid C string)."""
    old = b"/data/data/com.termux/files/usr/bin/sh"
    new = b"/system/bin/sh"
    if len(new) >= len(old):
        raise SystemExit("replacement path is not shorter")
    with open(path, "rb") as fh:
        data = fh.read()
    if old not in data:
        return
    patched = data.replace(old, new + b"\x00" * (len(old) - len(new)))
    with open(path, "wb") as fh:
        fh.write(patched)


def needed_libs(path):
    out = subprocess.run(["readelf", "-d", path], capture_output=True, text=True, check=True).stdout
    return re.findall(r"NEEDED.*\[([^\]]+)\]", out)


def main():
    if len(sys.argv) != 5:
        raise SystemExit("usage: build-userland.py <termux-root> <jniLibs/arm64-v8a> <assets/toolchains> <root-dir>")
    root, jni, assets, repo_root = sys.argv[1:5]
    os.makedirs(jni, exist_ok=True)
    os.makedirs(assets, exist_ok=True)

    bindir = os.path.join(root, "bin")
    libdir = os.path.join(root, "lib")
    if not os.path.isdir(bindir) or not os.path.isdir(libdir):
        raise SystemExit(f"missing bin/ or lib/ in {root}")

    # Map command name -> tool key (includes symlink aliases such as egrep -> grep, gnproc etc.)
    commands = {}
    for name in os.listdir(bindir):
        path = os.path.join(bindir, name)
        if os.path.islink(path):
            target = os.readlink(path)
            if target in TOOLS:
                commands[name] = target
    for name, key in TOOLS.items():
        if os.path.isfile(os.path.join(bindir, key)):
            commands.setdefault(name, key)
    if "bash" not in commands or "git" not in commands:
        raise SystemExit("expected bash and git in Termux root")

    helper_files = {}
    for helper in GIT_HELPERS:
        p = os.path.join(root, "libexec", "git-core", helper)
        if os.path.isfile(p) and not os.path.islink(p):
            helper_files[helper] = p

    # Resolve symlink aliases in lib/ to real files.
    lib_alias = {}
    for name in os.listdir(libdir):
        p = os.path.join(libdir, name)
        if os.path.isfile(p):
            lib_alias[name] = p

    def target_path(tool):
        if tool.startswith("githelper:"):
            return helper_files[tool.split(":", 1)[1]]
        if tool.startswith("git-root:"):
            return os.path.join(root, "libexec", "git-core", tool.split(":", 1)[1])
        return os.path.join(bindir, tool)

    unique_targets = set(commands.values())
    for helper in helper_files:
        unique_targets.add("git-root:" + helper)

    queue = []
    missing = set()
    for tool in sorted(unique_targets):
        for soname in needed_libs(target_path(tool)):
            if soname in SYSTEM_LIBS:
                continue
            if soname in EXISTING_NATIVE_LIBS:
                continue
            if soname not in lib_alias:
                missing.add((tool, soname))
            else:
                queue.append(soname)
    used = set()
    while queue:
        soname = queue.pop()
        if soname in used:
            continue
        used.add(soname)
        for dep in needed_libs(lib_alias[soname]):
            if dep in SYSTEM_LIBS or dep in EXISTING_NATIVE_LIBS:
                continue
            if dep not in lib_alias:
                missing.add((soname, dep))
            else:
                queue.append(dep)
    if missing:
        raise SystemExit("missing shared libraries: " + repr(sorted(missing)))

    def sanitize(name):
        return re.sub(r"[^A-Za-z0-9]+", "_", name).strip("_")

    # Copy unique executables.
    bin_map = {}  # command -> jni filename
    tool_to_jni = {}
    for tool in sorted(unique_targets):
        src = target_path(tool)
        if tool.startswith("git-root:"):
            jni_name = "libcli_git_" + sanitize(tool.split(":", 1)[1]) + ".so"
        else:
            jni_name = "libcli_" + sanitize(tool) + ".so"
        dest = os.path.join(jni, jni_name)
        shutil.copy2(src, dest)
        patch_termux_paths(dest)
        os.chmod(dest, 0o755)
        tool_to_jni[tool] = jni_name

    for cmd, tool in sorted(commands.items()):
        bin_map[cmd] = tool_to_jni[tool]

    # Copy unique shared library targets.
    lib_map = {}  # soname -> jni filename
    real_to_jni = {}
    for soname in sorted(used):
        src = lib_alias[soname]
        real = os.path.realpath(src)
        if real not in real_to_jni:
            jni_name = "libul_" + sanitize(os.path.basename(real)) + ".so"
            dest = os.path.join(jni, jni_name)
            shutil.copy2(src, dest)
            patch_termux_paths(dest)
            os.chmod(dest, 0o644)
            real_to_jni[real] = jni_name
        lib_map[soname] = real_to_jni[real]

    with open(os.path.join(assets, "userland-map.txt"), "w", encoding="utf-8") as f:
        f.write("# generated by scripts/build-userland.py; BIN/LIB symlink targets in jniLibs\n")
        for cmd, jni_name in sorted(bin_map.items()):
            f.write(f"BIN\t{cmd}\t{jni_name}\n")
        for soname, jni_name in sorted(lib_map.items()):
            f.write(f"LIB\t{soname}\t{jni_name}\n")
        for helper, jni_name in sorted((h, tool_to_jni["git-root:" + h]) for h in helper_files):
            f.write(f"GIT\t{helper}\t{jni_name}\n")

    cert = os.path.join(root, "etc", "tls", "cert.pem")
    if os.path.isfile(cert):
        shutil.copy2(cert, os.path.join(assets, "cert.pem"))
    else:
        raise SystemExit("missing etc/tls/cert.pem")

    print(f"userland: {len(commands)} commands, {len(unique_targets)} executables, {len(used)} shared libs")
    print(f"  manifest: {os.path.join(assets, 'userland-map.txt')}")


if __name__ == "__main__":
    main()
