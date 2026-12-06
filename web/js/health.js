/**
 * ThoughtDrop Health Hub (Web Studio)
 * Graphical Vitals Dashboard (Blood Sugar & BP SVG Charts), Multimodal Lab/Rx Analyzer,
 * Date-by-Date Timeline, and One-Tap Doctor Call Summary.
 */

import { analyzeHealthDocument } from './ai.js';
import {
  saveHealthEntry,
  deleteHealthEntry,
  onHealthEntriesChanged,
  isHealthProUnlocked,
  setHealthProUnlocked
} from './db.js';

let allHealthEntries = [];
let activeHealthFilter = 'all';
let activeChartRange = '30d'; // '7d' | '30d' | 'all'
let pendingDraft = null;
let pendingAttachmentPreview = null;
let pendingFile = null;

function esc(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function classifySugar(mgDl, context) {
  if (!mgDl) return 'normal';
  const isPost = (context || '').toLowerCase().includes('post');
  if (mgDl < 70) return 'low';
  if (isPost) {
    if (mgDl <= 140) return 'normal';
    if (mgDl <= 180) return 'borderline';
    return 'high';
  }
  if (mgDl <= 100) return 'normal';
  if (mgDl <= 125) return 'borderline';
  return 'high';
}

function classifyBp(sys, dia) {
  if (!sys || !dia) return 'normal';
  if (sys < 90 || dia < 60) return 'low';
  if (sys < 120 && dia < 80) return 'normal';
  if (sys < 130 && dia < 80) return 'borderline';
  return 'high';
}

function fileToBase64(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const res = String(reader.result || '');
      const idx = res.indexOf(',');
      resolve(idx >= 0 ? res.slice(idx + 1) : res);
    };
    reader.onerror = reject;
    reader.readAsDataURL(file);
  });
}

async function makeCompressedThumbnail(file) {
  if (!file || !file.type.startsWith('image/')) return null;
  return new Promise((resolve) => {
    const img = new Image();
    const url = URL.createObjectURL(file);
    img.onload = () => {
      const maxW = 480;
      const scale = Math.min(1, maxW / img.width);
      const canvas = document.createElement('canvas');
      canvas.width = Math.round(img.width * scale);
      canvas.height = Math.round(img.height * scale);
      const ctx = canvas.getContext('2d');
      ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
      URL.revokeObjectURL(url);
      resolve(canvas.toDataURL('image/jpeg', 0.65));
    };
    img.onerror = () => {
      URL.revokeObjectURL(url);
      resolve(null);
    };
    img.src = url;
  });
}

function filterByRange(entries) {
  if (activeChartRange === 'all') return entries;
  const days = activeChartRange === '7d' ? 7 : 30;
  const cutoff = Date.now() - days * 86400000;
  return entries.filter(e => (e.recordedAt || 0) >= cutoff);
}

function renderSugarChartSvg(entries) {
  const points = filterByRange(entries)
    .filter(e => Number.isFinite(Number(e.sugarMgDl)) && Number(e.sugarMgDl) > 0)
    .slice()
    .sort((a, b) => (a.recordedAt || 0) - (b.recordedAt || 0));

  if (points.length === 0) {
    return `<div class="health-chart-empty">No blood sugar readings yet. Snap your glucometer or type <em>"Fasting sugar 112"</em> above.</div>`;
  }

  const W = 560, H = 200, padL = 42, padR = 18, padT = 18, padB = 30;
  const plotW = W - padL - padR;
  const plotH = H - padT - padB;
  const vals = points.map(p => Number(p.sugarMgDl));
  const minV = Math.max(40, Math.min(60, ...vals) - 10);
  const maxV = Math.max(180, ...vals) + 15;
  const yOf = v => padT + plotH - ((v - minV) / (maxV - minV)) * plotH;
  const xOf = i => points.length === 1 ? padL + plotW / 2 : padL + (i / (points.length - 1)) * plotW;

  // Target zone band 70..140 mg/dL
  const bandTop = yOf(Math.min(maxV, 140));
  const bandBot = yOf(Math.max(minV, 70));

  const linePath = points.map((p, i) => `${i === 0 ? 'M' : 'L'}${xOf(i).toFixed(1)},${yOf(Number(p.sugarMgDl)).toFixed(1)}`).join(' ');
  const areaPath = `${linePath} L${xOf(points.length - 1).toFixed(1)},${(padT + plotH).toFixed(1)} L${xOf(0).toFixed(1)},${(padT + plotH).toFixed(1)} Z`;

  const gridVals = [70, 100, 140, 180, 220].filter(v => v >= minV && v <= maxV);

  return `
    <svg viewBox="0 0 ${W} ${H}" class="health-svg-chart" role="img" aria-label="Blood Sugar Trend">
      <defs>
        <linearGradient id="sugarAreaGrad" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="#38BDF8" stop-opacity="0.34"/>
          <stop offset="100%" stop-color="#38BDF8" stop-opacity="0.02"/>
        </linearGradient>
      </defs>
      <rect x="${padL}" y="${bandTop}" width="${plotW}" height="${Math.max(2, bandBot - bandTop)}" fill="rgba(16, 185, 129, 0.10)" rx="4"/>
      <text x="${padL + 6}" y="${bandTop + 12}" fill="rgba(52, 211, 153, 0.8)" font-size="9.5" font-weight="600">Target 70–140</text>
      ${gridVals.map(v => `
        <line x1="${padL}" y1="${yOf(v)}" x2="${W - padR}" y2="${yOf(v)}" stroke="rgba(255,255,255,0.07)" stroke-dasharray="3,3"/>
        <text x="${padL - 6}" y="${yOf(v) + 3}" text-anchor="end" fill="rgba(255,255,255,0.45)" font-size="9.5">${v}</text>
      `).join('')}
      ${points.length > 1 ? `<path d="${areaPath}" fill="url(#sugarAreaGrad)"/>` : ''}
      ${points.length > 1 ? `<path d="${linePath}" fill="none" stroke="#38BDF8" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>` : ''}
      ${points.map((p, i) => {
        const cx = xOf(i);
        const cy = yOf(Number(p.sugarMgDl));
        const isPost = (p.sugarContext || '').toLowerCase().includes('post');
        const dotColor = isPost ? '#F59E0B' : '#38BDF8';
        const label = (p.dateStr || '').slice(5);
        return `
          <g class="chart-point-group">
            <circle cx="${cx}" cy="${cy}" r="5" fill="${dotColor}" stroke="#0F172A" stroke-width="2">
              <title>${esc(p.dateStr)} (${esc(p.sugarContext || 'Reading')}): ${p.sugarMgDl} mg/dL</title>
            </circle>
            <text x="${cx}" y="${cy - 9}" text-anchor="middle" fill="rgba(255,255,255,0.85)" font-size="9.5" font-weight="600">${p.sugarMgDl}</text>
            ${(i === 0 || i === points.length - 1 || points.length <= 7 || i % Math.ceil(points.length / 5) === 0)
              ? `<text x="${cx}" y="${H - 8}" text-anchor="middle" fill="rgba(255,255,255,0.45)" font-size="9">${esc(label)}</text>` : ''}
          </g>
        `;
      }).join('')}
    </svg>
  `;
}

function renderBpChartSvg(entries) {
  const points = filterByRange(entries)
    .filter(e => Number.isFinite(Number(e.systolic)) && Number.isFinite(Number(e.diastolic)) && Number(e.systolic) > 0)
    .slice()
    .sort((a, b) => (a.recordedAt || 0) - (b.recordedAt || 0));

  if (points.length === 0) {
    return `<div class="health-chart-empty">No blood pressure readings yet. Snap your BP monitor or type <em>"BP 122/78 pulse 72"</em>.</div>`;
  }

  const W = 560, H = 200, padL = 42, padR = 18, padT = 18, padB = 30;
  const plotW = W - padL - padR;
  const plotH = H - padT - padB;
  const allVals = points.flatMap(p => [Number(p.systolic), Number(p.diastolic)]);
  const minV = Math.max(40, Math.min(55, ...allVals) - 10);
  const maxV = Math.max(150, ...allVals) + 12;
  const yOf = v => padT + plotH - ((v - minV) / (maxV - minV)) * plotH;
  const xOf = i => points.length === 1 ? padL + plotW / 2 : padL + (i / (points.length - 1)) * plotW;

  const sysPath = points.map((p, i) => `${i === 0 ? 'M' : 'L'}${xOf(i).toFixed(1)},${yOf(Number(p.systolic)).toFixed(1)}`).join(' ');
  const diaPath = points.map((p, i) => `${i === 0 ? 'M' : 'L'}${xOf(i).toFixed(1)},${yOf(Number(p.diastolic)).toFixed(1)}`).join(' ');
  const gridVals = [60, 80, 100, 120, 140, 160].filter(v => v >= minV && v <= maxV);

  return `
    <svg viewBox="0 0 ${W} ${H}" class="health-svg-chart" role="img" aria-label="Blood Pressure Trend">
      <line x1="${padL}" y1="${yOf(120)}" x2="${W - padR}" y2="${yOf(120)}" stroke="rgba(16,185,129,0.35)" stroke-dasharray="4,3"/>
      <line x1="${padL}" y1="${yOf(80)}" x2="${W - padR}" y2="${yOf(80)}" stroke="rgba(16,185,129,0.35)" stroke-dasharray="4,3"/>
      ${gridVals.map(v => `
        <line x1="${padL}" y1="${yOf(v)}" x2="${W - padR}" y2="${yOf(v)}" stroke="rgba(255,255,255,0.06)" stroke-dasharray="3,3"/>
        <text x="${padL - 6}" y="${yOf(v) + 3}" text-anchor="end" fill="rgba(255,255,255,0.45)" font-size="9.5">${v}</text>
      `).join('')}
      ${points.map((p, i) => `
        <line x1="${xOf(i)}" y1="${yOf(Number(p.systolic))}" x2="${xOf(i)}" y2="${yOf(Number(p.diastolic))}" stroke="rgba(251,113,133,0.28)" stroke-width="5" stroke-linecap="round"/>
      `).join('')}
      ${points.length > 1 ? `<path d="${sysPath}" fill="none" stroke="#FB7185" stroke-width="2.4" stroke-linecap="round"/>` : ''}
      ${points.length > 1 ? `<path d="${diaPath}" fill="none" stroke="#A78BFA" stroke-width="2.4" stroke-linecap="round"/>` : ''}
      ${points.map((p, i) => {
        const cx = xOf(i);
        const yS = yOf(Number(p.systolic));
        const yD = yOf(Number(p.diastolic));
        const label = (p.dateStr || '').slice(5);
        return `
          <g>
            <circle cx="${cx}" cy="${yS}" r="4.5" fill="#FB7185" stroke="#0F172A" stroke-width="1.8">
              <title>${esc(p.dateStr)}: ${p.systolic}/${p.diastolic} mmHg${p.pulse ? ` • Pulse ${p.pulse}` : ''}</title>
            </circle>
            <circle cx="${cx}" cy="${yD}" r="4.5" fill="#A78BFA" stroke="#0F172A" stroke-width="1.8"/>
            <text x="${cx}" y="${yS - 8}" text-anchor="middle" fill="#FDA4AF" font-size="9" font-weight="600">${p.systolic}/${p.diastolic}</text>
            ${(i === 0 || i === points.length - 1 || points.length <= 7 || i % Math.ceil(points.length / 5) === 0)
              ? `<text x="${cx}" y="${H - 8}" text-anchor="middle" fill="rgba(255,255,255,0.45)" font-size="9">${esc(label)}</text>` : ''}
          </g>
        `;
      }).join('')}
    </svg>
  `;
}

function buildDoctorCallSummary(entries) {
  const sugars = entries.filter(e => e.sugarMgDl).slice(0, 7);
  const bps = entries.filter(e => e.systolic && e.diastolic).slice(0, 5);
  const hba1cEntry = entries.find(e => e.hba1c);
  const rxEntries = entries.filter(e => Array.isArray(e.medicines) && e.medicines.length > 0);
  const latestMeds = rxEntries.length > 0 ? rxEntries[0].medicines : [];

  const lines = ['🩺 THOUGHTDROP HEALTH SUMMARY (For Doctor Consultation)', ''];
  if (sugars.length > 0) {
    const avg = Math.round(sugars.reduce((s, e) => s + Number(e.sugarMgDl), 0) / sugars.length);
    lines.push(`🩸 Recent Blood Sugar (Last ${sugars.length} checks, Avg ${avg} mg/dL):`);
    sugars.forEach(s => lines.push(`  • ${s.dateStr} (${s.sugarContext || 'Check'}): ${s.sugarMgDl} mg/dL`));
    lines.push('');
  }
  if (bps.length > 0) {
    lines.push(`💓 Recent Blood Pressure:`);
    bps.forEach(b => lines.push(`  • ${b.dateStr}: ${b.systolic}/${b.diastolic} mmHg${b.pulse ? ` (Pulse ${b.pulse})` : ''}`));
    lines.push('');
  }
  if (hba1cEntry) {
    lines.push(`🧪 Latest HbA1c: ${hba1cEntry.hba1c}% (${hba1cEntry.dateStr})`);
    lines.push('');
  }
  if (latestMeds.length > 0) {
    lines.push(`💊 Current Medications (${rxEntries[0].dateStr}):`);
    latestMeds.forEach(m => lines.push(`  • ${m.name} ${m.dosage || ''} — ${m.frequency || ''}`));
  }
  return lines.join('\n');
}

function renderHealthDashboard() {
  const container = document.getElementById('health-dashboard-root');
  if (!container) return;

  // Update tab badge count
  const badge = document.getElementById('tab-count-health');
  if (badge) badge.textContent = `(${allHealthEntries.length})`;

  if (!isHealthProUnlocked()) {
    container.innerHTML = `
      <div class="health-pro-lock-card">
        <div class="health-pro-badge">✦ THOUGHTDROP PRO</div>
        <h3>Graphical Health &amp; Vitals Hub</h3>
        <p>Track Blood Sugar, Blood Pressure, Lab PDFs, and Doctor Prescriptions with AI extraction and visual trend charts.</p>
        <button class="btn-amber" id="unlock-health-pro-btn">Unlock Health Pro</button>
      </div>
    `;
    document.getElementById('unlock-health-pro-btn')?.addEventListener('click', () => {
      setHealthProUnlocked(true);
      renderHealthDashboard();
    });
    return;
  }

  const latestSugar = allHealthEntries.find(e => e.sugarMgDl);
  const prevSugar = allHealthEntries.filter(e => e.sugarMgDl)[1];
  const sugarDelta = latestSugar && prevSugar ? Number(latestSugar.sugarMgDl) - Number(prevSugar.sugarMgDl) : null;
  const sugarStatus = latestSugar ? classifySugar(latestSugar.sugarMgDl, latestSugar.sugarContext) : 'normal';

  const latestBp = allHealthEntries.find(e => e.systolic && e.diastolic);
  const bpStatus = latestBp ? classifyBp(latestBp.systolic, latestBp.diastolic) : 'normal';

  const latestHba1c = allHealthEntries.find(e => e.hba1c);
  const latestWeight = allHealthEntries.find(e => e.weightKg);
  const latestRx = allHealthEntries.find(e => Array.isArray(e.medicines) && e.medicines.length > 0);
  const activeMeds = latestRx ? latestRx.medicines : [];

  const filteredEntries = allHealthEntries.filter(e => {
    if (activeHealthFilter === 'all') return true;
    if (activeHealthFilter === 'sugar') return e.entryType === 'sugar' || Boolean(e.sugarMgDl);
    if (activeHealthFilter === 'bp') return e.entryType === 'bp' || Boolean(e.systolic);
    if (activeHealthFilter === 'lab') return e.entryType === 'lab';
    if (activeHealthFilter === 'prescription') return e.entryType === 'prescription' || (Array.isArray(e.medicines) && e.medicines.length > 0);
    return true;
  });

  container.innerHTML = `
    <!-- Header + Doctor Call Summary -->
    <div class="health-header-row">
      <div>
        <div class="health-title-row">
          <h2 class="dates-section-title">🩺 Health Vitals &amp; Medical History</h2>
          <span class="health-pro-pill">PRO ACTIVE</span>
        </div>
        <p class="dates-section-subtitle">
          Snap your glucometer or BP monitor, or drop a Lab PDF / Doctor Prescription — AI plots your trends and builds your single-glance history.
        </p>
      </div>
      <button class="btn-amber" id="copy-doctor-brief-btn" title="Copy single-glance summary for your doctor call">
        📋 Doctor Call Brief
      </button>
    </div>

    <!-- Capture Bar -->
    <div class="health-capture-card">
      <input type="file" id="health-file-input" accept="image/*,application/pdf" style="display:none;">
      <div class="health-capture-controls">
        <button class="health-upload-btn" id="health-upload-btn" type="button">
          📎 Upload Photo / Lab PDF
        </button>
        <input type="text" id="health-quick-input" class="health-quick-input"
          placeholder="Or type quick reading: e.g. Fasting sugar 114, BP 122/78 pulse 72..." autocomplete="off">
        <button class="tap-orb-btn" id="health-analyze-btn" type="button" style="padding: 10px 18px; font-size: 12.5px;">
          ✦ Analyze &amp; Log
        </button>
      </div>
      <div id="health-selected-file-chip" class="health-file-chip" style="display: ${pendingFile ? 'inline-flex' : 'none'};">
        <span>📄 ${esc(pendingFile?.name || '')}</span>
        <button type="button" id="health-clear-file-btn">✕</button>
      </div>
    </div>

    <!-- Editable AI Draft Preview -->
    ${pendingDraft ? renderDraftEditor(pendingDraft) : ''}

    <!-- 4 At-a-Glance KPI Cards -->
    <div class="health-kpi-grid">
      <div class="health-kpi-card">
        <div class="health-kpi-label">🩸 Latest Blood Sugar</div>
        <div class="health-kpi-value">
          ${latestSugar ? `${latestSugar.sugarMgDl} <span class="health-unit">mg/dL</span>` : '—'}
        </div>
        <div class="health-kpi-meta">
          ${latestSugar
            ? `<span class="health-status-dot status-${sugarStatus}"></span> ${esc(latestSugar.sugarContext || 'Check')} · ${esc(latestSugar.dateStr)}${sugarDelta !== null ? ` (${sugarDelta >= 0 ? '+' : ''}${sugarDelta})` : ''}`
            : 'No readings yet'}
        </div>
      </div>

      <div class="health-kpi-card">
        <div class="health-kpi-label">💓 Blood Pressure</div>
        <div class="health-kpi-value">
          ${latestBp ? `${latestBp.systolic}/${latestBp.diastolic} <span class="health-unit">mmHg</span>` : '—'}
        </div>
        <div class="health-kpi-meta">
          ${latestBp
            ? `<span class="health-status-dot status-${bpStatus}"></span> ${latestBp.pulse ? `Pulse ${latestBp.pulse} bpm · ` : ''}${esc(latestBp.dateStr)}`
            : 'No readings yet'}
        </div>
      </div>

      <div class="health-kpi-card">
        <div class="health-kpi-label">🧪 HbA1c / Weight</div>
        <div class="health-kpi-value">
          ${latestHba1c ? `${latestHba1c.hba1c}%` : (latestWeight ? `${latestWeight.weightKg} kg` : '—')}
        </div>
        <div class="health-kpi-meta">
          ${latestHba1c ? `HbA1c on ${esc(latestHba1c.dateStr)}` : (latestWeight ? `Weight on ${esc(latestWeight.dateStr)}` : 'Upload lab report')}
        </div>
      </div>

      <div class="health-kpi-card">
        <div class="health-kpi-label">💊 Active Medicines (${activeMeds.length})</div>
        <div class="health-meds-preview">
          ${activeMeds.length > 0
            ? activeMeds.slice(0, 2).map(m => `<div class="health-med-mini">${esc(m.name)} <span style="opacity:.7">${esc(m.dosage)}</span></div>`).join('')
            : '<div class="health-kpi-meta">Upload Rx to track meds</div>'}
        </div>
      </div>
    </div>

    <!-- Graphical Charts Row -->
    <div class="health-charts-header">
      <span class="health-charts-heading">📈 Visual Vitals Trends</span>
      <div class="health-range-pills">
        ${['7d', '30d', 'all'].map(r => `
          <button class="pill-btn ${activeChartRange === r ? 'active' : ''}" data-health-range="${r}">
            ${r === 'all' ? 'All Time' : r.toUpperCase()}
          </button>
        `).join('')}
      </div>
    </div>

    <div class="health-charts-grid">
      <div class="health-chart-card">
        <div class="health-chart-title-row">
          <span>🩸 Blood Sugar Trend (mg/dL)</span>
          <span class="health-legend">
            <span class="legend-dot" style="background:#38BDF8"></span> Fasting
            <span class="legend-dot" style="background:#F59E0B; margin-left:8px;"></span> Post-Meal
          </span>
        </div>
        ${renderSugarChartSvg(allHealthEntries)}
      </div>

      <div class="health-chart-card">
        <div class="health-chart-title-row">
          <span>💓 Blood Pressure Trend (mmHg)</span>
          <span class="health-legend">
            <span class="legend-dot" style="background:#FB7185"></span> Systolic
            <span class="legend-dot" style="background:#A78BFA; margin-left:8px;"></span> Diastolic
          </span>
        </div>
        ${renderBpChartSvg(allHealthEntries)}
      </div>
    </div>

    <!-- Date-by-Date Timeline -->
    <div class="health-timeline-header">
      <h3>🗓️ Date-by-Date Health History</h3>
      <div class="health-filter-pills">
        ${[
          ['all', 'All'],
          ['sugar', '🩸 Sugar'],
          ['bp', '💓 BP'],
          ['lab', '🧪 Labs'],
          ['prescription', '💊 Prescriptions']
        ].map(([k, label]) => `
          <button class="pill-btn ${activeHealthFilter === k ? 'active' : ''}" data-health-filter="${k}">${label}</button>
        `).join('')}
      </div>
    </div>

    <div class="health-timeline-list">
      ${filteredEntries.length === 0
        ? `<div class="empty-state" style="padding: 36px;"><p>No health records in this filter yet.</p></div>`
        : filteredEntries.map(renderTimelineCard).join('')}
    </div>
  `;

  bindHealthDomEvents();
}

function renderDraftEditor(draft) {
  return `
    <div class="health-draft-card">
      <div class="health-draft-header">
        <strong>✦ AI Extracted Preview — Verify &amp; Save</strong>
        <button type="button" id="draft-cancel-btn" class="health-draft-close">✕</button>
      </div>
      <div class="health-draft-grid">
        ${pendingAttachmentPreview ? `<img src="${pendingAttachmentPreview}" class="health-draft-thumb" alt="Attachment preview">` : ''}
        <div class="health-draft-fields">
          <div class="health-field-row">
            <label>Title <input type="text" id="draft-title" value="${esc(draft.title)}"></label>
            <label>Date <input type="date" id="draft-date" value="${esc(draft.dateStr)}"></label>
            <label>Type
              <select id="draft-type">
                ${['sugar', 'bp', 'lab', 'prescription', 'vitals'].map(t => `<option value="${t}" ${draft.entryType === t ? 'selected' : ''}>${t.toUpperCase()}</option>`).join('')}
              </select>
            </label>
          </div>
          <div class="health-field-row">
            <label>Sugar (mg/dL) <input type="number" id="draft-sugar" value="${draft.sugarMgDl ?? ''}"></label>
            <label>Context
              <select id="draft-sugar-ctx">
                <option value="">—</option>
                ${['Fasting', 'Post-Meal', 'Random'].map(c => `<option value="${c}" ${draft.sugarContext === c ? 'selected' : ''}>${c}</option>`).join('')}
              </select>
            </label>
            <label>Systolic <input type="number" id="draft-sys" value="${draft.systolic ?? ''}"></label>
            <label>Diastolic <input type="number" id="draft-dia" value="${draft.diastolic ?? ''}"></label>
            <label>Pulse <input type="number" id="draft-pulse" value="${draft.pulse ?? ''}"></label>
          </div>
          <div class="health-field-row">
            <label>HbA1c (%) <input type="number" step="0.1" id="draft-hba1c" value="${draft.hba1c ?? ''}"></label>
            <label>Doctor / Lab <input type="text" id="draft-provider" value="${esc(draft.providerName)}"></label>
          </div>
          <label class="health-summary-label">Summary
            <textarea id="draft-summary" rows="2">${esc(draft.summary)}</textarea>
          </label>
        </div>
      </div>
      <div class="health-draft-actions">
        <button type="button" class="tap-orb-btn" id="draft-save-btn">✓ Save to Health History</button>
      </div>
    </div>
  `;
}

function renderTimelineCard(e) {
  const icons = { sugar: '🩸', bp: '💓', lab: '🧪', prescription: '💊', vitals: '🩺' };
  const icon = icons[e.entryType] || '🩺';
  const biomarkers = Array.isArray(e.biomarkers) ? e.biomarkers : [];
  const meds = Array.isArray(e.medicines) ? e.medicines : [];

  return `
    <article class="health-timeline-card">
      <div class="health-tl-top">
        <div class="health-tl-title-wrap">
          <span class="health-tl-icon">${icon}</span>
          <div>
            <div class="health-tl-title">${esc(e.title)}</div>
            <div class="health-tl-date">${esc(e.dateStr)} ${e.timeStr ? `· ${esc(e.timeStr)}` : ''} ${e.providerName ? `· ${esc(e.providerName)}` : ''}</div>
          </div>
        </div>
        <div class="health-tl-badges">
          ${e.sugarMgDl ? `<span class="health-metric-chip">${e.sugarMgDl} mg/dL (${esc(e.sugarContext || 'Sugar')})</span>` : ''}
          ${e.systolic && e.diastolic ? `<span class="health-metric-chip">${e.systolic}/${e.diastolic} mmHg</span>` : ''}
          ${e.hba1c ? `<span class="health-metric-chip">HbA1c ${e.hba1c}%</span>` : ''}
          <span class="health-status-pill status-${esc(e.status || 'normal')}">${esc((e.status || 'normal').toUpperCase())}</span>
          <button type="button" class="health-del-btn" data-delete-health="${esc(e.id)}" title="Delete entry">🗑</button>
        </div>
      </div>
      ${e.summary ? `<p class="health-tl-summary">${esc(e.summary)}</p>` : ''}
      ${biomarkers.length > 0 ? `
        <div class="health-biomarkers-row">
          ${biomarkers.map(b => `
            <span class="biomarker-chip status-${esc(b.status || 'normal')}">
              <strong>${esc(b.name)}:</strong> ${esc(b.value)} ${esc(b.unit || '')}
            </span>
          `).join('')}
        </div>
      ` : ''}
      ${meds.length > 0 ? `
        <div class="health-meds-row">
          ${meds.map(m => `
            <span class="med-pill">💊 ${esc(m.name)} ${esc(m.dosage || '')} · ${esc(m.frequency || '')}</span>
          `).join('')}
        </div>
      ` : ''}
      ${e.attachmentPreview ? `<img src="${e.attachmentPreview}" class="health-tl-thumb" alt="Report attachment">` : ''}
    </article>
  `;
}

function bindHealthDomEvents() {
  document.getElementById('health-upload-btn')?.addEventListener('click', () => {
    document.getElementById('health-file-input')?.click();
  });

  document.getElementById('health-file-input')?.addEventListener('change', (ev) => {
    const file = ev.target.files?.[0];
    if (file) {
      pendingFile = file;
      const chip = document.getElementById('health-selected-file-chip');
      if (chip) {
        chip.style.display = 'inline-flex';
        chip.querySelector('span').textContent = `📄 ${file.name}`;
      }
    }
  });

  document.getElementById('health-clear-file-btn')?.addEventListener('click', () => {
    pendingFile = null;
    pendingAttachmentPreview = null;
    const inp = document.getElementById('health-file-input');
    if (inp) inp.value = '';
    const chip = document.getElementById('health-selected-file-chip');
    if (chip) chip.style.display = 'none';
  });

  document.getElementById('health-analyze-btn')?.addEventListener('click', async () => {
    const btn = document.getElementById('health-analyze-btn');
    const textInput = document.getElementById('health-quick-input')?.value?.trim() || '';
    if (!pendingFile && !textInput) {
      alert('Please upload a photo/PDF or type a quick reading (e.g. "Fasting sugar 114").');
      return;
    }
    btn.disabled = true;
    btn.textContent = 'Analyzing…';
    try {
      let fileBase64 = null;
      let mimeType = null;
      if (pendingFile) {
        fileBase64 = await fileToBase64(pendingFile);
        mimeType = pendingFile.type || 'application/pdf';
        pendingAttachmentPreview = await makeCompressedThumbnail(pendingFile);
      }
      pendingDraft = await analyzeHealthDocument({ fileBase64, mimeType, textInput });
      renderHealthDashboard();
    } catch (err) {
      alert(`Analysis failed: ${err.message}`);
    } finally {
      if (btn) {
        btn.disabled = false;
        btn.textContent = '✦ Analyze & Log';
      }
    }
  });

  document.getElementById('draft-cancel-btn')?.addEventListener('click', () => {
    pendingDraft = null;
    pendingAttachmentPreview = null;
    pendingFile = null;
    renderHealthDashboard();
  });

  document.getElementById('draft-save-btn')?.addEventListener('click', async () => {
    if (!pendingDraft) return;
    const sugarVal = Number(document.getElementById('draft-sugar')?.value);
    const sysVal = Number(document.getElementById('draft-sys')?.value);
    const diaVal = Number(document.getElementById('draft-dia')?.value);
    const pulseVal = Number(document.getElementById('draft-pulse')?.value);
    const hba1cVal = Number(document.getElementById('draft-hba1c')?.value);
    const dateStr = document.getElementById('draft-date')?.value || pendingDraft.dateStr;

    const entry = {
      ...pendingDraft,
      title: document.getElementById('draft-title')?.value?.trim() || pendingDraft.title,
      dateStr,
      entryType: document.getElementById('draft-type')?.value || pendingDraft.entryType,
      sugarMgDl: sugarVal > 0 ? sugarVal : null,
      sugarContext: document.getElementById('draft-sugar-ctx')?.value || null,
      systolic: sysVal > 0 ? sysVal : null,
      diastolic: diaVal > 0 ? diaVal : null,
      pulse: pulseVal > 0 ? pulseVal : null,
      hba1c: hba1cVal > 0 ? hba1cVal : null,
      providerName: document.getElementById('draft-provider')?.value?.trim() || '',
      summary: document.getElementById('draft-summary')?.value?.trim() || '',
      attachmentPreview: pendingAttachmentPreview || null,
      attachmentName: pendingFile?.name || null,
      recordedAt: new Date(`${dateStr}T${pendingDraft.timeStr || '09:00'}:00`).getTime() || Date.now()
    };

    await saveHealthEntry(entry);
    pendingDraft = null;
    pendingAttachmentPreview = null;
    pendingFile = null;
    renderHealthDashboard();
  });

  document.getElementById('copy-doctor-brief-btn')?.addEventListener('click', async () => {
    const brief = buildDoctorCallSummary(allHealthEntries);
    try {
      await navigator.clipboard.writeText(brief);
      const btn = document.getElementById('copy-doctor-brief-btn');
      if (btn) {
        btn.textContent = '✓ Copied Brief!';
        setTimeout(() => { btn.textContent = '📋 Doctor Call Brief'; }, 2200);
      }
    } catch (_) {
      alert(brief);
    }
  });

  document.querySelectorAll('[data-health-range]').forEach(btn => {
    btn.addEventListener('click', () => {
      activeChartRange = btn.dataset.healthRange;
      renderHealthDashboard();
    });
  });

  document.querySelectorAll('[data-health-filter]').forEach(btn => {
    btn.addEventListener('click', () => {
      activeHealthFilter = btn.dataset.healthFilter;
      renderHealthDashboard();
    });
  });

  document.querySelectorAll('[data-delete-health]').forEach(btn => {
    btn.addEventListener('click', async () => {
      const id = btn.dataset.deleteHealth;
      if (confirm('Delete this health record?')) {
        await deleteHealthEntry(id);
      }
    });
  });
}

export function initHealthModule() {
  onHealthEntriesChanged((entries) => {
    allHealthEntries = Array.isArray(entries) ? entries : [];
    renderHealthDashboard();
  });
}
