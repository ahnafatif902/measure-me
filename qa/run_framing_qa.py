#!/usr/bin/env python3
"""Deterministic DroidRun QA pass for the MeasureMe camera flow.

Drives the same steps as qa/scenarios/framing_brackets.yaml through DroidRun's
`device` primitives (tap / ui / start / screenshot), so it needs no LLM provider
key and gives a stable pass/fail for CI.

Usage:  python qa/run_framing_qa.py [--serial 3a18c8861024]
Exit:   0 all checks passed, 1 a check failed, 2 harness error.
"""

from __future__ import annotations

import argparse
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

PKG = "com.measureme.app"
ARTIFACTS = Path(__file__).resolve().parent / "artifacts"

# The hint pill lives inside FramingOverlay — the same composable that draws the
# four corner brackets. Its presence proves the overlay is composed and laid out.
HINTS = (
    "A little closer. Fill the frame.",
    "Good. Hold still.",
    "Step back until your head and feet fit.",
)
# Text that only the camera screen carries: the reference card's instruction.
# (The home screen also mentions "A4 sheet", so that alone is not a marker.)
CARD_MARKER = "Stand in frame holding an A4 sheet"

BOUNDS_RE = re.compile(r"-\s*\((\d+),(\d+),(\d+),(\d+)\)\s*$")

results: list[tuple[str, bool, str]] = []


def record(name: str, ok: bool, detail: str = "") -> None:
    results.append((name, ok, detail))
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f" — {detail}" if detail else ""))


def run(cmd: list[str], timeout: int = 180) -> str:
    env = dict(os.environ, PYTHONIOENCODING="utf-8", PYTHONUTF8="1")
    proc = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8",
                          errors="replace", timeout=timeout, env=env)
    return (proc.stdout or "") + (proc.stderr or "")


def droidrun(serial: str, *args: str, timeout: int = 180) -> str:
    # `-d` is a per-subcommand flag on this CLI, so it goes last.
    return run(["droidrun", *args, "-d", serial], timeout=timeout)


def adb(serial: str, *args: str, timeout: int = 120) -> str:
    return run(["adb", "-s", serial, *args], timeout=timeout)


def find_bounds(ui_dump: str, needle: str) -> tuple[int, int] | None:
    """Centre point of the first node whose row contains `needle`."""
    for line in ui_dump.splitlines():
        if needle.lower() in line.lower():
            m = BOUNDS_RE.search(line)
            if m:
                x1, y1, x2, y2 = (int(v) for v in m.groups())
                return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def wait_for(serial: str, needle: str, seconds: float = 20.0) -> tuple[bool, str]:
    """Poll the accessibility tree until `needle` appears."""
    deadline = time.time() + seconds
    last = ""
    while time.time() < deadline:
        last = droidrun(serial, "device", "ui")
        if needle.lower() in last.lower():
            return True, last
        time.sleep(1.5)
    return False, last


def screen_size(serial: str) -> tuple[int, int]:
    out = adb(serial, "shell", "wm", "size")
    m = re.search(r"(\d+)x(\d+)", out)
    if not m:
        return 1080, 2400
    return int(m.group(1)), int(m.group(2))


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL", "3a18c8861024"))
    args = ap.parse_args()
    serial = args.serial

    if "device" not in adb(serial, "devices"):
        print(f"harness error: device {serial} is not attached", file=sys.stderr)
        return 2

    ARTIFACTS.mkdir(parents=True, exist_ok=True)

    # 1 — clean logcat so a crash check only covers this run.
    adb(serial, "logcat", "-c")
    adb(serial, "shell", "am", "force-stop", PKG)

    # 2 — launch.
    droidrun(serial, "device", "start", PKG)
    launched = adb(serial, "shell", "pidof", PKG).strip()
    record("app launches (process alive)", bool(launched), f"pid {launched or 'none'}")

    # 3 — home screen, then tap "Measure now".
    #     Compose needs a moment after process start to attach its click
    #     handlers, so settle first and retry the tap if nothing moved.
    time.sleep(3)
    home_ok, home_ui = wait_for(serial, "Measure now", 25)
    record("home screen shows 'Measure now'", home_ok)

    # 4 — camera screen: the hint pill (drawn by FramingOverlay).
    hint_seen = None
    cam_ui = ""
    tapped = False
    for attempt in range(1, 4):
        point = find_bounds(home_ui if not tapped else droidrun(serial, "device", "ui"), "Measure now")
        if point is not None:
            droidrun(serial, "device", "tap", str(point[0]), str(point[1]))
            tapped = True
        deadline = time.time() + 12
        while time.time() < deadline and hint_seen is None:
            cam_ui = droidrun(serial, "device", "ui")
            for h in HINTS:
                if h.lower() in cam_ui.lower():
                    hint_seen = h
                    break
            if hint_seen is not None:
                break
            time.sleep(1.5)
        if hint_seen is not None:
            record("tap 'Measure now' opens the viewfinder", True,
                   f"attempt {attempt}, hint: {hint_seen}")
            break
    if hint_seen is None:
        record("tap 'Measure now' opens the viewfinder", False,
               f"no hint after {attempt} tap attempt(s)")
    record("camera screen appears (framing hint pill)", hint_seen is not None,
           hint_seen or "no hint found")

    # 5 — still the camera screen, not a transitional state.
    record(f"reference card visible ('{CARD_MARKER}')", CARD_MARKER.lower() in cam_ui.lower())

    # 6 — screenshot for the bracket visual check.
    out = droidrun(serial, "device", "screenshot")
    path = None
    for line in out.splitlines():
        line = line.strip()
        if line.lower().endswith(".png") and Path(line).exists():
            path = Path(line)
            break
    if path is None:
        # Fall back to a binary-clean device capture.
        shot = ARTIFACTS / "camera_brackets.png"
        env = dict(os.environ)
        with open(shot, "wb") as fh:
            subprocess.run(["adb", "-s", serial, "exec-out", "screencap", "-p"],
                           stdout=fh, env=env, check=False)
        path = shot if shot.exists() and shot.stat().st_size > 0 else None
    if path is not None:
        dest = ARTIFACTS / "camera_brackets.png"
        if path.resolve() != dest.resolve():
            shutil.copyfile(path, dest)
        w, h = screen_size(serial)
        record("screenshot captured", True, f"{dest} ({w}x{h})")
    else:
        record("screenshot captured", False, "droidrun returned no file")

    # 7 — crash check.
    crash = adb(serial, "logcat", "-d", "-b", "crash")
    fatal = "FATAL EXCEPTION" in crash or PKG in crash and "FATAL" in crash
    record("no FATAL EXCEPTION in crash buffer", not fatal,
           "" if not fatal else crash.strip().splitlines()[-1])

    failed = [n for n, ok, _ in results if not ok]
    print()
    print(f"{len(results) - len(failed)}/{len(results)} checks passed")
    if failed:
        print("failed: " + ", ".join(failed))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
