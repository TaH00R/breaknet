import json
import tempfile
import unittest
from pathlib import Path
from xml.etree import ElementTree

from report import generate
from suites import payload, percentile, wilson


class BenchmarkTests(unittest.TestCase):
    def test_wilson_zero_and_middle(self):
        lower, upper = wilson(0, 100)
        self.assertAlmostEqual(lower, 0)
        self.assertAlmostEqual(upper, 0.0369935, places=6)
        lower, upper = wilson(500, 1000)
        self.assertAlmostEqual(lower, 1 - upper)
        self.assertAlmostEqual(lower, 0.469070, places=5)

    def test_payload_repeats_after_251(self):
        self.assertEqual(payload(254), bytes(range(251)) + bytes([0, 1, 2]))

    def test_nearest_rank(self):
        self.assertEqual(percentile(range(1, 101), 0.95), 95)

    def test_report_keeps_errors_and_variability(self):
        with tempfile.TemporaryDirectory() as d:
            folder = Path(d)
            data = [
                {
                    "case": "cli",
                    "clients": 8,
                    "path": "/json",
                    "rate": 0,
                    "n": 100,
                    "errors": 1,
                    "rps": r,
                    "p50": 1,
                    "p99": 5,
                }
                for r in [10, 20, 90]
            ]
            generate(folder, {"baseline": data})
            summary = json.loads((folder / "summary.json").read_text())
            self.assertEqual(summary["baseline"]["cli /json 8 0"], {"median": 20, "min": 10, "max": 90})
            self.assertIn("|300|3|", (folder / "REPORT.md").read_text())
            ElementTree.parse(folder / "charts/baseline.svg")

    def test_cancel_record_is_excluded_from_rate_chart(self):
        with tempfile.TemporaryDirectory() as d:
            folder = Path(d)
            rows = [
                {
                    "case": "download",
                    "clients": 1,
                    "chunked": False,
                    "configuredKiB": 64,
                    "measuredKiB": 63,
                },
                {"case": "cancel", "active": 0},
            ]
            generate(folder, {"bandwidth": rows})
            ElementTree.parse(folder / "charts/download.svg")
            self.assertIn("cancel", (folder / "bandwidth.csv").read_text())
