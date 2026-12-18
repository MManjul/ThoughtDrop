/**
 * ThoughtDrop Pro Entitlement & Upgrade Modal (Web Studio)
 * Syncs 1-time Pro unlock across Android (Google Play / Promo) & Web via Firestore.
 */

import { isProUnlocked, setProUnlocked, onProChanged } from './db.js';

const VALID_PROMO_HASHES = new Set([
  'af78dde612f20b2c3d54317c0d2dac19f617ff6b6fc802a5d304e7cf55c258c2',
  '713f4b10222e9656551c307f4511be4be8733385a8283580d2bd9139dcabbc46'
]);

async function sha256Hex(str) {
  const buf = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(str));
  return Array.from(new Uint8Array(buf), b => b.toString(16).padStart(2, '0')).join('');
}

export async function verifyPromoCode(rawCode) {
  const normalized = String(rawCode || '').trim().toUpperCase();
  if (!normalized) return false;
  const hex = await sha256Hex(normalized);
  return VALID_PROMO_HASHES.has(hex);
}

export function requirePro(action) {
  if (isProUnlocked()) {
    action();
  } else {
    openProUpgradeModal(action);
  }
}

export function initProModule(onStatusChange) {
  onProChanged((unlocked) => {
    if (typeof onStatusChange === 'function') onStatusChange(unlocked);
  });
}

export function openProUpgradeModal(onUnlocked) {
  const existing = document.getElementById('pro-upgrade-overlay');
  if (existing) existing.remove();

  const overlay = document.createElement('div');
  overlay.className = 'modal-overlay active';
  overlay.id = 'pro-upgrade-overlay';
  overlay.innerHTML = `
    <div class="modal-card" style="max-width: 430px;">
      <div class="modal-header">
        <h3 style="font-size:17px; font-weight:800;">✨ Unlock ThoughtDrop Pro</h3>
        <button class="health-draft-close" id="pro-modal-close">✕</button>
      </div>
      <div class="modal-body" style="display:flex; flex-direction:column; gap:12px;">
        <p style="font-size:12.5px; color:var(--text-muted); line-height:1.45;">
          One-time purchase on the Android app unlocks all Pro intelligence across both <strong>Android</strong> &amp; <strong>Web Studio</strong> (synced via your Google account):
        </p>
        <div style="padding:12px; border-radius:14px; background:rgba(16,185,129,0.1); border:1px solid rgba(16,185,129,0.32); display:flex; flex-direction:column; gap:6px; font-size:12.5px;">
          <div>🩺 <strong>Health Hub</strong> — Multi-PDF Lab Analyzer, Ask Health AI + Voice</div>
          <div>🔐 <strong>Encrypted Vault</strong> — Unlimited Cards, Passwords &amp; Card OCR</div>
          <div>💸 <strong>Bills &amp; Receipts</strong> — AI Receipt Parser &amp; Spending Charts</div>
          <div>📄 <strong>Executive PDF Exports</strong> &amp; 💾 <strong>Full JSON Backups</strong></div>
        </div>
        <div style="padding-top:4px;">
          <label style="font-size:11.5px; color:#6ee7b7; font-weight:700; display:block; margin-bottom:6px;">
            🔑 Have a License / Promo Code?
          </label>
          <div style="display:flex; gap:8px;">
            <input type="text" id="pro-promo-input" class="glass-input" placeholder="Enter code (e.g. TD-...)" style="text-transform:uppercase; flex:1;">
            <button type="button" class="btn-amber" id="pro-promo-apply-btn">Apply</button>
          </div>
          <p id="pro-promo-error" style="color:#fca5a5; font-size:12px; margin-top:6px; display:none;"></p>
        </div>
      </div>
      <div class="modal-footer">
        <button class="btn-glass" id="pro-modal-later">Maybe Later</button>
        <a href="https://github.com/MManjul/ThoughtDrop/releases/tag/v1.1.0" target="_blank" rel="noopener" class="btn-amber" style="text-decoration:none; display:inline-flex; align-items:center;">
          Get Android App
        </a>
      </div>
    </div>
  `;
  document.body.appendChild(overlay);

  const close = () => overlay.remove();
  overlay.querySelector('#pro-modal-close')?.addEventListener('click', close);
  overlay.querySelector('#pro-modal-later')?.addEventListener('click', close);
  overlay.querySelector('#pro-promo-apply-btn')?.addEventListener('click', async () => {
    const code = overlay.querySelector('#pro-promo-input')?.value || '';
    const errEl = overlay.querySelector('#pro-promo-error');
    const ok = await verifyPromoCode(code);
    if (ok) {
      await setProUnlocked(true, 'promo_code');
      close();
      if (typeof onUnlocked === 'function') onUnlocked();
    } else if (errEl) {
      errEl.textContent = 'Invalid license or promo code.';
      errEl.style.display = 'block';
    }
  });
}
