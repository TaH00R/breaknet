# <img src="../src/main/resources/dashboard/logo.svg" width="36" alt=""> BreakNet

BreakNet is a standalone Java 21 HTTP reverse proxy for testing applications under unreliable network conditions. It runs the proxy, local dashboard and optional experiments in one executable JAR.

![BreakNet overview before the latest dashboard refinements](screenshots/Overview.png)

## Build and run

Use JDK 21 and Maven. Run these commands from the repository root.

```sh
mvn clean verify
java -jar target/breaknet.jar proxy --target http://127.0.0.1:8080 --dashboard --seed 42 --metrics-interval 2
```

Point your application at **http://127.0.0.1:9090** to forward traffic to the target. Open [the dashboard](http://127.0.0.1:9091). Replace the target with your own HTTP or HTTPS service. The Playground can run even when that target is offline.

If you already have a `breaknet` launcher on your PATH, the equivalent command is

```sh
breaknet proxy --target http://127.0.0.1:8080 --dashboard --seed 42 --metrics-interval 2
```

Use `java -jar target/breaknet.jar proxy --help` for all options. Change the listener with `--port` and the dashboard with `--management-port`. Omit `--dashboard` to disable management entirely. The dashboard needs no build step, external assets or Node runtime. For development, also run

```sh
node --check src/main/resources/dashboard/app.js
git diff --check
jar tf target/breaknet.jar
```

## Dashboard

* **Overview** shows the route, session totals, current concurrency, rolling rates over up to 10 seconds, percentiles from the latest 4,096 completions and up to 901 chart samples. Choose a preset or edit individual values. Check Enabled for manual faults. Apply sends the entire configuration. Live apply waits 400 ms after the last edit. Zero bandwidth means unlimited. The mode dropdown defaults to the CLI corruption mode.
* **[Traffic](screenshots/Traffic.png)** keeps up to 500 observed completions. Filter or sort, then open a row for measured timings, bytes, faults and raw event metadata. Pause freezes the table. Clear view leaves server counters intact. Fast bursts can exceed the 100 events delivered in each one-second stream snapshot.
* **[Scenarios](screenshots/Scenarios.png)** runs a sequence on the primary proxy. Use the builder, import a local file or edit YAML. Validate & sync checks YAML before enabling builder edits. Unknown fields fail validation. Builder edits normalize formatting and remove comments. Export the original first if comments matter.
* **[Playground](screenshots/Playground.png)** runs a paired experiment isolated from the primary proxy. Choose a profile, tune the workload and run. Cancel stops scheduling and interrupts outstanding attempts and waits. Repeat uses the last configuration. Download JSON for samples and recent events or CSV for aggregate client statistics before resetting or starting another run.
* **Settings** controls row density and replay motion in local browser storage.

A faulted request experienced at least one recorded injection. The HTTP error rate counts responses with status 400 or higher, including upstream and injected errors. Both use completed requests as the denominator. A delayed 200 contributes to the fault rate only. A dropped transfer can have no HTTP status. Inspect the outcome for upstream transport errors.

The topology replays completed HTTP events with illustrative timing. Arrows show direction. At most 12 new events per update and 24 simultaneous markers are shown. The display respects reduced motion and skips hidden tabs. BreakNet operates at the HTTP layer. It cannot emulate TCP congestion control, packet loss, DNS or TLS handshakes. Blackout returns 503 and response drop closes the exchange.

## Scenarios

```yaml
name: Recovery
repeat: false
steps:
  - name: Warm up
    duration: 5s
    preset: IDEAL
  - name: Congestion
    duration: 15s
    preset: MOBILE_3G
    failureRate: 0.25
  - name: Outage
    duration: 5s
    preset: BLACKOUT
```

Launch with `--scenario scenarios/mobile-journey.yaml` or use the workspace. Durations accept positive whole numbers with ms, s, m or h up to 24 hours per step. A document contains 1 to 1,000 steps. Each starts from its preset (IDEAL by default) and can override configuration fields. Rates in YAML and JSON are fractions from 0 to 1. Bandwidth is bytes per second. Manual writes are locked during execution. Stop or normal completion restores the pre-run configuration. Remaining time is for the current step.

## How experiments work

Each run creates a loopback synthetic service and two private reverse proxies on ephemeral ports. GET requests use a per-run path and fixed local destinations. Synthetic endpoints provide JSON, a deterministic byte pattern, delayed responses and service failures. Both clients check the expected bytes for scoring. A performs one attempt. B can retry transport errors, invalid bodies and HTTP 408, 429, 500, 502, 503 and 504. Its exponential delay is sampled between half the capped delay and the full cap. The breaker tracks consecutive failed logical operations. After cooldown, one half-open probe can restore service or reopen the circuit. Earlier in-flight completions cannot close a newer circuit.

A logical operation is one requested unit of work. An HTTP attempt is one client submission, including retries. A breaker rejection produces zero attempts. A valid upstream response before the deadline counts as success. A local offline fallback is tracked separately. Completed operations equal upstream successes plus failures plus fallbacks. Latency includes backoff and fast rejections. Throughput counts completions per elapsed second, including fallback results. The JDK may retry a transport internally. The attempt counter measures application submissions.

| Profile | Behavior |
| --- | --- |
| Unstable WiFi | 15 to 179 ms of delay and 30% HTTP failures |
| Server Meltdown | Failure probability grows with operation index |
| Complete Blackout | Every attempt receives 503 |
| Network Recovery | First half of planned operations receive blackout |
| Retry Storm | 85% 502 responses with aggressive retry defaults in the UI |
| Corrupted Responses | 50% deterministic invalid JSON injection |
| Slow Mobile Network | 150 to 549 ms delay and 8 KiB/s download cap |
| Rate Limited API | 55% HTTP 429 responses |

Operation and attempt indices determine the seeded fault assignment independently of scheduling. A pair holds one concurrency slot until both finish. Duration limits admission, and admitted calls drain under their deadlines. Slow pairs may reduce the number submitted or prevent reaching the recovery phase. Throughput reflects paired pacing. Machine load, timeouts and breaker transitions can vary across repeats. A seed on the primary proxy instead follows arrival order.

| Configuration | Limits |
| --- | --- |
| seconds, count | 1 to 120 seconds, 1 to 3,000 pairs, up to 100 planned pairs/s |
| concurrency, payloadBytes | 1 to 16 pairs, 1 to 65,536 bytes |
| seed, profile | Signed long and one of the eight profile IDs. Use a JS safe integer in the browser |
| retries, backoffMs, maxBackoffMs | 0 to 5 retries, initial 0 to 2,000 ms, cap from initial to 5,000 ms |
| timeoutMs, deadlineMs | 1 to 5,000 ms per attempt, 1 to 10,000 ms overall |
| threshold, cooldownMs, fallback | 1 to 3,000 failures, 1 to 30,000 ms, boolean |
| serviceDelayMs, serviceFailurePercent | 0 to 2,000 ms, 0 to 100% |

## Management API

Use the dashboard origin. JSON writes require `application/json`. Use an empty object for actions without parameters. Scenario validation and start require `application/yaml`. Read the current document before PUT. Errors use a JSON error field. Invalid documents return 400, conflicts 409 and unsupported media 415.

| Method | Path | Purpose |
| --- | --- | --- |
| GET | /api/health, /api/info | Health, session and route |
| GET, PUT | /api/config | Read or replace all fault fields. PUT returns X-Revision |
| GET | /api/presets | Named configurations |
| POST | /api/presets/{NAME} | Activate a preset |
| GET | /api/metrics, /api/events | Snapshot and latest 200 events |
| GET | /api/stream | SSE telemetry with metrics, events, configuration, revision and scenario |
| GET | /api/scenario | Status and step durations |
| POST | /api/scenario/validate, /api/scenario/start | Validate to JSON or execute a YAML document |
| POST | /api/scenario/stop | Cancel and restore baseline |
| GET | /api/playground/config | Defaults and profile IDs |
| POST | /api/playground/start | Send the full defaults object with desired changes |
| GET | /api/playground/status, /api/playground/results | Current or last comparison as JSON |
| POST | /api/playground/stop, /api/playground/reset | Cancel or clear an inactive run |

## Architecture and boundaries

JDK HttpServer dispatches to virtual threads with semaphore admission. The proxy reads an immutable configuration for each exchange, applies latency and early failures, then streams uploads and responses through bandwidth, drop and corruption handlers. The upstream request timeout covers response streaming. Cancellation depends on JDK socket interruption and cannot retract work already processed upstream. Metrics keep bounded history. Scenario transitions and management writes coordinate on the runner. The dashboard renders server measurements using SVG, Canvas and vanilla JavaScript.

The unauthenticated management listener binds to IPv4 loopback and checks Host and Origin. It limits concurrent handlers to 64 and SSE streams to 16, with 1 MiB input limits, same-origin CSP and fixed resource paths. Never expose it through a public tunnel. Other local processes can use the API. The proxy forwards real traffic, including credentials needed by your target. Dashboard events omit headers, bodies and query strings. Paths can still contain sensitive values. Use test data. Playground history stays in memory for one run with up to 100 events per client, 500 history samples and 128 breaker transitions.

See the [verification report](verification.md) for measurements, screenshots and limitations.

## Performance benchmarks

The [Phase 13 report](../BENCHMARKS.md) compares direct HTTP and proxied requests, measures injection accuracy and resource use, and covers all eight Playground profiles. The [runner guide](../benchmarks/README.md) explains workload limits, measurement conditions and raw output. Start with `uv run python benchmarks/run.py --profile smoke` after building.

The CLI requests TCP_NODELAY from the JDK HTTP server by default. To compare with the previous socket behavior on a supporting JDK, use `java -Dsun.net.httpserver.nodelay=false -jar target/breaknet.jar proxy --target http://127.0.0.1:8080`. This implementation-specific property applies to HTTP servers in that JVM. Other JVMs may ignore it.
