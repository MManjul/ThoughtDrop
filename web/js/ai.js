/**
 * ThoughtDrop Web Studio - Dual AI Engine with Multi-Key Pool Rotation & Token Usage Analytics
 * - Google Gemini Native (Hydrogen & Flash tiers with official Google endpoints)
 * - Groq Cloud Llama 3 Failover
 * - Token Usage & Cost Analytics (prompt, candidates, total tokens, estimated spend)
 * - Automatic Key Failover on Quota Exhaustion (429)
 * - Automatic Key Pool Restoration
 */

// Helper to get all Gemini keys with token tracking defaults
export function getGeminiKeys() {
  const poolStr = localStorage.getItem('thoughtdrop_gemini_pool');
  if (poolStr) {
    try {
      const pool = JSON.parse(poolStr);
      if (Array.isArray(pool) && pool.length > 0) {
        return pool.map(item => {
          const exhaustedAge = item.lastExhaustedAt ? (Date.now() - item.lastExhaustedAt) : 0;
          const stillExhausted = Boolean(item.isExhausted) && (!item.lastExhaustedAt || exhaustedAge < 3600000);
          return {
            id: item.id || 'gemini_' + Math.random().toString(36).substring(2, 9),
            key: item.key,
            label: item.label || 'Gemini Key',
            isExhausted: stillExhausted,
            lastExhaustedAt: stillExhausted ? (item.lastExhaustedAt || 0) : 0,
            callCount: item.callCount || 0,
            promptTokens: item.promptTokens || 0,
            candidatesTokens: item.candidatesTokens || 0,
            totalTokens: item.totalTokens || 0,
            lastUsedAt: item.lastUsedAt || 0
          };
        });
      }
    } catch (_) {}
  }
  const single = localStorage.getItem('thoughtdrop_gemini_key');
  if (single) {
    return [{
      id: 'gemini_primary',
      key: single,
      label: 'Primary Gemini Key',
      isExhausted: false,
      callCount: 0,
      promptTokens: 0,
      candidatesTokens: 0,
      totalTokens: 0,
      lastUsedAt: 0
    }];
  }
  return [];
}

// Helper to get all Groq keys with token tracking defaults
export function getGroqKeys() {
  const poolStr = localStorage.getItem('thoughtdrop_groq_pool');
  if (poolStr) {
    try {
      const pool = JSON.parse(poolStr);
      if (Array.isArray(pool) && pool.length > 0) {
        return pool.map(item => {
          const exhaustedAge = item.lastExhaustedAt ? (Date.now() - item.lastExhaustedAt) : 0;
          const stillExhausted = Boolean(item.isExhausted) && (!item.lastExhaustedAt || exhaustedAge < 3600000);
          return {
            id: item.id || 'groq_' + Math.random().toString(36).substring(2, 9),
            key: item.key,
            label: item.label || 'Groq Key',
            isExhausted: stillExhausted,
            lastExhaustedAt: stillExhausted ? (item.lastExhaustedAt || 0) : 0,
            callCount: item.callCount || 0,
            promptTokens: item.promptTokens || 0,
            candidatesTokens: item.candidatesTokens || 0,
            totalTokens: item.totalTokens || 0,
            lastUsedAt: item.lastUsedAt || 0
          };
        });
      }
    } catch (_) {}
  }
  const single = localStorage.getItem('thoughtdrop_groq_key');
  if (single) {
    return [{
      id: 'groq_primary',
      key: single,
      label: 'Primary Groq Key',
      isExhausted: false,
      callCount: 0,
      promptTokens: 0,
      candidatesTokens: 0,
      totalTokens: 0,
      lastUsedAt: 0
    }];
  }
  return [];
}

export function getSelectedModel() {
  return localStorage.getItem('thoughtdrop_selected_model') || 'gemini-4-hydrogen';
}

export function getSelectedEngine() {
  return localStorage.getItem('thoughtdrop_selected_engine') || 'auto';
}

export function markKeyExhausted(provider, keyId) {
  const storageKey = provider === 'groq' ? 'thoughtdrop_groq_pool' : 'thoughtdrop_gemini_pool';
  const pool = provider === 'groq' ? getGroqKeys() : getGeminiKeys();
  const updated = pool.map(item => (item.id === keyId || item.key === keyId) ? { ...item, isExhausted: true, lastExhaustedAt: Date.now() } : item);
  localStorage.setItem(storageKey, JSON.stringify(updated));
}

export function resetExhaustedKeys(provider = 'all') {
  if (provider === 'all' || provider === 'gemini') {
    const gPool = getGeminiKeys().map(item => ({ ...item, isExhausted: false, lastExhaustedAt: 0 }));
    localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify(gPool));
  }
  if (provider === 'all' || provider === 'groq') {
    const groqPool = getGroqKeys().map(item => ({ ...item, isExhausted: false, lastExhaustedAt: 0 }));
    localStorage.setItem('thoughtdrop_groq_pool', JSON.stringify(groqPool));
  }
}

/**
 * Record token usage per API key
 */
export function recordKeyUsage(provider, keyId, promptTokens, candidatesTokens, totalTokens) {
  const storageKey = provider === 'groq' ? 'thoughtdrop_groq_pool' : 'thoughtdrop_gemini_pool';
  const pool = provider === 'groq' ? getGroqKeys() : getGeminiKeys();
  const updated = pool.map(item => {
    if (item.id === keyId || item.key === keyId) {
      const p = (item.promptTokens || 0) + (promptTokens || 0);
      const c = (item.candidatesTokens || 0) + (candidatesTokens || 0);
      const t = (item.totalTokens || 0) + (totalTokens || (promptTokens + candidatesTokens));
      return {
        ...item,
        promptTokens: p,
        candidatesTokens: c,
        totalTokens: t,
        callCount: (item.callCount || 0) + 1,
        lastUsedAt: Date.now()
      };
    }
    return item;
  });
  localStorage.setItem(storageKey, JSON.stringify(updated));

  // Trigger UI update & Firestore sync
  if (typeof window !== 'undefined') {
    if (typeof window.onTokenUsageRecorded === 'function') {
      window.onTokenUsageRecorded(provider, keyId);
    }
    if (typeof window.syncAiKeysToFirestore === 'function') {
      window.syncAiKeysToFirestore();
    }
  }
}

/**
 * Calculate estimated cost in USD based on official token pricing
 */
export function calculateEstimatedCost(provider, promptTokens, candidatesTokens) {
  if (provider === 'gemini') {
    // Gemini 2.5/2.0/1.5 Flash: $0.075 per 1M prompt tokens, $0.30 per 1M output tokens
    const pCost = ((promptTokens || 0) / 1000000) * 0.075;
    const cCost = ((candidatesTokens || 0) / 1000000) * 0.30;
    return pCost + cCost;
  } else if (provider === 'groq') {
    // Groq Llama 3.3 70B: $0.59 per 1M input tokens, $0.79 per 1M output tokens
    const pCost = ((promptTokens || 0) / 1000000) * 0.59;
    const cCost = ((candidatesTokens || 0) / 1000000) * 0.79;
    return pCost + cCost;
  }
  return 0;
}

/**
 * Reset token usage counters for a provider
 */
export function resetTokenStats(provider) {
  const storageKey = provider === 'groq' ? 'thoughtdrop_groq_pool' : 'thoughtdrop_gemini_pool';
  const pool = provider === 'groq' ? getGroqKeys() : getGeminiKeys();
  const updated = pool.map(item => ({
    ...item,
    promptTokens: 0,
    candidatesTokens: 0,
    totalTokens: 0,
    callCount: 0,
    isExhausted: false,
    lastExhaustedAt: 0
  }));
  localStorage.setItem(storageKey, JSON.stringify(updated));
  if (typeof window !== 'undefined' && typeof window.syncAiKeysToFirestore === 'function') {
    window.syncAiKeysToFirestore();
  }
}
if (typeof window !== 'undefined') {
  window.resetTokenStats = resetTokenStats;
}

/**
 * Safely extract JSON object even if model wraps it in markdown or extra prose
 */
export function extractAndParseJson(rawResponseText) {
  const cleaned = String(rawResponseText || '{}')
    .replace(/^```json\s*/i, '')
    .replace(/^```\s*/i, '')
    .replace(/```$/i, '')
    .trim();

  try {
    return JSON.parse(cleaned);
  } catch (_) {
    const firstBrace = cleaned.indexOf('{');
    const lastBrace = cleaned.lastIndexOf('}');
    if (firstBrace !== -1 && lastBrace > firstBrace) {
      return JSON.parse(cleaned.slice(firstBrace, lastBrace + 1));
    }
    throw new Error("Invalid JSON returned by AI model");
  }
}

/**
 * Map UI model names to live Google Gemini v1beta API endpoints
 */
export function resolveGeminiModelEndpoint(modelName) {
  switch (modelName) {
    case 'gemini-4-hydrogen':
      return 'gemini-3.8-flash';
    case 'gemini-4-neon':
    case 'gemini-3.5-flash-lite':
    case 'gemini-2.5-flash':
    case 'gemini-2.0-flash':
      return 'gemini-3.5-flash-lite';
    default:
      return modelName || 'gemini-3.5-flash-lite';
  }
}

/**
 * Main Refinement Entrypoint
 */
export async function refineTextWithAI(rawText, userCategory = 'Idea') {
  const engine = getSelectedEngine();
  const preferredModel = getSelectedModel();

  if (engine === 'groq') {
    return await refineWithGroq(rawText, userCategory);
  }

  // Engine is 'auto' or 'gemini'
  try {
    return await refineWithGemini(rawText, userCategory, preferredModel);
  } catch (geminiError) {
    console.warn("Gemini refinement failed:", geminiError);
    if (engine === 'auto') {
      const groqKeys = getGroqKeys();
      if (groqKeys.length > 0) {
        console.log("⚡ Auto-failing over to Groq Cloud (Llama 3)...");
        return await refineWithGroq(rawText, userCategory);
      }
    }
    throw geminiError;
  }
}

/**
 * Direct Audio Refinement Entrypoint (when Web Speech API had no live transcript)
 */
export async function refineAudioWithAI(audioBase64, mimeType = 'audio/webm', userCategory = 'Idea') {
  const preferredModel = getSelectedModel();
  return await refineWithGemini('', userCategory, preferredModel, { base64: audioBase64, mimeType });
}

const INDIAN_LANG_LABELS = {
  'auto': 'Auto-Detect (Indian Languages & English)',
  'en-IN': 'English (India)',
  'hi-IN': 'Hindi (हिन्दी)',
  'mr-IN': 'Marathi (मराठी)',
  'gu-IN': 'Gujarati (ગુજરાતી)',
  'ta-IN': 'Tamil (தமிழ்)',
  'te-IN': 'Telugu (తెలుగు)',
  'kn-IN': 'Kannada (ಕನ್ನಡ)',
  'ml-IN': 'Malayalam (മലയാളം)',
  'bn-IN': 'Bengali (বাংলা)',
  'pa-IN': 'Punjabi (ਪੰਜਾਬੀ)'
};

export function getPreferredLanguage() {
  return (typeof localStorage !== 'undefined' && localStorage.getItem('thoughtdrop_preferred_language')) || 'auto';
}

export function getOutputLanguageMode() {
  return (typeof localStorage !== 'undefined' && localStorage.getItem('thoughtdrop_output_language_mode')) || 'same';
}

export function getLanguageInstruction() {
  const pref = getPreferredLanguage();
  const mode = getOutputLanguageMode();
  const prefLabel = INDIAN_LANG_LABELS[pref] || pref;
  if (mode === 'english') {
    return `LANGUAGE RULE: The user may speak or type in English, Hindi, Marathi, Gujarati, Tamil, Telugu, Kannada, Malayalam, Bengali, Punjabi, or Hinglish (hint: ${prefLabel}). Understand it accurately and write title, summary, keyPoints, actionItems, and narrative in clear English.`;
  }
  return `LANGUAGE RULE: The user may speak or type in English, Hindi, Marathi, Gujarati, Tamil, Telugu, Kannada, Malayalam, Bengali, Punjabi, or Hinglish (hint: ${prefLabel}). Auto-detect the user's language and write title, summary, keyPoints, and actionItems in that SAME language (keep "category" as 1 English word for filtering).`;
}

/**
 * Shared Refinement Prompt Builder (Includes Today's Date for Calendar Extraction)
 */
function buildRefinementPrompt(rawText, userCategory) {
  const now = new Date();
  const todayIso = now.toISOString().split('T')[0];
  const dayName = now.toLocaleDateString('en-US', { weekday: 'long' });

  return `
You are an elite thinking partner and executive note taker.
Today's date is ${todayIso} (${dayName}).
${getLanguageInstruction()}
Analyze the following written note / thoughts and refine it into structured, highly readable sections.

User suggested category (optional): "${userCategory}"

Note content:
"""
${rawText}
"""

Return JSON with EXACTLY these fields:
- "title": A memorable, punchy title (max 5-7 words) that captures the core concept.
- "category": Think carefully and choose or invent the single best 1-word category tag for this thought (e.g. "Health", "Habits", "Routines", "Work", "Ideas", "Strategy", "Finance", "Travel", "Personal", "Shopping", "Learning").
- "summary": A crisp 2-3 sentence executive synthesis of what was written.
- "keyPoints": Array of 2 to 5 clear bullet points breaking down details, items, or reasoning mentioned.
- "actionItems": Array of concrete checkable next steps or to-do items (can be empty [] only if purely reflective with zero actions).
- "isCalendarEvent": boolean true ONLY for actual Important Dates, milestones, appointments, flights, meetings, birthdays, anniversaries, or specific one-off deadlines. MUST BE FALSE for daily/recurring habits, medicine/vitamin reminders, or routine chores (e.g., "take Vitamin D", "take medicine every Friday", "drink water", "workout daily") — keep those as regular Notes under "Health", "Habits", or "Routines" instead!
- "eventDate": string in "YYYY-MM-DD" format resolved relative to today (${todayIso}) if isCalendarEvent is true, otherwise null.
- "eventTime": string in 24-hour "HH:MM" format if a specific clock time was mentioned (e.g. "14:30" for 2:30 PM), otherwise null.
- "eventType": string — if eventTime is specified use "timed"; if NO time is specified, choose "full_day" for birthdays, anniversaries, holidays, trips, or milestones, OR choose "early_morning" for reminders, tasks, errands, or meetings that need an 8:00 AM alert. Null if isCalendarEvent is false.
- "eventTitle": crisp, clean title for the Google Calendar event if isCalendarEvent is true, otherwise null.
- "eventDescription": refined, clear message for the Google Calendar event description if isCalendarEvent is true, otherwise null.
- "recurrenceRule": RFC 5545 RRULE string if the user asks for a repeating/recurring reminder (e.g. "RRULE:FREQ=WEEKLY;BYDAY=FR" for every Friday, "RRULE:FREQ=DAILY" for every day, "RRULE:FREQ=MONTHLY;BYMONTHDAY=1" for 1st of every month, "RRULE:FREQ=YEARLY" for annual birthdays/anniversaries), otherwise null.
- "recurrenceLabel": short human-readable repeat label (e.g. "Every Friday", "Daily", "Monthly", "Yearly") if recurrenceRule is present, otherwise null.

Return ONLY raw valid JSON matching this schema. No markdown code blocks, no backticks, no extra text.
`.trim();
}

function normalizeParsedResult(parsed, rawText, userCategory) {
  const isCalendarEvent = Boolean(parsed.isCalendarEvent && parsed.eventDate);
  let rrule = isCalendarEvent && parsed.recurrenceRule ? String(parsed.recurrenceRule).trim() : null;
  if (rrule && !rrule.toUpperCase().startsWith('RRULE:')) {
    rrule = 'RRULE:' + rrule;
  }
  return {
    title: parsed.title || "Refined Thought",
    category: parsed.category || userCategory || "Idea",
    summary: parsed.summary || parsed.transcript || rawText,
    transcript: parsed.transcript || rawText || '',
    keyPoints: Array.isArray(parsed.keyPoints) ? parsed.keyPoints : [],
    actionItems: Array.isArray(parsed.actionItems) ? parsed.actionItems : [],
    isCalendarEvent: isCalendarEvent,
    eventDate: isCalendarEvent ? parsed.eventDate : null,
    eventTime: isCalendarEvent ? (parsed.eventTime || null) : null,
    eventType: isCalendarEvent ? (parsed.eventType || (parsed.eventTime ? 'timed' : 'early_morning')) : null,
    eventTitle: isCalendarEvent ? (parsed.eventTitle || parsed.title || 'Important Date') : null,
    eventDescription: isCalendarEvent ? (parsed.eventDescription || parsed.summary || rawText) : null,
    recurrenceRule: rrule,
    recurrenceLabel: isCalendarEvent && rrule ? (parsed.recurrenceLabel || 'Recurring') : null
  };
}

/**
 * Gemini Refinement with Multi-Key Rotation, Audio Multimodal & Token Tracking
 */
async function refineWithGemini(rawText, userCategory, preferredModel, audioAttachment = null) {
  let pool = getGeminiKeys();
  if (pool.length === 0) {
    throw new Error("No Gemini API keys found. Sign into Google (top-right) to sync your keys from your phone, or add a key in Settings (⚙).");
  }

  // If all keys in pool are marked exhausted, reset them so user is never permanently blocked
  if (pool.every(k => k.isExhausted)) {
    resetExhaustedKeys('gemini');
    pool = getGeminiKeys();
  }

  const promptText = audioAttachment
    ? `${buildRefinementPrompt('(Listen to the attached voice recording and transcribe it accurately in a "transcript" field)', userCategory)}\nAlso include "transcript": exact word-for-word transcript of what was spoken in the audio.`
    : buildRefinementPrompt(rawText, userCategory);

  const parts = [{ text: promptText }];
  if (audioAttachment && audioAttachment.base64) {
    parts.push({
      inline_data: {
        mime_type: audioAttachment.mimeType || 'audio/webm',
        data: audioAttachment.base64
      }
    });
  }

  const requestBody = {
    contents: [{ parts }],
    generationConfig: {
      temperature: 0.2,
      responseMimeType: "application/json"
    }
  };

  const primaryTarget = resolveGeminiModelEndpoint(preferredModel);
  // Prioritized live Google Gemini v1beta API endpoints (fast 3.5-flash-lite & 3.8-flash)
  const modelCandidates = [
    primaryTarget,
    'gemini-3.5-flash-lite',
    'gemini-3.8-flash',
    'gemini-flash-latest'
  ].filter((v, i, a) => a.indexOf(v) === i);

  let lastError = null;

  for (const entry of pool) {
    if (entry.isExhausted) continue;

    let quotaFailuresOnKey = 0;

    for (const modelName of modelCandidates) {
      try {
        const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${modelName}:generateContent?key=${entry.key}`;
        const response = await fetch(endpoint, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(requestBody)
        });

        if (!response.ok) {
          const errorData = await response.json().catch(() => ({}));
          const errMsg = errorData.error?.message || `HTTP ${response.status}`;

          // Check if quota exhausted (429 / ResourceExhausted) on THIS model; try other models first!
          if (response.status === 429 || errMsg.toLowerCase().includes('quota') || errMsg.toLowerCase().includes('resourceexhausted')) {
            console.warn(`Model ${modelName} hit quota on "${entry.label}" (${errMsg}). Trying next model...`);
            quotaFailuresOnKey++;
            lastError = new Error(errMsg);
            continue;
          }

          // If model not found or deprecated on this endpoint, try next model candidate
          if (response.status === 404 || errMsg.toLowerCase().includes('not found') || errMsg.toLowerCase().includes('no longer available')) {
            console.warn(`Model ${modelName} unavailable (${errMsg}). Trying next candidate...`);
            lastError = new Error(errMsg);
            continue;
          }

          throw new Error(errMsg);
        }

        const data = await response.json();

        // Track and record token usage
        const usage = data.usageMetadata || {};
        const promptTokens = usage.promptTokenCount || 0;
        const candidatesTokens = usage.candidatesTokenCount || 0;
        const totalTokens = usage.totalTokenCount || (promptTokens + candidatesTokens);
        recordKeyUsage('gemini', entry.id, promptTokens, candidatesTokens, totalTokens);

        const rawResponseText = data.candidates?.[0]?.content?.parts?.[0]?.text || '{}';
        const parsed = extractAndParseJson(rawResponseText);
        return normalizeParsedResult(parsed, rawText, userCategory);
      } catch (err) {
        lastError = err;
      }
    }

    // Only mark key exhausted if every model candidate on this key hit quota
    if (quotaFailuresOnKey >= modelCandidates.length) {
      console.warn(`All models exhausted quota on Gemini key "${entry.label}". Marking exhausted.`);
      markKeyExhausted('gemini', entry.id);
    }
  }

  throw lastError || new Error("All active Gemini keys in your pool failed or ran out of quota. Add another free key in Settings (⚙).");
}

/**
 * Groq Llama 3 Refinement (OpenAI-Compatible endpoint) with Token Tracking
 */
async function refineWithGroq(rawText, userCategory) {
  let pool = getGroqKeys();
  if (pool.length === 0) {
    throw new Error("No Groq API keys found. Sign into Google (top-right) to sync your keys from your phone, or add a Groq key in Settings (⚙).");
  }

  // Reset exhausted keys if all were marked exhausted
  if (pool.every(k => k.isExhausted)) {
    resetExhaustedKeys('groq');
    pool = getGroqKeys();
  }

  const promptText = buildRefinementPrompt(rawText, userCategory);

  const groqModels = ['llama-3.3-70b-versatile', 'llama-3.1-8b-instant'];

  for (const entry of pool) {
    if (entry.isExhausted) continue;

    for (const model of groqModels) {
      try {
        const response = await fetch('https://api.groq.com/openai/v1/chat/completions', {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'Authorization': `Bearer ${entry.key}`
          },
          body: JSON.stringify({
            model: model,
            messages: [
              { role: 'system', content: 'You are an executive structured note taker. Return valid JSON only.' },
              { role: 'user', content: promptText }
            ],
            response_format: { type: 'json_object' },
            temperature: 0.2
          })
        });

        if (!response.ok) {
          const errData = await response.json().catch(() => ({}));
          const errMsg = errData.error?.message || `HTTP ${response.status}`;
          if (response.status === 429 || errMsg.toLowerCase().includes('rate_limit') || errMsg.toLowerCase().includes('quota')) {
            console.warn(`Groq key "${entry.label}" quota exhausted. Failing over...`);
            markKeyExhausted('groq', entry.id);
            break;
          }
          continue;
        }

        const data = await response.json();

        // Track and record Groq token usage
        const usage = data.usage || {};
        const promptTokens = usage.prompt_tokens || 0;
        const candidatesTokens = usage.completion_tokens || 0;
        const totalTokens = usage.total_tokens || (promptTokens + candidatesTokens);
        recordKeyUsage('groq', entry.id, promptTokens, candidatesTokens, totalTokens);

        const content = data.choices?.[0]?.message?.content || '{}';
        const parsed = extractAndParseJson(content);
        return normalizeParsedResult(parsed, rawText, userCategory);
      } catch (err) {
        console.warn(`Groq attempt with key ${entry.label} failed:`, err);
      }
    }
  }

  throw new Error("All Groq keys in your pool failed or ran out of quota. Add another key in Settings (⚙).");
}

/**
 * One-time smart batch reclassification for existing notes:
 * - Assigns smart AI categories across all existing notes
 * - Moves routine/medicine/habit reminders out of Important Dates into Notes
 */
export async function batchReclassifyNotes(notes) {
  if (!Array.isArray(notes) || notes.length === 0) return [];
  const pool = getGeminiKeys();
  if (pool.length === 0) return [];

  const compactList = notes.map(n => ({
    id: String(n.id),
    title: n.title || '',
    summary: (n.summary || '').slice(0, 160),
    currentCategory: n.category || 'Idea',
    hasEventDate: Boolean(n.eventDate)
  }));

  const prompt = `
You are organizing a user's notes database.
Analyze each note below and decide:
1. "category": The best single-word category tag (e.g. "Health", "Habits", "Routines", "Work", "Finance", "Travel", "Strategy", "Personal", "Ideas", "Shopping").
2. "isImportantDate": boolean true ONLY if the note is a true calendar milestone, birthday, anniversary, flight, appointment, or specific deadline. Set to FALSE for daily/recurring habits, medicine/vitamin reminders, or routine chores (so they stay in Notes under Health/Habits/Routines instead of Important Dates).

Notes:
${JSON.stringify(compactList)}

Return ONLY a raw JSON object with key "results": [ { "id": "...", "category": "...", "isImportantDate": true/false } ].
`.trim();

  const requestBody = {
    contents: [{ parts: [{ text: prompt }] }],
    generationConfig: {
      temperature: 0.1,
      responseMimeType: "application/json"
    }
  };

  for (const entry of pool) {
    if (entry.isExhausted) continue;
    for (const modelName of ['gemini-3.5-flash-lite', 'gemini-3.8-flash']) {
      try {
        const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${modelName}:generateContent?key=${entry.key}`;
        const response = await fetch(endpoint, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(requestBody)
        });
        if (!response.ok) continue;

        const data = await response.json();
        const usage = data.usageMetadata || {};
        recordKeyUsage('gemini', entry.id, usage.promptTokenCount || 0, usage.candidatesTokenCount || 0, usage.totalTokenCount || 0);

        const rawText = data.candidates?.[0]?.content?.parts?.[0]?.text || '{}';
        const parsed = extractAndParseJson(rawText);
        if (Array.isArray(parsed.results)) {
          return parsed.results;
        }
      } catch (_) {}
    }
  }
  return [];
}

/**
 * Analyze one or multiple Health Documents (PDFs, photos, or text) in a SINGLE token-efficient Gemini request.
 * Returns an array of normalized HealthEntry objects.
 */
export async function analyzeHealthDocument({ files = [], fileBase64 = null, mimeType = null, textInput = '' } = {}) {
  let pool = getGeminiKeys();
  if (pool.length === 0) {
    throw new Error("No Gemini API keys found. Add a Gemini key in Settings (⚙) or sign in to sync keys.");
  }
  if (pool.every(k => k.isExhausted)) {
    resetExhaustedKeys('gemini');
    pool = getGeminiKeys();
  }

  const allFiles = Array.isArray(files) && files.length > 0
    ? files
    : (fileBase64 && mimeType ? [{ base64: fileBase64, mimeType }] : []);

  const todayIso = new Date().toISOString().slice(0, 10);
  const nowTime = new Date().toTimeString().slice(0, 5);

  const prompt = `
Parse all attached health files/PDFs/photos and user note ("${textInput || ''}") in one pass.
CRITICAL DATE RULE: Always extract the actual Test / Sample Collected / Report / Visit / Prescription date printed inside each document (convert DD/MM/YYYY or DD-MMM-YYYY to "YYYY-MM-DD"). ONLY use "${todayIso}" (and "${nowTime}") if NO date appears anywhere in the document or note.
Merge files from the same report/visit date into one entry; separate different dates/reports into items in "entries".
Return ONLY JSON: {"entries":[{
  "entryType":"sugar|bp|lab|prescription|vitals",
  "title":"short title",
  "dateStr":"YYYY-MM-DD",
  "timeStr":"HH:mm",
  "sugarMgDl":int|null,"sugarContext":"Fasting|Post-Meal|Random"|null,
  "fastingMgDl":int|null,"ppMgDl":int|null,
  "systolic":int|null,"diastolic":int|null,"pulse":int|null,
  "weightKg":number|null,"hba1c":number|null,
  "conditionGroup":"Diabetes|Blood Pressure|Lipid Profile|Thyroid|Kidney & Liver|Vitamins & Blood|General",
  "providerName":"",
  "summary":"1-2 sentence takeaway",
  "status":"normal|borderline|high|low",
  "biomarkers":[{"name":"","value":"","numericValue":0,"unit":"","refRange":"","refMin":0,"refMax":0,"status":"normal|borderline|high|low","group":""}],
  "medicines":[{"name":"","dosage":"","frequency":"","duration":""}]
}]}`.trim();

  const parts = [{ text: prompt }];
  for (const f of allFiles) {
    if (f?.base64 && f?.mimeType) {
      parts.push({
        inline_data: {
          mime_type: f.mimeType,
          data: f.base64
        }
      });
    }
  }

  const requestBody = {
    contents: [{ parts }],
    generationConfig: {
      temperature: 0.1,
      responseMimeType: "application/json"
    }
  };

  let lastError = null;
  for (const entry of pool) {
    if (entry.isExhausted) continue;
    for (const modelName of ['gemini-3.5-flash-lite', 'gemini-flash-latest', 'gemini-3.8-flash']) {
      try {
        const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${modelName}:generateContent?key=${entry.key}`;
        const response = await fetch(endpoint, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(requestBody)
        });
        if (!response.ok) {
          const errData = await response.json().catch(() => ({}));
          lastError = new Error(errData.error?.message || `HTTP ${response.status}`);
          continue;
        }
        const data = await response.json();
        const usage = data.usageMetadata || {};
        recordKeyUsage('gemini', entry.id, usage.promptTokenCount || 0, usage.candidatesTokenCount || 0, usage.totalTokenCount || 0);

        const rawText = data.candidates?.[0]?.content?.parts?.[0]?.text || '{}';
        const parsedRoot = extractAndParseJson(rawText);
        const rawList = Array.isArray(parsedRoot.entries) ? parsedRoot.entries : [parsedRoot];
        return rawList.map(parsed => ({
          entryType: ['sugar', 'bp', 'lab', 'prescription', 'vitals'].includes(parsed.entryType) ? parsed.entryType : 'vitals',
          title: parsed.title || 'Health Entry',
          dateStr: parsed.dateStr || todayIso,
          timeStr: parsed.timeStr || nowTime,
          sugarMgDl: Number.isFinite(Number(parsed.sugarMgDl)) && parsed.sugarMgDl !== null ? Math.round(Number(parsed.sugarMgDl)) : null,
          sugarContext: parsed.sugarContext || null,
          fastingMgDl: Number.isFinite(Number(parsed.fastingMgDl)) && parsed.fastingMgDl !== null ? Math.round(Number(parsed.fastingMgDl)) : null,
          ppMgDl: Number.isFinite(Number(parsed.ppMgDl)) && parsed.ppMgDl !== null ? Math.round(Number(parsed.ppMgDl)) : null,
          systolic: Number.isFinite(Number(parsed.systolic)) && parsed.systolic !== null ? Math.round(Number(parsed.systolic)) : null,
          diastolic: Number.isFinite(Number(parsed.diastolic)) && parsed.diastolic !== null ? Math.round(Number(parsed.diastolic)) : null,
          pulse: Number.isFinite(Number(parsed.pulse)) && parsed.pulse !== null ? Math.round(Number(parsed.pulse)) : null,
          weightKg: Number.isFinite(Number(parsed.weightKg)) && parsed.weightKg !== null ? Number(parsed.weightKg) : null,
          hba1c: Number.isFinite(Number(parsed.hba1c)) && parsed.hba1c !== null ? Number(parsed.hba1c) : null,
          conditionGroup: parsed.conditionGroup || 'General',
          providerName: parsed.providerName || '',
          summary: parsed.summary || '',
          status: ['normal', 'borderline', 'high', 'low'].includes(parsed.status) ? parsed.status : 'normal',
          biomarkers: Array.isArray(parsed.biomarkers) ? parsed.biomarkers : [],
          medicines: Array.isArray(parsed.medicines) ? parsed.medicines : []
        }));
      } catch (err) {
        lastError = err;
      }
    }
  }
  throw lastError || new Error("Failed to analyze health document with Gemini.");
}

/**
 * Generate a token-light clinical narrative for a Date-Range Health Report
 * using pre-computed exact stats (zero hallucinated numbers).
 */
export async function generateHealthRangeReport({ startDate, endDate, statsText }) {
  let pool = getGeminiKeys();
  if (pool.length === 0) {
    throw new Error("No Gemini API keys found. Add a Gemini key in Settings (⚙).");
  }
  if (pool.every(k => k.isExhausted)) {
    resetExhaustedKeys('gemini');
    pool = getGeminiKeys();
  }

  const prompt = `
You are a clear, supportive personal health analyst.
${getLanguageInstruction()}
Based ONLY on the verified patient stats from ${startDate} to ${endDate} below, produce a concise, doctor-friendly summary. Do NOT invent any numbers not in the data.

Stats:
${statsText}

Return ONLY JSON:
{
  "overallSummary": "2-3 sentence overview of how health trended in this period",
  "improvements": ["bullet 1", "bullet 2"],
  "needsAttention": ["bullet 1", "bullet 2"],
  "doctorQuestions": ["question 1", "question 2"]
}`.trim();

  const requestBody = {
    contents: [{ parts: [{ text: prompt }] }],
    generationConfig: {
      temperature: 0.2,
      responseMimeType: "application/json"
    }
  };

  let lastError = null;
  for (const entry of pool) {
    if (entry.isExhausted) continue;
    for (const modelName of ['gemini-3.5-flash-lite', 'gemini-flash-latest', 'gemini-3.8-flash']) {
      try {
        const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${modelName}:generateContent?key=${entry.key}`;
        const response = await fetch(endpoint, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(requestBody)
        });
        if (!response.ok) {
          const errData = await response.json().catch(() => ({}));
          lastError = new Error(errData.error?.message || `HTTP ${response.status}`);
          continue;
        }
        const data = await response.json();
        const usage = data.usageMetadata || {};
        recordKeyUsage('gemini', entry.id, usage.promptTokenCount || 0, usage.candidatesTokenCount || 0, usage.totalTokenCount || 0);

        const rawText = data.candidates?.[0]?.content?.parts?.[0]?.text || '{}';
        const parsed = extractAndParseJson(rawText);
        return {
          overallSummary: parsed.overallSummary || '',
          improvements: Array.isArray(parsed.improvements) ? parsed.improvements : [],
          needsAttention: Array.isArray(parsed.needsAttention) ? parsed.needsAttention : [],
          doctorQuestions: Array.isArray(parsed.doctorQuestions) ? parsed.doctorQuestions : []
        };
      } catch (err) {
        lastError = err;
      }
    }
  }
  throw lastError || new Error("Failed to generate health report.");
}

/**
 * Ask Health AI a question using a compact, token-light summary of logged health entries.
 * Respects the user's preferred Indian language & translation mode.
 */
export async function answerHealthQuestion({ question, healthContext }) {
  let pool = getGeminiKeys();
  if (pool.length === 0) {
    throw new Error("No Gemini API keys found. Add a Gemini key in Settings (⚙).");
  }
  if (pool.every(k => k.isExhausted)) {
    resetExhaustedKeys('gemini');
    pool = getGeminiKeys();
  }

  const prompt = `
You are a clear, supportive personal health assistant answering the user's question based ONLY on their logged health history below.
${getLanguageInstruction()}
Do NOT invent numbers or diagnoses. Keep the answer concise, warm, and easy to understand when spoken aloud (2-4 sentences).

User's Health History (compact):
${healthContext}

User's Question:
${question}

Return ONLY JSON:
{
  "answer": "Clear 2-4 sentence answer in the requested language",
  "speakableText": "Natural, conversational version without markdown/emojis suitable for text-to-speech"
}`.trim();

  const requestBody = {
    contents: [{ parts: [{ text: prompt }] }],
    generationConfig: {
      temperature: 0.25,
      responseMimeType: "application/json"
    }
  };

  let lastError = null;
  for (const entry of pool) {
    if (entry.isExhausted) continue;
    for (const modelName of ['gemini-3.5-flash-lite', 'gemini-flash-latest', 'gemini-3.8-flash']) {
      try {
        const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${modelName}:generateContent?key=${entry.key}`;
        const response = await fetch(endpoint, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(requestBody)
        });
        if (!response.ok) {
          const errData = await response.json().catch(() => ({}));
          lastError = new Error(errData.error?.message || `HTTP ${response.status}`);
          continue;
        }
        const data = await response.json();
        const usage = data.usageMetadata || {};
        recordKeyUsage('gemini', entry.id, usage.promptTokenCount || 0, usage.candidatesTokenCount || 0, usage.totalTokenCount || 0);

        const rawText = data.candidates?.[0]?.content?.parts?.[0]?.text || '{}';
        const parsed = extractAndParseJson(rawText);
        return {
          answer: parsed.answer || '',
          speakableText: parsed.speakableText || parsed.answer || ''
        };
      } catch (err) {
        lastError = err;
      }
    }
  }
  throw lastError || new Error("Failed to answer health question.");
}

/**
 * Analyze a receipt photo/PDF or quick expense/subscription text with Gemini.
 */
export async function analyzeBillDocument({ files = [], textInput = '' }) {
  let pool = getGeminiKeys();
  if (pool.length === 0) {
    throw new Error("No Gemini API keys found. Add a Gemini key in Settings (⚙).");
  }
  if (pool.every(k => k.isExhausted)) {
    resetExhaustedKeys('gemini');
    pool = getGeminiKeys();
  }

  const todayIso = new Date().toISOString().slice(0, 10);
  const prompt = `
You are an accurate personal finance & receipt parser.
Extract the bill, receipt, or subscription details from the attached image/PDF and/or user text.
Today's date is ${todayIso}. Use the actual bill/receipt date if shown, otherwise ${todayIso}.
${textInput ? `User note/text: ${textInput}` : ''}

Return ONLY JSON:
{
  "merchant": "Merchant or service name (e.g. Netflix, BigBasket, Airtel)",
  "amount": 0.0,
  "currency": "INR",
  "category": "Subscriptions | Utilities | Groceries | Dining | Health | Shopping | Travel | Other",
  "dateStr": "YYYY-MM-DD",
  "isRecurring": false,
  "billingCycle": "none | monthly | yearly | weekly",
  "nextDueDate": "YYYY-MM-DD or empty string if one-time",
  "notes": "Short 1-line summary of items or plan"
}`.trim();

  const parts = [{ text: prompt }];
  for (const f of files) {
    if (f?.base64 && f?.mimeType) {
      parts.push({ inlineData: { mimeType: f.mimeType, data: f.base64 } });
    }
  }

  const requestBody = {
    contents: [{ parts }],
    generationConfig: {
      temperature: 0.1,
      responseMimeType: "application/json"
    }
  };

  let lastError = null;
  for (const entry of pool) {
    if (entry.isExhausted) continue;
    for (const modelName of ['gemini-3.5-flash-lite', 'gemini-flash-latest', 'gemini-3.8-flash']) {
      try {
        const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${modelName}:generateContent?key=${entry.key}`;
        const response = await fetch(endpoint, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(requestBody)
        });
        if (!response.ok) {
          const errData = await response.json().catch(() => ({}));
          lastError = new Error(errData.error?.message || `HTTP ${response.status}`);
          continue;
        }
        const data = await response.json();
        const usage = data.usageMetadata || {};
        recordKeyUsage('gemini', entry.id, usage.promptTokenCount || 0, usage.candidatesTokenCount || 0, usage.totalTokenCount || 0);

        const rawText = data.candidates?.[0]?.content?.parts?.[0]?.text || '{}';
        const parsed = extractAndParseJson(rawText);
        const validCats = ['Subscriptions', 'Utilities', 'Groceries', 'Dining', 'Health', 'Shopping', 'Travel', 'Other'];
        return {
          merchant: parsed.merchant || 'Expense',
          amount: Number(parsed.amount) || 0,
          currency: parsed.currency || 'INR',
          category: validCats.includes(parsed.category) ? parsed.category : 'Other',
          dateStr: parsed.dateStr || todayIso,
          isRecurring: Boolean(parsed.isRecurring),
          billingCycle: ['monthly', 'yearly', 'weekly'].includes(parsed.billingCycle) ? parsed.billingCycle : 'none',
          nextDueDate: parsed.nextDueDate || '',
          notes: parsed.notes || ''
        };
      } catch (err) {
        lastError = err;
      }
    }
  }
  throw lastError || new Error("Failed to analyze bill/receipt.");
}
