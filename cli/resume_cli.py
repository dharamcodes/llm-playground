#!/usr/bin/env python3
"""Non-blocking, native-terminal CLI for llm-playground powered by Bruno CLI."""

from __future__ import annotations

import argparse
import itertools
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import textwrap
import threading
import time
import urllib.request
from pathlib import Path
from typing import Any, Callable

_THIS_DIR = str(Path(__file__).resolve().parent)
if _THIS_DIR not in sys.path:
    sys.path.insert(0, _THIS_DIR)

from jd_extractor import (  # noqa: E402
    DEFAULT_MAX_JD_CHARS,
    ExtractedJobDescription,
    JdExtractionError,
    extract_jd_from_url,
    is_http_url,
)

USER_ID_RE = re.compile(r"^[A-Za-z0-9._@-]{1,64}$")
ANSI_RE = re.compile(r"\x1b\[[0-9;]*m")

CLI_DIR = Path(__file__).resolve().parent
REPO_ROOT = CLI_DIR.parent
DEFAULT_BRUNO_DIR = REPO_ROOT / "bruno"
DEFAULT_CONFIG_PATH = CLI_DIR / ".resume-cli-config.json"
DEFAULT_BRUNO_TIMEOUT_SEC = 25


class Theme:
    """High-visibility bright ANSI color palette readable on both dark and light terminals."""

    RESET = "\x1b[0m"
    BOLD = "\x1b[1m"
    DIM = "\x1b[2m"
    ITALIC = "\x1b[3m"

    # High-contrast vivid colors
    BRAND = "\x1b[96m"       # Bright Cyan
    ACCENT = "\x1b[94m"      # Bright Blue
    LAVENDER = "\x1b[95m"    # Bright Magenta
    EMERALD = "\x1b[92m"     # Bright Green
    AMBER = "\x1b[93m"       # Bright Yellow
    CORAL = "\x1b[91m"       # Bright Red
    MUTED = "\x1b[37m"       # Readable Soft Gray (never invisible on dark themes)
    BORDER = "\x1b[90m"      # Crisp Slate Border
    WHITE = "\x1b[97m"       # Bright White
    HEADER_BG = "\x1b[44m"   # Deep Blue Header Accent

    RED = CORAL
    GREEN = EMERALD
    YELLOW = AMBER
    BLUE = ACCENT
    MAGENTA = LAVENDER
    CYAN = BRAND

    def __init__(self, enabled: bool = True) -> None:
        self.enabled = enabled and not os.environ.get("NO_COLOR")

    def paint(self, text: str, *codes: str) -> str:
        if not self.enabled or not codes:
            return text
        return "".join(codes) + text + self.RESET

    def state_badge(self, state: str | None) -> str:
        val = (state or "UNKNOWN").upper()
        styles = {
            "PENDING": ("● PENDING", (self.BOLD, self.AMBER)),
            "ANALYSING": ("◐ ANALYSING", (self.BOLD, self.BRAND)),
            "SUCCESS": ("✔ SUCCESS", (self.BOLD, self.EMERALD)),
            "ERRORED": ("✖ ERRORED", (self.BOLD, self.CORAL)),
        }
        label, codes = styles.get(val, (val, (self.BOLD, self.WHITE)))
        return self.paint(label, *codes)

    def step_badge(self, status: str | None) -> str:
        val = (status or "PENDING").upper()
        styles = {
            "PENDING": ("○ PENDING", (self.MUTED,)),
            "IN_PROGRESS": ("▶ IN_PROGRESS", (self.BOLD, self.AMBER)),
            "COMPLETED": ("✔ COMPLETED", (self.BOLD, self.EMERALD)),
            "FAILED": ("✖ FAILED", (self.BOLD, self.CORAL)),
        }
        label, codes = styles.get(val, (val, (self.WHITE,)))
        return self.paint(label, *codes)

    def score_color(self, score: int, inverted: bool = False) -> tuple[str, ...]:
        if inverted:
            if score <= 25:
                return (self.BOLD, self.EMERALD)
            if score <= 45:
                return (self.BOLD, self.AMBER)
            return (self.BOLD, self.CORAL)
        if score >= 80:
            return (self.BOLD, self.EMERALD)
        if score >= 65:
            return (self.BOLD, self.BRAND)
        if score >= 50:
            return (self.BOLD, self.AMBER)
        return (self.BOLD, self.CORAL)

    def score_badge(self, score: int | None, inverted: bool = False) -> str:
        if score is None:
            return self.paint("—", self.MUTED)
        label = f"{score}%" if inverted else f"{score}/100"
        return self.paint(label, *self.score_color(score, inverted=inverted))

    def score_bar(self, score: int | None, width: int = 10, inverted: bool = False) -> str:
        if score is None:
            return self.paint("—", self.MUTED)
        clamped = max(0, min(100, int(score)))
        filled = round((clamped / 100.0) * width)
        codes = self.score_color(clamped, inverted=inverted)
        bar = self.paint("█" * filled, *codes) + self.paint("░" * (width - filled), self.BORDER)
        return f"{bar} {self.score_badge(clamped, inverted=inverted)}"

    def verdict_badge(self, verdict: str | None) -> str:
        if not verdict:
            return self.paint("—", self.MUTED)
        styles = {
            "STRONG_HIRE_SIGNAL": ("★ STRONG HIRE", (self.BOLD, self.EMERALD)),
            "SHORTLIST": ("◆ SHORTLIST", (self.BOLD, self.BRAND)),
            "NEEDS_REVISION": ("▲ NEEDS REVISION", (self.BOLD, self.AMBER)),
            "REJECT_LIKELY": ("✖ REJECT LIKELY", (self.BOLD, self.CORAL)),
        }
        label, codes = styles.get(verdict, (verdict, (self.WHITE,)))
        return self.paint(label, *codes)

    def priority_badge(self, priority: str | None) -> str:
        val = (priority or "P2_MEDIUM").upper()
        styles = {
            "P0_CRITICAL": ("P0 CRITICAL", (self.BOLD, self.CORAL)),
            "P1_HIGH": ("P1 HIGH", (self.BOLD, self.AMBER)),
            "P2_MEDIUM": ("P2 MEDIUM", (self.BOLD, self.BRAND)),
        }
        label, codes = styles.get(val, (val, (self.WHITE,)))
        return self.paint(label, *codes)


Colors = Theme


def terminal_width() -> int:
    return max(84, min(126, shutil.get_terminal_size((110, 30)).columns))


def visible_len(text: str) -> int:
    return len(ANSI_RE.sub("", text))


def pad_cell(text: str, width: int) -> str:
    return text + (" " * max(0, width - visible_len(text)))


def clean_inline(text: str | None) -> str:
    if not text:
        return "—"
    return " ".join(str(text).split())


def truncate(text: str | None, max_len: int) -> str:
    clean = clean_inline(text)
    if clean == "—" or len(clean) <= max_len:
        return clean
    return clean[: max_len - 1] + "…"


def wrap_ansi_line(line: str, width: int) -> list[str]:
    """Wraps a single line (potentially containing ANSI escapes) cleanly without breaking borders."""
    if visible_len(line) <= width:
        return [line]

    # Separate leading ANSI sequence (e.g. a colored prefix like "+ After: ") from plain text if simple
    if not ANSI_RE.search(line):
        return textwrap.wrap(line, width=width, break_long_words=True, break_on_hyphens=False) or [
            ""
        ]

    # Tokenize into ANSI codes and visible words while tracking active ANSI codes
    tokens = re.findall(r"\x1b\[[0-9;]*m|\S+|\s+", line)
    wrapped: list[str] = []
    cur = ""
    cur_len = 0
    active_style = ""

    for tok in tokens:
        if ANSI_RE.fullmatch(tok):
            cur += tok
            active_style = "" if tok == Theme.RESET else (active_style + tok)
            continue

        tok_len = len(tok)
        if tok.isspace():
            if cur_len > 0 and cur_len + 1 <= width:
                cur += " "
                cur_len += 1
            continue

        # Handle single word longer than width
        if tok_len > width:
            if cur_len > 0:
                wrapped.append(cur + (Theme.RESET if active_style else ""))
                cur = active_style
                cur_len = 0
            for start in range(0, tok_len, width):
                chunk = tok[start : start + width]
                if len(chunk) == width and start + width < tok_len:
                    wrapped.append(active_style + chunk + (Theme.RESET if active_style else ""))
                else:
                    cur = active_style + chunk
                    cur_len = len(chunk)
            continue

        if cur_len + tok_len > width and cur_len > 0:
            wrapped.append(cur.rstrip() + (Theme.RESET if active_style else ""))
            cur = active_style + tok
            cur_len = tok_len
        else:
            cur += tok
            cur_len += tok_len

    if cur_len > 0 or not wrapped:
        wrapped.append(cur.rstrip() + (Theme.RESET if active_style and not cur.endswith(Theme.RESET) else ""))
    return wrapped


def wrap_cell(text: str, width: int | None) -> list[str]:
    """Splits explicit newlines and wraps every line strictly within `width`."""
    if not text:
        return ["—"]
    raw_lines = str(text).replace("\r\n", "\n").replace("\r", "\n").split("\n")
    if width is None:
        return [line if line else "" for line in raw_lines]
    out: list[str] = []
    for raw_line in raw_lines:
        if not raw_line.strip():
            continue
        out.extend(wrap_ansi_line(raw_line, width))
    return out or ["—"]


def render_table(
    headers: list[str],
    rows: list[list[str]],
    colors: Theme,
    col_max_widths: list[int | None] | None = None,
    title: str | None = None,
    title_accent: str | None = None,
    row_separators: bool = False,
) -> str:
    """Renders a rounded Unicode table with optional titled banner header and strict ANSI wrapping."""
    num_cols = len(headers)
    wrapped_rows: list[list[list[str]]] = []
    col_widths = [visible_len(h) for h in headers]

    for row in rows:
        wrapped_cells: list[list[str]] = []
        for idx in range(num_cols):
            raw = row[idx] if idx < len(row) else ""
            max_w = col_max_widths[idx] if col_max_widths and idx < len(col_max_widths) else None
            lines = wrap_cell(raw, max_w)
            wrapped_cells.append(lines)
            for line in lines:
                col_widths[idx] = max(col_widths[idx], visible_len(line))
        wrapped_rows.append(wrapped_cells)

    # Ensure table is wide enough for the title banner if provided
    total_inner = sum(col_widths) + (3 * (num_cols - 1))
    if title:
        min_title_inner = visible_len(title) + 2
        if total_inner < min_title_inner:
            col_widths[-1] += min_title_inner - total_inner
            total_inner = sum(col_widths) + (3 * (num_cols - 1))

    b = lambda ch: colors.paint(ch, colors.BORDER)

    def border(left: str, mid: str, right: str) -> str:
        return b(left + mid.join("─" * (w + 2) for w in col_widths) + right)

    def fmt_line(cells: list[str], is_header: bool = False) -> str:
        parts = []
        for idx, cell in enumerate(cells):
            padded = pad_cell(cell, col_widths[idx])
            parts.append(colors.paint(padded, colors.BOLD, colors.BRAND) if is_header else padded)
        return b("│") + " " + f" {b('│')} ".join(parts) + " " + b("│")

    out: list[str] = []
    if title:
        accent = title_accent or colors.BRAND
        out.append(b("╭" + "─" * (total_inner + 2) + "╮"))
        banner = colors.paint(title, colors.BOLD, accent)
        out.append(b("│") + " " + pad_cell(banner, total_inner) + " " + b("│"))
        out.append(border("├", "┬", "┤"))
    else:
        out.append(border("╭", "┬", "╮"))

    out.append(fmt_line(headers, is_header=True))
    out.append(border("├", "┼", "┤"))

    if not wrapped_rows:
        empty = pad_cell(colors.paint("(no items yet)", colors.MUTED, colors.ITALIC), total_inner)
        out.append(b("│") + " " + empty + " " + b("│"))
    else:
        for r_idx, w_row in enumerate(wrapped_rows):
            row_height = max(len(c) for c in w_row)
            for line_idx in range(row_height):
                out.append(fmt_line([c[line_idx] if line_idx < len(c) else "" for c in w_row]))
            if (row_separators or row_height > 1) and r_idx < len(wrapped_rows) - 1:
                out.append(border("├", "┼", "┤"))
    out.append(border("╰", "┴", "╯"))
    return "\n".join(out)


class Spinner:
    FRAMES = ("⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏")

    def __init__(self, label: str, colors: Theme) -> None:
        self.label = label
        self.colors = colors
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self._active = sys.stdout.isatty() and colors.enabled

    def __enter__(self) -> Spinner:
        if self._active:
            self._thread = threading.Thread(target=self._run, daemon=True)
            self._thread.start()
        return self

    def _run(self) -> None:
        started = time.monotonic()
        for frame in itertools.cycle(self.FRAMES):
            if self._stop.is_set():
                break
            elapsed = time.monotonic() - started
            sys.stdout.write(
                f"\r{self.colors.paint(frame, self.colors.BOLD, self.colors.BRAND)} "
                f"{self.colors.paint(self.label, self.colors.WHITE)} "
                f"{self.colors.paint(f'({elapsed:.1f}s)', self.colors.MUTED)}"
            )
            sys.stdout.flush()
            self._stop.wait(0.09)

    def __exit__(self, *_: Any) -> None:
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=0.3)
        if self._active:
            sys.stdout.write("\r" + (" " * (len(self.label) + 18)) + "\r")
            sys.stdout.flush()


def with_spinner(label: str, colors: Theme, fn: Callable[[], Any]) -> Any:
    with Spinner(label, colors):
        return fn()


def check_server_health(base_url: str) -> tuple[bool, str]:
    url = f"{base_url.rstrip('/')}/actuator/health"
    req = urllib.request.Request(url, headers={"Accept": "application/json"}, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=1.5) as resp:
            body = json.loads(resp.read().decode("utf-8", errors="replace"))
            status = str(body.get("status", "UP")).upper()
            return status == "UP", status
    except Exception:
        return False, "OFFLINE"


def load_config_store(path: Path) -> dict[str, Any]:
    if not path.is_file():
        return {"lastUser": None, "users": {}}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return {"lastUser": None, "users": {}}
    if not isinstance(data, dict):
        return {"lastUser": None, "users": {}}
    if "users" in data and isinstance(data["users"], dict):
        return {"lastUser": data.get("lastUser"), "users": data["users"]}
    legacy_user = data.get("username")
    if isinstance(legacy_user, str) and legacy_user:
        return {"lastUser": legacy_user, "users": {legacy_user: data}}
    return {"lastUser": None, "users": {}}


def save_user_config(path: Path, user_config: dict[str, str]) -> dict[str, Any]:
    store = load_config_store(path)
    username = user_config["username"]
    store["lastUser"] = username
    store["users"][username] = user_config
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(store, indent=2) + "\n", encoding="utf-8")
    return store


def load_config(path: Path, username: str | None = None) -> dict[str, str]:
    store = load_config_store(path)
    target = username or os.environ.get("RESUME_CLI_USER") or store.get("lastUser")
    if target and target in store["users"]:
        return dict(store["users"][target])
    return {}


def save_config(path: Path, config: dict[str, str]) -> None:
    if config.get("username"):
        save_user_config(path, config)
    else:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(config, indent=2) + "\n", encoding="utf-8")


def write_shell_exports(export_path: str | None, config: dict[str, str]) -> None:
    if not export_path:
        return
    lines = [
        f"export RESUME_CLI_USER={shlex.quote(config.get('username', ''))}",
        f"export RESUME_CLI_URL={shlex.quote(config.get('url', 'http://localhost:8080'))}",
        f"export RESUME_CLI_PROFILE={shlex.quote(config.get('profile', ''))}",
        f"export RESUME_CLI_JD={shlex.quote(config.get('jobDescription', ''))}",
        f"export RESUME_CLI_JD_URL={shlex.quote(config.get('jdSourceUrl', ''))}",
    ]
    Path(export_path).write_text("\n".join(lines) + "\n", encoding="utf-8")


def print_config_table(
    config: dict[str, str], config_path: Path, colors: Theme, title: str = "Saved Configuration"
) -> None:
    jd_text = config.get("jobDescription") or ""
    if jd_text:
        jd_preview = truncate(jd_text, 220)
        jd_display = f"{jd_preview} {colors.paint(f'({len(jd_text)} chars)', colors.MUTED)}"
    else:
        jd_display = "—"
    rows = [
        ["username", colors.paint(config.get("username") or "—", colors.BOLD, colors.BRAND)],
        ["url", colors.paint(str(config.get("url") or "http://localhost:8080"), colors.ACCENT)],
        ["profile", colors.paint(str(config.get("profile") or "—"), colors.WHITE)],
        ["JD", jd_display],
    ]
    if config.get("jdSourceUrl"):
        rows.append(["JD link", colors.paint(str(config["jdSourceUrl"]), colors.ACCENT)])
    print(
        render_table(
            ["Key", "Value"],
            rows,
            colors,
            col_max_widths=[10, 74],
            title=f"✦ {title}",
            title_accent=colors.BRAND,
        )
    )


def print_extracted_jd(
    extracted: ExtractedJobDescription, colors: Theme, show_full: bool = False
) -> None:
    length_badge = f"{len(extracted.description)} chars"
    if extracted.truncated:
        length_badge += " (trimmed to API budget)"
    rows = [
        ["Role", colors.paint(extracted.title or "—", colors.BOLD, colors.WHITE)],
        ["Company", colors.paint(extracted.company or "—", colors.BRAND)],
        ["Location", extracted.location or "—"],
        ["Extractor", colors.paint(extracted.extraction_method, colors.EMERALD)],
        ["Source", colors.paint(extracted.canonical_url, colors.ACCENT)],
        ["Length", colors.paint(length_badge, colors.MUTED)],
    ]
    if not show_full:
        preview = truncate(extracted.description, 420)
        rows.append(["Preview", preview])

    print(
        render_table(
            ["Field", "Extracted Value"],
            rows,
            colors,
            col_max_widths=[12, 76],
            title="✦ EXTRACTED JOB DESCRIPTION",
            title_accent=colors.EMERALD,
            row_separators=True,
        )
    )
    if show_full:
        print(
            render_table(
                ["Full Extracted Job Description"],
                [[extracted.description]],
                colors,
                col_max_widths=[90],
                title=f"✦ JD BODY · {extracted.title or extracted.company or 'POSTING'}",
                title_accent=colors.BRAND,
            )
        )


def resolve_jd_input(
    raw_jd: str, colors: Theme, max_chars: int = DEFAULT_MAX_JD_CHARS
) -> tuple[str, ExtractedJobDescription | None]:
    """If `raw_jd` is a public http/https URL, fetches and extracts the JD; otherwise returns it as-is."""
    if not is_http_url(raw_jd):
        return raw_jd, None
    extracted = with_spinner(
        "Fetching & extracting JD from web page...",
        colors,
        lambda: extract_jd_from_url(raw_jd, max_chars=max_chars),
    )
    return extracted.to_prompt_text(max_chars=max_chars), extracted


def prompt_username(colors: Theme, default: str | None = None) -> str:
    hint = f" [{default}]" if default else " (e.g. user-dharam-01)"
    while True:
        try:
            raw = input(
                colors.paint(f"add username{hint} :: ", colors.BOLD, colors.BRAND)
            ).strip()
        except (EOFError, KeyboardInterrupt):
            print()
            sys.exit(130)
        value = raw or (default or "")
        if USER_ID_RE.match(value):
            return value
        print(colors.paint("✖ Use 1-64 chars from [A-Za-z0-9._@-].", colors.CORAL))


def prompt_config_wizard(
    existing: dict[str, str],
    default_url: str,
    config_path: Path,
    colors: Theme,
    preset_user: str | None = None,
) -> dict[str, str]:
    username = preset_user or prompt_username(colors, existing.get("username"))

    default_profile = existing.get("profile", "")
    profile_hint = f" [{default_profile}]" if default_profile else " (e.g. Senior Backend Engineer)"
    try:
        raw_profile = input(
            colors.paint(f"add profile{profile_hint} :: ", colors.BOLD, colors.BRAND)
        ).strip()
        profile = "" if raw_profile == "-" else (raw_profile or default_profile)

        default_jd = existing.get("jobDescription", "")
        jd_source_url = existing.get("jdSourceUrl", "")
        jd_hint = (
            f" [keep saved ({len(default_jd)} chars)] (text or public URL)"
            if default_jd
            else " (paste text or public job URL, Enter to skip)"
        )
        while True:
            raw_jd = input(
                colors.paint(f"add JD{jd_hint} :: ", colors.BOLD, colors.BRAND)
            ).strip()
            if raw_jd == "-":
                job_description = ""
                jd_source_url = ""
                break
            if not raw_jd:
                job_description = default_jd
                break
            if is_http_url(raw_jd):
                try:
                    job_description, extracted = resolve_jd_input(raw_jd, colors)
                except JdExtractionError as err:
                    print(colors.paint(f"✖ {err}", colors.CORAL))
                    continue
                if extracted:
                    print_extracted_jd(extracted, colors)
                    jd_source_url = extracted.canonical_url
                    if not profile and extracted.title:
                        profile = extracted.title
                        print(
                            colors.paint(
                                f"✔ Auto-filled profile from job posting: {profile}",
                                colors.EMERALD,
                            )
                        )
                break
            job_description = raw_jd
            jd_source_url = ""
            break
    except (EOFError, KeyboardInterrupt):
        print()
        sys.exit(130)

    updated = {
        "username": username,
        "url": default_url.rstrip("/"),
        "profile": profile,
        "jobDescription": job_description,
    }
    if jd_source_url:
        updated["jdSourceUrl"] = jd_source_url
    save_user_config(config_path, updated)
    print(colors.paint(f"✔ Saved config for '{username}'.", colors.BOLD, colors.EMERALD))
    return updated


def login_and_load_user_config(
    default_url: str,
    config_path: Path,
    colors: Theme,
    preset_user: str | None = None,
    force_replace: bool = False,
    explicit_url: str | None = None,
) -> dict[str, str]:
    store = load_config_store(config_path)
    username = preset_user or prompt_username(
        colors, os.environ.get("RESUME_CLI_USER") or store.get("lastUser")
    )
    existing = store["users"].get(username)

    if existing and not force_replace:
        user_cfg = dict(existing)
        if explicit_url:
            user_cfg["url"] = explicit_url.rstrip("/")
        print_config_table(
            user_cfg, config_path, colors, title=f"Saved Configuration for '{username}'"
        )
        try:
            choice = (
                input(
                    colors.paint(
                        f"Replace saved config for '{username}'? [y/N] :: ",
                        colors.BOLD,
                        colors.AMBER,
                    )
                )
                .strip()
                .lower()
            )
        except (EOFError, KeyboardInterrupt):
            print()
            sys.exit(130)
        if choice in ("y", "yes", "r", "replace", "rewrite"):
            return prompt_config_wizard(
                user_cfg,
                user_cfg.get("url") or default_url,
                config_path,
                colors,
                preset_user=username,
            )
        save_user_config(config_path, user_cfg)
        return user_cfg

    return prompt_config_wizard(
        existing or {},
        explicit_url or default_url,
        config_path,
        colors,
        preset_user=username,
    )


class ApiError(RuntimeError):
    def __init__(self, status: int, code: str | None, message: str) -> None:
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message


class BrunoApiClient:
    """Executes all API requests through Bruno CLI (`bru run`) with strict timeout and zero env mutation."""

    def __init__(
        self,
        base_url: str,
        user_id: str | None = None,
        bruno_dir: Path = DEFAULT_BRUNO_DIR,
        bru_bin: str | None = None,
        timeout: int = DEFAULT_BRUNO_TIMEOUT_SEC,
    ) -> None:
        self.base_url = base_url.rstrip("/")
        self.user_id = user_id
        self.bruno_dir = bruno_dir
        self.bru_bin = bru_bin or shutil.which("bru") or "bru"
        self.timeout = timeout

    def _require_user(self) -> str:
        if not self.user_id:
            raise RuntimeError("No active user. Run 'login' or pass --user-id.")
        return self.user_id

    def _ensure_bruno_cli(self) -> None:
        if not shutil.which(self.bru_bin) and not Path(self.bru_bin).is_file():
            raise RuntimeError(
                "Bruno CLI ('bru') not found in PATH. Install via: npm install -g @usebruno/cli"
            )

    @staticmethod
    def _sanitize_env_var(value: Any) -> str:
        """Bruno CLI validates `--env-var` with `/^([^=]+)=(.*)$/` (no dotAll), so CR/LF must be flattened."""
        text = "" if value is None else str(value)
        return re.sub(r"[\r\n]+", " ", text).strip()

    def _run_bru(self, bru_relative_path: str, env_vars: dict[str, str]) -> dict[str, Any]:
        self._ensure_bruno_cli()
        user_id = self._require_user()

        tmp_fd, tmp_path = tempfile.mkstemp(prefix="resume-cli-bru-", suffix=".json")
        os.close(tmp_fd)
        try:
            cmd = [
                self.bru_bin,
                "run",
                bru_relative_path,
                "--env",
                "dev",
                "--env-var",
                f"baseUrl={self._sanitize_env_var(self.base_url)}",
                "--env-var",
                f"userId={self._sanitize_env_var(user_id)}",
            ]
            for key, value in env_vars.items():
                cmd.extend(["--env-var", f"{key}={self._sanitize_env_var(value)}"])
            cmd.extend(["--output", tmp_path, "--format", "json"])

            try:
                proc = subprocess.run(
                    cmd,
                    cwd=str(self.bruno_dir),
                    capture_output=True,
                    text=True,
                    timeout=self.timeout,
                    check=False,
                )
            except subprocess.TimeoutExpired as exc:
                raise RuntimeError(
                    f"Request timed out after {self.timeout}s reaching {self.base_url}."
                ) from exc

            if not Path(tmp_path).is_file() or Path(tmp_path).stat().st_size == 0:
                detail = (proc.stderr or proc.stdout or "Bruno CLI produced no output").strip()
                raise RuntimeError(f"Bruno CLI failed: {detail}")

            report = json.loads(Path(tmp_path).read_text(encoding="utf-8"))
            return self._extract_response(report)
        finally:
            try:
                os.unlink(tmp_path)
            except OSError:
                pass

    def _extract_response(self, report: Any) -> dict[str, Any]:
        if not isinstance(report, list) or not report:
            raise RuntimeError("Unexpected empty Bruno JSON report.")
        results = report[0].get("results") or []
        if not results:
            raise RuntimeError("Bruno report contained no executed request results.")
        entry = results[0]
        if entry.get("error"):
            raise RuntimeError(f"Could not reach {self.base_url}: {entry['error']}")

        response = entry.get("response") or {}
        status = response.get("status")
        data = response.get("data")

        if isinstance(data, str):
            try:
                data = json.loads(data)
            except json.JSONDecodeError:
                pass

        if not isinstance(status, int):
            raise RuntimeError(f"Bruno request returned non-HTTP status: {status}")

        if status >= 400:
            code = data.get("errorCode") if isinstance(data, dict) else None
            msg = (
                data.get("message")
                if isinstance(data, dict) and data.get("message")
                else str(data or response.get("statusText") or "Request failed")
            )
            raise ApiError(status, code, msg)

        return data if isinstance(data, dict) else {"data": data}

    def submit_resume(
        self, file_path: str, target_role: str | None = None, job_description: str | None = None
    ) -> dict[str, Any]:
        resolved = Path(os.path.expanduser(file_path)).resolve()
        if not resolved.is_file():
            raise FileNotFoundError(f"Resume file not found: {resolved}")
        return self._run_bru(
            "cli-requests/submit-resume.bru",
            {
                "resumeFile": str(resolved),
                "targetRole": target_role or "",
                "jobDescription": job_description or "",
            },
        )

    def get_analysis(self, resume_id: str) -> dict[str, Any]:
        return self._run_bru("cli-requests/show-resume.bru", {"resumeId": resume_id.strip()})

    def list_resumes(self, page: int = 0, size: int = 20) -> dict[str, Any]:
        return self._run_bru(
            "cli-requests/list-resumes.bru", {"page": str(page), "size": str(size)}
        )

    def get_rag_stats(self) -> dict[str, Any]:
        return self._run_bru("cli-requests/rag-stats.bru", {})

    def list_all_resumes(self) -> dict[str, Any]:
        all_items: list[dict[str, Any]] = []
        page = 0
        page_size = 100
        first_meta: dict[str, Any] = {}
        while True:
            chunk = self.list_resumes(page=page, size=page_size)
            if page == 0:
                first_meta = chunk
            items = chunk.get("resumes") or []
            all_items.extend(items)
            total_pages = int(chunk.get("totalPages", 1))
            page += 1
            if page >= total_pages or not items:
                break
        return {
            "userId": first_meta.get("userId", self.user_id),
            "page": 0,
            "size": len(all_items) or page_size,
            "totalElements": first_meta.get("totalElements", len(all_items)),
            "totalPages": 1,
            "resumes": all_items,
        }


def normalize_cli_tokens(tokens: list[str]) -> list[str]:
    """Accepts compact flags like `--resume/path/file.pdf`, `--resumeIdRES-001`, `--jd-urlhttps://...`."""
    normalized: list[str] = []
    for tok in tokens:
        if tok.startswith("--resume/") or tok.startswith("--resume.") or tok.startswith("--resume~"):
            normalized.extend(["--resume", tok[len("--resume") :]])
        elif tok.startswith("--resumeId") and len(tok) > len("--resumeId") and tok[len("--resumeId")] != "=":
            normalized.extend(["--resumeId", tok[len("--resumeId") :]])
        elif tok.startswith("--jd-urlhttp://") or tok.startswith("--jd-urlhttps://"):
            normalized.extend(["--jd-url", tok[len("--jd-url") :]])
        else:
            normalized.append(tok)
    return normalized


def print_upload_result(data: dict[str, Any], colors: Theme) -> None:
    resume_id = str(data.get("resumeId", "—"))
    rows = [
        [
            colors.paint(resume_id, colors.BOLD, colors.BRAND),
            str(data.get("fileName", "—")),
            colors.state_badge(data.get("state")),
            str(data.get("status", "—")),
            colors.paint("Reused", colors.AMBER)
            if data.get("idempotentReuse")
            else colors.paint("New", colors.EMERALD),
        ]
    ]
    print(
        render_table(
            ["Resume ID", "File", "State", "Stage", "Mode"],
            rows,
            colors,
            title="✔ RESUME SUBMITTED",
            title_accent=colors.EMERALD,
        )
    )
    print(
        colors.paint(
            f"Next:  show --resumeId {resume_id}   |   status --resumeId {resume_id}   |   list --all",
            colors.BRAND,
        )
    )


def print_status_table(data: dict[str, Any], colors: Theme) -> None:
    progress = data.get("progress") or {}
    pct = int(progress.get("percentComplete", 0))
    bar_filled = round((pct / 100.0) * 16)
    bar_color = (
        colors.EMERALD
        if pct == 100
        else (colors.CORAL if data.get("state") == "ERRORED" else colors.BRAND)
    )
    bar = colors.paint("█" * bar_filled, bar_color) + colors.paint(
        "░" * (16 - bar_filled), colors.BORDER
    )
    step_label = f"Step {progress.get('currentStep', 0)}/{progress.get('totalSteps', 4)}"

    overview_rows = [
        [
            colors.paint(str(data.get("resumeId", "—")), colors.BOLD, colors.BRAND),
            truncate(data.get("fileName"), 22),
            truncate(data.get("targetRole"), 24),
            colors.state_badge(data.get("state")),
            f"{bar} {colors.paint(f'{pct}%', colors.BOLD, colors.WHITE)} ({step_label})",
        ]
    ]
    if data.get("overallScore") is not None:
        overview_rows[0].append(
            f"{colors.score_badge(data.get('overallScore'))} {colors.verdict_badge(data.get('verdict'))}"
        )
        overview_headers = ["Resume ID", "File", "Profile", "State", "Progress", "Overall Result"]
    elif data.get("failureCode"):
        overview_rows[0].append(
            colors.paint(f"✖ {data['failureCode']}", colors.BOLD, colors.CORAL)
        )
        overview_headers = ["Resume ID", "File", "Profile", "State", "Progress", "Error"]
    else:
        overview_headers = ["Resume ID", "File", "Profile", "State", "Progress"]

    print(
        render_table(
            overview_headers,
            overview_rows,
            colors,
            title=f"✦ RESUME ANALYSIS OVERVIEW · {data.get('resumeId', '—')}",
            title_accent=colors.BRAND,
        )
    )

    steps = progress.get("steps") or []
    if steps:
        step_rows = [
            [
                colors.paint(f"#{step.get('step', '-')}", colors.BOLD, colors.WHITE),
                str(step.get("label", "—")),
                colors.step_badge(step.get("status")),
            ]
            for step in steps
        ]
        print(
            render_table(
                ["#", "Pipeline Stage", "Status"],
                step_rows,
                colors,
                title="✦ 4-STAGE PIPELINE STATUS",
                title_accent=colors.ACCENT,
            )
        )


def print_full_analysis(data: dict[str, Any], colors: Theme) -> None:
    print_status_table(data, colors)
    if data.get("state") != "SUCCESS":
        return

    # 1. Extracted Profile Table
    profile = data.get("extractedProfile") or {}
    skills_txt = ", ".join(profile.get("skills") or []) or "—"
    profile_rows = [
        [
            colors.paint(str(profile.get("candidateName") or "—"), colors.BOLD, colors.WHITE),
            str(profile.get("currentTitle") or "—"),
            f"{profile['totalYearsExperience']} yrs"
            if profile.get("totalYearsExperience") is not None
            else "—",
            skills_txt,
        ]
    ]
    print(
        render_table(
            ["Candidate", "Title", "Experience", "Extracted Skills"],
            profile_rows,
            colors,
            col_max_widths=[22, 20, 12, 50],
            title="✦ AGENT 1 · EXTRACTED PROFILE (LOCAL OLLAMA)",
            title_accent=colors.LAVENDER,
        )
    )

    # 2. Deep Analysis Scorecard Table
    scorecard_rows: list[list[str]] = []
    for label, key in [
        ("ATS Compatibility", "atsScore"),
        ("Resume Structure", "resumeStructure"),
        ("Text Structure", "textStructure"),
        ("Impact (XYZ)", "impactQuantification"),
        ("Tech Credibility", "technicalCredibility"),
        ("Skill Traceability", "skillTraceability"),
    ]:
        item = data.get(key)
        if item:
            scorecard_rows.append(
                [
                    colors.paint(label, colors.BOLD, colors.WHITE),
                    colors.score_bar(item.get("score"), width=10),
                    clean_inline(item.get("suggestion")),
                ]
            )

    slop = data.get("aiSlop")
    if slop:
        flagged = ", ".join(slop.get("flaggedPhrases") or [])
        slop_tip = clean_inline(slop.get("suggestion"))
        if flagged:
            slop_tip = f"{slop_tip} [Flagged: {flagged}]"
        scorecard_rows.insert(
            1,
            [
                colors.paint("AI Slop % (low=best)", colors.BOLD, colors.WHITE),
                colors.score_bar(slop.get("slopPercentage"), width=10, inverted=True),
                slop_tip,
            ],
        )

    print(
        render_table(
            ["Criterion", "Score Gauge", "Actionable Suggestion"],
            scorecard_rows,
            colors,
            col_max_widths=[22, 22, 60],
            title="✦ AGENTS 2 & 3 · DEEP ANALYSIS SCORECARD",
            title_accent=colors.BRAND,
            row_separators=True,
        )
    )

    # 3. 6-Second Scans Table (HR + Hiring Manager)
    scan_rows: list[list[str]] = []
    for reviewer, key in [
        ("HR Screener\n(Agent 2)", "hrSixSecondScan"),
        ("Hiring Manager\n(Agent 3)", "hiringManagerSixSecondScan"),
    ]:
        scan = data.get(key)
        if not scan:
            continue
        detail_lines = [clean_inline(scan.get("firstImpression"))]
        for sig in scan.get("standoutSignals") or []:
            detail_lines.append(colors.paint("+ ", colors.BOLD, colors.EMERALD) + clean_inline(sig))
        for flag in scan.get("redFlags") or []:
            detail_lines.append(colors.paint("! ", colors.BOLD, colors.AMBER) + clean_inline(flag))
        scan_rows.append(
            [
                colors.paint(reviewer, colors.BOLD, colors.WHITE),
                colors.score_bar(scan.get("score"), width=8),
                "\n".join(detail_lines),
                clean_inline(scan.get("suggestion")),
            ]
        )

    if scan_rows:
        print(
            render_table(
                ["Reviewer", "6s Score", "First Impression & Signals", "Actionable Suggestion"],
                scan_rows,
                colors,
                col_max_widths=[16, 18, 44, 30],
                title="✦ 6-SECOND SCAN EVALUATIONS (HR & HIRING MANAGER)",
                title_accent=colors.LAVENDER,
                row_separators=True,
            )
        )

    # 4. Ranked Optimization Areas Table
    areas = data.get("optimizationAreas") or []
    if areas:
        opt_rows: list[list[str]] = []
        for idx, area in enumerate(areas, start=1):
            lift = area.get("estimatedScoreLift", 0)
            area_col = (
                colors.paint(clean_inline(area.get("area")), colors.BOLD, colors.WHITE)
                + "\n"
                + colors.paint(f"+{lift} pts", colors.BOLD, colors.EMERALD)
            )
            detail_parts = [clean_inline(area.get("issue"))]
            if area.get("beforeSnippet"):
                detail_parts.append(
                    colors.paint("- Before: ", colors.BOLD, colors.CORAL)
                    + clean_inline(area["beforeSnippet"])
                )
            if area.get("suggestedAfterSnippet"):
                detail_parts.append(
                    colors.paint("+ After:  ", colors.BOLD, colors.EMERALD)
                    + clean_inline(area["suggestedAfterSnippet"])
                )
            opt_rows.append(
                [
                    colors.paint(f"#{idx}", colors.BOLD, colors.WHITE),
                    colors.priority_badge(area.get("priority")),
                    area_col,
                    "\n".join(detail_parts),
                    clean_inline(area.get("suggestion")),
                ]
            )

        print(
            render_table(
                ["#", "Priority", "Area & Lift", "Issue & Rewrite (Before → After)", "Actionable Fix"],
                opt_rows,
                colors,
                col_max_widths=[4, 13, 20, 44, 28],
                title="✦ STAGE 3 · RANKED OPTIMIZATION AREAS",
                title_accent=colors.AMBER,
                row_separators=True,
            )
        )


def print_resume_list(data: dict[str, Any], colors: Theme) -> None:
    resumes = data.get("resumes") or []
    rows = []
    for item in resumes:
        submitted = str(item.get("submittedAt") or "—")[:19].replace("T", " ")
        rows.append(
            [
                colors.paint(str(item.get("resumeId", "—")), colors.BOLD, colors.BRAND),
                truncate(item.get("fileName"), 24),
                colors.paint(str(item.get("format") or "—"), colors.MUTED),
                truncate(item.get("targetRole"), 20),
                colors.state_badge(item.get("state")),
                f"{item.get('percentComplete', 0)}%",
                colors.score_badge(item.get("overallScore")),
                colors.verdict_badge(item.get("verdict")),
                colors.paint(submitted, colors.MUTED),
            ]
        )

    print(
        render_table(
            ["Resume ID", "File", "Type", "Profile", "State", "Prog", "Score", "Verdict", "Submitted (UTC)"],
            rows,
            colors,
            title=f"✦ RESUMES FOR '{data.get('userId')}' ({len(resumes)}/{data.get('totalElements', len(resumes))})",
            title_accent=colors.BRAND,
        )
    )


def print_help(colors: Theme) -> None:
    rows = [
        [colors.paint("source cli/init.sh --url http://localhost:8080", colors.BOLD, colors.BRAND), "Load commands & env vars in native terminal"],
        [colors.paint("login", colors.BOLD, colors.BRAND), "Login, view/replace config, submit resume"],
        [colors.paint("submit --resume /path/resume.pdf [--jd-url <url>]", colors.BOLD, colors.BRAND), "Submit resume (supports extracting JD from a public URL)"],
        [colors.paint("jd <public-job-url> [--full] [--no-save]", colors.BOLD, colors.BRAND), "Extract JD from LinkedIn/career page & save to active config"],
        [colors.paint("show --resumeId <id>", colors.BOLD, colors.BRAND), "Show color-coded tables + full deep analysis"],
        [colors.paint("status --resumeId <id>", colors.BOLD, colors.BRAND), "Show overview + 4-step pipeline status table"],
        [colors.paint("list --all", colors.BOLD, colors.BRAND), "List all your resumes in a color-coded table"],
        [colors.paint("config [--rewrite]", colors.BOLD, colors.BRAND), "View or replace saved username, profile & JD"],
        [colors.paint("health", colors.BOLD, colors.BRAND), "Check API server & Bruno CLI status"],
        [colors.paint("rag-stats", colors.BOLD, colors.BRAND), "Show LangChain4j + ChromaDB RAG exemplar & health stats"],
    ]
    print(
        render_table(
            ["Command", "Action"],
            rows,
            colors,
            title="✦ RESUME DEEP-ANALYSIS CLI COMMANDS",
            title_accent=colors.BRAND,
        )
    )


def prompt_resume_for_analysis(
    client: BrunoApiClient, config: dict[str, str], colors: Theme
) -> None:
    """Asks once for a resume path, submits immediately, and returns straight to the native prompt."""
    try:
        raw = input(
            colors.paint(
                "add resume path for analysis (PDF/DOCX/TXT, or Enter to skip) :: ",
                colors.BOLD,
                colors.BRAND,
            )
        ).strip()
    except (EOFError, KeyboardInterrupt):
        print()
        return
    if not raw:
        return
    if (raw.startswith('"') and raw.endswith('"')) or (raw.startswith("'") and raw.endswith("'")):
        raw = raw[1:-1].strip()
    data = with_spinner(
        f"Submitting {Path(raw).name} via Bruno CLI...",
        colors,
        lambda: client.submit_resume(
            raw,
            target_role=config.get("profile"),
            job_description=config.get("jobDescription"),
        ),
    )
    print_upload_result(data, colors)


def resolve_session_config(
    config_path: Path, explicit_url: str | None, explicit_user: str | None
) -> dict[str, str]:
    """Merges native terminal RESUME_CLI_* env vars over saved per-user config."""
    env_user = (explicit_user or os.environ.get("RESUME_CLI_USER") or "").strip()
    saved = load_config(config_path, username=env_user or None)
    username = env_user or saved.get("username", "")
    url = (
        explicit_url
        or os.environ.get("RESUME_CLI_URL")
        or saved.get("url")
        or os.environ.get("RESUME_API_URL")
        or "http://localhost:8080"
    ).rstrip("/")
    profile = os.environ.get("RESUME_CLI_PROFILE")
    if profile is None:
        profile = saved.get("profile", "")
    jd = os.environ.get("RESUME_CLI_JD")
    if jd is None:
        jd = saved.get("jobDescription", "")
    jd_url = os.environ.get("RESUME_CLI_JD_URL")
    if jd_url is None:
        jd_url = saved.get("jdSourceUrl", "")
    resolved = {
        "username": username,
        "url": url,
        "profile": profile,
        "jobDescription": jd,
    }
    if jd_url:
        resolved["jdSourceUrl"] = jd_url
    return resolved


def execute_command(
    raw_tokens: list[str],
    client: BrunoApiClient,
    config: dict[str, str],
    config_path: Path,
    colors: Theme,
    export_env_path: str | None = None,
) -> bool:
    tokens = normalize_cli_tokens(raw_tokens)
    if not tokens:
        print_help(colors)
        return True
    cmd = tokens[0].lower()
    args = tokens[1:]

    if cmd in ("help", "?"):
        print_help(colors)
        return True

    if cmd in ("rag-stats", "rag"):
        data = with_spinner(
            "Fetching RAG knowledge-base stats via Bruno CLI...",
            colors,
            client.get_rag_stats,
        )
        chroma_pill = (
            colors.paint("● HEALTHY", colors.BOLD, colors.EMERALD)
            if data.get("chromaHealthy")
            else colors.paint("● OFFLINE", colors.BOLD, colors.CORAL)
        )
        rows = [
            ["RAG Enabled", colors.paint("YES", colors.EMERALD) if data.get("ragEnabled") else colors.paint("NO", colors.AMBER)],
            ["ChromaDB (V2)", chroma_pill],
            ["Total Exemplars", colors.paint(str(data.get("totalAnnotations", 0)), colors.BOLD, colors.WHITE)],
            ["TOP_CLASS Benchmarks", colors.paint(str(data.get("topClassCount", 0)), colors.BOLD, colors.EMERALD)],
            ["POOR_ANTI_PATTERN Benchmarks", colors.paint(str(data.get("poorAntiPatternCount", 0)), colors.BOLD, colors.CORAL)],
            ["Human/Seed Verified", colors.paint(str(data.get("verifiedCount", 0)), colors.BOLD, colors.BRAND)],
            ["Auto-Harvested", colors.paint(str(data.get("autoHarvestedCount", 0)), colors.AMBER)],
            ["Personalized User Profiles", colors.paint(str(data.get("userProfilesCount", 0)), colors.LAVENDER)],
        ]
        print(
            render_table(
                ["Metric", "Value"],
                rows,
                colors,
                title="✦ LANGCHAIN4J + CHROMADB RAG STATS",
                title_accent=colors.LAVENDER,
            )
        )
        return True

    if cmd == "health":
        online, status = check_server_health(client.base_url)
        pill = (
            colors.paint(f"● ONLINE ({status})", colors.BOLD, colors.EMERALD)
            if online
            else colors.paint("● OFFLINE", colors.BOLD, colors.CORAL)
        )
        rows = [
            ["API Server", f"{client.base_url}  {pill}"],
            ["Active User", colors.paint(client.user_id or "—", colors.BOLD, colors.BRAND)],
            ["Bruno CLI", shutil.which(client.bru_bin) or colors.paint("✖ missing", colors.CORAL)],
        ]
        print(
            render_table(
                ["Component", "Status"],
                rows,
                colors,
                title="✦ SYSTEM HEALTH",
                title_accent=colors.EMERALD if online else colors.CORAL,
            )
        )
        return True

    if cmd == "login":
        sub = argparse.ArgumentParser(prog="login", add_help=False)
        sub.add_argument("positional_user", nargs="?", default=None)
        sub.add_argument("--user-id", dest="user_id", default=None)
        sub.add_argument("--url", dest="url", default=None)
        sub.add_argument("--rewrite", action="store_true")
        parsed = sub.parse_args(args)
        preset = (parsed.user_id or parsed.positional_user or "").strip() or None
        if preset and not USER_ID_RE.match(preset):
            raise RuntimeError("Invalid username (allowed: A-Z a-z 0-9 . _ @ -, len 1-64).")
        updated = login_and_load_user_config(
            parsed.url or client.base_url,
            config_path,
            colors,
            preset_user=preset,
            force_replace=parsed.rewrite,
            explicit_url=parsed.url,
        )
        config.clear()
        config.update(updated)
        client.user_id = updated["username"]
        client.base_url = updated["url"]
        write_shell_exports(export_env_path, updated)
        prompt_resume_for_analysis(client, updated, colors)
        return True

    if cmd == "config":
        sub = argparse.ArgumentParser(prog="config", add_help=False)
        sub.add_argument("--rewrite", "-r", action="store_true")
        parsed = sub.parse_args(args)
        if parsed.rewrite:
            updated = prompt_config_wizard(
                config, client.base_url, config_path, colors, preset_user=config.get("username") or None
            )
            config.clear()
            config.update(updated)
            client.user_id = updated["username"]
            client.base_url = updated["url"]
            write_shell_exports(export_env_path, updated)
        else:
            print_config_table(config, config_path, colors)
        return True

    if cmd in ("jd", "extract-jd", "fetch-jd"):
        sub = argparse.ArgumentParser(prog="jd", add_help=False)
        sub.add_argument("positional_url", nargs="?", default=None)
        sub.add_argument("--url", "--link", dest="url_flag", default=None)
        sub.add_argument("--full", action="store_true")
        sub.add_argument("--no-save", "--preview", dest="no_save", action="store_true")
        sub.add_argument("--set-profile", dest="set_profile", action="store_true")
        sub.add_argument("--max-chars", dest="max_chars", type=int, default=DEFAULT_MAX_JD_CHARS)
        parsed = sub.parse_args(args)
        target_url = (parsed.url_flag or parsed.positional_url or "").strip()
        if not target_url:
            raise RuntimeError("Usage: jd <public-job-url> [--full] [--no-save] [--set-profile]")
        max_chars = max(500, min(14500, parsed.max_chars))
        jd_text, extracted = resolve_jd_input(target_url, colors, max_chars=max_chars)
        if not extracted:
            raise RuntimeError(f"Expected a valid public http(s):// job URL, got: {target_url}")
        print_extracted_jd(extracted, colors, show_full=parsed.full)
        if not parsed.no_save:
            config["jobDescription"] = jd_text
            config["jdSourceUrl"] = extracted.canonical_url
            if (parsed.set_profile or not config.get("profile")) and extracted.title:
                config["profile"] = extracted.title
            if config.get("username"):
                save_user_config(config_path, config)
                write_shell_exports(export_env_path, config)
                print(
                    colors.paint(
                        f"✔ Saved extracted JD ({len(jd_text)} chars) to '{config['username']}' & synced $RESUME_CLI_JD.",
                        colors.BOLD,
                        colors.EMERALD,
                    )
                )
            else:
                write_shell_exports(export_env_path, config)
                print(
                    colors.paint(
                        f"✔ Synced extracted JD ({len(jd_text)} chars) to $RESUME_CLI_JD (run 'login' to persist per-user).",
                        colors.BOLD,
                        colors.EMERALD,
                    )
                )
        return True

    if cmd in ("submit", "upload"):
        sub = argparse.ArgumentParser(prog="submit", add_help=False)
        sub.add_argument("positional_resume", nargs="?", default=None)
        sub.add_argument("--resume", dest="resume_flag", default=None)
        sub.add_argument("--profile", "--role", dest="profile", default=None)
        sub.add_argument("--jd", "--job-description", dest="jd", default=None)
        sub.add_argument("--jd-url", "--jd-link", dest="jd_url", default=None)
        parsed = sub.parse_args(args)
        resume_path = parsed.resume_flag or parsed.positional_resume
        if not resume_path:
            raise RuntimeError("Usage: submit --resume /path/to/resume.pdf [--jd-url https://...]")
        role = parsed.profile if parsed.profile is not None else config.get("profile")
        raw_jd = parsed.jd_url if parsed.jd_url is not None else parsed.jd
        if raw_jd is not None:
            jd, extracted = resolve_jd_input(raw_jd, colors)
            if extracted:
                print_extracted_jd(extracted, colors)
                if not role and extracted.title:
                    role = extracted.title
        else:
            jd = config.get("jobDescription")
        data = with_spinner(
            f"Submitting {Path(resume_path).name} via Bruno CLI...",
            colors,
            lambda: client.submit_resume(resume_path, target_role=role, job_description=jd),
        )
        print_upload_result(data, colors)
        return True

    if cmd in ("show", "analysis", "result"):
        sub = argparse.ArgumentParser(prog="show", add_help=False)
        sub.add_argument("positional_id", nargs="?", default=None)
        sub.add_argument("--resumeId", "--resume-id", dest="resume_id", default=None)
        parsed = sub.parse_args(args)
        rid = parsed.resume_id or parsed.positional_id
        if not rid:
            raise RuntimeError("Usage: show --resumeId RES-00000001")
        data = with_spinner(
            f"Fetching {rid} via Bruno CLI...",
            colors,
            lambda: client.get_analysis(rid),
        )
        print_full_analysis(data, colors)
        return True

    if cmd == "status":
        sub = argparse.ArgumentParser(prog="status", add_help=False)
        sub.add_argument("positional_id", nargs="?", default=None)
        sub.add_argument("--resumeId", "--resume-id", dest="resume_id", default=None)
        parsed = sub.parse_args(args)
        rid = parsed.resume_id or parsed.positional_id
        if not rid:
            raise RuntimeError("Usage: status --resumeId RES-00000001")
        data = with_spinner(
            f"Checking {rid} via Bruno CLI...",
            colors,
            lambda: client.get_analysis(rid),
        )
        print_status_table(data, colors)
        return True

    if cmd in ("list", "ls"):
        sub = argparse.ArgumentParser(prog="list", add_help=False)
        sub.add_argument("--all", dest="fetch_all", action="store_true")
        sub.add_argument("--page", type=int, default=0)
        sub.add_argument("--size", type=int, default=20)
        parsed = sub.parse_args(args)
        data = with_spinner(
            "Fetching resumes via Bruno CLI...",
            colors,
            lambda: (
                client.list_all_resumes()
                if parsed.fetch_all
                else client.list_resumes(page=parsed.page, size=parsed.size)
            ),
        )
        print_resume_list(data, colors)
        return True

    raise RuntimeError(f"Unknown command '{cmd}'. Run 'resume-help' for available commands.")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="resume-cli",
        description="Non-blocking, Bruno-powered CLI for llm-playground (uses native terminal env vars).",
    )
    parser.add_argument("--url", default=None, help="API base URL (default: $RESUME_CLI_URL or http://localhost:8080)")
    parser.add_argument("--user-id", dest="user_id", default=None, help="Username / User ID override")
    parser.add_argument("--config", default=str(DEFAULT_CONFIG_PATH), help="Path to saved per-user config JSON")
    parser.add_argument("--export-env", dest="export_env", default=None, help=argparse.SUPPRESS)
    parser.add_argument("--no-color", action="store_true", help="Disable ANSI colors")
    parser.add_argument(
        "command",
        nargs=argparse.REMAINDER,
        help="Single-word command: login | jd | submit | show | status | list | config | health | rag-stats | help",
    )

    args = parser.parse_args(argv)
    colors = Theme(enabled=not args.no_color)
    config_path = Path(os.path.expanduser(args.config))

    if args.user_id and not USER_ID_RE.match(args.user_id.strip()):
        print(colors.paint("✖ Invalid --user-id (allowed: A-Z a-z 0-9 . _ @ -).", colors.CORAL), file=sys.stderr)
        return 2

    config = resolve_session_config(config_path, args.url, args.user_id)
    tokens = args.command or ["help"]
    cmd_name = tokens[0].lower()

    if cmd_name not in ("login", "help", "?", "health", "jd", "extract-jd", "fetch-jd") and not config.get("username"):
        config = login_and_load_user_config(
            config["url"], config_path, colors, explicit_url=args.url
        )
        write_shell_exports(args.export_env, config)

    client = BrunoApiClient(base_url=config["url"], user_id=config.get("username") or None)

    try:
        execute_command(tokens, client, config, config_path, colors, export_env_path=args.export_env)
        return 0
    except ApiError as err:
        code_txt = f" ({err.code})" if err.code else ""
        print(colors.paint(f"✖ HTTP {err.status}{code_txt}: {err.message}", colors.CORAL), file=sys.stderr)
        return 1
    except (FileNotFoundError, RuntimeError) as err:
        print(colors.paint(f"✖ {err}", colors.CORAL), file=sys.stderr)
        return 1
    except SystemExit as exc:
        return int(exc.code or 0)


if __name__ == "__main__":
    raise SystemExit(main())
