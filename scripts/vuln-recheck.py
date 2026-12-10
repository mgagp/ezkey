#!/usr/bin/env python3
# Copyright (c) 2026 Ezkey. SPDX-License-Identifier: Apache-2.0
"""Recheck the vulnerability register.

Stdlib only. Reads product-docs/global/hygiene/vulnerability-register.yaml.

No token:
  poll npm, Maven Central and RubyGems for each trigger;
  flag a due next_recheck date;
  flag a realized trigger on wait_upstream, dismissed or not_used;
  fetch the public Scorecard Vulnerabilities list (the total only).

With VULN_RECHECK_TOKEN (never GITHUB_TOKEN):
  compare open Dependabot alerts with the register (missing alert = finding);
  classify every GHSA Scorecard cites and print BLOCKING GHSA: n / total.
  n greater than 0 is informational. It does not fail the run by itself.
  The token needs Dependabot alerts: read. A 401 or 403 is a finding.

Exit 0 when nothing is actionable. Exit 1 when something is. Exit 2 on a
broken register or bad usage.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, datetime, timezone
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_REGISTER = REPO_ROOT / "product-docs/global/hygiene/vulnerability-register.yaml"
USER_AGENT = "ezkey-vuln-recheck"
SCORECARD_URL = "https://api.securityscorecards.dev/projects/github.com/mgagp/ezkey"
GHSA_RE = re.compile(r"GHSA-[0-9a-z]{4}-[0-9a-z]{4}-[0-9a-z]{4}")
REVISIT_DATE_RE = re.compile(r"revisit\s+(\d{4}-\d{2}-\d{2})")
ALERT_STATES = ("open", "dismissed", "fixed", "auto_dismissed")
DISPOSITIONS = {"wait_upstream", "fix_underway", "dismissed", "not_used"}
REALIZED_FAILS = {"wait_upstream", "dismissed", "not_used"}
OWNERS = {"Hygiene pass", "Security review"}
ECOSYSTEMS = {"npm", "maven", "rubygems"}

Finding = tuple[str, str]  # (kind, line) kind is ACTION or NOTE


class RegisterError(Exception):
    """The register file is not usable."""


# --- restricted YAML (the register's shape only) ---


def _split_kv(text: str) -> tuple[str, str]:
    if text.startswith(("'", '"')):
        raise RegisterError(f"key must be unquoted: {text}")
    if ": " in text:
        key, rest = text.split(": ", 1)
        return key.strip(), rest.strip()
    if text.endswith(":"):
        return text[:-1].strip(), ""
    raise RegisterError(f"expected key: value, got {text}")


def _parse_scalar(text: str) -> Any:
    if (text.startswith('"') and text.endswith('"')) or (
        text.startswith("'") and text.endswith("'")
    ):
        return text[1:-1]
    if text in ("true", "false"):
        return text == "true"
    if text in ("null", "~"):
        return None
    if text.startswith("[") and text.endswith("]"):
        return _parse_flow(text[1:-1])
    if re.fullmatch(r"-?\d+", text):
        return int(text)
    return text


def _parse_flow(body: str) -> list[Any]:
    if not body.strip():
        return []
    items: list[str] = []
    current: list[str] = []
    quote: str | None = None
    for char in body:
        if quote:
            current.append(char)
            if char == quote:
                quote = None
            continue
        if char in ("'", '"'):
            quote = char
            current.append(char)
            continue
        if char == ",":
            items.append("".join(current).strip())
            current = []
            continue
        current.append(char)
    tail = "".join(current).strip()
    if tail:
        items.append(tail)
    return [_parse_scalar(item) for item in items]


def parse_register_yaml(text: str) -> dict[str, Any]:
    """Parse the register. Comments and blank lines are ignored."""
    lines: list[tuple[int, str]] = []
    for raw in text.splitlines():
        stripped = raw.strip()
        if not stripped or stripped.startswith("#"):
            continue
        lines.append((len(raw) - len(raw.lstrip(" ")), stripped))

    def parse_block(index: int) -> tuple[Any, int]:
        if index >= len(lines):
            return {}, index
        if lines[index][1].startswith("- "):
            return parse_list(index, lines[index][0])
        return parse_map(index, lines[index][0])

    def parse_map(index: int, indent: int) -> tuple[dict[str, Any], int]:
        result: dict[str, Any] = {}
        while (
            index < len(lines)
            and lines[index][0] == indent
            and not lines[index][1].startswith("- ")
        ):
            key, rest = _split_kv(lines[index][1])
            index += 1
            if rest == "":
                if index < len(lines) and lines[index][0] > indent:
                    child, index = parse_block(index)
                    result[key] = child
                else:
                    result[key] = None
            else:
                result[key] = _parse_scalar(rest)
        return result, index

    def parse_list(index: int, indent: int) -> tuple[list[Any], int]:
        result: list[Any] = []
        while (
            index < len(lines)
            and lines[index][0] == indent
            and lines[index][1].startswith("- ")
        ):
            item = lines[index][1][2:]
            index += 1
            if item == "":
                child, index = parse_block(index)
                result.append(child)
                continue
            if re.match(r"^[A-Za-z0-9_]+:", item):
                node, index = _list_item(item, index, indent)
                result.append(node)
                continue
            result.append(_parse_scalar(item))
        return result, index

    def _list_item(first: str, index: int, list_indent: int) -> tuple[dict[str, Any], int]:
        key, rest = _split_kv(first)
        node: dict[str, Any] = {}
        if rest == "":
            if index < len(lines) and lines[index][0] > list_indent:
                child, index = parse_block(index)
                node[key] = child
            else:
                node[key] = None
        else:
            node[key] = _parse_scalar(rest)
        while index < len(lines) and lines[index][0] > list_indent:
            if lines[index][1].startswith("- "):
                break
            key_indent = lines[index][0]
            key2, rest2 = _split_kv(lines[index][1])
            index += 1
            if rest2 == "":
                if index < len(lines) and lines[index][0] > key_indent:
                    child, index = parse_block(index)
                    node[key2] = child
                else:
                    node[key2] = None
            else:
                node[key2] = _parse_scalar(rest2)
        return node, index

    parsed, index = parse_map(0, lines[0][0] if lines else 0)
    if index != len(lines):
        raise RegisterError(f"unparsed register content near: {lines[index][1]}")
    if not isinstance(parsed, dict):
        raise RegisterError("register root must be a mapping")
    return parsed


# --- versions ---


class Interval:
    def __init__(
        self,
        lower: tuple[int, ...] | None,
        lower_inclusive: bool,
        upper: tuple[int, ...] | None,
        upper_inclusive: bool,
    ) -> None:
        self.lower = lower
        self.lower_inclusive = lower_inclusive
        self.upper = upper
        self.upper_inclusive = upper_inclusive

    def contains(self, version: tuple[int, ...]) -> bool:
        if self.lower is not None:
            cmp = _cmp_ver(version, self.lower)
            if cmp < 0 or (cmp == 0 and not self.lower_inclusive):
                return False
        if self.upper is not None:
            cmp = _cmp_ver(version, self.upper)
            if cmp > 0 or (cmp == 0 and not self.upper_inclusive):
                return False
        return True

    def overlaps(self, other: Interval) -> bool:
        return _intervals_overlap(self, other)


def _cmp_ver(left: tuple[int, ...], right: tuple[int, ...]) -> int:
    width = max(len(left), len(right))
    a = left + (0,) * (width - len(left))
    b = right + (0,) * (width - len(right))
    if a < b:
        return -1
    if a > b:
        return 1
    return 0


def _intervals_overlap(left: Interval, right: Interval) -> bool:
    """True when two half-open-or-closed ranges share a version."""

    def lower_beats_upper(low: Interval, high: Interval) -> bool:
        if low.lower is None or high.upper is None:
            return False
        cmp = _cmp_ver(low.lower, high.upper)
        if cmp > 0:
            return True
        if cmp < 0:
            return False
        return not (low.lower_inclusive and high.upper_inclusive)

    return not (
        lower_beats_upper(left, right) or lower_beats_upper(right, left)
    )


def _parse_version(text: str) -> tuple[int, ...] | None:
    if not re.fullmatch(r"\d+(?:\.\d+)*", text):
        return None
    return tuple(int(part) for part in text.split("."))


def _bump(version: tuple[int, ...], index: int) -> tuple[int, ...]:
    parts = list(version[: index + 1])
    while len(parts) <= index:
        parts.append(0)
    parts[index] += 1
    return tuple(parts)


def _caret(version: tuple[int, ...]) -> Interval:
    if not version or version[0] > 0:
        upper = _bump(version, 0)
    elif len(version) > 1 and version[1] > 0:
        upper = _bump(version, 1)
    elif len(version) > 2:
        upper = _bump(version, 2)
    else:
        upper = _bump(version, 0)
    return Interval(version, True, upper, False)


def _one_comparator(text: str) -> Interval:
    for op, inclusive, is_lower in (
        (">=", True, True),
        ("<=", True, False),
        (">", False, True),
        ("<", False, False),
        ("=", True, None),
    ):
        if text.startswith(op):
            version = _parse_version(text[len(op) :].strip())
            if version is None:
                raise RegisterError(f"bad version in {text}")
            if op == "=":
                return Interval(version, True, version, True)
            if is_lower:
                return Interval(version, inclusive, None, False)
            return Interval(None, False, version, inclusive)
    if text.startswith("^"):
        version = _parse_version(text[1:].strip())
        if version is None:
            raise RegisterError(f"bad caret in {text}")
        return _caret(version)
    if text.startswith("~"):
        version = _parse_version(text[1:].strip())
        if version is None:
            raise RegisterError(f"bad tilde in {text}")
        index = 1 if len(version) > 1 else 0
        return Interval(version, True, _bump(version, index), False)
    version = _parse_version(text)
    if version is None:
        raise RegisterError(f"bad version spec: {text}")
    return Interval(version, True, version, True)


def _intersect(left: Interval, right: Interval) -> Interval | None:
    if not left.overlaps(right):
        return None

    def pick_lower() -> tuple[tuple[int, ...] | None, bool]:
        if left.lower is None:
            return right.lower, right.lower_inclusive
        if right.lower is None:
            return left.lower, left.lower_inclusive
        cmp = _cmp_ver(left.lower, right.lower)
        if cmp > 0 or (cmp == 0 and not left.lower_inclusive):
            return left.lower, left.lower_inclusive
        if cmp < 0 or (cmp == 0 and not right.lower_inclusive):
            return right.lower, right.lower_inclusive
        return left.lower, left.lower_inclusive and right.lower_inclusive

    def pick_upper() -> tuple[tuple[int, ...] | None, bool]:
        if left.upper is None:
            return right.upper, right.upper_inclusive
        if right.upper is None:
            return left.upper, left.upper_inclusive
        cmp = _cmp_ver(left.upper, right.upper)
        if cmp < 0 or (cmp == 0 and not left.upper_inclusive):
            return left.upper, left.upper_inclusive
        if cmp > 0 or (cmp == 0 and not right.upper_inclusive):
            return right.upper, right.upper_inclusive
        return left.upper, left.upper_inclusive and right.upper_inclusive

    low, low_in = pick_lower()
    high, high_in = pick_upper()
    merged = Interval(low, low_in, high, high_in)
    if low is not None and high is not None:
        cmp = _cmp_ver(low, high)
        if cmp > 0 or (cmp == 0 and not (low_in and high_in)):
            return None
    return merged


def spec_intervals(spec: str) -> list[Interval]:
    """npm/Maven-style range. Alternatives (`||`) are a union."""
    intervals: list[Interval] = []
    for alternative in spec.split("||"):
        parts = alternative.split()
        if not parts:
            continue
        current = _one_comparator(parts[0])
        empty = False
        for part in parts[1:]:
            nxt = _intersect(current, _one_comparator(part))
            if nxt is None:
                empty = True
                break
            current = nxt
        if not empty:
            intervals.append(current)
    if not intervals:
        raise RegisterError(f"empty version spec: {spec}")
    return intervals


def version_satisfies(spec: str, version: str) -> bool:
    parsed = _parse_version(version)
    if parsed is None:
        return False
    return any(interval.contains(parsed) for interval in spec_intervals(spec))


def spec_admits(declared: str, admits: str) -> bool:
    """True when some version satisfies both ranges."""
    try:
        left = spec_intervals(declared)
        right = spec_intervals(admits)
    except RegisterError:
        return False
    return any(a.overlaps(b) for a in left for b in right)


def is_stable(version: str) -> bool:
    return _parse_version(version) is not None


# --- register model ---


def _as_date(value: Any, label: str) -> date:
    if not isinstance(value, str):
        raise RegisterError(f"{label} must be a YYYY-MM-DD string")
    try:
        return date.fromisoformat(value)
    except ValueError as exc:
        raise RegisterError(f"{label} is not a date: {value}") from exc


def load_model(data: dict[str, Any]) -> dict[str, Any]:
    groups = data.get("groups")
    scorecard = data.get("scorecard_218")
    if not isinstance(groups, list) or not groups:
        raise RegisterError("groups must be a non-empty list")
    if not isinstance(scorecard, dict):
        raise RegisterError("scorecard_218 mapping is required")
    if scorecard.get("owner_go") is not True:
        raise RegisterError("scorecard_218.owner_go must be true")
    if scorecard.get("auto_dismissed_satisfies") is not False:
        raise RegisterError("scorecard_218.auto_dismissed_satisfies must be false")
    if scorecard.get("scope_label_is_proof") is not False:
        raise RegisterError("scorecard_218.scope_label_is_proof must be false")
    seen: set[int] = set()
    normalized: list[dict[str, Any]] = []
    for group in groups:
        if not isinstance(group, dict):
            raise RegisterError("each group must be a mapping")
        gid = group.get("id")
        for field in (
            "id",
            "alerts",
            "package",
            "ecosystem",
            "manifest",
            "relationship",
            "parent_chain",
            "scope",
            "shipped",
            "shipped_evidence",
            "disposition",
            "owner",
            "next_recheck",
        ):
            if field not in group:
                raise RegisterError(f"{gid}: missing {field}")
        alerts = group["alerts"]
        if not isinstance(alerts, list) or not all(isinstance(n, int) for n in alerts):
            raise RegisterError(f"{gid}: alerts must be a list of numbers")
        for number in alerts:
            if number in seen:
                raise RegisterError(f"alert {number} is in more than one group")
            seen.add(number)
        if group["ecosystem"] not in ECOSYSTEMS:
            raise RegisterError(f"{gid}: unknown ecosystem")
        if group["disposition"] not in DISPOSITIONS:
            raise RegisterError(f"{gid}: unknown disposition")
        if group["owner"] not in OWNERS:
            raise RegisterError(f"{gid}: owner must be a function name")
        if not isinstance(group["shipped"], bool):
            raise RegisterError(f"{gid}: shipped must be true or false")
        if group["disposition"] == "not_used" and not group.get("proof"):
            raise RegisterError(f"{gid}: not_used requires proof")
        triggers = group.get("triggers") or []
        if not isinstance(triggers, list):
            raise RegisterError(f"{gid}: triggers must be a list")
        for trigger in triggers:
            if not isinstance(trigger, dict):
                raise RegisterError(f"{gid}: trigger must be a mapping")
            for field in ("ecosystem", "package", "version"):
                if not trigger.get(field):
                    raise RegisterError(f"{gid}: trigger missing {field}")
            if trigger["ecosystem"] not in ECOSYSTEMS:
                raise RegisterError(f"{gid}: bad trigger ecosystem")
            spec_intervals(str(trigger["version"]))
            depends = trigger.get("depends_on")
            if depends:
                if trigger["ecosystem"] != "npm":
                    raise RegisterError(f"{gid}: depends_on is npm-only")
                if not isinstance(depends, dict) or not depends.get("package") or not depends.get(
                    "admits"
                ):
                    raise RegisterError(f"{gid}: depends_on needs package and admits")
                spec_intervals(str(depends["admits"]))
        normalized.append(group)
    return {"groups": normalized, "scorecard_218": scorecard, "alerts": seen}


# --- network ---


def _fetch(url: str, headers: dict[str, str] | None = None) -> tuple[bytes, str | None]:
    req_headers = {"User-Agent": USER_AGENT, "Accept": "application/json"}
    if headers:
        req_headers.update(headers)
    request = urllib.request.Request(url, headers=req_headers)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:  # noqa: S310
            body = response.read(30_000_000 + 1)
            if len(body) > 30_000_000:
                raise RuntimeError(f"response too large: {url}")
            return body, response.headers.get("Link")
    except urllib.error.HTTPError as exc:
        raise RuntimeError(f"HTTP {exc.code} for {url}") from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"request failed for {url}: {exc.reason}") from exc


def fetch_npm(package: str) -> dict[str, dict[str, str]]:
    quoted = urllib.parse.quote(package, safe="")
    body, _link = _fetch(f"https://registry.npmjs.org/{quoted}")
    document = json.loads(body.decode("utf-8"))
    found: dict[str, dict[str, str]] = {}
    for version, info in (document.get("versions") or {}).items():
        if not is_stable(version) or not isinstance(info, dict):
            continue
        deps = info.get("dependencies") or {}
        found[version] = {str(k): str(v) for k, v in deps.items()}
    return found


def versions_from_maven_metadata(text: str) -> dict[str, dict[str, str]]:
    """Stable <version> entries. Snapshots and other pre-releases are dropped."""
    found: dict[str, dict[str, str]] = {}
    for match in re.finditer(r"<version>([^<]+)</version>", text):
        version = match.group(1).strip()
        if is_stable(version):
            found[version] = {}
    return found


def fetch_maven(coordinate: str) -> dict[str, dict[str, str]]:
    if coordinate.count(":") != 1:
        raise RuntimeError(f"maven coordinate must be group:artifact, got {coordinate}")
    group, artifact = coordinate.split(":", 1)
    path = "/".join(group.split("."))
    url = f"https://repo1.maven.org/maven2/{path}/{artifact}/maven-metadata.xml"
    body, _link = _fetch(url, {"Accept": "application/xml"})
    return versions_from_maven_metadata(body.decode("utf-8", errors="replace"))


def fetch_rubygems(gem: str) -> dict[str, dict[str, str]]:
    quoted = urllib.parse.quote(gem, safe="")
    body, _link = _fetch(f"https://rubygems.org/api/v1/versions/{quoted}.json")
    document = json.loads(body.decode("utf-8"))
    found: dict[str, dict[str, str]] = {}
    if isinstance(document, list):
        for row in document:
            if isinstance(row, dict) and is_stable(str(row.get("number", ""))):
                found[str(row["number"])] = {}
    return found


def fetch_versions(ecosystem: str, package: str) -> dict[str, dict[str, str]]:
    if ecosystem == "npm":
        return fetch_npm(package)
    if ecosystem == "maven":
        return fetch_maven(package)
    if ecosystem == "rubygems":
        return fetch_rubygems(package)
    raise RuntimeError(f"unknown ecosystem {ecosystem}")


def trigger_realized(trigger: dict[str, Any], versions: dict[str, dict[str, str]]) -> str | None:
    """Return the published version that realizes the trigger, if any."""
    depends = trigger.get("depends_on") or {}
    for version, deps in versions.items():
        if not version_satisfies(str(trigger["version"]), version):
            continue
        if not depends:
            return version
        declared = deps.get(str(depends["package"]))
        if declared and spec_admits(declared, str(depends["admits"])):
            return version
    return None


# --- Scorecard #218 ---


def fetch_scorecard() -> dict[str, Any]:
    body, _link = _fetch(SCORECARD_URL)
    document = json.loads(body.decode("utf-8"))
    ghsas: list[str] = []
    for check in document.get("checks") or []:
        if check.get("name") != "Vulnerabilities":
            continue
        for detail in check.get("details") or []:
            text = detail if isinstance(detail, str) else json.dumps(detail)
            ghsas.extend(GHSA_RE.findall(text))
    # Preserve order, drop duplicates.
    seen: set[str] = set()
    unique = []
    for ghsa in ghsas:
        if ghsa not in seen:
            seen.add(ghsa)
            unique.append(ghsa)
    scorecard = document.get("scorecard") or {}
    repo = document.get("repo") or {}
    return {
        "ghsas": unique,
        "checker_sha": scorecard.get("commit") or "",
        "repo_sha": repo.get("commit") or "",
    }


def _revisit_date(comment: str) -> date | None:
    match = REVISIT_DATE_RE.search(comment or "")
    if not match:
        return None
    return date.fromisoformat(match.group(1))


def _open_deadline(alert: dict[str, Any], groups: list[dict[str, Any]], today: date) -> bool:
    """An open alert passes when the register records a deadline that has not passed."""
    number = alert.get("number")
    ghsa = alert.get("ghsa")
    for group in groups:
        deadline = group["_deadline"]
        listed = number in group["alerts"] or (
            ghsa and ghsa in (group.get("ghsas") or [])
        )
        if listed and deadline >= today and group["shipped"] is False:
            evidence = str(group.get("shipped_evidence") or "").strip()
            if evidence:
                return True
    return False


def _not_shipped(ghsa: str, groups: list[dict[str, Any]]) -> bool:
    """(b). Scope labels are ignored. No register row means not proven."""
    rows = [group for group in groups if ghsa in (group.get("ghsas") or [])]
    if not rows:
        return False
    for group in rows:
        if group["shipped"] is not False:
            return False
        if not str(group.get("shipped_evidence") or "").strip():
            return False
    return True


def _alert_ok(
    alert: dict[str, Any],
    groups: list[dict[str, Any]],
    today: date,
    auto_ok: bool,
) -> bool:
    state = alert.get("state")
    if state == "fixed":
        return True
    if state == "auto_dismissed":
        return auto_ok
    if state == "dismissed":
        return _revisit_date(str(alert.get("comment") or "")) is not None
    if state == "open":
        return _open_deadline(alert, groups, today)
    return False


def blocking_ghsas(
    cited: list[str],
    alerts: list[dict[str, Any]],
    groups: list[dict[str, Any]],
    today: date,
    auto_ok: bool,
) -> list[str]:
    """GHSAs that block a won't-fix proposal for Scorecard #218."""
    by_ghsa: dict[str, list[dict[str, Any]]] = {}
    for alert in alerts:
        by_ghsa.setdefault(str(alert.get("ghsa")), []).append(alert)
    blocking: list[str] = []
    for ghsa in cited:
        rows = by_ghsa.get(ghsa) or []
        if not rows or not all(_alert_ok(row, groups, today, auto_ok) for row in rows):
            blocking.append(ghsa)
            continue
        if not _not_shipped(ghsa, groups):
            blocking.append(ghsa)
    return blocking


def fetch_alerts(token: str, repository: str) -> list[dict[str, Any]]:
    found: list[dict[str, Any]] = []
    headers = {
        "Authorization": f"Bearer {token}",
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    for state in ALERT_STATES:
        url: str | None = (
            "https://api.github.com/repos/"
            f"{repository}/dependabot/alerts?state={state}&per_page=100"
        )
        while url:
            body, link = _fetch(url, headers)
            page = json.loads(body.decode("utf-8"))
            if not isinstance(page, list):
                raise RuntimeError(f"unexpected alerts payload for state {state}")
            for row in page:
                vuln = row.get("security_vulnerability") or {}
                advisory = row.get("security_advisory") or {}
                dependency = row.get("dependency") or {}
                package = (dependency.get("package") or {}).get("name")
                found.append(
                    {
                        "number": row.get("number"),
                        "state": row.get("state"),
                        "ghsa": advisory.get("ghsa_id") or "",
                        "comment": row.get("dismissed_comment") or "",
                        "package": package or vuln.get("package", {}).get("name"),
                    }
                )
            url = _next_link(link)
    return found


def _next_link(header: str | None) -> str | None:
    if not header:
        return None
    for part in header.split(","):
        if 'rel="next"' not in part:
            continue
        url = part.split(";", 1)[0].strip()
        if url.startswith("<") and url.endswith(">"):
            return url[1:-1]
    return None


# --- report ---


def _prepare(groups: list[dict[str, Any]]) -> None:
    for group in groups:
        group["_deadline"] = _as_date(group["next_recheck"], f"{group['id']} next_recheck")


def evaluate(
    model: dict[str, Any],
    today: date,
    versions_for: Any,
    scorecard: dict[str, Any] | None,
    alerts: list[dict[str, Any]] | None,
    alerts_error: str | None,
) -> tuple[list[Finding], str]:
    groups: list[dict[str, Any]] = model["groups"]
    _prepare(groups)
    findings: list[Finding] = []
    for group in groups:
        if group["_deadline"] <= today:
            findings.append(
                (
                    "ACTION",
                    f"{group['id']}: next_recheck {group['next_recheck']} is due",
                )
            )
        for trigger in group.get("triggers") or []:
            key = (str(trigger["ecosystem"]), str(trigger["package"]))
            try:
                versions = versions_for(key[0], key[1])
            except Exception as exc:  # noqa: BLE001 — one registry failure is a finding
                findings.append(("ACTION", f"{group['id']}: could not poll {key[0]} {key[1]}: {exc}"))
                continue
            realized = trigger_realized(trigger, versions)
            if not realized:
                continue
            depends = trigger.get("depends_on") or {}
            detail = f"{key[0]} {key[1]} {trigger['version']} published {realized}"
            if depends:
                detail += f", depends on {depends['package']} admitting {depends['admits']}"
            if group["disposition"] in REALIZED_FAILS:
                findings.append(
                    (
                        "ACTION",
                        f"{group['id']}: trigger realized ({detail}); "
                        f"disposition {group['disposition']}",
                    )
                )
            else:
                findings.append(
                    (
                        "NOTE",
                        f"{group['id']}: trigger realized ({detail}); "
                        f"disposition {group['disposition']} (not a new finding)",
                    )
                )

    blocking_line = "BLOCKING GHSA: skipped / unknown"
    if scorecard is None:
        blocking_line = "BLOCKING GHSA: skipped / unknown"
    else:
        total = len(scorecard["ghsas"])
        sha = scorecard.get("checker_sha") or "unknown"
        if alerts is None:
            blocking_line = (
                f"BLOCKING GHSA: skipped / {total}\n"
                f"Scorecard SHA: {sha} (alert classification needs VULN_RECHECK_TOKEN; "
                "not a failure)"
            )
        else:
            auto_ok = bool(model["scorecard_218"].get("auto_dismissed_satisfies"))
            blocking = blocking_ghsas(scorecard["ghsas"], alerts, groups, today, auto_ok)
            blocking_line = (
                f"BLOCKING GHSA: {len(blocking)} / {total}\n"
                f"Scorecard SHA: {sha} (informational, not a failure; owner go still required)"
            )
    if alerts_error:
        findings.append(("ACTION", alerts_error))
    elif alerts is not None:
        registered = model["alerts"]
        open_numbers = sorted(
            {
                int(row["number"])
                for row in alerts
                if row.get("state") == "open" and isinstance(row.get("number"), int)
            }
        )
        missing = [number for number in open_numbers if number not in registered]
        if missing:
            shown = ", ".join(f"#{number}" for number in missing[:30])
            extra = "" if len(missing) <= 30 else f" (+{len(missing) - 30} more)"
            findings.append(("ACTION", f"unregistered open alert {shown}{extra}"))
        else:
            findings.append(("NOTE", f"{len(open_numbers)} open alerts, all in the register"))
    else:
        findings.append(("NOTE", "alert comparison skipped: VULN_RECHECK_TOKEN unset"))
    return findings, blocking_line


def render(today: date, findings: list[Finding], blocking_line: str) -> str:
    actions = [line for kind, line in findings if kind == "ACTION"]
    notes = [line for kind, line in findings if kind == "NOTE"]
    parts = [f"vulnerability recheck {today.isoformat()}", ""]
    if actions:
        parts.append("ACTION")
        parts.extend(f"- {line}" for line in actions)
        parts.append("")
    if notes:
        parts.append("NOTE")
        parts.extend(f"- {line}" for line in notes)
        parts.append("")
    parts.append(blocking_line)
    parts.append("")
    if actions:
        parts.append(f"result: {len(actions)} actionable")
    else:
        parts.append("result: nothing actionable")
    return "\n".join(parts) + "\n"


# --- self-test ---


def _self_test() -> None:
    assert version_satisfies(">=13.2.0", "13.2.0")
    assert not version_satisfies(">=13.2.0", "13.1.0")
    assert spec_admits("^8.0.2", ">=8.0.2")
    assert spec_admits("^8.0.0", ">=8.1.0")
    assert not spec_admits("^6.1.0", ">=8.1.0")
    assert not spec_admits("^7.0.0", ">=8.1.0")
    assert spec_admits("14.0.9", ">=14.0.6")
    assert not spec_admits("6.3.0", ">=7.0.0")
    assert not spec_admits("^5.1.0", ">=7.0.0")
    assert not spec_admits("^13.0.6", ">=14.0.6")
    assert REVISIT_DATE_RE.search("revisit 2027-02-08")
    assert not REVISIT_DATE_RE.search("reassess by 2027-02-11")
    assert not REVISIT_DATE_RE.search("Re-evaluate 2027-01-11")
    parsed = versions_from_maven_metadata(
        "<versions><version>3.18.0</version><version>3.19.0-SNAPSHOT</version></versions>"
    )
    assert list(parsed) == ["3.18.0"]

    text = DEFAULT_REGISTER.read_text(encoding="utf-8")
    model = load_model(parse_register_yaml(text))
    by_id = {group["id"]: group for group in model["groups"]}
    css = by_id["mobile-css-what-344"]
    assert css["disposition"] == "dismissed"
    assert css["github_reason"] == "not_used"
    assert css["next_recheck"] == "2027-02-08"
    assert "fe13b976" in css["proof"] and "2e9712e8" in css["proof"]
    assert "bd4784cf" in css["proof"]
    assert css["alerts"] == [344, 345, 346]
    assert model["scorecard_218"]["auto_dismissed_satisfies"] is False
    assert model["scorecard_218"]["owner_go"] is True

    today = date(2026, 12, 10)
    groups = [
        {
            "id": "known",
            "alerts": [1],
            "ghsas": ["GHSA-aaaa-bbbb-cccc"],
            "shipped": False,
            "shipped_evidence": "release sourcemap",
            "disposition": "wait_upstream",
            "next_recheck": "2027-01-01",
            "_deadline": date(2027, 1, 1),
        }
    ]
    alerts = [
        {
            "number": 1,
            "ghsa": "GHSA-aaaa-bbbb-cccc",
            "state": "open",
            "comment": "",
        }
    ]
    assert blocking_ghsas(["GHSA-aaaa-bbbb-cccc"], alerts, groups, today, False) == []
    auto = [
        {
            "number": 9,
            "ghsa": "GHSA-aaaa-bbbb-cccc",
            "state": "auto_dismissed",
            "comment": "",
        }
    ]
    assert blocking_ghsas(["GHSA-aaaa-bbbb-cccc"], auto, groups, today, False) == [
        "GHSA-aaaa-bbbb-cccc"
    ]
    stale = [
        {
            "number": 3,
            "ghsa": "GHSA-dddd-eeee-ffff",
            "state": "dismissed",
            "comment": "reassess by 2027-02-11",
        }
    ]
    blocked = blocking_ghsas(["GHSA-dddd-eeee-ffff"], stale, groups, today, False)
    assert blocked == ["GHSA-dddd-eeee-ffff"]
    # n > 0 is not a finding by itself.
    findings, line = evaluate(
        {"groups": [], "scorecard_218": model["scorecard_218"], "alerts": set()},
        today,
        lambda _e, _p: {},
        {"ghsas": ["GHSA-dddd-eeee-ffff"], "checker_sha": "abc"},
        stale,
        None,
    )
    assert line.startswith("BLOCKING GHSA: 1 / 1")
    assert not any(kind == "ACTION" and "BLOCKING" in text for kind, text in findings)
    print("self-test ok")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Recheck the vulnerability register")
    parser.add_argument("--register", type=Path, default=DEFAULT_REGISTER)
    parser.add_argument("--summary", type=Path, help="also write the report here")
    parser.add_argument("--today", help="UTC date YYYY-MM-DD (default: today)")
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument(
        "--repository",
        default=os.environ.get("GITHUB_REPOSITORY", "mgagp/ezkey"),
    )
    args = parser.parse_args(argv)
    if args.self_test:
        _self_test()
        return 0
    today = (
        date.fromisoformat(args.today)
        if args.today
        else datetime.now(timezone.utc).date()
    )
    try:
        model = load_model(parse_register_yaml(args.register.read_text(encoding="utf-8")))
    except (OSError, RegisterError, json.JSONDecodeError) as exc:
        print(f"register: {exc}", file=sys.stderr)
        return 2

    cache: dict[tuple[str, str], dict[str, dict[str, str]]] = {}

    def versions_for(ecosystem: str, package: str) -> dict[str, dict[str, str]]:
        key = (ecosystem, package)
        if key not in cache:
            cache[key] = fetch_versions(ecosystem, package)
        return cache[key]

    scorecard: dict[str, Any] | None
    try:
        scorecard = fetch_scorecard()
    except Exception as exc:  # noqa: BLE001
        scorecard = None
        scorecard_error = str(exc)
    else:
        scorecard_error = None

    token = os.environ.get("VULN_RECHECK_TOKEN", "").strip()
    alerts: list[dict[str, Any]] | None = None
    alerts_error: str | None = None
    if token:
        try:
            alerts = fetch_alerts(token, args.repository)
        except RuntimeError as exc:
            message = str(exc)
            if "HTTP 401" in message or "HTTP 403" in message:
                alerts_error = (
                    "VULN_RECHECK_TOKEN cannot read Dependabot alerts "
                    f"({message}). It needs fine-grained Dependabot alerts: read "
                    f"on {args.repository}."
                )
            else:
                alerts_error = f"Dependabot alerts: {message}"
    findings, blocking_line = evaluate(
        model, today, versions_for, scorecard, alerts, alerts_error
    )
    if scorecard is None and scorecard_error:
        findings.insert(0, ("ACTION", f"Scorecard list: {scorecard_error}"))
        blocking_line = "BLOCKING GHSA: skipped / unknown"
    report = render(today, findings, blocking_line)
    sys.stdout.write(report)
    if args.summary:
        args.summary.write_text(report, encoding="utf-8")
    actionable = any(kind == "ACTION" for kind, _line in findings)
    return 1 if actionable else 0


if __name__ == "__main__":
    sys.exit(main())
