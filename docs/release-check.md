# release candidate verification

this note describes the changes made to the uploaded source archive, not a published release.

## checked locally

- all production java sources compiled with `javac --release 21` against the supplied executable jar's dependencies
- updated executable jar reported `BreakNet 1.0.0`
- dashboard javascript passed `node --check`
- all five benchmark infrastructure tests passed
- `git diff --check` passed
- the running jar served the html, css, javascript and logo assets
- real proxy requests returned 200, then 503 with blackout, then 200 after recovery
- scenario start and cancellation restored the baseline
- sse returned live metrics and version information
- an isolated five-operation playground experiment completed
- package creation and sha256 verification passed for all four release artifacts
- extracted linux launcher ran successfully from a path containing spaces

## still to verify

maven is not installed in the editing environment. the supplied repository previously reported 161 passing java tests, but the full maven suite was not rerun here. chromium refused local navigation with `ERR_BLOCKED_BY_ADMINISTRATOR`; the visual changes and browser interactions need a fresh browser check. the screenshots in `docs/screenshots/` show the earlier dashboard. windows and macos workflows are configured, not executed. no new five-minute endurance test or dependency security audit was performed.

before tagging, run `mvn clean verify`, `node --check src/main/resources/dashboard/app.js`, `python scripts/package.py` and review the dashboard in a local browser. wait for the ci matrix to pass. decide on a project license before publishing as open source.
