/**
 * ThoughtDrop Encrypted Vault UI (Web Studio)
 * - Cards & Passwords are ALWAYS visible in masked form
 * - Sensitive fields require 4-6 digit Vault PIN to reveal/copy
 * - Auto-locks after 60 seconds or manual Lock Now
 */

import {
  generateSaltBase64,
  deriveVaultKey,
  encryptVaultText,
  decryptVaultText,
  createPinVerifier,
  verifyPinWithVerifier,
  generateStrongPassword,
  generateRecoveryCode,
  createRecoveryBlob,
  recoverPinFromBlob
} from './vault-crypto.js';
import {
  saveVaultItem,
  deleteVaultItem,
  onVaultItemsChanged,
  onVaultMetaChanged,
  getVaultMeta,
  saveVaultMeta
} from './db.js';
import { requirePro } from './pro.js';

let allVaultItems = [];
let vaultMeta = null;
let unlockedKey = null;
let decryptedCache = new Map(); // id -> parsed secret object
let revealedItemId = null; // Per-item tap-to-reveal (only 1 item visible at a time)
let revealHideTimerId = null;
let unlockTimerId = null;
let unlockCountdownInterval = null;
let unlockExpiresAt = 0;
let activeVaultTab = 'all'; // 'all' | 'card' | 'password'
let vaultSearch = '';
let pendingPinAction = null; // callback after PIN unlock
let showPinModal = false;
let pinErrorMsg = '';
let pinRecoveryMode = false;
let generatedRecoveryCode = null;
let showAddModal = false;
let addItemType = 'card'; // 'card' | 'password'
let editingItem = null;

function esc(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function lockVaultNow() {
  unlockedKey = null;
  revealedItemId = null;
  if (revealHideTimerId) clearTimeout(revealHideTimerId);
  revealHideTimerId = null;
  decryptedCache.clear();
  unlockExpiresAt = 0;
  if (unlockTimerId) clearTimeout(unlockTimerId);
  if (unlockCountdownInterval) clearInterval(unlockCountdownInterval);
  unlockTimerId = null;
  unlockCountdownInterval = null;
  renderVaultDashboard();
}

function toggleRevealItem(id) {
  if (revealedItemId === String(id)) {
    revealedItemId = null;
    if (revealHideTimerId) clearTimeout(revealHideTimerId);
    revealHideTimerId = null;
  } else {
    revealedItemId = String(id);
    if (revealHideTimerId) clearTimeout(revealHideTimerId);
    // Auto-hide individually revealed item after 25 seconds for shoulder-surfing safety
    revealHideTimerId = setTimeout(() => {
      revealedItemId = null;
      renderVaultDashboard();
    }, 25000);
  }
  renderVaultDashboard();
}

async function startUnlockedSession(key) {
  unlockedKey = key;
  decryptedCache.clear();
  for (const item of allVaultItems) {
    if (item.encryptedData) {
      try {
        const jsonStr = await decryptVaultText(item.encryptedData, unlockedKey);
        decryptedCache.set(String(item.id), JSON.parse(jsonStr));
      } catch (_) {}
    }
  }
  unlockExpiresAt = Date.now() + 60000;
  if (unlockTimerId) clearTimeout(unlockTimerId);
  if (unlockCountdownInterval) clearInterval(unlockCountdownInterval);

  unlockTimerId = setTimeout(() => lockVaultNow(), 60000);
  unlockCountdownInterval = setInterval(() => {
    const el = document.getElementById('vault-lock-countdown');
    if (el && unlockedKey) {
      const secs = Math.max(0, Math.ceil((unlockExpiresAt - Date.now()) / 1000));
      el.textContent = `${secs}s`;
    }
  }, 1000);

  renderVaultDashboard();
  if (typeof pendingPinAction === 'function') {
    const fn = pendingPinAction;
    pendingPinAction = null;
    fn();
  }
}

function requireUnlocked(action) {
  if (unlockedKey) {
    action();
    return;
  }
  pendingPinAction = action;
  pinErrorMsg = '';
  showPinModal = true;
  renderVaultDashboard();
}

function formatCardNumber(num) {
  const digits = String(num || '').replace(/\s+/g, '');
  return digits.replace(/(.{4})/g, '$1 ').trim();
}

function copySecret(text, btnEl, label = 'Copied') {
  if (!text) return;
  navigator.clipboard?.writeText(String(text)).then(() => {
    if (btnEl) {
      const orig = btnEl.textContent;
      btnEl.textContent = `✓ ${label}`;
      setTimeout(() => { btnEl.textContent = orig; }, 1600);
    }
  }).catch(() => {});
}

function renderVaultDashboard() {
  const root = document.getElementById('vault-dashboard-root');
  const badge = document.getElementById('tab-count-vault');
  if (badge) badge.textContent = `(${allVaultItems.length})`;
  if (!root) return;

  const isUnlocked = Boolean(unlockedKey);
  const secsLeft = isUnlocked ? Math.max(0, Math.ceil((unlockExpiresAt - Date.now()) / 1000)) : 0;

  const filtered = allVaultItems.filter(item => {
    if (activeVaultTab !== 'all' && item.itemType !== activeVaultTab) return false;
    if (vaultSearch) {
      const q = vaultSearch.toLowerCase();
      return (item.label || '').toLowerCase().includes(q)
        || (item.subtitle || '').toLowerCase().includes(q)
        || (item.last4 || '').includes(q);
    }
    return true;
  });

  root.innerHTML = `
    <div class="health-header-row">
      <div>
        <div class="health-title-row">
          <h2 class="dates-section-title">🔐 Encrypted Vault (Cards &amp; Passwords)</h2>
          <span class="health-pro-pill">${isUnlocked ? `UNLOCKED · <span id="vault-lock-countdown">${secsLeft}s</span>` : 'AES-256 LOCKED'}</span>
        </div>
        <p class="dates-section-subtitle">
          Items are visible in masked form. Enter your Vault PIN to reveal or copy card numbers, CVVs, and passwords. Zero AI exposure.
        </p>
      </div>
      <div style="display:flex; gap:8px; flex-wrap:wrap;">
        ${isUnlocked
          ? `<button class="health-upload-btn" id="vault-lock-now-btn" type="button">🔒 Lock Now</button>`
          : `<button class="health-upload-btn" id="vault-unlock-btn" type="button">🔓 Unlock with PIN</button>`}
        <button class="btn-amber" id="vault-add-card-btn" type="button">+ Add Card</button>
        <button class="btn-amber" id="vault-add-pass-btn" type="button" style="background:rgba(56,189,248,0.2); color:#BAE6FD; border:1px solid rgba(56,189,248,0.45);">+ Add Password</button>
      </div>
    </div>

    <div class="vault-toolbar">
      <div class="health-filter-pills">
        ${[
          ['all', `All (${allVaultItems.length})`],
          ['card', `💳 Cards (${allVaultItems.filter(i => i.itemType === 'card').length})`],
          ['password', `🔑 Passwords (${allVaultItems.filter(i => i.itemType === 'password').length})`]
        ].map(([k, lbl]) => `
          <button class="pill-btn ${activeVaultTab === k ? 'active' : ''}" data-vault-tab="${k}">${lbl}</button>
        `).join('')}
      </div>
      <input type="text" id="vault-search-input" class="health-quick-input" style="max-width:260px;"
        placeholder="Search bank, card last 4, app..." value="${esc(vaultSearch)}">
    </div>

    <div class="vault-grid">
      ${filtered.length === 0
        ? `<div class="empty-state" style="padding: 40px; grid-column: 1 / -1;"><p>No cards or passwords in your Vault yet.</p></div>`
        : filtered.map(item => item.itemType === 'card' ? renderCardTile(item, isUnlocked) : renderPasswordTile(item, isUnlocked)).join('')}
    </div>

    ${showPinModal ? renderPinModalHtml() : ''}
    ${generatedRecoveryCode ? renderRecoveryCodeModalHtml() : ''}
    ${showAddModal ? renderAddVaultModalHtml() : ''}
  `;

  bindVaultEvents();
}

function renderCardTile(item, isUnlocked) {
  const isRevealed = isUnlocked && revealedItemId === String(item.id);
  const secret = isRevealed ? decryptedCache.get(String(item.id)) : null;
  const themeClass = `vault-card-theme-${esc(item.accentColor || 'emerald')}`;
  const maskedNumber = `••••  ••••  ••••  ${esc(item.last4 || '••••')}`;
  const fullNumber = secret?.cardNumber ? formatCardNumber(secret.cardNumber) : maskedNumber;

  return `
    <div class="vault-bank-card ${themeClass}">
      <div class="vault-card-top">
        <div>
          <div class="vault-card-bank">${esc(item.label)}</div>
          <div class="vault-card-network">${esc(item.subtitle || 'Card')}</div>
        </div>
        <div class="vault-card-actions">
          <button type="button" class="vault-icon-btn" data-vault-reveal="${esc(item.id)}" title="${isRevealed ? 'Hide details' : 'Tap to reveal'}">
            ${isRevealed ? '🙈' : '👁'}
          </button>
          <button type="button" class="vault-icon-btn" data-vault-delete="${esc(item.id)}" title="Delete">🗑</button>
        </div>
      </div>

      <div class="vault-card-number">${isRevealed && secret ? esc(fullNumber) : maskedNumber}</div>

      <div class="vault-card-meta-row">
        <div>
          <span class="vault-meta-lbl">EXPIRY</span>
          <span class="vault-meta-val">${isRevealed && secret?.expiry ? esc(secret.expiry) : '••/••'}</span>
        </div>
        <div>
          <span class="vault-meta-lbl">CVV</span>
          <span class="vault-meta-val">${isRevealed && secret?.cvv ? esc(secret.cvv) : '•••'}</span>
        </div>
        <div>
          <span class="vault-meta-lbl">PIN</span>
          <span class="vault-meta-val">${isRevealed && secret?.cardPin ? esc(secret.cardPin) : '••••'}</span>
        </div>
      </div>

      <div class="vault-card-footer">
        <span class="vault-holder">${isRevealed && secret?.cardHolder ? esc(secret.cardHolder) : '••••••••••'}</span>
        <div style="display:flex; gap:6px; flex-wrap:wrap;">
          <button type="button" class="vault-copy-pill" data-copy-field="cardNumber" data-item-id="${esc(item.id)}">📋 Number</button>
          <button type="button" class="vault-copy-pill" data-copy-field="expiry" data-item-id="${esc(item.id)}">📋 Exp</button>
          <button type="button" class="vault-copy-pill" data-copy-field="cvv" data-item-id="${esc(item.id)}">📋 CVV</button>
          <button type="button" class="vault-copy-pill" data-copy-field="cardPin" data-item-id="${esc(item.id)}">📋 PIN</button>
          <button type="button" class="vault-copy-pill" data-copy-all="${esc(item.id)}" style="background:rgba(16,185,129,0.22); border-color:rgba(16,185,129,0.45);">📋 Copy All</button>
        </div>
      </div>
    </div>
  `;
}

function renderPasswordTile(item, isUnlocked) {
  const isRevealed = isUnlocked && revealedItemId === String(item.id);
  const secret = isRevealed ? decryptedCache.get(String(item.id)) : null;
  return `
    <div class="vault-pass-card">
      <div class="vault-card-top">
        <div>
          <div class="vault-card-bank">🔑 ${esc(item.label)}</div>
          <div class="vault-card-network">${esc(item.subtitle || 'Account')}</div>
        </div>
        <div class="vault-card-actions">
          <button type="button" class="vault-icon-btn" data-vault-reveal="${esc(item.id)}" title="${isRevealed ? 'Hide password' : 'Tap to reveal'}">
            ${isRevealed ? '🙈' : '👁'}
          </button>
          <button type="button" class="vault-icon-btn" data-vault-delete="${esc(item.id)}" title="Delete">🗑</button>
        </div>
      </div>
      <div class="vault-pass-secret">
        <span class="vault-meta-lbl">PASSWORD</span>
        <div class="vault-pass-value">${isRevealed && secret?.password ? esc(secret.password) : '••••••••••••'}</div>
      </div>
      <div class="vault-card-footer">
        <span class="vault-holder">${esc(isRevealed ? (secret?.url || '') : '')}</span>
        <div style="display:flex; gap:6px; flex-wrap:wrap;">
          <button type="button" class="vault-copy-pill" data-copy-field="username" data-item-id="${esc(item.id)}">📋 User</button>
          <button type="button" class="vault-copy-pill" data-copy-field="password" data-item-id="${esc(item.id)}">📋 Pass</button>
          <button type="button" class="vault-copy-pill" data-copy-field="url" data-item-id="${esc(item.id)}">📋 URL</button>
          <button type="button" class="vault-copy-pill" data-copy-all="${esc(item.id)}" style="background:rgba(16,185,129,0.22); border-color:rgba(16,185,129,0.45);">📋 Copy All</button>
        </div>
      </div>
    </div>
  `;
}

function renderPinModalHtml() {
  const isSetup = !vaultMeta || !vaultMeta.pinVerifier;
  const hasRecovery = Boolean(vaultMeta && vaultMeta.recoveryBlob);
  return `
    <div class="modal-overlay active" id="vault-pin-overlay">
      <div class="modal-card" style="max-width: 390px;">
        <div class="modal-header">
          <h3 style="font-size:16px; font-weight:800;">
            ${pinRecoveryMode ? '🔑 Recover Vault with Code' : (isSetup ? '🔐 Set Your Vault PIN' : '🔐 Enter Vault PIN')}
          </h3>
          <button class="health-draft-close" id="vault-pin-close">✕</button>
        </div>
        <div class="modal-body">
          ${pinRecoveryMode ? `
            <p style="font-size:12px; color:var(--text-muted); margin-bottom:12px;">
              Enter your one-time Recovery Code (e.g. TD-XXXX-XXXX-XXXX) and choose a new 4–6 digit PIN. All existing Vault items will be re-encrypted automatically.
            </p>
            <input type="text" id="vault-recovery-code-input" class="glass-input"
              placeholder="TD-XXXX-XXXX-XXXX" autocomplete="off" style="text-align:center; font-size:15px; letter-spacing:2px; text-transform:uppercase;">
            <input type="password" inputmode="numeric" maxlength="6" id="vault-recovery-new-pin" class="glass-input"
              placeholder="New 4–6 digit PIN" autocomplete="off" style="text-align:center; font-size:20px; letter-spacing:8px; margin-top:10px;">
          ` : `
            <p style="font-size:12px; color:var(--text-muted); margin-bottom:12px;">
              ${isSetup
                ? 'Create a 4–6 digit PIN to encrypt your cards & passwords with AES-256-GCM. You will also receive a one-time Recovery Code.'
                : 'Enter your 4–6 digit Vault PIN to reveal and copy sensitive details for 60 seconds.'}
            </p>
            <input type="password" inputmode="numeric" maxlength="6" id="vault-pin-input" class="glass-input"
              placeholder="Enter 4–6 digit PIN" autocomplete="off" style="text-align:center; font-size:20px; letter-spacing:8px;">
            ${isSetup ? `
              <input type="password" inputmode="numeric" maxlength="6" id="vault-pin-confirm" class="glass-input"
                placeholder="Confirm PIN" autocomplete="off" style="text-align:center; font-size:20px; letter-spacing:8px; margin-top:10px;">
            ` : ''}
            ${!isSetup && hasRecovery ? `
              <div style="text-align:right; margin-top:8px;">
                <button type="button" id="vault-forgot-pin-btn" style="background:none; border:none; color:#93c5fd; font-size:12px; cursor:pointer; text-decoration:underline;">
                  Forgot PIN? Use Recovery Code
                </button>
              </div>
            ` : ''}
          `}
          ${pinErrorMsg ? `<p style="color:#fca5a5; font-size:12px; margin-top:8px;">${esc(pinErrorMsg)}</p>` : ''}
        </div>
        <div class="modal-footer">
          ${pinRecoveryMode
            ? `<button class="btn-glass" id="vault-recovery-back">Back</button>
               <button class="btn-amber" id="vault-recovery-submit">Reset PIN &amp; Unlock</button>`
            : `<button class="btn-glass" id="vault-pin-cancel">Cancel</button>
               <button class="btn-amber" id="vault-pin-submit">${isSetup ? 'Set PIN & Unlock' : 'Unlock Vault'}</button>`}
        </div>
      </div>
    </div>
  `;
}

function renderRecoveryCodeModalHtml() {
  return `
    <div class="modal-overlay active" id="vault-recovery-show-overlay">
      <div class="modal-card" style="max-width: 400px;">
        <div class="modal-header">
          <h3 style="font-size:16px; font-weight:800;">🔑 Save Your Vault Recovery Code</h3>
          <button class="health-draft-close" id="vault-rec-show-close">✕</button>
        </div>
        <div class="modal-body">
          <p style="font-size:12.5px; color:var(--text-muted); margin-bottom:12px;">
            If you ever forget your Vault PIN, this code is the ONLY way to recover your cards and passwords. Save it somewhere safe — it is shown only once.
          </p>
          <div style="padding:14px; border-radius:12px; background:rgba(16,185,129,0.12); border:1px solid rgba(16,185,129,0.4); text-align:center; font-family:monospace; font-size:18px; font-weight:800; letter-spacing:2px; color:#6ee7b7;">
            ${esc(generatedRecoveryCode)}
          </div>
        </div>
        <div class="modal-footer">
          <button class="btn-glass" id="vault-rec-copy-btn">📋 Copy Code</button>
          <button class="btn-amber" id="vault-rec-done-btn">I Saved It</button>
        </div>
      </div>
    </div>
  `;
}

function renderAddVaultModalHtml() {
  const isCard = addItemType === 'card';
  return `
    <div class="modal-overlay active" id="vault-add-overlay">
      <div class="modal-card" style="max-width: 460px;">
        <div class="modal-header">
          <h3 style="font-size:16px; font-weight:800;">${isCard ? '💳 Add Encrypted Card' : '🔑 Add Encrypted Password'}</h3>
          <button class="health-draft-close" id="vault-add-close">✕</button>
        </div>
        <div class="modal-body" style="display:flex; flex-direction:column; gap:10px;">
          <input type="text" id="vault-label" class="glass-input" placeholder="${isCard ? 'Card / Bank Name (e.g. HDFC Millennia)' : 'App / Website (e.g. GitHub, Gmail)'}">
          ${isCard ? `
            <input type="file" id="vault-scan-input" accept="image/*" capture="environment" style="display:none;">
            <button type="button" class="health-upload-btn" id="vault-scan-card-btn" style="width:100%;">
              📷 Scan Card Photo (On-Device OCR)
            </button>
            <div style="display:flex; gap:8px;">
              <select id="vault-card-network" class="glass-input" style="flex:1;">
                <option value="Visa">Visa</option>
                <option value="Mastercard">Mastercard</option>
                <option value="RuPay">RuPay</option>
                <option value="Amex">Amex</option>
              </select>
              <select id="vault-card-theme" class="glass-input" style="flex:1;">
                <option value="emerald">Emerald Glass</option>
                <option value="sapphire">Sapphire Blue</option>
                <option value="crimson">Crimson Ruby</option>
                <option value="amber">Amber Gold</option>
                <option value="obsidian">Obsidian Dark</option>
              </select>
            </div>
            <input type="text" inputmode="numeric" id="vault-card-number" class="glass-input" placeholder="Card Number (e.g. 4532 1100 2299 4821)">
            <div style="display:flex; gap:8px;">
              <input type="text" id="vault-card-expiry" class="glass-input" placeholder="MM/YY" style="flex:1;">
              <input type="password" inputmode="numeric" maxlength="4" id="vault-card-cvv" class="glass-input" placeholder="CVV" style="flex:1;">
              <input type="password" inputmode="numeric" maxlength="6" id="vault-card-pin" class="glass-input" placeholder="ATM PIN" style="flex:1;">
            </div>
            <input type="text" id="vault-card-holder" class="glass-input" placeholder="Cardholder Name">
          ` : `
            <input type="text" id="vault-pass-user" class="glass-input" placeholder="Username / Email / Phone">
            <div style="display:flex; gap:8px;">
              <input type="text" id="vault-pass-secret" class="glass-input" placeholder="Password" style="flex:1;">
              <button type="button" class="btn-glass" id="vault-gen-pass-btn" style="flex-shrink:0;">🎲 Generate</button>
            </div>
            <input type="text" id="vault-pass-url" class="glass-input" placeholder="Website URL (optional)">
          `}
          <textarea id="vault-notes" class="glass-input" rows="2" placeholder="Private notes (optional)"></textarea>
        </div>
        <div class="modal-footer">
          <button class="btn-glass" id="vault-add-cancel">Cancel</button>
          <button class="btn-amber" id="vault-add-save">🔐 Encrypt &amp; Save</button>
        </div>
      </div>
    </div>
  `;
}

function bindVaultEvents() {
  document.getElementById('vault-unlock-btn')?.addEventListener('click', () => {
    pendingPinAction = null;
    pinErrorMsg = '';
    showPinModal = true;
    renderVaultDashboard();
  });

  document.getElementById('vault-lock-now-btn')?.addEventListener('click', lockVaultNow);

  document.getElementById('vault-add-card-btn')?.addEventListener('click', () => {
    requirePro(() => {
      requireUnlocked(() => {
        addItemType = 'card';
        editingItem = null;
        showAddModal = true;
        renderVaultDashboard();
      });
    });
  });

  document.getElementById('vault-add-pass-btn')?.addEventListener('click', () => {
    requirePro(() => {
      requireUnlocked(() => {
        addItemType = 'password';
        editingItem = null;
        showAddModal = true;
        renderVaultDashboard();
      });
    });
  });

  document.querySelectorAll('[data-vault-tab]').forEach(btn => {
    btn.addEventListener('click', () => {
      activeVaultTab = btn.dataset.vaultTab;
      renderVaultDashboard();
    });
  });

  document.getElementById('vault-search-input')?.addEventListener('input', (e) => {
    vaultSearch = e.target.value;
    renderVaultDashboard();
  });

  document.querySelectorAll('[data-vault-reveal]').forEach(btn => {
    btn.addEventListener('click', () => {
      const id = btn.dataset.vaultReveal;
      requireUnlocked(() => toggleRevealItem(id));
    });
  });

  document.querySelectorAll('[data-copy-field]').forEach(btn => {
    btn.addEventListener('click', () => {
      const id = btn.dataset.itemId;
      const field = btn.dataset.copyField;
      requireUnlocked(() => {
        const secret = decryptedCache.get(String(id));
        if (secret && secret[field]) {
          copySecret(secret[field], btn);
        }
      });
    });
  });

  document.querySelectorAll('[data-copy-all]').forEach(btn => {
    btn.addEventListener('click', () => {
      const id = btn.dataset.copyAll;
      requireUnlocked(() => {
        const item = allVaultItems.find(v => String(v.id) === String(id));
        const secret = decryptedCache.get(String(id));
        if (!item || !secret) return;
        const lines = item.itemType === 'card'
          ? [
              `${item.label} (${item.subtitle || 'Card'})`,
              secret.cardNumber ? `Card: ${formatCardNumber(secret.cardNumber)}` : '',
              secret.expiry ? `Expiry: ${secret.expiry}` : '',
              secret.cvv ? `CVV: ${secret.cvv}` : '',
              secret.cardPin ? `PIN: ${secret.cardPin}` : '',
              secret.cardHolder ? `Holder: ${secret.cardHolder}` : '',
              secret.notes ? `Notes: ${secret.notes}` : ''
            ]
          : [
              item.label,
              secret.username ? `User: ${secret.username}` : '',
              secret.password ? `Password: ${secret.password}` : '',
              secret.url ? `URL: ${secret.url}` : '',
              secret.notes ? `Notes: ${secret.notes}` : ''
            ];
        copySecret(lines.filter(Boolean).join('\n'), btn, 'All Copied');
      });
    });
  });

  document.querySelectorAll('[data-vault-delete]').forEach(btn => {
    btn.addEventListener('click', async () => {
      const id = btn.dataset.vaultDelete;
      if (confirm('Delete this item from your encrypted Vault?')) {
        await deleteVaultItem(id);
      }
    });
  });

  // PIN Modal
  const closePin = () => { showPinModal = false; pendingPinAction = null; pinErrorMsg = ''; pinRecoveryMode = false; renderVaultDashboard(); };
  document.getElementById('vault-pin-close')?.addEventListener('click', closePin);
  document.getElementById('vault-pin-cancel')?.addEventListener('click', closePin);
  document.getElementById('vault-forgot-pin-btn')?.addEventListener('click', () => {
    pinRecoveryMode = true;
    pinErrorMsg = '';
    renderVaultDashboard();
  });
  document.getElementById('vault-recovery-back')?.addEventListener('click', () => {
    pinRecoveryMode = false;
    pinErrorMsg = '';
    renderVaultDashboard();
  });

  document.getElementById('vault-recovery-submit')?.addEventListener('click', async () => {
    const code = document.getElementById('vault-recovery-code-input')?.value?.trim().toUpperCase() || '';
    const newPin = document.getElementById('vault-recovery-new-pin')?.value?.trim() || '';
    if (!code) {
      pinErrorMsg = 'Enter your recovery code.';
      renderVaultDashboard();
      return;
    }
    if (!/^\d{4,6}$/.test(newPin)) {
      pinErrorMsg = 'New PIN must be 4 to 6 digits.';
      renderVaultDashboard();
      return;
    }
    try {
      const oldPin = await recoverPinFromBlob(code, vaultMeta.saltBase64, vaultMeta.recoveryBlob);
      const oldKey = await deriveVaultKey(oldPin, vaultMeta.saltBase64);
      const newSalt = generateSaltBase64();
      const newKey = await deriveVaultKey(newPin, newSalt);
      const newVerifier = await createPinVerifier(newKey);
      const newRecoveryCode = generateRecoveryCode();
      const newRecoveryBlob = await createRecoveryBlob(newPin, newRecoveryCode, newSalt);

      for (const item of allVaultItems) {
        if (!item.encryptedPayload) continue;
        try {
          const plain = await decryptVaultText(item.encryptedPayload, oldKey);
          const reEncrypted = await encryptVaultText(plain, newKey);
          await saveVaultItem({ ...item, encryptedPayload: reEncrypted, updatedAt: Date.now() });
        } catch (_) {}
      }

      vaultMeta = await saveVaultMeta({ saltBase64: newSalt, pinVerifier: newVerifier, recoveryBlob: newRecoveryBlob });
      showPinModal = false;
      pinRecoveryMode = false;
      pinErrorMsg = '';
      generatedRecoveryCode = newRecoveryCode;
      await startUnlockedSession(newKey);
    } catch (_) {
      pinErrorMsg = 'Invalid recovery code.';
      renderVaultDashboard();
    }
  });

  document.getElementById('vault-rec-copy-btn')?.addEventListener('click', async () => {
    if (!generatedRecoveryCode) return;
    try {
      await navigator.clipboard.writeText(generatedRecoveryCode);
      const btn = document.getElementById('vault-rec-copy-btn');
      if (btn) btn.textContent = '✓ Copied!';
    } catch (_) {}
  });
  const closeRecShow = () => { generatedRecoveryCode = null; renderVaultDashboard(); };
  document.getElementById('vault-rec-show-close')?.addEventListener('click', closeRecShow);
  document.getElementById('vault-rec-done-btn')?.addEventListener('click', closeRecShow);

  document.getElementById('vault-pin-submit')?.addEventListener('click', async () => {
    const pin = document.getElementById('vault-pin-input')?.value?.trim() || '';
    if (!/^\d{4,6}$/.test(pin)) {
      pinErrorMsg = 'Please enter a 4 to 6 digit numeric PIN.';
      renderVaultDashboard();
      return;
    }
    const isSetup = !vaultMeta || !vaultMeta.pinVerifier;
    try {
      if (isSetup) {
        const confirmPin = document.getElementById('vault-pin-confirm')?.value?.trim() || '';
        if (pin !== confirmPin) {
          pinErrorMsg = 'PINs do not match.';
          renderVaultDashboard();
          return;
        }
        const saltBase64 = generateSaltBase64();
        const key = await deriveVaultKey(pin, saltBase64);
        const pinVerifier = await createPinVerifier(key);
        const recoveryCode = generateRecoveryCode();
        const recoveryBlob = await createRecoveryBlob(pin, recoveryCode, saltBase64);
        vaultMeta = await saveVaultMeta({ saltBase64, pinVerifier, recoveryBlob });
        showPinModal = false;
        pinErrorMsg = '';
        generatedRecoveryCode = recoveryCode;
        await startUnlockedSession(key);
      } else {
        const key = await verifyPinWithVerifier(pin, vaultMeta.saltBase64, vaultMeta.pinVerifier);
        showPinModal = false;
        pinErrorMsg = '';
        await startUnlockedSession(key);
      }
    } catch (_) {
      pinErrorMsg = 'Incorrect Vault PIN.';
      renderVaultDashboard();
    }
  });

  // Add Modal
  const closeAdd = () => { showAddModal = false; renderVaultDashboard(); };
  document.getElementById('vault-add-close')?.addEventListener('click', closeAdd);
  document.getElementById('vault-add-cancel')?.addEventListener('click', closeAdd);
  document.getElementById('vault-gen-pass-btn')?.addEventListener('click', () => {
    const inp = document.getElementById('vault-pass-secret');
    if (inp) inp.value = generateStrongPassword(16);
  });

  document.getElementById('vault-scan-card-btn')?.addEventListener('click', () => {
    document.getElementById('vault-scan-input')?.click();
  });

  document.getElementById('vault-scan-input')?.addEventListener('change', async (ev) => {
    const file = ev.target.files?.[0];
    if (!file) return;
    const btn = document.getElementById('vault-scan-card-btn');
    if (btn) { btn.disabled = true; btn.textContent = 'Scanning on-device…'; }
    try {
      if (!window.Tesseract) {
        await new Promise((resolve, reject) => {
          const s = document.createElement('script');
          s.src = 'https://cdn.jsdelivr.net/npm/tesseract.js@5/dist/tesseract.min.js';
          s.onload = resolve;
          s.onerror = reject;
          document.head.appendChild(s);
        });
      }
      const { data: { text } } = await window.Tesseract.recognize(file, 'eng');
      const numMatch = text.match(/(?:\d[ -]?){13,19}/);
      if (numMatch) {
        const digits = numMatch[0].replace(/\D/g, '');
        const numInp = document.getElementById('vault-card-number');
        if (numInp && digits.length >= 13) numInp.value = digits;
        const netSel = document.getElementById('vault-card-network');
        if (netSel) {
          if (digits.startsWith('4')) netSel.value = 'Visa';
          else if (digits.startsWith('5') || digits.startsWith('2')) netSel.value = 'Mastercard';
          else if (digits.startsWith('34') || digits.startsWith('37')) netSel.value = 'Amex';
          else if (digits.startsWith('6') || /rupay/i.test(text)) netSel.value = 'RuPay';
        }
      }
      const expMatch = text.match(/\b(0[1-9]|1[0-2])\s*\/\s*(\d{2,4})\b/);
      if (expMatch) {
        const expInp = document.getElementById('vault-card-expiry');
        if (expInp) expInp.value = `${expMatch[1]}/${expMatch[2].slice(-2)}`;
      }
    } catch (err) {
      alert('Card scan failed: ' + err.message);
    } finally {
      if (btn) { btn.disabled = false; btn.textContent = '📷 Scan Card Photo (On-Device OCR)'; }
    }
  });

  document.getElementById('vault-add-save')?.addEventListener('click', async () => {
    if (!unlockedKey) return;
    const label = document.getElementById('vault-label')?.value?.trim();
    if (!label) {
      alert('Please enter a label/name.');
      return;
    }
    const notes = document.getElementById('vault-notes')?.value?.trim() || '';
    let subtitle = '';
    let last4 = '';
    let accentColor = 'emerald';
    let secretPayload = {};

    if (addItemType === 'card') {
      const cardNumber = document.getElementById('vault-card-number')?.value?.replace(/\s+/g, '') || '';
      subtitle = document.getElementById('vault-card-network')?.value || 'Card';
      accentColor = document.getElementById('vault-card-theme')?.value || 'emerald';
      last4 = cardNumber.slice(-4);
      secretPayload = {
        cardNumber,
        expiry: document.getElementById('vault-card-expiry')?.value?.trim() || '',
        cvv: document.getElementById('vault-card-cvv')?.value?.trim() || '',
        cardPin: document.getElementById('vault-card-pin')?.value?.trim() || '',
        cardHolder: document.getElementById('vault-card-holder')?.value?.trim() || '',
        notes
      };
    } else {
      const username = document.getElementById('vault-pass-user')?.value?.trim() || '';
      const password = document.getElementById('vault-pass-secret')?.value || '';
      const url = document.getElementById('vault-pass-url')?.value?.trim() || '';
      subtitle = username;
      secretPayload = { username, password, url, notes };
    }

    const encryptedData = await encryptVaultText(JSON.stringify(secretPayload), unlockedKey);
    const id = String(editingItem?.id || Date.now());
    await saveVaultItem({
      id,
      itemType: addItemType,
      label,
      subtitle,
      last4,
      accentColor,
      encryptedData
    });
    decryptedCache.set(id, secretPayload);
    showAddModal = false;
    renderVaultDashboard();
  });
}

export function initVaultModule() {
  onVaultMetaChanged((meta) => {
    vaultMeta = meta || getVaultMeta();
  });
  onVaultItemsChanged((items) => {
    allVaultItems = Array.isArray(items) ? items : [];
    renderVaultDashboard();
  });
}
