# <img src="src/main/resources/dashboard/logo.svg" width="32" alt=""> breaknet

bad networks. better software.

breaknet is a small http proxy for testing what happens when your network starts misbehaving. add latency, drop responses, slow down transfers, corrupt data, or take a service offline without changing your application.

it comes with a local dashboard and a playground for comparing a naive http client with a resilient one. everything runs in one executable jar.

## getting started

you need java 21 and maven to build from source.

```sh
mvn clean verify
java -jar target/breaknet.jar proxy --target http://127.0.0.1:8080 --dashboard
```

point your application at `http://127.0.0.1:9090` and open the [dashboard](http://127.0.0.1:9091). replace the target with whatever service you want to test.

if you don't have an upstream yet, run `python -m http.server 8080` in another terminal. the playground also works independently of your upstream.

## what it does

- simulate latency, jitter, http errors, response drops, bandwidth limits, corruption and blackouts
- change network conditions while requests are running
- inspect requests, faults, timings and live traffic metrics
- build repeatable network scenarios in yaml or the visual editor
- compare retries, backoff, deadlines and circuit breakers using real http requests

## scenarios

```yaml
name: bad-wifi
repeat: true
steps:
  - duration: 10s
    preset: IDEAL
  - duration: 15s
    preset: UNSTABLE_WIFI
  - duration: 5s
    preset: BLACKOUT
```

save it as `scenario.yaml` and add `--scenario scenario.yaml` to the proxy command. or just load it in the dashboard.

## performance

| measurement | result |
| :--- | ---: |
| sustained throughput | 21,707 req/s |
| added median latency | 0.778 ms |
| idle cli memory | 89.6 mib |
| bandwidth error | within 5% in the measured cases |

measured on an intel core i5-13420h running cachyos with java 21, using local loopback traffic. throughput is the median of three five-second measurement windows, not a long-duration guarantee. the [benchmark report](BENCHMARKS.md) has the raw results, methodology and limitations.

## a few things to know

breaknet works at the http layer, not the tcp packet layer. the dashboard replays completed http events rather than capturing packets. the management interface is local only and is not meant to be exposed to the internet.

## more

- [installation and release](docs/release.md)
- [cli, dashboard and api reference](docs/reference.md)
- [benchmark report](BENCHMARKS.md) and [runner](benchmarks/README.md)
- [example scenarios](scenarios/)
- [previous verification report](docs/verification.md)

built with java 21, picocli, jackson and vanilla javascript. no separate frontend runtime.
