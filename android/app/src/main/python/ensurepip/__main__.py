import argparse

from . import bootstrap, version


def main(argv=None):
    parser = argparse.ArgumentParser(prog="python -m ensurepip")
    parser.add_argument("--version", action="store_true")
    parser.add_argument("--root")
    parser.add_argument("--user", action="store_true")
    parser.add_argument("--upgrade", action="store_true")
    parser.add_argument("--altinstall", action="store_true")
    parser.add_argument("--default-pip", action="store_true")
    parser.add_argument("-v", "--verbose", action="count", default=0)
    args = parser.parse_args(argv)
    if args.version:
        print(f"pip {version()} (already embedded)")
        return 0
    bootstrap(
        root=args.root,
        upgrade=args.upgrade,
        user=args.user,
        altinstall=args.altinstall,
        default_pip=args.default_pip,
        verbosity=args.verbose,
    )
    print(f"pip {version()} and setuptools are already available in the embedded Python runtime")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
