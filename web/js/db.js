/**
 * ThoughtDrop Web Studio - Database & Sync Module
 * Syncs notes with Cloud Firestore when logged in, or LocalStorage when offline/testing.
 */

import { initializeApp, getApps } from 'https://www.gstatic.com/firebasejs/10.12.0/firebase-app.js';
import { 
  getFirestore, 
  collection, 
  doc, 
  setDoc, 
  deleteDoc, 
  getDocs,
  onSnapshot
} from 'https://www.gstatic.com/firebasejs/10.12.0/firebase-firestore.js';
import { getCurrentUser } from './auth.js';

const DEFAULT_FIREBASE_CONFIG = {
  apiKey: "AIzaSyC5Iy3MvBYQyxLnOpnatl_tHFBntFYLFMs",
  authDomain: "thoughtdrop-4f22e.firebaseapp.com",
  projectId: "thoughtdrop-4f22e",
  storageBucket: "thoughtdrop-4f22e.firebasestorage.app",
  messagingSenderId: "599762645775",
  appId: "1:599762645775:web:ac57fbe0c002a5849a047a"
};

let db = null;
let unsubscribeFirestore = null;
let unsubscribeSettings = null;
let unsubscribeHealth = null;
let unsubscribeVault = null;
let unsubscribeVaultMeta = null;
let unsubscribeBills = null;
let unsubscribePro = null;
const notesListeners = [];
const healthListeners = [];
const vaultListeners = [];
const vaultMetaListeners = [];
const billsListeners = [];
const proListeners = [];
let cachedNotes = [];
let cachedHealthEntries = [];
let cachedVaultItems = [];
let cachedVaultMeta = null;
let cachedBills = [];

export async function initDb(user) {
  if (unsubscribeFirestore) {
    unsubscribeFirestore();
    unsubscribeFirestore = null;
  }
  if (unsubscribeSettings) {
    unsubscribeSettings();
    unsubscribeSettings = null;
  }
  if (unsubscribeHealth) {
    unsubscribeHealth();
    unsubscribeHealth = null;
  }
  if (unsubscribeVault) {
    unsubscribeVault();
    unsubscribeVault = null;
  }
  if (unsubscribeVaultMeta) {
    unsubscribeVaultMeta();
    unsubscribeVaultMeta = null;
  }

  const activeUser = user || getCurrentUser();

  let fbConfigStr = localStorage.getItem('thoughtdrop_firebase_config');
  if (!fbConfigStr) {
    try {
      const mod = await import('./firebase-config.js');
      if (mod.firebaseConfig) {
        fbConfigStr = JSON.stringify(mod.firebaseConfig);
        localStorage.setItem('thoughtdrop_firebase_config', fbConfigStr);
      }
    } catch (e) {
      fbConfigStr = JSON.stringify(DEFAULT_FIREBASE_CONFIG);
      localStorage.setItem('thoughtdrop_firebase_config', fbConfigStr);
    }
  }
  if (!fbConfigStr) {
    fbConfigStr = JSON.stringify(DEFAULT_FIREBASE_CONFIG);
  }

  // Immediately render local cache so UI never stalls waiting for cloud handshake
  loadLocalNotes();
  loadLocalHealth();
  loadLocalVault();
  loadLocalVaultMeta();

  if (fbConfigStr && activeUser && activeUser.isCloud) {
    try {
      const config = JSON.parse(fbConfigStr);
      const app = getApps().length === 0 ? initializeApp(config) : getApps()[0];
      db = getFirestore(app);

      // Reconcile and upload any local notes created while offline, respecting deleted tombstones
      const localStr = localStorage.getItem('thoughtdrop_local_notes');
      if (localStr) {
        try {
          const localList = JSON.parse(localStr);
          if (Array.isArray(localList) && localList.length > 0) {
            // Check deleted_notes collection to avoid re-uploading notes deleted on Android
            const deletedSnap = await getDocs(collection(db, 'users', activeUser.uid, 'deleted_notes')).catch(() => null);
            const deletedIds = new Set();
            if (deletedSnap) {
              deletedSnap.forEach(d => deletedIds.add(d.id));
            }

            for (const localNote of localList) {
              if (localNote.id !== 'sample_note_1') {
                const noteId = String(localNote.id || localNote.createdAt || Date.now());
                if (!deletedIds.has(noteId)) {
                  const docRef = doc(db, 'users', activeUser.uid, 'notes', noteId);
                  await setDoc(docRef, { ...localNote, id: noteId }, { merge: true }).catch(() => {});
                }
              }
            }
          }
        } catch (_) {}
      }

      // 1. Real-time Notes Listener (Listens to all notes without restrictive order queries that can omit docs)
      const notesRef = collection(db, 'users', activeUser.uid, 'notes');

      unsubscribeFirestore = onSnapshot(notesRef, (snapshot) => {
        cachedNotes = snapshot.docs.map(doc => ({
          id: doc.id,
          ...doc.data()
        })).filter(n => !n.isDeleted);
        // Sort: pinned first, then newest
        cachedNotes.sort((a, b) => {
          if (a.isPinned && !b.isPinned) return -1;
          if (!a.isPinned && b.isPinned) return 1;
          return (b.createdAt || 0) - (a.createdAt || 0);
        });
        saveLocalNotes();
        notifyNotesChanged();
      }, (err) => {
        console.error("Firestore listener error, falling back to local:", err);
        loadLocalNotes();
      });

      // 2. Real-time AI Keys Sync from Phone App
      const settingsRef = doc(db, 'users', activeUser.uid, 'settings', 'ai_keys');
      unsubscribeSettings = onSnapshot(settingsRef, (docSnap) => {
        if (docSnap.exists()) {
          const data = docSnap.data();
          let changed = false;
          if (data.geminiApiKey) {
            localStorage.setItem('thoughtdrop_gemini_key', data.geminiApiKey);
            changed = true;
          }
          if (data.groqApiKey) {
            localStorage.setItem('thoughtdrop_groq_key', data.groqApiKey);
            changed = true;
          }
          if (Array.isArray(data.geminiPool) && data.geminiPool.length > 0) {
            // Intelligently merge remote keys with local usage stats
            const localPoolStr = localStorage.getItem('thoughtdrop_gemini_pool');
            let localPool = [];
            try { if (localPoolStr) localPool = JSON.parse(localPoolStr); } catch (_) {}
            const merged = data.geminiPool.map(r => {
              const l = localPool.find(item => item.id === r.id || item.key === r.key);
              if (l) {
                return {
                  ...r,
                  promptTokens: Math.max(r.promptTokens || 0, l.promptTokens || 0),
                  candidatesTokens: Math.max(r.candidatesTokens || 0, l.candidatesTokens || 0),
                  totalTokens: Math.max(r.totalTokens || 0, l.totalTokens || 0),
                  callCount: Math.max(r.callCount || 0, l.callCount || 0)
                };
              }
              return r;
            });
            localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify(merged));
            changed = true;
          }
          if (Array.isArray(data.groqPool) && data.groqPool.length > 0) {
            const localPoolStr = localStorage.getItem('thoughtdrop_groq_pool');
            let localPool = [];
            try { if (localPoolStr) localPool = JSON.parse(localPoolStr); } catch (_) {}
            const merged = data.groqPool.map(r => {
              const l = localPool.find(item => item.id === r.id || item.key === r.key);
              if (l) {
                return {
                  ...r,
                  promptTokens: Math.max(r.promptTokens || 0, l.promptTokens || 0),
                  candidatesTokens: Math.max(r.candidatesTokens || 0, l.candidatesTokens || 0),
                  totalTokens: Math.max(r.totalTokens || 0, l.totalTokens || 0),
                  callCount: Math.max(r.callCount || 0, l.callCount || 0)
                };
              }
              return r;
            });
            localStorage.setItem('thoughtdrop_groq_pool', JSON.stringify(merged));
            changed = true;
          }
          if (data.selectedModel) {
            localStorage.setItem('thoughtdrop_selected_model', data.selectedModel);
            changed = true;
          }
          if (data.selectedEngine) {
            localStorage.setItem('thoughtdrop_selected_engine', data.selectedEngine);
            changed = true;
          }
          if (data.preferredLanguage) {
            localStorage.setItem('thoughtdrop_preferred_language', data.preferredLanguage);
            changed = true;
          }
          if (data.outputLanguageMode) {
            localStorage.setItem('thoughtdrop_output_language_mode', data.outputLanguageMode);
            changed = true;
          }
          if (changed && typeof window.onAiKeysSynced === 'function') {
            window.onAiKeysSynced(data);
          }
        }
      }, (err) => {
        console.warn("Firestore settings sync notice:", err);
      });

      // 3. Real-time Health Entries Listener
      const healthRef = collection(db, 'users', activeUser.uid, 'health_entries');
      unsubscribeHealth = onSnapshot(healthRef, (snapshot) => {
        cachedHealthEntries = snapshot.docs.map(d => ({
          id: d.id,
          ...d.data()
        })).filter(h => !h.isDeleted);
        cachedHealthEntries.sort((a, b) => (b.recordedAt || 0) - (a.recordedAt || 0));
        saveLocalHealth();
        notifyHealthChanged();
      }, (err) => {
        console.warn("Firestore health listener notice, falling back to local:", err);
        loadLocalHealth();
      });

      // 4. Real-time Vault Items & Meta Listeners
      const vaultRef = collection(db, 'users', activeUser.uid, 'vault_items');
      unsubscribeVault = onSnapshot(vaultRef, (snapshot) => {
        cachedVaultItems = snapshot.docs.map(d => ({
          id: d.id,
          ...d.data()
        })).filter(v => !v.isDeleted);
        cachedVaultItems.sort((a, b) => (b.updatedAt || b.createdAt || 0) - (a.updatedAt || a.createdAt || 0));
        saveLocalVault();
        notifyVaultChanged();
      }, (err) => {
        console.warn("Firestore vault listener notice:", err);
        loadLocalVault();
      });

      const vaultMetaRef = doc(db, 'users', activeUser.uid, 'settings', 'vault_meta');
      unsubscribeVaultMeta = onSnapshot(vaultMetaRef, (docSnap) => {
        if (docSnap.exists()) {
          cachedVaultMeta = docSnap.data();
          saveLocalVaultMeta();
          notifyVaultMetaChanged();
        }
      }, () => {});

      const billsRef = collection(db, 'users', activeUser.uid, 'bill_items');
      unsubscribeBills = onSnapshot(billsRef, (snapshot) => {
        cachedBills = snapshot.docs.map(d => ({
          id: d.id,
          ...d.data()
        })).filter(b => !b.isDeleted);
        cachedBills.sort((a, b) => (b.dateStr || '').localeCompare(a.dateStr || '') || (b.createdAt || 0) - (a.createdAt || 0));
        saveLocalBills();
        notifyBillsChanged();
      }, () => {
        loadLocalBills();
      });

      if (unsubscribePro) { unsubscribePro(); unsubscribePro = null; }
      const entitlementRef = doc(db, 'users', activeUser.uid, 'settings', 'entitlement');
      unsubscribePro = onSnapshot(entitlementRef, (docSnap) => {
        if (docSnap.exists() && docSnap.data()?.isPro === true) {
          localStorage.setItem('thoughtdrop_pro_unlocked', 'true');
          localStorage.setItem('thoughtdrop_health_pro_unlocked', 'true');
          notifyProChanged();
        } else if (isProUnlocked()) {
          setProUnlocked(true, localStorage.getItem('thoughtdrop_pro_via') || 'cloud');
        }
      }, () => {});

      return;
    } catch (e) {
      console.warn("Firestore init failed:", e);
    }
  }

  // Load from local storage
  loadLocalNotes();
  loadLocalHealth();
  loadLocalVault();
  loadLocalVaultMeta();
  loadLocalBills();
}

function loadLocalNotes() {
  const localStr = localStorage.getItem('thoughtdrop_local_notes');
  if (localStr) {
    try {
      cachedNotes = JSON.parse(localStr);
    } catch (e) {
      cachedNotes = [];
    }
  } else {
    // Seed initial demo note if completely empty
    cachedNotes = [
      {
        id: 'sample_note_1',
        title: 'ThoughtDrop Web Studio Architecture',
        category: 'Strategy',
        summary: 'Cloud-synced optical glass studio for ThoughtDrop notes, providing frictionless note-taking, AI refinement, and executive PDF memos.',
        keyPoints: [
          'Direct Google login linking Android device and PC browser',
          'Client-side BYOK Gemini AI integration for instant note structuring',
          'Publication-grade executive PDF export in signature Crimson HUD theme',
          'Deployable to Cloudflare Pages or GitHub Pages with zero build step'
        ],
        actionItems: [
          'Verify Gemini API key in Settings modal',
          'Test creating a new note and clicking Refine with AI',
          'Connect Firebase project credentials for live two-way sync'
        ],
        transcript: 'Testing the web companion studio for ThoughtDrop. Everything should feel fast, responsive, and private.',
        isPinned: true,
        createdAt: Date.now() - 3600000
      }
    ];
    saveLocalNotes();
  }
  notifyNotesChanged();
}

function saveLocalNotes() {
  localStorage.setItem('thoughtdrop_local_notes', JSON.stringify(cachedNotes));
}

export function sanitizeForFirestore(obj) {
  if (!obj || typeof obj !== 'object') return obj;
  const clean = {};
  for (const [k, v] of Object.entries(obj)) {
    if (v !== undefined) {
      clean[k] = v;
    }
  }
  return clean;
}

export async function saveNote(note, user) {
  const activeUser = user || getCurrentUser();
  const noteId = note.id ? String(note.id) : String(note.createdAt || Date.now());
  const noteData = sanitizeForFirestore({
    ...note,
    id: noteId,
    createdAt: note.createdAt || Date.now(),
    updatedAt: Date.now()
  });

  // Ensure Firestore is connected if user is signed in
  if (!db && activeUser && activeUser.isCloud) {
    try {
      const fbConfigStr = localStorage.getItem('thoughtdrop_firebase_config') || JSON.stringify(DEFAULT_FIREBASE_CONFIG);
      const config = JSON.parse(fbConfigStr);
      const app = getApps().length === 0 ? initializeApp(config) : getApps()[0];
      db = getFirestore(app);
    } catch (_) {}
  }

  // Optimistic local save FIRST so Web UI updates instantly without waiting on network
  const existingIdx = cachedNotes.findIndex(n => String(n.id) === String(noteId));
  if (existingIdx >= 0) {
    cachedNotes[existingIdx] = noteData;
  } else {
    cachedNotes.unshift(noteData);
  }
  saveLocalNotes();
  notifyNotesChanged();

  if (db && activeUser && activeUser.isCloud) {
    try {
      const docRef = doc(db, 'users', activeUser.uid, 'notes', noteId);
      await setDoc(docRef, noteData, { merge: true });
      // Clean up tombstone if present
      const tombstoneRef = doc(db, 'users', activeUser.uid, 'deleted_notes', noteId);
      deleteDoc(tombstoneRef).catch(() => {});
    } catch (err) {
      console.error("Firestore save failed, saved locally:", err);
      if (typeof window.showSyncWarning === 'function') {
        window.showSyncWarning("Cloud sync error: " + err.message);
      }
    }
  } else if (!activeUser || !activeUser.isCloud) {
    if (typeof window.showSyncWarning === 'function') {
      window.showSyncWarning("Saved locally. Click 'Sign in with Google' to sync with your phone.");
    }
  }

  return noteData;
}

export async function deleteNote(noteId, user) {
  const activeUser = user || getCurrentUser();
  const idStr = String(noteId);
  const rawTs = idStr.replace(/^note_/, '');

  if (db && activeUser && activeUser.isCloud) {
    try {
      // 1. Delete note document(s) from Firestore
      const docRef1 = doc(db, 'users', activeUser.uid, 'notes', idStr);
      await deleteDoc(docRef1);

      if (rawTs !== idStr) {
        const docRef2 = doc(db, 'users', activeUser.uid, 'notes', rawTs);
        await deleteDoc(docRef2).catch(() => {});
      } else {
        const docRef2 = doc(db, 'users', activeUser.uid, 'notes', 'note_' + idStr);
        await deleteDoc(docRef2).catch(() => {});
      }

      // 2. Add to deleted_notes tombstone collection so phone immediately purges it
      const tombstoneData = { id: idStr, deletedAt: Date.now() };
      const tombstoneRef1 = doc(db, 'users', activeUser.uid, 'deleted_notes', idStr);
      await setDoc(tombstoneRef1, tombstoneData).catch(() => {});

      if (rawTs !== idStr) {
        const tombstoneRef2 = doc(db, 'users', activeUser.uid, 'deleted_notes', rawTs);
        await setDoc(tombstoneRef2, tombstoneData).catch(() => {});
      }
    } catch (err) {
      console.error("Firestore delete failed:", err);
    }
  }

  cachedNotes = cachedNotes.filter(n => String(n.id) !== idStr && String(n.id) !== rawTs);
  saveLocalNotes();
  notifyNotesChanged();
}

export async function togglePinNote(noteId, user) {
  const activeUser = user || getCurrentUser();
  const note = cachedNotes.find(n => n.id === noteId);
  if (!note) return;

  const updated = { ...note, isPinned: !note.isPinned };
  await saveNote(updated, activeUser);
}

export function onNotesChanged(callback) {
  notesListeners.push(callback);
  callback(cachedNotes);
}

function notifyNotesChanged() {
  notesListeners.forEach(cb => cb(cachedNotes));
}

export async function saveAiKeysToFirestore() {
  const activeUser = getCurrentUser();
  if (activeUser && activeUser.isCloud && db) {
    try {
      const geminiPoolStr = localStorage.getItem('thoughtdrop_gemini_pool');
      const groqPoolStr = localStorage.getItem('thoughtdrop_groq_pool');
      const geminiKey = localStorage.getItem('thoughtdrop_gemini_key') || '';
      const groqKey = localStorage.getItem('thoughtdrop_groq_key') || '';
      const selectedModel = localStorage.getItem('thoughtdrop_selected_model') || 'gemini-4-hydrogen';
      const selectedEngine = localStorage.getItem('thoughtdrop_selected_engine') || 'auto';
      const preferredLanguage = localStorage.getItem('thoughtdrop_preferred_language') || 'auto';
      const outputLanguageMode = localStorage.getItem('thoughtdrop_output_language_mode') || 'same';

      let geminiPool = [];
      let groqPool = [];
      try { if (geminiPoolStr) geminiPool = JSON.parse(geminiPoolStr); } catch (_) {}
      try { if (groqPoolStr) groqPool = JSON.parse(groqPoolStr); } catch (_) {}

      const settingsRef = doc(db, 'users', activeUser.uid, 'settings', 'ai_keys');
      await setDoc(settingsRef, {
        geminiApiKey: geminiKey,
        groqApiKey: groqKey,
        geminiPool: geminiPool,
        groqPool: groqPool,
        selectedModel: selectedModel,
        selectedEngine: selectedEngine,
        preferredLanguage: preferredLanguage,
        outputLanguageMode: outputLanguageMode,
        updatedAt: Date.now()
      }, { merge: true });
    } catch (err) {
      console.warn("Failed to push AI keys to Firestore:", err);
    }
  }
}
if (typeof window !== 'undefined') {
  window.syncAiKeysToFirestore = saveAiKeysToFirestore;
}

// ==========================================
// HEALTH ENTRIES & PRO GATE
// ==========================================
function loadLocalHealth() {
  try {
    const str = localStorage.getItem('thoughtdrop_local_health');
    cachedHealthEntries = str ? JSON.parse(str) : [];
  } catch (_) {
    cachedHealthEntries = [];
  }
  notifyHealthChanged();
}

function saveLocalHealth() {
  try {
    localStorage.setItem('thoughtdrop_local_health', JSON.stringify(cachedHealthEntries));
  } catch (_) {}
}

export function onHealthEntriesChanged(callback) {
  healthListeners.push(callback);
  callback(cachedHealthEntries);
}

function notifyHealthChanged() {
  healthListeners.forEach(cb => cb(cachedHealthEntries));
}

export async function saveHealthEntry(entry, user) {
  const activeUser = user || getCurrentUser();
  const idStr = String(entry.id || entry.recordedAt || Date.now());
  const payload = {
    ...entry,
    id: idStr,
    recordedAt: entry.recordedAt || Date.now(),
    updatedAt: Date.now()
  };

  const idx = cachedHealthEntries.findIndex(e => String(e.id) === idStr);
  if (idx >= 0) {
    cachedHealthEntries[idx] = payload;
  } else {
    cachedHealthEntries.unshift(payload);
  }
  cachedHealthEntries.sort((a, b) => (b.recordedAt || 0) - (a.recordedAt || 0));
  saveLocalHealth();
  notifyHealthChanged();

  if (activeUser && activeUser.isCloud && db) {
    try {
      const docRef = doc(db, 'users', activeUser.uid, 'health_entries', idStr);
      await setDoc(docRef, sanitizeForFirestore(payload), { merge: true });
    } catch (err) {
      console.error("Failed to sync health entry to Firestore:", err);
    }
  }
  return payload;
}

export async function deleteHealthEntry(entryId, user) {
  const activeUser = user || getCurrentUser();
  const idStr = String(entryId);
  cachedHealthEntries = cachedHealthEntries.filter(e => String(e.id) !== idStr);
  saveLocalHealth();
  notifyHealthChanged();

  if (activeUser && activeUser.isCloud && db) {
    try {
      const docRef = doc(db, 'users', activeUser.uid, 'health_entries', idStr);
      await deleteDoc(docRef);
    } catch (err) {
      console.error("Failed to delete health entry from Firestore:", err);
    }
  }
}

export function isProUnlocked() {
  return localStorage.getItem('thoughtdrop_pro_unlocked') === 'true'
    || localStorage.getItem('thoughtdrop_health_pro_unlocked') === 'true';
}

export async function setProUnlocked(unlocked, via = 'promo_code', user = null) {
  localStorage.setItem('thoughtdrop_pro_unlocked', String(Boolean(unlocked)));
  localStorage.setItem('thoughtdrop_health_pro_unlocked', String(Boolean(unlocked)));
  if (via) localStorage.setItem('thoughtdrop_pro_via', via);
  notifyProChanged();

  const activeUser = user || getCurrentUser();
  if (unlocked && activeUser && activeUser.isCloud && db) {
    try {
      const ref = doc(db, 'users', activeUser.uid, 'settings', 'entitlement');
      await setDoc(ref, { isPro: true, unlockedVia: via, updatedAt: Date.now() }, { merge: true });
    } catch (err) {
      console.warn('Failed to sync Pro entitlement to Firestore:', err);
    }
  }
}

export function onProChanged(cb) {
  proListeners.push(cb);
  cb(isProUnlocked());
}

function notifyProChanged() {
  const val = isProUnlocked();
  proListeners.forEach(cb => cb(val));
}

export function isHealthProUnlocked() {
  return isProUnlocked();
}

export function setHealthProUnlocked(unlocked) {
  return setProUnlocked(unlocked, unlocked ? 'legacy' : '');
}

// ==========================================
// ENCRYPTED VAULT (CARDS & PASSWORDS)
// ==========================================
function loadLocalVault() {
  try {
    const str = localStorage.getItem('thoughtdrop_local_vault');
    cachedVaultItems = str ? JSON.parse(str) : [];
  } catch (_) {
    cachedVaultItems = [];
  }
  notifyVaultChanged();
}

function saveLocalVault() {
  try {
    localStorage.setItem('thoughtdrop_local_vault', JSON.stringify(cachedVaultItems));
  } catch (_) {}
}

function loadLocalVaultMeta() {
  try {
    const str = localStorage.getItem('thoughtdrop_vault_meta');
    cachedVaultMeta = str ? JSON.parse(str) : null;
  } catch (_) {
    cachedVaultMeta = null;
  }
  notifyVaultMetaChanged();
}

function saveLocalVaultMeta() {
  try {
    if (cachedVaultMeta) {
      localStorage.setItem('thoughtdrop_vault_meta', JSON.stringify(cachedVaultMeta));
    }
  } catch (_) {}
}

export function onVaultItemsChanged(callback) {
  vaultListeners.push(callback);
  callback(cachedVaultItems);
}

function notifyVaultChanged() {
  vaultListeners.forEach(cb => cb(cachedVaultItems));
}

export function onVaultMetaChanged(callback) {
  vaultMetaListeners.push(callback);
  callback(cachedVaultMeta);
}

function notifyVaultMetaChanged() {
  vaultMetaListeners.forEach(cb => cb(cachedVaultMeta));
}

export function getVaultMeta() {
  return cachedVaultMeta;
}

export async function saveVaultMeta(meta, user) {
  const activeUser = user || getCurrentUser();
  cachedVaultMeta = { ...meta, updatedAt: Date.now() };
  saveLocalVaultMeta();
  notifyVaultMetaChanged();

  if (activeUser && activeUser.isCloud && db) {
    try {
      const ref = doc(db, 'users', activeUser.uid, 'settings', 'vault_meta');
      await setDoc(ref, sanitizeForFirestore(cachedVaultMeta), { merge: true });
    } catch (err) {
      console.error("Failed to sync vault meta to Firestore:", err);
    }
  }
  return cachedVaultMeta;
}

export async function saveVaultItem(item, user) {
  const activeUser = user || getCurrentUser();
  const idStr = String(item.id || Date.now());
  const payload = {
    ...item,
    id: idStr,
    createdAt: item.createdAt || Date.now(),
    updatedAt: Date.now()
  };

  const idx = cachedVaultItems.findIndex(v => String(v.id) === idStr);
  if (idx >= 0) {
    cachedVaultItems[idx] = payload;
  } else {
    cachedVaultItems.unshift(payload);
  }
  cachedVaultItems.sort((a, b) => (b.updatedAt || b.createdAt || 0) - (a.updatedAt || a.createdAt || 0));
  saveLocalVault();
  notifyVaultChanged();

  if (activeUser && activeUser.isCloud && db) {
    try {
      const ref = doc(db, 'users', activeUser.uid, 'vault_items', idStr);
      await setDoc(ref, sanitizeForFirestore(payload), { merge: true });
    } catch (err) {
      console.error("Failed to sync vault item to Firestore:", err);
    }
  }
  return payload;
}

export async function deleteVaultItem(itemId, user) {
  const activeUser = user || getCurrentUser();
  const idStr = String(itemId);
  cachedVaultItems = cachedVaultItems.filter(v => String(v.id) !== idStr);
  saveLocalVault();
  notifyVaultChanged();

  if (activeUser && activeUser.isCloud && db) {
    try {
      const ref = doc(db, 'users', activeUser.uid, 'vault_items', idStr);
      await deleteDoc(ref);
    } catch (err) {
      console.error("Failed to delete vault item from Firestore:", err);
    }
  }
}

export function exportAllDataJson() {
  const backup = {
    app: 'ThoughtDrop',
    version: 1,
    exportedAt: new Date().toISOString(),
    notes: cachedNotes || [],
    healthEntries: cachedHealthEntries || [],
    vaultMeta: getVaultMeta(),
    vaultItems: cachedVaultItems || [],
    bills: cachedBills || []
  };
  return JSON.stringify(backup, null, 2);
}

// ==========================================
// BILLS, SUBSCRIPTIONS & RECEIPTS
// ==========================================

function loadLocalBills() {
  try {
    const raw = localStorage.getItem('thoughtdrop_local_bills');
    cachedBills = raw ? JSON.parse(raw) : [];
  } catch (_) {
    cachedBills = [];
  }
  notifyBillsChanged();
}

function saveLocalBills() {
  try {
    localStorage.setItem('thoughtdrop_local_bills', JSON.stringify(cachedBills));
  } catch (_) {}
}

function notifyBillsChanged() {
  billsListeners.forEach(cb => cb([...cachedBills]));
}

export function onBillsChanged(cb) {
  billsListeners.push(cb);
  cb([...cachedBills]);
}

export async function saveBillItem(bill, user) {
  const activeUser = user || getCurrentUser();
  const idStr = String(bill.id || `bill_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`);
  const payload = {
    ...bill,
    id: idStr,
    createdAt: bill.createdAt || Date.now(),
    updatedAt: Date.now()
  };

  const idx = cachedBills.findIndex(b => String(b.id) === idStr);
  if (idx >= 0) {
    cachedBills[idx] = payload;
  } else {
    cachedBills.unshift(payload);
  }
  cachedBills.sort((a, b) => (b.dateStr || '').localeCompare(a.dateStr || '') || (b.createdAt || 0) - (a.createdAt || 0));
  saveLocalBills();
  notifyBillsChanged();

  if (activeUser && activeUser.isCloud && db) {
    try {
      const ref = doc(db, 'users', activeUser.uid, 'bill_items', idStr);
      await setDoc(ref, sanitizeForFirestore(payload), { merge: true });
    } catch (err) {
      console.error("Failed to sync bill to Firestore:", err);
    }
  }
  return payload;
}

export async function deleteBillItem(billId, user) {
  const activeUser = user || getCurrentUser();
  const idStr = String(billId);
  cachedBills = cachedBills.filter(b => String(b.id) !== idStr);
  saveLocalBills();
  notifyBillsChanged();

  if (activeUser && activeUser.isCloud && db) {
    try {
      const ref = doc(db, 'users', activeUser.uid, 'bill_items', idStr);
      await deleteDoc(ref);
    } catch (err) {
      console.error("Failed to delete bill from Firestore:", err);
    }
  }
}
