#!/usr/bin/env python3
"""SpecDD Traceability & Cleanliness Gate for Mercury."""

from __future__ import annotations

import csv
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
FEATURE_FILE = ROOT / "specs" / "features" / "mercury-parity-and-plus.feature"
TRACE_FILE = ROOT / "specs" / "traceability.csv"

TAG_RE = re.compile(r"@MER-[A-Z]+-\d+")


def main() -> int:
    strict_verified = "--strict-verified" in sys.argv
    feature_text = FEATURE_FILE.read_text(encoding="utf-8")
    feature_tags = sorted(set(TAG_RE.findall(feature_text)))

    rows: dict[str, dict[str, str]] = {}
    with TRACE_FILE.open(encoding="utf-8", newline="") as handle:
        for row in csv.DictReader(handle):
            rows[row["req_id"].strip()] = row

    missing = [tag for tag in feature_tags if tag not in rows]
    orphans = [tag for tag in rows if tag not in feature_tags]

    errors: list[str] = []
    if missing:
        errors.append(f"Unmapped feature tags: {', '.join(missing)}")
    if orphans:
        errors.append(f"Orphaned traceability entries: {', '.join(orphans)}")

    if strict_verified:
        unverified = [
            tag for tag, row in rows.items() if row["status"].strip() != "VERIFIED"
        ]
        if unverified:
            errors.append(f"Non-VERIFIED requirements in strict mode: {', '.join(unverified)}")

    if errors:
        for err in errors:
            print(f"[FAIL] {err}", file=sys.stderr)
        return 1

    verified_count = sum(1 for r in rows.values() if r["status"].strip() == "VERIFIED")
    print(
        f"[PASS] SpecDD traceability valid: {len(feature_tags)} requirements mapped "
        f"({verified_count}/{len(feature_tags)} VERIFIED)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
