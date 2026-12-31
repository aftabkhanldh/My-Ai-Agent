#!/usr/bin/env python3
"""
ruak_bridge.py - single-file, stdlib-only bridge between RUAK AGENT (Android) and a GitHub Codespace.

  REST : /healthz  /api/info  /api/exec  /api/fs/*  /api/agents*  /api/term/*
  WS   : /ws/pty/{session}?mode=screen|raw&cols=48&rows=36
  Extra: optional Cloudflare Quick Tunnel supervision + encrypted "beacon" published to a
         custom git ref so the phone discovers the URL and token without any browser.

Terminal sessions live in tmux. They survive app backgrounding, network switches and bridge
restarts. They do NOT survive a Codespace stop (the whole VM stops).

Security model: whoever holds the bridge token has a shell in this Codespace. The fs path
checks protect against model mistakes; they are not a sandbox (exec is a full shell).

Requires: Python 3.9+, bash, tmux (for /api/term, /api/agents, /ws/pty). Optional: openssl
(pairing), cloudflared (tunnel), git.
"""
from __future__ import annotations

import argparse
import asyncio
import base64
import fcntl
import fnmatch
import hashlib
import hmac
import json
import os
import pty
import re
import secrets
import shutil
import signal
import stat
import struct
import subprocess
import sys
import tarfile
import tempfile
import termios
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from typing import Any, Dict, List, Optional, Tuple

VERSION = "2.0.0"
MAX_HEADER_BYTES = 32 * 1024
MAX_JSON_BODY = 4 * 1024 * 1024
MAX_UPLOAD_BYTES = 200 * 1024 * 1024
MAX_WS_MESSAGE = 512 * 1024
DEFAULT_OUTPUT_CHARS = 7000
HARD_OUTPUT_CHARS = 60000
MAX_EXEC_TIMEOUT = 900
MAX_CONCURRENT_EXEC = 4
MAX_ZIP_ENTRIES = 20000
MAX_EXTRACT_BYTES = 1024 * 1024 * 1024
SKIP_DIRS = {".git", "node_modules", ".godot", ".gradle", "build", "__pycache__", ".venv", "dist"}
SESSION_RE = re.compile(r"^[A-Za-z0-9_-]{1,40}$")
WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

# Keys the client may send. Anything else is rejected.
ALLOWED_KEYS = {
    "Enter", "Escape", "Tab", "BTab", "BSpace", "DC", "Space", "Up", "Down", "Left", "Right",
    "Home", "End", "PageUp", "PageDown",
} | {"C-" + c for c in "abcdefghijklmnopqrstuvwxyz"} | {"M-" + c for c in "abcdefghijklmnopqrstuvwxyz"}

# Agent registry. "resume" is appended when the client asks to continue the last conversation.
AGENTS: Dict[str, Dict[str, Any]] = {
    "claude": {"label": "Claude Code", "bin": "claude", "resume": ["--continue"],
               "install": "npm install -g @anthropic-ai/claude-code"},
    "codex": {"label": "Codex CLI", "bin": "codex", "resume": ["resume", "--last"],
              "install": "npm install -g @openai/codex"},
    "antigravity": {"label": "Antigravity CLI", "bin": "agy", "resume": ["--continue"],
                    "install": "curl -fsSL https://antigravity.google/cli/install.sh | bash"},
    "kilo": {"label": "Kilo Code CLI", "bin": "kilo", "resume": ["--continue"],
             "install": "npm install -g @kilocode/cli"},
    "opencode": {"label": "OpenCode", "bin": "opencode", "resume": ["--continue"],
                 "install": "npm install -g opencode-ai"},
    "aider": {"label": "Aider", "bin": "aider", "resume": ["--restore-chat-history"],
              "install": "pipx install aider-chat"},
    "shell": {"label": "Shell", "bin": "bash", "resume": [], "install": ""},
}


class ApiError(Exception):
    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status = status
        self.message = message


class Config:
    root: str = os.getcwd()
    home: str = os.path.expanduser("~/.ruak")
    token: str = ""


CFG = Config()
EXEC_SLOTS: Optional[asyncio.Semaphore] = None
AUTH_FAILURES: List[float] = []


# --------------------------------------------------------------------------------------------
# Generic helpers
# --------------------------------------------------------------------------------------------
def log(msg: str) -> None:
    print(f"[ruak {time.strftime('%H:%M:%S')}] {msg}", flush=True)


def cap_text(text: str, limit: int) -> Tuple[str, bool]:
    """Head + tail cap. Keeps the end of the output because errors usually live there."""
    if len(text) <= limit:
        return text, False
    head = int(limit * 0.4)
    tail = limit - head
    cut = len(text) - head - tail
    return f"{text[:head]}\n...[{cut} chars truncated by bridge]...\n{text[-tail:]}", True


def int_arg(body: dict, key: str, default: int, lo: int, hi: int) -> int:
    value = body.get(key, default)
    try:
        value = int(value)
    except (TypeError, ValueError):
        raise ApiError(400, f"'{key}' must be an integer")
    return max(lo, min(hi, value))


def str_arg(body: dict, key: str, required: bool = True, default: str = "") -> str:
    value = body.get(key)
    if value is None:
        if required:
            raise ApiError(400, f"missing '{key}'")
        return default
    if not isinstance(value, str):
        raise ApiError(400, f"'{key}' must be a string")
    return value


def safe_path(path: str, must_exist: bool = False) -> str:
    """Resolve a path inside CFG.root; symlinks that escape the root are rejected."""
    if "\x00" in path:
        raise ApiError(400, "invalid path")
    candidate = path if os.path.isabs(path) else os.path.join(CFG.root, path or ".")
    real = os.path.realpath(candidate)
    root = os.path.realpath(CFG.root)
    if real != root and not real.startswith(root.rstrip("/") + "/"):
        raise ApiError(403, f"path escapes workspace root: {path}")
    if must_exist and not os.path.exists(real):
        raise ApiError(404, f"not found: {path}")
    return real


def rel(path: str) -> str:
    return os.path.relpath(path, os.path.realpath(CFG.root))


def atomic_write(path: str, data: bytes) -> None:
    directory = os.path.dirname(path) or "."
    os.makedirs(directory, exist_ok=True)
    mode = stat.S_IMODE(os.stat(path).st_mode) if os.path.exists(path) else 0o644
    fd, tmp = tempfile.mkstemp(prefix=".ruak-", dir=directory)
    try:
        with os.fdopen(fd, "wb") as handle:
            handle.write(data)
        os.chmod(tmp, mode)
        os.replace(tmp, path)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def read_text_file(path: str, max_bytes: int = 8 * 1024 * 1024) -> Tuple[str, bytes]:
    if not os.path.isfile(path):
        raise ApiError(404, f"not a file: {rel(path)}")
    if os.path.getsize(path) > max_bytes:
        raise ApiError(413, "file too large for text operation; use exec (head/sed)")
    with open(path, "rb") as handle:
        raw = handle.read()
    if b"\x00" in raw[:8000]:
        raise ApiError(415, "binary file")
    try:
        return raw.decode("utf-8"), raw
    except UnicodeDecodeError:
        raise ApiError(415, "file is not valid UTF-8")


# --------------------------------------------------------------------------------------------
# exec
# --------------------------------------------------------------------------------------------
class BoundedCapture:
    """Keeps only the first and last N bytes of a stream so a chatty build cannot eat RAM."""

    def __init__(self, limit: int):
        self.limit = limit
        self.head = bytearray()
        self.tail = bytearray()
        self.total = 0

    def feed(self, chunk: bytes) -> None:
        self.total += len(chunk)
        room = self.limit - len(self.head)
        if room > 0:
            self.head += chunk[:room]
            chunk = chunk[room:]
        if chunk:
            self.tail += chunk
            if len(self.tail) > self.limit:
                del self.tail[: len(self.tail) - self.limit]

    def render(self, chars: int) -> Tuple[str, bool]:
        dropped = self.total - len(self.head) - len(self.tail)
        head = self.head.decode("utf-8", "replace")
        tail = self.tail.decode("utf-8", "replace")
        text = head + (f"\n...[{dropped} bytes dropped]...\n" if dropped > 0 else "") + tail
        capped, truncated = cap_text(text, chars)
        return capped, truncated or dropped > 0


async def run_exec(cmd: str, cwd: str, timeout_s: int, max_chars: int,
                   env_extra: Optional[dict] = None, stdin: Optional[str] = None) -> dict:
    env = dict(os.environ)
    env.update({"GIT_TERMINAL_PROMPT": "0", "PAGER": "cat", "GIT_PAGER": "cat",
                "DEBIAN_FRONTEND": "noninteractive", "TERM": "dumb"})
    env.pop("RUAK_BRIDGE_TOKEN", None)
    for key, value in (env_extra or {}).items():
        if re.match(r"^[A-Za-z_][A-Za-z0-9_]*$", str(key)):
            env[str(key)] = str(value)

    started = time.monotonic()
    assert EXEC_SLOTS is not None
    async with EXEC_SLOTS:
        proc = await asyncio.create_subprocess_exec(
            "bash", "-c", cmd, cwd=cwd, env=env, start_new_session=True,
            stdin=asyncio.subprocess.PIPE if stdin is not None else asyncio.subprocess.DEVNULL,
            stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
        out, err = BoundedCapture(max_chars), BoundedCapture(max_chars)

        async def pump(stream: asyncio.StreamReader, sink: BoundedCapture) -> None:
            while True:
                chunk = await stream.read(16384)
                if not chunk:
                    return
                sink.feed(chunk)

        async def feed_stdin() -> None:
            if stdin is not None and proc.stdin:
                try:
                    proc.stdin.write(stdin.encode())
                    await proc.stdin.drain()
                except (BrokenPipeError, ConnectionResetError):
                    pass
                proc.stdin.close()

        pumps = [asyncio.ensure_future(pump(proc.stdout, out)),
                 asyncio.ensure_future(pump(proc.stderr, err)),
                 asyncio.ensure_future(feed_stdin())]

        def kill_group(sig: int) -> None:
            try:
                os.killpg(proc.pid, sig)
            except ProcessLookupError:
                pass

        timed_out = False
        try:
            await asyncio.wait_for(proc.wait(), timeout_s)
        except asyncio.TimeoutError:
            timed_out = True
            kill_group(signal.SIGTERM)
            try:
                await asyncio.wait_for(proc.wait(), 3)
            except asyncio.TimeoutError:
                kill_group(signal.SIGKILL)
                await proc.wait()
        except asyncio.CancelledError:
            kill_group(signal.SIGKILL)
            raise
        # A background child may keep the pipes open; never wait on it forever.
        _, pending = await asyncio.wait(pumps, timeout=2)
        for task in pending:
            task.cancel()

    stdout, t1 = out.render(max_chars)
    stderr, t2 = err.render(max_chars)
    return {"exit_code": proc.returncode, "stdout": stdout, "stderr": stderr, "timed_out": timed_out,
            "truncated": t1 or t2, "duration_ms": int((time.monotonic() - started) * 1000)}


async def api_exec(body: dict) -> dict:
    cmd = str_arg(body, "cmd")
    if not cmd.strip():
        raise ApiError(400, "empty cmd")
    cwd = safe_path(str_arg(body, "cwd", False, "."), must_exist=True)
    timeout_s = int_arg(body, "timeout_s", 120, 1, MAX_EXEC_TIMEOUT)
    max_chars = int_arg(body, "max_output_chars", DEFAULT_OUTPUT_CHARS, 500, HARD_OUTPUT_CHARS)
    env = body.get("env")
    if env is not None and not isinstance(env, dict):
        raise ApiError(400, "'env' must be an object")
    stdin = body.get("stdin")
    if stdin is not None and not isinstance(stdin, str):
        raise ApiError(400, "'stdin' must be a string")
    return await run_exec(cmd, cwd, timeout_s, max_chars, env, stdin)


# --------------------------------------------------------------------------------------------
# fs
# --------------------------------------------------------------------------------------------
def fs_tree(body: dict) -> dict:
    base = safe_path(str_arg(body, "path", False, "."), must_exist=True)
    depth = int_arg(body, "max_depth", 6, 1, 20)
    limit = int_arg(body, "max_entries", 800, 1, 5000)
    entries: List[str] = []
    truncated = False
    for current, dirs, files in os.walk(base):
        level = 0 if current == base else os.path.relpath(current, base).count(os.sep) + 1
        dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
        for name in dirs:
            entries.append(rel(os.path.join(current, name)) + "/")
        for name in sorted(files):
            full = os.path.join(current, name)
            try:
                size = os.lstat(full).st_size
            except OSError:
                continue
            entries.append(f"{rel(full)} ({size}b)")
        if level >= depth - 1:
            dirs[:] = []
        if len(entries) >= limit:
            truncated = True
            break
    return {"root": rel(base), "entries": entries[:limit], "truncated": truncated or len(entries) > limit,
            "skipped_dirs": sorted(SKIP_DIRS)}


def fs_read_range(body: dict) -> dict:
    path = safe_path(str_arg(body, "path"), must_exist=True)
    text, raw = read_text_file(path)
    lines = text.splitlines()
    start = int_arg(body, "start_line", 1, 1, 10_000_000)
    end = int_arg(body, "end_line", start + 199, start, 10_000_000)
    end = min(end, start + 799, len(lines))
    numbered = "\n".join(f"{i}|{lines[i - 1]}" for i in range(start, end + 1))
    content, truncated = cap_text(numbered, int_arg(body, "max_chars", 8000, 500, HARD_OUTPUT_CHARS))
    return {"path": rel(path), "start_line": start, "end_line": end, "total_lines": len(lines),
            "sha256": sha256_bytes(raw), "content": content, "truncated": truncated}


def apply_edits(text: str, edits: list) -> Tuple[str, int]:
    """All-or-nothing search/replace. Each old_text must be unique unless replace_all."""
    applied = 0
    crlf = "\r\n" in text
    if crlf:
        text = text.replace("\r\n", "\n")
    for index, edit in enumerate(edits):
        if not isinstance(edit, dict):
            raise ApiError(400, f"edit #{index + 1} must be an object")
        old = edit.get("old_text")
        new = edit.get("new_text")
        if not isinstance(old, str) or not isinstance(new, str) or old == "":
            raise ApiError(400, f"edit #{index + 1} needs non-empty old_text and string new_text")
        old, new = old.replace("\r\n", "\n"), new.replace("\r\n", "\n")
        count = text.count(old)
        if count == 0:
            raise ApiError(409, f"edit #{index + 1}: old_text not found. Re-read the target lines.")
        if count > 1 and not edit.get("replace_all"):
            raise ApiError(409, f"edit #{index + 1}: old_text matches {count} places; add context or set replace_all")
        text = text.replace(old, new) if edit.get("replace_all") else text.replace(old, new, 1)
        applied += count if edit.get("replace_all") else 1
    return (text.replace("\n", "\r\n") if crlf else text), applied


async def fs_patch(body: dict) -> dict:
    diff = body.get("unified_diff")
    if diff:
        if not isinstance(diff, str):
            raise ApiError(400, "'unified_diff' must be a string")
        for target in re.findall(r"^(?:\+\+\+|---) (?:[ab]/)?([^\t\n]+)", diff, re.M):
            if target != "/dev/null":
                safe_path(target)
        payload = diff if diff.endswith("\n") else diff + "\n"
        result = await run_exec("git apply --recount --whitespace=nowarn -", CFG.root, 60, 4000, stdin=payload)
        if result["exit_code"] != 0:
            raise ApiError(409, "git apply failed: " + result["stderr"][:1000])
        return {"applied": True, "mode": "unified_diff"}

    path = safe_path(str_arg(body, "path"), must_exist=True)
    edits = body.get("edits")
    if not isinstance(edits, list) or not edits:
        raise ApiError(400, "provide 'edits' (array) or 'unified_diff'")
    text, raw = read_text_file(path)
    expected = body.get("expected_sha256")
    if expected and expected != sha256_bytes(raw):
        raise ApiError(409, "file changed since you read it (sha mismatch)")
    updated, count = apply_edits(text, edits)
    data = updated.encode("utf-8")
    atomic_write(path, data)
    return {"applied": True, "path": rel(path), "replacements": count, "sha256": sha256_bytes(data)}


def fs_write(body: dict) -> dict:
    path = safe_path(str_arg(body, "path"))
    content = str_arg(body, "content")
    if body.get("encoding") == "base64":
        try:
            data = base64.b64decode(content, validate=True)
        except ValueError:
            raise ApiError(400, "invalid base64")
    else:
        data = content.encode("utf-8")
    if os.path.isdir(path):
        raise ApiError(409, "path is a directory")
    existed = os.path.exists(path)
    if existed and body.get("create_only"):
        raise ApiError(409, "file already exists")
    atomic_write(path, data)
    return {"path": rel(path), "bytes": len(data), "created": not existed, "sha256": sha256_bytes(data)}


def fs_grep(body: dict) -> dict:
    pattern = str_arg(body, "pattern")
    flags = re.IGNORECASE if body.get("ignore_case") else 0
    try:
        regex = re.compile(re.escape(pattern) if body.get("fixed_string") else pattern, flags)
    except re.error as exc:
        raise ApiError(400, f"bad regex: {exc}")
    base = safe_path(str_arg(body, "path", False, "."), must_exist=True)
    glob = str_arg(body, "glob", False, "")
    limit = int_arg(body, "max_results", 60, 1, 500)
    matches: List[str] = []
    deadline = time.monotonic() + 20

    def scan(file_path: str) -> None:
        try:
            if os.path.islink(file_path) or os.path.getsize(file_path) > 2 * 1024 * 1024:
                return
            with open(file_path, "rb") as handle:
                raw = handle.read()
        except OSError:
            return
        if b"\x00" in raw[:4000]:
            return
        for number, line in enumerate(raw.decode("utf-8", "replace").splitlines(), 1):
            if regex.search(line[:2000]):
                matches.append(f"{rel(file_path)}:{number}: {line.strip()[:200]}")
                if len(matches) >= limit:
                    return

    if os.path.isfile(base):
        scan(base)
    else:
        for current, dirs, files in os.walk(base):
            dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
            for name in sorted(files):
                if glob and not (fnmatch.fnmatch(name, glob) or fnmatch.fnmatch(rel(os.path.join(current, name)), glob)):
                    continue
                scan(os.path.join(current, name))
                if len(matches) >= limit or time.monotonic() > deadline:
                    break
            if len(matches) >= limit or time.monotonic() > deadline:
                break
    return {"matches": matches, "truncated": len(matches) >= limit or time.monotonic() > deadline}


def _archive_members(path: str) -> List[Tuple[str, int, int, bool]]:
    """(name, size, compressed, is_dir_or_special)"""
    members: List[Tuple[str, int, int, bool]] = []
    lower = path.lower()
    if lower.endswith(".zip"):
        with zipfile.ZipFile(path) as archive:
            for info in archive.infolist():
                is_link = stat.S_ISLNK(info.external_attr >> 16)
                members.append((info.filename, info.file_size, info.compress_size, info.is_dir() or is_link))
                if len(members) > MAX_ZIP_ENTRIES:
                    raise ApiError(413, "archive has too many entries")
    elif lower.endswith((".tar.gz", ".tgz", ".tar")):
        with tarfile.open(path) as archive:
            for info in archive:
                members.append((info.name, info.size, 0, not info.isfile()))
                if len(members) > MAX_ZIP_ENTRIES:
                    raise ApiError(413, "archive has too many entries")
    else:
        raise ApiError(415, "supported: .zip .tar .tar.gz .tgz")
    return members


def _unsafe_member(name: str) -> bool:
    normal = name.replace("\\", "/")
    return normal.startswith("/") or re.match(r"^[A-Za-z]:", normal) is not None or ".." in normal.split("/")


def zip_inspect(body: dict) -> dict:
    path = safe_path(str_arg(body, "path"), must_exist=True)
    try:
        members = _archive_members(path)
    except (zipfile.BadZipFile, tarfile.TarError) as exc:
        raise ApiError(415, f"corrupt archive: {exc}")
    limit = int_arg(body, "max_entries", 200, 1, 2000)
    return {"path": rel(path), "entry_count": len(members),
            "total_uncompressed_bytes": sum(m[1] for m in members),
            "unsafe_entries": [m[0] for m in members if _unsafe_member(m[0])][:20],
            "entries": [f"{m[0]} ({m[1]}b)" for m in members[:limit]], "truncated": len(members) > limit}


def zip_extract(body: dict) -> dict:
    path = safe_path(str_arg(body, "path"), must_exist=True)
    dest = safe_path(str_arg(body, "dest"))
    overwrite = bool(body.get("overwrite"))
    try:
        members = _archive_members(path)
        if sum(m[1] for m in members) > MAX_EXTRACT_BYTES:
            raise ApiError(413, "uncompressed size exceeds 1 GiB limit")
        written, skipped = 0, []

        def target_for(name: str) -> Optional[str]:
            if _unsafe_member(name):
                skipped.append(name + " (unsafe path)")
                return None
            target = safe_path(os.path.join(dest, name.replace("\\", "/")))
            if os.path.exists(target) and not overwrite:
                skipped.append(name + " (exists)")
                return None
            return target

        budget = [MAX_EXTRACT_BYTES]

        def copy(source, target: str) -> None:
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with open(target, "wb") as sink:
                while True:
                    chunk = source.read(65536)
                    if not chunk:
                        break
                    budget[0] -= len(chunk)  # trust actual bytes, not archive headers
                    if budget[0] < 0:
                        raise ApiError(413, "archive expands beyond limit")
                    sink.write(chunk)

        if path.lower().endswith(".zip"):
            with zipfile.ZipFile(path) as archive:
                for info in archive.infolist():
                    if info.is_dir() or stat.S_ISLNK(info.external_attr >> 16):
                        continue
                    target = target_for(info.filename)
                    if target:
                        with archive.open(info) as source:
                            copy(source, target)
                        written += 1
        else:
            with tarfile.open(path) as archive:
                for info in archive:
                    if not info.isfile():
                        continue
                    target = target_for(info.name)
                    if target:
                        source = archive.extractfile(info)
                        assert source is not None
                        copy(source, target)
                        written += 1
    except (zipfile.BadZipFile, tarfile.TarError, RuntimeError) as exc:
        raise ApiError(415, f"cannot extract: {exc}")
    return {"dest": rel(dest), "files_written": written, "skipped": skipped[:50], "skipped_count": len(skipped)}


# --------------------------------------------------------------------------------------------
# tmux terminal sessions
# --------------------------------------------------------------------------------------------
def tmux_base() -> List[str]:
    socket_name = os.environ.get("RUAK_TMUX_SOCKET", "ruak")
    return ["tmux", "-u", "-L", socket_name]


async def tmux(*args: str, stdin: Optional[bytes] = None, check: bool = True) -> Tuple[int, str]:
    if not shutil.which("tmux"):
        raise ApiError(503, "tmux is not installed; run setup_ruak_bridge.sh")
    env = dict(os.environ)
    env.setdefault("LANG", "C.UTF-8")
    env.pop("TMUX", None)
    env.pop("RUAK_BRIDGE_TOKEN", None)
    proc = await asyncio.create_subprocess_exec(
        *tmux_base(), *args, env=env,
        stdin=asyncio.subprocess.PIPE if stdin is not None else asyncio.subprocess.DEVNULL,
        stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
    out, err = await proc.communicate(stdin)
    if check and proc.returncode != 0:
        raise ApiError(409, "tmux: " + err.decode("utf-8", "replace").strip()[:300])
    return proc.returncode or 0, out.decode("utf-8", "replace")


def session_name(value: str) -> str:
    if not SESSION_RE.match(value):
        raise ApiError(400, "session must match [A-Za-z0-9_-]{1,40}")
    return value


async def has_session(name: str) -> bool:
    code, _ = await tmux("has-session", "-t", "=" + name, check=False)
    return code == 0


def pane(name: str) -> str:
    return f"={name}:"


async def list_sessions() -> List[dict]:
    code, out = await tmux("list-sessions", "-F",
                           "#{session_name}\t#{session_created}\t#{session_attached}\t#{pane_current_command}",
                           check=False)
    if code != 0:
        return []
    result = []
    for line in out.splitlines():
        parts = line.split("\t")
        if len(parts) == 4:
            result.append({"session": parts[0], "created": int(parts[1] or 0),
                           "attached": int(parts[2] or 0), "command": parts[3]})
    return result


async def ensure_session(name: str, command: Optional[str], cwd: str, cols: int, rows: int) -> bool:
    """Create the session if missing. Returns True if it was created."""
    if await has_session(name):
        return False
    args = ["new-session", "-d", "-s", name, "-x", str(cols), "-y", str(rows), "-c", cwd]
    if command:
        args.append(command)
    await tmux(*args)
    await tmux("set-option", "-t", "=" + name, "history-limit", "5000", check=False)
    await tmux("set-option", "-t", "=" + name, "status", "off", check=False)
    return True


def shell_quote(value: str) -> str:
    return "'" + value.replace("'", "'\"'\"'") + "'"


async def api_agents_list(_: dict) -> dict:
    running = {s["session"] for s in await list_sessions()} if shutil.which("tmux") else set()
    agents = []
    for key, spec in AGENTS.items():
        check = await run_exec(f"bash -lc 'export PATH=\"$HOME/.local/bin:$PATH\"; command -v {spec['bin']}'", CFG.root, 10, 500)
        agents.append({"agent": key, "label": spec["label"], "installed": check["exit_code"] == 0,
                       "install_cmd": spec["install"], "running": key in running,
                       "default_session": key, "supports_resume": bool(spec["resume"])})
    return {"agents": agents, "sessions": await list_sessions() if shutil.which("tmux") else []}


async def api_agents_launch(body: dict) -> dict:
    agent = str_arg(body, "agent")
    args = body.get("args") or []
    if not isinstance(args, list) or not all(isinstance(a, str) for a in args):
        raise ApiError(400, "'args' must be an array of strings")
    if agent == "custom":
        custom = str_arg(body, "command")
        if not custom.strip():
            raise ApiError(400, "empty command")
        binary, resume_args, command = "custom", [], custom
    elif agent in AGENTS:
        spec = AGENTS[agent]
        binary, resume_args = spec["bin"], spec["resume"] if body.get("resume") else []
        command = " ".join([binary] + [shell_quote(a) for a in resume_args + args])
    else:
        raise ApiError(404, "unknown agent; use one of " + ", ".join(list(AGENTS) + ["custom"]))

    name = session_name(str_arg(body, "session", False, agent))
    cwd = safe_path(str_arg(body, "cwd", False, "."), must_exist=True)
    cols = int_arg(body, "cols", 48, 20, 250)
    rows = int_arg(body, "rows", 36, 10, 100)

    if await has_session(name):
        return {"session": name, "created": False, "attached_existing": True}
    if binary not in ("custom", "bash"):
        check = await run_exec(f"bash -lc 'export PATH=\"$HOME/.local/bin:$PATH\"; command -v {binary}'", cwd, 10, 500)
        if check["exit_code"] != 0:
            raise ApiError(424, f"{agent} is not installed. Run: {AGENTS[agent]['install']}")
    # Login shell so npm/pipx PATH entries resolve; keep a shell open after the agent exits.
    inner = "exec bash -l" if agent == "shell" else f"{command}; printf '\\n[agent exited %s]\\n' $?; exec bash -l"
    await ensure_session(name, "bash -lc " + shell_quote(inner), cwd, cols, rows)
    return {"session": name, "created": True, "attached_existing": False}


async def term_send_text(name: str, text: str, enter: bool) -> None:
    if text:
        if "\n" in text or len(text) > 200:
            # Bracketed paste keeps multi-line prompts intact inside TUI agents.
            buffer = "ruak-" + secrets.token_hex(4)
            await tmux("load-buffer", "-b", buffer, "-", stdin=text.encode())
            await tmux("paste-buffer", "-p", "-d", "-b", buffer, "-t", pane(name))
        else:
            await tmux("send-keys", "-t", pane(name), "-l", "--", text)
    if enter:
        if text:
            await asyncio.sleep(0.15)  # several TUIs treat an instant Enter as part of the paste
        await tmux("send-keys", "-t", pane(name), "Enter")


async def term_send_key(name: str, key: str) -> None:
    if key not in ALLOWED_KEYS:
        raise ApiError(400, f"key not allowed: {key}")
    await tmux("send-keys", "-t", pane(name), key)


async def term_snapshot(name: str, history: int = 0) -> dict:
    """Server-rendered screen. tmux is the terminal emulator; the phone only paints SGR colours."""
    args = ["capture-pane", "-p", "-e", "-t", pane(name)]
    if history:
        args += ["-S", str(-history)]
    _, screen = await tmux(*args)
    _, meta = await tmux("display-message", "-p", "-t", pane(name),
                         "#{cursor_x} #{cursor_y} #{pane_width} #{pane_height} #{alternate_on}")
    values = (meta.split() + ["0"] * 5)[:5]
    lines = screen.rstrip("\n").split("\n")
    return {"type": "history" if history else "screen", "lines": lines,
            "cursor": {"x": int(values[0]), "y": int(values[1])},
            "cols": int(values[2]), "rows": int(values[3]), "alt": values[4] == "1"}


async def require_session(body: dict) -> str:
    name = session_name(str_arg(body, "session"))
    if not await has_session(name):
        raise ApiError(404, f"no such session: {name}")
    return name


async def api_term_send(body: dict) -> dict:
    name = await require_session(body)
    text = str_arg(body, "text", False, "")
    keys = body.get("keys") or []
    if not isinstance(keys, list):
        raise ApiError(400, "'keys' must be an array")
    await term_send_text(name, text, bool(body.get("enter")))
    for key in keys:
        await term_send_key(name, str(key))
    return {"sent": True}


async def api_term_capture(body: dict) -> dict:
    name = await require_session(body)
    snap = await term_snapshot(name, int_arg(body, "history", 0, 0, 5000))
    plain = re.sub(r"\x1b\[[0-9;?]*[A-Za-z]", "", "\n".join(snap["lines"]))
    text, truncated = cap_text(plain.rstrip(), int_arg(body, "max_chars", 6000, 500, HARD_OUTPUT_CHARS))
    return {"session": name, "text": text, "truncated": truncated}


async def api_term_kill(body: dict) -> dict:
    name = await require_session(body)
    await tmux("kill-session", "-t", "=" + name)
    return {"killed": name}


async def api_term_sessions(_: dict) -> dict:
    return {"sessions": await list_sessions()}


async def api_info(_: dict) -> dict:
    git = await run_exec("git rev-parse --abbrev-ref HEAD 2>/dev/null; git status --porcelain 2>/dev/null | head -100",
                         CFG.root, 15, 8000)
    lines = git["stdout"].splitlines()
    return {"version": VERSION, "root": CFG.root, "codespace": os.environ.get("CODESPACE_NAME"),
            "repository": os.environ.get("GITHUB_REPOSITORY"), "branch": lines[0] if lines else None,
            "changed_files": lines[1:], "tmux": bool(shutil.which("tmux")),
            "python": sys.version.split()[0]}


POST_ROUTES = {
    "/api/exec": api_exec,
    "/api/fs/tree": fs_tree,
    "/api/fs/read_range": fs_read_range,
    "/api/fs/patch": fs_patch,
    "/api/fs/write": fs_write,
    "/api/fs/grep": fs_grep,
    "/api/fs/zip_inspect": zip_inspect,
    "/api/fs/zip_extract": zip_extract,
    "/api/agents/launch": api_agents_launch,
    "/api/term/send": api_term_send,
    "/api/term/capture": api_term_capture,
    "/api/term/kill": api_term_kill,
}
GET_ROUTES = {"/api/info": api_info, "/api/agents": api_agents_list, "/api/term/sessions": api_term_sessions}


# --------------------------------------------------------------------------------------------
# WebSocket
# --------------------------------------------------------------------------------------------
class WebSocket:
    def __init__(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter):
        self.reader, self.writer = reader, writer
        self.lock = asyncio.Lock()
        self.closed = False

    async def _frame(self, opcode: int, payload: bytes) -> None:
        if self.closed:
            raise ConnectionError("closed")
        header = bytearray([0x80 | opcode])
        size = len(payload)
        if size < 126:
            header.append(size)
        elif size < 65536:
            header.append(126)
            header += struct.pack("!H", size)
        else:
            header.append(127)
            header += struct.pack("!Q", size)
        async with self.lock:
            self.writer.write(bytes(header) + payload)
            # A phone that stops reading must not grow server memory without bound.
            await asyncio.wait_for(self.writer.drain(), 20)

    async def send_json(self, value: dict) -> None:
        await self._frame(0x1, json.dumps(value, ensure_ascii=False).encode())

    async def send_bytes(self, value: bytes) -> None:
        await self._frame(0x2, value)

    async def close(self, code: int = 1000) -> None:
        if not self.closed:
            try:
                await self._frame(0x8, struct.pack("!H", code))
            except (ConnectionError, asyncio.TimeoutError):
                pass
            self.closed = True

    async def receive(self) -> Optional[Tuple[int, bytes]]:
        """Next data message as (opcode, payload); None when the peer closes."""
        message, kind = bytearray(), 0
        while True:
            b1, b2 = await self.reader.readexactly(2)
            fin, opcode, masked, size = b1 & 0x80, b1 & 0x0F, b2 & 0x80, b2 & 0x7F
            if size == 126:
                size = struct.unpack("!H", await self.reader.readexactly(2))[0]
            elif size == 127:
                size = struct.unpack("!Q", await self.reader.readexactly(8))[0]
            if not masked or size + len(message) > MAX_WS_MESSAGE:
                await self.close(1009 if masked else 1002)
                return None
            mask = await self.reader.readexactly(4)
            data = await self.reader.readexactly(size)
            if size:
                pad = (mask * (size // 4 + 1))[:size]
                data = (int.from_bytes(data, "big") ^ int.from_bytes(pad, "big")).to_bytes(size, "big")
            if opcode == 0x8:
                await self.close()
                return None
            if opcode == 0x9:
                await self._frame(0xA, data)
                continue
            if opcode == 0xA:
                continue
            if opcode:
                kind = opcode
            message += data
            if fin:
                return kind, bytes(message)


async def handle_client_message(ws: WebSocket, name: str, message: dict, state: dict) -> None:
    kind = message.get("type")
    if kind == "input":
        await term_send_text(name, str(message.get("data", "")), False)
    elif kind == "prompt":
        await term_send_text(name, str(message.get("text", "")), True)
    elif kind == "key":
        await term_send_key(name, str(message.get("key", "")))
    elif kind == "resize":
        cols, rows = int_arg(message, "cols", 48, 20, 250), int_arg(message, "rows", 36, 10, 100)
        if state.get("fd") is not None:
            fcntl.ioctl(state["fd"], termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))
        else:
            await tmux("resize-window", "-t", pane(name), "-x", str(cols), "-y", str(rows), check=False)
        state["dirty"] = True
    elif kind == "history":
        await ws.send_json(await term_snapshot(name, int_arg(message, "lines", 300, 1, 2000)))
        return
    elif kind == "refresh":
        state["dirty"] = True
    elif kind == "ping":
        await ws.send_json({"type": "pong", "t": message.get("t")})
        return
    else:
        await ws.send_json({"type": "error", "message": "unknown message type"})
        return
    state["wake"].set()


async def ws_reader(ws: WebSocket, name: str, state: dict) -> None:
    while True:
        frame = await ws.receive()
        if frame is None:
            return
        opcode, payload = frame
        if opcode == 0x2 and state.get("fd") is not None:
            os.write(state["fd"], payload)
            continue
        try:
            message = json.loads(payload)
            if not isinstance(message, dict):
                raise ValueError("not an object")
            await handle_client_message(ws, name, message, state)
        except (ValueError, ApiError) as exc:
            await ws.send_json({"type": "error", "message": str(exc)})


async def ws_screen(ws: WebSocket, name: str, state: dict) -> None:
    last, idle = None, 0
    while True:
        if not await has_session(name):
            await ws.send_json({"type": "exit", "session": name})
            return
        snap = await term_snapshot(name)
        key = (tuple(snap["lines"]), snap["cursor"]["x"], snap["cursor"]["y"], snap["cols"], snap["rows"])
        if key != last or state.pop("dirty", False):
            last, idle = key, 0
            await ws.send_json(snap)
        else:
            idle += 1
        # Adaptive polling: fast while output changes, slow when idle (saves phone battery).
        delay = 0.2 if idle < 10 else (0.6 if idle < 60 else 1.5)
        try:
            await asyncio.wait_for(state["wake"].wait(), delay)
            state["wake"].clear()
            idle = 0
            await asyncio.sleep(0.06)
        except asyncio.TimeoutError:
            pass


async def ws_raw(ws: WebSocket, name: str, state: dict, cols: int, rows: int) -> None:
    """True PTY stream (tmux attach) for clients that ship their own VT emulator."""
    pid, fd = pty.fork()
    if pid == 0:
        env = dict(os.environ, TERM="xterm-256color", LANG="C.UTF-8")
        env.pop("TMUX", None)
        env.pop("RUAK_BRIDGE_TOKEN", None)
        os.execvpe("tmux", tmux_base() + ["attach-session", "-t", "=" + name], env)
    loop = asyncio.get_running_loop()
    queue: asyncio.Queue = asyncio.Queue()
    fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))
    state["fd"] = fd

    def readable() -> None:
        try:
            data = os.read(fd, 8192)
        except OSError:
            data = b""
        queue.put_nowait(data)
        if not data:
            loop.remove_reader(fd)
        elif queue.qsize() >= 64:  # back-pressure: stop reading until the phone catches up
            loop.remove_reader(fd)
            state["paused"] = True

    loop.add_reader(fd, readable)
    try:
        while True:
            data = await queue.get()
            if not data:
                await ws.send_json({"type": "exit", "session": name})
                return
            await ws.send_bytes(data)
            if state.get("paused") and queue.qsize() < 16:
                state["paused"] = False
                loop.add_reader(fd, readable)
    finally:
        loop.remove_reader(fd)
        state["fd"] = None
        os.close(fd)
        try:
            os.kill(pid, signal.SIGHUP)  # detaches the client only; the session keeps running
        except ProcessLookupError:
            pass
        await loop.run_in_executor(None, os.waitpid, pid, 0)


async def serve_websocket(reader, writer, headers: dict, path: str, query: dict) -> None:
    key = headers.get("sec-websocket-key")
    if not key:
        raise ApiError(400, "not a websocket request")
    name = session_name(path[len("/ws/pty/"):])
    cols = int_arg(query, "cols", 48, 20, 250)
    rows = int_arg(query, "rows", 36, 10, 100)
    mode = query.get("mode", "screen")
    created = await ensure_session(name, "bash -l", CFG.root, cols, rows)
    accept = base64.b64encode(hashlib.sha1((key + WS_GUID).encode()).digest()).decode()
    writer.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                  f"Sec-WebSocket-Accept: {accept}\r\n\r\n").encode())
    await writer.drain()
    ws = WebSocket(reader, writer)
    state: dict = {"wake": asyncio.Event(), "fd": None}
    await ws.send_json({"type": "hello", "session": name, "created": created, "mode": mode, "version": VERSION})
    if mode == "screen":
        await tmux("resize-window", "-t", pane(name), "-x", str(cols), "-y", str(rows), check=False)
        output = asyncio.ensure_future(ws_screen(ws, name, state))
    else:
        output = asyncio.ensure_future(ws_raw(ws, name, state, cols, rows))
    incoming = asyncio.ensure_future(ws_reader(ws, name, state))
    done, pending = await asyncio.wait({output, incoming}, return_when=asyncio.FIRST_COMPLETED)
    for task in pending:
        task.cancel()
    await asyncio.gather(*pending, return_exceptions=True)
    await ws.close()
    for task in done:
        error = task.exception()
        if error and not isinstance(error, (ConnectionError, asyncio.IncompleteReadError, asyncio.TimeoutError)):
            log(f"ws {name}: {error!r}")


# --------------------------------------------------------------------------------------------
# HTTP
# --------------------------------------------------------------------------------------------
STATUS_TEXT = {200: "OK", 400: "Bad Request", 401: "Unauthorized", 403: "Forbidden", 404: "Not Found",
               405: "Method Not Allowed", 409: "Conflict", 411: "Length Required", 413: "Payload Too Large",
               415: "Unsupported Media Type", 424: "Failed Dependency", 429: "Too Many Requests",
               500: "Internal Server Error", 503: "Service Unavailable"}


async def respond(writer: asyncio.StreamWriter, status: int, value: dict) -> None:
    body = json.dumps(value, ensure_ascii=False).encode()
    writer.write((f"HTTP/1.1 {status} {STATUS_TEXT.get(status, 'Error')}\r\n"
                  "Content-Type: application/json; charset=utf-8\r\n"
                  f"Content-Length: {len(body)}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").encode())
    writer.write(body)
    await writer.drain()


def authorized(headers: dict) -> bool:
    auth = headers.get("authorization", "")
    supplied = auth[7:] if auth.lower().startswith("bearer ") else headers.get("x-ruak-token", "")
    return bool(supplied) and hmac.compare_digest(supplied.encode(), CFG.token.encode())


def check_auth(headers: dict) -> None:
    # A valid token is always accepted, so an attacker spamming bad tokens cannot lock the owner out.
    if authorized(headers):
        return
    now = time.monotonic()
    AUTH_FAILURES[:] = [t for t in AUTH_FAILURES if now - t < 60]
    AUTH_FAILURES.append(now)
    if len(AUTH_FAILURES) > 30:
        raise ApiError(429, "too many failed auth attempts")
    raise ApiError(401, "missing or wrong bridge token")


async def receive_upload(reader, writer, headers: dict, query: dict, length: int) -> None:
    """PUT /api/fs/upload?path=...  raw body streamed to disk (no base64, constant memory)."""
    path = safe_path(query.get("path", ""))
    if not query.get("path") or os.path.isdir(path):
        raise ApiError(400, "query 'path' must name a file")
    if os.path.exists(path) and query.get("overwrite") != "true":
        raise ApiError(409, "file exists; pass overwrite=true")
    if length > MAX_UPLOAD_BYTES:
        raise ApiError(413, "upload larger than 200 MB")
    if headers.get("expect", "").lower() == "100-continue":
        writer.write(b"HTTP/1.1 100 Continue\r\n\r\n")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix=".ruak-up-", dir=os.path.dirname(path))
    digest = hashlib.sha256()
    try:
        with os.fdopen(fd, "wb") as sink:
            remaining = length
            while remaining:
                chunk = await asyncio.wait_for(reader.read(min(65536, remaining)), 60)
                if not chunk:
                    raise ApiError(400, "upload interrupted")
                sink.write(chunk)
                digest.update(chunk)
                remaining -= len(chunk)
        os.chmod(tmp, 0o644)
        os.replace(tmp, path)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)
    await respond(writer, 200, {"path": rel(path), "bytes": length, "sha256": digest.hexdigest()})


async def handle(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
    try:
        try:
            raw = await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), 30)
        except (asyncio.TimeoutError, asyncio.IncompleteReadError, asyncio.LimitOverrunError):
            return
        request_line, *header_lines = raw.decode("latin-1").split("\r\n")
        try:
            method, target, _ = request_line.split(" ", 2)
        except ValueError:
            raise ApiError(400, "bad request line")
        headers = {}
        for line in header_lines:
            if ":" in line:
                key, value = line.split(":", 1)
                headers[key.strip().lower()] = value.strip()
        url = urllib.parse.urlsplit(target)
        path = url.path
        query = dict(urllib.parse.parse_qsl(url.query))

        if method == "GET" and path == "/healthz":
            await respond(writer, 200, {"ok": True, "service": "ruak-bridge", "version": VERSION})
            return
        check_auth(headers)

        if path.startswith("/ws/pty/"):
            await serve_websocket(reader, writer, headers, path, query)
            return
        if "chunked" in headers.get("transfer-encoding", "").lower():
            raise ApiError(411, "send Content-Length; chunked bodies are not supported")
        try:
            length = int(headers.get("content-length", "0"))
        except ValueError:
            raise ApiError(400, "bad Content-Length")
        if length < 0:
            raise ApiError(400, "bad Content-Length")

        if method == "PUT" and path == "/api/fs/upload":
            await receive_upload(reader, writer, headers, query, length)
            return
        if method == "GET" and path in GET_ROUTES:
            await respond(writer, 200, await GET_ROUTES[path](query))
            return
        if method == "POST" and path in POST_ROUTES:
            if length > MAX_JSON_BODY:
                raise ApiError(413, "JSON body too large; use PUT /api/fs/upload")
            if headers.get("expect", "").lower() == "100-continue":
                writer.write(b"HTTP/1.1 100 Continue\r\n\r\n")
            data = await asyncio.wait_for(reader.readexactly(length), 60) if length else b"{}"
            try:
                body = json.loads(data or b"{}")
            except ValueError:
                raise ApiError(400, "body is not valid JSON")
            if not isinstance(body, dict):
                raise ApiError(400, "body must be a JSON object")
            handler = POST_ROUTES[path]
            if asyncio.iscoroutinefunction(handler):
                result = await handler(body)
            else:
                result = await asyncio.get_running_loop().run_in_executor(None, handler, body)
            await respond(writer, 200, result)
            return
        raise ApiError(404, "no such route")
    except ApiError as exc:
        try:
            await respond(writer, exc.status, {"error": exc.message})
        except ConnectionError:
            pass
    except (ConnectionError, asyncio.IncompleteReadError):
        pass
    except Exception as exc:  # never let one request take the server down
        log(f"internal error: {exc!r}")
        try:
            await respond(writer, 500, {"error": f"internal: {type(exc).__name__}: {str(exc)[:200]}"})
        except ConnectionError:
            pass
    finally:
        writer.close()


# --------------------------------------------------------------------------------------------
# Token, tunnel and beacon
# --------------------------------------------------------------------------------------------
def load_token() -> str:
    env = os.environ.get("RUAK_BRIDGE_TOKEN", "").strip()
    if env:
        if len(env) < 24:
            sys.exit("RUAK_BRIDGE_TOKEN must be at least 24 characters")
        return env
    os.makedirs(CFG.home, mode=0o700, exist_ok=True)
    path = os.path.join(CFG.home, "token")
    if os.path.exists(path):
        with open(path) as handle:
            token = handle.read().strip()
        if len(token) >= 24:
            return token
    token = secrets.token_urlsafe(32)
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as handle:
        handle.write(token + "\n")
    return token


def github_api(method: str, url: str, token: str, payload: Optional[dict] = None) -> Tuple[int, dict]:
    request = urllib.request.Request(
        "https://api.github.com" + url, method=method,
        data=json.dumps(payload).encode() if payload is not None else None,
        headers={"Authorization": f"Bearer {token}", "Accept": "application/vnd.github+json",
                 "X-GitHub-Api-Version": "2022-11-28", "User-Agent": "ruak-bridge"})
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            return response.status, json.loads(response.read() or b"{}")
    except urllib.error.HTTPError as exc:
        return exc.code, {}


def rsa_encrypt(public_pem: str, plaintext: bytes) -> bytes:
    """RSA-OAEP(SHA-256, MGF1-SHA1): the combination Android Keystore can decrypt on API 23+."""
    with tempfile.NamedTemporaryFile("w", suffix=".pem") as key_file:
        key_file.write(public_pem)
        key_file.flush()
        result = subprocess.run(
            ["openssl", "pkeyutl", "-encrypt", "-pubin", "-inkey", key_file.name,
             "-pkeyopt", "rsa_padding_mode:oaep", "-pkeyopt", "rsa_oaep_md:sha256",
             "-pkeyopt", "rsa_mgf1_md:sha1"], input=plaintext, capture_output=True, timeout=20)
    if result.returncode != 0:
        raise RuntimeError(result.stderr.decode()[:200])
    return result.stdout


def publish_beacon(public_url: str) -> None:
    """Write {encrypted url+token} into refs/ruak/beacon/<codespace>. Only the phone can decrypt."""
    repo = os.environ.get("GITHUB_REPOSITORY")
    gh_token = os.environ.get("GITHUB_TOKEN")
    codespace = os.environ.get("CODESPACE_NAME", "local")
    if not repo or not gh_token:
        log("beacon skipped: GITHUB_REPOSITORY/GITHUB_TOKEN not set")
        return
    status, data = github_api("GET", f"/repos/{repo}/contents/.ruak/pairing.pub", gh_token)
    if status == 200:
        public_pem = base64.b64decode(data["content"]).decode()
    else:
        local = os.path.join(CFG.root, ".ruak", "pairing.pub")
        if not os.path.exists(local):
            log("beacon skipped: .ruak/pairing.pub not found (pair from the app first)")
            return
        with open(local) as handle:
            public_pem = handle.read()
    secret = json.dumps({"u": public_url, "t": CFG.token}, separators=(",", ":")).encode()
    if len(secret) > 190:
        log("beacon skipped: url+token exceeds RSA-2048 OAEP capacity")
        return
    message = json.dumps({"v": 1, "codespace": codespace, "ts": int(time.time()),
                          "enc": base64.b64encode(rsa_encrypt(public_pem, secret)).decode()})
    status, tree = github_api("POST", f"/repos/{repo}/git/trees", gh_token,
                              {"tree": [{"path": "beacon", "mode": "100644", "type": "blob", "content": "ruak\n"}]})
    if status != 201:
        log(f"beacon failed creating tree ({status})")
        return
    status, commit = github_api("POST", f"/repos/{repo}/git/commits", gh_token,
                                {"message": message, "tree": tree["sha"], "parents": []})
    if status != 201:
        log(f"beacon failed creating commit ({status})")
        return
    ref = f"ruak/beacon/{codespace}"
    status, _ = github_api("PATCH", f"/repos/{repo}/git/refs/{ref}", gh_token, {"sha": commit["sha"], "force": True})
    if status != 200:
        status, _ = github_api("POST", f"/repos/{repo}/git/refs", gh_token,
                               {"ref": "refs/" + ref, "sha": commit["sha"]})
    log("beacon published" if status in (200, 201) else f"beacon failed updating ref ({status})")


async def supervise_tunnel(port: int) -> None:
    binary = shutil.which("cloudflared") or os.path.join(CFG.home, "bin", "cloudflared")
    if not os.path.exists(binary):
        log("cloudflared not found; tunnel disabled")
        return
    backoff = 2
    loop = asyncio.get_running_loop()
    while True:
        env = dict(os.environ)
        env.pop("RUAK_BRIDGE_TOKEN", None)
        proc = await asyncio.create_subprocess_exec(
            binary, "tunnel", "--no-autoupdate", "--url", f"http://127.0.0.1:{port}", env=env,
            stdout=asyncio.subprocess.DEVNULL, stderr=asyncio.subprocess.PIPE)
        started = time.monotonic()
        try:
            assert proc.stderr is not None
            while True:
                line = (await proc.stderr.readline()).decode("utf-8", "replace")
                if not line:
                    break
                found = re.search(r"https://(?!api\.)[a-z0-9-]+\.trycloudflare\.com", line)
                if found:
                    url = found.group(0)
                    log(f"tunnel: {url}")
                    with open(os.path.join(CFG.home, "url"), "w") as handle:
                        handle.write(url + "\n")
                    try:
                        await loop.run_in_executor(None, publish_beacon, url)
                    except Exception as exc:
                        log(f"beacon error: {exc}")
        except asyncio.CancelledError:
            proc.terminate()
            raise
        await proc.wait()
        backoff = 2 if time.monotonic() - started > 120 else min(backoff * 2, 120)
        log(f"tunnel exited; retry in {backoff}s")
        await asyncio.sleep(backoff)


def default_root() -> str:
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    candidate = os.path.join("/workspaces", repo.split("/")[-1]) if repo else ""
    return candidate if candidate and os.path.isdir(candidate) else os.getcwd()


async def serve(args: argparse.Namespace) -> None:
    global EXEC_SLOTS
    EXEC_SLOTS = asyncio.Semaphore(MAX_CONCURRENT_EXEC)
    server = await asyncio.start_server(handle, args.host, args.port, limit=MAX_HEADER_BYTES)
    log(f"ruak-bridge {VERSION} listening on {args.host}:{args.port} root={CFG.root}")
    tunnel = asyncio.ensure_future(supervise_tunnel(args.port)) if args.tunnel == "cloudflared" else None
    stop = asyncio.Event()
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGINT, signal.SIGTERM):
        loop.add_signal_handler(sig, stop.set)
    await stop.wait()
    server.close()
    if tunnel:
        tunnel.cancel()
        await asyncio.gather(tunnel, return_exceptions=True)


def main() -> None:
    parser = argparse.ArgumentParser(description="RUAK AGENT Codespace bridge")
    parser.add_argument("--host", default=os.environ.get("RUAK_HOST", "127.0.0.1"))
    parser.add_argument("--port", type=int, default=int(os.environ.get("RUAK_PORT", "8787")))
    parser.add_argument("--root", default=os.environ.get("RUAK_ROOT") or default_root())
    parser.add_argument("--home", default=os.environ.get("RUAK_HOME") or os.path.expanduser("~/.ruak"))
    parser.add_argument("--tunnel", choices=["none", "cloudflared"], default=os.environ.get("RUAK_TUNNEL", "none"))
    parser.add_argument("--print-token", action="store_true", help="print the bridge token and exit")
    args = parser.parse_args()
    CFG.root = os.path.realpath(args.root)
    CFG.home = os.path.abspath(args.home)
    os.makedirs(CFG.home, mode=0o700, exist_ok=True)
    CFG.token = load_token()
    if args.print_token:
        print(CFG.token)
        return
    asyncio.run(serve(args))


if __name__ == "__main__":
    main()
