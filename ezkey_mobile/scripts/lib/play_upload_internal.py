#!/usr/bin/env python3
# Copyright (c) 2026 Ezkey contributors.
# SPDX-License-Identifier: Apache-2.0
#
# Android Publisher API v3 helper for uploading a signed AAB to the Play
# *internal* track only. Invoked by scripts/play-upload-internal.sh.
#
# Prerequisites (host, not app build):
#   pip install -r scripts/requirements-play-upload.txt
#
# Never prints service-account JSON contents.
#
# AAB manifests are aapt2 protobuf (aapt.pb.XmlNode), not binary AXML.
# See frameworks/base/tools/aapt2/Resources.proto.

from __future__ import annotations

import argparse
import os
import re
import struct
import subprocess
import sys
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Any

PACKAGE_NAME = "org.ezkey.mobile"
INTERNAL_TRACK = "internal"
# android:versionCode / android:versionName resource ids
_VERSION_CODE_ATTR = 0x0101021B
_VERSION_NAME_ATTR = 0x0101021C
_TYPE_INT_DEC = 0x10
_TYPE_INT_HEX = 0x11
# Binary AXML file magic (ResChunk RES_XML_TYPE=0x0003, headerSize=8)
_AXML_MAGIC = b"\x03\x00\x08\x00"

_WIRE_VARINT = 0
_WIRE_64 = 1
_WIRE_LEN = 2
_WIRE_32 = 5

# Play Console release name: "4 (0.1.0-alpha)" — code then human versionName.
_RELEASE_NAME_RE = re.compile(r"^\s*(\d+)\s*\((.+)\)\s*$")


@dataclass(frozen=True)
class VersionInfo:
    """AAB identity from AndroidManifest."""

    version_code: int
    version_name: str


def format_release_name(version_code: int, version_name: str) -> str:
    """Play Console release display name: '<versionCode> (<versionName>)'."""
    name = (version_name or "").strip() or "unknown"
    return f"{version_code} ({name})"


def parse_version_name_from_release_name(release_name: str | None) -> str | None:
    """Extract versionName from a Play release name, if present."""
    if not release_name:
        return None
    text = release_name.strip()
    if not text:
        return None
    match = _RELEASE_NAME_RE.match(text)
    if match:
        return match.group(2).strip() or None
    # Bare versionName (e.g. Console default before this script named releases).
    return text


def read_version_info_from_aab(aab_path: Path) -> VersionInfo:
    """Extract versionCode + versionName from an AAB's base AndroidManifest.xml."""
    with zipfile.ZipFile(aab_path) as zf:
        try:
            data = zf.read("base/manifest/AndroidManifest.xml")
        except KeyError as exc:
            raise ValueError(
                f"AAB missing base/manifest/AndroidManifest.xml: {aab_path}"
            ) from exc
    try:
        return version_info_from_manifest_bytes(data)
    except ValueError as primary:
        fallback_code = _version_code_via_bundletool(aab_path)
        if fallback_code is not None:
            fallback_name = _version_name_via_bundletool(aab_path) or ""
            return VersionInfo(fallback_code, fallback_name)
        raise primary


def read_version_code_from_aab(aab_path: Path) -> int:
    """Extract android:versionCode from an AAB (compat wrapper)."""
    return read_version_info_from_aab(aab_path).version_code


def version_info_from_manifest_bytes(data: bytes) -> VersionInfo:
    """Decode versionCode + versionName from AAB proto XmlNode or binary AXML."""
    if len(data) < 4:
        raise ValueError("AndroidManifest.xml too small")
    if data.startswith(_AXML_MAGIC):
        code = _version_code_from_axml(data)
        return VersionInfo(code, "")
    return _version_info_from_proto_xml(data)


def version_code_from_manifest_bytes(data: bytes) -> int:
    """Decode versionCode only (compat wrapper)."""
    return version_info_from_manifest_bytes(data).version_code


def _version_code_via_bundletool(aab_path: Path) -> int | None:
    text = _bundletool_xpath(aab_path, "/manifest/@android:versionCode")
    if text is None:
        return None
    try:
        return int(text)
    except ValueError:
        print(
            f"Warning: bundletool returned non-integer versionCode: {text!r}",
            file=sys.stderr,
        )
        return None


def _version_name_via_bundletool(aab_path: Path) -> str | None:
    return _bundletool_xpath(aab_path, "/manifest/@android:versionName")


def _bundletool_xpath(aab_path: Path, xpath: str) -> str | None:
    jar = os.environ.get("BUNDLETOOL_JAR", "").strip()
    if not jar:
        return None
    jar_path = Path(jar).expanduser()
    if not jar_path.is_file():
        print(
            f"Warning: BUNDLETOOL_JAR set but not found: {jar_path}",
            file=sys.stderr,
        )
        return None
    cmd = [
        "java",
        "-jar",
        str(jar_path),
        "dump",
        "manifest",
        f"--bundle={aab_path}",
        f"--xpath={xpath}",
    ]
    try:
        proc = subprocess.run(
            cmd, check=True, capture_output=True, text=True, timeout=120
        )
    except (OSError, subprocess.SubprocessError) as exc:
        print(f"Warning: bundletool fallback failed: {exc}", file=sys.stderr)
        return None
    text = (proc.stdout or "").strip()
    return text or None


# --- protobuf (aapt.pb.XmlNode) walker ---------------------------------


def _read_varint(buf: bytes, pos: int) -> tuple[int, int]:
    result = 0
    shift = 0
    while pos < len(buf):
        byte = buf[pos]
        pos += 1
        result |= (byte & 0x7F) << shift
        if not (byte & 0x80):
            return result, pos
        shift += 7
        if shift > 70:
            raise ValueError("varint too long")
    raise ValueError("truncated varint")


def _skip_field(buf: bytes, pos: int, wire: int) -> int:
    if wire == _WIRE_VARINT:
        _, pos = _read_varint(buf, pos)
        return pos
    if wire == _WIRE_64:
        return pos + 8
    if wire == _WIRE_32:
        return pos + 4
    if wire == _WIRE_LEN:
        length, pos = _read_varint(buf, pos)
        return pos + length
    raise ValueError(f"unsupported wire type {wire}")


def _read_len_payload(buf: bytes, pos: int) -> tuple[bytes, int]:
    length, pos = _read_varint(buf, pos)
    end = pos + length
    if end > len(buf):
        raise ValueError("truncated length-delimited field")
    return buf[pos:end], end


def _as_signed_int32(n: int) -> int:
    n &= 0xFFFFFFFF
    if n >= 0x80000000:
        return n - 0x100000000
    return n


def _version_info_from_proto_xml(data: bytes) -> VersionInfo:
    """Walk aapt.pb.XmlNode for android:versionCode and versionName."""
    pos = 0
    while pos < len(data):
        tag, pos = _read_varint(data, pos)
        field, wire = tag >> 3, tag & 7
        if field == 1 and wire == _WIRE_LEN:  # XmlNode.element
            payload, pos = _read_len_payload(data, pos)
            found = _find_version_info_in_element(payload, depth=0)
            if found is not None and found.version_code is not None:
                return VersionInfo(
                    found.version_code, found.version_name or ""
                )
        elif field == 2 and wire == _WIRE_LEN:  # XmlNode.text — ignore
            _, pos = _read_len_payload(data, pos)
        else:
            pos = _skip_field(data, pos, wire)
    raise ValueError("versionCode not found in protobuf AndroidManifest.xml")


@dataclass
class _PartialVersion:
    version_code: int | None = None
    version_name: str | None = None


def _find_version_info_in_element(buf: bytes, depth: int) -> _PartialVersion | None:
    if depth > 64:
        raise ValueError("protobuf XmlNode nesting too deep")
    partial = _PartialVersion()
    pos = 0
    while pos < len(buf):
        tag, pos = _read_varint(buf, pos)
        field, wire = tag >> 3, tag & 7
        if field == 4 and wire == _WIRE_LEN:  # XmlElement.attribute
            payload, pos = _read_len_payload(buf, pos)
            _apply_attribute(payload, partial)
        elif field == 5 and wire == _WIRE_LEN:  # XmlElement.child (XmlNode)
            child, pos = _read_len_payload(buf, pos)
            cpos = 0
            while cpos < len(child):
                ctag, cpos = _read_varint(child, cpos)
                cfield, cwire = ctag >> 3, ctag & 7
                if cfield == 1 and cwire == _WIRE_LEN:
                    el, cpos = _read_len_payload(child, cpos)
                    child_partial = _find_version_info_in_element(el, depth + 1)
                    if child_partial is not None:
                        if (
                            partial.version_code is None
                            and child_partial.version_code is not None
                        ):
                            partial.version_code = child_partial.version_code
                        if (
                            not partial.version_name
                            and child_partial.version_name
                        ):
                            partial.version_name = child_partial.version_name
                else:
                    cpos = _skip_field(child, cpos, cwire)
        else:
            pos = _skip_field(buf, pos, wire)
    if partial.version_code is None and not partial.version_name:
        return None
    return partial


def _apply_attribute(buf: bytes, partial: _PartialVersion) -> None:
    name = ""
    value_str = ""
    resource_id = 0
    compiled_int: int | None = None
    compiled_str: str | None = None
    pos = 0
    while pos < len(buf):
        tag, pos = _read_varint(buf, pos)
        field, wire = tag >> 3, tag & 7
        if field == 2 and wire == _WIRE_LEN:  # name
            raw, pos = _read_len_payload(buf, pos)
            name = raw.decode("utf-8", errors="replace")
        elif field == 3 and wire == _WIRE_LEN:  # value
            raw, pos = _read_len_payload(buf, pos)
            value_str = raw.decode("utf-8", errors="replace")
        elif field == 5 and wire == _WIRE_VARINT:  # resource_id
            resource_id, pos = _read_varint(buf, pos)
            resource_id &= 0xFFFFFFFF
        elif field == 6 and wire == _WIRE_LEN:  # compiled_item
            item, pos = _read_len_payload(buf, pos)
            compiled_int, compiled_str = _values_from_item(item)
        else:
            pos = _skip_field(buf, pos, wire)

    is_vc = resource_id == _VERSION_CODE_ATTR or name == "versionCode"
    is_vn = resource_id == _VERSION_NAME_ATTR or name == "versionName"
    if is_vc:
        if compiled_int is not None:
            partial.version_code = compiled_int
        elif value_str:
            partial.version_code = int(value_str, 0)
    elif is_vn:
        if value_str:
            partial.version_name = value_str
        elif compiled_str:
            partial.version_name = compiled_str


def _values_from_item(buf: bytes) -> tuple[int | None, str | None]:
    """Extract optional int and/or string from aapt.pb.Item."""
    pos = 0
    while pos < len(buf):
        tag, pos = _read_varint(buf, pos)
        field, wire = tag >> 3, tag & 7
        if field == 2 and wire == _WIRE_LEN:  # String { value = 1 }
            inner, pos = _read_len_payload(buf, pos)
            return None, _string_from_string_wrapper(inner)
        if field == 7 and wire == _WIRE_LEN:  # Primitive
            inner, pos = _read_len_payload(buf, pos)
            return _int_from_primitive(inner), None
        pos = _skip_field(buf, pos, wire)
    return None, None


def _string_from_string_wrapper(buf: bytes) -> str | None:
    pos = 0
    while pos < len(buf):
        tag, pos = _read_varint(buf, pos)
        field, wire = tag >> 3, tag & 7
        if field == 1 and wire == _WIRE_LEN:
            raw, pos = _read_len_payload(buf, pos)
            return raw.decode("utf-8", errors="replace")
        pos = _skip_field(buf, pos, wire)
    return None


def _int_from_primitive(buf: bytes) -> int | None:
    """
    Decode aapt.pb.Primitive integer fields.

    Current AOSP Resources.proto: int_decimal_value = 6, int_hexadecimal_value = 7.
    Older schemas used 4 / 5 — accept both.
    """
    pos = 0
    while pos < len(buf):
        tag, pos = _read_varint(buf, pos)
        field, wire = tag >> 3, tag & 7
        if wire == _WIRE_VARINT and field in (4, 5, 6, 7):
            raw, pos = _read_varint(buf, pos)
            if field in (4, 6):
                return _as_signed_int32(raw)
            return int(raw & 0xFFFFFFFF)
        pos = _skip_field(buf, pos, wire)
    return None


# --- binary AXML (APK-style; rare inside modern AABs) ------------------


def _version_code_from_axml(data: bytes) -> int:
    """Scan binary AndroidManifest for android:versionCode (INT_DEC/HEX)."""
    try:
        return _version_code_via_chunks(data)
    except ValueError:
        return _version_code_via_raw_scan(data)


def _version_code_via_chunks(data: bytes) -> int:
    offset = 0
    while offset + 8 <= len(data):
        chunk_type, header_size, chunk_size = struct.unpack_from("<HHI", data, offset)
        if chunk_size < 8 or offset + chunk_size > len(data):
            break
        if chunk_type == 0x0102 and header_size >= 16:
            node_base = offset
            attr_ext = node_base + 16
            if attr_ext + 20 > offset + chunk_size:
                offset += chunk_size
                continue
            (
                _ns,
                _name,
                attribute_start,
                attribute_size,
                attribute_count,
                _id_index,
                _class_index,
                _style_index,
            ) = struct.unpack_from("<IIHHHHHH", data, attr_ext)
            if attribute_size < 20:
                offset += chunk_size
                continue
            attrs_base = attr_ext + attribute_start
            for i in range(attribute_count):
                attr_off = attrs_base + i * attribute_size
                if attr_off + 20 > offset + chunk_size:
                    break
                (
                    _attr_ns,
                    attr_name,
                    _raw,
                    _value_size,
                    _res0,
                    value_type,
                    value_data,
                ) = struct.unpack_from("<IIIHBBI", data, attr_off)
                if attr_name == _VERSION_CODE_ATTR and value_type in (
                    _TYPE_INT_DEC,
                    _TYPE_INT_HEX,
                ):
                    return int(value_data)
        offset += chunk_size
    raise ValueError("versionCode not found in structured AXML walk")


def _version_code_via_raw_scan(data: bytes) -> int:
    needle = struct.pack("<I", _VERSION_CODE_ATTR)
    start = 0
    while True:
        idx = data.find(needle, start)
        if idx < 0:
            break
        typed_off = idx + 8
        if typed_off + 8 <= len(data):
            _size, _res0, value_type, value_data = struct.unpack_from(
                "<HBBI", data, typed_off
            )
            if value_type in (_TYPE_INT_DEC, _TYPE_INT_HEX):
                return int(value_data)
        start = idx + 4
    raise ValueError("versionCode not found in AndroidManifest.xml")


def highest_version_code_from_tracks(tracks_payload: dict[str, Any]) -> int:
    """Return the max versionCode across all tracks in an edits.tracks.list response."""
    highest = 0
    for track in tracks_payload.get("tracks") or []:
        for release in track.get("releases") or []:
            for code in release.get("versionCodes") or []:
                try:
                    highest = max(highest, int(code))
                except (TypeError, ValueError):
                    continue
    return highest


def version_names_on_tracks(tracks_payload: dict[str, Any]) -> set[str]:
    """Collect versionName strings visible on Play (from release name fields)."""
    names: set[str] = set()
    for track in tracks_payload.get("tracks") or []:
        for release in track.get("releases") or []:
            parsed = parse_version_name_from_release_name(release.get("name"))
            if parsed:
                names.add(parsed)
    return names


# Play release notes locales shipped for Ezkey Mobile.
REQUIRED_NOTE_LANGUAGES = ("en-CA", "fr-CA")
PLAY_RELEASE_NOTES_MAX_CHARS = 500
_FENCE_BLOCK_RE = re.compile(r"```[^\n]*\n(.*?)```", re.DOTALL)
_NOTE_TAG_RE = re.compile(
    r"<(?P<lang>en-CA|fr-CA)>\n?(?P<body>.*?)\n?</(?P=lang)>",
    re.DOTALL,
)


@dataclass(frozen=True)
class ReleaseNotes:
    """Play track release notes for en-CA and fr-CA."""

    texts: dict[str, str]

    def as_api_payload(self) -> list[dict[str, str]]:
        """Shape expected by Android Publisher tracks.update releaseNotes."""
        return [
            {"language": lang, "text": self.texts[lang]}
            for lang in REQUIRED_NOTE_LANGUAGES
        ]


def parse_release_notes_file(path: Path) -> ReleaseNotes:
    """
    Extract en-CA / fr-CA notes from an archive markdown file.

    Rule: take the first fenced code block that contains both ``<en-CA>`` and
    ``<fr-CA>`` tags; use the text inside each tag (one leading and one trailing
    newline stripped if present).
    """
    raw = path.read_text(encoding="utf-8")
    for match in _FENCE_BLOCK_RE.finditer(raw):
        block = match.group(1)
        if "<en-CA>" not in block or "<fr-CA>" not in block:
            continue
        found: dict[str, str] = {}
        for tag_match in _NOTE_TAG_RE.finditer(block):
            lang = tag_match.group("lang")
            body = tag_match.group("body")
            if body.startswith("\n"):
                body = body[1:]
            if body.endswith("\n"):
                body = body[:-1]
            found[lang] = body
        missing = [lang for lang in REQUIRED_NOTE_LANGUAGES if lang not in found]
        if missing:
            raise ValueError(
                f"Release notes file {path} is missing language tag(s): "
                + ", ".join(missing)
            )
        return ReleaseNotes(texts={lang: found[lang] for lang in REQUIRED_NOTE_LANGUAGES})
    raise ValueError(
        f"Release notes file {path} has no fenced block with both "
        "<en-CA> and <fr-CA> tags"
    )


def validate_release_notes(notes: ReleaseNotes) -> None:
    """Fail closed when a language is empty or over the Play 500-character limit."""
    for lang in REQUIRED_NOTE_LANGUAGES:
        text = notes.texts.get(lang, "")
        if not text.strip():
            raise ValueError(f"Release notes for {lang} are empty")
        length = len(text)
        if length > PLAY_RELEASE_NOTES_MAX_CHARS:
            raise ValueError(
                f"Release notes for {lang} are {length} characters "
                f"(max {PLAY_RELEASE_NOTES_MAX_CHARS})"
            )


def load_and_validate_release_notes(path: Path) -> ReleaseNotes:
    """Parse then validate; used by upload and offline self-tests."""
    notes = parse_release_notes_file(path)
    validate_release_notes(notes)
    return notes


def _print_release_notes(notes: ReleaseNotes) -> None:
    for lang in REQUIRED_NOTE_LANGUAGES:
        text = notes.texts[lang]
        print(f"Release notes {lang}: {len(text)} characters")
        print(text)
        print("---")


def _build_service(json_path: Path):
    try:
        from google.oauth2 import service_account
        from googleapiclient.discovery import build
    except ImportError as exc:
        raise SystemExit(
            "Missing Python deps for Play upload. Install with:\n"
            "  pip install -r ezkey_mobile/scripts/requirements-play-upload.txt\n"
            f"({exc})"
        ) from exc

    scopes = ["https://www.googleapis.com/auth/androidpublisher"]
    credentials = service_account.Credentials.from_service_account_file(
        str(json_path), scopes=scopes
    )
    return build("androidpublisher", "v3", credentials=credentials, cache_discovery=False)


def _is_deleted_edit_error(exc: BaseException) -> bool:
    """True when Play reports the current edit was invalidated (often concurrency)."""
    text = str(exc)
    return "This Edit has been deleted" in text or "edit has been deleted" in text.lower()


def _run_upload(
    *,
    aab_path: Path,
    json_path: Path,
    status: str,
    dry_run: bool,
    release_name_override: str | None,
    allow_same_version_name: bool,
    release_notes: ReleaseNotes | None,
) -> int:
    from googleapiclient.http import MediaFileUpload

    info = read_version_info_from_aab(aab_path)
    release_name = (release_name_override or "").strip() or format_release_name(
        info.version_code, info.version_name
    )
    print(
        f"AAB versionCode={info.version_code} versionName={info.version_name!r} "
        f"package={PACKAGE_NAME}"
    )
    print(f"Play release name: {release_name}")
    if release_notes is not None:
        _print_release_notes(release_notes)
    else:
        print(
            "WARNING: --release-notes-file was not set. "
            "Play track notes will not be uploaded. "
            "Draft EN/FR notes, archive under docs/play-release-notes/, "
            "and pass --release-notes-file from vc8 on "
            "(see MOBILE_PLAY_PUBLISHING.md § Release notes)."
        )

    service = _build_service(json_path)
    edit = service.edits().insert(body={}, packageName=PACKAGE_NAME).execute()
    edit_id = edit["id"]
    print(f"Opened edit id={edit_id}")

    try:
        try:
            tracks_payload = (
                service.edits()
                .tracks()
                .list(packageName=PACKAGE_NAME, editId=edit_id)
                .execute()
            )
            print("Tracks / releases (versionCodes):")
            for track in tracks_payload.get("tracks") or []:
                track_name = track.get("track", "?")
                releases = track.get("releases") or []
                if not releases:
                    print(f"  {track_name}: (no releases)")
                    continue
                for release in releases:
                    codes = release.get("versionCodes") or []
                    rel_status = release.get("status", "?")
                    rel_name = release.get("name", "")
                    print(
                        f"  {track_name}: status={rel_status} "
                        f"versionCodes={codes} name={rel_name!r}"
                    )

            highest = highest_version_code_from_tracks(tracks_payload)
            print(f"Highest versionCode on any track: {highest}")
            if info.version_code <= highest:
                print(
                    f"Refusing upload: AAB versionCode {info.version_code} is not strictly "
                    f"greater than highest on Play ({highest}).",
                    file=sys.stderr,
                )
                return 1

            play_names = version_names_on_tracks(tracks_payload)
            if info.version_name and info.version_name in play_names:
                # One product cut can ship several Play uploads. versionCode is what
                # must increase; the release name already carries both numbers.
                print(
                    "WARNING: AAB versionName "
                    f"{info.version_name!r} already appears on a Play release name "
                    f"({sorted(play_names)}). Continuing: uploads of one product cut "
                    "share versionName. versionCode must still increase. "
                    "The release name '<versionCode> (<versionName>)' tells them apart."
                )
                if allow_same_version_name:
                    print("(--allow-same-version-name is set; that is the default posture.)")

            if dry_run:
                print(
                    "Dry-run: skipping bundles.upload / tracks.update / commit; "
                    "deleting edit."
                )
                return 0

            print(f"Uploading AAB to edit (track={INTERNAL_TRACK}, status={status})…")
            media = MediaFileUpload(
                str(aab_path),
                mimetype="application/octet-stream",
                resumable=True,
            )
            bundle = (
                service.edits()
                .bundles()
                .upload(packageName=PACKAGE_NAME, editId=edit_id, media_body=media)
                .execute()
            )
            uploaded_vc = int(bundle.get("versionCode", info.version_code))
            print(f"Uploaded bundle versionCode={uploaded_vc}")
            if not (release_name_override or "").strip():
                release_name = format_release_name(uploaded_vc, info.version_name)

            release_entry: dict[str, Any] = {
                "name": release_name,
                "versionCodes": [str(uploaded_vc)],
                "status": status,
            }
            if release_notes is not None:
                release_entry["releaseNotes"] = release_notes.as_api_payload()
            track_body = {
                "track": INTERNAL_TRACK,
                "releases": [release_entry],
            }
            service.edits().tracks().update(
                packageName=PACKAGE_NAME,
                editId=edit_id,
                track=INTERNAL_TRACK,
                body=track_body,
            ).execute()
            print(
                f"Updated track '{INTERNAL_TRACK}' status={status} name={release_name!r}"
            )
            if release_notes is not None:
                print(
                    "Attached releaseNotes for "
                    + ", ".join(REQUIRED_NOTE_LANGUAGES)
                )

            service.edits().commit(packageName=PACKAGE_NAME, editId=edit_id).execute()
            print("Committed edit.")
            edit_id = None  # committed; do not delete
            return 0
        except Exception as exc:  # noqa: BLE001 — surface Play edit concurrency clearly
            if _is_deleted_edit_error(exc):
                print(
                    "ERROR: Play reported 'This Edit has been deleted.' — another edit "
                    "was opened concurrently; run uploads serially "
                    "(dry-run first, then the real upload after it exits). "
                    "See MOBILE_PLAY_PUBLISHING.md.",
                    file=sys.stderr,
                )
                print(f"Detail: {exc}", file=sys.stderr)
                return 1
            raise
    finally:
        if edit_id is not None:
            try:
                service.edits().delete(
                    packageName=PACKAGE_NAME, editId=edit_id
                ).execute()
                print(f"Deleted edit id={edit_id}")
            except Exception as exc:  # noqa: BLE001 — best-effort cleanup
                print(f"Warning: failed to delete edit {edit_id}: {exc}", file=sys.stderr)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Upload a signed AAB to Play internal track (draft by default)."
    )
    parser.add_argument("aab", type=Path, nargs="?", help="Path to signed .aab")
    parser.add_argument(
        "--json",
        type=Path,
        required=False,
        help="Service account JSON path (from EZKEY_PLAY_SERVICE_ACCOUNT_JSON)",
    )
    parser.add_argument(
        "--status",
        choices=("draft", "completed"),
        default="draft",
        help="Release status on the internal track (default: draft)",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Auth + list tracks/versionCodes, then delete edit without committing",
    )
    parser.add_argument(
        "--release-name",
        default=None,
        help="Override Play release name (default: '<versionCode> (<versionName>)')",
    )
    parser.add_argument(
        "--allow-same-version-name",
        action="store_true",
        help="No-op. Same versionName is allowed; versionCode must still increase. Kept so existing commands work.",
    )
    parser.add_argument(
        "--release-notes-file",
        type=Path,
        default=None,
        help=(
            "Archive markdown with <en-CA>/<fr-CA> tags "
            "(see MOBILE_PLAY_PUBLISHING.md § Release notes)"
        ),
    )
    parser.add_argument(
        "--print-version-code",
        action="store_true",
        help="Only print versionCode from the AAB and exit (no API calls)",
    )
    parser.add_argument(
        "--print-version-info",
        action="store_true",
        help="Print versionCode and versionName from the AAB and exit",
    )
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="Run offline unit checks and exit",
    )
    args = parser.parse_args(argv)

    if args.self_test:
        return _self_test()

    if args.aab is None:
        parser.error("aab path is required unless --self-test")

    aab_path = args.aab.expanduser().resolve()
    if not aab_path.is_file():
        print(f"AAB not found: {aab_path}", file=sys.stderr)
        return 1
    if aab_path.suffix.lower() != ".aab":
        print(f"Expected a .aab file, got: {aab_path}", file=sys.stderr)
        return 1

    if args.print_version_code:
        print(read_version_code_from_aab(aab_path))
        return 0

    if args.print_version_info:
        info = read_version_info_from_aab(aab_path)
        print(f"{info.version_code}\t{info.version_name}")
        return 0

    release_notes: ReleaseNotes | None = None
    if args.release_notes_file is not None:
        notes_path = args.release_notes_file.expanduser().resolve()
        if not notes_path.is_file():
            print(f"Release notes file not found: {notes_path}", file=sys.stderr)
            return 1
        try:
            release_notes = load_and_validate_release_notes(notes_path)
        except ValueError as exc:
            print(f"ERROR: {exc}", file=sys.stderr)
            return 1

    if args.json is None:
        print("--json is required for upload / dry-run", file=sys.stderr)
        return 1
    json_path = args.json.expanduser().resolve()
    if not json_path.is_file():
        print(
            f"Service account JSON not found: {json_path}\n"
            "Set EZKEY_PLAY_SERVICE_ACCOUNT_JSON to an existing key file "
            "(outside the repo).",
            file=sys.stderr,
        )
        return 1

    return _run_upload(
        aab_path=aab_path,
        json_path=json_path,
        status=args.status,
        dry_run=args.dry_run,
        release_name_override=args.release_name,
        allow_same_version_name=args.allow_same_version_name,
        release_notes=release_notes,
    )


def _parser_edge_self_checks(check) -> None:
    """Offline edges the Play preflight depends on and the proto fixture does not hit."""

    def enc_varint(value: int) -> bytes:
        out = bytearray()
        while True:
            byte = value & 0x7F
            value >>= 7
            if value:
                out.append(byte | 0x80)
            else:
                out.append(byte)
                return bytes(out)

    def enc_len(field: int, payload: bytes) -> bytes:
        return enc_varint((field << 3) | _WIRE_LEN) + enc_varint(len(payload)) + payload

    def enc_var(field: int, value: int) -> bytes:
        return enc_varint((field << 3) | _WIRE_VARINT) + enc_varint(value)

    def node_with_attribute(attribute: bytes) -> bytes:
        return enc_len(1, enc_len(4, attribute))

    check(
        "highest_version_code skips non-integers",
        highest_version_code_from_tracks(
            {
                "tracks": [
                    {"releases": [{"versionCodes": ["nope", None, "", "7", "3"]}]}
                ]
            }
        )
        == 7,
    )
    check(
        "blank release name is None",
        parse_version_name_from_release_name("   ") is None,
    )
    check(
        "missing release name is None",
        parse_version_name_from_release_name(None) is None,
    )

    try:
        version_info_from_manifest_bytes(b"ab")
        check("manifest shorter than 4 bytes raises", False)
    except ValueError as exc:
        check("manifest shorter than 4 bytes raises", "too small" in str(exc))

    truncated = enc_varint((1 << 3) | _WIRE_LEN) + enc_varint(20) + b"\x01\x02"
    try:
        version_info_from_manifest_bytes(truncated)
        check("truncated protobuf manifest raises", False)
    except ValueError as exc:
        check("truncated protobuf manifest raises", "truncated" in str(exc))

    hex_string = node_with_attribute(
        enc_len(2, b"versionCode") + enc_len(3, b"0x2a")
    )
    check(
        "versionCode from hex string 0x2a",
        version_info_from_manifest_bytes(hex_string).version_code == 42,
    )

    def compiled_code(primitive_field: int, primitive_value: int) -> VersionInfo:
        item = enc_len(7, enc_var(primitive_field, primitive_value))
        attr = enc_var(5, _VERSION_CODE_ATTR) + enc_len(6, item)
        return version_info_from_manifest_bytes(node_with_attribute(attr))

    check(
        "versionCode from current primitive field 6",
        compiled_code(6, 42).version_code == 42,
    )
    check(
        "versionCode from legacy primitive field 4",
        compiled_code(4, 9).version_code == 9,
    )
    check(
        "versionCode from hex primitive field 7",
        compiled_code(7, 0x2A).version_code == 42,
    )
    check(
        "decimal primitive field 6 is signed int32",
        compiled_code(6, 0xFFFFFFFF).version_code == -1,
    )

    name_item = enc_len(2, enc_len(1, b"1.2.3-alpha"))
    name_attr = enc_len(2, b"versionName") + enc_len(6, name_item)
    code_attr = enc_len(2, b"versionCode") + enc_len(3, b"7")
    child = enc_len(1, enc_len(4, name_attr))
    parent = enc_len(4, code_attr) + enc_len(5, child)
    merged = version_info_from_manifest_bytes(enc_len(1, parent))
    check(
        "child versionName fills when parent has only versionCode",
        merged.version_name == "1.2.3-alpha",
    )
    check("parent versionCode is kept", merged.version_code == 7)

    child_code = enc_len(2, b"versionCode") + enc_len(3, b"9")
    child_node = enc_len(1, enc_len(4, child_code))
    parent_wins = enc_len(4, code_attr) + enc_len(5, child_node)
    check(
        "parent versionCode wins over a child versionCode",
        version_info_from_manifest_bytes(enc_len(1, parent_wins)).version_code == 7,
    )

    inner = b""
    for _ in range(70):
        inner = enc_len(5, enc_len(1, inner))
    try:
        version_info_from_manifest_bytes(enc_len(1, inner))
        check("protobuf XmlNode nesting over 64 raises", False)
    except ValueError as exc:
        check("protobuf XmlNode nesting over 64 raises", "nesting too deep" in str(exc))

    import tempfile

    with tempfile.TemporaryDirectory() as tmp:
        aab = Path(tmp) / "empty.aab"
        with zipfile.ZipFile(aab, "w") as zf:
            zf.writestr("META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\n")
        try:
            read_version_info_from_aab(aab)
            check("AAB missing AndroidManifest raises", False)
        except ValueError as exc:
            check(
                "AAB missing AndroidManifest raises",
                "AndroidManifest.xml" in str(exc),
            )


def _fixture_proto_manifest_path() -> Path:
    return Path(__file__).resolve().parent.parent / "fixtures" / (
        "aab-proto-manifest-vc42.bin"
    )


def _sample_notes_markdown(*, en: str, fr: str, fence_lang: str = "") -> str:
    fence = f"```{fence_lang}".rstrip()
    return (
        "# title\n\nSome prose.\n\n"
        f"{fence}\n"
        f"<en-CA>\n{en}\n</en-CA>\n"
        f"<fr-CA>\n{fr}\n</fr-CA>\n"
        "```\n"
    )


def _release_notes_self_checks(check) -> None:
    """Parse, validate, and payload-shape checks for --release-notes-file."""
    import tempfile

    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        good = root / "good.md"
        good.write_text(
            _sample_notes_markdown(en="Hello EN", fr="Bonjour FR"),
            encoding="utf-8",
        )
        notes = load_and_validate_release_notes(good)
        check("parse en-CA body", notes.texts["en-CA"] == "Hello EN")
        check("parse fr-CA body", notes.texts["fr-CA"] == "Bonjour FR")
        payload = notes.as_api_payload()
        check(
            "payload shape languages",
            payload
            == [
                {"language": "en-CA", "text": "Hello EN"},
                {"language": "fr-CA", "text": "Bonjour FR"},
            ],
        )

        over = root / "over.md"
        over.write_text(
            _sample_notes_markdown(en="x" * 501, fr="ok"),
            encoding="utf-8",
        )
        try:
            load_and_validate_release_notes(over)
            check("over-limit en-CA raises", False)
        except ValueError as exc:
            check(
                "over-limit en-CA raises",
                "en-CA" in str(exc) and "501" in str(exc),
            )

        missing_fr = root / "missing-fr.md"
        missing_fr.write_text(
            "# t\n\n```\n<en-CA>\nonly english\n</en-CA>\n```\n",
            encoding="utf-8",
        )
        try:
            parse_release_notes_file(missing_fr)
            check("missing fr-CA fence raises", False)
        except ValueError as exc:
            check(
                "missing fr-CA fence raises",
                "fr-CA" in str(exc) or "fenced block" in str(exc),
            )

        empty_en = root / "empty-en.md"
        empty_en.write_text(
            _sample_notes_markdown(en="   ", fr="Bonjour"),
            encoding="utf-8",
        )
        try:
            load_and_validate_release_notes(empty_en)
            check("empty en-CA raises", False)
        except ValueError as exc:
            check("empty en-CA raises", "en-CA" in str(exc) and "empty" in str(exc))

        # Exact published vc7 archive must parse within limits when present.
        vc7 = (
            Path(__file__).resolve().parent.parent.parent
            / "docs"
            / "play-release-notes"
            / "vc7-0.2.0.md"
        )
        if vc7.is_file():
            vc7_notes = load_and_validate_release_notes(vc7)
            check(
                "vc7 archive en-CA length == 470",
                len(vc7_notes.texts["en-CA"]) == 470,
            )
            check(
                "vc7 archive fr-CA length == 500",
                len(vc7_notes.texts["fr-CA"]) == 500,
            )
        else:
            check("vc7 archive present for self-test", False)


def _self_test() -> int:
    import tempfile

    failures = 0

    def check(label: str, cond: bool) -> None:
        nonlocal failures
        if cond:
            print(f"  OK  {label}")
        else:
            print(f"  FAIL {label}", file=sys.stderr)
            failures += 1

    check(
        "highest_version_code empty tracks → 0",
        highest_version_code_from_tracks({}) == 0,
    )
    check(
        "highest_version_code across tracks",
        highest_version_code_from_tracks(
            {
                "tracks": [
                    {
                        "track": "internal",
                        "releases": [
                            {"versionCodes": ["2", "3"], "status": "completed"}
                        ],
                    },
                    {
                        "track": "production",
                        "releases": [{"versionCodes": ["1"], "status": "completed"}],
                    },
                ]
            }
        )
        == 3,
    )

    check(
        "format_release_name",
        format_release_name(4, "0.1.0-alpha") == "4 (0.1.0-alpha)",
    )
    check(
        "deleted-edit error detection",
        _is_deleted_edit_error(RuntimeError("HttpError 400 This Edit has been deleted.")),
    )
    check(
        "deleted-edit detection ignores unrelated errors",
        not _is_deleted_edit_error(RuntimeError("versionCode too low")),
    )
    check(
        "parse release name with code",
        parse_version_name_from_release_name("3 (0.1.0-alpha)") == "0.1.0-alpha",
    )
    check(
        "parse bare release name",
        parse_version_name_from_release_name("0.1.0-alpha") == "0.1.0-alpha",
    )
    check(
        "version_names_on_tracks",
        version_names_on_tracks(
            {
                "tracks": [
                    {
                        "track": "internal",
                        "releases": [
                            {
                                "name": "0.1.0-alpha",
                                "versionCodes": ["4"],
                                "status": "completed",
                            }
                        ],
                    },
                    {
                        "track": "alpha",
                        "releases": [
                            {
                                "name": "3 (0.1.0-alpha)",
                                "versionCodes": ["3"],
                                "status": "completed",
                            }
                        ],
                    },
                ]
            }
        )
        == {"0.1.0-alpha"},
    )
    _parser_edge_self_checks(check)
    _release_notes_self_checks(check)

    fixture = _fixture_proto_manifest_path()
    check("proto fixture file exists", fixture.is_file())
    if fixture.is_file():
        proto_bytes = fixture.read_bytes()
        check("proto fixture starts with 0x0a (not AXML magic)", proto_bytes[:1] == b"\n")
        check("proto fixture is not AXML magic", not proto_bytes.startswith(_AXML_MAGIC))
        try:
            info = version_info_from_manifest_bytes(proto_bytes)
            check(f"proto fixture versionCode == 42 (got {info.version_code})", info.version_code == 42)
            check(
                f"proto fixture versionName == 0.1.0-alpha (got {info.version_name!r})",
                info.version_name == "0.1.0-alpha",
            )
            check(
                "default release name from fixture",
                format_release_name(info.version_code, info.version_name)
                == "42 (0.1.0-alpha)",
            )
        except ValueError as exc:
            check(f"proto fixture decode ({exc})", False)

        with tempfile.TemporaryDirectory() as tmp:
            aab = Path(tmp) / "sample.aab"
            with zipfile.ZipFile(aab, "w") as zf:
                zf.writestr("base/manifest/AndroidManifest.xml", proto_bytes)
            try:
                info_aab = read_version_info_from_aab(aab)
                check(
                    f"zip-wrapped proto AAB versionCode == 42 (got {info_aab.version_code})",
                    info_aab.version_code == 42,
                )
                check(
                    f"zip-wrapped proto AAB versionName (got {info_aab.version_name!r})",
                    info_aab.version_name == "0.1.0-alpha",
                )
            except ValueError as exc:
                check(f"zip-wrapped proto AAB decode ({exc})", False)

    attr = struct.pack(
        "<IIIHBBI",
        0xFFFFFFFF,
        _VERSION_CODE_ATTR,
        0xFFFFFFFF,
        8,
        0,
        _TYPE_INT_DEC,
        4,
    )
    attr_ext = struct.pack(
        "<IIHHHHHH",
        0xFFFFFFFF,
        0xFFFFFFFF,
        20,
        20,
        1,
        0,
        0,
        0,
    )
    chunk_size = 16 + 20 + 20
    node_prefix = struct.pack("<HHIIi", 0x0102, 16, chunk_size, 1, -1)
    start_el = node_prefix + attr_ext + attr
    try:
        check("AXML chunk-walk versionCode=4", _version_code_via_chunks(start_el) == 4)
    except ValueError as exc:
        check(f"AXML chunk-walk ({exc})", False)
    file_hdr = struct.pack("<HHI", 0x0003, 8, 8 + len(start_el))
    try:
        check(
            "AXML magic dispatch versionCode=4",
            version_code_from_manifest_bytes(file_hdr + start_el) == 4,
        )
    except ValueError as exc:
        check(f"AXML magic dispatch ({exc})", False)

    if failures:
        print(f"self-test: {failures} failure(s)", file=sys.stderr)
        return 1
    print("self-test: all checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
