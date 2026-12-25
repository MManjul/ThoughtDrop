/**
 * ThoughtDrop Web Studio - Main Application Controller
 * High-fidelity Phone UI Parity (Base #070A08, Living Caustics Emerald/Amber, Floating Studio Dock)
 */

import { initAuth, loginWithGoogle, authorizeGoogleCalendar, logout, getCurrentUser, onUserChanged } from './auth.js';
import { initDb, saveNote, deleteNote, togglePinNote, onNotesChanged, saveAiKeysToFirestore, exportAllDataJson } from './db.js';
import { refineTextWithAI, refineAudioWithAI, batchReclassifyNotes, getGeminiKeys, getGroqKeys, getSelectedModel, getSelectedEngine, getPreferredLanguage, getOutputLanguageMode, calculateEstimatedCost, resetTokenStats } from './ai.js';
import { syncEventToGoogleCalendar, buildGoogleCalendarUrl, getStoredCalendarToken } from './calendar.js';
import { exportNotePdf } from './pdf.js';
import { initHealthModule } from './health.js';
import { initVaultModule } from './vault.js';
import { initBillsModule, renderBillsDashboard } from './bills.js';
import { initProModule, requirePro, openProUpgradeModal } from './pro.js';
import { initHeroOrb, setOrbState } from './orb.js';

let allNotes = [];
let activeSection = 'notes'; // 'notes' | 'dates' | 'health' | 'vault'
let activeSmartFilter = 'all'; // 'all', 'voice', 'tasks', 'pinned'
let selectedCategory = 'all';
let searchQuery = '';
let currentEditingNote = null;
let currentSharingNote = null;
let recognition = null;
let isRecording = false;
let attachedImageBase64 = null;
let mediaRecorder = null;
let audioChunks = [];
let recordedAudioBase64 = null;
let recordedAudioMimeType = 'audio/webm';
let baseTextBeforeRecording = '';
let speechFinalTranscript = '';

// Initialize on DOM Ready
function initApp() {
  setupEventListeners();
  setupSpeechRecognition();
  setupCameraUpload();
  initAuth();
  initHealthModule();
  initVaultModule();
  initBillsModule();
  initHeroOrb('hero-orb-canvas');
  initProModule((unlocked) => {
    const pill = document.getElementById('settings-pro-banner');
    if (pill) {
      pill.innerHTML = unlocked
        ? '✨ <strong>ThoughtDrop Pro Active</strong> — Health AI, Vault, Bills, PDF &amp; Backups unlocked'
        : '🔒 <strong>Unlock ThoughtDrop Pro</strong> — Tap to enter License/Promo Code or link Android purchase';
    }
  });

  onUserChanged((user) => {
    updateAuthUI(user);
    initDb(user);
  });

  onNotesChanged((notes) => {
    allNotes = notes;
    renderNotesGrid();
    maybeRunOneTimeSmartReorg(notes);
    if (currentEditingNote) {
      const refreshed = allNotes.find(n => n.id === currentEditingNote.id);
      if (refreshed) {
        currentEditingNote = refreshed;
        populateDetailView(refreshed);
      }
    }
  });
}

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', initApp);
} else {
  initApp();
}

function setupEventListeners() {
  // Global Escape Key Listener
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' || e.key === 'Esc') {
      closeAllModals();
    }
  });

  // Top Avatar Button -> Opens Settings & Account
  document.getElementById('auth-avatar-btn')?.addEventListener('click', () => {
    openSettingsModal();
  });

  // Top Sync Pill -> Opens Settings & Account
  document.getElementById('sync-status-pill')?.addEventListener('click', () => {
    openSettingsModal();
  });

  // Filter Tune Button -> Opens Settings
  document.getElementById('filter-tune-btn')?.addEventListener('click', () => {
    openSettingsModal();
  });

  // Google Sign-in button inside settings modal
  document.getElementById('auth-btn')?.addEventListener('click', async () => {
    const user = getCurrentUser();
    if (user && user.isCloud) {
      if (confirm(`Signed in as ${user.displayName} (${user.email || 'Google'}). Do you want to sign out?`)) {
        await logout();
      }
    } else {
      try {
        await loginWithGoogle();
      } catch (err) {
        if (err.code === 'auth/unauthorized-domain') {
          alert(`Google Sign-In Notice:\nDomain "${window.location.hostname}" is not yet authorized in your Firebase Project.\nPlease add it in Firebase Console -> Authentication -> Authorized Domains.`);
        } else {
          alert("Google Sign-in failed: " + err.message);
        }
      }
    }
  });

  // Logout button
  document.getElementById('logout-btn')?.addEventListener('click', async () => {
    if (confirm("Are you sure you want to sign out of Google?")) {
      await logout();
    }
  });

  // Settings Modal triggers
  document.getElementById('close-settings-btn')?.addEventListener('click', closeSettingsModal);
  document.getElementById('save-settings-btn')?.addEventListener('click', saveSettings);
  document.getElementById('add-gemini-key-btn')?.addEventListener('click', () => window.addGeminiKeyFromInput?.());
  document.getElementById('add-groq-key-btn')?.addEventListener('click', () => window.addGroqKeyFromInput?.());
  document.getElementById('export-backup-btn')?.addEventListener('click', () => {
    requirePro(() => {
      const json = exportAllDataJson();
      const blob = new Blob([json], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `thoughtdrop-backup-${new Date().toISOString().slice(0, 10)}.json`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
    });
  });

  document.getElementById('settings-pro-banner')?.addEventListener('click', () => {
    requirePro(() => {});
  });

  // Search Capsule Input
  document.getElementById('search-input')?.addEventListener('input', (e) => {
    searchQuery = e.target.value.toLowerCase().trim();
    renderNotesGrid();
  });

  // Top-Level 2-Section Switcher (Notes vs. Important Dates)
  document.getElementById('section-switcher')?.addEventListener('click', (e) => {
    const btn = e.target.closest('.section-tab-btn');
    if (!btn) return;
    switchTopSection(btn.dataset.section || 'notes');
  });

  // Filter Pills (All, Voice, Tasks, Pinned, and Tags)
  document.getElementById('filter-pills-row')?.addEventListener('click', (e) => {
    const pill = e.target.closest('.pill-btn');
    if (!pill) return;

    document.querySelectorAll('.pill-btn').forEach(p => p.classList.remove('active'));
    pill.classList.add('active');

    const filter = pill.dataset.filter;
    const cat = pill.dataset.category;

    if (filter) {
      activeSmartFilter = filter;
      selectedCategory = 'all';
    } else if (cat) {
      activeSmartFilter = 'category';
      selectedCategory = cat;
    }

    renderNotesGrid();
  });

  // Hero Synthesizer Card Buttons
  document.getElementById('tap-orb-btn')?.addEventListener('click', () => {
    startRecordingOrCapture();
  });
  document.getElementById('orb-trigger-zone')?.addEventListener('click', () => {
    startRecordingOrCapture();
  });

  // Floating Studio Dock Buttons
  document.getElementById('dock-mic-btn')?.addEventListener('click', () => {
    startRecordingOrCapture();
  });
  document.getElementById('dock-compose-btn')?.addEventListener('click', () => {
    openCaptureModal("Write Quick Thought");
  });

  // Quick Capture Modal Actions
  document.getElementById('close-capture-btn')?.addEventListener('click', closeCaptureModal);
  document.getElementById('refine-btn')?.addEventListener('click', handleRefineNote);
  document.getElementById('save-raw-btn')?.addEventListener('click', handleSaveRawNote);
  document.getElementById('stop-recording-btn')?.addEventListener('click', stopRecording);

  // Note Detail Modal Actions
  document.getElementById('close-detail-btn')?.addEventListener('click', closeDetailModal);
  document.getElementById('detail-pdf-btn')?.addEventListener('click', () => {
    if (currentEditingNote) requirePro(() => exportNotePdf(currentEditingNote));
  });
  document.getElementById('detail-delete-btn')?.addEventListener('click', handleDeleteCurrentNote);
  document.getElementById('detail-share-btn')?.addEventListener('click', () => {
    if (currentEditingNote) openShareModal(currentEditingNote);
  });
  document.getElementById('open-edit-mode-btn')?.addEventListener('click', () => switchDetailMode('edit'));
  document.getElementById('detail-cancel-edit-btn')?.addEventListener('click', () => switchDetailMode('view'));
  document.getElementById('detail-refine-btn')?.addEventListener('click', handleRefineInModal);
  document.getElementById('detail-save-raw-btn')?.addEventListener('click', handleSaveRawInModal);

  // Share Modal Actions
  document.getElementById('close-share-btn')?.addEventListener('click', closeShareModal);
  document.getElementById('copy-link-btn')?.addEventListener('click', handleCopyShareLink);
  document.getElementById('share-copy-text-btn')?.addEventListener('click', handleCopyFullText);
  document.getElementById('share-whatsapp-btn')?.addEventListener('click', handleShareWhatsApp);
  document.getElementById('share-email-btn')?.addEventListener('click', handleShareEmail);
  document.getElementById('share-twitter-btn')?.addEventListener('click', handleShareTwitter);

  // Connect Google Calendar button inside Important Dates section
  document.getElementById('connect-gcal-btn')?.addEventListener('click', async () => {
    try {
      const token = await authorizeGoogleCalendar();
      if (token) {
        updateGcalButtonState();
        // Auto-sync any unsynced calendar notes right away
        const unsynced = allNotes.filter(n => n.eventDate && !n.calendarSynced);
        for (const n of unsynced) {
          const res = await syncEventToGoogleCalendar(n);
          if (res.synced) {
            await saveNote({ ...n, calendarSynced: true, calendarEventId: res.calendarEventId }, getCurrentUser());
          }
        }
        renderNotesGrid();
      }
    } catch (err) {
      alert("Google Calendar Authorization Notice: " + err.message);
    }
  });
  updateGcalButtonState();
}

function updateGcalButtonState() {
  const btn = document.getElementById('connect-gcal-btn');
  if (!btn) return;
  if (getStoredCalendarToken()) {
    btn.textContent = '✓ Google Calendar Connected';
    btn.style.background = 'rgba(16, 185, 129, 0.2)';
    btn.style.color = '#34d399';
    btn.style.border = '1px solid rgba(16, 185, 129, 0.4)';
    btn.style.boxShadow = 'none';
  } else {
    btn.textContent = '📅 Connect Google Calendar';
    btn.style.background = '';
    btn.style.color = '';
    btn.style.border = '';
    btn.style.boxShadow = '';
  }
}

// Speech Recognition Engine + MediaRecorder Audio Fallback
function setupSpeechRecognition() {
  const SpeechRecognition = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (!SpeechRecognition) return null;

  try {
    recognition = new SpeechRecognition();
    recognition.continuous = true;
    recognition.interimResults = true;
    const prefLang = getPreferredLanguage();
    recognition.lang = prefLang === 'auto' ? 'en-IN' : prefLang;

    recognition.onresult = (event) => {
      let finals = '';
      let interims = '';
      for (let i = 0; i < event.results.length; ++i) {
        const piece = event.results[i][0]?.transcript || '';
        if (event.results[i].isFinal) {
          finals += piece + ' ';
        } else {
          interims += piece;
        }
      }
      speechFinalTranscript = finals.trim();
      const combined = [baseTextBeforeRecording, speechFinalTranscript, interims.trim()]
        .filter(Boolean)
        .join(' ')
        .trim();

      const textarea = document.getElementById('capture-textarea');
      if (textarea && combined) {
        textarea.value = combined;
      }
    };

    recognition.onerror = (e) => {
      console.warn('SpeechRecognition error:', e?.error);
      // Do NOT stop MediaRecorder if Web Speech API fails (e.g., network error); keep recording audio!
      if (e?.error === 'not-allowed') {
        stopRecording();
        alert('Microphone access was denied. Please allow microphone permission in your browser settings.');
      }
    };

    recognition.onend = () => {
      // Only update UI if MediaRecorder isn't actively recording
      if (!mediaRecorder || mediaRecorder.state !== 'recording') {
        isRecording = false;
        document.getElementById('dock-mic-btn')?.classList.remove('recording');
        const banner = document.getElementById('recording-active-banner');
        if (banner) banner.style.display = 'none';
      }
    };
  } catch (_) {
    recognition = null;
  }
}

async function startRecordingOrCapture() {
  openCaptureModal("Record Voice Thought");
  const textarea = document.getElementById('capture-textarea');
  baseTextBeforeRecording = textarea?.value.trim() || '';
  speechFinalTranscript = '';
  recordedAudioBase64 = null;
  audioChunks = [];

  const micBtn = document.getElementById('dock-mic-btn');
  const banner = document.getElementById('recording-active-banner');

  // 1. Start MediaRecorder audio capture (works in every browser & feeds Gemini directly if needed)
  if (navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      const mimeType = MediaRecorder.isTypeSupported('audio/webm') ? 'audio/webm' : 'audio/mp4';
      recordedAudioMimeType = mimeType;
      mediaRecorder = new MediaRecorder(stream, { mimeType });
      mediaRecorder.ondataavailable = (ev) => {
        if (ev.data && ev.data.size > 0) audioChunks.push(ev.data);
      };
      mediaRecorder.start(250);
      isRecording = true;
      setOrbState('listening');
      if (micBtn) micBtn.classList.add('recording');
      if (banner) banner.style.display = 'flex';
    } catch (err) {
      console.warn('MediaRecorder error:', err);
    }
  }

  // 2. Also start live SpeechRecognition for real-time text preview
  if (recognition) {
    try {
      recognition.start();
      isRecording = true;
      setOrbState('listening');
      if (micBtn) micBtn.classList.add('recording');
      if (banner) banner.style.display = 'flex';
    } catch (_) {}
  }

  if (!isRecording) {
    textarea?.focus();
  }
}

function stopRecording() {
  isRecording = false;
  setOrbState('ambient');
  if (recognition) {
    try { recognition.stop(); } catch (_) {}
  }
  const micBtn = document.getElementById('dock-mic-btn');
  const banner = document.getElementById('recording-active-banner');
  if (micBtn) micBtn.classList.remove('recording');
  if (banner) banner.style.display = 'none';

  return new Promise((resolve) => {
    if (mediaRecorder && mediaRecorder.state === 'recording') {
      mediaRecorder.onstop = () => {
        try {
          mediaRecorder.stream.getTracks().forEach(t => t.stop());
        } catch (_) {}
        if (audioChunks.length > 0) {
          const blob = new Blob(audioChunks, { type: recordedAudioMimeType });
          const reader = new FileReader();
          reader.onloadend = () => {
            const dataUrl = reader.result;
            if (typeof dataUrl === 'string' && dataUrl.includes(',')) {
              recordedAudioBase64 = dataUrl.split(',')[1];
            }
            resolve();
          };
          reader.readAsDataURL(blob);
        } else {
          resolve();
        }
      };
      try {
        mediaRecorder.stop();
      } catch (_) {
        resolve();
      }
    } else {
      resolve();
    }
  });
}

// Camera / Image Upload for Multimodal OCR
function setupCameraUpload() {
  const fileInput = document.getElementById('camera-file-input');
  const cameraBtn = document.getElementById('dock-camera-btn');
  const previewContainer = document.getElementById('capture-image-preview-container');
  const previewImg = document.getElementById('capture-image-preview');
  const removeBtn = document.getElementById('remove-capture-image-btn');

  cameraBtn?.addEventListener('click', () => {
    fileInput?.click();
  });

  fileInput?.addEventListener('change', (e) => {
    const file = e.target.files?.[0];
    if (!file) return;

    const reader = new FileReader();
    reader.onload = (event) => {
      attachedImageBase64 = event.target.result;
      if (previewImg) previewImg.src = attachedImageBase64;
      if (previewContainer) previewContainer.style.display = 'block';
      openCaptureModal("Snap Photo Note");
      const textarea = document.getElementById('capture-textarea');
      if (textarea && !textarea.value.trim()) {
        textarea.value = "Photo Note: Extract key insights and actionable takeaways.";
      }
    };
    reader.readAsDataURL(file);
  });

  removeBtn?.addEventListener('click', () => {
    attachedImageBase64 = null;
    if (previewContainer) previewContainer.style.display = 'none';
    if (fileInput) fileInput.value = '';
  });
}

// UI State & Auth Sync
function updateAuthUI(user) {
  const syncPill = document.getElementById('sync-status-pill');
  const syncText = document.getElementById('sync-status-text');
  const avatarEl = document.getElementById('avatar-initial');
  const authBtn = document.getElementById('auth-btn');
  const logoutBtn = document.getElementById('logout-btn');
  const cloudText = document.getElementById('settings-cloud-status-text');
  const userEmail = document.getElementById('settings-user-email');
  const dot = document.getElementById('cloud-status-dot');

  if (user && user.isCloud) {
    if (syncPill) syncPill.classList.add('synced');
    if (syncText) syncText.textContent = "Cloud Synced";
    if (avatarEl) {
      const initial = (user.displayName || user.email || 'M').trim().charAt(0).toUpperCase();
      avatarEl.textContent = initial;
    }
    if (authBtn) authBtn.style.display = 'none';
    if (logoutBtn) logoutBtn.style.display = 'inline-block';
    if (cloudText) cloudText.textContent = "Cloud Synced with Android";
    if (userEmail) userEmail.textContent = user.email || user.displayName;
    if (dot) dot.style.background = '#10b981';
  } else {
    if (syncPill) syncPill.classList.remove('synced');
    if (syncText) syncText.textContent = "Offline • Tap to Sync";
    if (avatarEl) avatarEl.textContent = 'M';
    if (authBtn) {
      authBtn.style.display = 'inline-block';
      authBtn.textContent = 'Sign in with Google';
    }
    if (logoutBtn) logoutBtn.style.display = 'none';
    if (cloudText) cloudText.textContent = "Local Mode (Offline)";
    if (userEmail) userEmail.textContent = "Click 'Sign in with Google' to sync live with phone";
    if (dot) dot.style.background = '#f59e0b';
  }
}

// Quick Capture - AI Refinement
async function handleRefineNote() {
  const textarea = document.getElementById('capture-textarea');
  const categorySelect = document.getElementById('capture-category');
  const refineBtn = document.getElementById('refine-btn');

  // Finalize any active voice recording / MediaRecorder first!
  await stopRecording();

  const text = textarea?.value.trim() || '';
  if (!text && !recordedAudioBase64 && !attachedImageBase64) {
    alert("Please speak or write something to refine.");
    return;
  }

  const origBtnText = refineBtn.innerHTML;
  refineBtn.disabled = true;
  refineBtn.innerHTML = `Refining with Gemini...`;
  setOrbState('thinking');

  try {
    const refined = text
      ? await refineTextWithAI(text, categorySelect?.value || 'Idea')
      : await refineAudioWithAI(recordedAudioBase64, recordedAudioMimeType, categorySelect?.value || 'Idea');

    const newNote = {
      ...refined,
      transcript: refined.transcript || text || '',
      imageBase64: attachedImageBase64 || null,
      hasAudio: Boolean(recordedAudioBase64),
      calendarSynced: false,
      createdAt: Date.now()
    };

    // Automatic background sync to Google Calendar if a date was detected
    let calRes = null;
    if (newNote.isCalendarEvent && newNote.eventDate) {
      calRes = await syncEventToGoogleCalendar(newNote);
      if (calRes.synced) {
        newNote.calendarSynced = true;
        newNote.calendarEventId = calRes.calendarEventId;
      }
    }

    const user = getCurrentUser();
    await saveNote(newNote, user);

    if (textarea) textarea.value = '';
    attachedImageBase64 = null;
    recordedAudioBase64 = null;
    const previewContainer = document.getElementById('capture-image-preview-container');
    if (previewContainer) previewContainer.style.display = 'none';

    if (newNote.isCalendarEvent && newNote.eventDate) {
      switchTopSection('dates');
      if (calRes && !calRes.synced) {
        if (calRes.needsAuth) {
          if (confirm("Saved to Important Dates!\n\nTo add it to Google Calendar automatically, please authorize Google Calendar access now. Click OK to connect, or Cancel to open the pre-filled Google Calendar link.")) {
            window.syncSingleNoteToCalendar(newNote.id || String(newNote.createdAt));
          } else {
            window.open(buildGoogleCalendarUrl(newNote), '_blank');
          }
        } else {
          alert("Saved to Important Dates!\n\nGoogle Calendar API notice: " + (calRes.error || "API not enabled") + "\n\nOpening pre-filled Google Calendar link so you can save it in 1 click.");
          window.open(calRes.fallbackUrl || buildGoogleCalendarUrl(newNote), '_blank');
        }
      }
    }

    refineBtn.innerHTML = newNote.calendarSynced ? `✓ Added to Google Calendar!` : `✓ Saved!`;
    setOrbState('ambient');
    setTimeout(() => {
      refineBtn.disabled = false;
      refineBtn.innerHTML = origBtnText;
      closeCaptureModal();
    }, 800);
  } catch (err) {
    if (err.message && err.message.includes("No Gemini API keys found")) {
      if (confirm(err.message + "\n\nWould you like to open Settings now to add your Gemini API key?")) {
        closeCaptureModal();
        openSettingsModal();
      }
    } else {
      if (confirm("AI Refinement Error: " + err.message + "\n\nWould you like to save this note as Raw so your thought is not lost?")) {
        await handleSaveRawNote();
      }
    }
    refineBtn.disabled = false;
    refineBtn.innerHTML = origBtnText;
    setOrbState('ambient');
  }
}

// Quick Capture - Save Raw
async function handleSaveRawNote() {
  await stopRecording();

  const textarea = document.getElementById('capture-textarea');
  const categorySelect = document.getElementById('capture-category');
  const text = textarea?.value.trim() || '';
  if (!text && !recordedAudioBase64 && !attachedImageBase64) {
    alert("Please write or record a thought before saving.");
    return;
  }

  const lines = text ? text.split('\n').filter(l => l.trim().length > 0) : [];
  const title = lines[0]?.slice(0, 45) || (attachedImageBase64 ? "Photo Note" : "Voice Thought");

  const newNote = {
    title: title,
    category: categorySelect?.value || "Idea",
    summary: text || "Voice / Photo note captured",
    keyPoints: lines.slice(1, 5),
    actionItems: [],
    transcript: text || '',
    hasAudio: Boolean(recordedAudioBase64),
    imageBase64: attachedImageBase64 || null,
    createdAt: Date.now()
  };

  const user = getCurrentUser();
  await saveNote(newNote, user);

  if (textarea) textarea.value = '';
  attachedImageBase64 = null;
  recordedAudioBase64 = null;
  const previewContainer = document.getElementById('capture-image-preview-container');
  if (previewContainer) previewContainer.style.display = 'none';
  closeCaptureModal();
}

let isRunningSmartReorg = false;
async function maybeRunOneTimeSmartReorg(notes) {
  if (isRunningSmartReorg) return;
  if (localStorage.getItem('thoughtdrop_smart_reorg_v1') === 'done') return;
  if (!Array.isArray(notes) || notes.length === 0) return;
  if (getGeminiKeys().length === 0) return;

  isRunningSmartReorg = true;
  try {
    const results = await batchReclassifyNotes(notes);
    if (results.length > 0) {
      const user = getCurrentUser();
      for (const item of results) {
        const existing = notes.find(n => String(n.id) === String(item.id));
        if (!existing) continue;

        const newCat = item.category || existing.category;
        const shouldClearDate = Boolean(existing.eventDate) && item.isImportantDate === false;
        if (newCat !== existing.category || shouldClearDate) {
          const updated = {
            ...existing,
            category: newCat,
            ...(shouldClearDate ? {
              isCalendarEvent: false,
              eventDate: null,
              eventTime: null,
              eventType: null,
              eventTitle: null,
              eventDescription: null,
              recurrenceRule: null,
              recurrenceLabel: null
            } : {})
          };
          await saveNote(updated, user);
        }
      }
      localStorage.setItem('thoughtdrop_smart_reorg_v1', 'done');
    }
  } catch (err) {
    console.warn('Smart note reorganization skipped:', err);
  } finally {
    isRunningSmartReorg = false;
  }
}

export function switchTopSection(section) {
  activeSection = (section === 'dates' || section === 'health' || section === 'vault' || section === 'bills') ? section : 'notes';
  document.querySelectorAll('.section-tab-btn').forEach(b => {
    b.classList.toggle('active', b.dataset.section === activeSection);
  });
  renderNotesGrid();
}

// Render Notes Grid (Completely Separated from Important Dates)
function renderNotesGrid() {
  const notesContainer = document.getElementById('notes-section-container');
  const grid = document.getElementById('notes-grid');
  const datesSection = document.getElementById('important-dates-section');
  if (!grid) return;

  const regularNotes = allNotes.filter(n => !n.eventDate);
  const dateNotes = allNotes.filter(n => Boolean(n.eventDate));

  // Top-level tab counts
  const tabCountNotes = document.getElementById('tab-count-notes');
  const tabCountDates = document.getElementById('tab-count-dates');
  if (tabCountNotes) tabCountNotes.textContent = `(${regularNotes.length})`;
  if (tabCountDates) tabCountDates.textContent = `(${dateNotes.length})`;

  // Counts for notes sub-pills
  const audioCount = regularNotes.filter(n => (n.audioPath || n.audioDuration || n.hasAudio)).length;
  const tasksCount = regularNotes.filter(n => Array.isArray(n.actionItems) && n.actionItems.length > 0).length;
  const pinnedCount = regularNotes.filter(n => n.isPinned).length;

  const countAll = document.getElementById('count-all');
  const countVoice = document.getElementById('count-voice');
  const countTasks = document.getElementById('count-tasks');
  const countPinned = document.getElementById('count-pinned');

  if (countAll) countAll.textContent = `(${regularNotes.length})`;
  if (countVoice) countVoice.textContent = `(${audioCount})`;
  if (countTasks) countTasks.textContent = `(${tasksCount})`;
  if (countPinned) countPinned.textContent = `(${pinnedCount})`;

  // Dynamic AI-generated category pills
  const dynamicCatContainer = document.getElementById('dynamic-category-pills');
  if (dynamicCatContainer) {
    const uniqueCats = [...new Set(regularNotes.map(n => (n.category || '').trim()).filter(Boolean))];
    dynamicCatContainer.innerHTML = uniqueCats.map(cat => {
      const isActive = activeSmartFilter === 'category' && selectedCategory.toLowerCase() === cat.toLowerCase();
      return `<button class="pill-btn ${isActive ? 'active' : ''}" data-category="${escapeHtml(cat)}">#${escapeHtml(cat.toUpperCase())}</button>`;
    }).join('');
  }

  const healthSection = document.getElementById('health-section');
  const vaultSection = document.getElementById('vault-section');
  const billsSection = document.getElementById('bills-section');
  const dockContainer = document.querySelector('.floating-studio-dock-container');
  if (dockContainer) {
    dockContainer.style.display = (activeSection === 'notes' || activeSection === 'dates') ? 'flex' : 'none';
  }

  if (activeSection === 'bills') {
    if (notesContainer) notesContainer.style.display = 'none';
    if (datesSection) datesSection.style.display = 'none';
    if (healthSection) healthSection.style.display = 'none';
    if (vaultSection) vaultSection.style.display = 'none';
    if (billsSection) billsSection.style.display = 'block';
    renderBillsDashboard();
    return;
  } else if (activeSection === 'vault') {
    if (notesContainer) notesContainer.style.display = 'none';
    if (datesSection) datesSection.style.display = 'none';
    if (healthSection) healthSection.style.display = 'none';
    if (billsSection) billsSection.style.display = 'none';
    if (vaultSection) vaultSection.style.display = 'block';
    return;
  } else if (activeSection === 'health') {
    if (notesContainer) notesContainer.style.display = 'none';
    if (datesSection) datesSection.style.display = 'none';
    if (vaultSection) vaultSection.style.display = 'none';
    if (billsSection) billsSection.style.display = 'none';
    if (healthSection) healthSection.style.display = 'block';
    return;
  } else if (activeSection === 'dates') {
    if (notesContainer) notesContainer.style.display = 'none';
    if (healthSection) healthSection.style.display = 'none';
    if (vaultSection) vaultSection.style.display = 'none';
    if (billsSection) billsSection.style.display = 'none';
    if (datesSection) datesSection.style.display = 'flex';
    renderImportantDatesSection();
    return;
  } else {
    if (notesContainer) notesContainer.style.display = 'block';
    if (datesSection) datesSection.style.display = 'none';
    if (healthSection) healthSection.style.display = 'none';
    if (vaultSection) vaultSection.style.display = 'none';
    if (billsSection) billsSection.style.display = 'none';
  }

  // Filter regular notes only
  let filtered = regularNotes.filter(note => {
    if (activeSmartFilter === 'voice') {
      if (!note.audioPath && !note.audioDuration && !note.hasAudio) return false;
    } else if (activeSmartFilter === 'tasks') {
      if (!Array.isArray(note.actionItems) || note.actionItems.length === 0) return false;
    } else if (activeSmartFilter === 'pinned') {
      if (!note.isPinned) return false;
    } else if (activeSmartFilter === 'category' && selectedCategory !== 'all') {
      if ((note.category || '').toLowerCase() !== selectedCategory.toLowerCase()) return false;
    }

    if (searchQuery) {
      const matchTitle = (note.title || '').toLowerCase().includes(searchQuery);
      const matchSummary = (note.summary || '').toLowerCase().includes(searchQuery);
      const matchPoints = (note.keyPoints || []).some(p => p.toLowerCase().includes(searchQuery));
      const matchActions = (note.actionItems || []).some(a => a.toLowerCase().includes(searchQuery));
      return matchTitle || matchSummary || matchPoints || matchActions;
    }
    return true;
  });

  // Sort: Pinned first, then newest
  filtered.sort((a, b) => {
    if (a.isPinned && !b.isPinned) return -1;
    if (!a.isPinned && b.isPinned) return 1;
    return (b.createdAt || 0) - (a.createdAt || 0);
  });

  if (filtered.length === 0) {
    grid.innerHTML = `
      <div class="empty-state">
        <div class="empty-icon">✦</div>
        <p style="font-size: 15px; font-weight: 700; color: #fff; margin-bottom: 4px;">No notes found</p>
        <p style="font-size: 12.5px; color: var(--text-muted);">Tap the glowing amber mic orb below to record your first thought.</p>
      </div>
    `;
    return;
  }

  grid.innerHTML = filtered.map(note => {
    const dateFormatted = new Date(note.createdAt || Date.now()).toLocaleDateString('en-US', {
      month: 'short',
      day: 'numeric'
    });

    const hasAudio = Boolean(note.audioPath || note.audioDuration || note.hasAudio);
    const audioSec = note.audioDuration || 71;
    const actionItems = Array.isArray(note.actionItems) ? note.actionItems : [];
    const completedList = Array.isArray(note.completedActions) ? note.completedActions : [];
    const doneCount = completedList.length;
    const totalTasks = actionItems.length;

    return `
      <div class="note-card" data-id="${note.id}">
        <div class="note-card-header">
          <div class="note-card-meta-left">
            <span class="category-badge">#${escapeHtml((note.category || 'IDEA').toUpperCase())}</span>
            ${note.isPinned ? `<span class="pinned-badge">★ PINNED</span>` : ''}
            <span class="note-date">${dateFormatted}</span>
          </div>
          <div class="note-card-meta-right">
            <button class="icon-btn-round ${note.isPinned ? 'pin-active' : ''}" title="Pin Note" data-action="pin" data-id="${note.id}">★</button>
            <button class="icon-btn-round" title="Delete Note" data-action="delete" data-id="${note.id}">🗑️</button>
          </div>
        </div>

        <h3 class="note-card-title">${escapeHtml(note.title || 'Untitled Thought')}</h3>
        <p class="note-card-summary">${escapeHtml(note.summary || note.transcript || '')}</p>

        ${hasAudio ? `
          <div class="audio-player-capsule">
            <div class="audio-play-circle">▶</div>
            <div class="audio-waveform-bars">
              <span style="height: 6px;"></span>
              <span style="height: 12px;"></span>
              <span style="height: 16px;"></span>
              <span style="height: 10px;"></span>
              <span style="height: 14px;"></span>
              <span style="height: 18px;"></span>
              <span style="height: 12px;"></span>
              <span style="height: 8px;"></span>
              <span style="height: 15px;"></span>
              <span style="height: 11px;"></span>
              <span style="height: 7px;"></span>
            </div>
            <span class="audio-duration">${audioSec}s</span>
          </div>
        ` : ''}

        ${totalTasks > 0 ? `
          <div class="card-actions-header">
            <span class="card-actions-label">ACTIONS</span>
            <span class="card-actions-count">${doneCount}/${totalTasks} DONE</span>
          </div>
          <div class="card-tasks-list">
            ${actionItems.slice(0, 3).map((task, idx) => {
              const isDone = completedList.includes(task);
              return `
                <div class="card-task-row ${isDone ? 'completed' : ''}" data-action="toggle-task" data-note-id="${note.id}" data-task-idx="${idx}">
                  <div class="task-checkbox-circle">${isDone ? '✓' : ''}</div>
                  <span class="task-text">${escapeHtml(task)}</span>
                </div>
              `;
            }).join('')}
          </div>
        ` : ''}

        ${note.imageUri || note.imageBase64 ? `
          <div style="margin-top: 8px;">
            <img src="${note.imageUri || note.imageBase64}" style="width: 100%; max-height: 180px; object-fit: cover; border-radius: 12px; border: 1px solid var(--border-glass);" alt="Attachment">
          </div>
        ` : ''}
      </div>
    `;
  }).join('');

  // Card click handlers
  grid.querySelectorAll('.note-card').forEach(card => {
    card.addEventListener('click', (e) => {
      const action = e.target.closest('[data-action]')?.dataset.action;
      const noteId = card.dataset.id;
      const note = allNotes.find(n => n.id === noteId);
      if (!note) return;

      if (action === 'toggle-task') {
        e.stopPropagation();
        const taskRow = e.target.closest('[data-task-idx]');
        if (taskRow) {
          const taskIdx = parseInt(taskRow.dataset.taskIdx, 10);
          toggleTaskCompletion(noteId, taskIdx);
        }
        return;
      }

      if (action === 'pin') {
        e.stopPropagation();
        togglePinNote(noteId, getCurrentUser());
        return;
      }

      if (action === 'delete') {
        e.stopPropagation();
        if (confirm(`Delete note "${note.title}"?`)) {
          deleteNote(noteId, getCurrentUser());
        }
        return;
      }

      openDetailModal(note);
    });
  });
}

// Render Dedicated Important Dates Section
function renderImportantDatesSection() {
  const datesGrid = document.getElementById('important-dates-grid');
  if (!datesGrid) return;

  updateGcalButtonState();

  let dateNotes = allNotes.filter(n => Boolean(n.eventDate));

  if (searchQuery) {
    dateNotes = dateNotes.filter(n =>
      (n.eventTitle || n.title || '').toLowerCase().includes(searchQuery) ||
      (n.eventDescription || n.summary || '').toLowerCase().includes(searchQuery) ||
      (n.eventDate || '').includes(searchQuery)
    );
  }

  // Sort chronologically by eventDate ascending (upcoming first)
  dateNotes.sort((a, b) => (a.eventDate || '').localeCompare(b.eventDate || ''));

  if (dateNotes.length === 0) {
    datesGrid.innerHTML = `
      <div class="empty-state">
        <div class="empty-icon">📅</div>
        <p style="font-size: 15px; font-weight: 700; color: #fff; margin-bottom: 6px;">No Important Dates Saved Yet</p>
        <p style="font-size: 12.5px; color: var(--text-muted); max-width: 440px; margin: 0 auto;">
          Tap the mic orb and say <em>"Save December 15 in my calendar for Mom's birthday"</em> or <em>"Remind me next Tuesday at 3 PM for dentist"</em>. AI will refine your message and sync it automatically!
        </p>
      </div>
    `;
    return;
  }

  const today = new Date();
  today.setHours(0, 0, 0, 0);

  datesGrid.innerHTML = dateNotes.map(note => {
    const [y, m, d] = note.eventDate.split('-').map(Number);
    const eventDt = new Date(y, m - 1, d);
    const diffDays = Math.round((eventDt - today) / (1000 * 60 * 60 * 24));

    let countdownLabel = '';
    if (diffDays === 0) countdownLabel = 'Today';
    else if (diffDays === 1) countdownLabel = 'Tomorrow';
    else if (diffDays > 1) countdownLabel = `In ${diffDays} days`;
    else countdownLabel = `${Math.abs(diffDays)}d ago`;

    const monthShort = eventDt.toLocaleDateString('en-US', { month: 'short' }).toUpperCase();
    const dayPad = String(d).padStart(2, '0');

    let timeBadge = 'All Day';
    if (note.eventType === 'timed' && note.eventTime) {
      timeBadge = note.eventTime;
    } else if (note.eventType === 'early_morning') {
      timeBadge = '8:00 AM (Morning)';
    }

    const fallbackUrl = buildGoogleCalendarUrl(note);

    return `
      <div class="date-event-card" data-id="${note.id}">
        <div class="date-event-top">
          <div class="date-block-box">
            <span class="date-block-month">${monthShort}</span>
            <span class="date-block-day">${dayPad}</span>
          </div>

          <div class="date-event-details">
            <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 6px;">
              <div style="display: flex; gap: 6px; align-items: center; flex-wrap: wrap;">
                <span class="countdown-pill">${countdownLabel}</span>
                <span class="date-chip" style="padding: 2px 8px; font-size: 10px;">${timeBadge}</span>
                ${note.recurrenceRule ? `<span class="countdown-pill" style="background: rgba(16, 185, 129, 0.18); color: #6ee7b7;">🔁 ${escapeHtml(note.recurrenceLabel || 'Recurring')}</span>` : ''}
              </div>
              <button class="icon-btn-round" title="Delete Date" onclick="event.stopPropagation(); deleteImportantDate('${note.id}')">🗑️</button>
            </div>

            <h3 class="note-card-title" style="margin-bottom: 4px;">${escapeHtml(note.eventTitle || note.title || 'Important Date')}</h3>
            <p class="note-card-summary" style="margin-bottom: 0;">${escapeHtml(note.eventDescription || note.summary || note.transcript || '')}</p>
          </div>
        </div>

        <div class="gcal-status-bar" onclick="event.stopPropagation()">
          ${note.calendarSynced ? `
            <span style="font-size: 11.5px; color: #34d399; font-weight: 700;">✓ Synced to Google Calendar</span>
            <a href="${fallbackUrl}" target="_blank" rel="noopener" class="btn-glass" style="padding: 4px 10px; font-size: 11px; text-decoration: none;">Open Calendar ↗</a>
          ` : `
            <button class="btn-amber" style="padding: 5px 12px; font-size: 11px;" onclick="syncSingleNoteToCalendar('${note.id}')">📅 Sync to Google Calendar</button>
            <a href="${fallbackUrl}" target="_blank" rel="noopener" class="btn-glass" style="padding: 5px 10px; font-size: 11px; text-decoration: none;">Fallback Link ↗</a>
          `}
        </div>
      </div>
    `;
  }).join('');

  datesGrid.querySelectorAll('.date-event-card').forEach(card => {
    card.addEventListener('click', () => {
      const note = allNotes.find(n => n.id === card.dataset.id);
      if (note) openDetailModal(note);
    });
  });
}

window.syncSingleNoteToCalendar = async (noteId) => {
  const note = allNotes.find(n => n.id === noteId);
  if (!note) return;

  let res = await syncEventToGoogleCalendar(note);
  if (!res.synced && res.needsAuth) {
    try {
      await authorizeGoogleCalendar();
      updateGcalButtonState();
      res = await syncEventToGoogleCalendar(note);
    } catch (err) {
      // Fallback to Google Calendar deep link if user cancels or API isn't enabled
      window.open(buildGoogleCalendarUrl(note), '_blank');
      return;
    }
  }

  if (res.synced) {
    await saveNote({ ...note, calendarSynced: true, calendarEventId: res.calendarEventId }, getCurrentUser());
    renderNotesGrid();
  } else {
    window.open(res.fallbackUrl || buildGoogleCalendarUrl(note), '_blank');
  }
};

window.deleteImportantDate = async (noteId) => {
  const note = allNotes.find(n => n.id === noteId);
  if (!note) return;
  if (confirm(`Delete "${note.eventTitle || note.title}"?`)) {
    await deleteNote(noteId, getCurrentUser());
  }
};

// Modal Controllers
export function openCaptureModal(title = "Record Voice Thought") {
  const modal = document.getElementById('capture-modal');
  const titleEl = document.getElementById('capture-modal-title');
  if (titleEl) titleEl.textContent = title;
  modal?.classList.add('active');
}

export function closeCaptureModal() {
  stopRecording();
  document.getElementById('capture-modal')?.classList.remove('active');
}

export function openDetailModal(note) {
  currentEditingNote = note;
  populateDetailView(note);
  switchDetailMode('view');
  document.getElementById('detail-modal')?.classList.add('active');
}

export function closeDetailModal() {
  document.getElementById('detail-modal')?.classList.remove('active');
  currentEditingNote = null;
}

export function openSettingsModal() {
  renderGeminiPool();
  renderGroqPool();
  setEngineSelection(getSelectedEngine(), false);
  const currentModel = getSelectedModel();
  const modelSelect = document.getElementById('gemini-model-select');
  if (modelSelect) modelSelect.value = currentModel;
  const langSelect = document.getElementById('preferred-language-select');
  if (langSelect) langSelect.value = getPreferredLanguage();
  const modeSelect = document.getElementById('output-language-mode-select');
  if (modeSelect) modeSelect.value = getOutputLanguageMode();
  document.getElementById('settings-modal')?.classList.add('active');
}

export function closeSettingsModal() {
  document.getElementById('settings-modal')?.classList.remove('active');
}

export function openShareModal(note) {
  currentSharingNote = note;
  const modal = document.getElementById('share-modal');
  const badge = document.getElementById('share-preview-badge');
  const title = document.getElementById('share-preview-title');
  const summary = document.getElementById('share-preview-summary');
  const linkInput = document.getElementById('share-link-input');

  if (badge) badge.innerText = (note.category || 'IDEA').toUpperCase();
  if (title) title.innerText = note.title || 'Untitled Thought';
  if (summary) summary.innerText = note.summary || note.transcript || '';
  if (linkInput) linkInput.value = `${window.location.origin}${window.location.pathname}?note=${encodeURIComponent(note.id)}`;

  modal?.classList.add('active');
}

export function closeShareModal() {
  document.getElementById('share-modal')?.classList.remove('active');
  currentSharingNote = null;
}

export function closeAllModals() {
  closeCaptureModal();
  closeDetailModal();
  closeSettingsModal();
  closeShareModal();
}

// Note Detail Population
function populateDetailView(note) {
  const badge = document.getElementById('detail-view-badge');
  const dateEl = document.getElementById('detail-view-date');
  const title = document.getElementById('detail-view-title');
  const summary = document.getElementById('detail-view-summary');
  const keypointsList = document.getElementById('detail-view-keypoints');
  const actionsList = document.getElementById('detail-view-actions');
  const transcript = document.getElementById('detail-view-transcript');
  const imgContainer = document.getElementById('detail-view-image-container');
  const imgEl = document.getElementById('detail-view-image');

  if (badge) badge.innerText = (note.category || 'IDEA').toUpperCase();
  if (dateEl) {
    dateEl.innerText = new Date(note.createdAt || Date.now()).toLocaleDateString('en-US', {
      month: 'short',
      day: 'numeric',
      year: 'numeric'
    });
  }
  if (title) title.innerText = note.title || 'Untitled Thought';
  if (summary) summary.innerText = note.summary || '';

  // Image attachment
  if (imgContainer && imgEl) {
    if (note.imageUri || note.imageBase64) {
      imgEl.src = note.imageUri || note.imageBase64;
      imgContainer.style.display = 'block';
    } else {
      imgContainer.style.display = 'none';
    }
  }

  // Key Insights
  if (keypointsList) {
    const points = Array.isArray(note.keyPoints) ? note.keyPoints : [];
    if (points.length > 0) {
      keypointsList.innerHTML = points.map(p => `<li>${escapeHtml(p)}</li>`).join('');
      document.getElementById('detail-section-keypoints').style.display = 'block';
    } else {
      document.getElementById('detail-section-keypoints').style.display = 'none';
    }
  }

  // Action Items Checklist
  if (actionsList) {
    const actions = Array.isArray(note.actionItems) ? note.actionItems : [];
    const completed = Array.isArray(note.completedActions) ? note.completedActions : [];

    if (actions.length > 0) {
      actionsList.innerHTML = actions.map((task, idx) => {
        const isDone = completed.includes(task);
        return `
          <div class="card-task-row ${isDone ? 'completed' : ''}" onclick="toggleTaskCompletion('${note.id}', ${idx})" style="cursor: pointer; padding: 6px 0;">
            <div class="task-checkbox-circle">${isDone ? '✓' : ''}</div>
            <span class="task-text" style="font-size: 13.5px;">${escapeHtml(task)}</span>
          </div>
        `;
      }).join('');
      document.getElementById('detail-section-actions').style.display = 'block';
    } else {
      document.getElementById('detail-section-actions').style.display = 'none';
    }
  }

  if (transcript) {
    transcript.innerText = note.transcript || note.summary || '';
  }
}

function switchDetailMode(mode) {
  const viewContainer = document.getElementById('detail-view-container');
  const viewFooter = document.getElementById('detail-view-footer');
  const editContainer = document.getElementById('detail-edit-container');
  const editFooter = document.getElementById('detail-edit-footer');

  if (mode === 'edit') {
    if (viewContainer) viewContainer.style.display = 'none';
    if (viewFooter) viewFooter.style.display = 'none';
    if (editContainer) editContainer.style.display = 'block';
    if (editFooter) editFooter.style.display = 'flex';

    const titleInput = document.getElementById('detail-edit-title');
    const textarea = document.getElementById('detail-edit-textarea');
    if (currentEditingNote) {
      if (titleInput) titleInput.value = currentEditingNote.title || '';
      if (textarea) textarea.value = currentEditingNote.transcript || currentEditingNote.summary || '';
    }
  } else {
    if (editContainer) editContainer.style.display = 'none';
    if (editFooter) editFooter.style.display = 'none';
    if (viewContainer) viewContainer.style.display = 'block';
    if (viewFooter) viewFooter.style.display = 'flex';
  }
}

async function handleRefineInModal() {
  if (!currentEditingNote) return;

  const titleInput = document.getElementById('detail-edit-title');
  const textarea = document.getElementById('detail-edit-textarea');
  const text = textarea?.value.trim();
  if (!text) {
    alert("Please write something to refine.");
    return;
  }

  const btn = document.getElementById('detail-refine-btn');
  const origText = btn.innerHTML;
  btn.disabled = true;
  btn.innerHTML = `Refining with Gemini...`;

  try {
    const refined = await refineTextWithAI(text, currentEditingNote.category || 'Idea');
    const enteredTitle = titleInput?.value.trim();
    const isDefaultOrOldTitle = !enteredTitle || enteredTitle === currentEditingNote.title || enteredTitle === 'Untitled Thought';
    const finalTitle = (!isDefaultOrOldTitle && enteredTitle) ? enteredTitle : (refined.title || currentEditingNote.title);

    const updatedNote = {
      ...currentEditingNote,
      ...refined,
      title: finalTitle,
      transcript: text,
      updatedAt: Date.now()
    };

    if (titleInput) titleInput.value = finalTitle;

    await saveNote(updatedNote, getCurrentUser());
    currentEditingNote = updatedNote;
    populateDetailView(updatedNote);
    switchDetailMode('view');

    btn.innerHTML = origText;
    btn.disabled = false;
  } catch (err) {
    if (err.message && err.message.includes("No Gemini API keys found")) {
      if (confirm(err.message + "\n\nWould you like to open Settings now to add your Gemini API key?")) {
        closeDetailModal();
        openSettingsModal();
      }
    } else {
      if (confirm("Refine Error: " + err.message + "\n\nWould you like to save your edited note without AI?")) {
        await handleSaveRawInModal();
      }
    }
    btn.disabled = false;
    btn.innerHTML = origText;
  }
}

async function handleSaveRawInModal() {
  if (!currentEditingNote) return;

  const titleInput = document.getElementById('detail-edit-title');
  const textarea = document.getElementById('detail-edit-textarea');
  const text = textarea?.value.trim();
  if (!text) return;

  const userSpecifiedTitle = titleInput?.value.trim();
  const updatedNote = {
    ...currentEditingNote,
    title: userSpecifiedTitle || currentEditingNote.title || 'Untitled Thought',
    transcript: text,
    summary: text.slice(0, 200),
    updatedAt: Date.now()
  };

  await saveNote(updatedNote, getCurrentUser());
  currentEditingNote = updatedNote;
  populateDetailView(updatedNote);
  switchDetailMode('view');
}

async function handleDeleteCurrentNote() {
  if (!currentEditingNote) return;
  if (confirm(`Delete note "${currentEditingNote.title}"?`)) {
    const idToDelete = currentEditingNote.id;
    closeDetailModal();
    await deleteNote(idToDelete, getCurrentUser());
  }
}

export async function toggleTaskCompletion(noteId, taskIdx) {
  const note = allNotes.find(n => n.id === noteId);
  if (!note || !Array.isArray(note.actionItems)) return;

  const task = note.actionItems[taskIdx];
  if (!task) return;

  const completed = Array.isArray(note.completedActions) ? [...note.completedActions] : [];
  const existingIdx = completed.indexOf(task);
  if (existingIdx > -1) {
    completed.splice(existingIdx, 1);
  } else {
    completed.push(task);
  }

  const updated = {
    ...note,
    completedActions: completed,
    updatedAt: Date.now()
  };

  await saveNote(updated, getCurrentUser());
}
window.toggleTaskCompletion = toggleTaskCompletion;

// Settings & Key Pool Rendering
function renderGeminiPool() {
  const container = document.getElementById('gemini-pool-container');
  const counter = document.getElementById('gemini-pool-counter');
  if (!container) return;

  const pool = getGeminiKeys();
  const readyCount = pool.filter(k => !k.isExhausted).length;
  if (counter) counter.textContent = `${readyCount} of ${pool.length} ready`;

  if (pool.length === 0) {
    container.innerHTML = `
      <div style="font-size: 11.5px; color: var(--text-muted); padding: 8px 0;">
        No keys in pool yet. Sign in with Google to auto-sync from your phone, or add below.
      </div>
    `;
    return;
  }

  const totalPoolTokens = pool.reduce((sum, item) => sum + (item.totalTokens || 0), 0);
  const totalPoolCalls = pool.reduce((sum, item) => sum + (item.callCount || 0), 0);
  const totalPoolCost = pool.reduce((sum, item) => sum + calculateEstimatedCost('gemini', item.promptTokens || 0, item.candidatesTokens || 0), 0);

  let poolSummaryHtml = '';
  if (totalPoolCalls > 0 || totalPoolTokens > 0) {
    poolSummaryHtml = `
      <div style="display: flex; justify-content: space-between; align-items: center; background: rgba(16, 185, 129, 0.08); border: 1px solid rgba(16, 185, 129, 0.2); border-radius: 8px; padding: 6px 10px; margin-bottom: 8px; font-size: 11px;">
        <span style="color: #6ee7b7; font-weight: 600;">
          📊 Total: ${totalPoolTokens.toLocaleString()} tokens • ${totalPoolCalls} calls • ~$${totalPoolCost.toFixed(4)} USD
        </span>
        <button class="btn-glass" onclick="resetGeminiTokenStats()" style="padding: 2px 8px; font-size: 10px; color: var(--text-muted);">Reset</button>
      </div>
    `;
  }

  container.innerHTML = poolSummaryHtml + pool.map(item => {
    const cost = calculateEstimatedCost('gemini', item.promptTokens || 0, item.candidatesTokens || 0);
    const hasUsage = (item.callCount || 0) > 0 || (item.totalTokens || 0) > 0;
    return `
      <div class="key-pool-pill" style="display: flex; flex-direction: column; align-items: stretch; gap: 6px; padding: 9px 12px;">
        <div style="display: flex; align-items: center; justify-content: space-between;">
          <div>
            <span style="font-weight: 600; color: #fff;">${escapeHtml(item.label || 'Gemini Key')}</span>
            <span style="font-family: var(--font-mono); color: var(--text-muted); margin-left: 6px;">${maskKey(item.key)}</span>
          </div>
          <div style="display: flex; align-items: center; gap: 8px;">
            <span style="font-size: 10.5px; padding: 2px 7px; border-radius: 10px; ${item.isExhausted ? 'background: rgba(239, 68, 68, 0.15); color: #f87171;' : 'background: rgba(16, 185, 129, 0.15); color: #34d399;'}">
              ${item.isExhausted ? 'Quota Exhausted' : 'Ready'}
            </span>
            <button class="btn-glass" onclick="removeGeminiKey('${item.id || item.key}')" style="padding: 2px 6px; font-size: 11px; color: #f87171;" title="Remove Key">&times;</button>
          </div>
        </div>
        <div style="display: flex; align-items: center; gap: 10px; font-size: 11px; color: ${hasUsage ? '#a7f3d0' : 'var(--text-muted)'}; background: rgba(0,0,0,0.25); border-radius: 6px; padding: 4px 8px;">
          <span>⚡ <strong>${(item.totalTokens || 0).toLocaleString()}</strong> tokens (${(item.promptTokens || 0).toLocaleString()} in / ${(item.candidatesTokens || 0).toLocaleString()} out)</span>
          <span>•</span>
          <span>${item.callCount || 0} calls</span>
          <span>•</span>
          <span style="color: #6ee7b7; font-weight: 600;">~$${cost.toFixed(4)} USD</span>
        </div>
      </div>
    `;
  }).join('');
}

function renderGroqPool() {
  const container = document.getElementById('groq-pool-container');
  const counter = document.getElementById('groq-pool-counter');
  if (!container) return;

  const pool = getGroqKeys();
  const readyCount = pool.filter(k => !k.isExhausted).length;
  if (counter) counter.textContent = `${readyCount} of ${pool.length} ready`;

  if (pool.length === 0) {
    container.innerHTML = `
      <div style="font-size: 11.5px; color: var(--text-muted); padding: 8px 0;">
        No Groq keys in pool. Add an optional Groq key below for instant quota failover.
      </div>
    `;
    return;
  }

  const totalPoolTokens = pool.reduce((sum, item) => sum + (item.totalTokens || 0), 0);
  const totalPoolCalls = pool.reduce((sum, item) => sum + (item.callCount || 0), 0);
  const totalPoolCost = pool.reduce((sum, item) => sum + calculateEstimatedCost('groq', item.promptTokens || 0, item.candidatesTokens || 0), 0);

  let poolSummaryHtml = '';
  if (totalPoolCalls > 0 || totalPoolTokens > 0) {
    poolSummaryHtml = `
      <div style="display: flex; justify-content: space-between; align-items: center; background: rgba(245, 158, 11, 0.08); border: 1px solid rgba(245, 158, 11, 0.2); border-radius: 8px; padding: 6px 10px; margin-bottom: 8px; font-size: 11px;">
        <span style="color: #fbbf24; font-weight: 600;">
          ⚡ Total: ${totalPoolTokens.toLocaleString()} tokens • ${totalPoolCalls} calls • ~$${totalPoolCost.toFixed(4)} USD
        </span>
        <button class="btn-glass" onclick="resetGroqTokenStats()" style="padding: 2px 8px; font-size: 10px; color: var(--text-muted);">Reset</button>
      </div>
    `;
  }

  container.innerHTML = poolSummaryHtml + pool.map(item => {
    const cost = calculateEstimatedCost('groq', item.promptTokens || 0, item.candidatesTokens || 0);
    const hasUsage = (item.callCount || 0) > 0 || (item.totalTokens || 0) > 0;
    return `
      <div class="key-pool-pill" style="display: flex; flex-direction: column; align-items: stretch; gap: 6px; padding: 9px 12px;">
        <div style="display: flex; align-items: center; justify-content: space-between;">
          <div>
            <span style="font-weight: 600; color: #fff;">${escapeHtml(item.label || 'Groq Key')}</span>
            <span style="font-family: var(--font-mono); color: var(--text-muted); margin-left: 6px;">${maskKey(item.key)}</span>
          </div>
          <div style="display: flex; align-items: center; gap: 8px;">
            <span style="font-size: 10.5px; padding: 2px 7px; border-radius: 10px; ${item.isExhausted ? 'background: rgba(239, 68, 68, 0.15); color: #f87171;' : 'background: rgba(245, 158, 11, 0.15); color: #fbbf24;'}">
              ${item.isExhausted ? 'Quota Exhausted' : 'Ready'}
            </span>
            <button class="btn-glass" onclick="removeGroqKey('${item.id || item.key}')" style="padding: 2px 6px; font-size: 11px; color: #f87171;" title="Remove Key">&times;</button>
          </div>
        </div>
        <div style="display: flex; align-items: center; gap: 10px; font-size: 11px; color: ${hasUsage ? '#fde68a' : 'var(--text-muted)'}; background: rgba(0,0,0,0.25); border-radius: 6px; padding: 4px 8px;">
          <span>⚡ <strong>${(item.totalTokens || 0).toLocaleString()}</strong> tokens (${(item.promptTokens || 0).toLocaleString()} in / ${(item.candidatesTokens || 0).toLocaleString()} out)</span>
          <span>•</span>
          <span>${item.callCount || 0} calls</span>
          <span>•</span>
          <span style="color: #fbbf24; font-weight: 600;">~$${cost.toFixed(4)} USD</span>
        </div>
      </div>
    `;
  }).join('');
}

export function setEngineSelection(engine, saveToStorage = true) {
  ['auto', 'gemini', 'groq'].forEach(e => {
    const card = document.getElementById(`engine-card-${e}`);
    const radio = document.getElementById(`engine-radio-${e}`);
    if (card && radio) {
      if (e === engine) {
        card.classList.add('selected');
        radio.checked = true;
      } else {
        card.classList.remove('selected');
        radio.checked = false;
      }
    }
  });
  if (saveToStorage) {
    localStorage.setItem('thoughtdrop_selected_engine', engine);
    saveAiKeysToFirestore();
  }
}

export function saveSettings() {
  const modelSelect = document.getElementById('gemini-model-select');
  if (modelSelect) {
    localStorage.setItem('thoughtdrop_selected_model', modelSelect.value);
    const heroLabel = document.getElementById('hero-model-label');
    if (heroLabel) heroLabel.textContent = modelSelect.value.toUpperCase();
  }
  const langSelect = document.getElementById('preferred-language-select');
  if (langSelect) {
    localStorage.setItem('thoughtdrop_preferred_language', langSelect.value);
    if (recognition) {
      recognition.lang = langSelect.value === 'auto' ? 'en-IN' : langSelect.value;
    }
  }
  const modeSelect = document.getElementById('output-language-mode-select');
  if (modeSelect) {
    localStorage.setItem('thoughtdrop_output_language_mode', modeSelect.value);
  }
  saveAiKeysToFirestore();
  closeSettingsModal();
}

window.addGeminiKeyFromInput = () => {
  const input = document.getElementById('add-gemini-key-input');
  if (!input) return;
  const key = input.value.trim();
  if (!key) return;

  const pool = getGeminiKeys();
  if (!pool.some(k => k.key === key)) {
    pool.push({
      id: 'gemini_' + Date.now(),
      key: key,
      label: `Gemini Account (${pool.length + 1})`,
      isExhausted: false,
      callCount: 0,
      promptTokens: 0,
      candidatesTokens: 0,
      totalTokens: 0,
      lastUsedAt: 0
    });
    localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify(pool));
    localStorage.setItem('thoughtdrop_gemini_key', key);
    saveAiKeysToFirestore();
  }
  input.value = '';
  renderGeminiPool();
};

window.addGroqKeyFromInput = () => {
  const input = document.getElementById('add-groq-key-input');
  if (!input) return;
  const key = input.value.trim();
  if (!key) return;

  const pool = getGroqKeys();
  if (!pool.some(k => k.key === key)) {
    pool.push({
      id: 'groq_' + Date.now(),
      key: key,
      label: `Groq Account (${pool.length + 1})`,
      isExhausted: false,
      callCount: 0,
      promptTokens: 0,
      candidatesTokens: 0,
      totalTokens: 0,
      lastUsedAt: 0
    });
    localStorage.setItem('thoughtdrop_groq_pool', JSON.stringify(pool));
    localStorage.setItem('thoughtdrop_groq_key', key);
    saveAiKeysToFirestore();
  }
  input.value = '';
  renderGroqPool();
};

window.removeGeminiKey = (keyId) => {
  const pool = getGeminiKeys().filter(k => k.id !== keyId && k.key !== keyId);
  localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify(pool));
  if (pool.length > 0) {
    localStorage.setItem('thoughtdrop_gemini_key', pool[0].key);
  } else {
    localStorage.removeItem('thoughtdrop_gemini_key');
  }
  saveAiKeysToFirestore();
  renderGeminiPool();
};

window.removeGroqKey = (keyId) => {
  const pool = getGroqKeys().filter(k => k.id !== keyId && k.key !== keyId);
  localStorage.setItem('thoughtdrop_groq_pool', JSON.stringify(pool));
  if (pool.length > 0) {
    localStorage.setItem('thoughtdrop_groq_key', pool[0].key);
  } else {
    localStorage.removeItem('thoughtdrop_groq_key');
  }
  saveAiKeysToFirestore();
  renderGroqPool();
};

window.resetGeminiTokenStats = () => {
  if (confirm("Reset token tracking and usage statistics for all Gemini keys?")) {
    resetTokenStats('gemini');
    renderGeminiPool();
  }
};

window.resetGroqTokenStats = () => {
  if (confirm("Reset token tracking and usage statistics for all Groq keys?")) {
    resetTokenStats('groq');
    renderGroqPool();
  }
};

window.onAiKeysSynced = () => {
  renderGeminiPool();
  renderGroqPool();
};

window.onTokenUsageRecorded = () => {
  renderGeminiPool();
  renderGroqPool();
};

// Share Handlers
function handleCopyShareLink() {
  const linkInput = document.getElementById('share-link-input');
  if (!linkInput) return;
  navigator.clipboard.writeText(linkInput.value).then(() => {
    const copyBtn = document.getElementById('copy-link-btn');
    if (copyBtn) {
      const orig = copyBtn.textContent;
      copyBtn.textContent = 'Copied!';
      setTimeout(() => copyBtn.textContent = orig, 1500);
    }
  });
}

function handleCopyFullText() {
  if (!currentSharingNote) return;
  const note = currentSharingNote;
  let text = `# ${note.title || 'Untitled Thought'}\n\n`;
  if (note.summary) text += `**Summary:**\n${note.summary}\n\n`;
  if (Array.isArray(note.keyPoints) && note.keyPoints.length > 0) {
    text += `**Key Points:**\n${note.keyPoints.map(p => `• ${p}`).join('\n')}\n\n`;
  }
  if (Array.isArray(note.actionItems) && note.actionItems.length > 0) {
    text += `**Actions:**\n${note.actionItems.map(a => `- [ ] ${a}`).join('\n')}\n\n`;
  }
  if (note.transcript) {
    text += `**Original Notes:**\n${note.transcript}\n`;
  }
  navigator.clipboard.writeText(text).then(() => {
    alert("Full note copied to clipboard!");
  });
}

function handleShareWhatsApp() {
  if (!currentSharingNote) return;
  const title = currentSharingNote.title || 'ThoughtDrop Note';
  const url = `${window.location.origin}${window.location.pathname}?note=${encodeURIComponent(currentSharingNote.id)}`;
  window.open(`https://api.whatsapp.com/send?text=${encodeURIComponent(`Check out this thought: "${title}"\n${url}`)}`, '_blank');
}

function handleShareEmail() {
  if (!currentSharingNote) return;
  const title = currentSharingNote.title || 'ThoughtDrop Note';
  const url = `${window.location.origin}${window.location.pathname}?note=${encodeURIComponent(currentSharingNote.id)}`;
  const body = `Thought: ${title}\n\nSummary:\n${currentSharingNote.summary || ''}\n\nView here: ${url}`;
  window.open(`mailto:?subject=${encodeURIComponent(title)}&body=${encodeURIComponent(body)}`, '_blank');
}

function handleShareTwitter() {
  if (!currentSharingNote) return;
  const title = currentSharingNote.title || 'ThoughtDrop Note';
  const url = `${window.location.origin}${window.location.pathname}?note=${encodeURIComponent(currentSharingNote.id)}`;
  window.open(`https://twitter.com/intent/tweet?text=${encodeURIComponent(`💡 "${title}" - captured with @ThoughtDrop\n${url}`)}`, '_blank');
}

// Utility Helpers
function maskKey(key) {
  if (!key) return '';
  if (key.length <= 8) return '••••' + key.slice(-4);
  return key.slice(0, 4) + '••••' + key.slice(-4);
}

function escapeHtml(str) {
  if (!str) return '';
  return String(str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#039;');
}

// Global hooks
window.openSettingsModal = openSettingsModal;
window.closeSettingsModal = closeSettingsModal;
window.saveSettings = saveSettings;
window.closeAllModals = closeAllModals;
window.setEngineSelection = setEngineSelection;
window.openCaptureModal = openCaptureModal;
window.closeCaptureModal = closeCaptureModal;
