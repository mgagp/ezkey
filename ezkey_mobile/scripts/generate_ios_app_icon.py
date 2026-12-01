#!/usr/bin/env python3
"""
Generate the iOS app icons from the Ezkey logo SVG (same source and colors as Android).

- AppIcon      (Release): logo on the pale-blue Android launcher background (#d6e6ff).
- AppIcon-Dev  (Debug):   logo on the amber Android debug background (#ffd166), so a Debug
                          install is told apart on the home screen (#1330).

One 1024 x 1024 opaque PNG per set (single-size app icon, Xcode 14+); iOS applies the rounded
mask itself and the App Store refuses an icon with an alpha channel. The Debug configuration
selects AppIcon-Dev through ASSETCATALOG_COMPILER_APPICON_NAME.

Prerequisites (same as the Android generator):
  pip install -r scripts/requirements-generate-icons.txt

Usage (from ezkey_mobile directory):
  python scripts/generate_ios_app_icon.py
"""

from __future__ import annotations

import argparse
import io
import json
import sys
from pathlib import Path

from generate_android_launcher_icons import _compose_legacy_icon, _parse_hex_color

SIZE = 1024
ICON_SETS = {
    "AppIcon": "#d6e6ff",
    "AppIcon-Dev": "#ffd166",
}


def main() -> int:
    try:
        import cairosvg
        from PIL import Image
    except ImportError:
        print(
            "ERROR: cairosvg and Pillow are required.\n"
            "  pip install -r scripts/requirements-generate-icons.txt",
            file=sys.stderr,
        )
        return 1

    parser = argparse.ArgumentParser(description="Generate the iOS app icons from logo.svg.")
    parser.add_argument("--svg", type=Path, help="Path to logo.svg (default: <repo root>/logo.svg)")
    parser.add_argument(
        "--padding",
        type=float,
        default=0.16,
        help="Logo inset as a fraction of the icon edge (default: 0.16)",
    )
    args = parser.parse_args()

    ezkey_mobile_dir = Path(__file__).resolve().parent.parent
    svg_path = (args.svg or (ezkey_mobile_dir.parent / "logo.svg")).resolve()
    assets = ezkey_mobile_dir / "ios/EzkeyMobile/Images.xcassets"
    if not svg_path.is_file():
        print(f"ERROR: SVG not found: {svg_path}", file=sys.stderr)
        return 1

    buf = io.BytesIO()
    cairosvg.svg2png(url=str(svg_path), write_to=buf, output_width=SIZE, output_height=SIZE)
    buf.seek(0)
    logo = Image.open(buf).convert("RGBA")

    for name, color in ICON_SETS.items():
        icon = _compose_legacy_icon(logo, SIZE, args.padding, _parse_hex_color(color))
        out_dir = assets / f"{name}.appiconset"
        out_dir.mkdir(parents=True, exist_ok=True)
        png = out_dir / f"{name}-1024.png"
        icon.convert("RGB").save(png, format="PNG", optimize=True)
        contents = {
            "images": [
                {
                    "filename": png.name,
                    "idiom": "universal",
                    "platform": "ios",
                    "size": f"{SIZE}x{SIZE}",
                }
            ],
            "info": {"author": "xcode", "version": 1},
        }
        (out_dir / "Contents.json").write_text(json.dumps(contents, indent=2) + "\n")
        print(f"Wrote {png}")

    print("Done. Rebuild the iOS app (yarn ios) to see the new icon.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
