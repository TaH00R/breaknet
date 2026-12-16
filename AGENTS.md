# BreakNet - Dashboard Redesign & Chaos Playground

## Project context

BreakNet is a lightweight, standalone network fault-injection and chaos engineering tool built using Java 21.

Repository: https://github.com/TaH00R/breaknet


The project already implements:

- Concurrent HTTP reverse proxy using Java virtual threads.
- Semaphore-based admission control.
- Immutable, thread-safe fault configuration.
- Seeded probabilistic fault injection.
- Latency and jitter.
- HTTP failure injection.
- Network blackout simulation.
- Response drops.
- Token bucket upload and download throttling.
- Streaming response corruption.
- Network presets.
- Concurrent telemetry collection.
- Rolling request rates and throughput measurements.
- P50, P95 and P99 latency percentiles.
- Bounded request event history.
- YAML-based automated network scenarios.
- Runtime management REST API.
- Server-Sent Events telemetry.
- Embedded HTML, CSS and vanilla JavaScript dashboard.

The dashboard is functional and has been manually verified with hundreds of real proxied requests.

The expected automated test count is 139. Verify the actual repository state before making changes.

## Primary objective

Transform BreakNet from a functional network simulation tool into a polished, distinctive, interactive chaos engineering product.

Complete both:

1. Dashboard redesign and frontend improvements.
2. Phase 12: Interactive Chaos Playground.

Do not merely produce a plan, recommendations or mockups. Implement the actual features, execute tests and verify the resulting application.

## Non-negotiable engineering constraints

- Java 21 and Maven.
- Preserve the existing networking and fault-injection architecture.
- Retain compatibility with Windows, Linux and macOS.
- HTML, CSS and vanilla JavaScript for the frontend.
- Canvas or SVG for custom visualizations.
- No React, Vue, Angular, Electron or Spring Boot.
- No required Node.js runtime.
- No external CDN dependencies.
- No external font downloads.
- No database.
- No separate frontend server.
- Everything must remain packaged inside one executable JAR.
- Preserve existing CLI options and API compatibility wherever possible.
- Maintain low CPU and memory overhead.
- Do not add unnecessary abstractions or dependencies.
- Do not put comments inside source code. Use descriptive naming and external documentation instead.
- Do not commit or push changes until explicitly authorized.

## Part 1 - Repository audit

Before implementation:

- Inspect the entire repository structure.
- Understand existing fault configuration, proxy pipeline, metrics engine, scenario runner and management server.
- Inspect existing frontend assets.
- Execute `mvn clean verify`.
- Execute JavaScript syntax validation.
- Identify existing bugs, race conditions and incomplete functionality.
- Establish the current test baseline.
- Preserve all functioning features.

Do not rebuild working components unnecessarily.

## Part 2 - Dashboard redesign

### Visual identity

Create a distinctive developer-tool interface inspired by professional network monitoring tools, terminal interfaces, Wireshark, Grafana and modern system diagnostics applications.

Avoid generic AI-generated SaaS aesthetics.

Specifically avoid:

- Excessive rounded cards.
- Decorative gradients.
- Glassmorphism.
- Unnecessary shadows.
- Oversized typography.
- Excessive whitespace.
- Decorative icons without purpose.
- Generic marketing language.
- Unnecessary explanatory text.
- Excessive animations.

Use:

- Near-black and graphite surfaces.
- Thin, restrained borders.
- Monospace numerical typography.
- Compact, information-dense layouts.
- Red as the primary BreakNet accent.
- Muted green, amber, purple and blue for meaningful network states.
- Clear visual hierarchy.
- Consistent spacing.
- Subtle, purposeful transitions.
- Professional engineering-oriented visualizations.

Make the interface feel like a serious network experimentation workspace rather than an administration template.

### Application layout

Introduce a persistent compact navigation system with the following sections:

- Overview
- Traffic
- Scenarios
- Playground
- Settings

Navigation must not cause full-page reloads.

Optimize primarily for 1920×1080 and 1440×900 desktop displays, while remaining usable at smaller resolutions.

Avoid forcing users to scroll through excessively tall pages to access frequently used controls.

### Overview page

Include:

- Connection state.
- Proxy and upstream information.
- Current network preset.
- Session uptime.
- Total and completed requests.
- Current request rate.
- Active requests.
- HTTP error rate.
- Injected fault rate.
- P50, P95 and P99 latency.
- Upload and download throughput.
- Interactive network topology.
- Compact latency and throughput charts.
- Recent request activity.
- Integrated fault controls.

Clearly distinguish faulted requests from HTTP failures and upstream errors.

Do not represent successful HTTP responses containing injected latency as failed requests.

### Network topology visualization

Completely improve the existing Client → BreakNet → Upstream visualization.

Replace the basic letter-based boxes with meaningful custom SVG or Canvas node graphics.

Represent:

- Client application.
- BreakNet fault engine.
- Upstream server.
- Outgoing request direction.
- Returning response direction.

Add visually distinguishable behavior for:

- Normal requests.
- Delayed requests.
- HTTP failures.
- Dropped responses.
- Corrupted responses.
- Bandwidth-limited transfers.
- Complete blackout.

Use actual request events from the backend.

Make the visualization more expressive without creating excessive CPU usage.

Requirements:

- Cap the number of animated objects.
- Avoid creating unbounded animation queues.
- Handle bursts of traffic gracefully.
- Stop unnecessary rendering when the page is hidden.
- Support reduced-motion preferences.
- Correctly scale for high-DPI displays.
- Clearly label the visualization as HTTP event replay, not actual TCP packet capture.
- Never fabricate request events or silently imply precise network timing when the available telemetry does not support it.

### Fault control panel

Improve all existing fault controls.

Support:

- Global fault enable/disable.
- Latency.
- Jitter.
- HTTP failure probability.
- HTTP failure status.
- Response drop probability.
- Corruption probability.
- Corruption mode, if safely integrated into runtime configuration.
- Upload bandwidth.
- Download bandwidth.
- Blackout.

Provide both sliders and exact numerical input where useful.

Implement an optional live-apply mode with debouncing, while retaining a deliberate manual Apply mode.

Prevent stale SSE snapshots from overwriting unsaved edits or recently applied settings.

Serialize or coordinate overlapping configuration writes.

Show clear pending, applied, rejected and disconnected states.

Preserve server-side validation.

Prevent manual fault configuration changes during an active scenario unless the scenario is explicitly stopped.

### Charts

Improve the existing Canvas charts.

Include:

- P50, P95 and P99 latency.
- Request throughput.
- Upload and download throughput.
- HTTP error rate.
- Injected fault rate.
- Configurable chart time ranges.
- Hover tooltips.
- Timestamps.
- Clear legends.
- Meaningful axis labels.
- Responsive resizing.

Use actual backend measurements.

Explicitly distinguish lifetime statistics, rolling-window statistics and recent-request latency samples.

Do not interpolate fake measurements during connection interruptions.

Keep all client-side history bounded.

## Part 3 - Traffic inspector

Create a dedicated Traffic page.

Provide an interactive request table containing:

- Request ID.
- Timestamp.
- HTTP method.
- Request path.
- HTTP status.
- Request outcome.
- Total duration.
- Injected delay.
- Uploaded bytes.
- Downloaded bytes.
- Applied faults.

Support:

- Search by path.
- Method filtering.
- HTTP status filtering.
- Fault-type filtering.
- Outcome filtering.
- Sorting.
- Pause and resume the visual event feed.
- Clear distinction between clearing the frontend view and resetting backend counters.

Implement a structured request inspector side panel instead of displaying only raw JSON.

The inspector should include:

- Request summary.
- HTTP outcome.
- Applied faults.
- Timing breakdown limited to measurements actually available.
- Transfer statistics.
- Raw event JSON as an optional advanced view.

Do not invent timing phases that the backend does not currently measure.

Do not collect or expose sensitive request bodies, response bodies, authentication headers or query strings.

## Part 4 - Scenario workspace

Redesign the existing scenario functionality into a dedicated workspace.

Include:

- YAML editor.
- Local YAML file import.
- YAML export.
- Built-in example scenarios.
- Validation errors.
- Start and stop controls.
- Current execution state.
- Repeat indicator.
- Current step.
- Remaining duration.
- Completed cycles.
- Visual timeline of scenario steps.

Add a structured scenario builder that allows users to:

- Add steps.
- Delete steps.
- Reorder steps.
- Rename steps.
- Set step duration.
- Select network presets.
- Override individual fault parameters.
- Enable or disable repetition.

Support synchronization between the visual builder and YAML representation without silently discarding unsupported fields or invalid edits.

Extend the backend scenario status model where necessary to expose accurate timing information.

Ensure scenario cancellation restores the original baseline configuration.

Keep scenario configuration changes atomic and thread-safe.

## Part 5 - Chaos Playground

This is the main new product feature.

Build an integrated, self-contained experimental environment that demonstrates how applications behave under unreliable network conditions.

The playground must use actual HTTP requests through BreakNet.

Do not implement it as a fake frontend animation or randomly generated demonstration.

### Playground architecture

Implement a dedicated synthetic upstream service using Java's existing HttpServer infrastructure.

The synthetic service should provide endpoints for:

- A basic successful JSON response.
- A configurable response delay.
- A configurable response payload size.
- A deterministic validation payload.
- An optional simulated service failure.

Use an isolated playground proxy instance or an equivalent isolation mechanism.

Playground experiments must not unexpectedly modify the user's primary proxy target, current scenario, metrics or fault configuration.

Both comparison clients must operate against equivalent isolated fault configurations.

Do not permit arbitrary external upstream URLs through the playground.

### Client A - Naive client

Implement a simple HTTP client with:

- One request attempt.
- No retry policy.
- No exponential backoff.
- No circuit breaker.
- No fallback behavior.
- Appropriate safety timeouts.
- No special recovery logic.

### Client B - Resilient client

Implement a configurable resilient HTTP client supporting:

- Bounded retries.
- Exponential backoff.
- Randomized jitter.
- Per-attempt timeout.
- Overall request deadline.
- Retry classification.
- Circuit breaker.
- Half-open recovery.
- Optional fallback response.
- Response validation.
- Maximum concurrent operations.

Implement resilience mechanisms cleanly and independently so they can be tested in isolation.

Avoid retries for non-idempotent operations unless explicitly supported by a safe idempotency mechanism. Use safe synthetic GET operations for the default experiment.

Never allow unlimited retries.

Do not count fallback responses as successful upstream operations.

### Circuit breaker

Implement a thread-safe circuit breaker with:

- CLOSED state.
- OPEN state.
- HALF_OPEN state.
- Configurable failure threshold.
- Configurable cooldown.
- Limited half-open probes.
- Proper recovery behavior.
- Accurate state transition telemetry.

Display circuit breaker state changes during experiments.

### Experiment runner

Allow users to configure:

- Experiment duration.
- Request count or request generation rate.
- Concurrency.
- Payload size.
- Fault profile.
- Random seed.
- Retry count.
- Initial backoff.
- Maximum backoff.
- Attempt timeout.
- Total deadline.
- Circuit breaker threshold.
- Circuit breaker cooldown.

Support:

- Start experiment.
- Cancel experiment.
- Reset results.
- Repeat experiment.
- Export results as JSON and CSV.

Ensure cancellation stops new requests, cancels pending retry delays and cleans up all associated resources.

Use bounded executors or virtual threads with explicit concurrency limits.

### Fair comparison

Make the comparison between naive and resilient clients scientifically meaningful.

Both clients should receive:

- The same logical workload.
- Equivalent fault settings.
- Equivalent synthetic upstream behavior.
- The same configured experiment duration and concurrency limits.
- Deterministic fault sequences where practical.

Using the same random seed alone is insufficient when retry attempts alter the request sequence or concurrent scheduling changes ordering.

Implement deterministic fault assignment for logical operations and attempts where feasible, or explicitly document and display the limitations of the comparison.

Distinguish logical operations from physical HTTP attempts.

Ensure that retries do not make one client appear to process more successful logical operations than were actually submitted.

### Playground visualization

Create a dedicated side-by-side comparison workspace.

Show for both clients:

- Logical operations.
- Successful upstream operations.
- Failed operations.
- Fallback responses.
- Retry attempts.
- Physical HTTP requests.
- Success rate.
- P50, P95 and P99 completion latency.
- Average attempts per operation.
- Throughput.
- Deadline violations.
- Corrupted response detection.
- Circuit breaker rejections.

Visualize:

- Success rate over time.
- Completion latency distributions.
- Retry amplification.
- Failure recovery.
- Circuit breaker transitions.
- Running logical operations.
- Actual HTTP request events.

Use measured experiment results only.

The interface should demonstrate that resilience has trade-offs. Retries can improve success rates but also increase latency, traffic and upstream load.

Do not guarantee that the resilient client always performs better.

### Built-in experiments

Provide several configurable experiment presets:

1. Unstable WiFi - intermittent delays and random failures.
2. Server Meltdown - progressively increasing failures.
3. Complete Blackout - circuit breaker activation.
4. Network Recovery - recovery after an outage.
5. Retry Storm - request amplification under excessive retry pressure.
6. Corrupted Responses - response validation and retry behavior.
7. Slow Mobile Network - deadlines and bandwidth constraints.
8. Rate Limited API - retry classification and backoff.

Every experiment must execute against the actual synthetic upstream and proxy.

## Part 6 - Backend improvements

Extend the management API where necessary.

Potential endpoints include:

- `/api/playground/config`
- `/api/playground/start`
- `/api/playground/stop`
- `/api/playground/status`
- `/api/playground/results`
- `/api/playground/export`
- `/api/playground/stream`

Choose consistent HTTP methods and response codes.

Preserve existing endpoints.

Add structured models for experiment configuration, state, client statistics and results.

Reuse Jackson for JSON serialization.

Address existing technical debt where relevant:

- Full streaming-body deadlines.
- Cancellation of blocked or delayed transfers.
- Runtime corruption mode configuration.
- More precise interrupted-transfer classification.
- Bounded SSE connection handling.
- Scenario progress accuracy.
- Snapshot consistency.
- Frontend configuration synchronization.
- Resource cleanup.

Do not attempt unrelated architectural rewrites.

## Part 7 - Security and reliability

The management server must remain local-only.

Preserve and improve:

- Loopback binding.
- Host validation.
- Origin validation.
- Content Security Policy.
- Content-type validation.
- Request size limits.
- Connection limits.
- Safe JSON and YAML parsing.

Prevent:

- Arbitrary remote upstream access through the playground.
- Arbitrary filesystem access.
- Unbounded experiment duration.
- Unbounded request generation.
- Unbounded retry policies.
- Unbounded memory consumption.
- Duplicate experiment execution.
- Cross-experiment state leakage.
- Executor and thread leaks.
- Unrestricted control endpoints.
- Injection through request event rendering.

Use safe DOM APIs instead of inserting untrusted HTML.

The local management server is not a publicly deployable authenticated service. Do not weaken its existing security model.

## Part 8 - Testing

All existing tests must continue passing.

Add meaningful tests for:

- Retry policy calculations.
- Retry classification.
- Exponential backoff.
- Jitter bounds.
- Attempt timeout.
- Overall deadlines.
- Circuit breaker transitions.
- Concurrent circuit breaker access.
- Half-open probe limits.
- Response validation.
- Logical operation accounting.
- Physical request accounting.
- Fallback accounting.
- Experiment cancellation.
- Experiment isolation.
- Resource cleanup.
- Synthetic upstream endpoints.
- Playground management endpoints.
- Invalid experiment configurations.
- Result serialization.
- Scenario timeline metadata.
- Runtime fault configuration.
- Concurrent management operations.

Add integration tests demonstrating real HTTP communication through BreakNet.

Prefer deterministic tests using controlled clocks and synchronization primitives over unnecessarily long sleeps.

Do not weaken assertions or delete existing tests merely to obtain a successful build.

## Part 9 - Browser verification

Launch the actual packaged application and test the dashboard in a browser.

Where browser automation is available, verify:

- Dashboard startup.
- SSE connection and reconnection.
- Navigation.
- Live telemetry.
- Fault controls.
- Preset switching.
- Blackout and recovery.
- Scenario creation and execution.
- Traffic filters.
- Request inspection.
- Playground configuration.
- Experiment execution.
- Experiment cancellation.
- Result export.
- Responsive layouts.
- Browser console errors.
- Network request errors.

Capture screenshots of the Overview, Traffic, Scenarios and Playground pages if browser tooling permits.

Inspect screenshots for clipping, overflow, excessive whitespace, illegible text and broken visualizations.

If browser tooling is unavailable, explicitly report that limitation rather than claiming browser verification.

## Part 10 - Performance requirements

Maintain BreakNet's lightweight philosophy.

Ensure:

- Bounded telemetry history.
- Bounded chart samples.
- Bounded event queues.
- Bounded experiment history.
- Efficient DOM updates.
- No unnecessary full-table rendering on every animation frame.
- No unbounded scheduled tasks.
- No significant idle CPU consumption.
- Proper shutdown of all resources.
- Reasonable behavior during thousands of requests.

Measure performance before and after changes where feasible.

Do not fabricate benchmark numbers.

## Part 11 - Documentation

Update the README and relevant documentation with:

- Updated architecture.
- Dashboard launch instructions.
- Feature descriptions.
- Playground usage.
- Scenario usage.
- Management API reference.
- Resilience mechanisms.
- Experiment configuration.
- Security model.
- Known limitations.
- Build and test instructions.

Explain the difference between:

- HTTP fault simulation and TCP-level network emulation.
- Fault rate and HTTP error rate.
- Logical operations and physical request attempts.
- Successful upstream responses and fallback responses.
- Real telemetry and animated event replay.

## Final acceptance criteria

Run:

```bash
mvn clean verify
node --check src/main/resources/dashboard/app.js
git diff --check
```

Validate all additional JavaScript modules individually if the frontend has been modularized.

Verify that the final JAR contains all frontend assets.

The existing launch command must remain functional:

```bash
breaknet proxy \
    --target http://127.0.0.1:8080 \
    --dashboard \
    --seed 42 \
    --metrics-interval 2
```

The dashboard must remain accessible at:

```text
http://127.0.0.1:9091
```

The final application must remain distributable as a single executable JAR.

## Final report

After completing implementation, provide:

1. Summary of implemented features.
2. Before-and-after architecture.
3. Files created and modified.
4. Automated test results.
5. Browser verification results.
6. Actual playground experiment results.
7. Performance observations.
8. Security improvements.
9. Known limitations and remaining technical debt.
10. Exact commands to build and run the application.
11. Suggested Git commit message.

Do not commit or push automatically.

Work autonomously through implementation, verification, debugging and refinement.

Prioritize correctness, meaningful functionality and distinctive visual quality over feature count.

The final product should feel like a professional, lightweight network chaos engineering laboratory built for developers.