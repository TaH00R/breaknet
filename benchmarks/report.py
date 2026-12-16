import csv
import json
import statistics
import sys
from collections import defaultdict
from html import escape
from pathlib import Path

COLORS = ["#65c4ef", "#ff696e", "#71dcaa"]


def median(rows, key):
    return statistics.median(r[key] for r in rows)


def grouped(rows, keys):
    groups = defaultdict(list)
    for row in rows:
        groups[tuple(row[k] for k in keys)].append(row)
    return groups


def chart(folder, key, title, unit, labels, series, notes):
    width = max(820, 100 + len(labels) * 96)
    maximum = max(1, max(max(values) for values in series.values())) * 1.08
    svg = [
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} 365" width="{width}" height="365">',
        '<rect width="100%" height="100%" fill="#10151c"/>',
        '<g font-family="monospace" font-size="12" fill="#cfd8e5">',
        f'<text x="22" y="28" font-size="16">{escape(title)} ({escape(unit)})</text>',
    ]
    for index, name in enumerate(series):
        svg.append(f'<text x="{24 + index * 225}" y="53" fill="{COLORS[index]}">{escape(name)}</text>')
    for i in range(6):
        y = 285 - 42 * i
        value = maximum * i / 5
        svg.append(f'<path d="M78 {y}H{width - 15}" stroke="#33404e"/>')
        svg.append(f'<text x="70" y="{y + 4}" text-anchor="end">{value:.4g}</text>')
    span = (width - 100) / len(labels)
    for i, label in enumerate(labels):
        x = 80 + span * (i + 0.5)
        svg.append(f'<text x="{x}" y="308" text-anchor="middle">{escape(str(label))}</text>')
        bar = min(42, span * 0.8 / len(series))
        for index, (name, values) in enumerate(series.items()):
            height = 210 * values[i] / maximum
            left = x + (index - len(series) / 2) * bar
            svg.append(
                f'<rect x="{left}" y="{285 - height}" width="{bar - 1}" height="{height}" fill="{COLORS[index]}">'
                f"<title>{escape(name)} {values[i]:.5g} {escape(unit)}</title></rect>"
            )
    svg.append(f'<text x="22" y="342">{escape(notes)}</text></g></svg>')
    (folder / (key + ".svg")).write_text("\n".join(svg) + "\n")


def graphs(folder, data):
    def bars(key, title, unit, rows, labels, fields, note):
        if rows:
            chart(
                folder,
                key,
                title,
                unit,
                labels,
                {label: [r[k] for r in rows] for label, k in fields},
                note,
            )

    if "baseline" in data:
        groups = grouped(data["baseline"], ["case"])
        rows = [{k: median(g, k) for k in ["p50", "p99"]} for g in groups.values()]
        bars(
            "baseline",
            "Small JSON latency",
            "ms",
            rows,
            [k[0] for k in groups],
            [("Median", "p50"), ("P99", "p99")],
            f"8 workers | medians of {len(data['baseline'])} total measurement windows across modes",
        )
    if "throughput" in data:
        for path, label in [("/json", "json"), ("/bytes/16384", "16k")]:
            rows = [
                r for r in data["throughput"] if r["case"] in ("direct", "proxy") and r["path"] == path
            ]
            buckets = grouped(rows, ["clients", "case"])
            clients = sorted({r["clients"] for r in rows})
            summary = [
                {
                    "direct": median(buckets[c, "direct"], "goodput"),
                    "proxy": median(buckets[c, "proxy"], "goodput"),
                    "p95": median(buckets[c, "proxy"], "p95"),
                    "p99": median(buckets[c, "proxy"], "p99"),
                }
                for c in clients
            ]
            note = f"Concurrency | {sum(r['n'] for r in rows):,} attempts | median per level | HTTP/1.1 closed loop"
            bars(
                "throughput-" + label,
                "Successful throughput " + path,
                "req/s",
                summary,
                clients,
                [("Direct", "direct"), ("Proxy", "proxy")],
                note,
            )
            bars(
                "tail-" + label,
                "Proxy tail latency " + path,
                "ms",
                summary,
                clients,
                [("P95", "p95"), ("P99", "p99")],
                note,
            )
    rows = [r for r in data.get("latency", []) if r["case"] == "fixed" and r["clients"] == 16]
    bars(
        "latency",
        "Artificial delay and observed response time",
        "ms",
        rows,
        [r["delay"] for r in rows],
        [("Configured", "delay"), ("Recorded", "injectedMean"), ("Client mean", "mean")],
        f"Configured delay (ms) | 16 workers | {sum(r['n'] for r in rows)} requests",
    )
    rows = [
        r
        for r in data.get("bandwidth", [])
        if r.get("clients") == 1 and not r["chunked"] and r["configuredKiB"]
    ]
    for direction in ("upload", "download"):
        transfers = [r for r in rows if r["case"] == direction]
        bars(
            direction,
            direction.title() + " rate",
            "KiB/s",
            transfers,
            [r["configuredKiB"] for r in transfers],
            [("Configured", "configuredKiB"), ("Measured", "measuredKiB")],
            "Single fixed-length transfer per rate | SHA-256 verified",
        )
    rows = [r for r in data.get("failures", []) if r["case"] == "failure"]
    bars(
        "failures",
        "Injected HTTP 503 probability",
        "fraction",
        rows,
        [r["probability"] for r in rows],
        [("Configured", "probability"), ("Observed", "observed")],
        f"{sum(r['n'] for r in rows):,} total requests | Wilson intervals in JSON",
    )
    rows = [r for r in data.get("telemetry", []) if r["case"] == "stream"]
    bars(
        "telemetry",
        "Throughput by active SSE streams",
        "req/s",
        rows,
        [r["subscribers"] for r in rows],
        [("Goodput", "goodput")],
        f"{sum(r['n'] for r in rows):,} attempts | sequential windows | final control after disconnect",
    )
    for name in ["resources", "endurance"]:
        rows = data.get(name, [])
        if not rows:
            continue
        selected = rows[:: max(1, (len(rows) + 11) // 12)]
        labels = [r["case"] if name == "resources" else round(r["elapsed"], 1) for r in selected]
        note = f"{len(rows)} observations | " + (
            "by workload" if name == "resources" else "elapsed seconds | sampled phases"
        )
        bars(
            name + "-memory",
            name.title() + " memory",
            "MiB",
            selected,
            labels,
            [("RSS", "rssMiB"), ("JVM heap", "heapMiB")]
            if all("heapMiB" in r for r in selected)
            else [("RSS", "rssMiB")],
            note,
        )
        bars(
            name + "-cpu",
            name.title() + " CPU",
            "% of one core",
            selected,
            labels,
            [("Process CPU", "cpuPct")],
            note,
        )
        if name == "endurance":
            traffic = [r for r in selected if "rps" in r]
            bars(
                name,
                "Endurance completion rate",
                "req/s",
                traffic,
                [round(r["elapsed"], 1) for r in traffic],
                [("Completed", "rps")],
                note + " | mixed payloads",
            )
    if "playground" in data:
        groups = grouped(data["playground"], ["case"])
        labels = ["WiFi", "Meltdown", "Blackout", "Recovery", "Storm", "Corrupt", "Mobile", "429"]
        rows = [
            {
                k + c: statistics.mean(r[c][k] for r in group)
                for c in ["naive", "resilient"]
                for k in ["successRate", "p95", "averageAttempts"]
            }
            for group in groups.values()
        ]
        for key, title, unit in [
            ("successRate", "Upstream successes", "%"),
            ("p95", "Completion P95", "ms"),
            ("averageAttempts", "Retry amplification", "attempts/op"),
        ]:
            bars(
                "lab-" + key,
                title,
                unit,
                rows,
                labels,
                [("A naive", key + "naive"), ("B resilient", key + "resilient")],
                f"Means across {len(data['playground'])} paired experiments | fallbacks excluded from upstream success",
            )


def generate(dest, data):
    folder = dest / "charts"
    folder.mkdir(exist_ok=True)
    graphs(folder, data)
    summary = {}
    report = [
        "# BreakNet measurements",
        "",
        "See environment.json for the build, inputs and host. All times are in milliseconds unless labelled otherwise.",
        "",
    ]
    for name, rows in data.items():
        with (dest / (name + ".csv")).open("w", newline="") as f:
            fields = list(dict.fromkeys(k for row in rows for k in row))
            writer = csv.DictWriter(f, fieldnames=fields)
            writer.writeheader()
            for row in rows:
                writer.writerow(
                    {k: json.dumps(v) if isinstance(v, (dict, list)) else v for k, v in row.items()}
                )
        summary[name] = {"rows": len(rows)}
        report.extend(
            [
                f"## {name.title()}",
                "",
                f"[{len(rows)} records]({name}.csv) | [Raw JSON]({name}.json)",
                "",
            ]
        )
        if name in ("baseline", "throughput", "sustained"):
            groups = grouped(rows, ["case", "path", "clients", "rate"])
            report.extend(
                [
                    "|Mode|Path|Clients|Offered/s|N|Errors|Median req/s|Min to max|P50 ms|P99 ms|",
                    "|---|---|---:|---:|---:|---:|---:|---:|---:|---:|",
                ]
            )
            for key, g in groups.items():
                rates = [r["rps"] for r in g]
                summary[name][" ".join(map(str, key))] = {
                    "median": statistics.median(rates),
                    "min": min(rates),
                    "max": max(rates),
                }
                report.append(
                    "|"
                    + "|".join(map(str, key))
                    + f"|{sum(r['n'] for r in g)}|{sum(r['errors'] for r in g)}|"
                    f"{statistics.median(rates):.1f}|{min(rates):.1f} to {max(rates):.1f}|{median(g, 'p50'):.3f}|{median(g, 'p99'):.3f}|"
                )
            report.append("")
    for path in sorted(folder.glob("*.svg")):
        report.extend([f"![{path.stem}](charts/{path.name})", ""])
    (dest / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")
    (dest / "REPORT.md").write_text("\n".join(report) + "\n")


if __name__ == "__main__":
    for directory in sys.argv[1:]:
        dest = Path(directory)
        generate(
            dest,
            {
                p.stem: json.loads(p.read_text())
                for p in sorted(dest.glob("*.json"))
                if p.stem not in ("summary", "environment")
            },
        )
