#!/usr/bin/env python3
"""Fetch Termux bionic packages and bundle the CLI userland for the APK.

Called by scripts/fetch-native.sh. Uses the Termux Packages index to resolve current package
filenames, extracts the selected packages into a temporary prefix and runs build-userland.py.
"""

import gzip
import os
import shutil
import subprocess
import sys
import tempfile
import urllib.request

REPO = "https://packages.termux.dev/apt/termux-main"
PACKAGES = [
    "bash", "coreutils", "sed", "gawk", "findutils", "tar", "xz-utils", "zstd", "diffutils",
    "jq", "git", "curl", "wget", "grep", "gzip", "bzip2",
    "readline", "ncurses", "libandroid-support", "libiconv", "libgmp", "libc++",
    "libandroid-selinux", "pcre2", "openssl3", "openssl", "liblzma", "libcurl", "libnghttp2",
    "libnghttp3", "libngtcp2", "libssh2", "libexpat", "less", "libidn2", "libunistring",
    "libuuid", "oniguruma", "libacl", "attr", "libandroid-glob", "zlib", "ca-certificates",
    "libmpfr", "libandroid-posix-semaphore", "libbz2",
]


def load_index():
    url = f"{REPO}/dists/stable/main/binary-aarch64/Packages.gz"
    raw = urllib.request.urlopen(url, timeout=60).read()
    text = gzip.decompress(raw).decode("utf-8")
    pkgs = {}
    for para in text.split("\n\n"):
        fields = {}
        for line in para.splitlines():
            if ": " in line:
                k, v = line.split(": ", 1)
                fields[k] = v
        if "Package" in fields:
            pkgs[fields["Package"]] = fields
    return pkgs


def run(cmd, cwd=None):
    subprocess.run(cmd, cwd=cwd, check=True)


def main():
    if len(sys.argv) != 5:
        raise SystemExit("usage: fetch-userland.py <jniLibs/arm64-v8a> <assets/toolchains> <root-dir> <build-userland.py>")
    jni, assets, repo_root, helper = sys.argv[1:5]
    pkgs = load_index()
    tmp = tempfile.mkdtemp(prefix="opencode-userland.")
    try:
        prefix = os.path.join(tmp, "root")
        os.makedirs(prefix)
        for name in PACKAGES:
            if name not in pkgs:
                raise SystemExit(f"Termux package not found: {name}")
            filename = pkgs[name]["Filename"]
            deb = os.path.join(tmp, os.path.basename(filename))
            url = f"{REPO}/{filename}"
            print(f"  {name}: {os.path.basename(filename)}", flush=True)
            urllib.request.urlretrieve(url, deb)
            extract = os.path.join(tmp, "x", name)
            os.makedirs(extract, exist_ok=True)
            run(["ar", "x", deb], cwd=extract)
            run(["tar", "xf", "data.tar.xz"], cwd=extract)
            src = os.path.join(extract, "data/data/com.termux/files/usr")
            if os.path.isdir(src):
                run(["cp", "-a", src + "/.", prefix + "/"])
        run([sys.executable, helper, prefix, jni, assets, repo_root])
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    main()
