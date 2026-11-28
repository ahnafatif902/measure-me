#!/usr/bin/env python3
"""Summarize MeasureMe height-estimation accuracy from a labeled CSV.

Required columns: Image_Path, Ground_Truth_Height_cm, App_Estimated_Height_cm,
Margin_cm, Classified_Object, FallbackUsed, Reference_Object_Dimensions.
The margin and dimensions are retained as required audit metadata; they are not
used to compute accuracy metrics.
"""

from __future__ import annotations

import argparse
import csv
import math
import statistics
import sys
from collections import defaultdict
from pathlib import Path
from typing import Iterable

REQUIRED_COLUMNS = (
    "Image_Path",
    "Ground_Truth_Height_cm",
    "App_Estimated_Height_cm",
    "Margin_cm",
    "Classified_Object",
    "FallbackUsed",
    "Reference_Object_Dimensions",
)


def parse_number(value: str | None, column: str, row_number: int) -> float:
    try:
        number = float(value or "")
    except ValueError as exc:
        raise ValueError(f"row {row_number}: {column} must be numeric, got {value!r}") from exc
    if not math.isfinite(number):
        raise ValueError(f"row {row_number}: {column} must be finite")
    return number


def parse_bool(value: str | None, row_number: int) -> bool:
    normalized = (value or "").strip().lower()
    if normalized in {"true", "1", "yes"}:
        return True
    if normalized in {"false", "0", "no"}:
        return False
    raise ValueError(f"row {row_number}: FallbackUsed must be true/false, got {value!r}")


def object_group(value: str) -> str:
    normalized = value.strip().lower()
    if normalized == "a4" or normalized.startswith("a4 "):
        return "A4"
    if normalized.startswith("notebook") or normalized.startswith("a5"):
        return "Notebook"
    if normalized.startswith("wallet"):
        return "Wallet"
    return value.strip() or "Unspecified"


def load_rows(path: Path) -> list[dict[str, object]]:
    with path.open("r", newline="", encoding="utf-8-sig") as source:
        reader = csv.DictReader(source)
        if reader.fieldnames is None:
            raise ValueError("input CSV has no header")
        missing = [column for column in REQUIRED_COLUMNS if column not in reader.fieldnames]
        if missing:
            raise ValueError("missing required columns: " + ", ".join(missing))

        rows: list[dict[str, object]] = []
        for row_number, raw in enumerate(reader, start=2):
            if not any((value or "").strip() for value in raw.values()):
                continue
            truth = parse_number(raw.get("Ground_Truth_Height_cm"), "Ground_Truth_Height_cm", row_number)
            estimate = parse_number(raw.get("App_Estimated_Height_cm"), "App_Estimated_Height_cm", row_number)
            margin = parse_number(raw.get("Margin_cm"), "Margin_cm", row_number)
            if truth <= 0:
                raise ValueError(f"row {row_number}: Ground_Truth_Height_cm must be positive")
            if margin < 0:
                raise ValueError(f"row {row_number}: Margin_cm must not be negative")
            fallback = parse_bool(raw.get("FallbackUsed"), row_number)
            rows.append({
                "error": estimate - truth,
                "fallback": fallback,
                "object": object_group(raw.get("Classified_Object", "")),
            })
    return rows


def metric_values(rows: Iterable[dict[str, object]]) -> tuple[int, float, float, float, float, float, float, float]:
    errors = [float(row["error"]) for row in rows]
    absolute = [abs(error) for error in errors]
    count = len(errors)
    return (
        count,
        statistics.mean(absolute),
        math.sqrt(statistics.mean(error * error for error in errors)),
        statistics.mean(errors),
        statistics.median(absolute),
        100.0 * sum(error <= 2.0 for error in absolute) / count,
        100.0 * sum(error <= 3.0 for error in absolute) / count,
        100.0 * sum(error <= 5.0 for error in absolute) / count,
    )


def render_table(rows: list[dict[str, object]]) -> str:
    groups: list[tuple[str, list[dict[str, object]]]] = [("All", rows)]
    by_object: dict[str, list[dict[str, object]]] = defaultdict(list)
    by_fallback: dict[str, list[dict[str, object]]] = defaultdict(list)
    for row in rows:
        by_object[str(row["object"])].append(row)
        by_fallback["true" if row["fallback"] else "false"].append(row)

    standard_order = ["A4", "Notebook", "Wallet"]
    object_order = [name for name in standard_order if name in by_object]
    object_order.extend(sorted(set(by_object) - set(object_order)))
    groups.extend((f"Object: {name}", by_object[name]) for name in object_order)
    groups.extend((f"FallbackUsed: {flag}", by_fallback[flag]) for flag in ("false", "true") if flag in by_fallback)

    output = [
        "| Segment | N | MAE (cm) | RMSE (cm) | Signed bias (cm) | Median AE (cm) | ±2 cm | ±3 cm | ±5 cm |",
        "|---|---:|---:|---:|---:|---:|---:|---:|---:|",
    ]
    for label, subset in groups:
        n, mae, rmse, bias, median_ae, within_2, within_3, within_5 = metric_values(subset)
        output.append(
            f"| {label} | {n} | {mae:.2f} | {rmse:.2f} | {bias:+.2f} | "
            f"{median_ae:.2f} | {within_2:.1f}% | {within_3:.1f}% | {within_5:.1f}% |"
        )
    return "\n".join(output)


def main() -> int:
    # The table uses ± and the report is UTF-8; Windows consoles default to a
    # legacy code page and would otherwise render the percent-within headers
    # as mojibake.
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv_file", type=Path, help="CSV containing measured and ground-truth heights")
    args = parser.parse_args()
    try:
        rows = load_rows(args.csv_file)
        if not rows:
            raise ValueError("input CSV contains no measurement rows")
    except (OSError, UnicodeError, csv.Error, ValueError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2

    print(render_table(rows))
    if len(rows) < 5:
        print(f"\nWarning: N={len(rows)}; results are not statistically meaningful (N < 5).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
