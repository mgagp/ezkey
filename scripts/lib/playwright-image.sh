#!/usr/bin/env bash
# Readers for the Admin UI browser-test image pin, shared by check-playwright-image.sh (the CI
# gate) and sync-playwright-image.sh (the fixer), so the gate and the fixer cannot disagree on
# what the Dockerfile and the lockfile say. Source this file; do not execute it.

# Prints the @playwright/test version that a package-lock.json resolves (empty when absent).
ezkey_playwright_locked_version() {
  awk '/"node_modules\/@playwright\/test": \{/ { found = 1; next }
    found && /"version":/ { gsub(/[",\r]/, ""); print $2; exit }' "$1"
}

# Prints the Playwright release of the Dockerfile's FROM line, without the leading v and the
# distro suffix (empty when the line is absent).
ezkey_playwright_image_version() {
  sed -n 's|^FROM mcr\.microsoft\.com/playwright:v\([0-9][0-9.]*\)-.*|\1|p' "$1"
}

# Prints the distro suffix of that FROM line (for example the part after the version and the
# hyphen, before any @sha256 digest).
ezkey_playwright_image_suffix() {
  sed -n 's|^FROM mcr\.microsoft\.com/playwright:v[0-9][0-9.]*-\([^@[:space:]]*\).*|\1|p' "$1"
}
