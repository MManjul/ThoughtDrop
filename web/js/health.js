/**
 * ThoughtDrop Health Hub (Web Studio)
 * Adaptive Graphical Vitals Dashboard:
 * - Diabetes Panel: Separate Fasting vs PP (Post-Meal) dual-line SVG + HbA1c Gauge
 * - Blood Pressure Panel: Systolic vs Diastolic dual-line + range bars
 * - Dynamic AI Condition Groups (Lipids, Thyroid, Kidney/Liver, Vitamins, etc.) with visual range bars
 * - Multimodal PDF & Photo Analyzer + Date-by-Date Timeline + Doctor Call Brief
 */

import { analyzeHealthDocument, generateHealthRangeReport, answerHealthQuestion, getPreferredLanguage } from './ai.js';
import { exportHealthReportPdf } from './pdf.js';
import {
  saveHealthEntry,
  deleteHealthEntry,
  onHealthEntriesChanged,
  isHealthProUnlocked,
  setHealthProUnlocked
} from './db.js';
import { requirePro, openProUpgradeModal } from './pro.js';

let allHealthEntries = [];
let activeHealthFilter = 'all';
let activeChartRange = '30d'; // '7d' | '30d' | 'all'
let pendingDrafts = [];
let pendingFiles = []; // Array of File objects (supports multiple PDFs & photos)
let reportOpen = false;
let reportStart = new Date(Date.now() - 30 * 86400000).toISOString().slice(0, 10);
let reportEnd = new Date().toISOString().slice(0, 10);
let reportLoading = false;
let reportResult = null; // { startDate, endDate, stats, narrative, entries }
let askQuestionText = '';
let askLoading = false;
let askResult = null; // { question, answer, speakableText }
let isSpeakingAnswer = false;
let isListeningQuestion = false;

const SPEECH_LOCALE_MAP = {
  auto: 'en-IN', en: 'en-IN', hi: 'hi-IN', ta: 'ta-IN', te: 'te-IN',
  kn: 'kn-IN', ml: 'ml-IN', mr: 'mr-IN', bn: 'bn-IN', gu: 'gu-IN', pa: 'pa-IN'
};

function stopHealthSpeech() {
  try {
    if ('speechSynthesis' in window) window.speechSynthesis.cancel();
  } catch (_) {}
  isSpeakingAnswer = false;
}

function speakHealthAnswer(text) {
  if (!text || !('speechSynthesis' in window)) return;
  try {
    window.speechSynthesis.cancel();
    const utter = new SpeechSynthesisUtterance(text);
    const pref = getPreferredLanguage();
    utter.lang = SPEECH_LOCALE_MAP[pref] || 'en-IN';
    utter.rate = 0.98;
    utter.onend = () => {
      isSpeakingAnswer = false;
      const btn = document.getElementById('health-speak-toggle-btn');
      if (btn) btn.textContent = '🔊 Speak Answer';
    };
    utter.onerror = () => {
      isSpeakingAnswer = false;
    };
    isSpeakingAnswer = true;
    window.speechSynthesis.speak(utter);
  } catch (_) {
    isSpeakingAnswer = false;
  }
}

function buildCompactHealthContext(entries) {
  if (!entries || entries.length === 0) return 'No health records logged yet.';
  const sorted = [...entries].sort((a, b) => (b.recordedAt || 0) - (a.recordedAt || 0));
  const lines = sorted.slice(0, 25).map(e => {
    const parts = [`${e.dateStr || ''} [${e.entryType || 'vitals'}] ${e.title || ''}`];
    if (e.fastingMgDl) parts.push(`Fasting:${e.fastingMgDl}`);
    if (e.ppMgDl) parts.push(`PP:${e.ppMgDl}`);
    if (e.sugarMgDl && !e.fastingMgDl && !e.ppMgDl) parts.push(`Sugar:${e.sugarMgDl}(${e.sugarContext || ''})`);
    if (e.hba1c) parts.push(`HbA1c:${e.hba1c}%`);
    if (e.systolic && e.diastolic) parts.push(`BP:${e.systolic}/${e.diastolic}`);
    if (e.pulse) parts.push(`Pulse:${e.pulse}`);
    if (Array.isArray(e.biomarkers) && e.biomarkers.length > 0) {
      parts.push('Labs:' + e.biomarkers.slice(0, 6).map(b => `${b.name}=${b.value}${b.unit || ''}(${b.status || ''})`).join(', '));
    }
    if (Array.isArray(e.medicines) && e.medicines.length > 0) {
      parts.push('Meds:' + e.medicines.slice(0, 6).map(m => `${m.name} ${m.dosage || ''} ${m.frequency || ''}`).join(', '));
    }
    if (e.summary) parts.push(`Note:${e.summary.slice(0, 90)}`);
    return parts.join(' | ');
  });
  return lines.join('\n');
}

function esc(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function classifySugar(mgDl, context) {
  if (!mgDl) return 'normal';
  const isPost = (context || '').toLowerCase().includes('post') || (context || '').toLowerCase().includes('pp');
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

/**
 * Extract Fasting & PP series cleanly from entries (supports both single readings and lab panels with both)
 */
function extractSugarSeries(entries) {
  const sorted = filterByRange(entries).slice().sort((a, b) => (a.recordedAt || 0) - (b.recordedAt || 0));
  const fastingPts = [];
  const ppPts = [];
  const otherPts = [];

  for (const e of sorted) {
    if (Number.isFinite(Number(e.fastingMgDl)) && Number(e.fastingMgDl) > 0) {
      fastingPts.push({ dateStr: e.dateStr, val: Number(e.fastingMgDl), label: 'Fasting' });
    }
    if (Number.isFinite(Number(e.ppMgDl)) && Number(e.ppMgDl) > 0) {
      ppPts.push({ dateStr: e.dateStr, val: Number(e.ppMgDl), label: 'PP' });
    }
    if (Number.isFinite(Number(e.sugarMgDl)) && Number(e.sugarMgDl) > 0) {
      const ctx = (e.sugarContext || '').toLowerCase();
      if (ctx.includes('fast') && !e.fastingMgDl) {
        fastingPts.push({ dateStr: e.dateStr, val: Number(e.sugarMgDl), label: 'Fasting' });
      } else if ((ctx.includes('post') || ctx.includes('pp')) && !e.ppMgDl) {
        ppPts.push({ dateStr: e.dateStr, val: Number(e.sugarMgDl), label: 'PP' });
      } else if (!e.fastingMgDl && !e.ppMgDl) {
        otherPts.push({ dateStr: e.dateStr, val: Number(e.sugarMgDl), label: e.sugarContext || 'Random' });
      }
    }
  }
  return { fastingPts, ppPts, otherPts };
}

function renderDiabetesChartSvg(entries) {
  const { fastingPts, ppPts, otherPts } = extractSugarSeries(entries);
  const allPts = [...fastingPts, ...ppPts, ...otherPts];
  if (allPts.length === 0) {
    return `<div class="health-chart-empty">No Fasting/PP readings in this range yet.</div>`;
  }

  const W = 560, H = 210, padL = 42, padR = 18, padT = 18, padB = 30;
  const plotW = W - padL - padR;
  const plotH = H - padT - padB;
  const vals = allPts.map(p => p.val);
  const minV = Math.max(40, Math.min(65, ...vals) - 10);
  const maxV = Math.max(190, ...vals) + 15;
  const yOf = v => padT + plotH - ((v - minV) / (maxV - minV)) * plotH;

  // Map by unique sorted dates for X alignment
  const dates = Array.from(new Set(allPts.map(p => p.dateStr))).sort();
  const xOfDate = d => {
    const idx = dates.indexOf(d);
    return dates.length <= 1 ? padL + plotW / 2 : padL + (idx / (dates.length - 1)) * plotW;
  };

  const renderSeries = (pts, color) => {
    if (pts.length === 0) return '';
    const path = pts.map((p, i) => `${i === 0 ? 'M' : 'L'}${xOfDate(p.dateStr).toFixed(1)},${yOf(p.val).toFixed(1)}`).join(' ');
    return `
      ${pts.length > 1 ? `<path d="${path}" fill="none" stroke="${color}" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>` : ''}
      ${pts.map(p => {
        const cx = xOfDate(p.dateStr);
        const cy = yOf(p.val);
        return `
          <circle cx="${cx}" cy="${cy}" r="5" fill="${color}" stroke="#0F172A" stroke-width="2">
            <title>${esc(p.dateStr)} (${esc(p.label)}): ${p.val} mg/dL</title>
          </circle>
          <text x="${cx}" y="${cy - 8}" text-anchor="middle" fill="${color}" font-size="9.5" font-weight="700">${p.val}</text>
        `;
      }).join('')}
    `;
  };

  const bandTop = yOf(Math.min(maxV, 140));
  const bandBot = yOf(Math.max(minV, 70));
  const gridVals = [70, 100, 140, 180, 220].filter(v => v >= minV && v <= maxV);

  return `
    <svg viewBox="0 0 ${W} ${H}" class="health-svg-chart" role="img" aria-label="Diabetes Fasting and PP Trend">
      <rect x="${padL}" y="${bandTop}" width="${plotW}" height="${Math.max(2, bandBot - bandTop)}" fill="rgba(16, 185, 129, 0.10)" rx="4"/>
      <text x="${padL + 6}" y="${bandTop + 12}" fill="rgba(52, 211, 153, 0.85)" font-size="9.5" font-weight="600">Target 70–140</text>
      ${gridVals.map(v => `
        <line x1="${padL}" y1="${yOf(v)}" x2="${W - padR}" y2="${yOf(v)}" stroke="rgba(255,255,255,0.07)" stroke-dasharray="3,3"/>
        <text x="${padL - 6}" y="${yOf(v) + 3}" text-anchor="end" fill="rgba(255,255,255,0.45)" font-size="9.5">${v}</text>
      `).join('')}
      ${renderSeries(fastingPts, '#38BDF8')}
      ${renderSeries(ppPts, '#F59E0B')}
      ${renderSeries(otherPts, '#A78BFA')}
      ${dates.map((d, i) => (
        (i === 0 || i === dates.length - 1 || dates.length <= 6 || i % Math.ceil(dates.length / 5) === 0)
          ? `<text x="${xOfDate(d)}" y="${H - 8}" text-anchor="middle" fill="rgba(255,255,255,0.45)" font-size="9">${esc(d.slice(5))}</text>`
          : ''
      )).join('')}
    </svg>
  `;
}

function renderBpChartSvg(entries) {
  const points = filterByRange(entries)
    .filter(e => Number.isFinite(Number(e.systolic)) && Number.isFinite(Number(e.diastolic)) && Number(e.systolic) > 0)
    .slice()
    .sort((a, b) => (a.recordedAt || 0) - (b.recordedAt || 0));

  if (points.length === 0) {
    return `<div class="health-chart-empty">No blood pressure readings in this range yet.</div>`;
  }

  const W = 560, H = 210, padL = 42, padR = 18, padT = 18, padB = 30;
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
        return `
          <g>
            <circle cx="${cx}" cy="${yS}" r="4.5" fill="#FB7185" stroke="#0F172A" stroke-width="1.8">
              <title>${esc(p.dateStr)}: ${p.systolic}/${p.diastolic} mmHg${p.pulse ? ` • Pulse ${p.pulse}` : ''}</title>
            </circle>
            <circle cx="${cx}" cy="${yD}" r="4.5" fill="#A78BFA" stroke="#0F172A" stroke-width="1.8"/>
            <text x="${cx}" y="${yS - 8}" text-anchor="middle" fill="#FDA4AF" font-size="9" font-weight="600">${p.systolic}/${p.diastolic}</text>
            ${(i === 0 || i === points.length - 1 || points.length <= 7 || i % Math.ceil(points.length / 5) === 0)
              ? `<text x="${cx}" y="${H - 8}" text-anchor="middle" fill="rgba(255,255,255,0.45)" font-size="9">${esc((p.dateStr || '').slice(5))}</text>` : ''}
          </g>
        `;
      }).join('')}
    </svg>
  `;
}

/**
 * Dynamically build Condition Group cards from extracted lab biomarkers
 * (e.g. Diabetes, Lipid Profile, Thyroid, Kidney & Liver, Vitamins & Blood)
 */
function renderDynamicConditionGroups(entries) {
  const groupsMap = new Map();
  const sorted = entries.slice().sort((a, b) => (b.recordedAt || 0) - (a.recordedAt || 0));

  for (const e of sorted) {
    if (!Array.isArray(e.biomarkers)) continue;
    for (const b of e.biomarkers) {
      const gName = (b.group || e.conditionGroup || 'Lab Biomarkers').trim();
      if (!groupsMap.has(gName)) groupsMap.set(gName, new Map());
      const bioMap = groupsMap.get(gName);
      if (!bioMap.has(b.name)) {
        bioMap.set(b.name, { ...b, dateStr: e.dateStr });
      }
    }
  }

  if (groupsMap.size === 0) return '';

  const cardsHtml = Array.from(groupsMap.entries()).map(([groupName, bioMap]) => {
    const items = Array.from(bioMap.values());
    const abnormalCount = items.filter(i => (i.status || 'normal') !== 'normal').length;
    return `
      <div class="health-group-card">
        <div class="health-group-header">
          <span class="health-group-title">${esc(groupName)}</span>
          <span class="health-group-badge ${abnormalCount > 0 ? 'badge-warn' : 'badge-ok'}">
            ${abnormalCount > 0 ? `${abnormalCount} Attention` : 'All Normal'}
          </span>
        </div>
        <div class="health-group-bars">
          ${items.map(b => {
            const valNum = Number(b.numericValue ?? b.value);
            const rMin = Number(b.refMin);
            const rMax = Number(b.refMax);
            let pct = 50;
            if (Number.isFinite(valNum) && Number.isFinite(rMin) && Number.isFinite(rMax) && rMax > rMin) {
              const span = rMax - rMin;
              const lo = rMin - span * 0.4;
              const hi = rMax + span * 0.4;
              pct = Math.max(4, Math.min(96, ((valNum - lo) / (hi - lo)) * 100));
            } else if ((b.status || '').toLowerCase() === 'high') {
              pct = 86;
            } else if ((b.status || '').toLowerCase() === 'low') {
              pct = 14;
            }
            const st = (b.status || 'normal').toLowerCase();
            return `
              <div class="biomarker-bar-row">
                <div class="biomarker-bar-top">
                  <span class="biomarker-bar-name">${esc(b.name)}</span>
                  <span class="biomarker-bar-val status-${esc(st)}">
                    ${esc(b.value)} ${esc(b.unit || '')}
                    ${b.refRange ? `<small class="biomarker-ref">(Ref ${esc(b.refRange)})</small>` : ''}
                  </span>
                </div>
                <div class="biomarker-track">
                  <div class="biomarker-normal-zone"></div>
                  <div class="biomarker-marker status-${esc(st)}" style="left: ${pct.toFixed(1)}%;"></div>
                </div>
              </div>
            `;
          }).join('')}
        </div>
      </div>
    `;
  }).join('');

  return `
    <div class="health-groups-section">
      <div class="health-charts-header" style="margin-top: 6px;">
        <span class="health-charts-heading">🧬 Smart Condition Groups (Auto-Detected)</span>
      </div>
      <div class="health-groups-grid">${cardsHtml}</div>
    </div>
  `;
}

function buildDoctorCallSummary(entries) {
  const { fastingPts, ppPts } = extractSugarSeries(entries);
  const bps = entries.filter(e => e.systolic && e.diastolic).slice(0, 5);
  const hba1cEntry = entries.find(e => e.hba1c);
  const rxEntries = entries.filter(e => Array.isArray(e.medicines) && e.medicines.length > 0);
  const latestMeds = rxEntries.length > 0 ? rxEntries[0].medicines : [];

  const lines = ['🩺 THOUGHTDROP HEALTH SUMMARY (For Doctor Consultation)', ''];
  if (fastingPts.length > 0) {
    const avg = Math.round(fastingPts.reduce((s, p) => s + p.val, 0) / fastingPts.length);
    lines.push(`🩸 Fasting Sugar (Avg ${avg} mg/dL): ${fastingPts.slice(-4).map(p => `${p.dateStr}: ${p.val}`).join(', ')}`);
  }
  if (ppPts.length > 0) {
    const avg = Math.round(ppPts.reduce((s, p) => s + p.val, 0) / ppPts.length);
    lines.push(`🍽️ PP / Post-Meal Sugar (Avg ${avg} mg/dL): ${ppPts.slice(-4).map(p => `${p.dateStr}: ${p.val}`).join(', ')}`);
  }
  if (hba1cEntry) {
    lines.push(`🧪 Latest HbA1c: ${hba1cEntry.hba1c}% (${hba1cEntry.dateStr})`);
  }
  if (bps.length > 0) {
    lines.push(`💓 Recent BP: ${bps.map(b => `${b.dateStr}: ${b.systolic}/${b.diastolic}`).join(', ')}`);
  }
  if (latestMeds.length > 0) {
    lines.push('', `💊 Current Medications (${rxEntries[0].dateStr}):`);
    latestMeds.forEach(m => lines.push(`  • ${m.name} ${m.dosage || ''} — ${m.frequency || ''}`));
  }
  return lines.join('\n');
}

function renderHealthDashboard() {
  const container = document.getElementById('health-dashboard-root');
  if (!container) return;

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

  const { fastingPts, ppPts } = extractSugarSeries(allHealthEntries);
  const latestFasting = fastingPts[fastingPts.length - 1];
  const latestPp = ppPts[ppPts.length - 1];
  const latestSugar = allHealthEntries.find(e => e.sugarMgDl || e.fastingMgDl || e.ppMgDl);
  const sugarValDisplay = latestFasting ? `${latestFasting.val} (F)` : (latestPp ? `${latestPp.val} (PP)` : (latestSugar?.sugarMgDl || null));
  const sugarStatus = latestSugar ? classifySugar(latestSugar.sugarMgDl || latestSugar.fastingMgDl || latestSugar.ppMgDl, latestSugar.sugarContext) : 'normal';

  const latestBp = allHealthEntries.find(e => e.systolic && e.diastolic);
  const bpStatus = latestBp ? classifyBp(latestBp.systolic, latestBp.diastolic) : 'normal';

  const latestHba1c = allHealthEntries.find(e => e.hba1c);
  const latestRx = allHealthEntries.find(e => Array.isArray(e.medicines) && e.medicines.length > 0);
  const activeMeds = latestRx ? latestRx.medicines : [];

  const hasDiabetesData = fastingPts.length > 0 || ppPts.length > 0 || Boolean(latestSugar) || Boolean(latestHba1c);
  const hasBpData = Boolean(latestBp);

  const filteredEntries = allHealthEntries.filter(e => {
    if (activeHealthFilter === 'all') return true;
    if (activeHealthFilter === 'sugar') return e.entryType === 'sugar' || Boolean(e.sugarMgDl) || Boolean(e.fastingMgDl) || Boolean(e.ppMgDl);
    if (activeHealthFilter === 'bp') return e.entryType === 'bp' || Boolean(e.systolic);
    if (activeHealthFilter === 'lab') return e.entryType === 'lab';
    if (activeHealthFilter === 'prescription') return e.entryType === 'prescription' || (Array.isArray(e.medicines) && e.medicines.length > 0);
    return true;
  });

  container.innerHTML = `
    <div class="health-header-row">
      <div>
        <div class="health-title-row">
          <h2 class="dates-section-title">🩺 Health Vitals &amp; Medical History</h2>
          <span class="health-pro-pill" id="health-pro-badge" style="cursor:pointer;">${isHealthProUnlocked() ? 'PRO ACTIVE' : '🔒 PRO'}</span>
        </div>
        <p class="dates-section-subtitle">
          Drop any Lab PDF, Glucometer photo, BP monitor, or Prescription — AI builds adaptive Fasting/PP/HbA1c graphs and condition groups automatically.
        </p>
      </div>
      <div style="display:flex; gap:8px; flex-wrap:wrap;">
        <button class="health-upload-btn" id="open-health-report-btn" type="button" title="Generate detailed date-range health report">
          📊 Health Report
        </button>
        <button class="btn-amber" id="copy-doctor-brief-btn" title="Copy single-glance summary for your doctor call">
          📋 Doctor Call Brief
        </button>
      </div>
    </div>

    ${reportOpen ? renderHealthReportPanel() : ''}

    <div class="health-capture-card" style="border-color: rgba(167,139,250,0.32); background: rgba(139,92,246,0.06);">
      <div style="display:flex; justify-content:space-between; align-items:center; gap:8px; margin-bottom:8px; flex-wrap:wrap;">
        <span style="font-size:12.5px; font-weight:700; color:#ddd6fe;">🤖 Ask Health AI (Voice or Text + Spoken Reply)</span>
        <div style="display:flex; gap:6px; flex-wrap:wrap;">
          <button type="button" class="health-filter-pill" data-ask-chip="How is my sugar trending recently?">Sugar trend</button>
          <button type="button" class="health-filter-pill" data-ask-chip="Summarize my latest lab report">Latest labs</button>
          <button type="button" class="health-filter-pill" data-ask-chip="What medicines am I currently taking?">My medicines</button>
        </div>
      </div>
      <div class="health-capture-controls">
        <button type="button" class="health-upload-btn" id="health-ask-mic-btn" title="Ask by voice">
          ${isListeningQuestion ? '🔴 Listening…' : '🎙️ Speak'}
        </button>
        <input type="text" id="health-ask-input" class="health-quick-input"
          value="${esc(askQuestionText)}"
          placeholder="Ask anything about your sugar, BP, labs, or medicines..." autocomplete="off">
        <button type="button" class="tap-orb-btn" id="health-ask-btn" style="padding: 10px 16px; font-size: 12.5px;" ${askLoading ? 'disabled' : ''}>
          ${askLoading ? '⏳ Thinking…' : '✨ Ask AI'}
        </button>
      </div>
      ${askResult ? `
        <div style="margin-top:10px; padding:12px; border-radius:12px; background:rgba(15,23,42,0.55); border:1px solid rgba(167,139,250,0.28);">
          <div style="font-size:13px; line-height:1.5; color:#f1f5f9;">${esc(askResult.answer)}</div>
          <div style="display:flex; gap:8px; margin-top:8px; align-items:center;">
            <button type="button" class="health-upload-btn" id="health-speak-toggle-btn" style="padding:6px 12px; font-size:12px;">
              ${isSpeakingAnswer ? '⏹ Stop Voice' : '🔊 Speak Answer'}
            </button>
            <button type="button" class="health-filter-pill" id="health-ask-clear-btn">Dismiss</button>
          </div>
        </div>
      ` : ''}
    </div>

    <div class="health-capture-card">
      <input type="file" id="health-file-input" accept="image/*,application/pdf,.pdf" multiple style="display:none;">
      <div class="health-capture-controls">
        <button class="health-upload-btn" id="health-upload-btn" type="button">
          📎 Upload Photos / Lab PDFs
        </button>
        <input type="text" id="health-quick-input" class="health-quick-input"
          placeholder="Or type: e.g. Fasting 110, PP 145, HbA1c 6.4 or BP 122/78..." autocomplete="off">
        <button class="tap-orb-btn" id="health-analyze-btn" type="button" style="padding: 10px 18px; font-size: 12.5px;">
          ✦ Analyze &amp; Log${pendingFiles.length > 1 ? ` (${pendingFiles.length})` : ''}
        </button>
      </div>
      ${pendingFiles.length > 0 ? `
        <div class="health-files-chip-row" style="display:flex; flex-wrap:wrap; gap:6px; margin-top:10px;">
          ${pendingFiles.map((f, idx) => `
            <span class="health-file-chip" style="margin-top:0;">
              <span>📄 ${esc(f.name)}</span>
              <button type="button" data-remove-file="${idx}">✕</button>
            </span>
          `).join('')}
        </div>
      ` : ''}
    </div>

    ${pendingDrafts.length > 0 ? renderDraftsEditor(pendingDrafts) : ''}

    <div class="health-kpi-grid">
      <div class="health-kpi-card">
        <div class="health-kpi-label">🩸 Fasting / PP Sugar</div>
        <div class="health-kpi-value">
          ${sugarValDisplay ? `${sugarValDisplay} <span class="health-unit">mg/dL</span>` : '—'}
        </div>
        <div class="health-kpi-meta">
          <span class="health-status-dot status-${sugarStatus}"></span>
          ${latestFasting && latestPp ? `Fasting ${latestFasting.val} · PP ${latestPp.val}` : (latestSugar ? esc(latestSugar.dateStr) : 'No readings yet')}
        </div>
      </div>

      <div class="health-kpi-card">
        <div class="health-kpi-label">💓 Blood Pressure</div>
        <div class="health-kpi-value">
          ${latestBp ? `${latestBp.systolic}/${latestBp.diastolic} <span class="health-unit">mmHg</span>` : '—'}
        </div>
        <div class="health-kpi-meta">
          ${latestBp ? `<span class="health-status-dot status-${bpStatus}"></span> ${latestBp.pulse ? `Pulse ${latestBp.pulse} bpm · ` : ''}${esc(latestBp.dateStr)}` : 'No readings yet'}
        </div>
      </div>

      <div class="health-kpi-card">
        <div class="health-kpi-label">🧪 Latest HbA1c</div>
        <div class="health-kpi-value">${latestHba1c ? `${latestHba1c.hba1c}%` : '—'}</div>
        <div class="health-kpi-meta">${latestHba1c ? `Measured ${esc(latestHba1c.dateStr)}` : 'Upload lab PDF'}</div>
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

    ${(hasDiabetesData || hasBpData) ? `
      <div class="health-charts-header">
        <span class="health-charts-heading">📈 Adaptive Vitals Trends</span>
        <div class="health-range-pills">
          ${['7d', '30d', 'all'].map(r => `
            <button class="pill-btn ${activeChartRange === r ? 'active' : ''}" data-health-range="${r}">
              ${r === 'all' ? 'All Time' : r.toUpperCase()}
            </button>
          `).join('')}
        </div>
      </div>

      <div class="health-charts-grid">
        ${hasDiabetesData ? `
          <div class="health-chart-card">
            <div class="health-chart-title-row">
              <span>🩸 Diabetes: Fasting vs PP (mg/dL)</span>
              <span class="health-legend">
                <span class="legend-dot" style="background:#38BDF8"></span> Fasting
                <span class="legend-dot" style="background:#F59E0B; margin-left:8px;"></span> PP
                ${latestHba1c ? `<span style="margin-left:8px; color:#6EE7B7;">HbA1c ${latestHba1c.hba1c}%</span>` : ''}
              </span>
            </div>
            ${renderDiabetesChartSvg(allHealthEntries)}
          </div>
        ` : ''}

        ${hasBpData ? `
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
        ` : ''}
      </div>
    ` : ''}

    ${renderDynamicConditionGroups(allHealthEntries)}

    <div class="health-timeline-header" style="margin-top: 16px;">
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

function renderDraftsEditor(drafts) {
  return `
    <div class="health-draft-card">
      <div class="health-draft-header">
        <strong>✦ AI Extracted ${drafts.length} ${drafts.length === 1 ? 'Entry' : 'Entries'} — Verify &amp; Save</strong>
        <button type="button" id="draft-cancel-btn" class="health-draft-close">✕</button>
      </div>
      ${drafts.map((draft, idx) => `
        <div class="health-draft-fields" style="padding-bottom:12px; margin-bottom:12px; border-bottom:1px solid rgba(255,255,255,0.08);">
          <div class="health-field-row">
            <label>Title <input type="text" id="draft-title-${idx}" value="${esc(draft.title)}"></label>
            <label>Date <input type="date" id="draft-date-${idx}" value="${esc(draft.dateStr)}"></label>
            <label>Type
              <select id="draft-type-${idx}">
                ${['sugar', 'bp', 'lab', 'prescription', 'vitals'].map(t => `<option value="${t}" ${draft.entryType === t ? 'selected' : ''}>${t.toUpperCase()}</option>`).join('')}
              </select>
            </label>
          </div>
          <div class="health-field-row">
            <label>Fasting (mg/dL) <input type="number" id="draft-fasting-${idx}" value="${draft.fastingMgDl ?? ''}"></label>
            <label>PP (mg/dL) <input type="number" id="draft-pp-${idx}" value="${draft.ppMgDl ?? ''}"></label>
            <label>Other Sugar <input type="number" id="draft-sugar-${idx}" value="${draft.sugarMgDl ?? ''}"></label>
            <label>HbA1c (%) <input type="number" step="0.1" id="draft-hba1c-${idx}" value="${draft.hba1c ?? ''}"></label>
          </div>
          <div class="health-field-row">
            <label>Systolic <input type="number" id="draft-sys-${idx}" value="${draft.systolic ?? ''}"></label>
            <label>Diastolic <input type="number" id="draft-dia-${idx}" value="${draft.diastolic ?? ''}"></label>
            <label>Pulse <input type="number" id="draft-pulse-${idx}" value="${draft.pulse ?? ''}"></label>
            <label>Doctor / Lab <input type="text" id="draft-provider-${idx}" value="${esc(draft.providerName)}"></label>
          </div>
          <label class="health-summary-label">Summary
            <textarea id="draft-summary-${idx}" rows="2">${esc(draft.summary)}</textarea>
          </label>
        </div>
      `).join('')}
      <div class="health-draft-actions">
        <button type="button" class="tap-orb-btn" id="draft-save-btn">✓ Save ${drafts.length > 1 ? `All (${drafts.length})` : ''} to Health History</button>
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
          ${e.fastingMgDl ? `<span class="health-metric-chip">Fasting ${e.fastingMgDl} mg/dL</span>` : ''}
          ${e.ppMgDl ? `<span class="health-metric-chip">PP ${e.ppMgDl} mg/dL</span>` : ''}
          ${(!e.fastingMgDl && !e.ppMgDl && e.sugarMgDl) ? `<span class="health-metric-chip">${e.sugarMgDl} mg/dL (${esc(e.sugarContext || 'Sugar')})</span>` : ''}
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
    const chosen = Array.from(ev.target.files || []);
    if (chosen.length > 0) {
      pendingFiles = [...pendingFiles, ...chosen];
      renderHealthDashboard();
    }
  });

  document.querySelectorAll('[data-remove-file]').forEach(btn => {
    btn.addEventListener('click', () => {
      const idx = Number(btn.dataset.removeFile);
      pendingFiles = pendingFiles.filter((_, i) => i !== idx);
      renderHealthDashboard();
    });
  });

  document.getElementById('health-pro-badge')?.addEventListener('click', () => {
    if (!isHealthProUnlocked()) openProUpgradeModal(() => renderHealthDashboard());
  });

  document.getElementById('health-analyze-btn')?.addEventListener('click', () => {
    requirePro(async () => {
      const btn = document.getElementById('health-analyze-btn');
      const textInput = document.getElementById('health-quick-input')?.value?.trim() || '';
      if (pendingFiles.length === 0 && !textInput) {
        alert('Please upload one or more photos/PDFs or type a quick reading.');
        return;
      }
      btn.disabled = true;
      btn.textContent = 'Analyzing…';
      try {
        const encodedFiles = [];
        let firstPreview = null;
        for (const f of pendingFiles) {
          const base64 = await fileToBase64(f);
          const mimeType = f.name.toLowerCase().endsWith('.pdf')
            ? 'application/pdf'
            : (f.type || 'image/jpeg');
          if (!firstPreview) {
            firstPreview = await makeCompressedThumbnail(f);
          }
          encodedFiles.push({ base64, mimeType, fileName: f.name });
        }
        const results = await analyzeHealthDocument({ files: encodedFiles, textInput });
        pendingDrafts = results.map((r, i) => ({
          ...r,
          attachmentPreview: i === 0 ? firstPreview : null,
          attachmentName: pendingFiles[i]?.name || pendingFiles[0]?.name || null
        }));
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
  });

  document.getElementById('draft-cancel-btn')?.addEventListener('click', () => {
    pendingDrafts = [];
    pendingFiles = [];
    renderHealthDashboard();
  });

  document.getElementById('draft-save-btn')?.addEventListener('click', async () => {
    if (pendingDrafts.length === 0) return;
    for (let idx = 0; idx < pendingDrafts.length; idx++) {
      const draft = pendingDrafts[idx];
      const fastingVal = Number(document.getElementById(`draft-fasting-${idx}`)?.value);
      const ppVal = Number(document.getElementById(`draft-pp-${idx}`)?.value);
      const sugarVal = Number(document.getElementById(`draft-sugar-${idx}`)?.value);
      const sysVal = Number(document.getElementById(`draft-sys-${idx}`)?.value);
      const diaVal = Number(document.getElementById(`draft-dia-${idx}`)?.value);
      const pulseVal = Number(document.getElementById(`draft-pulse-${idx}`)?.value);
      const hba1cVal = Number(document.getElementById(`draft-hba1c-${idx}`)?.value);
      const dateStr = document.getElementById(`draft-date-${idx}`)?.value || draft.dateStr;

      const safeTime = String(draft.timeStr || '09:00').slice(0, 5);
      const parsedTs = new Date(`${dateStr}T${safeTime}:00`).getTime() || new Date(`${dateStr}T09:00:00`).getTime();
      const entry = {
        ...draft,
        id: String(Date.now() + idx),
        title: document.getElementById(`draft-title-${idx}`)?.value?.trim() || draft.title,
        dateStr,
        entryType: document.getElementById(`draft-type-${idx}`)?.value || draft.entryType,
        fastingMgDl: fastingVal > 0 ? fastingVal : null,
        ppMgDl: ppVal > 0 ? ppVal : null,
        sugarMgDl: sugarVal > 0 ? sugarVal : (fastingVal > 0 ? fastingVal : (ppVal > 0 ? ppVal : null)),
        systolic: sysVal > 0 ? sysVal : null,
        diastolic: diaVal > 0 ? diaVal : null,
        pulse: pulseVal > 0 ? pulseVal : null,
        hba1c: hba1cVal > 0 ? hba1cVal : null,
        providerName: document.getElementById(`draft-provider-${idx}`)?.value?.trim() || '',
        summary: document.getElementById(`draft-summary-${idx}`)?.value?.trim() || '',
        recordedAt: (Number.isFinite(parsedTs) ? parsedTs : Date.now()) + idx
      };
      await saveHealthEntry(entry);
    }
    pendingDrafts = [];
    pendingFiles = [];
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

  document.getElementById('open-health-report-btn')?.addEventListener('click', () => {
    requirePro(() => {
      reportOpen = !reportOpen;
      renderHealthDashboard();
    });
  });

  document.getElementById('close-health-report-btn')?.addEventListener('click', () => {
    reportOpen = false;
    renderHealthDashboard();
  });

  document.querySelectorAll('[data-report-preset]').forEach(btn => {
    btn.addEventListener('click', () => {
      const days = Number(btn.dataset.reportPreset);
      reportEnd = new Date().toISOString().slice(0, 10);
      reportStart = new Date(Date.now() - days * 86400000).toISOString().slice(0, 10);
      renderHealthDashboard();
    });
  });

  document.getElementById('run-health-report-btn')?.addEventListener('click', async () => {
    reportStart = document.getElementById('report-start-date')?.value || reportStart;
    reportEnd = document.getElementById('report-end-date')?.value || reportEnd;
    const { inRange, stats, statsText } = computeRangeStats(allHealthEntries, reportStart, reportEnd);
    if (inRange.length === 0) {
      alert(`No health entries found between ${reportStart} and ${reportEnd}.`);
      return;
    }
    reportLoading = true;
    renderHealthDashboard();
    try {
      const narrative = await generateHealthRangeReport({ startDate: reportStart, endDate: reportEnd, statsText });
      reportResult = { startDate: reportStart, endDate: reportEnd, stats, narrative, entries: inRange };
    } catch (err) {
      alert(`Report failed: ${err.message}`);
    } finally {
      reportLoading = false;
      renderHealthDashboard();
    }
  });

  document.getElementById('export-health-report-pdf-btn')?.addEventListener('click', () => {
    if (reportResult) exportHealthReportPdf(reportResult);
  });

  document.querySelectorAll('[data-delete-health]').forEach(btn => {
    btn.addEventListener('click', async () => {
      const id = btn.dataset.deleteHealth;
      if (confirm('Delete this health record?')) {
        await deleteHealthEntry(id);
      }
    });
  });

  // Ask Health AI handlers
  const runAskHealthAi = (qText) => {
    requirePro(async () => {
      const q = (qText || '').trim();
      if (!q) return;
      askQuestionText = q;
      askLoading = true;
      stopHealthSpeech();
      renderHealthDashboard();
      try {
        const healthContext = buildCompactHealthContext(allHealthEntries);
        const res = await answerHealthQuestion({ question: q, healthContext });
        askResult = { question: q, answer: res.answer, speakableText: res.speakableText };
        askLoading = false;
        renderHealthDashboard();
        speakHealthAnswer(res.speakableText || res.answer);
        const btn = document.getElementById('health-speak-toggle-btn');
        if (btn) btn.textContent = '⏹ Stop Voice';
      } catch (err) {
        askLoading = false;
        alert(`Ask Health AI failed: ${err.message}`);
        renderHealthDashboard();
      }
    });
  };

  document.getElementById('health-ask-btn')?.addEventListener('click', () => {
    const val = document.getElementById('health-ask-input')?.value || '';
    runAskHealthAi(val);
  });

  document.getElementById('health-ask-input')?.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      runAskHealthAi(e.target.value);
    }
  });

  document.querySelectorAll('[data-ask-chip]').forEach(btn => {
    btn.addEventListener('click', () => {
      runAskHealthAi(btn.dataset.askChip);
    });
  });

  document.getElementById('health-speak-toggle-btn')?.addEventListener('click', () => {
    if (isSpeakingAnswer) {
      stopHealthSpeech();
      renderHealthDashboard();
    } else if (askResult) {
      speakHealthAnswer(askResult.speakableText || askResult.answer);
      renderHealthDashboard();
    }
  });

  document.getElementById('health-ask-clear-btn')?.addEventListener('click', () => {
    stopHealthSpeech();
    askResult = null;
    renderHealthDashboard();
  });

  document.getElementById('health-ask-mic-btn')?.addEventListener('click', () => {
    const SpeechRec = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!SpeechRec) {
      alert('Voice recognition is not supported in this browser. Type your question instead.');
      return;
    }
    const rec = new SpeechRec();
    const pref = getPreferredLanguage();
    rec.lang = SPEECH_LOCALE_MAP[pref] || 'en-IN';
    rec.interimResults = false;
    rec.maxAlternatives = 1;
    isListeningQuestion = true;
    renderHealthDashboard();
    rec.onresult = (event) => {
      const transcript = event.results?.[0]?.[0]?.transcript || '';
      isListeningQuestion = false;
      if (transcript) {
        runAskHealthAi(transcript);
      } else {
        renderHealthDashboard();
      }
    };
    rec.onerror = () => {
      isListeningQuestion = false;
      renderHealthDashboard();
    };
    rec.onend = () => {
      isListeningQuestion = false;
    };
    rec.start();
  });
}

export function initHealthModule() {
  onHealthEntriesChanged((entries) => {
    allHealthEntries = Array.isArray(entries) ? entries : [];
    renderHealthDashboard();
  });
}

function computeRangeStats(entries, startDate, endDate) {
  const inRange = entries
    .filter(e => (e.dateStr || '') >= startDate && (e.dateStr || '') <= endDate)
    .slice()
    .sort((a, b) => (a.recordedAt || 0) - (b.recordedAt || 0));

  const { fastingPts, ppPts } = extractSugarSeries(inRange);
  const fVals = fastingPts.map(p => p.val);
  const pVals = ppPts.map(p => p.val);
  const avg = arr => arr.length ? Math.round(arr.reduce((a, b) => a + b, 0) / arr.length) : null;

  const bps = inRange.filter(e => e.systolic && e.diastolic);
  const sysAvg = avg(bps.map(b => Number(b.systolic)));
  const diaAvg = avg(bps.map(b => Number(b.diastolic)));

  const hba1cs = inRange.filter(e => e.hba1c).map(e => Number(e.hba1c));
  const hba1cRange = hba1cs.length >= 2
    ? `${hba1cs[0]}% → ${hba1cs[hba1cs.length - 1]}%`
    : (hba1cs.length === 1 ? `${hba1cValue(hba1cs[0])}%` : null);

  const inTargetCount = fVals.filter(v => v >= 70 && v <= 130).length + pVals.filter(v => v >= 70 && v <= 160).length;
  const totalSugarCount = fVals.length + pVals.length;
  const targetPct = totalSugarCount > 0 ? Math.round((inTargetCount / totalSugarCount) * 100) : null;

  const statsText = [
    `Records in range (${startDate} to ${endDate}): ${inRange.length}`,
    fVals.length ? `Fasting Sugar (${fVals.length} checks): Avg ${avg(fVals)} mg/dL (Min ${Math.min(...fVals)}, Max ${Math.max(...fVals)})` : null,
    pVals.length ? `PP Sugar (${pVals.length} checks): Avg ${avg(pVals)} mg/dL (Min ${Math.min(...pVals)}, Max ${Math.max(...pVals)})` : null,
    targetPct !== null ? `Sugar Readings in Target: ${targetPct}%` : null,
    hba1cRange ? `HbA1c: ${hba1cRange}` : null,
    sysAvg && diaAvg ? `Blood Pressure (${bps.length} checks): Avg ${sysAvg}/${diaAvg} mmHg` : null,
    ...inRange.slice(-6).map(e => `Entry ${e.dateStr}: ${e.title} — ${e.summary}`)
  ].filter(Boolean).join('\n');

  return {
    inRange,
    stats: {
      count: inRange.length,
      fastingAvg: avg(fVals),
      fastingMin: fVals.length ? Math.min(...fVals) : null,
      fastingMax: fVals.length ? Math.max(...fVals) : null,
      ppAvg: avg(pVals),
      ppMin: pVals.length ? Math.min(...pVals) : null,
      ppMax: pVals.length ? Math.max(...pVals) : null,
      targetPct,
      bpAvg: sysAvg && diaAvg ? `${sysAvg}/${diaAvg}` : null,
      hba1cRange
    },
    statsText
  };
}

function hba1cValue(v) {
  return Number.isFinite(v) ? v : '';
}

function renderHealthReportPanel() {
  const res = reportResult;
  return `
    <div class="health-draft-card" style="border-color: rgba(56,189,248,0.45); background: rgba(12, 24, 34, 0.9);">
      <div class="health-draft-header" style="color: #7DD3FC;">
        <strong>📊 Detailed Date-Range Health Report</strong>
        <button type="button" id="close-health-report-btn" class="health-draft-close">✕</button>
      </div>
      <div class="health-field-row" style="align-items:flex-end; margin-bottom:12px;">
        <label>Start Date <input type="date" id="report-start-date" value="${esc(reportStart)}"></label>
        <label>End Date <input type="date" id="report-end-date" value="${esc(reportEnd)}"></label>
        <div style="display:flex; gap:6px; flex-wrap:wrap;">
          ${[7, 30, 90, 180].map(d => `<button type="button" class="pill-btn" data-report-preset="${d}">${d >= 90 ? `${d/30}M` : `${d}D`}</button>`).join('')}
          <button type="button" class="tap-orb-btn" id="run-health-report-btn" ${reportLoading ? 'disabled' : ''}>
            ${reportLoading ? 'Generating…' : '✦ Generate Report'}
          </button>
        </div>
      </div>
      ${res ? `
        <div style="border-top:1px solid rgba(255,255,255,0.1); padding-top:12px;">
          <div class="health-kpi-grid" style="margin-bottom:12px;">
            <div class="health-kpi-card"><div class="health-kpi-label">Fasting Avg</div><div class="health-kpi-value">${res.stats.fastingAvg ?? '—'} <span class="health-unit">${res.stats.fastingAvg ? 'mg/dL' : ''}</span></div></div>
            <div class="health-kpi-card"><div class="health-kpi-label">PP Avg</div><div class="health-kpi-value">${res.stats.ppAvg ?? '—'} <span class="health-unit">${res.stats.ppAvg ? 'mg/dL' : ''}</span></div></div>
            <div class="health-kpi-card"><div class="health-kpi-label">BP Avg</div><div class="health-kpi-value">${res.stats.bpAvg || '—'}</div></div>
            <div class="health-kpi-card"><div class="health-kpi-label">HbA1c / Target</div><div class="health-kpi-value">${res.stats.hba1cRange || (res.stats.targetPct !== null ? `${res.stats.targetPct}%` : '—')}</div></div>
          </div>
          ${res.narrative.overallSummary ? `<p class="health-tl-summary" style="margin-bottom:10px;"><strong>Summary:</strong> ${esc(res.narrative.overallSummary)}</p>` : ''}
          ${res.narrative.improvements?.length ? `<div style="margin-bottom:8px; font-size:12.5px;"><strong style="color:#6EE7B7;">✓ What Improved:</strong><ul>${res.narrative.improvements.map(i => `<li>${esc(i)}</li>`).join('')}</ul></div>` : ''}
          ${res.narrative.needsAttention?.length ? `<div style="margin-bottom:8px; font-size:12.5px;"><strong style="color:#FCD34D;">⚠ Needs Attention:</strong><ul>${res.narrative.needsAttention.map(i => `<li>${esc(i)}</li>`).join('')}</ul></div>` : ''}
          ${res.narrative.doctorQuestions?.length ? `<div style="margin-bottom:12px; font-size:12.5px;"><strong style="color:#7DD3FC;">🩺 Questions for Doctor:</strong><ul>${res.narrative.doctorQuestions.map(i => `<li>${esc(i)}</li>`).join('')}</ul></div>` : ''}
          <div style="display:flex; gap:8px; justify-content:flex-end; flex-wrap:wrap;">
            <button type="button" class="btn-amber" id="export-health-report-pdf-btn">📄 Export PDF</button>
          </div>
        </div>
      ` : ''}
    </div>
  `;
}
