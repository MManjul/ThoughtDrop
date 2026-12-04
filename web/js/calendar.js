/**
 * ThoughtDrop Web Studio - Google Calendar Automatic Sync & Fallback Engine
 * - Direct Google Calendar API v3 background sync when authorized
 * - Smart scheduling: Timed events, Early Morning (8:00 AM), or Full-Day events
 * - Zero-config Google Calendar deep-link fallback
 */

const CALENDAR_TOKEN_KEY = 'thoughtdrop_google_calendar_token';
const CALENDAR_TOKEN_EXP_KEY = 'thoughtdrop_google_calendar_token_exp';

export function getStoredCalendarToken() {
  const token = localStorage.getItem(CALENDAR_TOKEN_KEY);
  const exp = Number(localStorage.getItem(CALENDAR_TOKEN_EXP_KEY) || 0);
  if (!token) return null;
  // Tokens expire after ~55 mins to be safe
  if (exp > 0 && Date.now() > exp) {
    localStorage.removeItem(CALENDAR_TOKEN_KEY);
    localStorage.removeItem(CALENDAR_TOKEN_EXP_KEY);
    return null;
  }
  return token;
}

export function setStoredCalendarToken(token) {
  if (token) {
    localStorage.setItem(CALENDAR_TOKEN_KEY, token);
    localStorage.setItem(CALENDAR_TOKEN_EXP_KEY, String(Date.now() + 55 * 60 * 1000));
  } else {
    localStorage.removeItem(CALENDAR_TOKEN_KEY);
    localStorage.removeItem(CALENDAR_TOKEN_EXP_KEY);
  }
}

function getLocalTimeZone() {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
  } catch (_) {
    return 'UTC';
  }
}

function addOneHourToTime(dateStr, timeStr) {
  const [y, m, d] = dateStr.split('-').map(Number);
  const [hh, mm] = timeStr.split(':').map(Number);
  const dt = new Date(y, m - 1, d, hh, mm, 0);
  dt.setHours(dt.getHours() + 1);
  const pad = n => String(n).padStart(2, '0');
  return {
    endDate: `${dt.getFullYear()}-${pad(dt.getMonth() + 1)}-${pad(dt.getDate())}`,
    endTime: `${pad(dt.getHours())}:${pad(dt.getMinutes())}`
  };
}

function addOneDay(dateStr) {
  const [y, m, d] = dateStr.split('-').map(Number);
  const dt = new Date(y, m - 1, d);
  dt.setDate(dt.getDate() + 1);
  const pad = n => String(n).padStart(2, '0');
  return `${dt.getFullYear()}-${pad(dt.getMonth() + 1)}-${pad(dt.getDate())}`;
}

function formatOffsetIso(dateStr, timeStr) {
  const [y, m, d] = dateStr.split('-').map(Number);
  const [hh, mm] = timeStr.split(':').map(Number);
  const dt = new Date(y, m - 1, d, hh, mm, 0);
  const offsetMin = -dt.getTimezoneOffset();
  const sign = offsetMin >= 0 ? '+' : '-';
  const absMin = Math.abs(offsetMin);
  const pad = n => String(n).padStart(2, '0');
  const offH = pad(Math.floor(absMin / 60));
  const offM = pad(absMin % 60);
  return `${dateStr}T${timeStr}:00${sign}${offH}:${offM}`;
}

/**
 * Build Google Calendar REST API v3 Event Body
 */
export function buildCalendarEventPayload(note) {
  const eventDate = note.eventDate;
  const eventTime = note.eventTime;
  const eventType = note.eventType || (eventTime ? 'timed' : 'early_morning');
  const title = note.eventTitle || note.title || 'Important Date';
  const description = note.eventDescription || note.summary || note.transcript || '';
  const timeZone = getLocalTimeZone();

  let payload;
  if (eventType === 'full_day') {
    const nextDay = addOneDay(eventDate);
    payload = {
      summary: title,
      description: `${description}\n\n— Added via ThoughtDrop AI`,
      start: { date: eventDate },
      end: { date: nextDay },
      reminders: {
        useDefault: true
      }
    };
  } else if (eventType === 'timed' && eventTime) {
    const { endDate, endTime } = addOneHourToTime(eventDate, eventTime);
    payload = {
      summary: title,
      description: `${description}\n\n— Added via ThoughtDrop AI`,
      start: {
        dateTime: formatOffsetIso(eventDate, eventTime),
        timeZone
      },
      end: {
        dateTime: formatOffsetIso(endDate, endTime),
        timeZone
      },
      reminders: {
        useDefault: false,
        overrides: [
          { method: 'popup', minutes: 10 },
          { method: 'popup', minutes: 0 }
        ]
      }
    };
  } else {
    // Default: Early Morning (8:00 AM - 8:30 AM)
    payload = {
      summary: title,
      description: `${description}\n\n— Added via ThoughtDrop AI`,
      start: {
        dateTime: formatOffsetIso(eventDate, '08:00'),
        timeZone
      },
      end: {
        dateTime: formatOffsetIso(eventDate, '08:30'),
        timeZone
      },
      reminders: {
        useDefault: false,
        overrides: [
          { method: 'popup', minutes: 0 }
        ]
      }
    };
  }

  if (note.recurrenceRule) {
    const rrule = String(note.recurrenceRule).trim();
    payload.recurrence = [rrule.toUpperCase().startsWith('RRULE:') ? rrule : `RRULE:${rrule}`];
  }
  return payload;
}

/**
 * Build zero-config fallback Google Calendar URL
 */
export function buildGoogleCalendarUrl(note) {
  const eventDate = note.eventDate;
  if (!eventDate) return 'https://calendar.google.com/';

  const eventTime = note.eventTime;
  const eventType = note.eventType || (eventTime ? 'timed' : 'early_morning');
  const title = encodeURIComponent(note.eventTitle || note.title || 'Important Date');
  const details = encodeURIComponent(`${note.eventDescription || note.summary || ''}\n\n— Added via ThoughtDrop AI`);

  let datesParam = '';
  const compactDate = eventDate.replace(/-/g, '');

  if (eventType === 'full_day') {
    const nextDayCompact = addOneDay(eventDate).replace(/-/g, '');
    datesParam = `${compactDate}/${nextDayCompact}`;
  } else if (eventType === 'timed' && eventTime) {
    const startCompact = `${compactDate}T${eventTime.replace(':', '')}00`;
    const { endDate, endTime } = addOneHourToTime(eventDate, eventTime);
    const endCompact = `${endDate.replace(/-/g, '')}T${endTime.replace(':', '')}00`;
    datesParam = `${startCompact}/${endCompact}`;
  } else {
    // Early morning 08:00 - 08:30
    datesParam = `${compactDate}T080000/${compactDate}T083000`;
  }

  let url = `https://calendar.google.com/calendar/render?action=TEMPLATE&text=${title}&dates=${datesParam}&details=${details}`;
  if (note.recurrenceRule) {
    url += `&recur=${encodeURIComponent(note.recurrenceRule)}`;
  }
  return url;
}

/**
 * Automatically push event to user's Google Calendar via REST API v3
 */
export async function syncEventToGoogleCalendar(note) {
  if (!note || !note.eventDate) {
    return { synced: false, error: 'Missing event date' };
  }

  const token = getStoredCalendarToken();
  const fallbackUrl = buildGoogleCalendarUrl(note);

  if (!token) {
    return { synced: false, needsAuth: true, fallbackUrl };
  }

  const payload = buildCalendarEventPayload(note);

  try {
    const res = await fetch('https://www.googleapis.com/calendar/v3/calendars/primary/events', {
      method: 'POST',
      headers: {
        'Authorization': `Bearer ${token}`,
        'Content-Type': 'application/json'
      },
      body: JSON.stringify(payload)
    });

    if (!res.ok) {
      const errData = await res.json().catch(() => ({}));
      if (res.status === 401 || res.status === 403) {
        setStoredCalendarToken(null);
        return {
          synced: false,
          needsAuth: true,
          error: errData.error?.message || `Calendar authorization needed (${res.status})`,
          fallbackUrl
        };
      }
      return {
        synced: false,
        error: errData.error?.message || `HTTP ${res.status}`,
        fallbackUrl
      };
    }

    const created = await res.json();
    return {
      synced: true,
      calendarEventId: created.id,
      htmlLink: created.htmlLink || fallbackUrl
    };
  } catch (err) {
    return {
      synced: false,
      error: err.message,
      fallbackUrl
    };
  }
}
