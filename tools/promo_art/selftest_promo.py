"""Self-test for render_promo.verify_no_plate.

Injects the two ways the outline renderer actually failed in the first draft of this
script and asserts the guard catches both. A check that only ever passes is not a check
(same reasoning as tools/verify_selftest.py in this repo).

Historical bugs:
  A. radius blow-up: RING_TEXELS ~6.5 on a 16x16 sprite -> diagonal copies stack until
     the whole bounding box is colored; items render as solid colored plates.
  B. silhouette interior OR-ed into the ring layer (np.maximum(field, mask)) -> same
     plate look, but invisible to a metric that masks out silhouette pixels.

Usage: python tools/promo_art/selftest_promo.py
"""

from __future__ import annotations

import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render_promo as R  # noqa: E402


def guard_result() -> str | None:
    try:
        R.verify_no_plate()
        return None
    except AssertionError as exc:
        return str(exc)


def main() -> int:
    R.preload()
    original = R.outline_field
    failures = []

    # 1. baseline must pass
    R.outline_field = original
    if (msg := guard_result()) is not None:
        failures.append(f"baseline should pass, but guard fired: {msg}")

    # 2. bug A: thick ring must be caught
    R.outline_field = lambda m, radius=1.6, fade=1.1: original(
        m, radius=max(radius, 6.5), fade=fade
    )
    if (msg := guard_result()) is None:
        failures.append("guard is blind to bug A (radius blow-up)")
    else:
        print(f"[ok] bug A caught: {msg.split(',')[0]}")

    # 3. bug B: interior painted into the ring must be caught
    R.outline_field = lambda m, radius=1.6, fade=1.1: np.maximum(
        original(m, radius=radius, fade=fade), m
    )
    if (msg := guard_result()) is None:
        failures.append("guard is blind to bug B (silhouette interior painted)")
    else:
        print(f"[ok] bug B caught: {msg.split(': ',1)[-1]}")

    # 4. repo must be back to clean state
    R.outline_field = original
    if (msg := guard_result()) is not None:
        failures.append(f"guard still failing after restore: {msg}")

    if failures:
        print("\nSELFTEST FAILED:")
        for f in failures:
            print("  -", f)
        return 1
    print("\nSELFTEST PASSED: guard detects both historical failures")
    return 0


if __name__ == "__main__":
    sys.exit(main())
