#!/usr/bin/env bash
# Shared ZIP extract helper for Android release scripts.
#
# Prefers `unzip` on PATH. When missing (common on Windows Git Bash after Git for
# Windows dropped unzip.exe), falls back to Python stdlib zipfile via python3,
# python, or py -3. Optional EZKEY_PYTHON selects the interpreter (same convention
# as play-upload-internal.sh).
#
# Usage (from a sourcing script):
#   # shellcheck source=zip-extract.sh
#   source "${SCRIPT_DIR}/lib/zip-extract.sh"
#   extract_zip_to_dir /path/to.apk /path/to/dest
#
# Env (test / override only):
#   EZKEY_16KB_FORCE_ZIP_EXTRACTOR=unzip|python  — skip auto-detect
#
# Prints the chosen extractor on stdout as: extract: unzip|python (<cmd>)
# Errors go to stderr. Returns 0 on success, non-zero on failure.

# Returns 0 if candidate runs (rejects Windows Store python stubs).
_zip_extract_python_works() {
  local cand="$1"
  if [[ "${cand}" == "py -3" ]]; then
    py -3 -c "import sys" >/dev/null 2>&1
  else
    "${cand}" -c "import sys" >/dev/null 2>&1
  fi
}

# Print a working Python 3 command name, or return 1.
resolve_python_for_zip_extract() {
  local cand
  if [[ -n "${EZKEY_PYTHON:-}" ]]; then
    if _zip_extract_python_works "${EZKEY_PYTHON}"; then
      printf '%s\n' "${EZKEY_PYTHON}"
      return 0
    fi
    echo "warning: EZKEY_PYTHON=${EZKEY_PYTHON} did not run; trying PATH candidates" >&2
  fi
  for cand in python3 python "py -3"; do
    if [[ "${cand}" == "py -3" ]]; then
      command -v py >/dev/null 2>&1 || continue
    else
      command -v "${cand}" >/dev/null 2>&1 || continue
    fi
    if _zip_extract_python_works "${cand}"; then
      printf '%s\n' "${cand}"
      return 0
    fi
  done
  return 1
}

# Convert a path for Windows-native Python when running under Git Bash / MSYS.
# On Linux/macOS (and when cygpath is absent), return the path unchanged.
path_for_python_zip_extract() {
  local p="$1"
  case "$(uname -s 2>/dev/null || true)" in
    MINGW* | MSYS* | CYGWIN*)
      if command -v cygpath >/dev/null 2>&1; then
        cygpath -w "$p"
        return 0
      fi
      ;;
  esac
  printf '%s\n' "$p"
}

_zip_extract_run_python() {
  local py_bin="$1"
  shift
  # shellcheck disable=SC2086
  ${py_bin} "$@"
}

# Extract archive into dest_dir (created if missing). Overwrites existing members.
# Prefer unzip; fall back to Python zipfile. Fail with an actionable message if neither works.
extract_zip_to_dir() {
  local archive="$1"
  local dest_dir="$2"
  local force="${EZKEY_16KB_FORCE_ZIP_EXTRACTOR:-}"
  local use_unzip=0
  local py_bin archive_py dest_py

  if [[ ! -f "$archive" ]]; then
    echo "error: archive not found: ${archive}" >&2
    return 2
  fi
  mkdir -p "$dest_dir"

  if [[ -n "$force" && "$force" != "unzip" && "$force" != "python" ]]; then
    echo "error: unknown EZKEY_16KB_FORCE_ZIP_EXTRACTOR=${force} (use unzip or python)" >&2
    return 2
  fi

  if [[ "$force" == "unzip" ]]; then
    use_unzip=1
  elif [[ -z "$force" ]] && command -v unzip >/dev/null 2>&1; then
    use_unzip=1
  fi

  if [[ "$use_unzip" -eq 1 ]]; then
    if ! command -v unzip >/dev/null 2>&1; then
      echo "error: EZKEY_16KB_FORCE_ZIP_EXTRACTOR=unzip but unzip is not on PATH" >&2
      return 2
    fi
    echo "extract: unzip"
    unzip -q -o "$archive" -d "$dest_dir"
    return $?
  fi

  # force=python, or auto with unzip missing
  py_bin="$(resolve_python_for_zip_extract)" || {
    cat >&2 <<EOF
error: unzip is not on PATH, and no working Python 3 was found (tried python3, python, py -3).
The 16 KB alignment gate needs one of them to extract .so files from the APK/AAB.
On Windows Git Bash: install Python from python.org (or use py -3), and/or set EZKEY_PYTHON
to the real interpreter. Recent Git for Windows builds may omit unzip.exe — Python is enough.
EOF
    return 2
  }
  archive_py="$(path_for_python_zip_extract "$archive")"
  dest_py="$(path_for_python_zip_extract "$dest_dir")"
  echo "extract: python (${py_bin})"
  _zip_extract_run_python "$py_bin" -c "
import os
import sys
import zipfile

archive = sys.argv[1]
dest = sys.argv[2]
os.makedirs(dest, exist_ok=True)
with zipfile.ZipFile(archive) as zf:
    zf.extractall(dest)
" "$archive_py" "$dest_py"
}
