#!/usr/bin/env bash
# Decide whether an agent-authored PR takes the agent-authored lane or waits for the owner.
# Policy: product-docs/global/hygiene/dependabot/README.md § Agent-authored lane (#2042).
# Tests: bash scripts/agent-merge-lane.test.sh
#
# Input (environment):
#   BASE, HEAD     git refs (defaults: origin/main, HEAD)
#   LABELS         comma-separated PR labels
#   AUTHOR         PR author login; dependabot[bot] is never this lane
#   CHECK_RUNS     comma-separated job=conclusion pairs; each affected job must be success
#   NOW            ISO-8601 instant for the 3-day cooldown (tests inject this)
#   PUBLISH_TIMES  JSON object "ecosystem:name:version" -> ISO-8601 publish time (tests inject)
#   GH_TOKEN, GITHUB_REPOSITORY, HEAD_SHA  read check-runs when CHECK_RUNS is empty
# Output: eligible=true|false and reason=...  Unknown input is held.
set -euo pipefail

BASE="${BASE:-origin/main}"
HEAD="${HEAD:-HEAD}"
LABELS="${LABELS:-}"
AUTHOR="${AUTHOR:-}"
CHECK_RUNS="${CHECK_RUNS:-}"
NOW="${NOW:-}"
PUBLISH_TIMES="${PUBLISH_TIMES:-}"

decide() {
  echo "eligible=$1"
  echo "reason=$2"
  exit 0
}

ROOT="$(git rev-parse --show-toplevel 2>/dev/null)" || decide false "not a git checkout"
cd "$ROOT"

if [[ "$AUTHOR" == "dependabot[bot]" || "$AUTHOR" == "app/dependabot" ]]; then
  decide false "Dependabot PRs use the Dependabot merge lanes"
fi

if grep -Eiq '(^|,)(deferred:|hitl)' <<<"$LABELS"; then
  decide false "held by label"
fi

git rev-parse --verify "$BASE" >/dev/null 2>&1 || decide false "base ref '${BASE}' is missing"
git rev-parse --verify "$HEAD" >/dev/null 2>&1 || decide false "head ref '${HEAD}' is missing"

export BASE HEAD CHECK_RUNS NOW PUBLISH_TIMES
export GH_TOKEN="${GH_TOKEN:-}"
export GITHUB_REPOSITORY="${GITHUB_REPOSITORY:-}"
export HEAD_SHA="${HEAD_SHA:-}"

python3 - <<'PY'
import json, os, re, subprocess, sys, urllib.error, urllib.request
from datetime import datetime, timedelta, timezone
from urllib.parse import quote

base = os.environ["BASE"]
head = os.environ["HEAD"]
check_runs_raw = os.environ.get("CHECK_RUNS", "")
now_raw = os.environ.get("NOW", "")
publish_raw = os.environ.get("PUBLISH_TIMES", "")

MAX_FILES = 5
MAX_DOC_LINES = 20
MAX_PATCH_LINES = 40
COOLDOWN = timedelta(days=3)

ALLOW_DOC = re.compile(
    r"^docs/[^/]+\.md$"
    r"|^product-docs/global/hygiene/(?!security-pentest/)[^/]+/\d{4}-\d{2}-\d{2}[^/]*\.md$"
)
DENY_DOC_EXACT = {
    "docs/AUDIT_LOG_INTEGRITY.md",
    "docs/SECURITY_POSTURE.md",
    "docs/CRYPTO.md",
    "docs/ENDPOINT.md",
    "docs/LIFECYCLE_GOVERNANCE.md",
    "docs/QR_SIGN_IN.md",
    "docs/ENROLLMENT_SIGNATURE_PAYLOAD.md",
    "docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md",
    "docs/ADMIN_API_SECURITY_GUIDE.md",
    "docs/API_SECURITY_MATRIX.md",
    "docs/IOS_ANDROID_PARITY.md",
    "docs/REQUEST_BUDGET.md",
    "docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md",
    "docs/RUN_RELEASE_JARS.md",
    "CHANGELOG.md",
    "product-docs/global/ui-walk-done-gate.md",
    "product-docs/global/normative-posture.md",
}
DENY_DOC_PREFIX = (
    "docs/cloudflare/",
    "docs/security/",
    "docs/decisions/",
    "docs/configuration/",
    "docs/features/",
    "sites/",
    "product-docs/global/hygiene/security-pentest/",
    "product-docs/global/decisions/",
    "product-docs/methodology/",
)
SCRIPT_CONSUMED = {
    "docs/REQUEST_BUDGET.md",
    "docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md",
    "docs/RUN_RELEASE_JARS.md",
    "CHANGELOG.md",
    "product-docs/global/ui-walk-done-gate.md",
    "ezkey_mobile/docs/IOS_ANDROID_PARITY.md",
}
ANCHOR_FILE = "docs/dependency-posture-admin-and-ui.md"
ANCHOR_SOT = {
    "Spring Boot": re.compile(r"<spring-boot\.version>([^<]+)</spring-boot\.version>"),
    "SpringDoc": re.compile(r"<springdoc\.version>([^<]+)</springdoc\.version>"),
    "MapStruct": re.compile(r"<mapstruct\.version>([^<]+)</mapstruct\.version>"),
}
RULE_WORDS = re.compile(
    r"\b(must|never|shall|policy|cadence|hitl|ignore|merge|mandate|"
    r"fail-open|fail-closed|security claim)\b",
    re.I,
)

MANIFEST = re.compile(r"(^|/)(pom\.xml|package\.json|requirements[^/]*\.txt)$")
LOCKFILE = re.compile(r"(^|/)(package-lock\.json|yarn\.lock|pnpm-lock\.yaml)$")
HOLD_PATH = re.compile(
    r"(^|/)(Dockerfile|docker-compose|.*\.gradle(\.kts)?|gradle-wrapper|gradle\.properties|"
    r"dependabot\.yml|setup\.py|THIRD-PARTY\.txt|thirdPartyLicenses\.json)$"
    r"|(^|/)docker/|(^|/)\.github/|(^|/)ezkey_mobile/android/"
    r"|(^|/)didactic/|(^|/)scripts/requirements"
    r"|jdk|temurin",
    re.I,
)
SENSITIVE = re.compile(
    r"(^|[^A-Za-z0-9])("
    r"tink|bouncycastle|bcprov|bcpkix|bcutil|conscrypt|crypto|sha256|sha2|sodium|"
    r"noble|jose|jsonwebtoken|jwt|keychain|biometric|"
    r"expo-secure-store|secure-store|okhttp|dompurify|helmet|"
    r"spring-security|spring-boot-starter-security|spring-boot-dependencies|"
    r"spring-boot\.version|springframework\.boot|"
    r"postgresql|org\.postgresql"
    r")([^A-Za-z0-9]|$)",
    re.I,
)
PLAIN_SEMVER = re.compile(r"^v?(\d+)\.(\d+)\.(\d+)$")
VERSION_TOKEN = re.compile(r"v?\d+(?:\.\d+){1,3}(?:[-.][A-Za-z0-9]+)*")
DIGIT = re.compile(r"\d")


def decide(ok, reason):
    print(f"eligible={'true' if ok else 'false'}")
    print(f"reason={reason}")
    sys.exit(0)


def git(*args, binary=False):
    out = subprocess.check_output(["git", "--literal-pathspecs", *args], stderr=subprocess.DEVNULL)
    return out if binary else out.decode("utf-8", "replace")


def parse_z(blob):
    parts = blob.split(b"\0")
    if parts and parts[-1] == b"":
        parts = parts[:-1]
    return parts


def load_raw():
    raw = git("diff", "--raw", "-z", "--no-renames", f"{base}...{head}", binary=True)
    entries = []
    parts = parse_z(raw)
    i = 0
    while i < len(parts):
        meta = parts[i].decode("utf-8", "replace")
        if not meta.startswith(":") or i + 1 >= len(parts):
            decide(False, "unreadable raw diff")
        path = parts[i + 1].decode("utf-8", "replace")
        bits = meta[1:].split()
        if len(bits) < 5:
            decide(False, "unreadable raw diff")
        entries.append({
            "old_mode": bits[0],
            "new_mode": bits[1],
            "status": bits[4][0],
            "path": path,
        })
        i += 2
    return entries


def load_numstat():
    blob = git("diff", "--numstat", "-z", "--no-renames", f"{base}...{head}", binary=True)
    rows = []
    for item in parse_z(blob):
        text = item.decode("utf-8", "replace")
        if "\t" not in text:
            decide(False, "unreadable numstat")
        added, deleted, path = text.split("\t", 2)
        rows.append((added, deleted, path))
    return rows


def parse_unified(diff):
    """Strict unified-diff parser. File headers count only inside the diff --git header."""
    pairs = []
    removed, added = [], []
    in_header = False

    def flush():
        nonlocal removed, added
        if not removed and not added:
            return True
        if len(removed) != len(added):
            return False
        pairs.extend(zip(removed, added))
        removed, added = [], []
        return True

    for raw in diff.splitlines():
        if raw.startswith("diff --git "):
            if not flush():
                return None
            in_header = True
            continue
        if in_header:
            if raw.startswith("@@"):
                in_header = False
            continue
        if raw.startswith("@@"):
            if not flush():
                return None
            continue
        if raw.startswith("-"):
            removed.append(raw[1:])
        elif raw.startswith("+"):
            added.append(raw[1:])
        elif raw.startswith("\\"):
            continue
        else:
            if not flush():
                return None
    if not flush():
        return None
    return pairs


def denied_doc(path):
    if path in DENY_DOC_EXACT or path in SCRIPT_CONSUMED:
        return True
    if path.startswith(DENY_DOC_PREFIX):
        return True
    base_name = path.rsplit("/", 1)[-1]
    if "SECURITY" in base_name.upper() or base_name.startswith("CHANGELOG"):
        return True
    if "RELEASE" in base_name.upper() and base_name.endswith(".md"):
        return True
    if path.endswith("README.md") or path.endswith("SKILL.md") or path.endswith("AGENTS.md"):
        return True
    if not ALLOW_DOC.search(path):
        return True
    return False


def levenshtein(a, b):
    if a == b:
        return 0
    if abs(len(a) - len(b)) > 2:
        return 99
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def digits_or_versions_differ(old, new):
    return VERSION_TOKEN.findall(old) != VERSION_TOKEN.findall(new) or DIGIT.findall(old) != DIGIT.findall(new)


def rule_tokens(line):
    return tuple(m.group(0).lower() for m in RULE_WORDS.finditer(line))


def show(ref, path):
    try:
        return git("show", f"{ref}:{path}")
    except subprocess.CalledProcessError:
        return None


def sensitive_name(text):
    return bool(SENSITIVE.search(text or ""))


def anchor_ok(pairs):
    head_pom = show(head, "pom.xml")
    if not head_pom:
        return False
    for old, new in pairs:
        if old == new:
            continue
        if not digits_or_versions_differ(old, new):
            if rule_tokens(old) != rule_tokens(new) or levenshtein(old, new) > 2:
                return False
            continue
        matched = False
        new_vers = VERSION_TOKEN.findall(new)
        for label, cre in ANCHOR_SOT.items():
            if label.lower() not in old.lower() and label.lower() not in new.lower():
                continue
            found = cre.search(head_pom)
            if found and new_vers and new_vers[-1].lstrip("v") == found.group(1):
                matched = True
                break
        if not matched:
            return False
    return True


def parse_check_runs():
    runs = {}
    if check_runs_raw.strip():
        for item in check_runs_raw.split(","):
            item = item.strip()
            if not item:
                continue
            if "=" not in item:
                decide(False, "CHECK_RUNS is malformed")
            name, conclusion = item.split("=", 1)
            runs[name.strip()] = conclusion.strip()
        return runs
    token = os.environ.get("GH_TOKEN", "")
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    sha = os.environ.get("HEAD_SHA", "")
    if token and repo and sha:
        url = f"https://api.github.com/repos/{repo}/commits/{sha}/check-runs?per_page=100"
        req = urllib.request.Request(url, headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "User-Agent": "ezkey-agent-merge-lane",
        })
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                payload = json.load(resp)
        except (urllib.error.URLError, TimeoutError, json.JSONDecodeError, ValueError):
            decide(False, "could not read check-runs")
        for run in payload.get("check_runs", []):
            runs[run.get("name", "")] = run.get("conclusion") or run.get("status") or ""
        return runs
    return None


def require_jobs(jobs):
    runs = parse_check_runs()
    if runs is None:
        decide(False, "CI job conclusions not provided")
    for job in jobs:
        conclusion = runs.get(job)
        if conclusion != "success":
            decide(False, f"CI job {job} is {conclusion or 'missing'}, not success")


def jobs_for(paths):
    jobs = {"version-alignment"}
    for path in paths:
        if path.startswith("ezkey-admin-ui/"):
            jobs.add("admin-ui")
        elif path.startswith("ezkey_mobile/"):
            jobs.add("mobile")
        elif path.startswith("ezkey-cli-python/"):
            jobs.add("cli-python")
        elif path.startswith("docs/") or path.startswith("product-docs/"):
            jobs.add("product-docs")
        elif path == "pom.xml" or path.endswith("/pom.xml") or path.startswith("ezkey-"):
            jobs.add("backend")
        else:
            jobs.add("backend")
    return sorted(jobs)


def parse_now():
    if now_raw:
        return datetime.fromisoformat(now_raw.replace("Z", "+00:00"))
    return datetime.now(timezone.utc)


def injected_times():
    if publish_raw:
        try:
            data = json.loads(publish_raw)
        except json.JSONDecodeError:
            decide(False, "PUBLISH_TIMES is malformed")
        if not isinstance(data, dict):
            decide(False, "PUBLISH_TIMES is malformed")
        return data
    return None


def fetch_publish_time(ecosystem, name, version):
    key = f"{ecosystem}:{name}:{version}"
    injected = injected_times()
    if injected is not None:
        stamp = injected.get(key)
        if not stamp:
            decide(False, f"publish time unavailable for {key}")
        return datetime.fromisoformat(str(stamp).replace("Z", "+00:00"))
    try:
        if ecosystem == "npm":
            url = f"https://registry.npmjs.org/{quote(name)}"
            with urllib.request.urlopen(url, timeout=20) as resp:
                payload = json.load(resp)
            stamp = (payload.get("time") or {}).get(version)
            if not stamp:
                decide(False, f"publish time unavailable for {key}")
            return datetime.fromisoformat(stamp.replace("Z", "+00:00"))
        if ecosystem == "maven":
            if ":" not in name:
                decide(False, f"publish time unavailable for {key}")
            group, artifact = name.split(":", 1)
            query = quote(f'g:"{group}" AND a:"{artifact}" AND v:"{version}"')
            url = f"https://search.maven.org/solrsearch/select?q={query}&core=gav&rows=1&wt=json"
            with urllib.request.urlopen(url, timeout=20) as resp:
                payload = json.load(resp)
            docs = (((payload.get("response") or {}).get("docs")) or [])
            if not docs or "timestamp" not in docs[0]:
                decide(False, f"publish time unavailable for {key}")
            return datetime.fromtimestamp(docs[0]["timestamp"] / 1000, timezone.utc)
        if ecosystem == "pip":
            url = f"https://pypi.org/pypi/{quote(name)}/{quote(version)}/json"
            with urllib.request.urlopen(url, timeout=20) as resp:
                payload = json.load(resp)
            stamps = [u.get("upload_time_iso_8601") for u in (payload.get("urls") or []) if u.get("upload_time_iso_8601")]
            if not stamps:
                decide(False, f"publish time unavailable for {key}")
            return datetime.fromisoformat(min(stamps).replace("Z", "+00:00"))
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError, ValueError, KeyError, OSError):
        decide(False, f"publish time unavailable for {key}")
    decide(False, f"publish time unavailable for {key}")


def require_cooldown(ecosystem, name, version):
    published = fetch_publish_time(ecosystem, name, version)
    if parse_now() - published < COOLDOWN:
        decide(False, f"{name} {version} published less than 3 days ago")


def parse_plain(version):
    match = PLAIN_SEMVER.match(version.strip())
    if not match:
        return None
    return tuple(int(x) for x in match.groups())


def strict_patch(old, new):
    left, right = parse_plain(old), parse_plain(new)
    if not left or not right:
        return False
    return left[0] == right[0] and left[1] == right[1] and right[2] > left[2]


def json_deps(doc):
    out = {}
    if not isinstance(doc, dict):
        return out
    for key in ("dependencies", "devDependencies", "optionalDependencies", "peerDependencies"):
        block = doc.get(key) or {}
        if isinstance(block, dict):
            out.update({str(k): str(v) for k, v in block.items()})
    return out


def lock_hosts(text):
    return set(re.findall(r"https?://([^/\"'\s]+)", text or ""))


def classify_docs(paths, pairs_by_file):
    require_jobs(["product-docs", "version-alignment"])
    for path in paths:
        if denied_doc(path):
            decide(False, f"docs path is not on the light-docs allowlist: {path}")
    for path, pairs in pairs_by_file.items():
        if not pairs:
            decide(False, "docs diff has no line edits")
        if path == ANCHOR_FILE and any(digits_or_versions_differ(a, b) for a, b in pairs):
            if not anchor_ok(pairs):
                decide(False, "stale version anchor does not match the manifest source of truth")
            continue
        for old, new in pairs:
            if digits_or_versions_differ(old, new):
                decide(False, "docs diff changes a digit or version string")
            if rule_tokens(old) != rule_tokens(new):
                decide(False, "docs diff changes a rule word")
            if levenshtein(old, new) > 2:
                decide(False, "docs diff changes more than a typo")
    decide(True, "light documentation")


def maven_coord(text, changed_line):
    prop = re.search(r"<([A-Za-z0-9_.-]+\.version)>", changed_line)
    if prop:
        prop_name = prop.group(1)
        if sensitive_name(prop_name) or prop_name in ("spring-boot.version", "tink.version"):
            decide(False, "security-sensitive library: security review")
        found = re.search(
            rf"<groupId>([^<]+)</groupId>\s*<artifactId>([^<]+)</artifactId>\s*<version>\$\{{{re.escape(prop_name)}\}}</version>",
            text,
        )
        if found:
            return f"{found.group(1)}:{found.group(2)}"
        decide(False, "Maven property bump has no groupId/artifactId to judge")
    idx = text.find(changed_line)
    window = text[max(0, idx - 500): idx + len(changed_line)]
    groups = re.findall(r"<groupId>([^<]+)</groupId>", window)
    artifacts = re.findall(r"<artifactId>([^<]+)</artifactId>", window)
    if groups and artifacts:
        return f"{groups[-1]}:{artifacts[-1]}"
    decide(False, "Maven version bump has no groupId/artifactId to judge")


def maven_bumps(path):
    old, new = show(base, path), show(head, path)
    if old is None or new is None:
        decide(False, "manifest added or deleted")
    old_lines, new_lines = old.splitlines(), new.splitlines()
    if len(old_lines) != len(new_lines):
        decide(False, "manifest diff adds or removes a dependency")
    bumps = []
    for before, after in zip(old_lines, new_lines):
        if before == after:
            continue
        if re.search(r"java\.version|maven\.compiler|jdk|temurin", after, re.I):
            decide(False, "JDK change is held")
        versions_before, versions_after = VERSION_TOKEN.findall(before), VERSION_TOKEN.findall(after)
        if len(versions_before) != 1 or len(versions_after) != 1:
            decide(False, "manifest diff is not a version-only bump")
        if VERSION_TOKEN.sub("VER", before) != VERSION_TOKEN.sub("VER", after):
            decide(False, "manifest diff is not a version-only bump")
        if not strict_patch(versions_before[0], versions_after[0]):
            decide(False, "version change is not a strict third-digit upgrade")
        coord = maven_coord(new, after)
        if sensitive_name(coord) or sensitive_name(after):
            decide(False, "security-sensitive library: security review")
        bumps.append(("maven", coord, versions_after[0].lstrip("v")))
    if not bumps:
        decide(False, "manifest diff has no version edit")
    return bumps


def npm_bumps(manifest, lockfiles):
    old_txt, new_txt = show(base, manifest), show(head, manifest)
    if old_txt is None or new_txt is None:
        decide(False, "manifest added or deleted")
    try:
        old_deps, new_deps = json_deps(json.loads(old_txt)), json_deps(json.loads(new_txt))
    except json.JSONDecodeError:
        decide(False, "package.json is not valid JSON")
    if set(old_deps) != set(new_deps):
        decide(False, "manifest diff adds or removes a dependency")
    bumps = []
    for name in sorted(new_deps):
        old_ver, new_ver = old_deps[name], new_deps[name]
        if old_ver == new_ver:
            continue
        if sensitive_name(name):
            decide(False, "security-sensitive library: security review")
        if (old_ver[:1] in "^~") != (new_ver[:1] in "^~") or (
            old_ver[:1] in "^~" and old_ver[:1] != new_ver[:1]
        ):
            decide(False, "manifest diff is not a version-only bump")
        old_plain, new_plain = old_ver.lstrip("^~"), new_ver.lstrip("^~")
        if not strict_patch(old_plain, new_plain):
            decide(False, "version change is not a strict third-digit upgrade")
        bumps.append(("npm", name, new_plain))
    if not bumps:
        decide(False, "manifest diff has no version edit")
    if not lockfiles:
        decide(False, "manifest change without its lockfile")
    for lock in lockfiles:
        old_lock, new_lock = show(base, lock) or "", show(head, lock) or ""
        if lock_hosts(old_lock) != lock_hosts(new_lock):
            decide(False, "lockfile resolved host changed")
        for _, name, version in bumps:
            if version not in new_lock:
                decide(False, f"lockfile does not record {name} {version}")
    return bumps


def pip_bumps(path):
    if path.startswith("didactic/") or path.startswith("scripts/"):
        decide(False, f"excluded path: {path}")
    old, new = show(base, path), show(head, path)
    if old is None or new is None:
        decide(False, "manifest added or deleted")

    def pins(text):
        out = {}
        for line in text.splitlines():
            stripped = line.strip()
            if not stripped or stripped.startswith("#"):
                continue
            match = re.match(r"([A-Za-z0-9_.-]+)==([^\s\\]+)", stripped)
            if not match:
                decide(False, "requirements line is not a pin")
            out[match.group(1)] = match.group(2)
        return out

    old_pins, new_pins = pins(old), pins(new)
    if set(old_pins) != set(new_pins):
        decide(False, "manifest diff adds or removes a dependency")
    bumps = []
    for name in sorted(new_pins):
        if old_pins[name] == new_pins[name]:
            continue
        if sensitive_name(name):
            decide(False, "security-sensitive library: security review")
        if not strict_patch(old_pins[name], new_pins[name]):
            decide(False, "version change is not a strict third-digit upgrade")
        bumps.append(("pip", name, new_pins[name]))
    if not bumps:
        decide(False, "manifest diff has no version edit")
    return bumps


def classify_bump(paths):
    for path in paths:
        if HOLD_PATH.search(path) or path.startswith("bruno/") or path.startswith(".github/"):
            decide(False, f"excluded path: {path}")
    manifests = [p for p in paths if MANIFEST.search(p)]
    locks = [p for p in paths if LOCKFILE.search(p)]
    unknown = [p for p in paths if p not in manifests and p not in locks]
    if unknown:
        decide(False, f"not a docs-only or version-bump path: {unknown[0]}")
    if not manifests:
        decide(False, "version bump needs a manifest change")
    require_jobs(jobs_for(paths))
    bumps = []
    npm_manifests = [p for p in manifests if p.endswith("package.json")]
    maven_manifests = [p for p in manifests if p.endswith("pom.xml")]
    pip_manifests = [p for p in manifests if "requirements" in p.rsplit("/", 1)[-1]]
    if npm_manifests:
        for manifest in npm_manifests:
            directory = manifest.rsplit("/", 1)[0] if "/" in manifest else ""
            companions = [
                lock for lock in locks
                if (lock.rsplit("/", 1)[0] if "/" in lock else "") == directory
            ]
            bumps.extend(npm_bumps(manifest, companions))
        leftover = [
            lock for lock in locks
            if not any(
                (lock.rsplit("/", 1)[0] if "/" in lock else "")
                == (manifest.rsplit("/", 1)[0] if "/" in manifest else "")
                for manifest in npm_manifests
            )
        ]
        if leftover:
            decide(False, "lockfile change without its manifest")
    elif locks:
        decide(False, "lockfile-only change is held")
    for path in maven_manifests:
        bumps.extend(maven_bumps(path))
    for path in pip_manifests:
        bumps.extend(pip_bumps(path))
    if not bumps:
        decide(False, "no third-digit patch found")
    for ecosystem, name, version in bumps:
        require_cooldown(ecosystem, name, version)
    decide(True, "third-digit patch version bump")


entries = load_raw()
if not entries:
    decide(False, "empty diff")
if len(entries) > MAX_FILES:
    decide(False, f"diff changes more than {MAX_FILES} files")

paths = []
for entry in entries:
    path = entry["path"]
    if entry["status"] in ("D", "R", "C"):
        decide(False, f"deletion or rename is held: {path}")
    if entry["status"] == "A":
        decide(False, f"added path is held: {path}")
    if entry["old_mode"] != entry["new_mode"]:
        decide(False, f"mode change is held: {path}")
    if entry["new_mode"] in ("120000", "160000") or entry["old_mode"] in ("120000", "160000"):
        decide(False, f"symlink or gitlink is held: {path}")
    paths.append(path)

numstat = load_numstat()
changed_lines = 0
for added, deleted, path in numstat:
    if added == "-" or deleted == "-":
        decide(False, f"binary change is held: {path}")
    changed_lines += int(added) + int(deleted)

docs_only = all(path.endswith(".md") for path in paths)
limit = MAX_DOC_LINES if docs_only else MAX_PATCH_LINES
if changed_lines > limit:
    decide(False, f"diff changes more than {limit} lines")

diff = git("diff", "-U0", "--no-renames", "--no-color", f"{base}...{head}")
if "Binary files" in diff or "GIT binary patch" in diff:
    decide(False, "binary change is held")

pairs_by_file = {}
if docs_only:
    for path in paths:
        file_diff = git("diff", "-U0", "--no-renames", "--no-color", f"{base}...{head}", "--", path)
        file_pairs = parse_unified(file_diff)
        if file_pairs is None:
            decide(False, "diff adds or removes lines")
        pairs_by_file[path] = file_pairs
    classify_docs(paths, pairs_by_file)

classify_bump(paths)
PY
