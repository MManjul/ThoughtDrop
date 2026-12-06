import test, { beforeEach, describe } from 'node:test';
import assert from 'node:assert/strict';

// Polyfill localStorage for Node test environment
const store = new Map();
globalThis.localStorage = {
  getItem(key) {
    return store.has(key) ? store.get(key) : null;
  },
  setItem(key, val) {
    store.set(key, String(val));
  },
  removeItem(key) {
    store.delete(key);
  },
  clear() {
    store.clear();
  }
};

const {
  getGeminiKeys,
  getGroqKeys,
  markKeyExhausted,
  resetExhaustedKeys,
  recordKeyUsage,
  calculateEstimatedCost,
  resetTokenStats,
  extractAndParseJson,
  resolveGeminiModelEndpoint,
  refineTextWithAI,
  refineAudioWithAI,
  batchReclassifyNotes
} = await import('../js/ai.js');

const {
  getStoredCalendarToken,
  setStoredCalendarToken,
  buildCalendarEventPayload,
  buildGoogleCalendarUrl,
  syncEventToGoogleCalendar
} = await import('../js/calendar.js');

describe('ThoughtDrop AI Engine & Quota Pool Tests', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  test('resolves Hydrogen, Neon, and Flash Lite UI names to live Gemini API endpoints', () => {
    assert.equal(resolveGeminiModelEndpoint('gemini-4-hydrogen'), 'gemini-3.8-flash');
    assert.equal(resolveGeminiModelEndpoint('gemini-4-neon'), 'gemini-3.5-flash-lite');
    assert.equal(resolveGeminiModelEndpoint('gemini-3.5-flash-lite'), 'gemini-3.5-flash-lite');
  });

  test('extractAndParseJson handles markdown fences and surrounding prose', () => {
    const raw1 = '```json\n{"title":"Test Note","category":"Idea"}\n```';
    assert.deepEqual(extractAndParseJson(raw1), { title: 'Test Note', category: 'Idea' });

    const raw2 = 'Here is your JSON:\n{"title":"Prose Note","category":"Work"}\nHope this helps!';
    assert.deepEqual(extractAndParseJson(raw2), { title: 'Prose Note', category: 'Work' });
  });

  test('records token usage and calculates estimated USD cost accurately', () => {
    localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify([
      { id: 'k1', key: 'AIzaTest1', label: 'Primary', isExhausted: false }
    ]));

    recordKeyUsage('gemini', 'k1', 1000, 500, 1500);
    const pool = getGeminiKeys();
    assert.equal(pool[0].callCount, 1);
    assert.equal(pool[0].promptTokens, 1000);
    assert.equal(pool[0].candidatesTokens, 500);
    assert.equal(pool[0].totalTokens, 1500);

    const cost = calculateEstimatedCost('gemini', 1_000_000, 1_000_000);
    assert.ok(Math.abs(cost - 0.375) < 1e-6);

    resetTokenStats('gemini');
    assert.equal(getGeminiKeys()[0].totalTokens, 0);
    assert.equal(getGeminiKeys()[0].callCount, 0);
  });

  test('auto-recovers keys marked exhausted more than 1 hour ago', () => {
    const twoHoursAgo = Date.now() - 2 * 3600 * 1000;
    localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify([
      { id: 'k1', key: 'AIzaOld', label: 'Old', isExhausted: true, lastExhaustedAt: twoHoursAgo }
    ]));

    const keys = getGeminiKeys();
    assert.equal(keys[0].isExhausted, false);
  });

  test('falls back to gemini-3.8-flash on same key when gemini-3.5-flash-lite returns 429', async () => {
    localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify([
      { id: 'k1', key: 'AIzaKey1', label: 'Primary', isExhausted: false }
    ]));
    localStorage.setItem('thoughtdrop_selected_model', 'gemini-4-neon');

    const calledEndpoints = [];
    globalThis.fetch = async (url) => {
      calledEndpoints.push(url);
      if (url.includes('gemini-3.5-flash-lite')) {
        return {
          ok: false,
          status: 429,
          json: async () => ({ error: { message: 'Quota exceeded for gemini-3.5-flash-lite' } })
        };
      }
      return {
        ok: true,
        status: 200,
        json: async () => ({
          usageMetadata: { promptTokenCount: 120, candidatesTokenCount: 45, totalTokenCount: 165 },
          candidates: [{
            content: {
              parts: [{
                text: JSON.stringify({
                  title: 'Fallback Success',
                  category: 'Work',
                  summary: 'Refined via 3.8-flash fallback.',
                  keyPoints: ['Point A'],
                  actionItems: ['Action 1'],
                  isCalendarEvent: false
                })
              }]
            }
          }]
        })
      };
    };

    const result = await refineTextWithAI('Test raw note', 'Work');
    assert.equal(result.title, 'Fallback Success');
    assert.equal(calledEndpoints.length, 2);
    assert.ok(calledEndpoints[0].includes('gemini-3.5-flash-lite'));
    assert.ok(calledEndpoints[1].includes('gemini-3.8-flash'));
    // Key should NOT be marked exhausted because 3.8-flash succeeded on the same key
    assert.equal(getGeminiKeys()[0].isExhausted, false);
    assert.equal(getGeminiKeys()[0].totalTokens, 165);
  });

  test('rotates to second Gemini key when all models on first key hit 429', async () => {
    localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify([
      { id: 'k1', key: 'AIzaKey1', label: 'Key 1', isExhausted: false },
      { id: 'k2', key: 'AIzaKey2', label: 'Key 2', isExhausted: false }
    ]));

    globalThis.fetch = async (url) => {
      if (url.includes('AIzaKey1')) {
        return {
          ok: false,
          status: 429,
          json: async () => ({ error: { message: 'Quota exceeded' } })
        };
      }
      return {
        ok: true,
        status: 200,
        json: async () => ({
          usageMetadata: { promptTokenCount: 50, candidatesTokenCount: 30, totalTokenCount: 80 },
          candidates: [{
            content: {
              parts: [{
                text: JSON.stringify({
                  title: 'Key 2 Success',
                  category: 'Idea',
                  summary: 'Rotated to Key 2.',
                  keyPoints: [],
                  actionItems: []
                })
              }]
            }
          }]
        })
      };
    };

    const result = await refineTextWithAI('Rotate keys test', 'Idea');
    assert.equal(result.title, 'Key 2 Success');
    const pool = getGeminiKeys();
    assert.equal(pool[0].isExhausted, true);
    assert.equal(pool[1].isExhausted, false);
  });

  test('fails over to Groq Cloud when all Gemini keys fail in auto mode', async () => {
    localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify([
      { id: 'g1', key: 'AIzaDead', label: 'Dead Gemini', isExhausted: false }
    ]));
    localStorage.setItem('thoughtdrop_groq_pool', JSON.stringify([
      { id: 'q1', key: 'gsk_LiveGroq', label: 'Groq Backup', isExhausted: true }
    ]));

    globalThis.fetch = async (url) => {
      if (url.includes('generativelanguage.googleapis.com')) {
        return {
          ok: false,
          status: 429,
          json: async () => ({ error: { message: 'Quota exhausted' } })
        };
      }
      return {
        ok: true,
        status: 200,
        json: async () => ({
          usage: { prompt_tokens: 90, completion_tokens: 40, total_tokens: 130 },
          choices: [{
            message: {
              content: JSON.stringify({
                title: 'Groq Failover Note',
                category: 'Strategy',
                summary: 'Rescued by Groq Llama 3.',
                keyPoints: ['Fast'],
                actionItems: [],
                isCalendarEvent: true,
                eventDate: '2026-12-15',
                eventTime: null,
                eventType: 'full_day',
                eventTitle: "Mom's Birthday",
                eventDescription: 'Celebrate all day'
              })
            }
          }]
        })
      };
    };

    const result = await refineTextWithAI("Save Dec 15 in my calendar for Mom's birthday", 'Personal');
    assert.equal(result.title, 'Groq Failover Note');
    assert.equal(result.isCalendarEvent, true);
    assert.equal(result.eventDate, '2026-12-15');
    assert.equal(result.eventType, 'full_day');
    assert.equal(getGroqKeys()[0].totalTokens, 130);
  });

  test('refineAudioWithAI sends recorded audio inline_data to Gemini when speech-to-text is empty', async () => {
    localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify([
      { id: 'k1', key: 'AIzaAudio', label: 'Audio Key', isExhausted: false }
    ]));

    let capturedBody = null;
    globalThis.fetch = async (url, opts) => {
      capturedBody = JSON.parse(opts.body);
      return {
        ok: true,
        status: 200,
        json: async () => ({
          usageMetadata: { promptTokenCount: 200, candidatesTokenCount: 60, totalTokenCount: 260 },
          candidates: [{
            content: {
              parts: [{
                text: JSON.stringify({
                  title: 'Voice Note Transcribed',
                  category: 'Idea',
                  summary: 'Gemini transcribed and refined the audio directly.',
                  transcript: 'Build a voice-first workflow for ThoughtDrop.',
                  keyPoints: ['Audio multimodal'],
                  actionItems: []
                })
              }]
            }
          }]
        })
      };
    };

    const result = await refineAudioWithAI('BASE64AUDIO', 'audio/webm', 'Idea');
    assert.equal(result.title, 'Voice Note Transcribed');
    assert.equal(result.transcript, 'Build a voice-first workflow for ThoughtDrop.');
    assert.equal(capturedBody.contents[0].parts[1].inline_data.mime_type, 'audio/webm');
    assert.equal(capturedBody.contents[0].parts[1].inline_data.data, 'BASE64AUDIO');
  });

  test('batchReclassifyNotes moves routine medicine reminders out of Important Dates and assigns smart categories', async () => {
    localStorage.setItem('thoughtdrop_gemini_pool', JSON.stringify([
      { id: 'k1', key: 'AIzaReorg', label: 'Reorg Key', isExhausted: false }
    ]));

    globalThis.fetch = async () => ({
      ok: true,
      status: 200,
      json: async () => ({
        usageMetadata: { promptTokenCount: 150, candidatesTokenCount: 40, totalTokenCount: 190 },
        candidates: [{
          content: {
            parts: [{
              text: JSON.stringify({
                results: [
                  { id: '1', category: 'Health', isImportantDate: false },
                  { id: '2', category: 'Personal', isImportantDate: true }
                ]
              })
            }]
          }
        }]
      })
    });

    const results = await batchReclassifyNotes([
      { id: '1', title: 'Take Vitamin D tablet', summary: 'Daily reminder at 9 AM', eventDate: '2026-12-07' },
      { id: '2', title: "Mom's Birthday", summary: 'Celebrate on Dec 15', eventDate: '2026-12-15' }
    ]);

    assert.equal(results.length, 2);
    assert.equal(results[0].category, 'Health');
    assert.equal(results[0].isImportantDate, false);
    assert.equal(results[1].category, 'Personal');
    assert.equal(results[1].isImportantDate, true);
  });
});

describe('ThoughtDrop Google Calendar Sync & Payload Tests', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  test('builds timed, early_morning (8 AM), and full_day payloads correctly', () => {
    const timedPayload = buildCalendarEventPayload({
      eventDate: '2026-12-10',
      eventTime: '14:30',
      eventType: 'timed',
      eventTitle: 'Dentist Appointment',
      eventDescription: 'Routine checkup'
    });
    assert.equal(timedPayload.summary, 'Dentist Appointment');
    assert.ok(timedPayload.start.dateTime.startsWith('2026-12-10T14:30:00'));
    assert.ok(timedPayload.end.dateTime.startsWith('2026-12-10T15:30:00'));

    const morningPayload = buildCalendarEventPayload({
      eventDate: '2026-12-12',
      eventTime: null,
      eventType: 'early_morning',
      eventTitle: 'Submit Tax Forms',
      eventDescription: 'Morning reminder'
    });
    assert.ok(morningPayload.start.dateTime.startsWith('2026-12-12T08:00:00'));
    assert.ok(morningPayload.end.dateTime.startsWith('2026-12-12T08:30:00'));

    const fullDayPayload = buildCalendarEventPayload({
      eventDate: '2026-12-31',
      eventTime: null,
      eventType: 'full_day',
      eventTitle: 'New Year Eve',
      eventDescription: 'All day celebration'
    });
    assert.equal(fullDayPayload.start.date, '2026-12-31');
    assert.equal(fullDayPayload.end.date, '2027-01-01');
    assert.equal(fullDayPayload.recurrence, undefined);

    const recurringPayload = buildCalendarEventPayload({
      eventDate: '2026-12-11',
      eventTime: '08:00',
      eventType: 'early_morning',
      eventTitle: 'Weekly Friday Review',
      eventDescription: 'Review weekly goals every Friday',
      recurrenceRule: 'RRULE:FREQ=WEEKLY;BYDAY=FR'
    });
    assert.deepEqual(recurringPayload.recurrence, ['RRULE:FREQ=WEEKLY;BYDAY=FR']);
  });

  test('builds valid Google Calendar fallback URLs', () => {
    const url = buildGoogleCalendarUrl({
      eventDate: '2026-12-25',
      eventType: 'full_day',
      eventTitle: 'Christmas',
      eventDescription: 'Holiday'
    });
    assert.ok(url.startsWith('https://calendar.google.com/calendar/render?action=TEMPLATE'));
    assert.ok(url.includes('dates=20261225/20261226'));
  });

  test('syncEventToGoogleCalendar handles missing auth, 200 success, and 401 expiry', async () => {
    const note = {
      eventDate: '2026-12-20',
      eventType: 'early_morning',
      eventTitle: 'Flight Check-in',
      eventDescription: 'Online check-in'
    };

    // 1. Missing token
    const noAuthRes = await syncEventToGoogleCalendar(note);
    assert.equal(noAuthRes.synced, false);
    assert.equal(noAuthRes.needsAuth, true);

    // 2. Valid token & 200 OK
    setStoredCalendarToken('ya29.valid_token');
    globalThis.fetch = async () => ({
      ok: true,
      status: 200,
      json: async () => ({ id: 'gcal_evt_123', htmlLink: 'https://calendar.google.com/event?eid=123' })
    });
    const okRes = await syncEventToGoogleCalendar(note);
    assert.equal(okRes.synced, true);
    assert.equal(okRes.calendarEventId, 'gcal_evt_123');

    // 3. Expired token (401) clears stored token
    globalThis.fetch = async () => ({
      ok: false,
      status: 401,
      json: async () => ({ error: { message: 'Invalid Credentials' } })
    });
    const expiredRes = await syncEventToGoogleCalendar(note);
    assert.equal(expiredRes.synced, false);
    assert.equal(expiredRes.needsAuth, true);
    assert.equal(getStoredCalendarToken(), null);
  });
});
