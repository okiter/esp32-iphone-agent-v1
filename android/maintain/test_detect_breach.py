import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import detect_breach  # noqa: E402


class DetectBreachTests(unittest.TestCase):
    def test_insufficient_data(self) -> None:
        v = detect_breach.evaluate_series([0.0, 0.0, 0.1])
        self.assertEqual(v["tier"], "ok")
        self.assertEqual(v["rule"], "insufficient_data")

    def test_within_1sigma(self) -> None:
        series = [0.02, 0.04, 0.03, 0.01, 0.02, 0.03, 0.02]
        v = detect_breach.evaluate_series(series)
        self.assertEqual(v["tier"], "ok")
        self.assertEqual(v["rule"], "within_1sigma")

    def test_1sigma_log_tier(self) -> None:
        series = [0.01, 0.02, 0.01, 0.02, 0.01, 0.02, 0.045]
        v = detect_breach.evaluate_series(series)
        self.assertEqual(v["tier"], "1sigma")
        self.assertEqual(v["rule"], "single_point_1sigma")

    def test_3sigma_rule_1_spike_from_zero_variance(self) -> None:
        series = [0.0] * 10 + [0.25]
        v = detect_breach.evaluate_series(series, min_stddev=0.02)
        self.assertEqual(v["tier"], "3sigma")
        self.assertEqual(v["rule"], "we_rule_1_beyond_3sigma")

    def test_2sigma_rule_2_two_of_three(self) -> None:
        series = [0.01, 0.02, 0.01, 0.02, 0.01, 0.02, 0.065, 0.015, 0.065]
        v = detect_breach.evaluate_series(series, min_stddev=0.02)
        self.assertEqual(v["tier"], "2sigma")
        self.assertEqual(v["rule"], "we_rule_2_two_of_three_2sigma")

    def test_2sigma_rule_3_four_of_five_1sigma(self) -> None:
        series = [0.01, 0.02, 0.01, 0.02, 0.01, 0.02, 0.04, 0.04, 0.01, 0.04, 0.04]
        v = detect_breach.evaluate_series(series, min_stddev=0.02)
        self.assertEqual(v["tier"], "2sigma")
        self.assertEqual(v["rule"], "we_rule_3_four_of_five_1sigma")

    def test_2sigma_rule_4_eight_consecutive_above_mean(self) -> None:
        baseline = [0.0, 0.02, 0.0, 0.02, 0.0, 0.02]
        recent = [0.015] * 8
        v = detect_breach.evaluate_series(recent, min_stddev=0.02, baseline_override=baseline)
        self.assertEqual(v["tier"], "2sigma")
        self.assertEqual(v["rule"], "we_rule_4_eight_consecutive_side")

    def test_emit_intent_creates_template_sections(self) -> None:
        v = detect_breach.evaluate_series([0.0] * 8 + [0.30], min_stddev=0.02)
        md = detect_breach.render_intent_md(v, today="2026-12-15")
        for heading in (
            "# Intent:",
            "## Problem",
            "## Proposed outcome",
            "## Affected users and systems",
            "## Constraints",
            "## Open questions",
        ):
            self.assertIn(heading, md)
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "intent.md"
            with Path(tmp, "in.json").open("w", encoding="utf-8") as fh:
                fh.write('{"metric":"android_ci_test_failure_rate","values":[0,0,0,0,0,0,0.3]}')
            rc = detect_breach.main(["--input", str(Path(tmp) / "in.json"), "--emit-intent", str(out)])
            self.assertEqual(rc, 0)
            self.assertTrue(out.is_file())


if __name__ == "__main__":
    unittest.main()
