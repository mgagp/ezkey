#!/usr/bin/env bash
# Fail when a living documentation version anchor diverges from its manifest.
#
# Usage (from repo root):
#   ./scripts/check-doc-version-anchors.sh
#
# Living copies live in docs/, product-docs/, AGENTS.md, README files, and the
# hygiene registers. Dated pass notes, changelogs, ADRs and historical records
# are out of scope. Manifests themselves are never rewritten by this script.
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


def require_contains(rel: str, needle: str, label: str) -> None:
    text = read(rel)
    if needle not in text:
        fail(f"{rel} is missing living anchor {label!r} ({needle!r})")
    else:
        ok(f"{rel} has {label}")


def forbid_contains(rel: str, needle: str, label: str) -> None:
    text = read(rel)
    if needle in text:
        fail(f"{rel} still has stale living anchor {label!r} ({needle!r})")
    else:
        ok(f"{rel} does not quote stale {label}")


boot = pom_prop("spring-boot.version")
springdoc = pom_prop("springdoc.version")
mapstruct = pom_prop("mapstruct.version")
java = pom_prop("java.version")
zxing = pom_prop("zxing.version")
bucket4j = pom_prop("bucket4j.version")
tink = pom_prop("tink.version")

admin_pkg = "ezkey-admin-ui/package.json"
react_major = major_of(json_dep(admin_pkg, "react"))
vite_major = major_of(json_dep(admin_pkg, "vite"))
ts_spec = json_dep(admin_pkg, "typescript")
ts_minor = minor_line(ts_spec)
tailwind_major = major_of(json_dep(admin_pkg, "tailwindcss"))
eslint_major = major_of(json_dep(admin_pkg, "eslint"))
vitest_major = major_of(json_dep(admin_pkg, "vitest"))
router_major = major_of(json_dep(admin_pkg, "react-router-dom"))
query_major = major_of(json_dep(admin_pkg, "@tanstack/react-query"))

mobile_pkg = "ezkey_mobile/package.json"
rn = json_dep(mobile_pkg, "react-native")
mobile_react = json_dep(mobile_pkg, "react")
mobile_ts = json_dep(mobile_pkg, "typescript")
nav = json_dep(mobile_pkg, "@react-navigation/native")
mobile_query = json_dep(mobile_pkg, "@tanstack/react-query")
axios = json_dep(mobile_pkg, "axios")
camera = json_dep(mobile_pkg, "react-native-vision-camera")
keychain = json_dep(mobile_pkg, "react-native-keychain")
zustand = json_dep(mobile_pkg, "zustand")

node = read(".nvmrc").strip()
gradle = read("ezkey_mobile/android/build.gradle")
agp_match = re.search(r"com\.android\.tools\.build:gradle:([0-9.]+)", gradle)
kotlin_match = re.search(r'kotlinVersion = "([0-9.]+)"', gradle)
agp = agp_match.group(1) if agp_match else ""
kotlin = kotlin_match.group(1) if kotlin_match else ""
if not agp:
    fail("ezkey_mobile/android/build.gradle has no AGP version")
if not kotlin:
    fail("ezkey_mobile/android/build.gradle has no kotlinVersion")

bootstrap = read("docker/bootstrap-init/Dockerfile")
alpine_match = re.search(r"FROM alpine:([0-9.]+)", bootstrap)
alpine = alpine_match.group(1) if alpine_match else ""
if not alpine:
    fail("docker/bootstrap-init/Dockerfile has no alpine tag")

build_docker = read("docker/Dockerfile")
maven_match = re.search(r"FROM maven:([0-9.]+)-eclipse-temurin-25", build_docker)
maven_tag = maven_match.group(1) if maven_match else ""
if not maven_tag:
    fail("docker/Dockerfile has no maven:*-eclipse-temurin-25 tag")

haproxy_text = read("docker/docker-compose.ha.yml")
haproxy_match = re.search(r"haproxy:([0-9.]+)-alpine", haproxy_text)
haproxy = haproxy_match.group(1) if haproxy_match else ""
if not haproxy:
    fail("docker/docker-compose.ha.yml has no haproxy tag")

# --- Living corpus anchors ---
posture = "docs/dependency-posture-admin-and-ui.md"
require_contains(posture, f"| {boot} |", f"Spring Boot {boot}")
require_contains(posture, f"| {springdoc} |", f"SpringDoc {springdoc}")
require_contains(posture, f"| {mapstruct} |", f"MapStruct {mapstruct}")
require_contains(
    posture,
    f"React {react_major}, Vite {vite_major}, TypeScript ~{ts_minor}, Tailwind {tailwind_major}",
    "Admin UI toolchain majors",
)
require_contains(posture, f"Vite {vite_major}", f"Vite {vite_major}")
require_contains(posture, f"ESLint {eslint_major}", f"ESLint {eslint_major}")
require_contains(posture, f"Vitest {vitest_major}", f"Vitest {vitest_major}")
require_contains(posture, f"React Router {router_major}", f"React Router {router_major}")
require_contains(posture, f"TanStack Query {query_major}", f"TanStack Query {query_major}")
require_contains(posture, f"JDK {java}", f"JDK {java}")
forbid_contains(posture, "| 4.1.1 |", "Spring Boot 4.1.1")
forbid_contains(posture, "| 3.0.3 |", "SpringDoc 3.0.3")
forbid_contains(posture, "Vite 7", "Vite 7")
forbid_contains(posture, "TypeScript ~5.9", "TypeScript ~5.9")
forbid_contains(posture, "ESLint 9", "ESLint 9")
forbid_contains(posture, "Vitest 3", "Vitest 3")

inventory = "docs/compliance/third-party-inventory.md"
require_contains(inventory, f"Spring Boot {boot}", f"Spring Boot {boot}")
require_contains(inventory, f"MapStruct {mapstruct}", f"MapStruct {mapstruct}")
require_contains(inventory, f"SpringDoc OpenAPI {springdoc}", f"SpringDoc {springdoc}")
require_contains(inventory, f"ZXing {zxing}", f"ZXing {zxing}")
require_contains(inventory, f"Bucket4j {bucket4j}", f"Bucket4j {bucket4j}")
require_contains(inventory, f"Google Tink {tink}", f"Tink {tink}")
require_contains(inventory, f"React Native {rn}", f"React Native {rn}")
require_contains(inventory, f"React {mobile_react}", f"React {mobile_react}")
require_contains(inventory, f"@react-navigation/native {nav}", f"navigation {nav}")
require_contains(inventory, f"@tanstack/react-query {mobile_query}", f"query {mobile_query}")
require_contains(inventory, f"axios {axios}", f"axios {axios}")
require_contains(inventory, f"react-native-vision-camera {camera}", f"camera {camera}")
require_contains(inventory, f"react-native-keychain {keychain}", f"keychain {keychain}")
require_contains(inventory, f"zustand {zustand}", f"zustand {zustand}")
require_contains(inventory, f"alpine:{alpine}", f"alpine:{alpine}")
require_contains(inventory, f"maven:{maven_tag}-eclipse-temurin-25", f"maven {maven_tag}")
require_contains(inventory, f"Android Gradle Plugin {agp}", f"AGP {agp}")
require_contains(inventory, f"Kotlin Gradle Plugin {kotlin}", f"Kotlin {kotlin}")
require_contains(inventory, f"node:{node}-alpine", f"node:{node}-alpine")
require_contains(inventory, f"eclipse-temurin:{java}-jre-alpine", f"Temurin {java}")

require_contains("docs/LICENSES.md", f"alpine:{alpine}", f"alpine:{alpine}")
require_contains("docs/LICENSES.md", f"maven:{maven_tag}-eclipse-temurin-25", f"maven {maven_tag}")
require_contains("docs/LICENSES.md", f"node:{node}-alpine", f"node:{node}-alpine")
require_contains("docs/DEVELOPMENT.md", f"JDK {java}", f"JDK {java}")
require_contains("docs/DEVELOPMENT.md", "Spring Boot 4.x", "Spring Boot 4.x")
require_contains("docs/DEVELOPMENT.md", f"**{node}**", f"Node {node}")

require_contains(
    "product-docs/components/admin-ui/stack-and-architecture.md",
    f"Vite {vite_major}",
    f"Vite {vite_major}",
)
require_contains(
    "product-docs/components/admin-ui/stack-and-architecture.md",
    f"React {react_major}",
    f"React {react_major}",
)
require_contains(
    "product-docs/components/admin-api/stack-and-architecture.md",
    f"Java {java}",
    f"Java {java}",
)
require_contains(
    "product-docs/components/admin-api/stack-and-architecture.md",
    f"Spring Boot {minor_line(boot)}",
    f"Spring Boot {minor_line(boot)}",
)
require_contains(
    "product-docs/components/mobile/stack-and-architecture.md",
    f"React Native {rn}",
    f"React Native {rn}",
)
require_contains(
    "product-docs/components/mobile/stack-and-architecture.md",
    f"React {mobile_react}",
    f"React {mobile_react}",
)
require_contains(
    "product-docs/components/mobile/stack-and-architecture.md",
    f"TypeScript {mobile_ts}",
    f"TypeScript {mobile_ts}",
)

require_contains("ezkey-admin-ui/AGENTS.md", f"Vite {vite_major}", f"Vite {vite_major}")
require_contains("ezkey-admin-ui/README.md", f"Vite {vite_major}", f"Vite {vite_major}")
require_contains("ezkey_mobile/README.md", f"React Native {rn}", f"React Native {rn}")
require_contains("ezkey_mobile/README.md", f"React {mobile_react}", f"React {mobile_react}")
require_contains("README.md", f"JDK {java}", f"JDK {java}")

# Living register current/expect must still match the tree.
registry = read("product-docs/global/hygiene/major-upgrades/registry.yaml")
require_contains(
    "product-docs/global/hygiene/major-upgrades/registry.yaml",
    f'expect: "haproxy:{haproxy}-alpine"',
    f"HAProxy {haproxy}",
)
require_contains(
    "product-docs/global/hygiene/major-upgrades/registry.yaml",
    f'expect: "alpine:{alpine}"',
    f"Alpine {alpine}",
)
require_contains(
    "product-docs/global/hygiene/major-upgrades/registry.yaml",
    f'''expect: '"react-native": "{minor_line(rn)}' ''',
    f"React Native {minor_line(rn)}",
)
require_contains(
    "product-docs/global/hygiene/major-upgrades/registry.yaml",
    f'expect: "<spring-boot.version>{minor_line(boot)}."',
    f"Spring Boot line {minor_line(boot)}",
)
require_contains(
    "product-docs/global/hygiene/major-upgrades/registry.yaml",
    f'expect: "<java.version>{java}</java.version>"',
    f"JDK {java}",
)
require_contains(
    "product-docs/global/hygiene/major-upgrades/registry.yaml",
    f'expect: "{node}"',
    f"Node {node}",
)

# Every registry sources.expect substring must still appear in its file.
entry_id = None
for line in registry.splitlines():
    id_match = re.match(r"- id: (\S+)", line)
    if id_match:
        entry_id = id_match.group(1)
        continue
    src_match = re.search(r"file: ([^,]+), expect: (.+) \}", line)
    if not src_match:
        continue
    rel = src_match.group(1).strip()
    expect_raw = src_match.group(2).strip()
    if expect_raw.startswith("'") and expect_raw.endswith("'"):
        expect = expect_raw[1:-1]
    elif expect_raw.startswith('"') and expect_raw.endswith('"'):
        expect = expect_raw[1:-1]
    else:
        expect = expect_raw
    text = read(rel)
    if expect not in text:
        fail(f"registry {entry_id}: expect {expect!r} not found in {rel}")
    else:
        ok(f"registry {entry_id} expect matches {rel}")

if failed:
    print("Doc version anchor check FAILED", file=sys.stderr)
    sys.exit(1)
print("Doc version anchor check passed")
PY
