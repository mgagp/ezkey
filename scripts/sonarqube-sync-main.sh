#!/usr/bin/env bash
# Merge origin/main into the local SonarQube evaluation branch.
# No rebase, no push. A conflict stops the script; do not scan a conflicted tree.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "${ROOT}"

branch="$(git branch --show-current)"
if [[ "${branch}" != "local/sonarqube-eval" ]]; then
  echo "sonarqube-sync-main.sh: refusing to merge on branch ${branch}" >&2
  exit 1
fi

if ! git diff --quiet || ! git diff --cached --quiet; then
  echo "sonarqube-sync-main.sh: working tree is dirty" >&2
  exit 1
fi

git fetch origin main
git merge --no-edit origin/main
echo "Merged origin/main into ${branch}."
