#!/usr/bin/env bash
# Fail when the living posture table diverges from its manifests.
#
# Usage (from repo root):
#   ./scripts/check-doc-version-anchors.sh
#
# Checked: docs/dependency-posture-admin-and-ui.md Version anchors table.
# Each row is bound to its own Layer / source-of-truth cell (exactly one row may
# match either) and compared only with that row's manifest value, at major.minor for Spring Boot / SpringDoc /
# MapStruct and at the Admin UI major (TypeScript ~major.minor) granularity.
# Token boundaries are required, so 1.7 does not match 1.7.0 or 1.70.
# Pre-release manifest or table values (for example 1.7-RC1) fail.
# Maven properties ignore XML comments, fail when duplicated and must be a whole
# MAJOR.MINOR.PATCH value.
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


def strip_xml_comments(text: str) -> str:
    return re.sub(r"<!--.*?-->", "", text, flags=re.S)


def pom_prop(name: str) -> str:
    text = strip_xml_comments(read("pom.xml"))
    matches = re.findall(rf"<{re.escape(name)}>([^<]+)</{re.escape(name)}>", text)
    if not matches:
        fail(f"pom.xml has no <{name}>")
        return ""
    if len(matches) > 1:
        fail(f"pom.xml has duplicate <{name}> ({len(matches)} occurrences)")
        return ""
    return matches[0].strip()


def json_dep(rel: str, name: str) -> str:
    data = json.loads(read(rel) or "{}")
    for section in ("dependencies", "devDependencies"):
        value = (data.get(section) or {}).get(name)
        if value:
            return str(value)
    fail(f"{rel} has no dependency {name}")
    return ""


def is_prerelease(spec: str) -> bool:
    core = spec.strip().lstrip("^~>=<")
    return bool(re.search(r"(?i)(?:^|[0-9])[-+]|(?:RC|SNAPSHOT|MILESTONE|ALPHA|BETA)", core))


def release_core(spec: str, label: str) -> str:
    if is_prerelease(spec):
        fail(f"{label} is a pre-release value {spec!r}")
        return ""
    return spec.strip().lstrip("^~>=<")


def major_of(spec: str, label: str) -> str:
    core = release_core(spec, label)
    match = re.match(r"(\d+)", core)
    if not match:
        fail(f"{label} has no major in {spec!r}")
        return ""
    return match.group(1)


def minor_line(spec: str, label: str) -> str:
    core = release_core(spec, label)
    match = re.match(r"(\d+\.\d+)", core)
    if not match:
        fail(f"{label} has no major.minor in {spec!r}")
        return ""
    return match.group(1)


def maven_line(spec: str, label: str) -> str:
    if is_prerelease(spec):
        fail(f"{label} is a pre-release value {spec!r}")
        return ""
    match = re.fullmatch(r"([0-9]+\.[0-9]+)\.[0-9]+", spec)
    if not match:
        fail(f"{label} is not a MAJOR.MINOR.PATCH release: {spec!r}")
        return ""
    return match.group(1)


def token_re(token: str) -> re.Pattern[str]:
    return re.compile(rf"(?<![0-9A-Za-z.]){re.escape(token)}(?![0-9A-Za-z.])")


def parse_table_rows(text: str) -> list[tuple[str, str, str]]:
    lines = text.splitlines()
    start = None
    for i, line in enumerate(lines):
        if line.startswith("| Layer |"):
            start = i
            break
    if start is None:
        fail("docs/dependency-posture-admin-and-ui.md has no Version anchors table")
        return []
    rows: list[tuple[str, str, str]] = []
    for line in lines[start + 2 :]:
        if not line.startswith("|"):
            break
        cells = [cell.strip() for cell in line.strip().strip("|").split("|")]
        if len(cells) < 3:
            fail(f"posture table row is malformed: {line}")
            continue
        rows.append((cells[0], cells[1], cells[2]))
    return rows


def find_row(rows: list[tuple[str, str, str]], *, layer: str, source: str) -> tuple[str, str, str] | None:
    matches = [row for row in rows if layer in row[0] or source in row[1]]
    if len(matches) == 1:
        return matches[0]
    if not matches:
        fail(f"posture table has no row for {layer} / {source}")
        return None
    found = "; ".join("| " + " | ".join(row) + " |" for row in matches)
    fail(
        f"posture table has {len(matches)} candidate rows for {layer} / {source} "
        f"(expected exactly one): {found}"
    )
    return None


def require_row_anchor(row: tuple[str, str, str] | None, expected: str, label: str) -> None:
    if row is None:
        return
    anchor = row[2]
    if is_prerelease(anchor):
        fail(f"posture table {label} is a pre-release value {anchor!r}")
        return
    if anchor == expected or token_re(expected).fullmatch(anchor):
        ok(f"posture row {label} is {expected}")
        return
    fail(
        f"posture row {label} anchor {anchor!r} does not match its manifest value {expected!r}"
    )


boot = pom_prop("spring-boot.version")
springdoc = pom_prop("springdoc.version")
mapstruct = pom_prop("mapstruct.version")

admin_pkg = "ezkey-admin-ui/package.json"
react_major = major_of(json_dep(admin_pkg, "react"), "react")
vite_major = major_of(json_dep(admin_pkg, "vite"), "vite")
ts_minor = minor_line(json_dep(admin_pkg, "typescript"), "typescript")
tailwind_major = major_of(json_dep(admin_pkg, "tailwindcss"), "tailwindcss")

boot_line = maven_line(boot, "spring-boot.version")
springdoc_line = maven_line(springdoc, "springdoc.version")
mapstruct_line = maven_line(mapstruct, "mapstruct.version")

posture = "docs/dependency-posture-admin-and-ui.md"
rows = parse_table_rows(read(posture))

require_row_anchor(
    find_row(rows, layer="Spring Boot", source="spring-boot.version"),
    boot_line,
    f"Spring Boot {boot_line}",
)
require_row_anchor(
    find_row(rows, layer="SpringDoc", source="springdoc.version"),
    springdoc_line,
    f"SpringDoc {springdoc_line}",
)
require_row_anchor(
    find_row(rows, layer="MapStruct", source="mapstruct.version"),
    mapstruct_line,
    f"MapStruct {mapstruct_line}",
)
require_row_anchor(
    find_row(rows, layer="Admin UI toolchain", source="ezkey-admin-ui/package.json"),
    f"React {react_major}, Vite {vite_major}, TypeScript ~{ts_minor}, Tailwind {tailwind_major}",
    "Admin UI toolchain majors",
)

if failed:
    print("Doc version anchor check FAILED", file=sys.stderr)
    sys.exit(1)
print("Doc version anchor check passed")
PY
