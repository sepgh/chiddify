#!/usr/bin/env python3
"""Run the interface in a pseudo-terminal: start time, memory, idle CPU, and the terminal after each way to end.

Usage: terminal.py PROGRAM
The program gets an empty home and a systemd unit name of its own, so it sees no other chiddify.
"""
import concurrent.futures
import fcntl
import os
import pty
import re
import select
import signal
import struct
import subprocess
import sys
import tempfile
import termios
import time

PROGRAM = os.path.abspath(sys.argv[1])
ON, OFF = b"\x1b[?1049h", b"\x1b[?1049l"
# Alternate screen, hidden cursor, bracketed paste and mouse must all be undone.
UNDO = [OFF, b"\x1b[?25h", b"\x1b[?2004l", b"\x1b[?1000l", b"\x1b[?1002l", b"\x1b[?1006l"]


class Session:
    def __init__(self, home, columns=80, rows=24, **more):
        self.master, slave = pty.openpty()
        self.size(columns, rows)
        self.before = termios.tcgetattr(slave)
        env = {"HOME": home, "TERM": "xterm-256color", "LANG": "C.UTF-8", "PATH": os.environ["PATH"],
               "CHIDDIFY_UNIT": "chiddify-test-terminal", **more}
        for name in ("XDG_RUNTIME_DIR", "DBUS_SESSION_BUS_ADDRESS"):
            if name in os.environ:
                env[name] = os.environ[name]
        self.started = time.monotonic()
        self.process = subprocess.Popen([PROGRAM], stdin=slave, stdout=slave, stderr=slave, env=env,
                                        start_new_session=True, preexec_fn=lambda: fcntl.ioctl(0, termios.TIOCSCTTY, 0))
        self.slave = slave
        self.output = b""

    def size(self, columns, rows):
        fcntl.ioctl(self.master, termios.TIOCSWINSZ, struct.pack("HHHH", rows, columns, 0, 0))

    def read(self, until=None, seconds=5.0):
        """Reads until the text appears after what was read before. Returns whether it did."""
        start, end = len(self.output), time.monotonic() + seconds
        while time.monotonic() < end:
            if select.select([self.master], [], [], 0.05)[0]:
                self.output += os.read(self.master, 65536)
                if until is not None and until in self.output[start:]:
                    return True
        return until is None

    def screen(self, columns, rows):
        """The text after a resize, which draws everything again. Blank cells are skipped with cursor moves."""
        self.read(seconds=0.3)
        start = len(self.output)
        self.size(columns, rows)
        self.read(seconds=0.7)
        text = self.output[start:].decode(errors="replace")
        return re.sub(r"\x1b\[[0-9;?]*[a-zA-Z]", "", re.sub(r"\x1b\[\d+;\d+H", " ", text))

    def write(self, data):
        os.write(self.master, data)

    def memory(self):
        with open(f"/proc/{self.process.pid}/status") as status:
            return next(int(line.split()[1]) for line in status if line.startswith("VmRSS")) / 1024

    def cpu(self):
        with open(f"/proc/{self.process.pid}/stat") as stat:
            fields = stat.read().rsplit(")", 1)[1].split()
        return (int(fields[11]) + int(fields[12])) / os.sysconf("SC_CLK_TCK")

    def close(self):
        if self.process.poll() is None:
            self.process.kill()
        self.process.wait()
        os.close(self.master)
        os.close(self.slave)


def ending(name, end):
    with tempfile.TemporaryDirectory() as home:
        session = Session(home)
        try:
            assert session.read(b"Welcome"), f"{name}: no first screen: {session.output[-500:]!r}"
            session.read(seconds=0.3)
            end(session)
            session.read(seconds=1.5)
            code = session.process.wait(5)
            assert b"WARNING" not in session.output, f"{name}: {session.output[:300]!r}"
            tail = session.output[session.output.rindex(ON):]
            missing = [code_ for code_ in UNDO if code_ not in tail]
            assert not missing, f"{name}: not undone: {missing}"
            assert termios.tcgetattr(session.slave) == session.before, f"{name}: the terminal's settings changed"
            return f"{name}: terminal restored, exit {code}"
        finally:
            session.close()


def budgets():
    with tempfile.TemporaryDirectory() as home:
        session = Session(home)
        try:
            assert session.read(b"Welcome"), "no first screen"
            first = (time.monotonic() - session.started) * 1000
            session.read(seconds=2)
            before = session.cpu()
            session.read(seconds=15)
            idle = (session.cpu() - before) / 15 * 100
            memory = session.memory()
            assert first < 1000, f"first screen after {first:.0f} ms"
            assert memory < 80, f"{memory:.0f} MB"
            assert idle < 2, f"idle CPU {idle:.1f} %"
            return f"first screen {first:.0f} ms, {memory:.0f} MB, idle CPU {idle:.1f} %"
        finally:
            session.close()


def keys():
    with tempfile.TemporaryDirectory() as home:
        session = Session(home)
        try:
            assert session.read(b"Welcome")
            assert "needs 60x15" in session.screen(50, 10), "no message in a small terminal"
            assert "Paste a link" in session.screen(120, 40), "not drawn again after a resize"
            session.write(b"\x1b[200~vless://pasted\x1b[201~")
            assert "vless://pasted" in session.screen(100, 30), "a pasted link is not shown"
            session.write(b"\x1b")
            session.read(seconds=0.5)
            session.write(b"3")
            assert "No profiles yet" in session.screen(101, 30), "Esc or 3 does not work"
            session.write(b"\x1b[<0;27;1M\x1b[<0;27;1m")
            assert "No servers yet" in session.screen(100, 30), "a click on a tab does not work"
            return "resize, paste, keys and mouse work"
        finally:
            session.close()


def editor():
    """The rules file opens in the user's editor, and the interface comes back with what it saved."""
    with tempfile.TemporaryDirectory() as home:
        script = os.path.join(home, "my editor")
        with open(script, "w") as file:
            file.write('#!/bin/sh\ntrap : INT\nstty -a | grep -q " icanon" || exit 1\necho EDITING\nread line || read line\necho "$line" >> "$1"\n')
        os.chmod(script, 0o755)
        session = Session(home, 100, 30, EDITOR=f"'{script}'")
        try:
            assert session.read(b"Welcome")
            session.write(b"4")
            session.read(seconds=0.3)
            session.write(b"e")
            assert session.read(b"EDITING"), "the editor did not get a normal terminal"
            assert OFF in session.output, "the editor runs inside the interface"
            session.write(b"\x03")
            session.read(seconds=0.5)
            assert session.process.poll() is None, "Ctrl-C in the editor ended chiddify"
            session.write(b"block ads.example\n")
            assert session.read(ON), "the interface did not come back"
            assert "ads.example" in session.screen(101, 30), "the new rule is not shown"
            session.write(b"7")
            assert "Proxy port" in session.screen(100, 30), "keys do not work after the editor"
            return "the editor gets the terminal and gives it back"
        finally:
            session.close()


def piped():
    with tempfile.TemporaryDirectory() as home:
        done = subprocess.run([PROGRAM], env={"HOME": home}, stdin=subprocess.DEVNULL, capture_output=True, timeout=10)
        assert done.returncode == 0 and b"\x1b" not in done.stdout and b"open the full-screen interface" in done.stdout, done
        return "without a terminal: help as plain text"


checks = [budgets, keys, editor, piped, lambda: ending("q", lambda s: s.write(b"q")),
          lambda: ending("Ctrl-C", lambda s: s.write(b"\x03"))]
for number in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
    checks.append(lambda number=number: ending(number.name, lambda s: s.process.send_signal(number)))
failed = False
with concurrent.futures.ThreadPoolExecutor(4) as pool:
    for future in [pool.submit(check) for check in checks]:
        try:
            print("ok  ", future.result())
        except Exception as problem:  # one failure must not hide the others
            failed = True
            print("FAIL", type(problem).__name__, problem)
sys.exit(failed)
