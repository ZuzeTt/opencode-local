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
    if workspace:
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
    result = {
        "implementation": platform.python_implementation(),
        "version": sys.version,
        "version_info": list(sys.version_info[:3]),
        "platform": sys.platform,
        "machine": platform.machine(),
        "executable": sys.executable,
        "prefix": sys.prefix,
        "packages": packages,
        "max_output_chars": MAX_OUTPUT_CHARS,
    }
    return json.dumps(result, ensure_ascii=False)
