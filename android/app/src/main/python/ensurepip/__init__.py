"""Embedded-runtime compatibility shim for CPython's ensurepip.

The app already ships pip and setuptools inside Chaquopy's packaged Python environment (and
``sys.prefix`` lives in the read-only APK), so there are no bundled wheels to install here.
``version()`` reports the embedded pip version and ``bootstrap()`` is a no-op that returns None.
"""

from importlib import metadata

__all__ = ["version", "bootstrap"]


def version():
    """Return the pip version already available in the embedded Python environment."""
    try:
        return metadata.version("pip")
    except Exception:
        return "unknown"


def bootstrap(*, root=None, upgrade=False, user=False, altinstall=False, default_pip=False, verbosity=0):
    """Compatibility stub: pip/setuptools are preinstalled, so nothing needs bootstrapping."""
    if altinstall and default_pip:
        raise ValueError("Cannot use altinstall and default_pip together")
    return None
