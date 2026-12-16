# BreakNet performance measurements

These results describe one Linux loopback setup. Both sides of the proxy and the load generator shared the machine. A different network, JDK, upstream, CPU governor or payload can move the saturation point substantially.

## Setup

The clean starting revision was `cfc3d7e` with 156 passing tests. The baseline JAR, a trial with one JVM property, a CLI change and a subsequent bandwidth change are distinguished by the run metadata. Measurements from uncommitted builds carry the base Git revision, working tree state and actual JAR SHA-256. The CLI and bandwidth changes added five regression tests.

| Component | Measurement conditions |
| --- | --- |
| CPU | Intel Core i5-13420H, 8 physical and 12 logical cores, powersave governor |
| Memory | 15.32 GiB system RAM, 32 MiB initial and 384 MiB maximum Java heap per process |
| System | Linux x86_64, 7.3.8-1-cachyos, IPv4 loopback, open file limit 1,048,576 |
| Tools | Arch Linux OpenJDK 21.0.13.1, Maven 3.10.2, Python 3.12.16, psutil 7.2.2, uv 0.13.15 |
| Workload | Separate Java HTTP/1.1 client and JDK HTTP server, connection reuse, virtual workers. Pre-generated 27-byte JSON and 16 KiB binary bodies |
| Monitoring | Process CPU deltas, psutil RSS, threads, sockets and descriptors. jstat heap and GC in resource and endurance runs |

The client times requests through complete body consumption. Fixed concurrency is closed loop. Slow completions suppress future arrivals, so tails can understate queueing under constant arrivals. The fixed-rate checks include delay from each intended arrival time. The client uses bounded workers and counts drain time. Each timed row records attempt rate, 2xx goodput, transferred response bytes/s, status counts, mean, P50, P90, P95, P99, maximum and P99.9 for at least 1,000 samples. Quantiles use nearest rank. Telemetry outcomes are deltas of independently read counters. Snapshot boundaries can move by a completion.

## Small responses and TCP_NODELAY

With the original CLI, eight persistent workers repeatedly saw about 42 ms per proxied JSON request. Changing only the JDK server's TCP_NODELAY setting in the trial eliminated that plateau. This is consistent with interaction between small header and body writes and delayed ACKs. No packet trace was collected. The CLI now sets `sun.net.httpserver.nodelay` before starting the server, respecting an explicit JVM override. The controlled upstream had the option enabled throughout.

| Mode | Median req/s | Window range | P50 ms | P95 ms | P99 ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| Original direct | 89,127 | 63,620 to 95,296 | 0.080 | 0.135 | 0.251 |
| Original CLI | 190 | 189 to 191 | 41.990 | 42.960 | 43.728 |
| Original CLI with option | 9,693 | 4,854 to 16,077 | 0.767 | 1.276 | 2.345 |
| Updated direct | 41,987 | 27,863 to 54,410 | 0.172 | 0.300 | 0.531 |
| Updated CLI | 7,562 | 3,730 to 13,501 | 0.950 | 1.928 | 2.804 |
| Dashboard enabled | 9,095 | 6,348 to 14,600 | 0.812 | 1.382 | 2.271 |
| Dashboard with one SSE subscriber | 9,232 | 6,599 to 15,880 | 0.804 | 1.345 | 2.223 |

Each mode used one second of warmup followed by three two-second windows sharing a JVM. Reported percentiles are medians of window percentiles. The updated CLI minus its direct control gives **0.778 ms at P50 and 2.273 ms at P99**. These are aggregate differences. JIT warmup continued during the measurements and direct throughput varied across runs. The dashboard's higher measured rate cannot establish a causal performance benefit. The faster CLI consumed more aggregate CPU while processing much more work.

![Small response latency](docs/benchmarks/baseline.svg)

## Concurrency and saturation

The sweep used a half-second warmup and two one-second measurement windows per path, concurrency and destination, with up to 1,024 workers. It ran direct controls at every level. The bars show median successful responses per second. The throughput plateau for this setup started around **64 workers**. The short-window JSON result there was 21,524 req/s with 6.76 ms P99. The direct upstream still served 54,543 req/s. At 128 workers proxy JSON throughput fell to 10,832 req/s. Larger payloads held near 19,500 req/s at 64 to 128 workers.

![Small JSON throughput](docs/benchmarks/throughput-json.svg)
![16 KiB throughput](docs/benchmarks/throughput-16k.svg)
![Small JSON tail](docs/benchmarks/tail-json.svg)
![16 KiB tail](docs/benchmarks/tail-16k.svg)

At 1,024 workers the proxy's P99 exceeded one second on both payloads. Direct throughput also degraded above 128 workers. The JSON sweep saw twelve 502 responses at 256 to 1,024 clients and one direct transport failure. The binary sweep had one additional proxy error. Pool churn, shared CPU and the upstream's own connection handling can affect this region. The sweep cannot isolate a single root cause.

Scheduled 500, 2,000 and 5,000 req/s checks each completed the requested count without errors over a one-second offer interval. In a separate four-permit overload check with 32 workers and 25 ms injected delay, 27,989 of 28,120 attempts received admission rejections. The high attempt rate represented only 131 successful responses.

## Latency and jitter

All 1,768 recorded delay assignments across 24 cases stayed inside the configured ranges. Fixed assignments matched exactly from 0 through 1,000 ms. For a 100 ms delay, mean client completion took 101.57 ms with one worker and 101.98 ms with 16. At 1,000 ms those means were 1,001.51 and 1,001.84 ms. The raw files include proxy durations and residual errors after subtracting the assigned delay and a zero-delay processing median. Residuals include scheduling and HTTP work and can be negative. They do not isolate sleep error.

![Fixed delay](docs/benchmarks/latency.svg)

| Delay and jitter in ms | Workers | N | Observed bounds | Observed SD ms | Uniform SD ms |
| --- | ---: | ---: | --- | ---: | ---: |
| 100 ± 25 | 16 | 160 | 75 to 125 | 13.8 | 14.7 |
| 100 ± 50 | 16 | 160 | 50 to 150 | 29.7 | 29.2 |
| 500 ± 200 | 16 | 96 | 300 to 692 | 116.2 | 115.8 |
| 1,000 ± 500 | 16 | 96 | 502 to 1,497 | 302.4 | 289.0 |

## HTTP failures and dropped responses

Each probability used 10,000 attempts. The upstream count plus injected failures equalled attempts in every case. Two fresh seeded proxies produced the same 100 sequential outcomes. Concurrent arrival order remains scheduler-dependent.

| Target % | Observed % | Wilson 95% interval in % | Upstream calls |
| ---: | ---: | --- | ---: |
| 0 | 0 | 0 to 0.038 | 10,000 |
| 1 | 0.99 | 0.814 to 1.204 | 9,901 |
| 5 | 4.95 | 4.542 to 5.393 | 9,505 |
| 10 | 10.02 | 9.447 to 10.624 | 8,998 |
| 25 | 25.23 | 24.388 to 26.091 | 7,477 |
| 50 | 51.00 | 50.020 to 51.979 | 4,900 |
| 75 | 75.05 | 74.192 to 75.888 | 2,495 |
| 100 | 100 | 99.962 to 100 | 0 |

The 50% target fell just outside its interval. A single seeded sample across multiple comparisons cannot establish bias. At 10%, 50% and 100% response-drop settings, the proxy recorded 100, 519 and 1,000 drops in 1,000 attempts each. Those matched client transport errors. All 3,000 requests reached the upstream before the simulated disconnect.

![Observed probability](docs/benchmarks/failures.svg)

## Per-transfer throttling

Each fixed-length upload or download used 1.5 seconds of data at the configured limit. Timing includes connection setup and response completion. Uploads include upstream hashing. SHA-256 matched for all completed transfers. Each cell is one transfer, so small differences are sensitive to scheduling.

At 16 MiB/s the bucket's maximum 8,192-byte chunk is due every 488 microseconds. The old refill capped accumulated tokens before paying for the chunk already waiting. Late wakeups therefore lost time on every full chunk. The change credits the pending chunk during a wait and caps the remaining balance at one bucket. Clock-controlled tests cover repeated oversleep, a very late wakeup and an idle transfer.

| KiB/s | Original upload error | New upload error | Original download error | New download error |
| ---: | ---: | ---: | ---: | ---: |
| 64 | -3.05% | -4.75% | -0.39% | -0.16% |
| 128 | -0.70% | -0.40% | -0.54% | -0.17% |
| 256 | -0.53% | -0.30% | -0.82% | -0.15% |
| 512 | -0.79% | -0.47% | -1.54% | -0.30% |
| 1,024 | -2.36% | -0.25% | -2.68% | -0.20% |
| 4,096 | -5.53% | -0.55% | -5.67% | -0.21% |
| 16,384 | -17.02% | -1.95% | -15.77% | -0.45% |

![Upload](docs/benchmarks/upload.svg)
![Download](docs/benchmarks/download.svg)

Three concurrent 256 KiB/s transfers averaged 255.44 KiB/s per upload and 255.58 per download. Chunked requests and responses measured 255.41 and 255.34 KiB/s. A simultaneous upload and download averaged 511.03 KiB/s at a 512 KiB/s per-direction limit. The echo case in the raw files serializes the two directions, explaining the apparent half-rate per direction over the combined elapsed time. Only the adjusted run includes independent simultaneous transfers.

Closing a throttled download after 4 KiB released the active request in about 164 ms. The proxy reported PROXY_ERROR. Downstream cancellation classification remains imprecise.

## Corruption and streaming

At a configured 50% corruption probability, 300 JSON responses per mode yielded 146 BIT_FLIP, 167 TRUNCATE, 136 INVALID_JSON, 167 EMPTY and 143 RANDOM modifications in the adjusted run. All modified samples failed JSON validation. Observed modifications matched the fault header. No advertised length disagreed with the actual response. The suite also covered gzip, chunked, 1 MiB and bodyless 204 responses. Bodyless responses stayed untouched. Unknown-length truncation produced an empty body. Mean wall times include a fresh connection and vary with the number of bytes sent.

For the gated 1 MiB BIT_FLIP check the upstream wrote 64 KiB and waited for a separate release request. The client verified 8 KiB arrived before releasing the rest, then verified that only the first byte differed. This establishes incremental delivery for that mode. RSS samples alone cannot prove every streaming path has constant memory use.

## Telemetry and scenarios

For 500 in-process observations after 100 warmups with a full 4,096-event history, snapshot generation took 0.039 ms at P50 and 0.109 ms at P95. Median snapshot JSON serialization was 0.017 ms. The synthetic history used short, uniform requests. Actual SSE frames including the latest 100 requests averaged about 21 KiB. With 16 subscribers, 34 TCP sockets were observed at the start and 18 after disconnect. At all subscriber levels socket counts returned to 18.

The 16-stream window achieved 20,120 req/s, about 9.7% below the subsequent zero-stream control at 22,291. The initial zero-stream control achieved only 6,531 req/s. Warmup and ordering prevent treating that difference as an isolated cost. Polling metrics every 200 ms measured 18,172 req/s. Console reporting used a fresh process and measured 6,590 req/s. Tracing, byte accounting, fault counters and history are always enabled, so their individual costs remain unmeasured.

![Telemetry](docs/benchmarks/telemetry.svg)

| Steps | Median parse and validate ms | Startup via API ms | Drift after two cycles ms | Cancel via API ms |
| ---: | ---: | ---: | ---: | ---: |
| 10 | 1.46 | 8.43 | 4.92 | 1.38 |
| 100 | 3.35 | 4.74 | 26.84 | 1.93 |
| 1,000 | 8.08 | 16.42 | 185.33 | 1.01 |

The in-process probe sampled 5 ms steps at about 1 ms intervals. No transitions were missed. Drift includes startup and observation delay. Scheduling the next step relative to the current transition can accumulate delay. The separate concurrent HTTP tests used 50 ms steps. Sampled configurations matched complete step definitions and cancellation restored the exact baseline.

## Chaos Playground

The standard run used seeds 42 and 43, 20 planned pairs per profile per seed, four slots, 2 KiB responses, a two-second admission interval, a 400 ms attempt timeout and a 1,500 ms deadline. B used two retries, threshold three and 400 ms cooldown. Retry Storm used five retries, threshold 100 and 10 ms initial backoff. Both clients used the same per-operation fault assignment. The table sums counts across seeds. See [the raw comparison](docs/benchmarks/standard.json) for both clients' P50/P95/P99, classes of failure, deadlines, throughput, attempt events and breaker transitions.

| Profile | Pairs | A upstream OK | B upstream OK | B attempts | B fallbacks | B rejected |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Unstable WiFi | 40 | 29 | 36 | 56 | 4 | 0 |
| Server Meltdown | 40 | 23 | 29 | 64 | 11 | 2 |
| Complete Blackout | 40 | 0 | 0 | 36 | 40 | 28 |
| Network Recovery | 40 | 20 | 12 | 42 | 28 | 18 |
| Retry Storm | 40 | 4 | 24 | 176 | 16 | 0 |
| Corrupted Responses | 40 | 25 | 35 | 63 | 5 | 0 |
| Slow Mobile Network | 18 | 0 | 0 | 42 | 18 | 4 |
| Rate Limited API | 40 | 24 | 35 | 66 | 5 | 0 |

A made one HTTP attempt per pair. B's fallback responses are excluded from upstream successes. The breaker reduced blackout traffic but delayed recovery. Validation allowed retries on corrupt bodies. Retry Storm improved success at 4.4 times the attempt volume. Slow Mobile admitted only nine pairs per seed because the slower client held each paired slot. Timeouts, concurrent scheduling and breaker state can change results across repetitions. This comparison measures the combined policy. It cannot attribute every recovery to one mechanism.

![Upstream success](docs/benchmarks/lab-successRate.svg)
![Attempts](docs/benchmarks/lab-averageAttempts.svg)
![P95](docs/benchmarks/lab-p95.svg)

## Resources and endurance

CPU is process CPU time divided by elapsed time. 100% is one logical CPU. RSS includes the Java heap and native memory. Linux thread counts include JVM workers and other platform threads. They do not count individual virtual threads. Both idle measurements were short two-second samples. A zero reading can reflect CPU counter resolution.

| State | CPU % | RSS MiB | Used heap MiB | Threads | FDs | TCP sockets |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Idle CLI | 0.5 | 89.6 | 7.4 | 37 | 14 | 2 |
| Idle dashboard | 0.0 | 96.4 | 7.9 | 36 | 16 | 2 |
| Eight workers | 747.3 | 151.4 | 15.3 | 60 | 32 | 18 |
| 128 workers | 613.8 | 212.8 | 27.8 | 96 | 272 | 258 |
| Streaming | 313.2 | 263.3 | 29.1 | 124 | 272 | 258 |
| Four subscribers | 4.5 | 259.3 | 52.2 | 125 | 276 | 262 |
| Scenario | 3.0 | 262.0 | 54.2 | 125 | 272 | 258 |
| Experiment | 41.4 | 279.7 | 60.2 | 149 | 299 | 273 |
| After completion | 0.0 | 278.8 | 63.2 | 126 | 272 | 258 |
| After cancellation | 2.0 | 279.0 | 65.2 | 127 | 272 | 258 |

These phases ran sequentially. The connection pool retained sockets from the high-concurrency workload. Counts returned to pre-experiment levels after completion and cancellation. RSS stayed elevated. This short observation cannot establish a leak or long-term stability.

![Resource CPU](docs/benchmarks/resources-cpu.svg)
![Resource memory](docs/benchmarks/resources-memory.svg)

The standard mixed workload finished **4,359 requests with zero failures in 30.02 seconds** including drain and sampling between phases. History reached its 4,096-entry bound. RSS rose from 133.7 MiB at the first sample to 161.9 MiB after settling. GC time rose from 0.009 to 0.318 seconds with no full collections. The Playground window drained in 7.41 seconds for five seconds of offered work. Scheduled P99 reached 2,369 ms and throughput fell to 135 req/s before the next 200 req/s phase recovered. The cause remains unresolved. The streaming phase deliberately offered eight 1 MiB responses/s.

![Endurance](docs/benchmarks/endurance.svg)
![Endurance CPU](docs/benchmarks/endurance-cpu.svg)
![Endurance memory](docs/benchmarks/endurance-memory.svg)

## Sustained check on the final JAR

With 64 workers, four seconds of warmup and three five-second JSON windows, the direct upstream handled a median 35,420 req/s. The proxy handled **21,707 req/s** at the median, ranging from 13,747 to 22,564. All 290,260 proxied requests succeeded. Median window P50 and P99 were 2.686 and 6.981 ms. The direct values were 1.571 and 5.653 ms. This short sustained check is specific to this machine.

## Reproduction and raw data

Run from the project root. The standard measurements were split into baseline, sweep and remaining suites. The first two historical runs used the unmodified starting JAR. The option can be switched off on the final build to compare the socket behavior. The bandwidth measurements in the standard set precede the bucket change. The adjusted run repeats bandwidth and corruption on the final build.

```sh
mvn clean verify
uv run python benchmarks/run.py --profile standard --suite baseline --nodelay false
uv run python benchmarks/run.py --profile standard --suite baseline --nodelay true
uv run python benchmarks/run.py --profile standard --suite baseline
uv run python benchmarks/run.py --profile standard --suite throughput --duration 1 --repetitions 2 --warmup 0.5
uv run python benchmarks/run.py --profile standard --suite latency --suite bandwidth --suite failures --suite corruption --suite telemetry --suite scenarios --suite playground --suite resources --suite endurance
uv run python benchmarks/run.py --profile standard --suite bandwidth --suite corruption
uv run python benchmarks/run.py --profile smoke
uv run python benchmarks/run.py --suite sustained --duration 5
```

Published JSON contains the raw records and environment for each run. The runner additionally generates CSV and Markdown locally.

[Original](docs/benchmarks/before.json) | [Option trial](docs/benchmarks/trial.json) | [Updated baseline](docs/benchmarks/after.json) | [Sweep](docs/benchmarks/sweep.json) | [Standard suites](docs/benchmarks/standard.json) | [Adjusted transfers](docs/benchmarks/adjusted.json) | [Smoke](docs/benchmarks/smoke.json) | [Sustained](docs/benchmarks/sustained.json)

The full profile and 30-minute endurance check were not run. To run the latter separately, use `uv run python benchmarks/run.py --suite endurance --duration 1800`. Toxiproxy, Envoy and NGINX were unavailable. See the [runner guide](benchmarks/README.md) for safeguards and controls.
