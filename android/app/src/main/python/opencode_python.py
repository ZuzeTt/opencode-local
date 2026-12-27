"""Python worker executed inside the app process through Chaquopy (JNI).

Called from Kotlin (PythonRuntime.kt) as:
    opencode_python.run(code, workspace, home, tmp, timeout_ms) -> JSON string
and:
    opencode_python.info() -> JSON string

`run` keeps a per-workspace globals dictionary, so variables, functions and imported modules
persist between calls in the same app process (restart the app/server to reset state).
"""

import contextlib
import io
import json
import os
import platform
import shlex
import sys
import time
import traceback

# Saved before any user code can monkeypatch time (e.g. freezegun); the timeout tracer must use a
# real monotonic clock so a frozen clock cannot make it loop forever.
_MONOTONIC = time.monotonic
MAX_OUTPUT_CHARS = 65536
_TRUNCATED_MARKER = "\n…[output truncated]…\n"
_RUN_GLOBALS = {}


def _globals_for(workspace):
    key = os.path.realpath(workspace) if workspace else ""
    state = _RUN_GLOBALS.get(key)
    if state is None:
        state = {
            "__name__": "__main__",
            "__builtins__": __builtins__,
            "__doc__": None,
            "__package__": None,
            "__spec__": None,
        }
        _RUN_GLOBALS[key] = state
    return state


def _clip(text):
    if len(text) <= MAX_OUTPUT_CHARS:
        return text
    half = MAX_OUTPUT_CHARS // 2
    return text[:half] + _TRUNCATED_MARKER + text[-half:]


def _format_exception(error):
    import traceback as _tb

    user_frames = []
    for frame in _tb.extract_tb(error.__traceback__):
        if os.path.abspath(frame.filename) != os.path.abspath(__file__):
            user_frames.append(frame)
    parts = _tb.format_list(user_frames)
    parts.extend(_tb.format_exception_only(type(error), error))
    return "".join(parts).strip()


_ENV_APPLIED = False




def _patch_android_sdist_sources():
    """Patch known sdists that check sys.platform themselves (psutil treats android as Linux)."""
    try:
        if not (os.path.isfile("pyproject.toml") or os.path.isfile("setup.py")):
            return
        common = os.path.join("psutil", "_common.py")
        if not os.path.isfile(common):
            return
        with open(common, "r", encoding="utf-8") as handle:
            text = handle.read()
        old = 'LINUX = sys.platform.startswith("linux")'
        if old not in text:
            return
        with open(common, "w", encoding="utf-8") as handle:
            handle.write(text.replace(old, 'LINUX = sys.platform.startswith(("linux", "android"))'))
    except Exception:
        pass


def _configure_android_python():
    """Make the embedded JNI Python use the standalone CLI Python for subprocesses and
    expose Android/bionic compiler defaults plus real sysconfig paths for pip source builds."""
    bin_dir = os.environ.get("OPENCODE_BIN", "")
    candidates = []
    if bin_dir:
        candidates.extend([os.path.join(bin_dir, "python3"), os.path.join(bin_dir, "python")])
    home = os.environ.get("OPENCODE_PYTHON_HOME", "")
    if home:
        base = os.path.dirname(home.rstrip("/"))
        candidates.extend([os.path.join(base, "bin", "python3"), os.path.join(base, "bin", "python")])
    cli = None
    for cand in candidates:
        if cand and os.path.exists(cand) and os.access(cand, os.X_OK):
            cli = cand
            break
    if cli:
        sys.executable = cli
        try:
            sys._base_executable = cli
        except Exception:
            pass
    home = os.path.realpath(home or sys.prefix)
    include = os.path.join(home, "include", "python3.14")
    libdir = os.path.join(home, "lib")
    native = os.path.dirname(os.path.realpath(sys.executable)) if getattr(sys, "executable", "") else os.path.join(home, "bin")
    defaults = {
        "CC": "clang",
        "CXX": "clang++",
        "AR": "ar",
        "RANLIB": "ranlib",
        "CFLAGS": "-O3 -DNDEBUG",
        "CXXFLAGS": "-O3 -DNDEBUG",
        "LDSHARED": "clang -shared -L" + native,
        "LDCXXSHARED": "clang++ -shared -L" + native,
    }
    for key, value in defaults.items():
        os.environ.setdefault(key, value)
    try:
        import sysconfig
        config_vars = sysconfig.get_config_vars()
    except Exception:
        config_vars = None
    if isinstance(config_vars, dict):
        config_vars.update({
            "INCLUDEDIR": os.path.join(home, "include"),
            "CONFINCLUDEDIR": os.path.join(home, "include"),
            "INCLUDEPY": include,
            "CONFINCLUDEPY": include,
            "LIBDIR": libdir,
            "LIBPL": os.path.join(libdir, "python3.14", "config-3.14-aarch64-linux-android"),
            "BINLIBDEST": os.path.join(libdir, "python3.14"),
            "DESTLIB": os.path.join(libdir, "python3.14"),
            "CC": os.environ["CC"],
            "CXX": os.environ["CXX"],
            "AR": os.environ["AR"],
            "RANLIB": os.environ["RANLIB"],
            "CFLAGS": os.environ["CFLAGS"],
            "CXXFLAGS": os.environ["CXXFLAGS"],
            "PY_CFLAGS": os.environ["CFLAGS"] + " -fPIC",
            "CONFIGURE_CFLAGS": os.environ["CFLAGS"],
            "CCSHARED": "-fPIC",
            "LDSHARED": os.environ["LDSHARED"],
            "LDCXXSHARED": os.environ["LDCXXSHARED"],
            "LDFLAGS": os.environ.get("LDFLAGS", ""),
        })


def _patch_pip_for_android():
    """Point pip's helper scripts at real files in the extracted PYTHONHOME.

    Chaquopy ships pip as sourceless `.pyc` inside `requirements-common.imy`; PythonCliRuntime
    materializes `.py` symlinks and Python headers in files/local-opencode/python for subprocesses.
    """
    home = os.path.realpath(os.environ.get("OPENCODE_PYTHON_HOME") or sys.prefix)
    site = os.path.join(home, "lib", "python3.14", "site-packages")
    runner = os.path.join(site, "pip", "__pip-runner__.py")
    inproc = os.path.join(site, "pip", "_vendor", "pyproject_hooks", "_in_process", "_in_process.py")
    try:
        from pip._internal.utils import misc as pip_misc
        pip_misc.get_runnable_pip = lambda: runner
    except Exception:
        pass
    for modname in ("pip._internal.build_env.installer", "pip._internal.cli.main_parser"):
        try:
            mod = __import__(modname, fromlist=["*"])
            if hasattr(mod, "get_runnable_pip"):
                mod.get_runnable_pip = lambda: runner
        except Exception:
            pass
    try:
        from pip._vendor.pyproject_hooks import _impl as hooks_impl
        from pip._vendor.pyproject_hooks import _in_process as hooks_inproc
        @contextlib.contextmanager
        def _script_path():
            yield inproc
        hooks_impl._in_proc_script_path = _script_path
        hooks_inproc._in_proc_script_path = _script_path
    except Exception:
        pass


def _configure_dns():
    """Make dnspython use Android's DNS servers instead of the missing /etc/resolv.conf."""
    raw = os.environ.get("OPENCODE_DNS_SERVERS", "")
    servers = [part.strip() for part in raw.split(",") if part.strip()]
    if not servers:
        servers = ["1.1.1.1", "8.8.8.8"]
    try:
        import dns.resolver
    except Exception:
        return
    try:
        if not getattr(dns.resolver, "_opencode_android_patch", False):
            orig_init = dns.resolver.Resolver.__init__

            def _android_init(self, filename="/etc/resolv.conf", configure=True):
                if configure:
                    orig_init(self, configure=False)
                    self.nameservers = list(getattr(dns.resolver, "_opencode_android_servers", servers))
                    self.search = []
                else:
                    orig_init(self, filename=filename, configure=False)

            dns.resolver.Resolver.__init__ = _android_init
            dns.resolver._opencode_android_patch = True
            dns.resolver._opencode_android_servers = list(servers)
        else:
            dns.resolver._opencode_android_servers[:] = servers
        resolver = dns.resolver.Resolver(configure=False)
        resolver.nameservers = list(servers)
        resolver.search = []
        dns.resolver.default_resolver = resolver
    except Exception:
        pass


def configure_env(env_json):
    """Apply the app's tool environment (PATH, LD_LIBRARY_PATH, tcc/git/SSL vars, DNS) to
    os.environ so subprocesses spawned from Python see the same tools as the shell tool."""
    global _ENV_APPLIED
    try:
        data = json.loads(env_json)
        if isinstance(data, dict):
            for key, value in data.items():
                if value is not None:
                    os.environ[str(key)] = str(value)
        _ENV_APPLIED = True
    except Exception:
        pass
    _configure_android_python()
    _configure_dns()
    return 0


def _pydeps_dir(workspace):
    return os.path.join(workspace, ".pydeps") if workspace else None


def _add_pydeps(workspace):
    pydeps = _pydeps_dir(workspace)
    if pydeps and os.path.isdir(pydeps) and pydeps not in sys.path:
        sys.path.insert(0, pydeps)
        return pydeps
    return None


def run(code, workspace, home, tmp, timeout_ms=30000):
    """Execute `code` with stdout/stderr captured and return a JSON result string."""
    timeout_s = max(0.5, min(float(timeout_ms or 30000) / 1000.0, 600.0))
    started = _MONOTONIC()
    deadline = started + timeout_s
    out = io.StringIO()
    err = io.StringIO()
    ok = True
    error_text = None

    old_cwd = None
    try:
        old_cwd = os.getcwd()
    except Exception:
        pass
    for key, value in (("HOME", home), ("TMPDIR", tmp)):
        if value:
            os.environ[key] = value
            try:
                os.makedirs(value, exist_ok=True)
            except Exception:
                pass

    added_workspace = False
    added_pydeps = None
    if workspace:
        added_pydeps = _add_pydeps(workspace)
        if workspace not in sys.path:
            sys.path.insert(0, workspace)
            added_workspace = True
        _configure_dns()

    workspace_prefix = (os.path.realpath(workspace) + os.sep) if workspace else None
    pydeps_prefix = (workspace_prefix + ".pydeps" + os.sep) if workspace_prefix else None

    def _is_user_frame(filename):
        if filename == "<python_run>":
            return True
        if workspace_prefix and filename.startswith(workspace_prefix):
            return not (pydeps_prefix and filename.startswith(pydeps_prefix))
        return False

    def _trace(frame, event, arg):
        # Only trace lines in user code (not stdlib/site-packages such as freezegun); tracing
        # every line of library internals made freeze_time.start() take longer than its timeout.
        if event == "call" and not _is_user_frame(frame.f_code.co_filename):
            return None
        if _MONOTONIC() > deadline:
            raise TimeoutError("Python code exceeded timeout of %.3g s" % timeout_s)
        return _trace

    globals_dict = _globals_for(workspace)

    try:
        if workspace:
            os.chdir(workspace)
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            try:
                compiled = compile(code, "<python_run>", "exec")
            except SyntaxError as syntax_error:
                ok = False
                error_text = _format_exception(syntax_error)
            else:
                sys.settrace(_trace)
                try:
                    exec(compiled, globals_dict)
                finally:
                    sys.settrace(None)
    except BaseException as exc:  # noqa: BLE001 - report any failure to the model
        sys.settrace(None)
        ok = False
        error_text = _format_exception(exc)
    finally:
        sys.settrace(None)
        if old_cwd:
            try:
                os.chdir(old_cwd)
            except Exception:
                pass
        if added_pydeps:
            try:
                sys.path.remove(added_pydeps)
            except ValueError:
                pass
        if added_workspace:
            try:
                sys.path.remove(workspace)
            except ValueError:
                pass

    elapsed_ms = int((_MONOTONIC() - started) * 1000)
    result = {
        "ok": ok,
        "stdout": _clip(out.getvalue()),
        "stderr": _clip(err.getvalue()),
        "duration_ms": elapsed_ms,
    }
    if error_text:
        result["error"] = _clip(error_text)
    return json.dumps(result, ensure_ascii=False)


def info():
    """Return information about the embedded CPython runtime."""
    packages = []
    try:
        import importlib.metadata as metadata

        packages = sorted({dist.metadata.get("Name") or "" for dist in metadata.distributions()} - {""})
    except Exception:
        pass
    ensurepip_version = None
    try:
        import ensurepip

        ensurepip_version = ensurepip.version()
    except Exception:
        pass
    result = {
        "implementation": platform.python_implementation(),
        "version": sys.version,
        "version_info": list(sys.version_info[:3]),
        "platform": sys.platform,
        "machine": platform.machine(),
        "executable": sys.executable,
        "prefix": sys.prefix,
        "packages": packages,
        "ensurepip_version": ensurepip_version,
        "max_output_chars": MAX_OUTPUT_CHARS,
    }
    return json.dumps(result, ensure_ascii=False)


def pip_run(args, workspace, home, tmp, timeout_ms=600000):
    """Run pip in-process. `install` defaults to --target <workspace>/.pydeps."""
    started = _MONOTONIC()
    out = io.StringIO()
    err = io.StringIO()
    timeout_s = max(5.0, min(float(timeout_ms or 600000) / 1000.0, 3600.0))
    deadline = started + timeout_s
    for key, value in (("HOME", home), ("TMPDIR", tmp)):
        if value:
            os.environ[key] = value
            try:
                os.makedirs(value, exist_ok=True)
            except Exception:
                pass
    if workspace:
        _add_pydeps(workspace)
        _configure_dns()
    if isinstance(args, str):
        try:
            argv = shlex.split(args)
        except ValueError as exc:
            return json.dumps({"ok": False, "stdout": "", "stderr": "", "error": "Invalid pip arguments: %s" % exc})
    else:
        argv = list(args or [])
    if not argv:
        return json.dumps({"ok": False, "stdout": "", "stderr": "", "error": "Empty pip arguments; example: install requests"})
    target = _pydeps_dir(workspace) if workspace else None
    if argv[0] == "install":
        if target:
            os.makedirs(target, exist_ok=True)
            has_target = any(a == "--target" or a == "-t" or a.startswith("--target=") for a in argv)
            if not has_target:
                argv.extend(["--target", target])
    old_cwd = None
    try:
        old_cwd = os.getcwd()
    except Exception:
        pass
    exit_code = 0
    error_text = None
    try:
        if workspace:
            os.chdir(workspace)
        _patch_android_sdist_sources()
        _configure_android_python()
        _patch_pip_for_android()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            from pip._internal.cli.main import main as pip_main

            try:
                rc = pip_main(argv)
                if isinstance(rc, int):
                    exit_code = rc
            except SystemExit as exc:
                code = exc.code
                if code is None:
                    exit_code = 0
                elif isinstance(code, int):
                    exit_code = code
                else:
                    error_text = str(code)
                    exit_code = 1
    except BaseException as exc:  # noqa: BLE001
        exit_code = 1
        error_text = "%s: %s" % (type(exc).__name__, exc)
    finally:
        if old_cwd:
            try:
                os.chdir(old_cwd)
            except Exception:
                pass
    elapsed_ms = int((_MONOTONIC() - started) * 1000)
    result = {
        "ok": exit_code == 0 and error_text is None,
        "exit_code": exit_code,
        "args": argv,
        "target": target if argv and argv[0] == "install" else None,
        "stdout": _clip(out.getvalue()),
        "stderr": _clip(err.getvalue()),
        "duration_ms": elapsed_ms,
    }
    if _MONOTONIC() > deadline:
        result["ok"] = False
        result["error"] = "pip exceeded timeout of %.0f s" % timeout_s
    if workspace:
        _add_pydeps(workspace)
    _configure_dns()
    combined = (out.getvalue() + "\n" + err.getvalue()).lower()
    source_build = (
        "failed building wheel" in combined
        or "installing build dependencies" in combined
        or "building wheel for" in combined
        or "subprocess-exited-with-error" in combined
    )
    no_wheel = (
        "could not find a version that satisfies" in combined
        or "no matching distribution" in combined
        or "no matching distributions" in combined
    )
    if exit_code != 0 and (source_build or no_wheel):
        if source_build:
            hint = (
                "Source builds require the Clang toolchain pack (Settings → Phone tools → "
                "Compilers → Clang) so `clang`/`ar`/`ranlib` are in PATH; check the build log "
                "above for missing headers or C library dependencies."
            )
        else:
            hint = (
                "No compatible Android wheel was found for this package/version. Install the "
                "Clang toolchain pack (Settings → Phone tools → Compilers) to build the source "
                "distribution, or pass --only-binary=:all: to fail fast on sdists."
            )
        result["ok"] = False
        result["hint"] = hint
        if not result.get("error"):
            result["error"] = hint
    if error_text:
        result["ok"] = False
        result["error"] = _clip(error_text)
    return json.dumps(result, ensure_ascii=False)
