package com.thoughtdrop.app.data.calendar

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.util.Log
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.thoughtdrop.app.data.model.NoteEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class CalendarSyncResult(
    val synced: Boolean,
    val calendarEventId: String? = null,
    val needsResolution: Boolean = false,
    val pendingIntent: PendingIntent? = null,
    val error: String? = null
)

data class CalendarAuthState(
    val accessToken: String? = null,
    val pendingIntent: PendingIntent? = null,
    val error: String? = null
)

class CalendarManager(private val context: Context) {
    companion object {
        private const val TAG = "CalendarManager"
        private const val CALENDAR_SCOPE = "https://www.googleapis.com/auth/calendar.events"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val gson = Gson()

    /**
     * Attempts to get a Google OAuth2 access token with Calendar scope.
     * If interactive consent is needed for the first time, returns pendingIntent.
     */
    suspend fun getCalendarAuthorization(): CalendarAuthState = suspendCancellableCoroutine { cont ->
        try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(CALENDAR_SCOPE)))
                .build()

            Identity.getAuthorizationClient(context)
                .authorize(request)
                .addOnSuccessListener { result ->
                    if (result.hasResolution()) {
                        cont.resume(CalendarAuthState(pendingIntent = result.pendingIntent))
                    } else if (!result.accessToken.isNullOrBlank()) {
                        cont.resume(CalendarAuthState(accessToken = result.accessToken))
                    } else {
                        cont.resume(CalendarAuthState(error = "No access token returned"))
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "Calendar auth failed: ${e.message}")
                    cont.resume(CalendarAuthState(error = e.localizedMessage))
                }
        } catch (e: Exception) {
            Log.w(TAG, "Auth client error: ${e.message}")
            cont.resume(CalendarAuthState(error = e.localizedMessage))
        }
    }

    fun extractTokenFromResolutionIntent(data: Intent?): String? {
        if (data == null) return null
        return try {
            val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            result.accessToken
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract token from intent: ${e.message}")
            null
        }
    }

    /**
     * Automatically syncs a note's important date to Google Calendar via REST API v3.
     */
    suspend fun syncNoteToGoogleCalendar(note: NoteEntity, overrideToken: String? = null): CalendarSyncResult = withContext(Dispatchers.IO) {
        val eventDate = note.eventDate
        if (eventDate.isNullOrBlank()) {
            return@withContext CalendarSyncResult(synced = false, error = "No event date found")
        }

        val token = overrideToken ?: run {
            val authState = getCalendarAuthorization()
            if (authState.pendingIntent != null) {
                return@withContext CalendarSyncResult(
                    synced = false,
                    needsResolution = true,
                    pendingIntent = authState.pendingIntent,
                    error = "Google Calendar permission required"
                )
            }
            authState.accessToken ?: return@withContext CalendarSyncResult(
                synced = false,
                error = authState.error ?: "Google Sign-In required"
            )
        }

        try {
            val payload = buildCalendarEventPayload(note, eventDate)
            val body = gson.toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType())

            val req = Request.Builder()
                .url("https://www.googleapis.com/calendar/v3/calendars/primary/events")
                .addHeader("Authorization", "Bearer $token")
                .post(body)
                .build()

            client.newCall(req).execute().use { resp ->
                val respStr = resp.body?.string() ?: "{}"
                if (!resp.isSuccessful) {
                    return@withContext CalendarSyncResult(
                        synced = false,
                        error = "Google Calendar API (${resp.code}): $respStr"
                    )
                }
                val json = gson.fromJson(respStr, JsonObject::class.java)
                val eventId = json.get("id")?.asString
                return@withContext CalendarSyncResult(synced = true, calendarEventId = eventId)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync to Google Calendar", e)
            return@withContext CalendarSyncResult(synced = false, error = e.localizedMessage)
        }
    }

    private fun buildCalendarEventPayload(note: NoteEntity, eventDate: String): JsonObject {
        val eventType = note.eventType ?: if (!note.eventTime.isNullOrBlank()) "timed" else "early_morning"
        val timeZoneId = TimeZone.getDefault().id

        val root = JsonObject().apply {
            addProperty("summary", note.title)
            addProperty("description", "${note.summary}\n\n${note.transcript}\n\n— Added via ThoughtDrop AI".trim())
        }

        when (eventType) {
            "full_day" -> {
                val nextDay = addOneDay(eventDate)
                root.add("start", JsonObject().apply { addProperty("date", eventDate) })
                root.add("end", JsonObject().apply { addProperty("date", nextDay) })
                root.add("reminders", JsonObject().apply { addProperty("useDefault", true) })
            }
            "timed" -> {
                val timeStr = note.eventTime ?: "09:00"
                val startIso = formatOffsetIso(eventDate, timeStr)
                val endIso = formatOffsetIsoPlusMinutes(eventDate, timeStr, 60)
                root.add("start", JsonObject().apply {
                    addProperty("dateTime", startIso)
                    addProperty("timeZone", timeZoneId)
                })
                root.add("end", JsonObject().apply {
                    addProperty("dateTime", endIso)
                    addProperty("timeZone", timeZoneId)
                })
                root.add("reminders", JsonObject().apply {
                    addProperty("useDefault", false)
                    add("overrides", JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("method", "popup")
                            addProperty("minutes", 10)
                        })
                        add(JsonObject().apply {
                            addProperty("method", "popup")
                            addProperty("minutes", 0)
                        })
                    })
                })
            }
            else -> {
                // early_morning (8:00 AM - 8:30 AM)
                val startIso = formatOffsetIso(eventDate, "08:00")
                val endIso = formatOffsetIso(eventDate, "08:30")
                root.add("start", JsonObject().apply {
                    addProperty("dateTime", startIso)
                    addProperty("timeZone", timeZoneId)
                })
                root.add("end", JsonObject().apply {
                    addProperty("dateTime", endIso)
                    addProperty("timeZone", timeZoneId)
                })
                root.add("reminders", JsonObject().apply {
                    addProperty("useDefault", false)
                    add("overrides", JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("method", "popup")
                            addProperty("minutes", 0)
                        })
                    })
                })
            }
        }

        if (!note.recurrenceRule.isNullOrBlank()) {
            val rawRule = note.recurrenceRule.trim()
            val normalizedRule = if (rawRule.startsWith("RRULE:", ignoreCase = true)) rawRule else "RRULE:$rawRule"
            root.add("recurrence", JsonArray().apply { add(normalizedRule) })
        }

        return root
    }

    /**
     * Zero-config fallback: Opens the device's Google Calendar app pre-filled with the refined event.
     */
    fun openCalendarFallbackIntent(note: NoteEntity) {
        val eventDate = note.eventDate ?: return
        val eventType = note.eventType ?: if (!note.eventTime.isNullOrBlank()) "timed" else "early_morning"

        val cal = parseDate(eventDate)
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, note.title)
            putExtra(CalendarContract.Events.DESCRIPTION, "${note.summary}\n\n${note.transcript}".trim())
            if (!note.recurrenceRule.isNullOrBlank()) {
                val rruleValue = note.recurrenceRule.trim().removePrefix("RRULE:").removePrefix("rrule:")
                putExtra(CalendarContract.Events.RRULE, rruleValue)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        if (eventType == "full_day") {
            intent.putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
            intent.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, cal.timeInMillis)
            intent.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, cal.timeInMillis + 24 * 60 * 60 * 1000L)
        } else {
            val parts = (note.eventTime ?: "08:00").split(":")
            val hour = parts.getOrNull(0)?.toIntOrNull() ?: 8
            val min = parts.getOrNull(1)?.toIntOrNull() ?: 0
            cal.set(Calendar.HOUR_OF_DAY, hour)
            cal.set(Calendar.MINUTE, min)
            cal.set(Calendar.SECOND, 0)
            val startMillis = cal.timeInMillis
            val durationMillis = if (eventType == "timed") 60 * 60 * 1000L else 30 * 60 * 1000L
            intent.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
            intent.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMillis + durationMillis)
        }

        context.startActivity(intent)
    }

    private fun parseDate(dateStr: String): Calendar {
        val parts = dateStr.split("-")
        val cal = Calendar.getInstance()
        val year = parts.getOrNull(0)?.toIntOrNull() ?: cal.get(Calendar.YEAR)
        val month = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
        val day = parts.getOrNull(2)?.toIntOrNull() ?: 1
        cal.set(year, month, day, 0, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal
    }

    private fun addOneDay(dateStr: String): String {
        val cal = parseDate(dateStr)
        cal.add(Calendar.DAY_OF_MONTH, 1)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    private fun formatOffsetIso(dateStr: String, timeStr: String): String {
        return formatOffsetIsoPlusMinutes(dateStr, timeStr, 0)
    }

    private fun formatOffsetIsoPlusMinutes(dateStr: String, timeStr: String, addMin: Int): String {
        val cal = parseDate(dateStr)
        val parts = timeStr.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: 8
        val min = parts.getOrNull(1)?.toIntOrNull() ?: 0
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, min)
        cal.add(Calendar.MINUTE, addMin)

        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        return sdf.format(cal.time)
    }
}
