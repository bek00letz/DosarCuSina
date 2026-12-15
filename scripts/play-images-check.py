#!/usr/bin/env python3
"""Checks Google Play's listing images as Play Console does, before they are committed or uploaded.

    python3 scripts/play-images-check.py <images folder>

The folder is what .github/workflows/play-images.yml makes, laid out as marketing/google-play/images/:
screenshots/<order>-<scene>.png, icon-512.png and feature-graphic-1024x500.png. Play's rules: a phone
screenshot is a PNG or JPEG with each side between 320 and 3840 pixels and the long side at most twice
the short one (2 to 8 of them); the icon is a 32-bit PNG of exactly 512 × 512; the feature graphic is
a 24-bit PNG or JPEG of exactly 1024 × 500, with no transparency. Fails, naming each file, otherwise.
"""
import struct
import sys
from pathlib import Path

# PNG colour types: 2 is RGB (24-bit at 8 bits a channel), 6 is RGB with alpha (32-bit).
RGB, RGBA = 2, 6


def png_header(path: Path):
    """Width, height, bit depth and colour type of a PNG; None for anything else."""
    data = path.read_bytes()[:33]
    if len(data) < 33 or data[:8] != b"\x89PNG\r\n\x1a\n" or data[12:16] != b"IHDR":
        return None
    width, height, depth, colour = struct.unpack(">IIBB", data[16:26])
    return width, height, depth, colour


def check(folder: Path) -> list[str]:
    problems = []
    shots = sorted((folder / "screenshots").glob("*.png"))
    if not 2 <= len(shots) <= 8:
        problems.append(f"screenshots/: {len(shots)} pictures; Play takes 2 to 8.")
    for shot in shots:
        header = png_header(shot)
        if header is None:
            problems.append(f"{shot.name}: not a PNG.")
            continue
        width, height, _, _ = header
        if not all(320 <= side <= 3840 for side in (width, height)):
            problems.append(f"{shot.name}: {width} × {height}; each side must be 320 to 3840 pixels.")
        if max(width, height) > 2 * min(width, height):
            problems.append(f"{shot.name}: {width} × {height}; the long side is more than twice the short one.")
    icon = png_header(folder / "icon-512.png") if (folder / "icon-512.png").is_file() else None
    if icon != (512, 512, 8, RGBA):
        problems.append(f"icon-512.png: {icon}; Play asks for a 32-bit PNG of 512 × 512.")
    graphic_path = folder / "feature-graphic-1024x500.png"
    graphic = png_header(graphic_path) if graphic_path.is_file() else None
    if graphic != (1024, 500, 8, RGB):
        problems.append(f"feature-graphic-1024x500.png: {graphic}; Play asks for 1024 × 500 with no transparency.")
    return problems


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__.strip().splitlines()[2].strip(), file=sys.stderr)
        return 2
    problems = check(Path(sys.argv[1]))
    for problem in problems:
        print(problem, file=sys.stderr)
    if not problems:
        print("The images are what Play asks for.")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
