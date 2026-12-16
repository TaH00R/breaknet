# BreakNet verification

## Implementation

The starting working tree included a Java 21 streaming proxy, scenario scheduler, bounded metrics history, a single dashboard and local management server. The dashboard, management server and its tests were already present as untracked files. The starting suite passed 139 tests.

The updated JAR serves five dashboard workspaces, a custom SVG logo, configuration revisions, runtime corruption modes, scenario timelines and structured validation. The primary proxy retains its existing pipeline. Experiments create two dedicated instances of that pipeline and a fixed synthetic upstream, with separate metrics and deterministic per-attempt configuration. They release their servers, virtual workers and clients after each run.

## Files

Paths below use the package root `io/github/tah00r/breaknet` under `src/main/java` or `src/test/java`.

| Area | Files |
| --- | --- |
| Existing Java sources updated | cli/ProxyCommand.java, fault/FaultConfig.java, metrics/MetricsEngine.java, metrics/MetricsSnapshot.java, proxy/ReverseProxy.java, scenario/ScenarioLoader.java, scenario/ScenarioRunner.java, scenario/ScenarioStatus.java, management/ManagementServer.java |
| New Java sources in playground/ | CircuitBreaker.java, ClientStats.java, Experiment.java, ExperimentConfig.java, Playground.java, RetryPolicy.java, SyntheticService.java |
| Dashboard in src/main/resources/dashboard/ | Updated index.html, style.css and app.js. Added logo.svg |
| Tests | Extended management/ManagementServerTest.java. Added playground/PlaygroundTest.java and proxy/StreamingDeadlineTest.java |
| Documentation | README.md, docs/verification.md, docs/experiment-results.json, four PNG files in docs/screenshots/. Normalized punctuation in AGENTS.md |

## Acceptance checks

* OpenJDK 21 on Linux, Maven clean verification. **156 passed, 0 failed, 0 errors, 0 skipped**. All original tests retained. The 17 additional tests cover resilience, API validation, concurrency, rollback, isolation, socket cleanup and streaming deadlines.
* JavaScript syntax and Git whitespace checks passed. JAR listing verified dashboard/index.html, app.js, style.css and logo.svg.
* Chromium 158 drove the packaged application with the [README launch command](../README.md#build-and-run) and a local test upstream. Verified connection, live traffic, manual and debounced writes, presets, blackout and recovery, request inspection, query omission, path and outcome filters, pause and resume, scenario creation, invalid YAML protection, scenario locks and restoration, Playground configuration, run, cancel, repeat, JSON and CSV downloads. Restarted the server under an open tab and confirmed reconnection and draft preservation.
* Browser checks found no unexpected console errors or HTTP error responses in the normal run. The restart deliberately interrupted SSE. Checked all pages at 1,920 and 390 pixels wide for document overflow. Reviewed 1,440 × 900 full-page captures of [Overview](screenshots/Overview.png), [Traffic](screenshots/Traffic.png), [Scenarios](screenshots/Scenarios.png) and [Playground](screenshots/Playground.png). Tables scroll within their panels.

## Real HTTP experiments

[Raw results and configurations](experiment-results.json) from one run per profile with seed 42, two seconds of admission, 20 planned pairs, four slots, 2,048-byte payload, 400 ms attempt timeout and 1,500 ms overall deadline. B used two retries, threshold three and 400 ms cooldown. Retry Storm used five retries, 10 ms initial backoff and threshold 100. A used one attempt per operation. All eight runs finished and the main proxy request count was unchanged.

| Profile | Pairs completed | A OK | B OK | B attempts | B fallbacks | B rejected | A P95 ms | B P95 ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Unstable WiFi | 20 | 17 | 20 | 23 | 0 | 0 | 146 | 334 |
| Server Meltdown | 20 | 13 | 15 | 29 | 5 | 1 | 15 | 170 |
| Complete Blackout | 20 | 0 | 0 | 18 | 20 | 14 | 2 | 148 |
| Network Recovery | 20 | 10 | 6 | 21 | 14 | 9 | 2 | 146 |
| Retry Storm | 20 | 2 | 12 | 91 | 8 | 0 | 2 | 338 |
| Corrupted Responses | 20 | 14 | 19 | 27 | 1 | 0 | 2 | 76 |
| Slow Mobile Network | 9 | 0 | 0 | 21 | 9 | 2 | 401 | 1340 |
| Rate Limited API | 20 | 13 | 19 | 29 | 1 | 0 | 2 | 147 |

B gained three upstream successes on WiFi at the cost of three requests and higher tail latency. Recovery shows the opposite trade-off. B's open breaker rejected work after the simulated outage ended. Slow Mobile admitted nine pairs before the duration limit. Rejections are included among fallbacks when fallback is enabled.

## Performance and limits

A separate loopback smoke test used a Java HTTP/1.1 client, a local 204 endpoint, ten concurrent workers, dashboard disabled, 500 warm-up requests and 3,000 timed requests per fresh process. The order was Git revision bc4ad04, updated, updated, bc4ad04. Rates in that order were 3,306, 4,441, 4,133 and 5,343 requests/s, with zero errors across the four runs. The spread is too large to conclude a performance change. The comparison uses the committed proxy as the reference. Idle CPU, retained heap and long-duration load were not benchmarked.

Local Host and Origin checks, same-origin CSP, size limits, strict duplicate-field checks, bounded SSE admission and fixed synthetic destinations protect the management surface. The server has no user authentication. Keep it private. Exported experiment data describes synthetic operations only.

Browser verification covered Linux Chromium. Windows, macOS and other browsers were not exercised. Replay and chart histories are bounded samples. HTTP submissions and proxy completions can differ during cancellation. Timing and breaker admission vary under scheduling pressure. Proxy timeouts cannot undo work already accepted by the target. Scenario builder edits lose YAML comments and layout. See the [README](../README.md) for configuration, API and security details.

Suggested commit message

```text
feat: redesign BreakNet dashboard and add isolated HTTP chaos playground
```
