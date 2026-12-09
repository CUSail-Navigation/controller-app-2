#!/usr/bin/env python3
"""Version-bump check for pull requests (run by .github/workflows/version-check.yml).

Rules (see the README):
  - A PR that changes android/ must raise the app version
    (appVersionName in android/app/build.gradle).
  - A PR that changes pico/ must raise the Pico firmware version
    (project(... VERSION x.y.z) in pico/CMakeLists.txt).
  - After the PR, the app and Pico major versions must match: the major version is
    the app <-> Pico protocol, and the app refuses to connect to a different major.

Markdown files and .github/ never need a bump. For anything else that doesn't
(e.g. moving files around), add the `no-version-bump` label to the PR: that skips
the bump rules, but the major versions must still match.

Usage: check_versions.py BASE_REF [--skip-bump]
  BASE_REF: what the PR is compared against (e.g. origin/main). The PR's own
  version is read from the working tree.
"""
import re
import subprocess
import sys

APP_FILE = "android/app/build.gradle"
APP_PATTERN = r'def\s+appVersionName\s*=\s*"(\d+)\.(\d+)\.(\d+)"'
PICO_FILE = "pico/CMakeLists.txt"
PICO_PATTERN = r"project\(\s*\w+\s+VERSION\s+(\d+)\.(\d+)\.(\d+)"


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout


def parse(text, pattern):
    m = re.search(pattern, text or "")
    return tuple(int(x) for x in m.groups()) if m else None


def version_at(ref, path, pattern):
    """The version in `path` at git ref `ref`, or None if the file/version doesn't exist there."""
    try:
        return parse(git("show", f"{ref}:{path}"), pattern)
    except subprocess.CalledProcessError:
        return None


def version_now(path, pattern):
    """The version in `path` in the working tree (the PR), or None."""
    try:
        with open(path, encoding="utf-8") as f:
            return parse(f.read(), pattern)
    except FileNotFoundError:
        return None


def fmt(v):
    return ".".join(map(str, v)) if v else "(none)"


def needs_bump(path):
    """Changes to these files need a version bump: everything except docs and CI."""
    return not (path.endswith(".md") or path.startswith(".github/"))


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    base = sys.argv[1]
    skip_bump = "--skip-bump" in sys.argv[2:]

    # Files changed by the PR (relative to where it branched off base).
    changed = [p for p in git("diff", "--name-only", f"{base}...HEAD").splitlines() if p]
    android_changed = [p for p in changed if p.startswith("android/") and needs_bump(p)]
    pico_changed = [p for p in changed if p.startswith("pico/") and needs_bump(p)]

    app_base, app_pr = version_at(base, APP_FILE, APP_PATTERN), version_now(APP_FILE, APP_PATTERN)
    pico_base, pico_pr = version_at(base, PICO_FILE, PICO_PATTERN), version_now(PICO_FILE, PICO_PATTERN)

    print(f"App version:  {fmt(app_base)} -> {fmt(app_pr)}  ({len(android_changed)} android/ file(s) changed)")
    print(f"Pico version: {fmt(pico_base)} -> {fmt(pico_pr)}  ({len(pico_changed)} pico/ file(s) changed)")

    errors = []
    if app_pr is None:
        errors.append(f"Couldn't find appVersionName in {APP_FILE}.")
    if pico_pr is None:
        errors.append(f"Couldn't find project(... VERSION x.y.z) in {PICO_FILE}.")

    if skip_bump:
        print("`no-version-bump` label set: skipping the bump rules.")
    else:
        if android_changed and app_pr is not None and not (app_base is None or app_pr > app_base):
            errors.append(
                f"android/ changed, but the app version is {fmt(app_pr)} (main: {fmt(app_base)}). "
                f"Raise appVersionName in {APP_FILE}, or add the `no-version-bump` label if this "
                "change really doesn't need one.")
        if pico_changed and pico_pr is not None and not (pico_base is None or pico_pr > pico_base):
            errors.append(
                f"pico/ changed, but the Pico version is {fmt(pico_pr)} (main: {fmt(pico_base)}). "
                f"Raise project(... VERSION ...) in {PICO_FILE}, or add the `no-version-bump` label "
                "if this change really doesn't need one.")

    if app_pr and pico_pr and app_pr[0] != pico_pr[0]:
        errors.append(
            f"Major versions don't match: app {fmt(app_pr)}, Pico {fmt(pico_pr)}. The major version is "
            "the app <-> Pico protocol, and the app refuses to connect to a Pico with a different "
            "major version. Bump the other side's major version too.")

    if errors:
        for e in errors:
            print(f"::error::{e}")
        sys.exit(1)
    print("Version check passed.")


if __name__ == "__main__":
    main()
