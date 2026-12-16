import contextlib
import datetime
import hashlib
import http.client as transport
import json
import os
import platform
import queue
import re
import shutil
import socket
import subprocess
import threading
import time
from pathlib import Path

import psutil

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / "target/breaknet.jar"
CLASSES = ROOT / "target/bench"
HOST = "127.0.0.1"
JVM = ["-Xms32m", "-Xmx384m", "-Djava.net.preferIPv4Stack=true"]
NOW = time.perf_counter


def cmd(*args):
    return subprocess.check_output(args, cwd=ROOT, text=True, stderr=subprocess.STDOUT).strip()


def read(path):
    try:
        return Path(path).read_text().strip()
    except OSError:
        return None


def environment(args):
    java = cmd("java", "-XshowSettings:properties", "-version")
    cpu = re.search(r"model name\s*:\s*(.+)", read("/proc/cpuinfo") or "")
    try:
        import resource

        limits = {k: resource.getrlimit(getattr(resource, k)) for k in ["RLIMIT_NOFILE", "RLIMIT_NPROC"]}
    except (ImportError, AttributeError):
        limits = {}
    status = cmd("git", "status", "--porcelain")
    return {
        "timestamp": datetime.datetime.now(datetime.UTC).isoformat(),
        "revision": cmd("git", "rev-parse", "HEAD"),
        "dirty": bool(status),
        "changedFiles": len(status.splitlines()),
        "jarSha256": hashlib.sha256(JAR.read_bytes()).hexdigest(),
        "version": re.search(r"<version>(.*?)</version>", (ROOT / "pom.xml").read_text())[1],
        "cpu": cpu[1] if cpu else platform.processor(),
        "physical": psutil.cpu_count(False),
        "logical": psutil.cpu_count(),
        "ramBytes": psutil.virtual_memory().total,
        "os": platform.system(),
        "kernel": platform.release(),
        "architecture": platform.machine(),
        "governor": read("/sys/devices/system/cpu/cpu0/cpufreq/scaling_governor"),
        "frequencyMHz": psutil.cpu_freq()._asdict() if psutil.cpu_freq() else None,
        "ports": read("/proc/sys/net/ipv4/ip_local_port_range"),
        "limits": limits,
        "java": [
            s.strip()
            for s in java.splitlines()
            if s.strip().startswith(("java.version =", "java.vendor ="))
        ],
        "jvm": JVM,
        "upstreamExtra": ["-Dsun.net.httpserver.nodelay=true"],
        "maven": cmd("mvn", "-v").splitlines()[0].split(" (")[0],
        "python": platform.python_version(),
        "psutil": psutil.__version__,
        "uv": cmd("uv", "--version") if shutil.which("uv") else None,
        "options": {k: v for k, v in vars(args).items() if k != "output"},
    }


def port(value):
    with socket.socket() as s:
        s.bind((HOST, value))
        return s.getsockname()[1]


def http(number, path, body=None, method=None, content="application/json", chunked=False, headers=None):
    with contextlib.closing(transport.HTTPConnection(HOST, number, timeout=35)) as conn:
        conn.request(
            method or ("GET" if body is None else "POST"),
            path,
            body,
            {"Content-Type": content, **(headers or {})},
            encode_chunked=chunked,
        )
        response = conn.getresponse()
        data = response.read()
        return response.status, data, {k.lower(): v for k, v in response.getheaders()}


def stop(proc):
    if proc and proc.poll() is None:
        proc.terminate()
        try:
            proc.wait(4)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()


def process(*args):
    return subprocess.Popen(
        ["java", *JVM, *map(str, args)],
        cwd=ROOT,
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        text=True,
        bufsize=1,
    )


def cpu(proc):
    t = psutil.Process(proc.pid).cpu_times()
    return t.user + t.system


def resources(proc, jvm=False):
    p = psutil.Process(proc.pid)
    data = {"rssMiB": p.memory_info().rss / 1048576, "threads": p.num_threads()}
    with contextlib.suppress(psutil.Error, AttributeError):
        data.update(fds=p.num_fds(), connections=len(p.net_connections(kind="tcp")))
    if jvm and shutil.which("jstat"):
        with contextlib.suppress(subprocess.SubprocessError, ValueError, KeyError):
            lines = cmd("jstat", "-gc", str(proc.pid)).splitlines()
            stats = dict(zip(lines[-2].split(), lines[-1].split()))
            data.update(
                heapMiB=sum(float(stats[k]) for k in ("S0U", "S1U", "EU", "OU")) / 1024,
                gcSeconds=float(stats["GCT"]),
                youngGC=int(stats["YGC"]),
                fullGC=int(stats["FGC"]),
            )
    return data


class Lab:
    def __init__(self, args):
        self.args = args
        self.quick = args.profile == "smoke"
        self.proxy = self.up = self.driver = None
        self.responses = queue.Queue()
        self.dashboard = False

    def launch(self):
        CLASSES.mkdir(exist_ok=True)
        cmd(
            "javac",
            "--release",
            "21",
            "-cp",
            str(JAR),
            "-d",
            str(CLASSES),
            *map(str, (ROOT / "benchmarks/support").glob("*.java")),
        )
        cp = os.pathsep.join(map(str, [CLASSES, JAR]))
        self.up = process(
            "-Dsun.net.httpserver.nodelay=true", "-cp", cp, "Upstream", self.args.upstream_port
        )
        self.upstream = int(self.up.stdout.readline())
        self.driver = process("-cp", cp, "Load")

        def collect():
            for line in self.driver.stdout:
                self.responses.put(line)
            self.responses.put(None)

        threading.Thread(target=collect, daemon=True).start()

    def close(self):
        for p in [self.driver, self.proxy, self.up]:
            stop(p)

    def start(self, dashboard=True, console=0, admission=1024):
        stop(self.proxy)
        self.dashboard = dashboard
        self.port = port(self.args.proxy_port)
        self.management = port(self.args.management_port)
        while self.port == self.management:
            if self.args.management_port:
                raise ValueError("Ports must be distinct")
            self.management = port(0)
        args = [
            "-jar",
            JAR,
            "proxy",
            "--target",
            f"http://{HOST}:{self.upstream}",
            "--port",
            self.port,
            "--max-concurrent",
            admission,
            "--seed",
            self.args.seed,
            "--metrics-interval",
            console,
        ]
        if dashboard:
            args.extend(["--dashboard", "--management-port", self.management])
        self.proxy = process(
            *([f"-Dsun.net.httpserver.nodelay={self.args.nodelay}"] if self.args.nodelay else []), *args
        )

        def drain(stream):
            for line in stream:
                pass

        threading.Thread(target=drain, args=(self.proxy.stdout,), daemon=True).start()
        for _ in range(200):
            if self.proxy.poll() is not None:
                raise RuntimeError("Proxy exited during startup")
            try:
                if dashboard:
                    self.api("health")
                    self.base = self.api("config")
                else:
                    http(self.port, "/empty")
                return
            except OSError:
                time.sleep(0.05)
        raise TimeoutError("Proxy startup")

    def api(self, route, body=None, method=None):
        yaml = isinstance(body, str)
        payload = body.encode() if yaml else json.dumps(body).encode() if body is not None else None
        status, data, _ = http(
            self.management,
            "/api/" + route,
            payload,
            method,
            "application/yaml" if yaml else "application/json",
        )
        if status != 200:
            raise RuntimeError(f"{route} returned {status}: {data[:200]}")
        return json.loads(data)

    def config(self, **overrides):
        return self.api("config", dict(self.base, enabled=bool(overrides), **overrides), "PUT")

    def calls(self):
        return int(http(self.upstream, "/count")[1])

    def load(
        self,
        clients=8,
        path="/json",
        seconds=None,
        count=0,
        direct=False,
        rate=0,
        post=False,
        observe=False,
        callback=None,
    ):
        plan = {
            "port": self.upstream if direct else self.port,
            "path": path,
            "clients": clients,
            "seconds": seconds or self.args.duration,
            "count": count,
            "rate": rate,
            "post": post,
        }
        proc = self.up if direct else self.proxy
        track = self.dashboard and not direct
        before = self.api("metrics") if track else None
        cpu0, start = cpu(proc), NOW()
        self.driver.stdin.write(json.dumps(plan) + "\n")
        self.driver.stdin.flush()
        active = []
        while True:
            try:
                line = self.responses.get(timeout=0.2)
                if line is None:
                    raise RuntimeError("Java driver stopped")
                row = json.loads(line)
                break
            except queue.Empty:
                if callback:
                    callback(NOW() - start)
                if track and observe:
                    active.append(self.api("metrics")["activeRequests"])
                if NOW() - start > max(60, plan["seconds"] + 45, count / 5):
                    raise TimeoutError("Driver timed out")
        row.update(
            cpuPct=100 * (cpu(proc) - cpu0) / (NOW() - start),
            **resources(proc),
            clients=clients,
            path=path,
            rate=rate,
        )
        if track:
            after = self.api("metrics")
            row["outcomes"] = {
                k: v - before["outcomeCounts"][k] for k, v in after["outcomeCounts"].items()
            }
            row["history"] = after["latencySamples"]
            row["peakActiveSample"] = max(active, default=None)
        return row

    @contextlib.contextmanager
    def streams(self, count):
        clients, sizes, readers = [], [], []

        def drain(response):
            try:
                while response.readline():
                    pass
            except (OSError, ValueError, transport.HTTPException):
                pass

        try:
            for _ in range(count):
                conn = transport.HTTPConnection(HOST, self.management, timeout=8)
                clients.append(conn)
                conn.request("GET", "/api/stream")
                r = conn.getresponse()
                if r.status != 200:
                    raise RuntimeError(f"SSE status {r.status}")
                sizes.append(sum(len(r.readline()) for _ in range(3)))
                reader = threading.Thread(target=drain, args=(r,), daemon=True)
                readers.append(reader)
                reader.start()
            yield sum(sizes) / max(1, len(sizes))
        finally:
            for conn in clients:
                with contextlib.suppress(OSError, AttributeError):
                    conn.sock.shutdown(socket.SHUT_RDWR)
            for reader in readers:
                reader.join(2)
            for conn in clients:
                conn.close()
