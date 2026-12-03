"""Thin ADB wrapper. Everything the agent does to the phone goes through here.

On-device (Phase 1) this layer is replaced by an AccessibilityService; keep the
interface small so the swap is mechanical.
"""

from __future__ import annotations

import io
import os
import re
import shutil
import subprocess
import time
from dataclasses import dataclass


def _find_adb() -> str:
    for cand in (
        os.environ.get("ADB"),
        shutil.which("adb"),
        os.path.expanduser("~/Library/Android/sdk/platform-tools/adb"),
        os.path.join(os.environ.get("ANDROID_HOME", ""), "platform-tools", "adb"),
    ):
        if cand and os.path.isfile(cand):
            return cand
    raise RuntimeError("adb not found; set $ADB or $ANDROID_HOME")


class DeviceError(RuntimeError):
    pass


@dataclass
class ScreenSize:
    width: int
    height: int


class Device:
    def __init__(self, serial: str | None = None):
        self.adb = _find_adb()
        self.serial = serial or self._pick_serial()
        self.size = self._screen_size()

    # ---- low level -------------------------------------------------------
    def _cmd(self, *args: str) -> list[str]:
        return [self.adb, "-s", self.serial, *args]

    def run(self, *args: str, timeout: float = 20, binary: bool = False):
        proc = subprocess.run(self._cmd(*args), capture_output=True, timeout=timeout)
        err = proc.stderr.decode(errors="replace")
        if "INJECT_EVENTS" in err or "INJECT_EVENTS" in proc.stdout.decode(errors="replace")[:2000]:
            raise DeviceError(
                "Phone refused simulated input (INJECT_EVENTS). On OnePlus/OPPO/realme enable Developer options -> "
                "'Disable permission monitoring'; on Xiaomi enable 'USB debugging (Security settings)'."
            )
        if proc.returncode != 0:
            raise DeviceError(err.strip() or f"adb {args} failed")
        return proc.stdout if binary else proc.stdout.decode(errors="replace")

    def shell(self, cmd: str, timeout: float = 20) -> str:
        return self.run("shell", cmd, timeout=timeout)

    def _pick_serial(self) -> str:
        out = subprocess.run([self.adb, "devices"], capture_output=True, text=True).stdout
        devices = [l.split()[0] for l in out.splitlines()[1:] if l.strip().endswith("device")]
        if not devices:
            raise DeviceError("No device attached. Boot the emulator or plug in a phone with USB debugging.")
        return devices[0]

    def _screen_size(self) -> ScreenSize:
        out = self.shell("wm size")
        m = re.findall(r"(\d+)x(\d+)", out)
        w, h = map(int, m[-1])  # last line = override size if any
        return ScreenSize(w, h)

    def wait_for_boot(self, timeout: float = 180) -> None:
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                if self.shell("getprop sys.boot_completed").strip() == "1":
                    return
            except DeviceError:
                pass
            time.sleep(2)
        raise DeviceError("device did not finish booting")

    # ---- observation -----------------------------------------------------
    def screenshot_png(self) -> bytes:
        return self.run("exec-out", "screencap", "-p", binary=True)

    def screenshot_jpeg(self, max_height: int = 1280, quality: int = 70) -> bytes:
        from PIL import Image

        img = Image.open(io.BytesIO(self.screenshot_png())).convert("RGB")
        if img.height > max_height:
            scale = max_height / img.height
            img = img.resize((round(img.width * scale), max_height))
        buf = io.BytesIO()
        img.save(buf, format="JPEG", quality=quality)
        return buf.getvalue()

    def ui_xml(self, retries: int = 3) -> str:
        last = ""
        for _ in range(retries):
            try:
                out = self.shell("uiautomator dump /sdcard/mau_dump.xml", timeout=15)
                last = out
                if "dumped" in out.lower():
                    return self.run("exec-out", "cat", "/sdcard/mau_dump.xml")
            except (DeviceError, subprocess.TimeoutExpired) as e:
                last = str(e)
            time.sleep(0.6)  # usually "could not get idle state" during animations
        raise DeviceError(f"uiautomator dump failed: {last}")

    def foreground_app(self) -> str:
        out = self.shell("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' | head -2")
        m = re.search(r"([a-zA-Z0-9_.]+)/[a-zA-Z0-9_.$]+", out)
        return m.group(1) if m else "unknown"

    # ---- actions ---------------------------------------------------------
    def tap(self, x: int, y: int) -> None:
        self.shell(f"input tap {x} {y}")

    def long_press(self, x: int, y: int, ms: int = 700) -> None:
        self.shell(f"input swipe {x} {y} {x} {y} {ms}")

    def swipe(self, x1: int, y1: int, x2: int, y2: int, ms: int = 350) -> None:
        self.shell(f"input swipe {x1} {y1} {x2} {y2} {ms}")

    def key(self, keycode: str) -> None:
        self.shell(f"input keyevent {keycode}")

    def clear_focused_field(self) -> None:
        # Ctrl+A then Delete. `input keycombination` exists on Android 13+.
        try:
            self.shell("input keycombination KEYCODE_CTRL_LEFT KEYCODE_A")
            self.key("KEYCODE_DEL")
        except DeviceError:
            self.shell("input keyevent KEYCODE_MOVE_END")
            self.shell("input keyevent " + " ".join(["KEYCODE_DEL"] * 60))

    def type_text(self, text: str) -> None:
        if not text.isascii():
            raise DeviceError("adb `input text` only supports ASCII; non-ASCII typing needs the on-device IME (Phase 1)")
        text = re.sub(r"[\x00-\x1f\x7f]", " ", text)   # newlines etc. would start a second shell command
        # adb input text: spaces must be %s; shell metacharacters must be escaped.
        escaped = re.sub(r"([\\\"'`$&|;<>()*?!#~{}\[\]])", r"\\\1", text).replace(" ", "%s")
        self.shell(f"input text {escaped}")

    # ---- apps & intents --------------------------------------------------
    def list_packages(self) -> list[str]:
        out = self.shell("pm list packages -3") + self.shell("pm list packages -s")
        return sorted({l.removeprefix("package:").strip() for l in out.splitlines() if l.startswith("package:")})

    def launch_package(self, package: str) -> str:
        return self.shell(f"monkey -p {package} -c android.intent.category.LAUNCHER 1")

    def start_intent(self, args: str) -> str:
        out = self.shell(f"am start -W {args}")
        if "Error" in out:
            raise DeviceError(out.strip())
        return out.strip()
