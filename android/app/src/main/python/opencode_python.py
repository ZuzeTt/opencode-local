"""Python worker executed inside the app process through Chaquopy (JNI).

Called from Kotlin (PythonRuntime.kt) as:
    opencode_python.run(code, workspace, home, tmp, timeout_ms) -> JSON string
and:
    opencode_python.info() -> JSON string

This module intentionally keeps no state between `run` calls: every call gets fresh globals.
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

MAX_OUTPUT_CHARS = 65536
_TRUNCATED_MARKER = "\n…[output truncated]…\n"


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
    timeout_s = max(0.5, min(float(timeout_ms or 30000) / 1000.0, 300.0))
    started = time.monotonic()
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

    def _trace(frame, event, arg):
        if time.monotonic() > deadline:
            raise TimeoutError("Python code exceeded timeout of %.3g s" % timeout_s)
        return _trace

    globals_dict = {
        "__name__": "__main__",
        "__builtins__": __builtins__,
        "__doc__": None,
        "__package__": None,
        "__spec__": None,
    }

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

    elapsed_ms = int((time.monotonic() - started) * 1000)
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


def pip_run(args, workspace, home, tmp, timeout_ms=120000):
    """Run pip in-process. `install` defaults to --target <workspace>/.pydeps."""
    started = time.monotonic()
    out = io.StringIO()
    err = io.StringIO()
    timeout_s = max(5.0, min(float(timeout_ms or 120000) / 1000.0, 300.0))
    deadline = started + timeout_s
    for key, value in (("HOME", home), ("TMPDIR", tmp)):
        if value:
            os.environ[key] = value
            try:
                os.makedirs(value, exist_ok=True)
            except Exception:
                pass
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
        # Android's embedded runtime cannot build source distributions: pip's build isolation
        # subprocess (app_process64) crashes, and native extensions need Android/bionic wheels.
        # Only prebuilt wheels (pure Python at runtime) are supported.
        has_binary_policy = any(
            a == "--only-binary" or a.startswith("--only-binary=") or
            a == "--no-binary" or a.startswith("--no-binary=") for a in argv
        )
        if not has_binary_policy:
            argv.append("--only-binary=:all:")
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
    elapsed_ms = int((time.monotonic() - started) * 1000)
    result = {
        "ok": exit_code == 0 and error_text is None,
        "exit_code": exit_code,
        "args": argv,
        "target": target if argv and argv[0] == "install" else None,
        "stdout": _clip(out.getvalue()),
        "stderr": _clip(err.getvalue()),
        "duration_ms": elapsed_ms,
    }
    if time.monotonic() > deadline:
        result["ok"] = False
        result["error"] = "pip exceeded timeout of %.0f s" % timeout_s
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
        hint = (
            "Runtime pip only installs prebuilt wheels; source builds are disabled on Android "
            "(pip's build-isolation subprocess cannot run). Pure-Python wheels (py3-none-any) and "
            "packages with Android/bionic wheels (cp314 ... android_arm64_v8a, e.g. numpy) install "
            "normally. If no compatible Android wheel exists for this package/version, bundle it "
            "at build time via Chaquopy's pip block or use a pure-Python alternative."
        )
        result["ok"] = False
        result["hint"] = hint
        if not result.get("error"):
            result["error"] = hint
    if error_text:
        result["ok"] = False
        result["error"] = _clip(error_text)
    return json.dumps(result, ensure_ascii=False)
