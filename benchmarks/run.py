import argparse
import datetime
import importlib
import importlib.util
import json
import os
import shutil
import signal
import sys
from pathlib import Path

if importlib.util.find_spec("psutil") is None:
    uv = shutil.which("uv")
    if not uv:
        raise SystemExit("Install benchmarks/requirements.txt or run with uv")
    requirements = Path(__file__).with_name("requirements.txt").resolve()
    os.execv(uv, [uv, "run", "--with-requirements", str(requirements), "python", *sys.argv])

from runtime import ROOT, Lab, environment

SUITES = [
    "baseline",
    "throughput",
    "latency",
    "bandwidth",
    "failures",
    "corruption",
    "telemetry",
    "scenarios",
    "playground",
    "resources",
    "endurance",
]


def options():
    p = argparse.ArgumentParser()
    p.add_argument("--nodelay", choices=["true", "false"])
    p.add_argument("--profile", choices=["smoke", "standard", "full"], default="smoke")
    p.add_argument("--suite", choices=SUITES + ["sustained"], action="append")
    p.add_argument("--warmup", type=float)
    p.add_argument("--duration", type=float)
    p.add_argument("--repetitions", type=int)
    p.add_argument("--concurrency", type=lambda s: list(map(int, s.split(","))))
    p.add_argument("--count", type=int)
    p.add_argument("--seed", type=int, default=42)
    p.add_argument("--output", type=Path)
    for name in ["upstream", "proxy", "management"]:
        p.add_argument("--" + name + "-port", type=int, default=0)
    a = p.parse_args()
    quick = a.profile == "smoke"
    if a.suite == ["endurance"] and a.duration is None:
        a.duration = {"smoke": 6, "standard": 30, "full": 1800}[a.profile]
    if a.suite == ["sustained"]:
        if a.duration is None:
            a.duration = 8
        if a.warmup is None:
            a.warmup = 4
        if a.repetitions is None:
            a.repetitions = 3
        if a.concurrency is None:
            a.concurrency = [64]
    if a.suite and len(set(a.suite)) != len(a.suite):
        p.error("Duplicate suite")
    if not -(2**63) <= a.seed < 2**63 - 1:
        p.error("Seed must allow two signed long values")
    if a.duration is None:
        a.duration = 0.5 if quick else 2 if a.profile == "standard" else 10
    if a.warmup is None:
        a.warmup = 0.35 if quick else 1 if a.profile == "standard" else 4
    if a.repetitions is None:
        a.repetitions = 1 if quick else 3
    if a.concurrency is None:
        a.concurrency = [1, 8, 32] if quick else [1, 4, 8, 16, 32, 64, 128, 256, 512, 1024]
    if a.count is None:
        a.count = 200 if quick else 10000
    if not (
        0 < a.duration <= (7200 if a.suite == ["endurance"] else 30)
        and 0 < a.warmup <= 30
        and 1 <= a.count <= 1000000
        and 1 <= a.repetitions <= 20
        and all(1 <= c <= 1024 for c in a.concurrency)
    ):
        p.error("Invalid or unsafe measurement limits")
    return a


def main():
    a = options()
    dest = a.output or ROOT / "benchmarks/results" / datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    dest.mkdir(parents=True, exist_ok=False)
    print(dest, flush=True)

    def save(key, value):
        temporary = dest / (key + ".tmp")
        temporary.write_text(json.dumps(value, indent=2, allow_nan=False) + "\n")
        temporary.replace(dest / (key + ".json"))

    save("environment", environment(a))
    lab = Lab(a)

    def interrupt(*_):
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, interrupt)
    results = {}
    try:
        lab.launch()
        for name in a.suite or SUITES:
            print("Running", name, flush=True)
            suite = getattr(importlib.import_module("suites"), name)
            rows = results[name] = []
            for row in suite(lab):
                rows.append(row)
                print(name, len(rows), row.get("case", ""), round(row.get("rps", 0)), flush=True)
                save(name, rows)
    finally:
        lab.close()
    from report import generate

    generate(dest, results)


if __name__ == "__main__":
    main()
