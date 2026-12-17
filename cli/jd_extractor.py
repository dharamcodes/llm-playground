#!/usr/bin/env python3
"""Zero-dependency public Job Description (JD) web page extractor for the Resume CLI.

Extraction pipeline (layered, highest signal first):
  1. JSON-LD `schema.org/JobPosting` (LinkedIn public pages, Greenhouse, Lever, Ashby, Workday, etc.)
  2. Platform & ATS semantic containers (LinkedIn guest/public markup, Workday, Greenhouse, Lever, Ashby)
  3. Scored heuristic HTML extractor for generic company career pages

Security & compliance:
  - Only allows public http/https URLs; blocks loopback, private, link-local, and metadata IPs (including redirects).
  - Caps response size (2 MB) and HTTP timeout (15s).
  - Never attempts to bypass authentication walls or CAPTCHAs; reports them transparently to the user.
"""

from __future__ import annotations

import gzip
import html
import ipaddress
import json
import re
import socket
import urllib.error
import urllib.parse
import urllib.request
import zlib
from dataclasses import dataclass
from html.parser import HTMLParser
from typing import Any

MAX_RESPONSE_BYTES = 2 * 1024 * 1024  # 2 MB
DEFAULT_HTTP_TIMEOUT_SEC = 15
DEFAULT_MAX_JD_CHARS = 12000
MIN_VALID_JD_CHARS = 100

USER_AGENT = (
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
    "AppleWebKit/537.36 (KHTML, like Gecko) "
    "Chrome/131.0.0.0 Safari/537.36"
)

SKIP_TAGS = frozenset(
    {"script", "style", "noscript", "svg", "iframe", "template", "object", "embed", "canvas", "audio", "video"}
)
CHROME_TAGS = frozenset({"nav", "header", "footer", "aside", "form"})
BLOCK_TAGS = frozenset(
    {
        "p",
        "div",
        "section",
        "article",
        "main",
        "br",
        "hr",
        "ul",
        "ol",
        "dl",
        "dt",
        "dd",
        "table",
        "tr",
        "blockquote",
        "pre",
    }
)
HEADING_TAGS = frozenset({"h1", "h2", "h3", "h4", "h5", "h6"})

NOISE_ATTR_RE = re.compile(
    r"\b(cookie|consent|banner|navbar|nav-bar|navigation|footer|header|sidebar|breadcrumb|"
    r"share-buttons|social-share|similar-jobs|related-jobs|apply-form|application-form|"
    r"modal|popup|newsletter|sign-in|signin|login|authwall|skip-link|sr-only)\b",
    re.IGNORECASE,
)

SEMANTIC_JD_ATTR_RE = re.compile(
    r"(show-more-less-html__markup|jobs-description__content|description__text|"
    r"job[-_]?description|jobdescription|job[-_]?details?|job[-_]?content|job[-_]?body|"
    r"posting[-_]?description|posting[-_]?content|role[-_]?description|position[-_]?description|"
    r"career[-_]?description|ashby-job-posting-brief-description|job-sections|"
    r"jobPostingDescription|jd[-_]?content|jd[-_]?body)",
    re.IGNORECASE,
)

JD_SIGNAL_KEYWORDS = (
    "responsibilities",
    "requirements",
    "qualifications",
    "what you'll do",
    "what you will do",
    "about the role",
    "about this role",
    "about you",
    "who you are",
    "minimum qualifications",
    "preferred qualifications",
    "basic qualifications",
    "nice to have",
    "experience",
    "skills",
    "tech stack",
    "technologies",
    "compensation",
    "benefits",
    "salary",
    "equal opportunity",
    "what we're looking for",
    "what we are looking for",
    "key responsibilities",
    "job summary",
)

BOILERPLATE_LINES = frozenset(
    {
        "apply",
        "apply now",
        "apply for this job",
        "apply for this position",
        "easy apply",
        "save",
        "save job",
        "share",
        "share this job",
        "show more",
        "show less",
        "see more",
        "see less",
        "skip to main content",
        "skip to content",
        "back to jobs",
        "back to search",
        "sign in",
        "log in",
        "join now",
        "report this job",
    }
)

BLOCKED_PAGE_MARKERS = (
    "verify you are human",
    "just a moment...",
    "checking your browser",
    "cf-challenge",
    "g-recaptcha",
    "hcaptcha",
    "cloudflare turnstile",
    "access denied",
    "please enable javascript",
    "you need to enable javascript to run this app",
    "authwall",
    "sign in to view more",
    "join linkedin to see",
)


class JdExtractionError(RuntimeError):
    """Raised when a public JD URL cannot be fetched, validated, or extracted cleanly."""


@dataclass(frozen=True)
class ExtractedJobDescription:
    source_url: str
    canonical_url: str
    title: str
    company: str
    location: str
    employment_type: str
    description: str
    extraction_method: str
    truncated: bool = False

    def to_prompt_text(self, max_chars: int = DEFAULT_MAX_JD_CHARS) -> str:
        """Builds a structured, LLM-ready JD payload capped within backend limits."""
        header_parts: list[str] = []
        if self.title:
            header_parts.append(f"Role: {self.title}")
        if self.company:
            header_parts.append(f"Company: {self.company}")
        if self.location:
            header_parts.append(f"Location: {self.location}")
        if self.employment_type:
            header_parts.append(f"Type: {self.employment_type}")
        prefix = (" | ".join(header_parts) + "\n\n") if header_parts else ""
        combined = prefix + self.description
        text, _ = _truncate_cleanly(combined, max_chars)
        return text


def is_http_url(value: str | None) -> bool:
    """Returns True if `value` looks like an HTTP(S) URL (single token, valid host)."""
    if not value:
        return False
    stripped = value.strip()
    if not stripped or any(ch.isspace() for ch in stripped):
        return False
    parsed = urllib.parse.urlparse(stripped)
    return parsed.scheme.lower() in ("http", "https") and bool(parsed.netloc)


def canonicalize_job_url(url: str) -> str:
    """Normalizes known public job URLs (e.g. LinkedIn search/collections -> /jobs/view/<id>/)."""
    cleaned = url.strip()
    parsed = urllib.parse.urlparse(cleaned)
    host = (parsed.hostname or "").lower()

    if host == "linkedin.com" or host.endswith(".linkedin.com"):
        qs = urllib.parse.parse_qs(parsed.query)
        job_id = None
        if qs.get("currentJobId"):
            candidate = qs["currentJobId"][0].strip()
            if candidate.isdigit():
                job_id = candidate
        if not job_id:
            match = re.search(r"/jobs/view/(?:[^/?#]*-)?(\d+)", parsed.path)
            if match:
                job_id = match.group(1)
        if job_id:
            return f"https://www.linkedin.com/jobs/view/{job_id}/"

    # Strip fragment; preserve path and query params (needed by many ATS systems).
    return urllib.parse.urlunparse(
        (parsed.scheme.lower(), parsed.netloc, parsed.path, parsed.params, parsed.query, "")
    )


def validate_public_url(url: str, *, allow_private_hosts: bool = False) -> urllib.parse.ParseResult:
    """Validates URL scheme and blocks loopback/private/link-local hosts to prevent SSRF."""
    parsed = urllib.parse.urlparse(url.strip())
    if parsed.scheme.lower() not in ("http", "https"):
        raise JdExtractionError("Only public http:// and https:// URLs are supported.")
    hostname = (parsed.hostname or "").strip().lower()
    if not hostname:
        raise JdExtractionError("Invalid URL: missing hostname.")

    if allow_private_hosts:
        return parsed

    if hostname in ("localhost", "localhost.localdomain") or hostname.endswith((".local", ".internal")):
        raise JdExtractionError(f"Blocked non-public host '{hostname}'. Provide a public job URL.")

    # Direct IP literal check first
    try:
        literal_ip = ipaddress.ip_address(hostname)
    except ValueError:
        literal_ip = None

    if literal_ip is not None:
        if _is_non_public_ip(literal_ip):
            raise JdExtractionError(f"Blocked non-public IP address '{hostname}'.")
        return parsed

    # Resolve DNS and verify every resolved IP is globally routable
    try:
        infos = socket.getaddrinfo(hostname, parsed.port or (443 if parsed.scheme == "https" else 80))
    except socket.gaierror as exc:
        raise JdExtractionError(f"Could not resolve hostname '{hostname}': {exc}") from exc

    for info in infos:
        addr_str = info[4][0]
        try:
            ip_obj = ipaddress.ip_address(addr_str.split("%")[0])
        except ValueError:
            continue
        if _is_non_public_ip(ip_obj):
            raise JdExtractionError(
                f"Blocked URL '{hostname}' resolving to non-public IP '{ip_obj}'."
            )
    return parsed


def _is_non_public_ip(ip_obj: ipaddress.IPv4Address | ipaddress.IPv6Address) -> bool:
    return (
        ip_obj.is_private
        or ip_obj.is_loopback
        or ip_obj.is_link_local
        or ip_obj.is_multicast
        or ip_obj.is_reserved
        or ip_obj.is_unspecified
    )


class _SafeRedirectHandler(urllib.request.HTTPRedirectHandler):
    def __init__(self, *, allow_private_hosts: bool = False) -> None:
        super().__init__()
        self.allow_private_hosts = allow_private_hosts

    def redirect_request(
        self,
        req: urllib.request.Request,
        fp: Any,
        code: int,
        msg: str,
        headers: Any,
        newurl: str,
    ) -> urllib.request.Request | None:
        validate_public_url(newurl, allow_private_hosts=self.allow_private_hosts)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def fetch_page_html(
    url: str,
    *,
    timeout: int = DEFAULT_HTTP_TIMEOUT_SEC,
    allow_private_hosts: bool = False,
) -> tuple[str, str]:
    """Fetches raw HTML from a public URL with SSRF checks, gzip decoding, and size cap."""
    canonical = canonicalize_job_url(url)
    validate_public_url(canonical, allow_private_hosts=allow_private_hosts)

    req = urllib.request.Request(
        canonical,
        headers={
            "User-Agent": USER_AGENT,
            "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language": "en-US,en;q=0.9",
            "Accept-Encoding": "gzip, deflate",
            "Cache-Control": "no-cache",
        },
        method="GET",
    )
    opener = urllib.request.build_opener(
        _SafeRedirectHandler(allow_private_hosts=allow_private_hosts)
    )
    try:
        with opener.open(req, timeout=timeout) as resp:
            final_url = resp.geturl() or canonical
            content_type = (resp.headers.get("Content-Type") or "").lower()
            if content_type and not any(
                allowed in content_type for allowed in ("text/html", "application/xhtml", "text/plain", "application/json")
            ):
                raise JdExtractionError(
                    f"URL returned unsupported content type '{content_type.split(';')[0]}'. Expected a web page."
                )

            raw = resp.read(MAX_RESPONSE_BYTES + 1)
            if len(raw) > MAX_RESPONSE_BYTES:
                raw = raw[:MAX_RESPONSE_BYTES]

            encoding = (resp.headers.get("Content-Encoding") or "").lower()
            raw = _decompress_body(raw, encoding)
            charset = _detect_charset(content_type, raw)
            return raw.decode(charset, errors="replace"), final_url
    except urllib.error.HTTPError as exc:
        if exc.code in (401, 403, 999):
            raise JdExtractionError(
                f"Page blocked automated access or requires sign-in (HTTP {exc.code}). "
                "Paste the JD text directly or use a publicly accessible career page link."
            ) from exc
        if exc.code == 404:
            raise JdExtractionError("Job posting not found (HTTP 404). Check that the URL is still active.") from exc
        if exc.code == 429:
            raise JdExtractionError(
                "Rate-limited by the target site (HTTP 429). Try again shortly or paste the JD text."
            ) from exc
        raise JdExtractionError(f"Failed to fetch job page (HTTP {exc.code}: {exc.reason}).") from exc
    except urllib.error.URLError as exc:
        raise JdExtractionError(f"Could not connect to job URL: {exc.reason}") from exc
    except TimeoutError as exc:
        raise JdExtractionError(f"Timed out after {timeout}s fetching job URL.") from exc


def _decompress_body(raw: bytes, content_encoding: str) -> bytes:
    if "gzip" in content_encoding or raw[:2] == b"\x1f\x8b":
        try:
            return gzip.decompress(raw)
        except OSError:
            return raw
    if "deflate" in content_encoding:
        try:
            return zlib.decompress(raw)
        except zlib.error:
            try:
                return zlib.decompress(raw, -zlib.MAX_WBITS)
            except zlib.error:
                return raw
    return raw


def _detect_charset(content_type: str, raw: bytes) -> str:
    match = re.search(r"charset=([A-Za-z0-9._-]+)", content_type, re.IGNORECASE)
    if match:
        return match.group(1)
    head = raw[:4096].decode("ascii", errors="ignore")
    meta_match = re.search(r'<meta[^>]+charset=["\']?([A-Za-z0-9._-]+)', head, re.IGNORECASE)
    if meta_match:
        return meta_match.group(1)
    return "utf-8"


class _DomNode:
    __slots__ = ("tag", "attrs", "children", "text")

    def __init__(self, tag: str, attrs: dict[str, str] | None = None, text: str | None = None) -> None:
        self.tag = tag
        self.attrs = attrs or {}
        self.children: list[_DomNode] = []
        self.text = text

    def attr_blob(self) -> str:
        return " ".join(
            part
            for part in (
                self.attrs.get("id", ""),
                self.attrs.get("class", ""),
                self.attrs.get("data-automation-id", ""),
                self.attrs.get("data-qa", ""),
                self.attrs.get("data-testid", ""),
                self.attrs.get("role", ""),
            )
            if part
        )


class _DomTreeBuilder(HTMLParser):
    VOID_TAGS = frozenset(
        {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"}
    )

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.root = _DomNode("document")
        self._stack: list[_DomNode] = [self.root]
        self.json_ld_blocks: list[str] = []
        self.meta_tags: dict[str, str] = {}
        self.page_title: str = ""
        self._in_json_ld = False
        self._json_ld_buf: list[str] = []
        self._in_title = False
        self._title_buf: list[str] = []
        self._skip_depth = 0

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        t = tag.lower()
        attr_map = {k.lower(): (v or "") for k, v in attrs}

        if t == "meta":
            key = (attr_map.get("property") or attr_map.get("name") or "").lower().strip()
            val = attr_map.get("content", "").strip()
            if key and val and key not in self.meta_tags:
                self.meta_tags[key] = val
            return

        if t == "title" and self._skip_depth == 0:
            self._in_title = True
            self._title_buf = []
            return

        if t == "script":
            script_type = attr_map.get("type", "").lower()
            if "ld+json" in script_type:
                self._in_json_ld = True
                self._json_ld_buf = []
            self._skip_depth += 1
            return

        if t in SKIP_TAGS:
            self._skip_depth += 1
            return

        if self._skip_depth > 0:
            return

        node = _DomNode(t, attr_map)
        self._stack[-1].children.append(node)
        if t not in self.VOID_TAGS:
            self._stack.append(node)

    def handle_endtag(self, tag: str) -> None:
        t = tag.lower()
        if t == "title" and self._in_title:
            self._in_title = False
            if not self.page_title:
                self.page_title = " ".join("".join(self._title_buf).split())
            return

        if t == "script":
            if self._in_json_ld:
                self.json_ld_blocks.append("".join(self._json_ld_buf))
                self._in_json_ld = False
                self._json_ld_buf = []
            if self._skip_depth > 0:
                self._skip_depth -= 1
            return

        if t in SKIP_TAGS:
            if self._skip_depth > 0:
                self._skip_depth -= 1
            return

        if self._skip_depth > 0:
            return

        # Pop back to matching open tag (tolerant of malformed HTML)
        for idx in range(len(self._stack) - 1, 0, -1):
            if self._stack[idx].tag == t:
                del self._stack[idx:]
                break

    def handle_data(self, data: str) -> None:
        if self._in_json_ld:
            self._json_ld_buf.append(data)
            return
        if self._in_title:
            self._title_buf.append(data)
            return
        if self._skip_depth > 0 or not data:
            return
        self._stack[-1].children.append(_DomNode("#text", text=data))


def _render_dom_to_text(node: _DomNode, *, skip_chrome: bool = True) -> str:
    """Converts a DOM subtree into clean, structured text preserving headings and bullets."""
    parts: list[str] = []

    def walk(cur: _DomNode) -> None:
        if cur.tag == "#text":
            if cur.text:
                parts.append(cur.text)
            return

        if skip_chrome and (cur.tag in CHROME_TAGS or NOISE_ATTR_RE.search(cur.attr_blob())):
            return

        if cur.tag == "br":
            parts.append("\n")
            return

        if cur.tag in HEADING_TAGS:
            parts.append("\n\n")
            for child in cur.children:
                walk(child)
            parts.append("\n")
            return

        if cur.tag == "li":
            parts.append("\n- ")
            for child in cur.children:
                walk(child)
            parts.append("\n")
            return

        if cur.tag in BLOCK_TAGS:
            parts.append("\n")
            for child in cur.children:
                walk(child)
            parts.append("\n")
            return

        for child in cur.children:
            walk(child)

    walk(node)
    return _clean_extracted_text("".join(parts))


def html_fragment_to_text(fragment: str) -> str:
    """Converts an HTML snippet (e.g. from JSON-LD JobPosting.description) into clean structured text."""
    if not fragment:
        return ""
    unescaped = html.unescape(fragment)
    # Some ATS sites double-encode HTML entities inside JSON-LD
    if "&lt;" in unescaped and "&gt;" in unescaped and "<" not in unescaped:
        unescaped = html.unescape(unescaped)
    if "<" not in unescaped or ">" not in unescaped:
        return _clean_extracted_text(unescaped)
    parser = _DomTreeBuilder()
    parser.feed(unescaped)
    parser.close()
    return _render_dom_to_text(parser.root, skip_chrome=False)


def _clean_extracted_text(raw: str) -> str:
    text = raw.replace("\r\n", "\n").replace("\r", "\n")
    # Remove invisible Unicode formatting chars
    text = re.sub(r"[\u200b\u200c\u200d\ufeff\u00ad]", "", text)
    text = text.replace("\u00a0", " ")

    cleaned_lines: list[str] = []
    blank_streak = 0
    for line in text.split("\n"):
        normalized = re.sub(r"[ \t]+", " ", line).strip()
        if normalized in ("-", "•", "*", "·"):
            continue
        if normalized.startswith(("• ", "* ", "· ")):
            normalized = "- " + normalized[2:].strip()
        if not normalized:
            blank_streak += 1
            if blank_streak <= 1 and cleaned_lines:
                cleaned_lines.append("")
            continue
        if normalized.lower() in BOILERPLATE_LINES:
            continue
        blank_streak = 0
        cleaned_lines.append(normalized)

    return "\n".join(cleaned_lines).strip()


def _truncate_cleanly(text: str, max_chars: int) -> tuple[str, bool]:
    if len(text) <= max_chars:
        return text, False
    cut = text[: max_chars - 3]
    # Prefer breaking at a newline or word boundary
    nl_pos = cut.rfind("\n")
    if nl_pos > int(max_chars * 0.75):
        cut = cut[:nl_pos]
    else:
        sp_pos = cut.rfind(" ")
        if sp_pos > int(max_chars * 0.85):
            cut = cut[:sp_pos]
    return cut.rstrip() + "...", True


def _extract_job_posting_from_json_ld(blocks: list[str]) -> dict[str, Any] | None:
    def find_posting(obj: Any) -> dict[str, Any] | None:
        if isinstance(obj, dict):
            raw_type = obj.get("@type")
            types = raw_type if isinstance(raw_type, list) else [raw_type]
            if any(isinstance(t, str) and t.lower().endswith("jobposting") for t in types):
                return obj
            if "@graph" in obj:
                found = find_posting(obj["@graph"])
                if found:
                    return found
            for val in obj.values():
                if isinstance(val, (dict, list)):
                    found = find_posting(val)
                    if found:
                        return found
        elif isinstance(obj, list):
            for item in obj:
                found = find_posting(item)
                if found:
                    return found
        return None

    for block in blocks:
        stripped = block.strip()
        if not stripped:
            continue
        # Strip HTML comments sometimes wrapped around JSON-LD
        stripped = re.sub(r"^\s*<!--|--\s*>\s*$", "", stripped).strip()
        try:
            parsed = json.loads(stripped)
        except json.JSONDecodeError:
            # Lenient fallback for raw newlines/tabs inside JSON-LD strings
            try:
                parsed = json.loads(stripped, strict=False)
            except json.JSONDecodeError:
                continue
        posting = find_posting(parsed)
        if posting:
            return posting
    return None


def _extract_json_ld_field_text(value: Any) -> str:
    if isinstance(value, str):
        return html_fragment_to_text(value)
    if isinstance(value, list):
        items = [_extract_json_ld_field_text(v) for v in value]
        return "\n".join(f"- {item}" for item in items if item)
    if isinstance(value, dict):
        for key in ("description", "text", "name", "value"):
            if value.get(key):
                return _extract_json_ld_field_text(value[key])
    return ""


def _extract_json_ld_location(posting: dict[str, Any]) -> str:
    locations: list[str] = []
    if str(posting.get("jobLocationType", "")).upper() == "TELECOMMUTE":
        locations.append("Remote")

    raw_loc = posting.get("jobLocation")
    entries = raw_loc if isinstance(raw_loc, list) else ([raw_loc] if raw_loc else [])
    for entry in entries:
        if isinstance(entry, str) and entry.strip():
            locations.append(entry.strip())
        elif isinstance(entry, dict):
            addr = entry.get("address")
            if isinstance(addr, str) and addr.strip():
                locations.append(addr.strip())
            elif isinstance(addr, dict):
                parts = [
                    str(addr.get(k, "")).strip()
                    for k in ("addressLocality", "addressRegion", "addressCountry")
                    if addr.get(k)
                ]
                # Handle nested country dict {"@type": "Country", "name": "US"}
                resolved_parts: list[str] = []
                for k in ("addressLocality", "addressRegion", "addressCountry"):
                    val = addr.get(k)
                    if isinstance(val, dict):
                        val = val.get("name", "")
                    if isinstance(val, str) and val.strip():
                        resolved_parts.append(val.strip())
                if resolved_parts:
                    locations.append(", ".join(dict.fromkeys(resolved_parts)))
                elif parts:
                    locations.append(", ".join(parts))
            elif entry.get("name"):
                locations.append(str(entry["name"]).strip())
    return " / ".join(dict.fromkeys(loc for loc in locations if loc))


def _find_nodes(root: _DomNode, predicate: Any) -> list[_DomNode]:
    matches: list[_DomNode] = []

    def walk(node: _DomNode) -> None:
        if node.tag != "#text":
            if predicate(node):
                matches.append(node)
            for child in node.children:
                walk(child)

    walk(root)
    return matches


def _extract_fallback_metadata(
    parser: _DomTreeBuilder, canonical_url: str
) -> tuple[str, str, str]:
    title = ""
    company = ""
    location = ""

    # LinkedIn / common title selectors first
    for selector in (
        "top-card-layout__title",
        "topcard__title",
        "job-title",
        "posting-headline",
    ):
        nodes = _find_nodes(parser.root, lambda n, s=selector: s in n.attr_blob().lower())
        if nodes:
            candidate = _clean_extracted_text(_render_dom_to_text(nodes[0], skip_chrome=False))
            first_line = candidate.splitlines()[0].strip() if candidate else ""
            if 2 <= len(first_line) <= 140:
                title = first_line
                break

    if not title:
        h1s = _find_nodes(parser.root, lambda n: n.tag == "h1")
        for h1 in h1s:
            candidate = " ".join(_render_dom_to_text(h1, skip_chrome=False).split())
            if 2 <= len(candidate) <= 140:
                title = candidate
                break

    if not title:
        og_title = parser.meta_tags.get("og:title") or parser.page_title
        if og_title:
            title = re.split(r"\s+[|\-–—]\s+", og_title, maxsplit=1)[0].strip()

    # Company extraction
    for selector in ("topcard__org-name-link", "top-card-layout__company", "company-name"):
        nodes = _find_nodes(parser.root, lambda n, s=selector: s in n.attr_blob().lower())
        if nodes:
            candidate = " ".join(_render_dom_to_text(nodes[0], skip_chrome=False).split())
            if 1 <= len(candidate) <= 100:
                company = candidate
                break

    if not company:
        site_name = parser.meta_tags.get("og:site_name", "").strip()
        if site_name and site_name.lower() not in ("linkedin", "greenhouse", "lever", "ashby", "workday"):
            company = site_name

    if not company and parser.page_title:
        # e.g. "Staff Engineer - Stripe" or "Staff Engineer at Acme | LinkedIn"
        at_match = re.search(r"\bat\s+([^|\-–—]+)", parser.page_title, re.IGNORECASE)
        if at_match:
            company = at_match.group(1).strip()

    # LinkedIn location flavor
    loc_nodes = _find_nodes(parser.root, lambda n: "topcard__flavor--bullet" in n.attr_blob().lower())
    if loc_nodes:
        location = " ".join(_render_dom_to_text(loc_nodes[0], skip_chrome=False).split())

    if not company:
        host = (urllib.parse.urlparse(canonical_url).hostname or "").lower()
        parts = [p for p in host.split(".") if p not in ("www", "jobs", "careers", "boards", "apply", "com", "io", "co", "org", "net", "ai")]
        if parts and parts[0] not in ("linkedin", "greenhouse", "lever", "ashbyhq", "myworkdayjobs"):
            company = parts[0].capitalize()

    return title, company, location


def _score_jd_candidate(node: _DomNode, text: str) -> float:
    length = len(text)
    if length < MIN_VALID_JD_CHARS:
        return -1.0
    lower = text.lower()
    keyword_hits = sum(1 for kw in JD_SIGNAL_KEYWORDS if kw in lower)
    li_count = len(_find_nodes(node, lambda n: n.tag == "li"))
    # Prefer rich, focused JD blocks (300–12,000 chars) over full-page wrappers
    length_score = min(length, 8000) / 500.0
    if length > 25000:
        length_score -= (length - 25000) / 2000.0
    semantic_bonus = 18.0 if SEMANTIC_JD_ATTR_RE.search(node.attr_blob()) else 0.0
    if node.tag in ("main", "article"):
        semantic_bonus += 4.0
    return (keyword_hits * 6.0) + min(li_count, 25) * 1.2 + length_score + semantic_bonus


def _detect_blocked_or_empty_reason(raw_html: str, page_title: str) -> str:
    lower_sample = (page_title + "\n" + raw_html[:20000]).lower()
    if any(tok in lower_sample for tok in ("captcha", "cf-challenge", "verify you are human", "just a moment...")):
        return (
            "The target page is protected by a CAPTCHA or anti-bot challenge. "
            "Copy and paste the JD text directly instead."
        )
    if any(tok in lower_sample for tok in ("authwall", "sign in to view", "join linkedin to see", "log in to view")):
        return (
            "The target page requires signing in to view this job posting. "
            "Use a publicly accessible job link or paste the JD text directly."
        )
    if any(tok in lower_sample for tok in ("enable javascript", "you need to enable javascript")):
        return (
            "This career page renders its job description solely via client-side JavaScript without static/JSON-LD markup. "
            "Copy and paste the JD text directly."
        )
    return (
        "Could not locate a readable job description on this page. "
        "It may require JavaScript rendering or sign-in; paste the JD text directly instead."
    )


def extract_jd_from_html(
    raw_html: str,
    source_url: str,
    *,
    canonical_url: str | None = None,
    max_chars: int = DEFAULT_MAX_JD_CHARS,
) -> ExtractedJobDescription:
    """Extracts a structured Job Description from raw HTML using layered extraction."""
    resolved_canonical = canonical_url or canonicalize_job_url(source_url)
    parser = _DomTreeBuilder()
    parser.feed(raw_html)
    parser.close()

    fallback_title, fallback_company, fallback_location = _extract_fallback_metadata(
        parser, resolved_canonical
    )

    # Layer 1: JSON-LD schema.org/JobPosting (cleanest & highest signal)
    posting = _extract_job_posting_from_json_ld(parser.json_ld_blocks)
    if posting:
        sections: list[str] = []
        desc = html_fragment_to_text(str(posting.get("description") or ""))
        if desc:
            sections.append(desc)

        for label, field in (
            ("Responsibilities", "responsibilities"),
            ("Qualifications", "qualifications"),
            ("Skills", "skills"),
            ("Experience Requirements", "experienceRequirements"),
            ("Education Requirements", "educationRequirements"),
        ):
            extra = _extract_json_ld_field_text(posting.get(field))
            if extra and extra.lower() not in desc.lower():
                sections.append(f"{label}\n{extra}")

        combined = _clean_extracted_text("\n\n".join(sections))
        if len(combined) >= MIN_VALID_JD_CHARS:
            org = posting.get("hiringOrganization")
            company = ""
            if isinstance(org, dict):
                company = str(org.get("name") or "").strip()
            elif isinstance(org, str):
                company = org.strip()

            emp_raw = posting.get("employmentType")
            if isinstance(emp_raw, list):
                employment_type = ", ".join(str(x).strip() for x in emp_raw if x)
            else:
                employment_type = str(emp_raw or "").strip()

            title = str(posting.get("title") or "").strip() or fallback_title
            location = _extract_json_ld_location(posting) or fallback_location
            trimmed, was_truncated = _truncate_cleanly(combined, max_chars)
            return ExtractedJobDescription(
                source_url=source_url,
                canonical_url=resolved_canonical,
                title=title,
                company=company or fallback_company,
                location=location,
                employment_type=employment_type,
                description=trimmed,
                extraction_method="JSON-LD (schema.org/JobPosting)",
                truncated=was_truncated,
            )

    # Layer 2: Platform / ATS semantic containers (LinkedIn public markup, Workday, Greenhouse, Lever, Ashby)
    semantic_nodes = _find_nodes(
        parser.root,
        lambda n: n.tag in ("div", "section", "article", "main")
        and bool(SEMANTIC_JD_ATTR_RE.search(n.attr_blob()))
        and not NOISE_ATTR_RE.search(n.attr_blob()),
    )
    best_semantic_text = ""
    best_semantic_method = "Career Page HTML (Semantic)"
    best_semantic_score = -1.0
    for node in semantic_nodes:
        txt = _render_dom_to_text(node, skip_chrome=True)
        score = _score_jd_candidate(node, txt)
        if score > best_semantic_score:
            best_semantic_score = score
            best_semantic_text = txt
            if "show-more-less-html" in node.attr_blob().lower() or "linkedin.com" in resolved_canonical.lower():
                best_semantic_method = "LinkedIn Public Job Markup"

    if len(best_semantic_text) >= MIN_VALID_JD_CHARS:
        trimmed, was_truncated = _truncate_cleanly(best_semantic_text, max_chars)
        return ExtractedJobDescription(
            source_url=source_url,
            canonical_url=resolved_canonical,
            title=fallback_title,
            company=fallback_company,
            location=fallback_location,
            employment_type="",
            description=trimmed,
            extraction_method=best_semantic_method,
            truncated=was_truncated,
        )

    # Layer 3: Heuristic JD block scoring across <main>, <article>, <section>, <div>
    candidates = _find_nodes(
        parser.root,
        lambda n: n.tag in ("main", "article", "section", "div")
        and not NOISE_ATTR_RE.search(n.attr_blob()),
    )
    best_text = ""
    best_score = -1.0
    for node in candidates:
        txt = _render_dom_to_text(node, skip_chrome=True)
        score = _score_jd_candidate(node, txt)
        if score > best_score:
            best_score = score
            best_text = txt

    # Final fallback to whole document body (stripped of chrome)
    if len(best_text) < MIN_VALID_JD_CHARS:
        body_nodes = _find_nodes(parser.root, lambda n: n.tag == "body")
        fallback_root = body_nodes[0] if body_nodes else parser.root
        body_text = _render_dom_to_text(fallback_root, skip_chrome=True)
        if len(body_text) >= MIN_VALID_JD_CHARS and _score_jd_candidate(fallback_root, body_text) >= 6.0:
            best_text = body_text

    if len(best_text) < MIN_VALID_JD_CHARS:
        raise JdExtractionError(_detect_blocked_or_empty_reason(raw_html, parser.page_title))

    # Guard against pages that only rendered an interstitial / CAPTCHA / login prompt
    lower_best = best_text.lower()
    if len(best_text) < 500 and any(marker in lower_best for marker in BLOCKED_PAGE_MARKERS):
        raise JdExtractionError(_detect_blocked_or_empty_reason(raw_html, parser.page_title))

    trimmed, was_truncated = _truncate_cleanly(best_text, max_chars)
    return ExtractedJobDescription(
        source_url=source_url,
        canonical_url=resolved_canonical,
        title=fallback_title,
        company=fallback_company,
        location=fallback_location,
        employment_type="",
        description=trimmed,
        extraction_method="Career Page HTML (Heuristic)",
        truncated=was_truncated,
    )


def extract_jd_from_url(
    url: str,
    *,
    timeout: int = DEFAULT_HTTP_TIMEOUT_SEC,
    max_chars: int = DEFAULT_MAX_JD_CHARS,
    allow_private_hosts: bool = False,
) -> ExtractedJobDescription:
    """Fetches a public job posting URL and extracts a clean, structured Job Description."""
    if not is_http_url(url):
        raise JdExtractionError(f"Not a valid http/https URL: {url}")
    raw_html, final_url = fetch_page_html(
        url, timeout=timeout, allow_private_hosts=allow_private_hosts
    )
    return extract_jd_from_html(
        raw_html,
        source_url=url.strip(),
        canonical_url=final_url,
        max_chars=max_chars,
    )
