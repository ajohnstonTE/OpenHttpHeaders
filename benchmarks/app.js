const COLORS = {
  dsl: "#38bdf8",
  regex: "#fb923c",
  match: "#a78bfa",
  p1: "#38bdf8",
  p2: "#f472b6",
  p3: "#34d399",
  p4: "#fbbf24",
  grid: "rgba(139, 148, 158, 0.14)",
  tick: "#8b949e",
};

const ACCEPT_SCENARIOS = [
  { id: "SIMPLE", title: "Simple (text/html)" },
  { id: "REALISTIC", title: "Realistic Browser Accept (6 types)" },
  { id: "QUOTED_AND_ESCAPED", title: "Quoted & Escaped Params" },
].map((s) => ({
  ...s,
  dslKey: `AcceptHeaderBenchmark.dslParse[scenario=${s.id}]`,
  matchKey: `AcceptHeaderBenchmark.dslMatchOnly[scenario=${s.id}]`,
  regexKey: `AcceptHeaderBenchmark.regexParse[scenario=${s.id}]`,
}));

const CD_SCENARIOS = [
  { id: "BASIC", title: "Basic (filename=example.html)" },
  { id: "QUOTED_AND_ESCAPED", title: "Quoted & Escaped Params" },
  { id: "RFC5987_EXT", title: "RFC 5987 filename*= (UTF-8 + lang)" },
].map((s) => ({
  ...s,
  dslKey: `ContentDispositionBenchmark.dslParse[scenario=${s.id}]`,
  matchKey: `ContentDispositionBenchmark.dslMatchOnly[scenario=${s.id}]`,
  regexKey: `ContentDispositionBenchmark.regexParse[scenario=${s.id}]`,
}));

const TOKEN_SCENARIO = {
  id: "TOKEN_64",
  title: "64-char ASCII Token (DSL Match vs Regex)",
  dslKey: "ParserEngineMicroBenchmark.longTokenDslMatch",
  regexKey: "ParserEngineMicroBenchmark.longTokenRegex",
};

const MICRO_PRIMITIVES = [
  {
    key: "ParserEngineMicroBenchmark.quotedStringNoEscapesParse",
    label: "Quoted String (no escapes)",
    color: COLORS.p1,
  },
  {
    key: "ParserEngineMicroBenchmark.quotedStringWithEscapesParse",
    label: "Quoted String (with escapes)",
    color: COLORS.p2,
  },
  {
    key: "ParserEngineMicroBenchmark.backtrackRepetitionParse",
    label: "Backtrack Repetition",
    color: COLORS.p3,
  },
  {
    key: "ParserEngineMicroBenchmark.backtrackChoiceParse",
    label: "Backtrack Choice",
    color: COLORS.p4,
  },
];

let runs = [];
let currentMetric = "latency"; // "latency" | "alloc"
let showMatchOnly = true;
const charts = [];

function metricValue(entry, metric) {
  if (!entry) return null;
  const val = metric === "latency" ? entry.score : entry.allocBytes;
  return typeof val === "number" && Number.isFinite(val) ? val : null;
}

function metricError(entry, metric) {
  if (!entry) return null;
  const val = metric === "latency" ? entry.scoreError : entry.allocError;
  return typeof val === "number" && Number.isFinite(val) ? val : null;
}

function unitLabel(metric) {
  return metric === "latency" ? "µs/op" : "B/op";
}

function fmtValue(val, metric) {
  if (val == null) return "—";
  if (metric === "latency") {
    return val >= 10 ? val.toFixed(2) : val.toFixed(3);
  }
  return Math.round(val).toLocaleString("en-US");
}

function fmtRatio(dsl, regex) {
  if (dsl == null || regex == null || regex === 0) return null;
  return dsl / regex;
}

function ratioClass(ratio) {
  if (ratio == null) return "";
  if (ratio <= 1.05) return "ratio-good";
  if (ratio <= 2.0) return "ratio-warn";
  return "ratio-bad";
}

function escapeHtml(str) {
  return String(str ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

function formatDate(iso) {
  if (!iso) return "";
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleString(undefined, {
    year: "numeric",
    month: "short",
    day: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });
}

function destroyCharts() {
  while (charts.length) {
    charts.pop().destroy();
  }
}

function buildLineDataset(label, data, color, { dashed = false } = {}) {
  return {
    label,
    data,
    borderColor: color,
    backgroundColor: color,
    borderWidth: dashed ? 1.8 : 2.4,
    borderDash: dashed ? [5, 4] : [],
    pointRadius: runs.length <= 2 ? 5 : 3.5,
    pointHoverRadius: 6,
    tension: 0.15,
    spanGaps: false,
  };
}

function createComparisonCard(container, cfg) {
  const latest = runs[runs.length - 1];
  const dslLatest = metricValue(latest?.benchmarks?.[cfg.dslKey], currentMetric);
  const regexLatest = metricValue(latest?.benchmarks?.[cfg.regexKey], currentMetric);
  const ratio = fmtRatio(dslLatest, regexLatest);

  const card = document.createElement("div");
  card.className = "chart-card";
  card.innerHTML = `
    <div class="chart-card-head">
      <span class="chart-card-title">${escapeHtml(cfg.title)}</span>
      ${
        ratio != null
          ? `<span class="chart-card-badge ${ratioClass(ratio)}" title="Latest run: DSL / Regex">${ratio.toFixed(2)}× vs regex</span>`
          : ""
      }
    </div>
    <div class="chart-canvas-wrap"><canvas></canvas></div>
  `;
  container.appendChild(card);

  const labels = runs.map((r) => `#${r.run}`);
  const dslSeries = runs.map((r) => metricValue(r.benchmarks?.[cfg.dslKey], currentMetric));
  const regexSeries = runs.map((r) => metricValue(r.benchmarks?.[cfg.regexKey], currentMetric));

  const datasets = [
    buildLineDataset(cfg.matchKey ? "DSL Parse" : "DSL Match", dslSeries, COLORS.dsl),
    buildLineDataset("Regex", regexSeries, COLORS.regex),
  ];

  if (cfg.matchKey && showMatchOnly) {
    const matchSeries = runs.map((r) => metricValue(r.benchmarks?.[cfg.matchKey], currentMetric));
    datasets.push(
      buildLineDataset("DSL Match Only", matchSeries, COLORS.match, { dashed: true })
    );
  }

  const canvas = card.querySelector("canvas");
  const chart = new Chart(canvas, {
    type: "line",
    data: { labels, datasets },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      interaction: { mode: "index", intersect: false },
      plugins: {
        legend: {
          position: "bottom",
          labels: { color: COLORS.tick, boxWidth: 12, padding: 12, font: { size: 11 } },
        },
        tooltip: {
          callbacks: {
            title(items) {
              const r = runs[items[0].dataIndex];
              const commit = r.gitCommit ? ` (${r.gitCommit}${r.gitDirty ? "*" : ""})` : "";
              return `Run #${r.run} — ${r.name}${commit}`;
            },
            label(ctx) {
              const r = runs[ctx.dataIndex];
              const key =
                ctx.datasetIndex === 0
                  ? cfg.dslKey
                  : ctx.datasetIndex === 1
                    ? cfg.regexKey
                    : cfg.matchKey;
              const entry = r.benchmarks?.[key];
              const val = ctx.parsed.y;
              const err = metricError(entry, currentMetric);
              const errStr = err != null ? ` ± ${fmtValue(err, currentMetric)}` : "";
              return ` ${ctx.dataset.label}: ${fmtValue(val, currentMetric)}${errStr} ${unitLabel(currentMetric)}`;
            },
            afterBody(items) {
              const r = runs[items[0].dataIndex];
              const d = metricValue(r.benchmarks?.[cfg.dslKey], currentMetric);
              const rx = metricValue(r.benchmarks?.[cfg.regexKey], currentMetric);
              const rat = fmtRatio(d, rx);
              return rat != null ? [`\nDSL / Regex: ${rat.toFixed(2)}×`] : [];
            },
          },
        },
      },
      scales: {
        x: {
          grid: { color: COLORS.grid },
          ticks: { color: COLORS.tick },
        },
        y: {
          beginAtZero: true,
          grid: { color: COLORS.grid },
          ticks: { color: COLORS.tick },
          title: {
            display: true,
            text: unitLabel(currentMetric),
            color: COLORS.tick,
            font: { size: 11 },
          },
        },
      },
    },
  });
  charts.push(chart);
}

function createMicroPrimitivesCard(container) {
  const card = document.createElement("div");
  card.className = "chart-card";
  card.innerHTML = `
    <div class="chart-card-head">
      <span class="chart-card-title">Quoted Strings &amp; Backtracking Primitives</span>
    </div>
    <div class="chart-canvas-wrap"><canvas></canvas></div>
  `;
  container.appendChild(card);

  const labels = runs.map((r) => `#${r.run}`);
  const datasets = MICRO_PRIMITIVES.map((p) =>
    buildLineDataset(
      p.label,
      runs.map((r) => metricValue(r.benchmarks?.[p.key], currentMetric)),
      p.color
    )
  );

  const chart = new Chart(card.querySelector("canvas"), {
    type: "line",
    data: { labels, datasets },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      interaction: { mode: "index", intersect: false },
      plugins: {
        legend: {
          position: "bottom",
          labels: { color: COLORS.tick, boxWidth: 12, padding: 12, font: { size: 11 } },
        },
        tooltip: {
          callbacks: {
            title(items) {
              const r = runs[items[0].dataIndex];
              const commit = r.gitCommit ? ` (${r.gitCommit}${r.gitDirty ? "*" : ""})` : "";
              return `Run #${r.run} — ${r.name}${commit}`;
            },
            label(ctx) {
              const r = runs[ctx.dataIndex];
              const p = MICRO_PRIMITIVES[ctx.datasetIndex];
              const entry = r.benchmarks?.[p.key];
              const err = metricError(entry, currentMetric);
              const errStr = err != null ? ` ± ${fmtValue(err, currentMetric)}` : "";
              return ` ${ctx.dataset.label}: ${fmtValue(ctx.parsed.y, currentMetric)}${errStr} ${unitLabel(currentMetric)}`;
            },
          },
        },
      },
      scales: {
        x: { grid: { color: COLORS.grid }, ticks: { color: COLORS.tick } },
        y: {
          beginAtZero: true,
          grid: { color: COLORS.grid },
          ticks: { color: COLORS.tick },
          title: {
            display: true,
            text: unitLabel(currentMetric),
            color: COLORS.tick,
            font: { size: 11 },
          },
        },
      },
    },
  });
  charts.push(chart);
}

function avgRatio(run, scenarios) {
  const ratios = scenarios
    .map((s) =>
      fmtRatio(
        metricValue(run.benchmarks?.[s.dslKey], currentMetric),
        metricValue(run.benchmarks?.[s.regexKey], currentMetric)
      )
    )
    .filter((v) => v != null);
  if (!ratios.length) return null;
  return ratios.reduce((a, b) => a + b, 0) / ratios.length;
}

function renderSummary() {
  const strip = document.getElementById("summary-strip");
  const latest = runs[runs.length - 1];
  const baseline = runs[0];

  const groups = [
    { label: "Accept Header (avg vs regex)", scenarios: ACCEPT_SCENARIOS },
    { label: "Content-Disposition (avg vs regex)", scenarios: CD_SCENARIOS },
    { label: "64-char Token (vs regex)", scenarios: [TOKEN_SCENARIO] },
  ];

  strip.innerHTML = groups
    .map((g) => {
      const cur = avgRatio(latest, g.scenarios);
      const base = runs.length > 1 ? avgRatio(baseline, g.scenarios) : null;
      let deltaHtml = "";
      if (cur != null && base != null && base > 0) {
        const pct = ((cur - base) / base) * 100;
        const cls = pct <= 0 ? "delta-good" : "delta-bad";
        const sign = pct > 0 ? "+" : "";
        deltaHtml = `<span class="${cls}">${sign}${pct.toFixed(1)}% vs #1</span>`;
      }
      return `
        <div class="kpi-card">
          <div class="kpi-label">${escapeHtml(g.label)}</div>
          <div class="kpi-value">
            <span class="${ratioClass(cur)}" style="background:none;border:none;padding:0;">
              ${cur != null ? `${cur.toFixed(2)}×` : "—"}
            </span>
            ${deltaHtml}
          </div>
          <div class="kpi-sub">Run #${latest.run} · ${unitLabel(currentMetric)}</div>
        </div>
      `;
    })
    .join("");
}

function renderHistoryTables() {
  const unit = unitLabel(currentMetric);
  document.getElementById("table-unit-hint").textContent =
    `Values in ${unit} (DSL / Regex · ratio)`;
  document.getElementById("micro-table-unit-hint").textContent = `Values in ${unit}`;

  const cols = [
    ...ACCEPT_SCENARIOS.map((s) => ({ ...s, short: `Accept · ${s.id}` })),
    ...CD_SCENARIOS.map((s) => ({ ...s, short: `CD · ${s.id}` })),
    { ...TOKEN_SCENARIO, short: "Token 64" },
  ];

  const headHtml = `
    <thead>
      <tr>
        <th class="left">Run</th>
        <th class="left">Name</th>
        <th class="left">Commit</th>
        <th class="left">Recorded</th>
        ${cols.map((c) => `<th>${escapeHtml(c.short)}</th>`).join("")}
      </tr>
    </thead>
  `;

  const bodyRows = [...runs]
    .reverse()
    .map((r) => {
      const cells = cols
        .map((c) => {
          const d = metricValue(r.benchmarks?.[c.dslKey], currentMetric);
          const rx = metricValue(r.benchmarks?.[c.regexKey], currentMetric);
          const rat = fmtRatio(d, rx);
          if (d == null && rx == null) return `<td>—</td>`;
          return `
            <td>
              <span class="cell-pair">
                <span class="val-dsl">${fmtValue(d, currentMetric)}</span>
                <span class="val-sep">/</span>
                <span class="val-regex">${fmtValue(rx, currentMetric)}</span>
                ${rat != null ? `<span class="pill ${ratioClass(rat)}">${rat.toFixed(2)}×</span>` : ""}
              </span>
            </td>
          `;
        })
        .join("");

      const commit = r.gitCommit ? `${r.gitCommit}${r.gitDirty ? "*" : ""}` : "—";
      const notes = r.notes ? `<span class="run-notes">${escapeHtml(r.notes)}</span>` : "";
      return `
        <tr>
          <td class="left">#${r.run}</td>
          <td class="left"><span class="run-name">${escapeHtml(r.name)}</span>${notes}</td>
          <td class="left">${escapeHtml(commit)}</td>
          <td class="left">${escapeHtml(formatDate(r.timestamp))}</td>
          ${cells}
        </tr>
      `;
    })
    .join("");

  document.getElementById("history-table").innerHTML = `${headHtml}<tbody>${bodyRows}</tbody>`;

  const microHead = `
    <thead>
      <tr>
        <th class="left">Run</th>
        <th class="left">Name</th>
        ${MICRO_PRIMITIVES.map((p) => `<th>${escapeHtml(p.label)}</th>`).join("")}
      </tr>
    </thead>
  `;
  const microRows = [...runs]
    .reverse()
    .map((r) => {
      const cells = MICRO_PRIMITIVES.map((p) => {
        const val = metricValue(r.benchmarks?.[p.key], currentMetric);
        return `<td>${fmtValue(val, currentMetric)}</td>`;
      }).join("");
      return `
        <tr>
          <td class="left">#${r.run}</td>
          <td class="left"><span class="run-name">${escapeHtml(r.name)}</span></td>
          ${cells}
        </tr>
      `;
    })
    .join("");

  document.getElementById("micro-history-table").innerHTML =
    `${microHead}<tbody>${microRows}</tbody>`;
}

function renderAll() {
  destroyCharts();

  const meta = document.getElementById("run-meta");
  const empty = document.getElementById("empty-state");
  const sections = document.querySelectorAll("#app .section, #summary-strip");

  if (!runs.length) {
    meta.textContent = "0 recorded runs";
    empty.classList.remove("hidden");
    sections.forEach((s) => s.classList.add("hidden"));
    return;
  }

  empty.classList.add("hidden");
  sections.forEach((s) => s.classList.remove("hidden"));

  const latest = runs[runs.length - 1];
  const commit = latest.gitCommit ? `${latest.gitCommit}${latest.gitDirty ? "*" : ""}` : "unknown";
  meta.textContent = `${runs.length} recorded run${runs.length === 1 ? "" : "s"} · latest: #${latest.run} "${latest.name}" (${commit}, JDK ${latest.jdkVersion ?? "?"})`;

  renderSummary();

  const acceptGrid = document.getElementById("charts-accept");
  acceptGrid.innerHTML = "";
  ACCEPT_SCENARIOS.forEach((s) => createComparisonCard(acceptGrid, s));

  const cdGrid = document.getElementById("charts-cd");
  cdGrid.innerHTML = "";
  CD_SCENARIOS.forEach((s) => createComparisonCard(cdGrid, s));

  const microGrid = document.getElementById("charts-micro");
  microGrid.innerHTML = "";
  createComparisonCard(microGrid, TOKEN_SCENARIO);
  createMicroPrimitivesCard(microGrid);

  renderHistoryTables();
}

async function loadHistory() {
  try {
    const res = await fetch("history.jsonl", { cache: "no-store" });
    if (res.status === 404) {
      runs = [];
      renderAll();
      return;
    }
    if (!res.ok) {
      throw new Error(`HTTP ${res.status}`);
    }
    const text = await res.text();
    runs = text
      .split(/\r?\n/)
      .map((line) => line.trim())
      .filter(Boolean)
      .map((line) => JSON.parse(line))
      .sort((a, b) => a.run - b.run);
    renderAll();
  } catch (err) {
    document.getElementById("run-meta").textContent = `Failed to load history.jsonl: ${err.message}`;
  }
}

document.querySelectorAll(".seg-btn").forEach((btn) => {
  btn.addEventListener("click", () => {
    currentMetric = btn.dataset.metric;
    document.querySelectorAll(".seg-btn").forEach((b) => b.classList.toggle("active", b === btn));
    renderAll();
  });
});

document.getElementById("toggle-match-only").addEventListener("change", (e) => {
  showMatchOnly = e.target.checked;
  renderAll();
});

loadHistory();
