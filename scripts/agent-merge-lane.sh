#!/usr/bin/env bash
# Decide whether an agent-authored PR takes the agent-authored lane (eligible for squash
# auto-merge once the merge bar is met) or waits for the owner. This script is the classifier;
# product-docs/global/hygiene/dependabot/README.md § Agent-authored lane explains it.
# Tests: scripts/agent-merge-lane.test.sh
#
# Input (environment):
#   BASE     git ref of the merge base side (default: origin/main)
#   HEAD     git ref of the PR tip (default: HEAD)
#   LABELS   comma-separated PR labels
#   AUTHOR   PR author login; dependabot[bot] is never this lane
# Output: "eligible=true|false" and "reason=..." (GITHUB_OUTPUT format). Unknown input is held.
set -euo pipefail

BASE="${BASE:-origin/main}"
HEAD="${HEAD:-HEAD}"
LABELS="${LABELS:-}"
AUTHOR="${AUTHOR:-}"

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

mapfile -t FILES < <(git diff --name-only --diff-filter=ACDMRTUXB "${BASE}...${HEAD}")
if ((${#FILES[@]} == 0)); then
  decide false "empty diff"
fi

python3 - "$BASE" "$HEAD" "${FILES[@]}" <<'PY'
import os, re, subprocess, sys

base, head, *files = sys.argv[1:]

CRYPTO = re.compile(
    r"tink|bouncycastle|bcprov|bcpkix|bcutil|conscrypt|crypto|sha256|sha2|sodium|"
    r"@noble/|jose|jsonwebtoken|jwt|keychain|biometric",
    re.I,
)
RULE_WORDS = re.compile(
    r"\b(must|never|shall|policy|cadence|hitl|ignore|merge|mandate|"
    r"fail-open|fail-closed|security claim)\b",
    re.I,
)
VERSION = re.compile(r"v?\d+(?:\.\d+){1,3}(?:[-.][A-Za-z0-9]+)*")
SEMVER3 = re.compile(r"^v?(\d+)\.(\d+)\.(\d+)(?:[-+].*)?$")

DENY_EXACT = {
    "AGENTS.md", "CLAUDE.md", "CONTRIBUTING.md", "SECURITY.md", "CODE_OF_CONDUCT.md",
    "product-docs/GOVERNANCE.md",
    "product-docs/global/product-intent.md",
    "product-docs/global/design-principles.md",
    "product-docs/global/normative-posture.md",
    "product-docs/global/team-roles.md",
    "product-docs/global/architecture-decisions.md",
    "product-docs/global/lifecycle-model.md",
    "docs/SECURITY_POSTURE.md", "docs/CRYPTO.md", "docs/ENDPOINT.md",
    "docs/LIFECYCLE_GOVERNANCE.md", "docs/QR_SIGN_IN.md",
    "docs/ENROLLMENT_SIGNATURE_PAYLOAD.md", "docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md",
}
DENY_PREFIX = (
    ".claude/", ".cursor/", ".github/", "bruno/", "specs/",
    "product-docs/methodology/", "docs/configuration/",
)
DENY_SUFFIX = ("/AGENTS.md", "/CONFIGURATION.md")
DENY_NAME = re.compile(r"(^|/)README\.md$")  # owning READMEs; dated notes stay eligible

MANIFEST = re.compile(
    r"(^|/)(pom\.xml|package\.json|package-lock\.json|yarn\.lock|pnpm-lock\.yaml|"
    r"requirements[^/]*\.txt|setup\.py)$"
)
LICENSE_COMPANION = re.compile(r"(^|/)(THIRD-PARTY\.txt|thirdPartyLicenses\.json)$")
LOCKFILE = re.compile(r"(^|/)(package-lock\.json|yarn\.lock|pnpm-lock\.yaml)$")

HOLD_PATH = re.compile(
    r"(^|/)"
    r"(Dockerfile|docker-compose|.*\.gradle(\.kts)?|gradle-wrapper|gradle\.properties|"
    r"dependabot\.yml)$"
    r"|(^|/)docker/"
    r"|(^|/)\.github/"
    r"|(^|/)ezkey_mobile/android/"
    r"|jdk|temurin|java\.version",
    re.I,
)


def decide(ok, reason):
    print(f"eligible={'true' if ok else 'false'}")
    print(f"reason={reason}")
    sys.exit(0)


def git(*args):
    return subprocess.check_output(["git", *args], text=True, stderr=subprocess.DEVNULL)


def denied_doc(path):
    if path in DENY_EXACT:
        return True
    if path.startswith(DENY_PREFIX) or path.endswith(DENY_SUFFIX):
        return True
    if path.endswith("/README.md") or path == "README.md":
        # Hygiene and module READMEs own rules; a typo there still waits.
        return True
    if path.endswith("SKILL.md"):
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


def normalize_versions(line):
    return VERSION.sub("VER", line)


def rule_tokens(line):
    return tuple(m.group(0).lower() for m in RULE_WORDS.finditer(line))


def light_pair(old, new):
    if old == new:
        return True
    if normalize_versions(old) == normalize_versions(new):
        return True
    if rule_tokens(old) != rule_tokens(new):
        return False
    return levenshtein(old, new) <= 2


def parse_unified(diff):
    """Return list of (removed_line, added_line) pairs; None if the hunk is not a 1:1 edit."""
    removed, added = [], []
    pairs = []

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
        if raw.startswith("diff ") or raw.startswith("index ") or raw.startswith("--- ") or raw.startswith("+++ "):
            if not flush():
                return None
            continue
        if raw.startswith("@@"):
            if not flush():
                return None
            continue
        if raw.startswith("-"):
            removed.append(raw[1:])
        elif raw.startswith("+"):
            added.append(raw[1:])
        else:
            if not flush():
                return None
    if not flush():
        return None
    return pairs


def is_docs_only(paths):
    return all(p.endswith(".md") for p in paths)


def classify_docs(paths):
    for path in paths:
        if denied_doc(path):
            decide(False, f"docs path holds a rule, policy or contract: {path}")
        if path.startswith("bruno/") or "/bruno/" in path:
            decide(False, "no CI job covers /bruno: a green ci-gate proves nothing")
    diff = git("diff", "-U0", "--diff-filter=ACDMRTUXB", f"{base}...{head}", "--", *paths)
    if "Binary files" in diff:
        decide(False, "binary change in a docs diff")
    pairs = parse_unified(diff)
    if pairs is None:
        decide(False, "docs diff adds or removes lines: not a typo or version anchor")
    if not pairs:
        decide(False, "docs diff has no line edits")
    for old, new in pairs:
        if not light_pair(old, new):
            decide(False, "docs diff changes more than a typo or a stale version anchor")
    decide(True, "light documentation")


def patch_versions(old, new):
    """True when every version token that moved is a third-digit patch of the same major.minor."""
    old_vs = VERSION.findall(old)
    new_vs = VERSION.findall(new)
    if not old_vs and not new_vs:
        return False
    if len(old_vs) != len(new_vs):
        return False
    moved = False
    for a, b in zip(old_vs, new_vs):
        if a == b:
            continue
        moved = True
        ma, mb = SEMVER3.match(a), SEMVER3.match(b)
        if not ma or not mb:
            return False
        if ma.group(1) != mb.group(1) or ma.group(2) != mb.group(2):
            return False
        if ma.group(3) == mb.group(3):
            return False
    return moved


def classify_bump(paths):
    manifests = [p for p in paths if MANIFEST.search(p)]
    companions = [p for p in paths if LICENSE_COMPANION.search(p) or LOCKFILE.search(p)]
    unknown = [p for p in paths if p not in manifests and p not in companions]
    if unknown:
        decide(False, f"not a docs-only or version-bump path: {unknown[0]}")
    if not manifests:
        decide(False, "version bump needs a manifest change")
    for path in paths:
        if HOLD_PATH.search(path) or path.startswith("bruno/") or path.startswith(".github/"):
            decide(False, f"excluded path: {path}")
        if CRYPTO.search(path):
            decide(False, "cryptography or authentication library: security review")
        if "jdk" in path.lower() or "temurin" in path.lower():
            decide(False, "JDK change is held")
    blob = git("diff", "-U0", f"{base}...{head}", "--", *paths)
    if CRYPTO.search(blob):
        decide(False, "cryptography or authentication library: security review")
    if re.search(r"jdk|temurin|java\.version|maven\.compiler", blob, re.I):
        decide(False, "JDK change is held")
    if re.search(r"sha256:[0-9a-f]{16,}", blob, re.I) and not VERSION.search(blob):
        decide(False, "image digest refresh: no version change to judge")
    manifest_diff = git("diff", "-U0", f"{base}...{head}", "--", *manifests)
    pairs = parse_unified(manifest_diff)
    if pairs is None:
        decide(False, "manifest diff adds or removes a dependency")
    if not pairs:
        decide(False, "manifest diff has no version edit")
    saw_patch = False
    for old, new in pairs:
        if old == new:
            continue
        # Non-version manifest edits (scripts, engines already caught by path) hold.
        if normalize_versions(old) != normalize_versions(new) and VERSION.sub("", old) != VERSION.sub("", new):
            # Allow quote/spacing only around a version token.
            if VERSION.sub("VER", old).strip() != VERSION.sub("VER", new).strip():
                decide(False, "manifest diff is not a version-only bump")
        if not patch_versions(old, new):
            decide(False, "version change is not a third-digit patch")
        saw_patch = True
    if not saw_patch:
        decide(False, "no third-digit patch found")
    decide(True, "third-digit patch version bump")


if is_docs_only(files):
    classify_docs(files)
classify_bump(files)
PY
