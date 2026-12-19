#!/usr/bin/env python3
"""Single source of truth for the web app: repository-root files.

The Android APK packages app/src/main/assets/, which must be a byte-for-byte
copy of the root web files. Edit ONLY the root copies, then run:

    python3 scripts/sync-android-assets.py          # copy root -> assets
    python3 scripts/sync-android-assets.py --check  # verify (used in CI)

A Gradle task (syncWebAssets in app/build.gradle) also copies root -> assets
before every build, so a packaged APK can never silently contain stale assets.
"""
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"
FILES = ["index.html", "sw.js", "manifest.json", "icon.svg", "icon-192.png", "icon-512.png"]


def main() -> int:
    check = "--check" in sys.argv
    drifted = []
    for name in FILES:
        src = ROOT / name
        dst = ASSETS / name
        if not src.exists():
            print(f"MISSING source: {src}")
            return 1
        data = src.read_bytes()
        if dst.exists() and dst.read_bytes() == data:
            continue
        drifted.append(name)
        if not check:
            dst.parent.mkdir(parents=True, exist_ok=True)
            dst.write_bytes(data)
            print(f"synced {name}")
    if drifted and check:
        print("Android assets out of sync with root (single source of truth):")
        for name in drifted:
            print(f"  {name}")
        print("Run: python3 scripts/sync-android-assets.py")
        return 1
    if not drifted:
        print("Android assets in sync with root files.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
