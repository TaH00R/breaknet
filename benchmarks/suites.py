import concurrent.futures
import contextlib
import gzip
import hashlib
import http.client as transport
import json
import math
import os
import statistics
import time
import zlib

from runtime import CLASSES, HOST, JAR, JVM, NOW, cmd, cpu, http
from runtime import resources as snapshot


def baseline(lab):
    for case in ["direct", "cli", "dashboard", "sse"]:
        direct = case == "direct"
        if not direct:
            lab.start(case != "cli")
        with lab.streams(int(case == "sse")):
            lab.load(seconds=lab.args.warmup, direct=direct)
            for i in range(lab.args.repetitions):
                yield dict(case=case, run=i + 1, **lab.load(direct=direct))


def sustained(lab):
    lab.start()
    peers = set()
    with contextlib.closing(transport.HTTPConnection(HOST, lab.port, timeout=5)) as conn:
        for _ in range(100):
            conn.request("GET", "/peer")
            peers.add(int(conn.getresponse().read()))
    for c in lab.args.concurrency:
        for direct in [True, False]:
            lab.load(c, seconds=lab.args.warmup, direct=direct)
            for i in range(lab.args.repetitions):
                yield dict(
                    case="direct" if direct else "proxy",
                    run=i + 1,
                    upstreamPeersFor100=len(peers),
                    **lab.load(c, direct=direct, observe=True),
                )


def throughput(lab):
    lab.start()
    for path in ["/json", "/bytes/16384"]:
        for c in lab.args.concurrency:
            for direct in [True, False]:
                lab.load(c, path, lab.args.warmup, direct=direct)
                for i in range(lab.args.repetitions):
                    yield dict(
                        case="direct" if direct else "proxy",
                        run=i + 1,
                        **lab.load(c, path, direct=direct, observe=True),
                    )
    for rate in [100] if lab.quick else [500, 2000, 5000]:
        yield dict(case="scheduled", **lab.load(32, rate=rate, observe=True))
    lab.start(admission=4)
    lab.config(latencyMs=25)
    yield dict(case="overload", **lab.load(32, observe=True))


def percentile(values, q):
    return sorted(values)[math.ceil(len(values) * q) - 1]


def latency(lab):
    lab.start()
    lab.load(seconds=lab.args.warmup)
    fixed = [0, 10, 100] if lab.quick else [0, 10, 25, 50, 100, 250, 500, 1000]
    jitter = [(100, 25)] if lab.quick else [(100, 25), (100, 50), (500, 200), (1000, 500)]
    for c in [1, 16]:
        for delay, variation in [(d, 0) for d in fixed] + jitter:
            lab.config(latencyMs=delay, jitterMs=variation)
            n = c * (2 if lab.quick else 6 if delay >= 500 else 10)
            before = lab.api("metrics")["completedRequests"]
            row = lab.load(c, count=n)
            for _ in range(100):
                if lab.api("metrics")["completedRequests"] - before == n:
                    break
                time.sleep(0.01)
            else:
                raise RuntimeError("Missing latency events")
            events = lab.api("events")[:n]
            injected = [e["injectedDelayMs"] for e in events]
            actual = [e["durationNanos"] / 1e6 for e in events]
            if delay == 0:
                base = statistics.median(actual)
            errors = [a - i - base for a, i in zip(actual, injected)]
            yield dict(
                case="jitter" if variation else "fixed",
                delay=delay,
                jitter=variation,
                injectedMean=statistics.mean(injected),
                injectedMin=min(injected),
                injectedMax=max(injected),
                outside=sum(abs(i - delay) > variation for i in injected),
                meanOffset=statistics.mean(injected) - delay,
                expectedSD=math.sqrt(variation * (variation + 1) / 3),
                observedSD=statistics.pstdev(injected),
                processingBaseline=base,
                residualMean=statistics.mean(errors),
                residualMedian=statistics.median(errors),
                residualP95=percentile(errors, 0.95),
                injected=injected,
                serverMs=actual,
                **row,
            )


def payload(size):
    return (bytes(range(251)) * (size // 251 + 1))[:size]


def transfer_case(lab, direction, k, chunked, clients):
    up = direction != "download"
    down = direction != "upload"
    bps = k * 1024
    size = int((bps or 1048576) * (0.4 if lab.quick else 1.5))
    lab.config(uploadBytesPerSecond=bps if up else 0, downloadBytesPerSecond=bps if down else 0)
    data = payload(size)
    expected = hashlib.sha256(data).hexdigest()

    def transfer(index):
        upload = up and (direction != "simultaneous" or index == 0)
        download = down and (direction != "simultaneous" or index == 1)
        body = (memoryview(data)[i : i + 8192] for i in range(0, size, 8192)) if chunked else data
        route = (
            ("/echo" if download else "/digest")
            if upload
            else ("/stream/" if chunked else "/bytes/") + str(size)
        )
        start = NOW()
        status, response, _ = http(lab.port, route, body if upload else None, chunked=upload and chunked)
        elapsed = NOW() - start
        digest = hashlib.sha256(response).hexdigest() if download else response.decode()
        if status != 200 or digest != expected:
            raise RuntimeError(f"Transfer integrity failed for {direction} {k}")
        return {
            "seconds": elapsed,
            "bytesPerDirection": size,
            "sha256": digest,
            "direction": ("upload" if upload else "download")
            if direction == "simultaneous"
            else direction,
            "measuredKiB": size / elapsed / 1024,
        }

    usage, start = cpu(lab.proxy), NOW()
    with concurrent.futures.ThreadPoolExecutor(clients) as pool:
        transfers = list(pool.map(transfer, range(clients)))
    cpu_pct = (cpu(lab.proxy) - usage) * 100 / (NOW() - start)
    measured = statistics.mean(t["measuredKiB"] for t in transfers)
    return dict(
        case=direction,
        configuredKiB=k,
        measuredKiB=measured,
        chunked=chunked,
        clients=clients,
        errorPct=(measured / k - 1) * 100 if k and direction != "both" else None,
        transfers=transfers,
        cpuPct=cpu_pct,
        **snapshot(lab.proxy),
    )


def bandwidth(lab):
    lab.start()
    rates = [64, 1024] if lab.quick else [64, 128, 256, 512, 1024, 4096, 16384]
    tests = [(direction, k, False, 1) for k in rates for direction in ("upload", "download")]
    tests += [
        ("upload", 256, True, 1),
        ("download", 256, True, 1),
        ("both", 512, False, 1),
        ("download", 256, False, 3),
        ("upload", 256, False, 3),
        ("download", 0, False, 1),
        ("simultaneous", 512, False, 2),
    ]
    for direction, k, chunked, clients in tests:
        yield transfer_case(lab, direction, k, chunked, clients)
    lab.config(downloadBytesPerSecond=65536)
    with contextlib.closing(transport.HTTPConnection(HOST, lab.port, timeout=5)) as conn:
        conn.request("GET", "/bytes/1048576")
        response = conn.getresponse()
        response.read(4096)
        start = NOW()
        response.close()
    while lab.api("metrics")["activeRequests"] and NOW() - start < 4:
        time.sleep(0.03)
    yield {
        "case": "cancel",
        "releaseMs": (NOW() - start) * 1000,
        "active": lab.api("metrics")["activeRequests"],
        "outcome": lab.api("events")[0]["outcome"],
    }


def wilson(k, n):
    p, z = k / n, 1.95996398454
    center = p + z * z / (2 * n)
    radius = z * math.sqrt((p * (1 - p) + z * z / (4 * n)) / n)
    return [(center - radius) / (1 + z * z / n), (center + radius) / (1 + z * z / n)]


def failures(lab):
    orders = []
    for _ in range(2):
        lab.start()
        lab.config(failureRate=0.5)
        orders.append(lab.load(1, count=100)["order"])
    if orders[0] != orders[1]:
        raise RuntimeError("Sequential seed mismatch")
    yield {"case": "seed", "repeatable": True, "n": 100, "order": orders[0]}
    lab.config()
    lab.load(seconds=lab.args.warmup)
    for p in [0, 0.01, 0.05, 0.1, 0.25, 0.5, 0.75, 1]:
        lab.config(failureRate=p, failureStatus=503)
        calls = lab.calls()
        row = lab.load(16, count=lab.args.count)
        actual = lab.calls() - calls
        k = row["status"].get("503", 0)
        n = row["n"]
        if k + actual != n or row["outcomes"]["INJECTED_ERROR"] != k:
            raise RuntimeError("Failure accounting mismatch")
        yield dict(
            case="failure",
            probability=p,
            observed=k / n,
            absoluteError=abs(p - k / n),
            confidence=wilson(k, n),
            upstreamCalls=actual,
            **row,
        )
    for p in [0.1, 0.5, 1]:
        lab.config(disconnectRate=p)
        calls = lab.calls()
        row = lab.load(8, count=min(lab.args.count, 1000), post=True)
        k = row["outcomes"]["DROPPED"]
        yield dict(
            case="drop",
            probability=p,
            observed=k / row["n"],
            absoluteError=abs(p - k / row["n"]),
            upstreamCalls=lab.calls() - calls,
            transportErrors=row["status"].get("-1", 0),
            **row,
        )


def corruption(lab):
    lab.start()
    lab.config(corruptionMode="BIT_FLIP", corruptionRate=1)
    with contextlib.closing(transport.HTTPConnection(HOST, lab.port, timeout=4)) as conn:
        conn.request("GET", "/gate")
        response = conn.getresponse()
        first = response.read(8192)
        http(lab.upstream, "/release")
        complete = first + response.read()
        if len(first) != 8192 or complete[0] == 0 or complete[1:] != payload(1048576)[1:]:
            raise RuntimeError("Incremental corruption failed")
        yield {"case": "gated", "path": "/gate", "beforeRelease": len(first), "total": len(complete)}
    modes = ["BIT_FLIP", "TRUNCATE", "INVALID_JSON", "EMPTY", "RANDOM"]
    for path in ["/json", "/gzip", "/stream/1024", "/empty", "/bytes/1048576"]:
        original = http(lab.upstream, path)[1]
        for mode in [None] + modes:
            rate = 0 if mode is None else 0.5 if path == "/json" else 1
            lab.config(corruptionRate=rate, corruptionMode=mode)
            n = (12 if lab.quick else 300) if path == "/json" else 3
            modified = invalid = bad_length = flagged = 0
            lengths = set()
            times = []
            for _ in range(n):
                start = NOW()
                status, body, headers = http(lab.port, path)
                times.append((NOW() - start) * 1000)
                if status not in (200, 204):
                    raise RuntimeError("Unexpected status")
                modified += body != original
                flagged += "x-breaknet-corruption" in headers
                lengths.add(len(body))
                bad_length += int(headers.get("content-length", len(body))) != len(body)
                if path in ("/json", "/gzip"):
                    try:
                        json.loads(
                            gzip.decompress(body) if headers.get("content-encoding") == "gzip" else body
                        )
                    except (OSError, ValueError, EOFError, zlib.error):
                        invalid += 1
            yield dict(
                case=mode or "clean",
                path=path,
                n=n,
                probability=rate,
                modified=modified,
                observed=modified / n,
                flagged=flagged,
                invalid=invalid,
                badLength=bad_length,
                lengths=sorted(lengths),
                meanMs=statistics.mean(times),
                **snapshot(lab.proxy),
            )


def probe(name):
    return json.loads(
        cmd("java", *JVM, "-cp", os.pathsep.join(map(str, [CLASSES, JAR])), "Probe", str(name))
    )


def telemetry(lab):
    yield probe("metrics")
    lab.start()
    lab.load(seconds=lab.args.warmup)
    for n in [0, 1, 4, 8, 16, 0]:
        with lab.streams(n) as frame:
            connections = snapshot(lab.proxy).get("connections")
            row = lab.load(seconds=max(1.1, lab.args.duration))
        time.sleep(1.15)
        yield dict(
            case="stream",
            subscribers=n,
            frameBytes=frame,
            connectionsAtStart=connections,
            connectionsAfter=snapshot(lab.proxy).get("connections"),
            **row,
        )
    yield dict(case="poll", **lab.load(seconds=max(1.2, lab.args.duration), observe=True))
    lab.start(console=1)
    lab.load(seconds=lab.args.warmup)
    yield dict(case="console", **lab.load(seconds=max(1.2, lab.args.duration)))


def document(n):
    return "name: load\nrepeat: true\nsteps:\n" + (
        "  - duration: 50ms\n    latencyMs: 1\n    jitterMs: 0\n"
        "  - duration: 50ms\n    latencyMs: 3\n    jitterMs: 1\n"
    ) * (n // 2)


def scenarios(lab):
    lab.start()
    lab.config(latencyMs=2)
    initial = lab.api("config")
    for n in [10] if lab.quick else [10, 100, 1000]:
        yield probe(n)
        yaml = document(n)
        start = NOW()
        lab.api("scenario/validate", yaml)
        validation = NOW() - start
        start = NOW()
        lab.api("scenario/start", yaml)
        startup = NOW() - start
        configs = []

        def check(_, configs=configs):
            c = lab.api("config")
            configs.append((c["latencyMs"], c["jitterMs"]))

        row = lab.load(seconds=max(0.75, lab.args.duration), callback=check)
        start = NOW()
        lab.api("scenario/stop", {})
        cancel = NOW() - start
        if lab.api("config") != initial or not configs or not set(configs) <= {(1, 0), (3, 1)}:
            raise RuntimeError("Inconsistent scenario state")
        yield dict(
            case="underLoad",
            steps=n,
            validateMs=validation * 1000,
            startMs=startup * 1000,
            cancelMs=cancel * 1000,
            observations=configs,
            restored=True,
            **row,
        )


def experiment(lab, seconds=2):
    return dict(
        lab.api("playground/config")["defaults"],
        seconds=seconds,
        count=seconds * 10,
        seed=lab.args.seed,
        cooldownMs=400,
        threshold=3,
    )


def playground(lab):
    lab.start()
    info = lab.api("playground/config")
    before = lab.api("metrics")["totalRequests"]
    for seed in range(lab.args.seed, lab.args.seed + (1 if lab.quick else 2)):
        for profile in info["profiles"]:
            cfg = experiment(lab, 1 if lab.quick else 2)
            cfg.update(profile=profile, seed=seed)
            if profile == "RETRY_STORM":
                cfg.update(retries=5, backoffMs=10, threshold=100)
            data = lab.api("playground/start", cfg)
            start = NOW()
            while data["state"] == "RUNNING":
                if NOW() - start > 20:
                    raise TimeoutError("Experiment did not terminate")
                time.sleep(0.1)
                data = lab.api("playground/results")
            a, b = data["naive"], data["resilient"]
            if data["state"] != "COMPLETED" or a["operations"] != b["operations"]:
                raise RuntimeError("Experiment incomplete")
            for c in (a, b):
                if (
                    c["successes"] + c["failures"] + c["fallbacks"] != c["completed"]
                    or c["requests"] != c["operations"] - c["rejections"] + c["retries"]
                ):
                    raise RuntimeError("Operation accounting mismatch")
            if lab.api("metrics")["totalRequests"] != before:
                raise RuntimeError("Primary traffic changed")
            yield dict(case=profile, amplification=b["requests"] / max(1, a["requests"]), **data)


def sample(lab, case, seconds):
    start, used = NOW(), cpu(lab.proxy)
    time.sleep(seconds)
    return dict(
        case=case,
        cpuPct=(cpu(lab.proxy) - used) * 100 / (NOW() - start),
        seconds=NOW() - start,
        **snapshot(lab.proxy, True),
    )


def resources(lab):
    interval = 0.4 if lab.quick else 2
    lab.start(False)
    yield sample(lab, "idleCLI", interval)
    lab.start()
    yield sample(lab, "idleDashboard", interval)
    for name, c, path in [
        ("moderate", 8, "/json"),
        ("high", 128, "/json"),
        ("streaming", 4, "/stream/1048576"),
    ]:
        samples = []

        def during(_, samples=samples):
            if not samples:
                samples.append(snapshot(lab.proxy, True))

        row = lab.load(c, path, max(1, lab.args.duration), callback=during)
        yield dict(case=name, **{**row, **samples[0]})
    with lab.streams(4):
        yield sample(lab, "sse", interval)
    lab.api("scenario/start", document(10))
    yield sample(lab, "scenario", interval)
    lab.api("scenario/stop", {})
    lab.api("playground/start", experiment(lab, 2))
    yield sample(lab, "experiment", 0.7)
    while lab.api("playground/status")["state"] == "RUNNING":
        time.sleep(0.1)
    yield sample(lab, "completed", interval)
    lab.api("playground/start", experiment(lab, 5))
    time.sleep(0.25)
    lab.api("playground/stop", {})
    yield sample(lab, "cancelled", interval)


def endurance(lab):
    lab.start()
    total = (
        lab.args.duration
        if lab.args.suite == ["endurance"]
        else {"smoke": 6, "standard": 30, "full": 1800}[lab.args.profile]
    )
    phase = 0
    with lab.streams(1):
        started = NOW()
        while NOW() - started < total:
            name = ["faults", "scenario", "stream", "playground"][phase % 4]
            lab.config(latencyMs=5 if phase % 4 == 0 else 0)
            if name == "scenario":
                lab.api("scenario/start", document(10))
            if name == "playground" and lab.api("playground/status")["state"] != "RUNNING":
                lab.api("playground/start", experiment(lab, 1))
            seconds = min(max(0.1, total - (NOW() - started)), 1 if lab.quick else 5)
            row = lab.load(
                8,
                "/stream/1048576" if name == "stream" else "/json",
                seconds,
                rate=8 if name == "stream" else 200,
            )
            if name == "scenario":
                lab.api("scenario/stop", {})
            if row["history"] > 4096 or row["errors"]:
                raise RuntimeError("Unexpected endurance failure")
            yield dict(case=name, elapsed=NOW() - started, **{**row, **snapshot(lab.proxy, True)})
            phase += 1
    lab.api("playground/stop", {})
    lab.config()
    yield dict(elapsed=NOW() - started, **sample(lab, "settled", 1))
