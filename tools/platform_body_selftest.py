"""Self-test for tools/platform_body.py.

Injects each failure mode the converter is supposed to catch and asserts it actually
fires. A validator that only ever passes is not a validator (same reasoning as
tools/verify_selftest.py in this repo).

Usage: python tools/platform_body_selftest.py    # exit 0 = checks are live
"""

from __future__ import annotations

import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import platform_body as P  # noqa: E402

CASES = [
    (
        "relative image not rewritten",
        "![alt](docs/assets/x.jpg",
        "non-absolute",
    ),
]


def check(label: str, text: str, expect_error: bool, needle: str = "") -> str | None:
    """Return None on expected behaviour, else a description of the selftest failure."""
    errs, _ = P.validate(text)
    if expect_error and not errs:
        return f"{label}: validator PASSED a document it should reject"
    if expect_error and needle and not any(needle in e for e in errs):
        return f"{label}: rejected for the wrong reason: {errs[0]!r} (wanted {needle!r})"
    if not expect_error and errs:
        return f"{label}: validator REJECTED a good document: {errs[0]!r}"
    return None


def main() -> int:
    good = f"![alt]({P.RAW_BASE}docs/assets/a.jpg)\n[text]({P.BLOB_BASE}API_README.md)"
    probes = [
        ("valid absolute output", good, False, ""),
        ("bare relative image", "![alt](docs/assets/a.jpg)", True, "non-absolute"),
        ("empty alt on an image", "![](https://x/y.jpg)", True, "empty alt"),
        # an empty-text link is NOT an error -- only an empty image alt is
        ("empty text link is legal", "[](https://x/y.jpg)", False, ""),
        ("dot-relative link", "![a](./assets/a.jpg)", True, "non-absolute"),
        # all-external images must pass; an earlier draft rejected them
        ("external-only images", "![a](https://cdn/x.png)", False, ""),
    ]

    failures = []
    for label, text, expect, needle in probes:
        if (msg := check(label, text, expect, needle)) is not None:
            failures.append(msg)
        else:
            print(f"[ok] {label}")

    # conversion itself: path must be preserved (dropping docs/assets produced 404s)
    src = "![a](docs/assets/a.jpg)\n[b](API_README.md)\n[c](#anchor)\n[d](https://e/f)"
    out = P.convert(src)
    if f"{P.RAW_BASE}docs/assets/a.jpg" not in out:
        failures.append("convert() lost the directory: " + out.splitlines()[0])
    else:
        print("[ok] convert() preserves path for images")
    if f"{P.BLOB_BASE}API_README.md" not in out:
        failures.append("convert() did not send .md links to the blob view")
    else:
        print("[ok] convert() sends documents to blob view")
    if "#anchor" not in out or "https://e/f" not in out:
        failures.append("convert() rewrote a link it must leave alone")
    else:
        print("[ok] convert() leaves anchors and absolute URLs alone")

    # skip markers must actually remove repo-only prose
    tagged = "keep\n<!-- platform:skip:start -->\nDROP ME\n<!-- platform:skip:end -->\n"
    if "DROP ME" in P.convert(tagged) or "keep" not in P.convert(tagged):
        failures.append("platform:skip block was not removed (or removed too much)")
    else:
        print("[ok] platform:skip block stripped")

    # H1 duplication: GitHub needs the title, platforms already render it above the body
    tagged = "# Title\n\nbody\n\n## Section\n"
    conv = P.convert(tagged)
    if "# Title" in conv or "body" not in conv or "## Section" not in conv:
        failures.append(f"H1 handling wrong: {conv!r}")
    else:
        print("[ok] H1 stripped, H2+ kept")
    e, _ = P.validate("## Section\n\nbody")
    if e:
        failures.append(f"H2 rejected as if it were H1: {e[0]}")
    else:
        print("[ok] validator does not confuse H2 with H1")
    e, _ = P.validate("# Oops\n\nbody")
    if not e or "H1" not in e[0]:
        failures.append("validator missed a leftover document H1")
    else:
        print("[ok] validator flags leftover H1")

    # a shell comment inside a fenced block is not a heading
    e, _ = P.validate("## S\n\n```bash\n./gradlew.bat build   # comment\n```\n")
    if e:
        failures.append(f"shell comment inside fence mistaken for H1: {e[0]}")
    else:
        print("[ok] code fences excluded from H1 check")

    if failures:
        print("\nSELFTEST FAILED:")
        for f in failures:
            print("  -", f)
        return 1
    print("\nSELFTEST PASSED: converter and validator both behave as intended")
    return 0


if __name__ == "__main__":
    sys.exit(main())
