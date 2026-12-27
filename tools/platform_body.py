"""Derive the platform page body from README.md instead of maintaining a second copy.

Two hand-written descriptions always drift apart -- the color priority chain in
docs/platform-description.md had already diverged from ColorResolver.java while README.md
was still correct. So the English platform body is generated: README.md is the single
source of truth, and this script only rewrites repository-relative links into absolute
ones that CurseForge / Modrinth can load.

Usage:
    python tools/platform_body.py                 # print to stdout
    python tools/platform_body.py -o docs/platform_body_en.md
    python tools/platform_body.py --check         # CI/diff check: fail if stale

Exit codes: 0 ok / 1 output differs from committed file (--check) / 2 source invalid.
"""

from __future__ import annotations

import argparse
import os
import re
import sys

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SOURCE = os.path.join(REPO_ROOT, "README.md")

RAW_BASE = "https://raw.githubusercontent.com/LOVE-U987/Enchanted-Outlines/main/"
BLOB_BASE = "https://github.com/LOVE-U987/Enchanted-Outlines/blob/main/"

# README regions that only make sense inside the repository. Markers are HTML comments so
# they stay invisible on GitHub while still being strippable here.
SKIP_BLOCK = re.compile(
    r"<!--[ \t]*platform:skip:start[ \t]*-->.*?<!--[ \t]*platform:skip:end[ \t]*-->",
    re.S,
)

# The page title is already rendered above the body on CurseForge and Modrinth, so a
# repeated H1 in the body is duplication. Only the first H1 is dropped. Needs re.M: the
# README opens with a <div> block, so an unanchored ^ never matched (this silently did
# nothing in the first version).
TITLE_H1 = re.compile(r"^#[ \t]+[^\n]*\n(?:\n|$)", re.M)

# Any markdown link/image target: group 2 is the URL.
LINK = re.compile(r"(!?\[[^\]]*\]\()([^)\s]+)([^)]*\))")

# Targets that are already absolute or in-page must be left alone.
NOT_REPO_RELATIVE = ("http://", "https://", "mailto:", "#")


def _abs(m: re.Match) -> str:
    url = m.group(2)
    if url.startswith(NOT_REPO_RELATIVE):
        return m.group(0)
    # repo-relative -> absolute, preserving the path (docs/assets/x.jpg stays under that
    # directory; dropping it produced 404s in the first version of this script).
    # Documents go to the blob view so the reader sees rendered markdown, not raw text;
    # images must go to raw/ or they arrive as an HTML page instead of pixels.
    base = BLOB_BASE if url.endswith((".md", ".txt")) else RAW_BASE
    return m.group(1) + base + url + m.group(3)


def convert(text: str) -> str:
    """Drop repo-only notes and the duplicated H1, then absolute-ize relative links."""
    out = SKIP_BLOCK.sub("", text)
    # the H1 usually sits inside the centered header block; strip it where it appears
    out = TITLE_H1.sub("", out, count=1)
    out = LINK.sub(_abs, out)
    # collapse blank lines left behind by removed content
    return re.sub(r"\n{3,}", "\n\n", out)


ABSOLUTE = ("http://", "https://", "mailto:")


def prose_only(text: str) -> str:
    """Blank out fenced code blocks, so heading checks do not fire on shell comments."""
    out, fence = [], None
    for line in text.splitlines():
        m = re.match(r"^(`{3,}|~{3,})(.*)$", line)
        if m and fence is None:
            fence = m.group(1)[0] * 3
            out.append("")
        elif m and line.startswith(fence) and not m.group(2).strip():
            fence = None
            out.append("")
        else:
            out.append("" if fence else line)
    return "\n".join(out)


def validate(out: str) -> tuple[list[str], list[str]]:
    """Split hard blockers from advisories so one bad badge cannot silence the rest.

    Rule: every link in the output must be either an absolute URL or an in-page anchor.
    Anything else means the conversion above failed to catch a repo-relative path.
    """
    errors, warnings = [], []
    for alt, url in re.findall(r'!\[([^\]]*)\]\(([^)]+)\)', out):
        if not alt.strip():
            errors.append(f"image with empty alt: {url[:70]}")
        if not url.startswith(ABSOLUTE):
            errors.append(f"non-absolute image URL left in output: {url}")
    for target in re.findall(r'\[[^\]]*\]\(([^)]+)\)', out):
        if target.startswith("#"):
            # In-page anchors render on Modrinth (it builds heading ids) but are not
            # guaranteed on every host, so this stays advisory.
            warnings.append(f"in-page anchor, verify after paste: {target}")
        elif not target.startswith(ABSOLUTE):
            errors.append(f"non-absolute link left in output: {target}")
    # No separate "did the converter run" check: any repo-relative target that survived
    # conversion is already reported by the loop above, and a page whose images are all
    # external (CF gallery URLs, badges) is legitimate and must not be rejected.
    if re.search(r"^#[ \t]", prose_only(out), re.M):
        errors.append("document H1 left in body: the platform already shows the title")
    return errors, warnings


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("-o", "--output", help="write to this file instead of stdout")
    ap.add_argument("--check", action="store_true",
                    help="compare against --output and fail if it is stale")
    args = ap.parse_args()

    if not os.path.exists(SOURCE):
        print(f"source not found: {SOURCE}", file=sys.stderr)
        return 2

    with open(SOURCE, encoding="utf-8") as f:
        body = convert(f.read())

    errors, warnings = validate(body)
    for w in warnings:
        print("  warn:", w, file=sys.stderr)
    if errors:
        print("SOURCE INVALID -- README.md links that would break on a platform page:",
              file=sys.stderr)
        for p in errors:
            print("  error:", p, file=sys.stderr)
        return 2

    if args.check:
        if not args.output:
            print("--check needs -o", file=sys.stderr)
            return 2
        target = args.output if os.path.isabs(args.output) \
            else os.path.join(REPO_ROOT, args.output)
        if not os.path.exists(target):
            print(f"STALE: {target} does not exist", file=sys.stderr)
            return 1
        with open(target, encoding="utf-8") as f:
            if f.read() != body:
                print(f"STALE: {target} differs from README.md. "
                      f"Re-run: python tools/platform_body.py -o {args.output}",
                      file=sys.stderr)
                return 1
        print(f"up to date: {args.output}")
        return 0

    if args.output:
        target = args.output if os.path.isabs(args.output) \
            else os.path.join(REPO_ROOT, args.output)
        with open(target, "w", encoding="utf-8", newline="\n") as f:
            f.write(body)
        print(f"wrote {args.output} ({len(body)} chars, "
              f"{body.count('![')} images)")
    else:
        sys.stdout.write(body)
    return 0


if __name__ == "__main__":
    sys.exit(main())
