const $ = (id) => document.getElementById(id);

let currentState = null;
let currentForecast = null;

async function apiGet(url) {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
}

async function apiPost(url, body = {}) {
  const res = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
}

async function refreshAll() {
  try {
    const [state, forecastData] = await Promise.all([
      apiGet('/api/state'),
      apiGet('/api/forecast'),
    ]);
    currentState = state;
    currentForecast = forecastData;
    renderState(state);
    renderForecastChart(forecastData);
  } catch (err) {
    console.error('Failed to refresh telemetry:', err);
  }
}

function renderState(state) {
  const latest = state.latest || {};
  const bat = state.battery || {};
  const tariff = state.tariff || {};
  const kpis = state.kpis || {};

  $('sim-clock').textContent = latest.label || '--:--';
  const badge = $('tariff-badge');
  badge.textContent = tariff.currentPeriod || '--';
  badge.className = `badge ${tariff.currentPeriod || ''}`;

  $('autopilot-toggle').checked = !!state.autopilotEnabled;
  $('autotick-toggle').checked = !!state.autoTickEnabled;
  $('weather-select').value = state.weather || 'PARTLY_CLOUDY';
  $('cpp-toggle').checked = !!tariff.criticalPeakEventActive;

  // KPIs
  $('kpi-load').textContent = `${fmt(latest.totalLoadKw)} kW`;
  $('kpi-temp').textContent = `Indoor ${fmt1(state.indoorTempC)}°C · Ambient ${fmt1(latest.ambientTempC)}°C`;

  $('kpi-solar').textContent = `${fmt(latest.solarGenerationKw)} kW`;
  $('kpi-self-use').textContent = `Self-use ${fmt1(kpis.selfConsumptionPercent)}%`;

  $('kpi-soc').textContent = `${fmt1(bat.socPercent)}%`;
  $('kpi-bat-mode').textContent = `${bat.mode || '--'} (${fmt(bat.currentPowerKw)} kW)`;

  const gridKw = Number(latest.gridPowerKw || 0);
  $('kpi-grid').textContent = `${gridKw >= 0 ? '+' : ''}${fmt(gridKw)} kW`;
  $('kpi-rate').textContent = `$${fmt2(tariff.currentImportRate)}/kWh · ${Math.round(tariff.carbonIntensityGPerKwh || 0)} gCO₂`;

  $('kpi-savings').textContent = `$${fmt2(kpis.projected24hSavingsUsd)}`;
  $('kpi-carbon').textContent = `${fmt2(kpis.projectedCarbonSavedKg)} kg CO₂ avoided`;

  $('kpi-today-cost').textContent = `$${fmt2(kpis.totalCostTodayUsd)}`;
  $('kpi-mae').textContent = `ML MAE ${fmt3(kpis.forecasterMaeKw)} kW (${kpis.samplesLearned || 0} pts)`;

  // Flow diagram
  $('flow-solar').textContent = `${fmt(latest.solarGenerationKw)} kW`;
  $('flow-weather').textContent = state.weather || '--';
  $('flow-home').textContent = `${fmt(latest.totalLoadKw)} kW`;
  $('flow-comfort').textContent = `Target ${fmt1(state.targetIndoorTempC)}°C`;
  $('flow-grid').textContent = `${fmt(Math.abs(gridKw))} kW`;
  $('flow-grid-dir').textContent = gridKw >= 0 ? 'Importing from Grid' : 'Exporting to Grid';
  $('flow-bat').textContent = `${bat.currentPowerKw > 0 ? '+' : ''}${fmt(bat.currentPowerKw)} kW`;
  $('flow-soc').textContent = `${fmt1(bat.socPercent)}% (${fmt2(bat.currentEnergyKwh)} / ${fmt1(bat.capacityKwh)} kWh)`;

  document.querySelectorAll('[data-bat-mode]').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.batMode === bat.mode);
  });

  renderAppliances(state.appliances || []);
  renderRecommendations(state.recommendations || []);
  renderAnomalies(state.anomalies || []);
  renderActionLog(state.actionLog || []);
}

function renderAppliances(appliances) {
  const activeCount = appliances.filter((a) => a.currentPowerKw > 0.05).length;
  $('appliance-summary').textContent = `${activeCount} of ${appliances.length} active`;

  const container = $('appliance-list');
  container.innerHTML = '';

  appliances.forEach((a) => {
    const card = document.createElement('div');
    card.className = 'appliance-card';

    const progress = a.targetEnergyKwh > 0
      ? ` · ${fmt1(a.deliveredEnergyKwh)}/${fmt1(a.targetEnergyKwh)} kWh`
      : '';
    const sched = a.deferrable && a.state === 'SCHEDULED'
      ? ` · Sched ${String(a.scheduledStartHour).padStart(2, '0')}:00`
      : '';

    card.innerHTML = `
      <div class="app-top">
        <div>
          <div class="app-name">${escapeHtml(a.name)}</div>
          <div class="app-meta">${a.category} · ${a.priority}${progress}${sched}</div>
        </div>
        <div class="app-power">${fmt(a.currentPowerKw)} kW</div>
      </div>
      <div class="app-actions"></div>
    `;

    const actionsEl = card.querySelector('.app-actions');
    if (a.controllable) {
      const states = a.deferrable ? ['ON', 'ECO', 'SCHEDULED', 'OFF'] : ['ON', 'ECO', 'OFF'];
      states.forEach((st) => {
        const b = document.createElement('button');
        b.className = `mini-btn ${a.state === st ? 'active' : ''}`;
        b.textContent = st;
        b.addEventListener('click', async () => {
          const updated = await apiPost(`/api/appliances/${a.id}/control`, {
            state: st,
            scheduledHour: a.scheduledStartHour >= 0 ? a.scheduledStartHour : 1,
          });
          renderState(updated);
          currentForecast = await apiGet('/api/forecast');
          renderForecastChart(currentForecast);
        });
        actionsEl.appendChild(b);
      });
    } else {
      const span = document.createElement('span');
      span.className = 'muted';
      span.textContent = 'Critical Baseload (Always On)';
      actionsEl.appendChild(span);
    }

    container.appendChild(card);
  });
}

function renderRecommendations(recs) {
  $('rec-count').textContent = String(recs.length);
  const el = $('recommendations-list');
  el.innerHTML = '';
  if (recs.length === 0) {
    el.innerHTML = '<div class="muted">Optimal trajectory achieved — no pending actions.</div>';
    return;
  }

  recs.forEach((r) => {
    const card = document.createElement('div');
    card.className = 'rec-card';
    card.innerHTML = `
      <div class="rec-head">
        <div class="rec-title">${escapeHtml(r.title)}</div>
        <span class="badge">${Math.round((r.confidence || 0) * 100)}% conf</span>
      </div>
      <div class="rec-body">${escapeHtml(r.explanation)}</div>
      <div class="rec-foot">
        <span class="rec-save">Save ~$${fmt2(r.estimatedDailySavingsUsd)}/day · ${fmt2(r.estimatedCarbonSavedKg)} kg CO₂</span>
        <button class="btn small ${r.applied ? '' : 'btn-primary'}" ${r.applied ? 'disabled' : ''}>
          ${r.applied ? 'Applied' : 'Apply AI'}
        </button>
      </div>
    `;
    const btn = card.querySelector('button');
    if (!r.applied) {
      btn.addEventListener('click', async () => {
        const updated = await apiPost(`/api/recommendations/${r.id}/apply`);
        renderState(updated);
        currentForecast = await apiGet('/api/forecast');
        renderForecastChart(currentForecast);
      });
    }
    el.appendChild(card);
  });
}

function renderAnomalies(alerts) {
  $('anomaly-count').textContent = String(alerts.length);
  const el = $('anomalies-list');
  el.innerHTML = '';
  if (alerts.length === 0) {
    el.innerHTML = '<div class="muted">No anomalies detected — all circuits operating within learned baseline.</div>';
    return;
  }

  alerts.slice(0, 6).forEach((al) => {
    const card = document.createElement('div');
    card.className = `anom-card ${al.severity}`;
    card.innerHTML = `
      <div class="rec-head">
        <div class="rec-title">${escapeHtml(al.title)}</div>
        <span class="badge ${al.severity === 'CRITICAL' ? 'CRITICAL_PEAK' : 'ON_PEAK'}">${al.severity}</span>
      </div>
      <div class="rec-body">${escapeHtml(al.details)}</div>
    `;
    el.appendChild(card);
  });
}

function renderActionLog(entries) {
  const el = $('action-log');
  el.innerHTML = '';
  if (entries.length === 0) {
    el.innerHTML = '<div class="muted">No actions recorded yet.</div>';
    return;
  }
  entries.forEach((e) => {
    const row = document.createElement('div');
    row.className = 'log-row';
    row.innerHTML = `<span class="log-src">${escapeHtml(e.source)}</span><span>${escapeHtml(e.summary)}</span>`;
    el.appendChild(row);
  });
}

function renderForecastChart(data) {
  if (!data || !data.forecast || !data.forecast.hours) return;
  const canvas = $('forecast-canvas');
  const ctx = canvas.getContext('2d');
  const w = canvas.width;
  const h = canvas.height;
  ctx.clearRect(0, 0, w, h);

  const hours = data.forecast.hours;
  const sched = (data.optimization && data.optimization.schedule) || [];
  const padL = 44, padR = 44, padT = 18, padB = 28;
  const plotW = w - padL - padR;
  const plotH = h - padT - padB;

  const maxKw = Math.max(7.0, ...hours.map((x) => Math.max(x.upperLoadKw || x.predictedLoadKw, x.predictedSolarKw)));

  // Highlight ON_PEAK / CRITICAL_PEAK bands
  const colW = plotW / hours.length;
  hours.forEach((pt, i) => {
    if (pt.tariffPeriod === 'ON_PEAK' || pt.tariffPeriod === 'CRITICAL_PEAK') {
      ctx.fillStyle = pt.tariffPeriod === 'CRITICAL_PEAK' ? 'rgba(239,68,68,0.18)' : 'rgba(245,158,11,0.12)';
      ctx.fillRect(padL + i * colW, padT, colW, plotH);
    }
  });

  // Grid lines
  ctx.strokeStyle = 'rgba(148,163,184,0.15)';
  ctx.lineWidth = 1;
  for (let g = 0; g <= 4; g++) {
    const y = padT + (plotH * g) / 4;
    ctx.beginPath();
    ctx.moveTo(padL, y);
    ctx.lineTo(w - padR, y);
    ctx.stroke();

    const kwVal = (maxKw * (4 - g)) / 4;
    ctx.fillStyle = '#94a3b8';
    ctx.font = '11px sans-serif';
    ctx.fillText(`${kwVal.toFixed(1)}kW`, 4, y + 4);
    ctx.fillText(`${100 - g * 25}%`, w - padR + 6, y + 4);
  }

  const xAt = (i) => padL + (i + 0.5) * colW;
  const yKw = (kw) => padT + plotH - (kw / maxKw) * plotH;
  const ySoc = (soc) => padT + plotH - (soc / 100.0) * plotH;

  // Solar curve
  drawLine(ctx, hours.map((pt, i) => [xAt(i), yKw(pt.predictedSolarKw)]), '#f59e0b', 2.4);
  // Load curve
  drawLine(ctx, hours.map((pt, i) => [xAt(i), yKw(pt.predictedLoadKw)]), '#38bdf8', 2.6);
  // Planned Battery SoC %
  if (sched.length === hours.length) {
    drawLine(ctx, sched.map((s, i) => [xAt(i), ySoc(s.plannedSocPercent)]), '#a78bfa', 2.2, [5, 4]);
  }

  // X-axis hour labels
  ctx.fillStyle = '#94a3b8';
  ctx.font = '11px sans-serif';
  hours.forEach((pt, i) => {
    if (i % 3 === 0) {
      ctx.fillText(pt.label, xAt(i) - 14, h - 8);
    }
  });
}

function drawLine(ctx, points, color, width, dash = []) {
  if (points.length === 0) return;
  ctx.save();
  ctx.strokeStyle = color;
  ctx.lineWidth = width;
  ctx.setLineDash(dash);
  ctx.beginPath();
  points.forEach(([x, y], idx) => {
    if (idx === 0) ctx.moveTo(x, y);
    else ctx.lineTo(x, y);
  });
  ctx.stroke();
  ctx.restore();
}

async function askAdvisor(question) {
  const box = $('advisor-messages');
  const userMsg = document.createElement('div');
  userMsg.className = 'msg user';
  userMsg.textContent = question;
  box.appendChild(userMsg);

  try {
    const res = await apiPost('/api/advisor/ask', { question });
    const botMsg = document.createElement('div');
    botMsg.className = 'msg bot';
    botMsg.textContent = (res.answer || '').replaceAll('**', '');
    box.appendChild(botMsg);
    box.scrollTop = box.scrollHeight;
  } catch (err) {
    console.error(err);
  }
}

function bindEvents() {
  $('autopilot-toggle').addEventListener('change', async (e) => {
    renderState(await apiPost('/api/simulation/config', { autopilot: e.target.checked }));
    refreshAll();
  });

  $('autotick-toggle').addEventListener('change', async (e) => {
    renderState(await apiPost('/api/simulation/config', { autoTickEnabled: e.target.checked }));
  });

  $('weather-select').addEventListener('change', async (e) => {
    await apiPost('/api/simulation/config', { weather: e.target.value });
    refreshAll();
  });

  $('cpp-toggle').addEventListener('change', async (e) => {
    await apiPost('/api/simulation/config', { criticalPeak: e.target.checked });
    refreshAll();
  });

  $('btn-step-1h').addEventListener('click', async () => {
    await apiPost('/api/simulation/fast-forward', { hours: 1, stepMinutes: 15 });
    refreshAll();
  });

  $('btn-step-6h').addEventListener('click', async () => {
    await apiPost('/api/simulation/fast-forward', { hours: 6, stepMinutes: 60 });
    refreshAll();
  });

  $('btn-spike-demo').addEventListener('click', async () => {
    await apiPost('/api/simulation/demo-spike');
    refreshAll();
  });

  $('btn-reset').addEventListener('click', async () => {
    await apiPost('/api/simulation/reset', { weather: 'PARTLY_CLOUDY', startHour: 18 });
    refreshAll();
  });

  document.querySelectorAll('[data-bat-mode]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      await apiPost('/api/battery/mode', { mode: btn.dataset.batMode });
      refreshAll();
    });
  });

  $('advisor-form').addEventListener('submit', (e) => {
    e.preventDefault();
    const input = $('advisor-input');
    const q = input.value.trim();
    if (!q) return;
    input.value = '';
    askAdvisor(q);
  });

  document.querySelectorAll('.chip').forEach((chip) => {
    chip.addEventListener('click', () => askAdvisor(chip.dataset.q));
  });
}

function fmt(v) { return Number(v || 0).toFixed(2); }
function fmt1(v) { return Number(v || 0).toFixed(1); }
function fmt2(v) { return Number(v || 0).toFixed(2); }
function fmt3(v) { return Number(v || 0).toFixed(3); }

function escapeHtml(s) {
  return String(s || '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;');
}

bindEvents();
refreshAll();
setInterval(refreshAll, 3000);
