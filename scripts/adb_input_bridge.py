#!/usr/bin/env python3
"""OneTicket ADB input bridge (PC companion).

Keep the phone connected with USB debugging and leave this script running on the PC.
It runs `adb reverse tcp:18946 tcp:18946`; the OneTicket app connects to device loopback
18946 and sends tap/swipe requests, which this script executes as `adb shell input tap|swipe`
(shell UID). That reaches real Damai's self-drawn buttons that ignore accessibility gestures.
"""
import argparse
import os
import re
import shutil
import socket
import subprocess
import sys
import time

PORT = 18946


def find_adb():
    candidates = [
        shutil.which("adb"),
        os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe"),
        os.path.join(os.environ.get("ANDROID_SDK_ROOT", ""), "platform-tools", "adb.exe"),
        os.path.join(os.environ.get("ANDROID_HOME", ""), "platform-tools", "adb.exe"),
    ]
    for c in candidates:
        if c and os.path.isfile(c):
            return c
    raise SystemExit("adb.exe not found. Set ANDROID_SDK_ROOT or add platform-tools to PATH.")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", default="")
    args = ap.parse_args()
    adb = find_adb()
    serial = args.serial
    if not serial:
        out = subprocess.run([adb, "devices"], capture_output=True, text=True).stdout
        devices = [line.split()[0] for line in out.splitlines() if re.match(r"^\S+\s+device$", line)]
        physical = [d for d in devices if not d.startswith("emulator-")]
        pick = physical or devices
        if not pick:
            raise SystemExit("No authorized Android device. Connect the phone with USB debugging enabled.")
        serial = pick[0]

    def run(*params, timeout=6):
        try:
            return subprocess.run([adb, "-s", serial, *params], capture_output=True, text=True,
                                  errors="replace", timeout=timeout)
        except Exception:
            return None

    def read_token():
        for pkg in ("com.helmd.oneticket.debug", "com.helmd.oneticket"):
            r = run("shell", "cat", f"/sdcard/Android/data/{pkg}/files/bridge_token.txt", timeout=4)
            if r:
                t = r.stdout.strip()
                if re.fullmatch(r"[0-9a-f]{16}", t):
                    return t
        return None

    print(f"OneTicket ADB input bridge: device {serial} (Ctrl+C to stop)", flush=True)
    run("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", PORT))
    srv.listen(4)
    print(f"Listening on 127.0.0.1:{PORT}; waiting for OneTicket...", flush=True)
    while True:
        conn, _ = srv.accept()
        try:
            rf = conn.makefile("r", encoding="utf-8", newline="\n")
            wf = conn.makefile("w", encoding="utf-8", newline="\n", buffering=1)
            hello = rf.readline().strip()
            print(f"handshake received (len={len(hello)})", flush=True)
            token = hello[6:] if hello.startswith("HELLO ") else ""
            expected = read_token()
            if not expected or token != expected:
                print(f"handshake rejected: expected={bool(expected)} len={len(token)}", flush=True)
                wf.write("ERR\n")
                wf.flush()
                conn.close()
                continue
            print("OneTicket connected. Waiting for input commands...", flush=True)
            while True:
                line = rf.readline()
                if not line:
                    break
                print(f"raw command: {line.strip()}", flush=True)
                parts = line.strip().split()
                ok = False
                try:
                    if len(parts) == 3 and parts[0] == "tap" and all(p.isdigit() for p in parts[1:]):
                        r = run("shell", "input", "tap", parts[1], parts[2], timeout=5)
                        ok = r is not None and r.returncode == 0
                    elif len(parts) == 6 and parts[0] == "swipe" and all(p.isdigit() for p in parts[1:]):
                        r = run("shell", "input", "swipe", *parts[1:], timeout=8)
                        ok = r is not None and r.returncode == 0
                except Exception:
                    ok = False
                try:
                    wf.write("OK\n" if ok else "ERR\n")
                    wf.flush()
                except Exception:
                    break
                print(f"{time.strftime('%H:%M:%S')} {line.strip()} -> {'OK' if ok else 'ERR'}", flush=True)
        except Exception as e:
            print(f"bridge connection error: {e}", flush=True)
        finally:
            try:
                conn.close()
            except Exception:
                pass


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(0)
