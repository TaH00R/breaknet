"use strict";

const $ = (id) => document.getElementById(id);
let noticeTimer;

function make(tag, text, className) {
    const element = document.createElement(tag);

    if (text !== undefined) {
        element.textContent = String(text);
    }

    if (className) {
        element.className = className;
    }

    return element;
}

function notify(message, error = false) {
    const element = $("notice");

    element.textContent = message;
    element.className = error ? "error" : "";
    element.hidden = false;

    clearTimeout(noticeTimer);

    noticeTimer = setTimeout(() => {
        element.hidden = true;
    }, 6000);
}

async function api(path, method = "GET", body = undefined, type = "application/json") {
    const requestSession = session;
    const options = {
        method,
        cache: "no-store",
        signal: AbortSignal.timeout(5000),
    };

    if (method !== "GET") {
        options.headers = { "Content-Type": type };
        options.body = type === "application/json" ? JSON.stringify(body ?? {}) : body;
    }

    const response = await fetch(path, options);
    const data = await response.json();

    if (!response.ok) {
        throw new Error(data.error || `HTTP ${response.status}`);
    }

    if (requestSession === session && response.headers.has("X-Revision")) {
        revision = Math.max(revision, +response.headers.get("X-Revision"));
    }
    return data;
}

function formatRate(value) {
    if (value >= 1048576) {
        return `${(value / 1048576).toFixed(2)} MiB/s`;
    }

    if (value >= 1024) {
        return `${(value / 1024).toFixed(2)} KiB/s`;
    }

    return `${value.toFixed(1)} B/s`;
}

function duration(seconds) {
    return [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, Math.floor(seconds) % 60]
        .map((value) => String(value).padStart(2, "0"))
        .join(":");
}
const pages = ["Overview", "Traffic", "Scenarios", "Playground", "Settings"];
const palette = ["#71d9af", "#78adff", "#eeb868", "#bc97ff", "#ff656e", "#f18bc2", "#ff393f"];
const labels = ["Normal", "Limited", "Delayed", "Corrupt", "HTTP error", "Dropped", "Blackout"];
const modes = ["", "BIT_FLIP", "TRUNCATE", "INVALID_JSON", "EMPTY", "RANDOM"];
const fields = {
    latencyMs: ["Latency · ms", 0, 60000, 2000],
    jitterMs: ["Jitter · ms", 0, 60000, 1000],
    failureRate: ["HTTP failure · %", 0, 100, 100],
    failureStatus: ["Failure status", 400, 599],
    disconnectRate: ["Response drop · %", 0, 100, 100],
    corruptionRate: ["Corruption · %", 0, 100, 100],
    uploadBytesPerSecond: ["Upload · B/s", 0, Number.MAX_SAFE_INTEGER, 1048576],
    downloadBytesPerSecond: ["Download · B/s", 0, Number.MAX_SAFE_INTEGER, 4194304],
};
let page,
    presets = {},
    config,
    scenario,
    online = false,
    dirty = false,
    writing = false;
let rejected = false,
    revision = 0,
    edits = 0,
    debounce,
    session,
    queued = false;
const samples = [];
const clock = (time) => new Date(time).toLocaleTimeString("en-GB");
const fixed = (x) => Number(x.toFixed(2)).toString();
const option = (value, label = value) => new Option(label, value);
const onError = (e) => notify(e.message, true);
const input = (type, value) => Object.assign(make("input"), { type, value });
function select(list, value) {
    const s = make("select");
    s.append(...list.map((v) => option(v, v || "Default")));
    s.value = value ?? "";
    return s;
}
function labeled(name, control) {
    const label = make("label", name);
    label.append(control);
    return label;
}
function details(data) {
    const dl = make("dl");
    for (const [k, v] of Object.entries(data)) dl.append(make("dt", k), make("dd", v));
    return dl;
}
function download(name, data, type) {
    const a = make("a");
    a.href = URL.createObjectURL(new Blob([data], { type }));
    a.download = name;
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}
function navigate() {
    page = pages.find((p) => location.hash === "#" + p) || pages[0];
    for (const p of pages) $(p).hidden = page !== p;
    for (const a of $("nav").children) {
        const active = a.hash === "#" + page;
        a.classList.toggle("active", active);
        if (active) a.setAttribute("aria-current", "page");
        else a.removeAttribute("aria-current");
    }
    $("inspect").hidden = true;
    $("tip").hidden = true;
    window.scrollTo(0, 0);
    refresh();
    if (page === "Playground") poll();
}
for (const p of pages) $("nav").append(Object.assign(make("a", p.toLowerCase()), { href: "#" + p }));
window.onhashchange = navigate;
const reduced = matchMedia("(prefers-reduced-motion: reduce)");
const displayDefaults = { motion: "false", compact: "false", "chart-range": "60" };
const motionNote = $("motion-note").textContent;
for (const item of $("range").options) $("chart-range").append(item.cloneNode(true));

function updateMotion() {
    if (reduced.matches || $("motion").checked) $("pulses").replaceChildren();
    $("motion-note").textContent = reduced.matches
        ? "Your system already reduces motion."
        : motionNote;
}

function applyDisplay(key, value) {
    if (key === "chart-range") {
        const valid = Array.from($("range").options).some((item) => item.value === value);
        $("range").value = $("chart-range").value = valid ? value : displayDefaults[key];
        if (page === "Overview") overview();
    } else {
        $(key).checked = value === "true";
        if (key === "compact") document.body.classList.toggle("compact", $("compact").checked);
        else updateMotion();
    }
}

function storageUnavailable() {
    $("preference-status").textContent = "Browser storage unavailable. Changes last until reload.";
    $("preference-status").className = "amber";
}

function saveDisplay(key, value) {
    applyDisplay(key, value);
    try {
        localStorage.setItem(key, value);
    } catch {
        storageUnavailable();
    }
}

for (const [key, initial] of Object.entries(displayDefaults)) {
    let value = initial;
    try {
        value = localStorage.getItem(key) ?? initial;
    } catch {
        storageUnavailable();
    }
    applyDisplay(key, value);
    $(key).onchange = () => saveDisplay(key, key === "chart-range" ? $(key).value : String($(key).checked));
}
$("reset-display").onclick = () => {
    for (const [key, value] of Object.entries(displayDefaults)) saveDisplay(key, value);
};
reduced.addEventListener("change", updateMotion);
window.addEventListener("storage", ({ key, newValue }) => {
    if (key === null) {
        for (const [name, value] of Object.entries(displayDefaults)) applyDisplay(name, value);
    } else if (Object.hasOwn(displayDefaults, key)) {
        applyDisplay(key, newValue ?? displayDefaults[key]);
    }
});

function controlState(message) {
    const locked = scenario?.state === "RUNNING";
    $("controls").disabled = !online || locked || !config;
    $("locked").hidden = !locked;
    $("apply").disabled = writing || !dirty;
    $("undo").disabled = writing || !dirty;
    $("start").disabled = locked || !online || writing;
    $("pending").textContent = !online
        ? "Disconnected"
        : locked
          ? "Scenario"
          : writing
            ? "Applying…"
            : message || (rejected ? "Rejected" : dirty ? "Pending" : "Applied");
    $("pending").className = !online || rejected ? "red" : dirty || writing || locked ? "amber" : "green";
}
function presetFor(c) {
    return Object.keys(presets).find((p) => Object.keys(c).every((k) => c[k] === presets[p][k])) || "";
}
function fill(c) {
    $("preset").value = presetFor(c);
    for (const k of ["enabled", "blackout"]) $(k).checked = c[k];
    for (const k of Object.keys(fields)) {
        $(k).value = k.endsWith("Rate") ? +(c[k] * 100).toPrecision(15) : c[k];
        if ($(k + "Range")) $(k + "Range").value = $(k).value;
    }
    $("mode").value = c.corruptionMode || "";
}
function pending() {
    edits++;
    rejected = false;
    dirty = true;
    controlState();
    clearTimeout(debounce);
    if ($("live").checked) debounce = setTimeout(apply, 400);
}
async function apply() {
    if (!dirty || $("controls").disabled) return;
    if (writing) {
        queued = true;
        return;
    }
    const draft = {
        enabled: $("enabled").checked,
        blackout: $("blackout").checked,
        corruptionMode: $("mode").value || null,
    };
    for (const k of Object.keys(fields)) {
        if (!$(k).reportValidity()) return;
        draft[k] = +$(k).value / (k.endsWith("Rate") ? 100 : 1);
    }
    const id = edits;
    const requestSession = session;
    writing = true;
    rejected = false;
    controlState();
    let error;
    try {
        const next = await api("/api/config", "PUT", draft);
        if (requestSession !== session) return;
        config = next;
        if (edits === id) {
            dirty = false;
            fill(config);
        }
    } catch (e) {
        rejected = id === edits;
        error = rejected ? "Rejected" : null;
        onError(e);
    } finally {
        writing = false;
        controlState(error);
        if (queued) {
            queued = false;
            apply();
        }
    }
}
function setupControls() {
    $("preset").append(option("", "Custom"), ...Object.keys(presets).map((p) => option(p)));
    $("preset").onchange = () => {
        if (presets[$("preset").value]) {
            fill(presets[$("preset").value]);
            pending();
        }
    };
    for (const [key, [name, min, max, range]] of Object.entries(fields)) {
        const n = Object.assign(input("number", min), {
            min,
            max,
            id: key,
            required: true,
            step: key.endsWith("Rate") ? "any" : 1,
        });
        $("fields").append(labeled(name, n));
        if (range) {
            const r = Object.assign(input("range", 0), {
                min,
                max: range,
                id: key + "Range",
                ariaLabel: name,
            });
            r.oninput = () => {
                n.value = r.value;
            };
            n.oninput = () => {
                r.value = n.value;
            };
            $("fields").append(r);
        }
        if (key === "corruptionRate") {
            const mode = select(modes);
            mode.id = "mode";
            mode.ariaLabel = "Corruption mode";
            $("fields").append(mode);
        }
    }
    $("controls").oninput = (e) => {
        if (e.target.id === "preset") return;
        if (e.target.id === "live") {
            clearTimeout(debounce);
            if (dirty && $("live").checked) pending();
            return;
        }
        $("preset").value = "";
        pending();
    };
    $("apply").onclick = apply;
    $("undo").onclick = () => {
        edits++;
        dirty = false;
        rejected = false;
        fill(config);
        controlState();
    };
}
function eventKind(e) {
    const f = e.faults;
    return f.includes("BLACKOUT")
        ? 6
        : f.includes("RESPONSE_DROP")
          ? 5
          : e.status >= 400 || e.outcome !== "FORWARDED"
            ? 4
            : f.includes("CORRUPTION")
              ? 3
              : f.includes("LATENCY")
                ? 2
                : f.length
                  ? 1
                  : 0;
}
function colored(text, i) {
    const span = make("span", text);
    span.style.color = palette[i];
    return span;
}
labels.forEach((s, i) => $("states").append(colored("● " + s, i)));
function replay(batch) {
    if (page !== "Overview" || document.hidden || !batch.length) return;
    $("activity").textContent = labels[eventKind(batch[0])] + " #" + batch[0].id;
    if (reduced.matches || $("motion").checked) return;
    for (const [i, e] of batch.slice(0, 12).entries()) {
        if ($("pulses").childElementCount >= 24) break;
        const kind = eventKind(e);
        const circle = document.createElementNS("http://www.w3.org/2000/svg", "circle");
        circle.setAttribute("r", kind === 6 ? 7 : 4);
        circle.setAttribute("fill", palette[kind]);
        circle.setAttribute("opacity", "0");
        $("pulses").append(circle);
        const path = [
            [122, 40],
            [405, 40],
        ];
        if (e.injectedDelayMs) path.push([405, 40]);
        if (["FORWARDED", "DROPPED", "UPSTREAM_ERROR", "TIMEOUT", "PROXY_ERROR"].includes(e.outcome))
            path.push([475, 40], [758, 40], [758, 66], [475, 66]);
        if (kind !== 5 && e.status > 0) path.push([405, 66], [122, 66]);
        const animation = circle.animate(
            path.map(([x, y]) => ({ transform: "translate(" + x + "px," + y + "px)", opacity: 1 })),
            { duration: kind === 1 || kind === 2 ? 1600 : 850, delay: i * 60 },
        );
        animation.onfinish = () => circle.remove();
    }
}
const chartDefs = [
    ["Latency · ms", ["P50", "P95", "P99"], [0, 1, 2]],
    ["Rolling · B/s", ["Upload", "Download"], [3, 1]],
    ["Rolling · req/s", ["Completed"], [0]],
    ["Lifetime · %", ["HTTP errors", "Faulted"], [4, 2]],
];
function figure(title, names, colors) {
    const fig = make("figure"),
        caption = make("figcaption", title),
        legend = make("div");
    names.forEach((n, i) => legend.append(colored("● " + n, colors[i])));
    caption.append(legend);
    const c = make("canvas");
    c.setAttribute("aria-label", title);
    c.onmouseleave = () => ($("tip").hidden = true);
    fig.append(caption, c);
    return fig;
}
chartDefs.forEach((def) => $("charts").append(figure(...def)));
function chart(canvas, points, colors, start, end, names, relative = false) {
    const w = canvas.clientWidth,
        h = canvas.clientHeight,
        d = Math.min(window.devicePixelRatio || 1, 2);
    if (w < 80 || h < 40) return;
    canvas.width = w * d;
    canvas.height = h * d;
    const ctx = canvas.getContext("2d");
    ctx.scale(d, d);
    ctx.font = "10px monospace";
    const max = (relative && names[0] === "Success %") || names.includes("HTTP errors") ? 100 : Math.max(1, ...points.flatMap((p) => p.v));
    const x = (t) => 48 + ((w - 55) * (t - start)) / Math.max(1, end - start);
    const y = (n) => h - 19 - ((h - 30) * n) / max;
    const time = (t) => (relative ? fixed(t / 1000) + "s" : clock(t));
    ctx.fillStyle = "#9ba9bb";
    for (const n of [0, max / 2, max]) {
        ctx.fillText(n >= 10000 ? n.toExponential(1) : fixed(n), 1, y(n) + 3);
        ctx.fillStyle = "#2a3039";
        ctx.fillRect(48, y(n), w - 55, 1);
        ctx.fillStyle = "#9ba9bb";
    }
    ctx.fillText(time(start), 48, h - 3);
    ctx.textAlign = "right";
    ctx.fillText(time(end), w - 7, h - 3);
    ctx.textAlign = "left";
    colors.forEach((color, i) => {
        ctx.beginPath();
        ctx.lineWidth = 1.6;
        ctx.strokeStyle = palette[color];
        points.forEach((p, j) => {
            const px = x(p.t),
                py = y(p.v[i]);
            if (!j || p.gap || p.t - points[j - 1].t > 1900) ctx.moveTo(px - 1, py);
            ctx.lineTo(px, py);
        });
        ctx.stroke();
    });
    canvas.onmousemove = (e) => {
        const p = points.reduce(
            (a, b) => (!a || Math.abs(x(b.t) - e.offsetX) < Math.abs(x(a.t) - e.offsetX) ? b : a),
            null,
        );
        const tip = $("tip");
        tip.hidden = !p || Math.abs(x(p.t) - e.offsetX) > 20;
        if (tip.hidden) return;
        tip.textContent = [time(p.t), ...p.v.map((v, i) => names[i] + "  " + fixed(v))].join("\n");
        tip.style.left = Math.max(0, Math.min(innerWidth - tip.offsetWidth - 6, e.clientX + 12)) + "px";
        tip.style.top = Math.min(innerHeight - tip.offsetHeight, e.clientY + 12) + "px";
    };
}
function overview() {
    if (!samples.length) return;
    const { m, t, v } = samples.at(-1);
    const start = t - 1000 * $("range").value;
    $("samples").textContent = "Latency · last " + m.latencySamples + "  /  rolling · 10s";
    const stats = [
        ["Requests", m.totalRequests, m.completedRequests + " completed"],
        ["Rolling req/s", fixed(m.requestsPerSecond), m.activeRequests + " active"],
        [
            "P95 · ms",
            fixed(m.p95LatencyMs),
            "P50 " + fixed(m.p50LatencyMs) + " · P99 " + fixed(m.p99LatencyMs),
        ],
        ["Transfer ↓", formatRate(m.downloadBytesPerSecond), "↑ " + formatRate(m.uploadBytesPerSecond)],
        ["HTTP errors", fixed(v[3][0]) + "%", m.httpErrors + " · lifetime", "red"],
        ["Faulted", fixed(v[3][1]) + "%", m.faultedRequests + " · lifetime", "amber"],
    ];
    $("metrics").replaceChildren(
        ...stats.map(([label, value, sub, css]) => {
            const el = make("div");
            el.append(make("span", label), make("strong", value, css), make("small", sub));
            return el;
        }),
    );
    chartDefs.forEach(([, names, colors], i) =>
        chart(
            $("charts").children[i].lastChild,
            samples.filter((s) => s.t >= start).map((s) => ({ t: s.t, v: s.v[i], gap: s.gap })),
            colors,
            start,
            t,
            names,
        ),
    );
}
$("range").onchange = () => saveDisplay("chart-range", $("range").value);
let pausedEvents = [],
    traffic = [],
    paused = false,
    latest = [],
    seen = new Set(),
    sortKey,
    direction = 1;
const filters = ["method", "status", "outcome", "faults"];
const columns = {
    id: "ID",
    timestamp: "Time",
    method: "Method",
    path: "Path",
    status: "HTTP",
    outcome: "Outcome",
    durationNanos: "Total ms",
    injectedDelayMs: "Delay ms",
    uploadedBytes: "Up B",
    downloadedBytes: "Down B",
    faults: "Faults",
};
for (const key of filters) {
    const s = select([]);
    s.id = key;
    s.append(option("", "All " + key));
    s.ariaLabel = key;
    $("filters").append(s);
}
$("filters").oninput = showTraffic;
$("pause").onclick = () => {
    paused = !paused;
    $("pause").textContent = paused ? "Resume" : "Pause";
    if (!paused) mergeEvents(pausedEvents);
    pausedEvents = [];
    showTraffic();
};
$("clear").onclick = () => {
    traffic = [];
    pausedEvents = [];
    mergeEvents([]);
    $("inspect").hidden = true;
    showTraffic();
};
function inspect(e) {
    const aside = $("inspect"),
        close = make("button", "Close ×"),
        bar = make("div", undefined, "bar");
    close.onclick = () => (aside.hidden = true);
    bar.append(make("h2", "Request #" + e.id), close);
    const raw = make("details");
    raw.append(make("summary", "Raw event"), make("pre", JSON.stringify(e, null, 2)));
    aside.replaceChildren(
        bar,
        make("h2", e.method + " " + e.path),
        details({
            Started: new Date(e.timestamp).toISOString(),
            HTTP: e.status > 0 ? e.status : "No response",
            Outcome: e.outcome,
            Faults: e.faults.join(", ") || "None",
            Total: fixed(e.durationNanos / 1e6) + " ms",
            "Injected delay": e.injectedDelayMs + " ms",
            Uploaded: e.uploadedBytes + " B",
            Downloaded: e.downloadedBytes + " B",
        }),
        raw,
    );
    aside.hidden = false;
}
function table(rows, recent = false) {
    const table = make("table"),
        head = table.createTHead().insertRow(),
        body = table.createTBody();
    const keys = recent
        ? ["timestamp", "method", "path", "status", "durationNanos", "outcome", "faults"]
        : Object.keys(columns);
    for (const key of keys) {
        const th = make(
            "th",
            columns[key] + (!recent && sortKey === key ? (direction === 1 ? " ↑" : " ↓") : ""),
        );
        if (!recent)
            th.onclick = () => {
                direction = sortKey === key ? -direction : 1;
                sortKey = key;
                showTraffic();
            };
        head.append(th);
    }
    for (const e of rows) {
        const tr = body.insertRow();
        tr.tabIndex = 0;
        tr.onclick = () => {
            if (recent && page !== "Traffic") {
                location.hash = "Traffic";
                setTimeout(() => inspect(e), 30);
            } else inspect(e);
        };
        tr.onkeydown = (ev) => {
            if (ev.key === "Enter") tr.click();
        };
        for (const key of keys) {
            const td = tr.insertCell();
            td.textContent =
                key === "timestamp"
                    ? clock(e.timestamp)
                    : key === "durationNanos"
                      ? fixed(e[key] / 1e6)
                      : key === "faults"
                        ? e.faults.join(", ") || "-"
                        : key === "status" && e.status < 1
                          ? "-"
                          : e[key];
            if (key === "outcome" || (key === "faults" && e.faults.length))
                td.style.color = palette[eventKind(e)];
            if (key === "status") td.className = e.status >= 400 ? "red" : e.status > 0 ? "green" : "";
        }
    }
    return rows.length ? table : make("div", "No matching requests", "empty");
}
function showTraffic() {
    const rows = traffic.filter(
        (e) =>
            e.path.toLowerCase().includes($("search").value.toLowerCase()) &&
            filters.every(
                (k) =>
                    !$(k).value ||
                    (k === "faults" ? e.faults.includes($(k).value) : String(e[k]) === $(k).value),
            ),
    );
    if (sortKey)
        rows.sort(
            (a, b) =>
                direction *
                (typeof a[sortKey] === "number"
                    ? a[sortKey] - b[sortKey]
                    : String(a[sortKey]).localeCompare(String(b[sortKey]))),
        );
    $("count").textContent = rows.length + " / " + traffic.length;
    $("table").replaceChildren(table(rows));
}
function mergeEvents(batch) {
    const ids = new Set(traffic.map((e) => e.id));
    traffic = [...batch.filter((e) => !ids.has(e.id)), ...traffic].slice(0, 500);
    for (const key of filters) {
        const s = $(key),
            value = s.value;
        const options = new Set(traffic.flatMap((e) => e[key]).map(String));
        if (value) options.add(value);
        s.replaceChildren(
            option("", "All " + key),
            ...Array.from(options)
                .sort()
                .map((v) => option(v)),
        );
        s.value = value;
    }
}
const examples = {
    "Network recovery": {
        name: "Network recovery",
        repeat: false,
        steps: [
            { name: "Warm up", duration: "5s", preset: "IDEAL" },
            { name: "Outage", duration: "8s", preset: "BLACKOUT" },
            { name: "Degraded", duration: "10s", preset: "UNSTABLE_WIFI" },
            { name: "Recovered", duration: "5s", preset: "IDEAL" },
        ],
    },
    "Mobile commute": {
        name: "Mobile commute",
        repeat: true,
        steps: [
            { name: "Mobile", duration: "10s", preset: "MOBILE_3G" },
            { name: "Tunnel", duration: "5s", disconnectRate: 0.8 },
        ],
    },
};
let model = structuredClone(Object.values(examples)[0]),
    yamlVersion = 0;
function writeYaml() {
    const line = ([k, v]) => k + ": " + JSON.stringify(v);
    $("yaml").value =
        Object.entries(model)
            .filter(([k]) => k !== "steps")
            .map(line)
            .join("\n") +
        "\nsteps:\n" +
        model.steps.map((s) => "  - " + Object.entries(s).map(line).join("\n    ")).join("\n") +
        "\n";
    yamlVersion++;
    $("validation").textContent = "Draft · validate on start";
    if (scenario) renderScenario(scenario);
}
function build() {
    const root = $("builder");
    const name = input("text", model.name),
        repeat = input("checkbox", "");
    repeat.checked = Boolean(model.repeat);
    name.oninput = () => {
        model.name = name.value;
        writeYaml();
    };
    repeat.onchange = () => {
        model.repeat = repeat.checked;
        writeYaml();
    };
    root.replaceChildren(labeled("Name", name), labeled("Repeat", repeat));
    model.steps.forEach((s, i) => {
        const block = make("details");
        block.open = i === 0 || model.steps.length <= 3;
        const title = make("summary", i + 1 + "  " + (s.name || "Step") + " · " + s.duration);
        const grid = make("div", undefined, "grid");
        const field = (k, control, label = k) => {
            control.oninput = () => {
                if (control.value === "") delete s[k];
                else
                    s[k] =
                        control.type === "number"
                            ? +control.value
                            : ["enabled", "blackout"].includes(k)
                              ? control.value === "true"
                              : control.value;
                title.textContent = i + 1 + "  " + (s.name || "Step") + " · " + (s.duration || "-");
                writeYaml();
            };
            grid.append(labeled(label, control));
        };
        field("name", input("text", s.name ?? ""));
        field("duration", input("text", s.duration ?? ""));
        field("preset", select(["", ...Object.keys(presets)], s.preset));
        const bar = make("div", undefined, "bar");
        for (const [text, move] of [
            ["↑", -1],
            ["↓", 1],
            ["Delete", 0],
        ]) {
            const button = make("button", text);
            button.disabled = i + move < 0 || i + move >= model.steps.length || (!move && model.steps.length === 1);
            button.onclick = () => {
                model.steps.splice(i, 1);
                if (move) model.steps.splice(i + move, 0, s);
                writeYaml();
                build();
            };
            bar.append(button);
        }
        block.append(title, grid, bar);
        const overrides = make("details");
        overrides.append(make("summary", "Overrides · rates 0–1"));
        const original = grid.children.length;
        for (const k of Object.keys(fields))
            field(k, Object.assign(input("number", s[k] ?? ""), { step: "any" }));
        for (const k of ["enabled", "blackout"]) field(k, select(["", "true", "false"], s[k]));
        field("corruptionMode", select(modes, s.corruptionMode));
        const extra = make("div", undefined, "grid");
        extra.append(...Array.from(grid.children).slice(original));
        overrides.append(extra);
        block.append(overrides);
        root.append(block);
    });
}
function markYaml() {
    yamlVersion++;
    $("builder").disabled = $("add").disabled = true;
    $("validation").textContent = "Unsynced YAML";
}
$("yaml").oninput = markYaml;
$("sync").onclick = async () => {
    const version = yamlVersion;
    try {
        const doc = await api("/api/scenario/validate", "POST", $("yaml").value, "application/yaml");
        if (version !== yamlVersion) return;
        if (
            doc.steps.some((step) =>
                Object.values(step).some(
                    (v) => typeof v === "number" && Math.abs(v) > Number.MAX_SAFE_INTEGER,
                ),
            )
        )
            throw new Error("Large integers require YAML-only editing");
        model = doc;
        $("builder").disabled = $("add").disabled = false;
        $("validation").textContent = "Validated";
        build();
    } catch (e) {
        if (version === yamlVersion) $("validation").textContent = e.message;
    }
};
$("add").onclick = () => {
    if (model.steps.length >= 1000) return notify("Maximum 1000 steps", true);
    model.steps.push({ name: "New step", duration: "5s", preset: "IDEAL" });
    writeYaml();
    build();
    $("builder").lastChild.open = true;
    $("builder").lastChild.scrollIntoView({ block: "nearest" });
};
$("examples").append(option("", "Examples"), ...Object.keys(examples).map((k) => option(k)));
$("examples").onchange = () => {
    const value = $("examples").value;
    if (value && confirm("Replace the current draft?")) {
        model = structuredClone(examples[value]);
        writeYaml();
        markYaml();
        $("sync").click();
    }
    $("examples").value = "";
};
$("import").onclick = () => $("file").click();
$("file").onchange = async () => {
    const file = $("file").files[0];
    if (!file || file.size > 1048576) return notify("Choose YAML up to 1 MiB", true);
    const data = await file.text();
    if (confirm("Replace the current draft?")) {
        $("yaml").value = data;
        markYaml();
        $("sync").click();
    }
    $("file").value = "";
};
$("export").onclick = () => download("scenario.yaml", $("yaml").value, "application/yaml");
let lastTimeline;
function renderScenario(s) {
    scenario = s;
    const running = s.state === "RUNNING";
    $("start").disabled = running || writing || !online;
    $("stop").disabled = !running || !online;
    $("phase").textContent = [
        s.state,
        s.scenarioName,
        s.repeat ? "Repeat" : "Once",
        s.completedCycles + " cycles",
        running
            ? s.stepIndex +
              1 +
              "/" +
              s.totalSteps +
              " · " +
              s.stepName +
              " · " +
              fixed(s.remainingMs / 1000) +
              "s left"
            : "",
    ]
        .filter(Boolean)
        .join(" / ");
    const timeline = $("timeline");
    const steps = s.state === "RUNNING" && s.timeline.length ? s.timeline : model.steps;
    const key = JSON.stringify([s.stepIndex, steps]);
    if (key === lastTimeline) return;
    lastTimeline = key;
    timeline.replaceChildren(
        ...steps.map((step, i) =>
            make(
                "div",
                i +
                    1 +
                    "  " +
                    (step.name || "Step") +
                    " · " +
                    (step.duration ?? step.durationMs / 1000 + "s"),
                i === s.stepIndex ? "active" : "",
            ),
        ),
    );
}
$("start").onclick = async () => {
    try {
        const next = await api("/api/scenario/start", "POST", $("yaml").value, "application/yaml");
        renderScenario(next);
        controlState();
        $("validation").textContent = "Started";
    } catch (e) {
        $("validation").textContent = e.message;
    }
};
$("stop").onclick = async () => {
    try {
        renderScenario(await api("/api/scenario/stop", "POST"));
        controlState();
    } catch (e) {
        onError(e);
    }
};
const experimentLabels = {
    seconds: "Duration · s",
    count: "Operations",
    concurrency: "Concurrency",
    payloadBytes: "Payload · B",
    seed: "Seed",
    retries: "Retries",
    backoffMs: "Backoff · ms",
    maxBackoffMs: "Max backoff · ms",
    timeoutMs: "Attempt · ms",
    deadlineMs: "Deadline · ms",
    threshold: "Breaker threshold",
    cooldownMs: "Cooldown · ms",
    serviceDelayMs: "Service delay · ms",
    serviceFailurePercent: "Service failure · %",
};
const statLabels = {
    successRate: "Upstream %",
    successes: "Upstream OK",
    failures: "Failed",
    operations: "Operations",
    running: "Running",
    completed: "Completed",
    fallbacks: "Fallbacks",
    requests: "HTTP attempts",
    retries: "Retries",
    p50: "P50 ms",
    p95: "P95 ms",
    p99: "P99 ms",
    averageAttempts: "Attempts / op",
    throughput: "Completed / s",
    deadlines: "Deadlines",
    corruptions: "Invalid bodies",
    rejections: "Breaker rejects",
    recovered: "Retry saves",
    cancelled: "Cancelled",
};
const clients = ["naive", "resilient"];
let result,
    runVersion = 0,
    polling = false,
    commanding = false;
function setExperiment(c) {
    $("profile").value = c.profile;
    for (const k of Object.keys(experimentLabels)) $("exp" + k).value = c[k];
    $("fallback").checked = c.fallback;
}
function setupExperiment({ profiles, defaults }) {
    const profile = select(profiles, defaults.profile);
    profile.id = "profile";
    for (const o of profile.options)
        o.textContent = o.value
            .toLowerCase()
            .replaceAll("_", " ")
            .replace(/\b\w/g, (c) => c.toUpperCase())
            .replace("Wifi", "WiFi")
            .replace("Api", "API");
    const grid = make("div", undefined, "grid");
    for (const [k, label] of Object.entries(experimentLabels)) {
        const bounds = { seconds: [1,120], count: [1,3000], concurrency: [1,16], payloadBytes: [1,65536], seed: [-Number.MAX_SAFE_INTEGER,Number.MAX_SAFE_INTEGER], retries: [0,5], backoffMs: [0,2000], maxBackoffMs: [0,5000], timeoutMs: [1,5000], deadlineMs: [1,10000], threshold: [1,3000], cooldownMs: [1,30000], serviceDelayMs: [0,2000], serviceFailurePercent: [0,100] };
        const [min, max] = bounds[k];
        const n = Object.assign(input("number", defaults[k]), { id: "exp" + k, required: true, min, max, step: 1 });
        grid.append(labeled(label, n));
    }
    const fallback = input("checkbox", "");
    fallback.id = "fallback";
    $("experiment").append(labeled("Profile", profile), grid, labeled("Local fallback", fallback));
    setExperiment(defaults);
    profile.onchange = () => {
        const storm = profile.value === "RETRY_STORM";
        $("expretries").value = storm ? 5 : defaults.retries;
        $("expthreshold").value = storm ? 1000 : defaults.threshold;
        $("expbackoffMs").value = storm ? 10 : defaults.backoffMs;
    };
    renderRun({ state: "IDLE" });
}
function renderRun(data) {
    const running = data.state === "RUNNING";
    if (running && !result?.config) setExperiment(data.config);
    result = data;
    $("runstate").textContent =
        data.state +
        (data.config ? " · " + data.config.profile + " · " + fixed(data.elapsedMs / 1000) + "s" : "");
    $("run").disabled = $("experiment").disabled = running || commanding || !online;
    $("cancel").disabled = !running || commanding || !online;
    for (const id of ["repeat", "reset", "json", "csv"])
        $(id).disabled = !data.config || running || commanding || !online;
    $("clients").replaceChildren();
    $("logs").replaceChildren();
    for (const [i, key] of clients.entries()) {
        const c = data[key],
            panel = make("article"),
            stats = make("div", undefined, "stats");
        panel.append(make("h2", i ? "B   /   Resilient" : "A   /   Naive", i ? "green" : "amber"), stats);
        for (const [k, label] of Object.entries(statLabels)) {
            const cell = make("div", label);
            cell.append(make("b", c ? fixed(c[k]) : "-"));
            stats.append(cell);
        }
        $("clients").append(panel);
        if (!c) continue;
        const fig = figure("Upstream success · %", ["Cumulative"], [i ? 0 : 2]);
        panel.append(fig);
        chart(
            fig.lastChild,
            c.history.map((s) => ({ t: s.time, v: [s.success] })),
            [i ? 0 : 2],
            0,
            data.elapsedMs,
            ["Success %"],
            true,
        );
        const distribution = make("div", undefined, "legend");
        const bins = ["<10", "10–49", "50–99", "100–249", "250–499", "500+"];
        panel.append(make("small", "Completion latency · ms"), distribution);
        c.distribution.forEach((n, j) => {
            const bar = make("meter");
            bar.max = Math.max(...c.distribution, 1);
            bar.value = n;
            distribution.append(labeled(bins[j] + " (" + n + ")", bar));
        });
        const amplification = figure("Attempts / op", ["Amplification"], [3]);
        panel.append(amplification);
        chart(
            amplification.lastChild,
            c.history.map((s) => ({ t: s.time, v: [s.attempts] })),
            [3],
            0,
            data.elapsedMs,
            ["Attempts/op"],
            true,
        );
        if (i) {
            const recovery = figure("Recovered operations", ["Retry saves"], [0]);
            panel.append(recovery);
            chart(
                recovery.lastChild,
                c.history.map((s) => ({ t: s.time, v: [s.recovered] })),
                [0],
                0,
                data.elapsedMs,
                ["Recovered"],
                true,
            );
        } else {
            const failures = figure("Failed operations", ["Cumulative"], [4]);
            panel.append(failures);
            chart(
                failures.lastChild,
                c.history.map((s) => ({ t: s.time, v: [s.failed] })),
                [4],
                0,
                data.elapsedMs,
                ["Failed"],
                true,
            );
        }
        const log = make("article", undefined, "scroll"),
            table = make("table");
        const head = table.createTHead().insertRow();
        for (const label of [i ? "B · ms" : "A · ms", "Op", "Try", "HTTP", "Result"])
            head.append(make("th", label));
        const body = table.createTBody();
        for (const e of c.events) {
            const row = body.insertRow();
            for (const v of [e.time, e.operation, e.attempt, e.status || "-", e.result])
                row.insertCell().textContent = v;
        }
        log.append(table);
        $("logs").append(log);
    }
    $("breaker").textContent = data.breaker?.state || "Idle";
    $("breaker").className =
        data.breaker?.state === "OPEN" ? "red" : data.breaker?.state === "HALF_OPEN" ? "amber" : "green";
    $("transitions").replaceChildren(
        ...(data.breaker?.transitions || []).map((t) => make("span", t.time + "ms " + t.state)),
    );
    $("transitions").scrollLeft = $("transitions").scrollWidth;
}
async function poll() {
    if (polling || commanding || page !== "Playground" || document.hidden) return;
    polling = true;
    const version = runVersion;
    const requestSession = session;
    try {
        const data = await api("/api/playground/status");
        if (version === runVersion && requestSession === session) renderRun(data);
    } catch (e) {
        onError(e);
    } finally {
        polling = false;
    }
}
async function command(action, body) {
    if (commanding || !online) return;
    commanding = true;
    const requestSession = session;
    for (const id of ["run", "repeat", "reset", "cancel", "json", "csv"]) $(id).disabled = true;
    $("experiment").disabled = true;
    runVersion++;
    try {
        const data = await api("/api/playground/" + action, "POST", body);
        commanding = false;
        if (requestSession === session) renderRun(data);
    } catch (e) {
        onError(e);
        commanding = false;
        poll();
    }
}
$("run").onclick = () => {
    const c = { profile: $("profile").value, fallback: $("fallback").checked };
    for (const k of Object.keys(experimentLabels)) {
        const n = $("exp" + k);
        if (!n.reportValidity()) return;
        if (!Number.isSafeInteger(+n.value)) return notify("Use a safe integer for " + k, true);
        c[k] = +n.value;
    }
    if (c.count > c.seconds * 100) return notify("Maximum 100 planned operations per second", true);
    if (c.maxBackoffMs < c.backoffMs) return notify("Maximum backoff must be at least the initial backoff", true);
    command("start", c);
};
$("repeat").onclick = () => {
    setExperiment(result.config);
    command("start", result.config);
};
$("reset").onclick = () => command("reset");
$("cancel").onclick = () => command("stop");
$("json").onclick = () => download("breaknet.json", JSON.stringify(result, null, 2), "application/json");
$("csv").onclick = () => {
    const keys = Object.keys(statLabels);
    download(
        "breaknet.csv",
        [["client", ...keys], ...clients.map((k) => [k, ...keys.map((x) => result[k][x])])]
            .map((row) => row.join(","))
            .join("\r\n"),
        "text/csv",
    );
};
setInterval(() => {
    if (page === "Playground" && online && (result?.state === "RUNNING" || !result)) poll();
}, 650);

let interrupted = true;
function refresh() {
    if (document.hidden) return;
    if (page === "Overview") {
        overview();
        $("recent").replaceChildren(table(latest.slice(0, 5), true));
    }
    if (page === "Traffic") showTraffic();
    if (page === "Playground" && result) renderRun(result);
}
function trafficCommand(address) {
    const split = address.lastIndexOf(":");
    let host = address.slice(0, split).replace(/^\[|\]$/g, "");
    const port = address.slice(split + 1);
    if (host === "0.0.0.0") host = "127.0.0.1";
    if (host === "::" || host === "0:0:0:0:0:0:0:0") host = "::1";
    if (host.includes(":")) host = `[${host}]`;
    return `curl -i --max-time 10 "http://${host}:${port}/"`;
}
$("traffic-command").onclick = () => $("traffic-command").select();
$("copy-traffic").onclick = async () => {
    const field = $("traffic-command");
    try {
        await navigator.clipboard.writeText(field.value);
        notify("Command copied");
    } catch {
        field.focus();
        field.select();
        notify("Command selected. Copy it with Ctrl+C or Cmd+C.");
    }
};
function telemetry({ metrics: m, events, config: c, scenario: s, info, time, revision: r }) {
    if (session !== info.session) {
        dirty = false;
        rejected = false;
        queued = false;
        edits++;
        clearTimeout(debounce);
        config = null;
        result = null;
        runVersion++;
        $("pulses").replaceChildren();
        lastTimeline = null;
        $("activity").textContent = "";
        revision = 0;
        session = info.session;
        samples.length = 0;
        seen.clear();
        traffic = [];
        pausedEvents = [];
        latest = [];
        mergeEvents([]);
        showTraffic();
        $("inspect").hidden = true;
        $("route").textContent = info.proxy + " → " + info.target;
        $("mode").options[0].textContent = "Default · " + info.mode;
        if (info.version) $("brand-version").textContent = "v" + info.version;
        $("info").replaceChildren(details({
            "Proxy listener": info.proxy,
            "Upstream": info.target,
            "Default corruption": info.mode,
            "Version": info.version || "Unknown",
            "Session ID": info.session,
        }));
        if (page === "Playground") poll();
    }
    $("traffic-command").value = trafficCommand(info.proxy);
    $("traffic-welcome").hidden = m.totalRequests !== 0;
    const reconnected = !online;
    online = true;
    if (reconnected && page === "Playground") poll();
    $("connection").textContent = "Connected";
    $("connection").className = "green";
    $("uptime").textContent = duration(m.uptimeSeconds);
    renderScenario(s);
    if (r >= revision && !writing) {
        const changed = JSON.stringify(config) !== JSON.stringify(c);
        revision = r;
        config = c;
        if (s.state === "RUNNING" && dirty) {
            dirty = false;
            rejected = false;
            clearTimeout(debounce);
            fill(c);
        } else if (!dirty && changed) fill(c);
        $("current").textContent = presetFor(c) || "CUSTOM";
        const state = $("route-state");
        state.textContent = c.enabled && c.blackout ? "blackout / requests rejected at proxy" : c.enabled ? "fault engine enabled / HTTP traffic" : "passthrough / faults disabled";
        state.className = "route-state " + (c.enabled && c.blackout ? "red" : c.enabled ? "amber" : "green");
        $("map").classList.toggle("blackout", c.enabled && c.blackout);
    }
    controlState();
    const total = Math.max(1, m.completedRequests);
    samples.push({
        m,
        t: time,
        gap: interrupted,
        v: [
            [m.p50LatencyMs, m.p95LatencyMs, m.p99LatencyMs],
            [m.uploadBytesPerSecond, m.downloadBytesPerSecond],
            [m.requestsPerSecond],
            [(m.httpErrors * 100) / total, (m.faultedRequests * 100) / total],
        ],
    });
    interrupted = false;
    if (samples.length > 901) samples.shift();
    const batch = events.filter((e) => !seen.has(e.id));
    seen = new Set(events.map((e) => e.id));
    latest = events;
    if (batch.length) {
        replay(batch);
        if (!paused) mergeEvents(batch);
        else pausedEvents = [...batch, ...pausedEvents].slice(0, 500);
        if (!document.hidden && page === "Traffic" && !paused) showTraffic();
    }
    if (!document.hidden && page === "Overview") {
        overview();
        if (batch.length) $("recent").replaceChildren(table(events.slice(0, 5), true));
    }
}
function connect() {
    const source = new EventSource("/api/stream");
    source.addEventListener("telemetry", (e) => {
        try { telemetry(JSON.parse(e.data)); } catch (error) { onError(error); }
    });
    source.onerror = () => {
        interrupted = true;
        online = false;
        $("traffic-welcome").hidden = true;
        $("connection").textContent = "Disconnected";
        $("connection").className = "red";
        $("start").disabled = $("stop").disabled = true;
        for (const id of ["run", "repeat", "reset", "cancel", "json", "csv"]) $(id).disabled = true;
        $("experiment").disabled = true;
        controlState();
        if (source.readyState === EventSource.CLOSED) setTimeout(connect, 3000);
    };
}
document.onvisibilitychange = () => {
    if (document.hidden) $("pulses").replaceChildren();
    else {
        refresh();
        poll();
    }
};
window.onresize = refresh;
document.onkeydown = (e) => {
    if (e.key === "Escape") $("inspect").hidden = true;
};
async function init() {
    const [p, lab] = await Promise.all([api("/api/presets"), api("/api/playground/config")]);
    presets = p;
    setupControls();
    setupExperiment(lab);
    writeYaml();
    build();
    navigate();
    connect();
}
init().catch((e) => {
    onError(e);
    setTimeout(() => location.reload(), 4000);
});
