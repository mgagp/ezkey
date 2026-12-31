#!/usr/bin/env bash
# Fail when the living posture table diverges from its manifests.
#
# Usage (from repo root):
#   ./scripts/check-doc-version-anchors.sh
#
# Checked: docs/dependency-posture-admin-and-ui.md Version anchors table,
# at major.minor for Spring Boot / SpringDoc / MapStruct and at the Admin UI
# major (TypeScript ~major.minor) granularity. Token boundaries are required,
# so 1.7 does not match 1.7.0 or 1.70.
#
# Not checked here: lockfiles, other living docs (they point at the manifests),
# and major-upgrades registry `current` / `sources.expect` (endoflife-check.py
# owns expect). Dated pass notes, changelogs, ADRs and historical records are
# out of scope. Manifests themselves are never rewritten by this script.
set -euo pipefail

ROOT="${EZKEY_DOC_ANCHOR_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}"

python3 - "$ROOT" <<'PY'
import json
import re
import sys
from pathlib import Path

root = Path(sys.argv[1])
failed = 0


def fail(msg: str) -> None:
    global failed
    print(f"::error::{msg}", file=sys.stderr)
    failed = 1


def ok(msg: str) -> None:
    print(f"OK: {msg}")


def read(rel: str) -> str:
    path = root / rel
    if not path.is_file():
        fail(f"missing file {rel}")
        return ""
    return path.read_text(encoding="utf-8")


def pom_prop(name: str) -> str:
    text = read("pom.xml")
    match = re.search(rf"<{re.escape(name)}>([^<]+)</{re.escape(name)}>", text)
    if not match:
        fail(f"pom.xml has no <{name}>")
        return ""
    return match.group(1).strip()


def json_dep(rel: str, name: str) -> str:
    data = json.loads(read(rel) or "{}")
    for section in ("dependencies", "devDependencies"):
        value = (data.get(section) or {}).get(name)
        if value:
            return str(value)
    fail(f"{rel} has no dependency {name}")
    return ""


def major_of(spec: str) -> str:
    match = re.search(r"(\d+)", spec)
    return match.group(1) if match else ""


def minor_line(spec: str) -> str:
    match = re.search(r"(\d+\.\d+)", spec)
    return match.group(1) if match else ""


def token_re(token: str) -> re.Pattern[str]:
    return re.compile(rf"(?<![0-9A-Za-z.]){re.escape(token)}(?![0-9A-Za-z.])")


def posture_table(text: str) -> str:
    lines = text.splitlines()
    start = None
    for i, line in enumerate(lines):
        if line.startswith("| Layer |"):
            start = i
            break
    if start is None:
        fail("docs/dependency-posture-admin-and-ui.md has no Version anchors table")
        return ""
    rows = []
    for line in lines[start:]:
        if not line.startswith("|"):
            break
        rows.append(line)
    return "\n".join(rows)


def require_token(haystack: str, token: str, label: str) -> None:
    if not token:
        fail(f"empty token for {label}")
        return
    if token_re(token).search(haystack):
        ok(f"posture table has {label}")
    else:
        fail(f"posture table is missing living anchor {label!r} (token {token!r})")


def forbid_token(haystack: str, token: str, label: str) -> None:
    if token_re(token).search(haystack):
        fail(f"posture table still has stale living anchor {label!r} (token {token!r})")
    else:
        ok(f"posture table does not quote stale {label}")


boot = pom_prop("spring-boot.version")
springdoc = pom_prop("springdoc.version")
mapstruct = pom_prop("mapstruct.version")

admin_pkg = "ezkey-admin-ui/package.json"
react_major = major_of(json_dep(admin_pkg, "react"))
vite_major = major_of(json_dep(admin_pkg, "vite"))
ts_minor = minor_line(json_dep(admin_pkg, "typescript"))
tailwind_major = major_of(json_dep(admin_pkg, "tailwindcss"))

boot_line = minor_line(boot)
springdoc_line = minor_line(springdoc)
mapstruct_line = minor_line(mapstruct)
if not boot_line:
    fail(f"spring-boot.version {boot!r} has no major.minor")
if not springdoc_line:
    fail(f"springdoc.version {springdoc!r} has no major.minor")
if not mapstruct_line:
    fail(f"mapstruct.version {mapstruct!r} has no major.minor")

posture = "docs/dependency-posture-admin-and-ui.md"
table = posture_table(read(posture))

require_token(table, boot_line, f"Spring Boot {boot_line}")
require_token(table, springdoc_line, f"SpringDoc {springdoc_line}")
require_token(table, mapstruct_line, f"MapStruct {mapstruct_line}")
require_token(
    table,
    f"React {react_major}, Vite {vite_major}, TypeScript ~{ts_minor}, Tailwind {tailwind_major}",
    "Admin UI toolchain majors",
)

# Stale tokens that previously lived in this table. Token boundaries keep
# 4.2 from matching 4.2.1 and 1.7 from matching 1.7.0.
forbid_token(table, "4.1.1", "Spring Boot 4.1.1")
forbid_token(table, "4.1", "Spring Boot 4.1")
forbid_token(table, "3.0.3", "SpringDoc 3.0.3")
forbid_token(table, "3.0", "SpringDoc 3.0")
forbid_token(table, "1.6.3", "MapStruct 1.6.3")
forbid_token(table, "1.6", "MapStruct 1.6")
forbid_token(table, "Vite 7", "Vite 7")
forbid_token(table, "TypeScript ~5.9", "TypeScript ~5.9")

if failed:
    print("Doc version anchor check FAILED", file=sys.stderr)
    sys.exit(1)
print("Doc version anchor check passed")
PY
