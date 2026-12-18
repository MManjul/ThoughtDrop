/**
 * ThoughtDrop Bills, Subscriptions & Receipts Tracker (Web Studio)
 */

import { analyzeBillDocument } from './ai.js';
import { saveBillItem, deleteBillItem, onBillsChanged } from './db.js';
import { requirePro } from './pro.js';

let allBills = [];
let activeBillFilter = 'all';
let pendingBillFiles = [];
let billAnalyzing = false;

const CATEGORY_COLORS = {
  Subscriptions: '#a78bfa',
  Utilities: '#38bdf8',
  Groceries: '#10b981',
  Dining: '#f59e0b',
  Health: '#fb7185',
  Shopping: '#ec4899',
  Travel: '#60a5fa',
  Other: '#94a3b8'
};

function esc(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function formatMoney(amount, currency = 'INR') {
  const num = Number(amount) || 0;
  const sym = currency === 'USD' ? '$' : (currency === 'EUR' ? '€' : '₹');
  return `${sym}${num.toLocaleString('en-IN', { maximumFractionDigits: 2 })}`;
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

export function initBillsModule() {
  onBillsChanged((items) => {
    allBills = items || [];
    const sec = document.getElementById('bills-section');
    if (sec && sec.style.display !== 'none') {
      renderBillsDashboard();
    }
  });
}

export function renderBillsDashboard() {
  const container = document.getElementById('bills-section');
  if (!container) return;

  const thisMonthPrefix = new Date().toISOString().slice(0, 7); // YYYY-MM
  const monthBills = allBills.filter(b => (b.dateStr || '').startsWith(thisMonthPrefix));
  const monthTotal = monthBills.reduce((sum, b) => sum + (Number(b.amount) || 0), 0);
  const recurringMonthly = allBills
    .filter(b => b.isRecurring)
    .reduce((sum, b) => {
      const amt = Number(b.amount) || 0;
      if (b.billingCycle === 'yearly') return sum + amt / 12;
      if (b.billingCycle === 'weekly') return sum + amt * 4.33;
      return sum + amt;
    }, 0);

  const upcomingSubs = allBills
    .filter(b => b.isRecurring && b.nextDueDate)
    .sort((a, b) => (a.nextDueDate || '').localeCompare(b.nextDueDate || ''))
    .slice(0, 5);

  // Category breakdown for current month (or all if month empty)
  const breakdownSource = monthBills.length > 0 ? monthBills : allBills;
  const catTotals = new Map();
  for (const b of breakdownSource) {
    const cat = b.category || 'Other';
    catTotals.set(cat, (catTotals.get(cat) || 0) + (Number(b.amount) || 0));
  }
  const catEntries = Array.from(catTotals.entries()).sort((a, b) => b[1] - a[1]);
  const catGrandTotal = catEntries.reduce((s, [, v]) => s + v, 0) || 1;

  const filtered = allBills.filter(b => {
    if (activeBillFilter === 'all') return true;
    if (activeBillFilter === 'recurring') return Boolean(b.isRecurring);
    return b.category === activeBillFilter;
  });

  container.innerHTML = `
    <div class="health-header-row">
      <div>
        <div class="health-title-row">
          <h2 class="dates-section-title">💸 Bills, Subscriptions &amp; Receipts</h2>
          <span class="health-pro-pill">AI PARSER</span>
        </div>
        <p class="dates-section-subtitle">
          Snap any receipt, upload an invoice PDF, or type e.g. "Netflix 649 monthly" — AI tracks spending charts and renewals automatically.
        </p>
      </div>
    </div>

    <div class="health-capture-card">
      <input type="file" id="bill-file-input" accept="image/*,application/pdf,.pdf" style="display:none;">
      <div class="health-capture-controls">
        <button class="health-upload-btn" id="bill-upload-btn" type="button">
          📎 Upload Receipt / PDF
        </button>
        <input type="text" id="bill-quick-input" class="health-quick-input"
          placeholder="Or type: e.g. Netflix 649 monthly, BigBasket 1450..." autocomplete="off">
        <button class="tap-orb-btn" id="bill-analyze-btn" type="button" style="padding: 10px 18px; font-size: 12.5px;" ${billAnalyzing ? 'disabled' : ''}>
          ${billAnalyzing ? '⏳ Parsing…' : '✦ Analyze & Log'}
        </button>
      </div>
      ${pendingBillFiles.length > 0 ? `
        <div style="display:flex; flex-wrap:wrap; gap:6px; margin-top:10px;">
          ${pendingBillFiles.map((f, idx) => `
            <span class="health-file-chip" style="margin-top:0;">
              <span>🧾 ${esc(f.name)}</span>
              <button type="button" data-remove-bill-file="${idx}">✕</button>
            </span>
          `).join('')}
        </div>
      ` : ''}
    </div>

    <div class="health-kpi-grid">
      <div class="health-kpi-card">
        <div class="health-kpi-label">📅 This Month Spend</div>
        <div class="health-kpi-value">${formatMoney(monthTotal)}</div>
        <div class="health-kpi-meta">${monthBills.length} bill(s) in ${thisMonthPrefix}</div>
      </div>
      <div class="health-kpi-card">
        <div class="health-kpi-label">🔁 Monthly Subscriptions</div>
        <div class="health-kpi-value">${formatMoney(recurringMonthly)}</div>
        <div class="health-kpi-meta">${allBills.filter(b => b.isRecurring).length} active recurring</div>
      </div>
      <div class="health-kpi-card">
        <div class="health-kpi-label">🧾 Total Logged</div>
        <div class="health-kpi-value">${allBills.length}</div>
        <div class="health-kpi-meta">Synced across Web &amp; Android</div>
      </div>
    </div>

    <div class="health-charts-grid">
      <div class="health-chart-card">
        <div class="health-chart-title">📊 Spending Breakdown ${monthBills.length > 0 ? '(This Month)' : '(All Time)'}</div>
        ${catEntries.length === 0
          ? `<p style="font-size:12.5px; color:var(--text-muted); padding:16px 0;">Log a receipt or expense to see your category chart.</p>`
          : `<div style="display:flex; flex-direction:column; gap:10px; margin-top:8px;">
              ${catEntries.map(([cat, val]) => {
                const pct = Math.round((val / catGrandTotal) * 100);
                const color = CATEGORY_COLORS[cat] || '#94a3b8';
                return `
                  <div>
                    <div style="display:flex; justify-content:space-between; font-size:12px; margin-bottom:4px;">
                      <span style="font-weight:600;">${esc(cat)}</span>
                      <span style="color:var(--text-muted);">${formatMoney(val)} · ${pct}%</span>
                    </div>
                    <div style="height:8px; border-radius:999px; background:rgba(255,255,255,0.08); overflow:hidden;">
                      <div style="height:100%; width:${Math.max(4, pct)}%; background:${color}; border-radius:999px;"></div>
                    </div>
                  </div>
                `;
              }).join('')}
            </div>`
        }
      </div>

      <div class="health-chart-card">
        <div class="health-chart-title">🔔 Upcoming Renewals</div>
        ${upcomingSubs.length === 0
          ? `<p style="font-size:12.5px; color:var(--text-muted); padding:16px 0;">No recurring subscriptions with due dates yet.</p>`
          : `<div style="display:flex; flex-direction:column; gap:8px; margin-top:8px;">
              ${upcomingSubs.map(sub => `
                <div style="display:flex; justify-content:space-between; align-items:center; padding:8px 10px; border-radius:10px; background:rgba(255,255,255,0.04); border:1px solid rgba(255,255,255,0.08);">
                  <div>
                    <div style="font-size:13px; font-weight:700;">${esc(sub.merchant)}</div>
                    <div style="font-size:11px; color:var(--text-muted);">Due ${esc(sub.nextDueDate)} · ${esc(sub.billingCycle)}</div>
                  </div>
                  <div style="font-size:13px; font-weight:800; color:#fbbf24;">${formatMoney(sub.amount, sub.currency)}</div>
                </div>
              `).join('')}
            </div>`
        }
      </div>
    </div>

    <div class="health-filter-pills" style="margin:14px 0;">
      ${['all', 'recurring', 'Subscriptions', 'Utilities', 'Groceries', 'Dining', 'Health', 'Shopping', 'Other'].map(f => `
        <button class="pill-btn ${activeBillFilter === f ? 'active' : ''}" data-bill-filter="${f}">
          ${f === 'all' ? 'All' : (f === 'recurring' ? '🔁 Recurring' : f)}
        </button>
      `).join('')}
    </div>

    <div class="health-timeline">
      ${filtered.length === 0
        ? `<div class="empty-state" style="padding:36px;"><p>No bills or receipts logged yet.</p></div>`
        : filtered.map(b => {
            const color = CATEGORY_COLORS[b.category] || '#94a3b8';
            return `
              <div class="health-entry-card" style="display:flex; justify-content:space-between; align-items:center; gap:12px;">
                <div style="flex:1; min-width:0;">
                  <div style="display:flex; align-items:center; gap:8px; flex-wrap:wrap;">
                    <span style="font-size:14.5px; font-weight:800;">${esc(b.merchant)}</span>
                    <span style="font-size:10.5px; font-weight:700; padding:2px 8px; border-radius:999px; background:${color}22; color:${color}; border:1px solid ${color}55;">
                      ${esc(b.category)}
                    </span>
                    ${b.isRecurring ? `<span style="font-size:10.5px; color:#a78bfa;">🔁 ${esc(b.billingCycle)}</span>` : ''}
                  </div>
                  <div style="font-size:11.5px; color:var(--text-muted); margin-top:4px;">
                    ${esc(b.dateStr)}${b.nextDueDate ? ` · Next due: ${esc(b.nextDueDate)}` : ''}${b.notes ? ` · ${esc(b.notes)}` : ''}
                  </div>
                </div>
                <div style="display:flex; align-items:center; gap:10px;">
                  <span style="font-size:15px; font-weight:800; color:#f8fafc;">${formatMoney(b.amount, b.currency)}</span>
                  <button type="button" class="health-draft-close" data-delete-bill="${esc(b.id)}" title="Delete">🗑️</button>
                </div>
              </div>
            `;
          }).join('')}
    </div>
  `;

  bindBillsEvents();
}

function bindBillsEvents() {
  document.getElementById('bill-upload-btn')?.addEventListener('click', () => {
    document.getElementById('bill-file-input')?.click();
  });

  document.getElementById('bill-file-input')?.addEventListener('change', (e) => {
    const files = Array.from(e.target.files || []);
    if (files.length > 0) {
      pendingBillFiles = files.slice(0, 2);
      renderBillsDashboard();
    }
  });

  document.querySelectorAll('[data-remove-bill-file]').forEach(btn => {
    btn.addEventListener('click', () => {
      const idx = Number(btn.dataset.removeBillFile);
      pendingBillFiles.splice(idx, 1);
      renderBillsDashboard();
    });
  });

  document.getElementById('bill-analyze-btn')?.addEventListener('click', () => {
    requirePro(async () => {
      const textInput = document.getElementById('bill-quick-input')?.value?.trim() || '';
      if (!textInput && pendingBillFiles.length === 0) {
        alert('Attach a receipt photo/PDF or type an expense/subscription first.');
        return;
      }
      billAnalyzing = true;
      renderBillsDashboard();
      try {
        const filesPayload = [];
        for (const f of pendingBillFiles) {
          const base64 = await fileToBase64(f);
          const mimeType = f.type || (f.name.endsWith('.pdf') ? 'application/pdf' : 'image/jpeg');
          filesPayload.push({ base64, mimeType });
        }
        const parsed = await analyzeBillDocument({ files: filesPayload, textInput });
        await saveBillItem(parsed);
        pendingBillFiles = [];
        billAnalyzing = false;
        renderBillsDashboard();
      } catch (err) {
        billAnalyzing = false;
        alert(`Bill analysis failed: ${err.message}`);
        renderBillsDashboard();
      }
    });
  });

  document.querySelectorAll('[data-bill-filter]').forEach(btn => {
    btn.addEventListener('click', () => {
      activeBillFilter = btn.dataset.billFilter;
      renderBillsDashboard();
    });
  });

  document.querySelectorAll('[data-delete-bill]').forEach(btn => {
    btn.addEventListener('click', async () => {
      const id = btn.dataset.deleteBill;
      if (confirm('Delete this bill/receipt record?')) {
        await deleteBillItem(id);
      }
    });
  });
}
