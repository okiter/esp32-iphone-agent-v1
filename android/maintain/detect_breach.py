#!/usr/bin/env python3
"""Deterministic control-band anomaly detector (Stage 6: Maintain).

Evaluates a metric time series using a rolling baseline and Western Electric rules
without any LLM call. When a 2sigma or 3sigma breach occurs, optionally emits a
Stage 1 intent.md file matching android/intent/_template/intent.md.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import math
import pathlib
import sys
from typing import Any


def mean_stddev(values: list[float], min_stddev: float = 1e-6) -> tuple[float, float]:
    """Return (mean, effective_stddev) using sample standard deviation with a floor."""
    if not values:
        raise ValueError("baseline cannot be empty")
    n = len(values)
    avg = sum(values) / n
    if n < 2:
        return avg, min_stddev
    variance = sum((x - avg) ** 2 for x in values) / (n - 1)
    sd = math.sqrt(variance)
    return avg, max(sd, min_stddev)


def _z_scores(points: list[float], avg: float, sd: float) -> list[float]:
    return [(x - avg) / sd for x in points]


def _direction_match(z: float, direction: str, threshold: float) -> bool:
    if direction == "upper_only":
        return z > threshold
    if direction == "lower_only":
        return z < -threshold
    return abs(z) > threshold


def evaluate_series(
    values: list[float],
    *,
    metric: str = "android_ci_test_failure_rate",
    direction: str = "upper_only",
    min_stddev: float = 0.02,
    baseline_override: list[float] | None = None,
) -> dict[str, Any]:
    """Evaluate values with Western Electric rules and return a structured verdict."""
    if baseline_override is not None:
        if len(baseline_override) < 5 or not values:
            return {
                "metric": metric,
                "tier": "ok",
                "rule": "insufficient_data",
                "latest": values[-1] if values else None,
                "mean": None,
                "stddev": None,
                "z_score": None,
                "evidence": "Need at least 5 baseline points and 1 recent point.",
            }
        avg, sd = mean_stddev(baseline_override, min_stddev=min_stddev)
        tail = values
        latest = tail[-1]
        latest_z = (latest - avg) / sd
    else:
        if len(values) < 6:
            return {
                "metric": metric,
                "tier": "ok",
                "rule": "insufficient_data",
                "latest": values[-1] if values else None,
                "mean": None,
                "stddev": None,
                "z_score": None,
                "evidence": "Need at least 6 observations to establish baseline + latest.",
            }
        avg, sd = mean_stddev(values[:-1], min_stddev=min_stddev)
        latest = values[-1]
        latest_z = (latest - avg) / sd
        tail = values

    # Rule 1 (3sigma): single latest point beyond 3 sigma
    if _direction_match(latest_z, direction, 3.0):
        return {
            "metric": metric,
            "tier": "3sigma",
            "rule": "we_rule_1_beyond_3sigma",
            "latest": latest,
            "mean": round(avg, 6),
            "stddev": round(sd, 6),
            "z_score": round(latest_z, 4),
            "evidence": f"Latest value {latest:.4f} breached 3sigma (z={latest_z:.2f}, mean={avg:.4f}, sd={sd:.4f}).",
        }

    def baseline_for(tail_len: int) -> tuple[float, float, list[float]]:
        if baseline_override is not None:
            return avg, sd, tail[-tail_len:]
        if len(values) >= tail_len + 5:
            b_avg, b_sd = mean_stddev(values[:-tail_len], min_stddev=min_stddev)
            return b_avg, b_sd, values[-tail_len:]
        return avg, sd, values[-tail_len:]

    # Rule 2 (2sigma): 2 of last 3 points beyond 2 sigma on the same side
    if len(tail) >= 3:
        r2_avg, r2_sd, r2_tail = baseline_for(3)
        zs2 = _z_scores(r2_tail, r2_avg, r2_sd)
        pos2 = sum(1 for z in zs2 if z > 2.0)
        neg2 = sum(1 for z in zs2 if z < -2.0)
        if (direction != "lower_only" and pos2 >= 2) or (direction != "upper_only" and neg2 >= 2):
            return {
                "metric": metric,
                "tier": "2sigma",
                "rule": "we_rule_2_two_of_three_2sigma",
                "latest": latest,
                "mean": round(r2_avg, 6),
                "stddev": round(r2_sd, 6),
                "z_score": round((latest - r2_avg) / r2_sd, 4),
                "evidence": f"2 of last 3 points breached 2sigma against baseline mean={r2_avg:.4f}, sd={r2_sd:.4f}.",
            }

    # Rule 3 (2sigma): 4 of last 5 points beyond 1 sigma on the same side
    if len(tail) >= 5:
        r3_avg, r3_sd, r3_tail = baseline_for(5)
        zs3 = _z_scores(r3_tail, r3_avg, r3_sd)
        pos1 = sum(1 for z in zs3 if z > 1.0)
        neg1 = sum(1 for z in zs3 if z < -1.0)
        if (direction != "lower_only" and pos1 >= 4) or (direction != "upper_only" and neg1 >= 4):
            return {
                "metric": metric,
                "tier": "2sigma",
                "rule": "we_rule_3_four_of_five_1sigma",
                "latest": latest,
                "mean": round(r3_avg, 6),
                "stddev": round(r3_sd, 6),
                "z_score": round((latest - r3_avg) / r3_sd, 4),
                "evidence": f"4 of last 5 points breached 1sigma against baseline mean={r3_avg:.4f}, sd={r3_sd:.4f}.",
            }

    # Rule 4 (2sigma): 8 consecutive points on the same side of the mean
    if len(tail) >= 8:
        r4_avg, r4_sd, r4_tail = baseline_for(8)
        zs4 = _z_scores(r4_tail, r4_avg, r4_sd)
        if (direction != "lower_only" and all(z > 0 for z in zs4)) or (
            direction != "upper_only" and all(z < 0 for z in zs4)
        ):
            return {
                "metric": metric,
                "tier": "2sigma",
                "rule": "we_rule_4_eight_consecutive_side",
                "latest": latest,
                "mean": round(r4_avg, 6),
                "stddev": round(r4_sd, 6),
                "z_score": round((latest - r4_avg) / r4_sd, 4),
                "evidence": f"8 consecutive points remained on one side of baseline mean={r4_avg:.4f}.",
            }

    # 1sigma log tier
    if _direction_match(latest_z, direction, 1.0):
        return {
            "metric": metric,
            "tier": "1sigma",
            "rule": "single_point_1sigma",
            "latest": latest,
            "mean": round(avg, 6),
            "stddev": round(sd, 6),
            "z_score": round(latest_z, 4),
            "evidence": f"Latest value {latest:.4f} exceeded 1sigma (z={latest_z:.2f}); logging only.",
        }

    return {
        "metric": metric,
        "tier": "ok",
        "rule": "within_1sigma",
        "latest": latest,
        "mean": round(avg, 6),
        "stddev": round(sd, 6),
        "z_score": round(latest_z, 4),
        "evidence": f"Latest value {latest:.4f} is within 1sigma of baseline mean={avg:.4f}.",
    }


def render_intent_md(verdict: dict[str, Any], today: str | None = None) -> str:
    """Render a Stage 1 intent.md artifact from a control-band breach verdict."""
    date_str = today or dt.date.today().isoformat()
    metric = verdict["metric"]
    tier = verdict["tier"]
    rule = verdict["rule"]
    return f"""# Intent: Investigate {metric} {tier} control-band breach

- Author: android-maintain-loop (automated)
- Status: draft
- Created: {date_str}
- Scope: android/oss

## Problem

Deterministic monitor detected a **{tier}** breach (`{rule}`) for `{metric}`.

Evidence: {verdict["evidence"]}

## Proposed outcome

Identify the root cause of the `{metric}` regression, ship a verified fix or rollback through PR review, and add a regression case to `android/evals/cases/`.

## Affected users and systems

- `android/` (`oss` flavor)
- `.github/workflows/android-ci.yml`
- `android/maintain/bands.yaml`

## Constraints

- Target `oss` flavor (`minSdk 23`, `targetSdk 36`).
- Follow `AGENTS.md` and `android/CLAUDE.md` (changes must enter via PR review, never direct push to main/dev).

## Open questions

- Is the breach caused by a recent Android/prompt commit, a flaky test, or an external runner/dependency change?
"""


def _load_payload(raw: str) -> tuple[list[float], list[float] | None, str | None]:
    data = json.loads(raw)
    if isinstance(data, list):
        return [float(x) for x in data], None, None
    if isinstance(data, dict):
        metric = data.get("metric")
        if "baseline" in data and "recent" in data:
            return [float(x) for x in data["recent"]], [float(x) for x in data["baseline"]], metric
        if "values" in data:
            return [float(x) for x in data["values"]], None, metric
    raise ValueError("Input JSON must be a list of numbers or an object with 'values' or 'baseline'+'recent'.")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Detect Western Electric control-band breaches.")
    parser.add_argument("--input", type=pathlib.Path, help="Path to JSON input (reads stdin if omitted).")
    parser.add_argument("--metric", default="android_ci_test_failure_rate")
    parser.add_argument("--direction", choices=("upper_only", "lower_only", "both"), default="upper_only")
    parser.add_argument("--min-stddev", type=float, default=0.02)
    parser.add_argument("--emit-intent", type=pathlib.Path, help="Write Stage 1 intent.md here when tier is 2sigma or 3sigma.")
    args = parser.parse_args(argv)

    raw = args.input.read_text(encoding="utf-8") if args.input else sys.stdin.read()
    values, baseline_override, payload_metric = _load_payload(raw)
    verdict = evaluate_series(
        values,
        metric=payload_metric or args.metric,
        direction=args.direction,
        min_stddev=args.min_stddev,
        baseline_override=baseline_override,
    )

    if args.emit_intent and verdict["tier"] in ("2sigma", "3sigma"):
        args.emit_intent.parent.mkdir(parents=True, exist_ok=True)
        args.emit_intent.write_text(render_intent_md(verdict), encoding="utf-8")

    print(json.dumps(verdict, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
