package com.thoughtdrop.app.data.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import com.thoughtdrop.app.data.model.BiomarkerItem
import com.thoughtdrop.app.data.model.HealthEntryEntity
import com.thoughtdrop.app.data.model.MedicineItem
import com.thoughtdrop.app.data.model.NoteEntity
import com.thoughtdrop.app.data.repository.SettingsRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

data class ParsedNoteResult(
    @SerializedName("title") val title: String = "Untitled Thought",
    @SerializedName("category") val category: String = "Idea",
    @SerializedName("summary") val summary: String = "",
    @SerializedName("keyPoints") val keyPoints: List<String> = emptyList(),
    @SerializedName("actionItems") val actionItems: List<String> = emptyList(),
    @SerializedName("transcript") val transcript: String = "",
    @SerializedName("hasReminder") val hasReminder: Boolean = false,
    @SerializedName("reminderTask") val reminderTask: String? = null,
    @SerializedName("reminderHour") val reminderHour: Int? = null,
    @SerializedName("reminderMinute") val reminderMinute: Int? = null,
    @SerializedName("isCalendarEvent") val isCalendarEvent: Boolean = false,
    @SerializedName("eventDate") val eventDate: String? = null,
    @SerializedName("eventTime") val eventTime: String? = null,
    @SerializedName("eventType") val eventType: String? = null,
    @SerializedName("eventTitle") val eventTitle: String? = null,
    @SerializedName("eventDescription") val eventDescription: String? = null,
    @SerializedName("recurrenceRule") val recurrenceRule: String? = null,
    @SerializedName("recurrenceLabel") val recurrenceLabel: String? = null
)

class GeminiAudioClient {
    companion object {
        private const val TAG = "GeminiAudioClient"
        const val DEFAULT_MODEL = "gemini-4-hydrogen"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    private val gson = Gson()

    suspend fun analyzeAudio(
        audioFile: File,
        settingsRepo: SettingsRepository,
        preferredModel: String = DEFAULT_MODEL
    ): Result<ParsedNoteResult> = withContext(Dispatchers.IO) {
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext Result.failure(IllegalStateException("Audio file is empty or missing."))
        }

        val todayStr = java.text.SimpleDateFormat("yyyy-MM-dd (EEEE)", java.util.Locale.US).format(java.util.Date())
        val promptText = """
            You are an elite thinking partner and executive note taker.
            Today's date is $todayStr.
            ${settingsRepo.getLanguageInstruction()}
            Listen carefully to this voice note and break it down cleanly into structured, highly readable sections.
            
            Return JSON with EXACTLY these fields:
            - "title": A memorable, punchy title (max 5-7 words) that captures the core concept.
            - "category": Think carefully and choose or invent the single best 1-word category tag (e.g. "Health", "Habits", "Routines", "Work", "Ideas", "Strategy", "Finance", "Travel", "Personal", "Shopping", "Learning").
            - "summary": A crisp 2-3 sentence executive synthesis of what was said.
            - "keyPoints": Array of 2 to 5 clear bullet points breaking down details, items, or reasoning mentioned.
            - "actionItems": Array of concrete checkable next steps or to-do checklist items (empty [] only if pure rambling with zero action).
            - "transcript": Exact word-for-word transcript of what was spoken.
            - "hasReminder": boolean true IF the user explicitly or implicitly gives a voice command to set a reminder or alarm (e.g. "remind me to...", "set an alarm at...", "schedule meeting tomorrow 10am"), false otherwise.
            - "reminderTask": brief title of the task to be reminded about if hasReminder is true, otherwise null.
            - "reminderHour": integer hour 0-23 if a reminder time is specified (e.g. 14 for 2pm, 9 for 9am), otherwise 9.
            - "reminderMinute": integer minute 0-59 if specified, otherwise 0.
            - "isCalendarEvent": boolean true ONLY for actual Important Dates, milestones, appointments, flights, meetings, birthdays, anniversaries, or specific one-off deadlines. MUST BE FALSE for daily/recurring habits, medicine/vitamin reminders, or routine chores (e.g. "take Vitamin D", "take medicine every Friday", "drink water", "workout daily") — keep those as regular Notes under "Health", "Habits", or "Routines" instead!
            - "eventDate": string in "YYYY-MM-DD" format resolved relative to today ($todayStr) if isCalendarEvent is true, otherwise null.
            - "eventTime": string in 24-hour "HH:MM" format if a specific clock time is mentioned, otherwise null.
            - "eventType": string — if eventTime is specified use "timed"; if NO time is specified, choose "full_day" for birthdays, anniversaries, holidays, trips, or milestones, OR choose "early_morning" for reminders, tasks, or meetings needing an 8:00 AM alert. Null if isCalendarEvent is false.
            - "eventTitle": crisp, clean title for the Google Calendar event if isCalendarEvent is true, otherwise null.
            - "eventDescription": refined, clear message for the Google Calendar event description if isCalendarEvent is true, otherwise null.
            - "recurrenceRule": RFC 5545 RRULE string if the user asks for a repeating/recurring reminder (e.g. "RRULE:FREQ=WEEKLY;BYDAY=FR" for every Friday, "RRULE:FREQ=DAILY" for every day, "RRULE:FREQ=MONTHLY;BYMONTHDAY=1" for 1st of every month, "RRULE:FREQ=YEARLY" for annual birthdays), otherwise null.
            - "recurrenceLabel": short human-readable repeat label (e.g. "Every Friday", "Daily", "Monthly", "Yearly") if recurrenceRule is present, otherwise null.
            
            Return ONLY raw valid JSON matching this schema. No markdown wrapping.
        """.trimIndent()

        executeWithKeyRotation(settingsRepo, preferredModel) { apiKey, model ->
            callGeminiAudioApi(audioFile, apiKey, model, promptText)
        }
    }

    suspend fun analyzeAudio(
        audioFile: File,
        apiKey: String,
        preferredModel: String = DEFAULT_MODEL
    ): Result<ParsedNoteResult> = withContext(Dispatchers.IO) {
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext Result.failure(IllegalStateException("Audio file is empty or missing."))
        }

        val promptText = """
            You are an elite thinking partner and executive note taker.
            Listen carefully to this voice note and break it down cleanly into structured, highly readable sections.
            
            Return JSON with EXACTLY these fields:
            - "title": A memorable, punchy title (max 5-7 words) that captures the core concept.
            - "category": One vibrant single-word tag (e.g. "Idea", "Project", "Task", "Insight", "Reflection", "Shopping", "Strategy").
            - "summary": A crisp 2-3 sentence executive synthesis of what was said.
            - "keyPoints": Array of 2 to 5 clear bullet points breaking down details, items, or reasoning mentioned.
            - "actionItems": Array of concrete checkable next steps or to-do checklist items (empty [] only if pure rambling with zero action).
            - "transcript": Exact word-for-word transcript of what was spoken.
            - "hasReminder": boolean true if voice command specifies a reminder/alarm, false otherwise.
            - "reminderTask": title of task to be reminded about or null.
            - "reminderHour": integer hour 0-23 if specified, otherwise 9.
            - "reminderMinute": integer minute 0-59 if specified, otherwise 0.
            
            Return ONLY raw valid JSON matching this schema. No markdown wrapping.
        """.trimIndent()

        try {
            val result = callGeminiAudioApi(audioFile, apiKey, preferredModel, promptText)
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun refineExistingNoteWithAudio(
        followUpAudioFile: File,
        existingNote: NoteEntity,
        settingsRepo: SettingsRepository,
        preferredModel: String = DEFAULT_MODEL
    ): Result<ParsedNoteResult> = withContext(Dispatchers.IO) {
        if (!followUpAudioFile.exists() || followUpAudioFile.length() == 0L) {
            return@withContext Result.failure(IllegalStateException("Follow-up audio is empty."))
        }

        val existingImages = existingNote.getImagePaths().map { File(it) }.filter { it.exists() && it.length() > 0L }

        val promptText = if (existingImages.isNotEmpty()) {
            """
                You are an elite thinking partner updating an EXISTING multimodal note that contains both captured image(s) and voice instructions.
                
                CURRENT NOTE STATE:
                - Title: ${existingNote.title}
                - Category: ${existingNote.category}
                - Summary: ${existingNote.summary}
                - Key Points: ${existingNote.keyPointsJson}
                - Action Items: ${existingNote.actionItemsJson}
                - Previous Transcript / OCR: ${existingNote.transcript}
                
                The user has attached photo(s) AND spoken follow-up voice instructions to refine or act upon this note.
                Look at the attached image(s) carefully, listen to the new voice audio clip, and synthesize an updated note:
                1. "title": Refine the title if user commands or if the image/voice clarify the focus.
                2. "category": Keep or update if appropriate.
                3. "summary": Rewrite the summary to seamlessly weave together what is visible in the photo(s) and what was spoken in the voice update.
                4. "keyPoints": Merge the existing key insights with any newly mentioned facts, numbers, or diagram points from the photo and voice.
                5. "actionItems": Keep all pending checklist items and add newly mentioned tasks.
                6. "transcript": The word-for-word transcript of this new audio clip.
                7. "hasReminder": boolean true if voice command asks for a reminder/alarm, false otherwise.
                8. "reminderTask": task title if hasReminder is true, otherwise null.
                9. "reminderHour": integer 0-23 if specified, otherwise 9.
                10. "reminderMinute": integer 0-59 if specified, otherwise 0.
                
                Return ONLY valid JSON matching this schema with keys: title, category, summary, keyPoints, actionItems, transcript, hasReminder, reminderTask, reminderHour, reminderMinute.
            """.trimIndent()
        } else {
            """
                You are an elite thinking partner updating an EXISTING note with new follow-up voice instructions.
                
                CURRENT NOTE STATE:
                - Title: ${existingNote.title}
                - Category: ${existingNote.category}
                - Summary: ${existingNote.summary}
                - Key Points: ${existingNote.keyPointsJson}
                - Action Items: ${existingNote.actionItemsJson}
                - Previous Transcript: ${existingNote.transcript}
                
                The user is speaking additional details, edits, or new checklist tasks to amend this note.
                Listen to the new audio and synthesize an UPDATED note:
                1. "title": Refine the title if the voice instructions rename it or significantly change the focus; otherwise keep it.
                2. "category": Keep or update if appropriate.
                3. "summary": Rewrite the summary to weave in the new points alongside the existing note context.
                4. "keyPoints": Merge the old key points with any newly added ideas or details. Avoid duplicates.
                5. "actionItems": Keep all pending checklist items and add newly mentioned tasks.
                6. "transcript": The word-for-word transcript of this new audio clip.
                7. "hasReminder": boolean true if voice command asks for a reminder/alarm, false otherwise.
                8. "reminderTask": task title if hasReminder is true, otherwise null.
                9. "reminderHour": integer 0-23 if specified, otherwise 9.
                10. "reminderMinute": integer 0-59 if specified, otherwise 0.
                
                Return ONLY valid JSON matching this schema with keys: title, category, summary, keyPoints, actionItems, transcript, hasReminder, reminderTask, reminderHour, reminderMinute.
            """.trimIndent()
        }

        executeWithKeyRotation(settingsRepo, preferredModel) { apiKey, model ->
            if (existingImages.isNotEmpty()) {
                callGeminiAudioAndImageApi(followUpAudioFile, existingImages, apiKey, model, promptText)
            } else {
                callGeminiAudioApi(followUpAudioFile, apiKey, model, promptText)
            }
        }
    }

    // MULTIMODAL VISION: Analyze image to create a new structured note
    suspend fun analyzeImage(
        imageFile: File,
        settingsRepo: SettingsRepository,
        preferredModel: String = DEFAULT_MODEL
    ): Result<ParsedNoteResult> = withContext(Dispatchers.IO) {
        if (!imageFile.exists() || imageFile.length() == 0L) {
            return@withContext Result.failure(IllegalStateException("Image file is empty."))
        }

        val promptText = """
            You are an elite thinking partner and executive note taker analyzing a photo taken by the user.
            The photo might be a whiteboard drawing, handwritten notes, a slide, a book passage, a receipt, a product, or an object.
            
            Extract ALL useful information and break it down cleanly into structured sections:
            - "title": A punchy, descriptive title (max 5-7 words) capturing the subject of the photo.
            - "category": One vibrant single-word tag ("Project", "Meeting", "Idea", "Task", "Finance", "Reading", "Visual").
            - "summary": A crisp 2-3 sentence executive synthesis explaining what the image depicts, key data, or core takeaway.
            - "keyPoints": Array of 2 to 6 clear bullet points detailing items, diagrams, lists, or insights visible in the photo.
            - "actionItems": Array of concrete checklist items, follow-ups, or to-dos derived from the photo (e.g. from a whiteboard, tasks list, or receipt).
            - "transcript": Full OCR transcription of any legible text, quotes, or notes present in the image.
            - "hasReminder": false
            - "reminderTask": null
            - "reminderHour": null
            - "reminderMinute": null
            
            Return ONLY valid JSON matching this schema.
        """.trimIndent()

        executeWithKeyRotation(settingsRepo, preferredModel) { apiKey, model ->
            callGeminiImageApi(imageFile, apiKey, model, promptText)
        }
    }

    // MULTIMODAL VISION: Refine an existing note by attaching and reading a photo
    suspend fun refineExistingNoteWithImage(
        imageFile: File,
        existingNote: NoteEntity,
        settingsRepo: SettingsRepository,
        preferredModel: String = DEFAULT_MODEL
    ): Result<ParsedNoteResult> = withContext(Dispatchers.IO) {
        if (!imageFile.exists() || imageFile.length() == 0L) {
            return@withContext Result.failure(IllegalStateException("Image file is empty."))
        }

        val promptText = """
            You are an elite thinking partner updating an EXISTING note with a photo just captured by the user.
            
            CURRENT NOTE:
            - Title: ${existingNote.title}
            - Category: ${existingNote.category}
            - Summary: ${existingNote.summary}
            - Key Points: ${existingNote.keyPointsJson}
            - Action Items: ${existingNote.actionItemsJson}
            - Previous Transcript / OCR: ${existingNote.transcript}
            
            Analyze the attached image (whiteboard diagram, document, slide, receipt, sketch, or visual proof) in relation to this note.
            1. "title": Refine the title if needed, or keep it.
            2. "category": Keep or update.
            3. "summary": Rewrite the summary to weave the new visual details/data from this photo into the existing note context.
            4. "keyPoints": Merge the existing key insights with any new observations, diagram concepts, or facts read from the photo.
            5. "actionItems": Keep unfinished tasks and add any newly discovered action items or to-dos found in the image.
            6. "transcript": Any OCR text, handwritten notes, or labels read from the image.
            
            Return ONLY valid JSON matching this schema with keys: title, category, summary, keyPoints, actionItems, transcript.
        """.trimIndent()

        executeWithKeyRotation(settingsRepo, preferredModel) { apiKey, model ->
            callGeminiImageApi(imageFile, apiKey, model, promptText)
        }
    }

    // MULTI-KEY POOL & MODEL RESILIENCE FAILOVER ENGINE
    private suspend fun executeWithKeyRotation(
        settingsRepo: SettingsRepository,
        preferredModel: String,
        apiCall: (apiKey: String, model: String) -> ParsedNoteResult
    ): Result<ParsedNoteResult> {
        val pool = settingsRepo.getAllKeys()
        if (pool.isEmpty()) {
            return Result.failure(IllegalStateException("No Gemini API keys found. Please add an API key in Settings (⚙️)."))
        }

        var lastException: Exception? = null

        fun resolveApiModel(modelName: String): String {
            return when (modelName) {
                "gemini-4-hydrogen" -> "gemini-3.8-flash"
                "gemini-4-neon", "gemini-3.5-flash-lite" -> "gemini-3.5-flash-lite"
                "gemini-2.5-flash", "gemini-2.0-flash" -> "gemini-3.5-flash-lite"
                else -> modelName.ifBlank { "gemini-3.5-flash-lite" }
            }
        }

        // Prioritized live Google Gemini API endpoints (sub-second 3.5-flash-lite & 3.8-flash)
        val primaryApiModel = resolveApiModel(preferredModel)
        val validFallbackModels = listOf(
            primaryApiModel,
            "gemini-3.5-flash-lite",
            "gemini-3.8-flash",
            "gemini-flash-latest"
        ).distinct()

        while (true) {
            val entry = settingsRepo.getAvailableApiKeyEntry() ?: break
            val apiKey = entry.key
            val keyLabel = entry.label

            Log.d(TAG, "Using key: $keyLabel (${entry.getMaskedKey()})")

            var keyFailedWithQuota = false

            for (model in validFallbackModels) {
                try {
                    Log.d(TAG, "Calling Gemini model: $model ($keyLabel)")
                    val result = apiCall(apiKey, model)
                    Log.d(TAG, "Success with $model ($keyLabel)")
                    settingsRepo.recordKeySuccess(apiKey)
                    return Result.success(result)
                } catch (e: Exception) {
                    val msg = e.message.orEmpty()
                    lastException = e
                    Log.w(TAG, "Model $model failed on $keyLabel: $msg")

                    // Check for rate limit / quota exhaustion
                    if (msg.contains("429") || msg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) || msg.contains("quota", ignoreCase = true)) {
                        keyFailedWithQuota = true
                        break // Quota exhausted on this key, failover to next key in pool
                    }

                    // For 503 (high demand spike during nighttime), 404, or 500, continue to next model in validFallbackModels
                    Log.i(TAG, "Attempting next fallback model for key $keyLabel...")
                }
            }

            if (keyFailedWithQuota) {
                Log.w(TAG, "Key $keyLabel quota exhausted. Failing over to next key in pool...")
                settingsRepo.markKeyExhausted(apiKey)
                continue
            } else {
                // If all fallback models failed with non-quota error on this key, try the next key
                continue
            }
        }

        val allExhausted = settingsRepo.getAllKeys().isNotEmpty() && settingsRepo.getAllKeys().all { it.isExhausted }
        val errorMsg = if (allExhausted) {
            "All ${settingsRepo.getAllKeys().size} configured API keys have exhausted their free quota for today. Tap ⚙️ Settings to add another free key from another Google account, or wait for midnight reset."
        } else {
            lastException?.message ?: "Failed to process request with Gemini"
        }

        return Result.failure(RuntimeException(errorMsg))
    }

    private fun callGeminiAudioApi(
        audioFile: File,
        apiKey: String,
        model: String,
        promptText: String
    ): ParsedNoteResult {
        val audioBytes = audioFile.readBytes()
        val base64Audio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)

        val jsonBody = """
            {
              "contents": [
                {
                  "parts": [
                    { "text": ${gson.toJson(promptText)} },
                    {
                      "inline_data": {
                        "mime_type": "audio/mp4",
                        "data": "$base64Audio"
                      }
                    }
                  ]
                }
              ],
              "generationConfig": {
                "response_mime_type": "application/json",
                "temperature": 0.2
              }
            }
        """.trimIndent()

        return executeRequest(jsonBody, model, apiKey)
    }

    private fun callGeminiImageApi(
        imageFile: File,
        apiKey: String,
        model: String,
        promptText: String
    ): ParsedNoteResult {
        val compressedBytes = getCompressedImageBytes(imageFile)
        val base64Image = Base64.encodeToString(compressedBytes, Base64.NO_WRAP)

        val jsonBody = """
            {
              "contents": [
                {
                  "parts": [
                    { "text": ${gson.toJson(promptText)} },
                    {
                      "inline_data": {
                        "mime_type": "image/jpeg",
                        "data": "$base64Image"
                      }
                    }
                  ]
                }
              ],
              "generationConfig": {
                "response_mime_type": "application/json",
                "temperature": 0.2
              }
            }
        """.trimIndent()

        return executeRequest(jsonBody, model, apiKey)
    }

    // MULTIMODAL SIMULTANEOUS AUDIO + IMAGE REFINEMENT
    private fun callGeminiAudioAndImageApi(
        audioFile: File,
        imageFiles: List<File>,
        apiKey: String,
        model: String,
        promptText: String
    ): ParsedNoteResult {
        val audioBytes = audioFile.readBytes()
        val base64Audio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)

        val partsArray = com.google.gson.JsonArray().apply {
            add(JsonObject().apply { addProperty("text", promptText) })
            // Attach up to 3 images from this note
            for (imgFile in imageFiles.take(3)) {
                val compressedBytes = getCompressedImageBytes(imgFile)
                val base64Img = Base64.encodeToString(compressedBytes, Base64.NO_WRAP)
                add(JsonObject().apply {
                    add("inline_data", JsonObject().apply {
                        addProperty("mime_type", "image/jpeg")
                        addProperty("data", base64Img)
                    })
                })
            }
            // Attach audio
            add(JsonObject().apply {
                add("inline_data", JsonObject().apply {
                    addProperty("mime_type", "audio/mp4")
                    addProperty("data", base64Audio)
                })
            })
        }

        val requestObj = JsonObject().apply {
            add("contents", com.google.gson.JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", partsArray)
                })
            })
            add("generationConfig", JsonObject().apply {
                addProperty("response_mime_type", "application/json")
                addProperty("temperature", 0.2)
            })
        }

        return executeRequest(gson.toJson(requestObj), model, apiKey)
    }

    private fun getCompressedImageBytes(file: File): ByteArray {
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return file.readBytes()
        val maxDim = 1200
        val scale = if (bitmap.width > maxDim || bitmap.height > maxDim) {
            val maxSide = maxOf(bitmap.width, bitmap.height)
            maxDim.toFloat() / maxSide
        } else 1f

        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
        } else bitmap

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return out.toByteArray()
    }

    private fun executeRequest(jsonBody: String, model: String, apiKey: String): ParsedNoteResult {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val request = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody("application/json".toMediaType()))
            .build()

        val response = client.newCall(request).execute()
        val responseString = response.body?.string().orEmpty()

        if (!response.isSuccessful) {
            val errorMsg = try {
                val errObj = gson.fromJson(responseString, JsonObject::class.java)
                errObj.getAsJsonObject("error")?.get("message")?.asString ?: responseString
            } catch (_: Exception) {
                responseString
            }
            throw RuntimeException("Gemini Error (${response.code}): $errorMsg")
        }

        val root = gson.fromJson(responseString, JsonObject::class.java)
        val candidates = root.getAsJsonArray("candidates")
        if (candidates == null || candidates.size() == 0) {
            throw RuntimeException("Gemini returned empty candidate response")
        }

        val content = candidates[0].asJsonObject.getAsJsonObject("content")
        val parts = content.getAsJsonArray("parts")
        val textPart = parts[0].asJsonObject.get("text").asString

        return try {
            val cleanedJson = textPart.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            gson.fromJson(cleanedJson, ParsedNoteResult::class.java)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse JSON response: $textPart", e)
            ParsedNoteResult(
                title = "Photo Note",
                category = "Visual",
                summary = textPart,
                keyPoints = emptyList(),
                actionItems = emptyList(),
                transcript = textPart
            )
        }
    }

    data class ReclassifiedNoteItem(
        @SerializedName("id") val id: String = "",
        @SerializedName("category") val category: String = "Idea",
        @SerializedName("isImportantDate") val isImportantDate: Boolean = false
    )

    private data class ReclassifyResponse(
        @SerializedName("results") val results: List<ReclassifiedNoteItem> = emptyList()
    )

    suspend fun batchReclassifyNotes(
        notes: List<NoteEntity>,
        settingsRepo: SettingsRepository
    ): List<ReclassifiedNoteItem> = withContext(Dispatchers.IO) {
        if (notes.isEmpty()) return@withContext emptyList()
        val entry = settingsRepo.getAvailableApiKeyEntry() ?: return@withContext emptyList()

        val compactNotes = notes.map {
            mapOf(
                "id" to it.id.toString(),
                "title" to it.title,
                "summary" to it.summary.take(160),
                "currentCategory" to it.category,
                "hasEventDate" to !it.eventDate.isNullOrBlank()
            )
        }

        val prompt = """
            You are organizing a user's notes database.
            Analyze each note below and decide:
            1. "category": The best single-word category tag (e.g. "Health", "Habits", "Routines", "Work", "Finance", "Travel", "Strategy", "Personal", "Ideas", "Shopping").
            2. "isImportantDate": boolean true ONLY if the note is a true calendar milestone, birthday, anniversary, flight, appointment, or specific deadline. Set to FALSE for daily/recurring habits, medicine/vitamin reminders, or routine chores (so they stay in Notes under Health/Habits/Routines instead of Important Dates).

            Notes:
            ${gson.toJson(compactNotes)}

            Return ONLY a raw JSON object with key "results": [ { "id": "...", "category": "...", "isImportantDate": true/false } ].
        """.trimIndent()

        val payload = JsonObject().apply {
            add("contents", com.google.gson.JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", com.google.gson.JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", prompt) })
                    })
                })
            })
            add("generationConfig", JsonObject().apply {
                addProperty("response_mime_type", "application/json")
                addProperty("temperature", 0.1)
            })
        }

        for (model in listOf("gemini-3.5-flash-lite", "gemini-3.8-flash")) {
            try {
                val request = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${entry.key}")
                    .post(gson.toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                val parsedResults = client.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val bodyStr = resp.body?.string() ?: return@use null
                    val root = gson.fromJson(bodyStr, JsonObject::class.java)
                    val text = root.getAsJsonArray("candidates")
                        ?.get(0)?.asJsonObject
                        ?.getAsJsonObject("content")
                        ?.getAsJsonArray("parts")
                        ?.get(0)?.asJsonObject
                        ?.get("text")?.asString ?: return@use null
                    val cleaned = text.trim()
                        .removePrefix("```json")
                        .removePrefix("```")
                        .removeSuffix("```")
                        .trim()
                    gson.fromJson(cleaned, ReclassifyResponse::class.java)?.results
                }
                if (!parsedResults.isNullOrEmpty()) {
                    return@withContext parsedResults
                }
            } catch (e: Exception) {
                Log.w(TAG, "Batch reclassify failed on $model: ${e.message}")
            }
        }
        return@withContext emptyList()
    }

    data class ParsedHealthResponse(
        val entryType: String = "vitals",
        val title: String = "Health Entry",
        val dateStr: String = "",
        val timeStr: String = "",
        val sugarMgDl: Double? = null,
        val sugarContext: String? = null,
        val fastingMgDl: Double? = null,
        val ppMgDl: Double? = null,
        val systolic: Double? = null,
        val diastolic: Double? = null,
        val pulse: Double? = null,
        val weightKg: Double? = null,
        val hba1c: Double? = null,
        val conditionGroup: String = "General",
        val providerName: String = "",
        val summary: String = "",
        val status: String = "normal",
        val biomarkers: List<BiomarkerItem> = emptyList(),
        val medicines: List<MedicineItem> = emptyList()
    )

    data class ParsedHealthBatchResponse(
        val entries: List<ParsedHealthResponse> = emptyList()
    )

    suspend fun analyzeHealthMediaBatch(
        attachments: List<Pair<ByteArray, String>>,
        textInput: String,
        settingsRepo: SettingsRepository
    ): Result<List<HealthEntryEntity>> = withContext(Dispatchers.IO) {
        val pool = settingsRepo.getAllKeys().filter { !it.isExhausted }
            .ifEmpty { settingsRepo.getAllKeys() }
        if (pool.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Gemini API key configured in Settings."))
        }

        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val nowTime = SimpleDateFormat("HH:mm", Locale.US).format(Date())

        val prompt = """
Parse all attached health files/PDFs/photos and note ("$textInput") in one pass.
CRITICAL DATE RULE: Always extract the actual Test / Sample Collected / Report / Visit / Prescription date printed inside each document (convert DD/MM/YYYY or DD-MMM-YYYY to "YYYY-MM-DD"). ONLY use "$todayIso" (and "$nowTime") if NO date appears anywhere in the document or note.
Merge files from the same report/visit date into one entry; separate different dates/reports into items in "entries".
Return ONLY JSON: {"entries":[{
  "entryType":"sugar|bp|lab|prescription|vitals",
  "title":"short title",
  "dateStr":"YYYY-MM-DD",
  "timeStr":"HH:mm",
  "sugarMgDl":null,"sugarContext":null,
  "fastingMgDl":null,"ppMgDl":null,
  "systolic":null,"diastolic":null,"pulse":null,
  "weightKg":null,"hba1c":null,
  "conditionGroup":"Diabetes|Blood Pressure|Lipid Profile|Thyroid|Kidney & Liver|Vitamins & Blood|General",
  "providerName":"",
  "summary":"1-2 sentence takeaway",
  "status":"normal|borderline|high|low",
  "biomarkers":[{"name":"","value":"","numericValue":0.0,"unit":"","refRange":"","refMin":0.0,"refMax":0.0,"status":"normal","group":""}],
  "medicines":[{"name":"","dosage":"","frequency":"","duration":""}]
}]}
        """.trimIndent()

        val partsList = mutableListOf<Map<String, Any>>(mapOf("text" to prompt))
        for ((bytes, mimeType) in attachments) {
            if (bytes.isEmpty()) continue
            val isPdfMagic = bytes.size >= 4 &&
                bytes[0] == '%'.code.toByte() &&
                bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'D'.code.toByte() &&
                bytes[3] == 'F'.code.toByte()
            val effectiveMime = when {
                isPdfMagic -> "application/pdf"
                mimeType.isNotBlank() && mimeType != "application/octet-stream" -> mimeType
                else -> "image/jpeg"
            }
            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
            partsList.add(mapOf("inline_data" to mapOf("mime_type" to effectiveMime, "data" to encoded)))
        }

        val payload = mapOf(
            "contents" to listOf(mapOf("parts" to partsList)),
            "generationConfig" to mapOf(
                "temperature" to 0.1,
                "responseMimeType" to "application/json"
            )
        )

        var lastError: Exception? = null
        for (entry in pool) {
            var shouldTryNextKey = false
            for (model in listOf("gemini-3.5-flash-lite", "gemini-flash-latest", "gemini-3.8-flash")) {
                try {
                    val request = Request.Builder()
                        .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${entry.key}")
                        .post(gson.toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    val parsedList = client.newCall(request).execute().use { resp ->
                        val bodyStr = resp.body?.string()
                        if (!resp.isSuccessful) {
                            Log.w(TAG, "Health batch HTTP ${resp.code} on $model: ${bodyStr?.take(220)}")
                            lastError = IllegalStateException("HTTP ${resp.code}")
                            if (resp.code == 429 || resp.code == 403) shouldTryNextKey = true
                            return@use null
                        }
                        if (bodyStr.isNullOrBlank()) return@use null
                        val root = gson.fromJson(bodyStr, JsonObject::class.java)
                        val text = root.getAsJsonArray("candidates")
                            ?.get(0)?.asJsonObject
                            ?.getAsJsonObject("content")
                            ?.getAsJsonArray("parts")
                            ?.get(0)?.asJsonObject
                            ?.get("text")?.asString ?: return@use null
                        val cleaned = text.trim()
                            .removePrefix("```json")
                            .removePrefix("```")
                            .removeSuffix("```")
                            .trim()
                        val batch = gson.fromJson(cleaned, ParsedHealthBatchResponse::class.java)
                        if (batch?.entries?.isNotEmpty() == true) batch.entries
                        else listOfNotNull(gson.fromJson(cleaned, ParsedHealthResponse::class.java))
                    }
                    if (!parsedList.isNullOrEmpty()) {
                        val nowMs = System.currentTimeMillis()
                        val entities = parsedList.mapIndexed { idx, parsed ->
                            val dStr = parsed.dateStr.ifBlank { todayIso }
                            val tStr = parsed.timeStr.ifBlank { nowTime }.take(5)
                            val recAt = try {
                                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("$dStr $tStr")?.time
                                    ?: SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dStr)?.time
                                    ?: (nowMs + idx)
                            } catch (_: Exception) {
                                try {
                                    SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dStr)?.time ?: (nowMs + idx)
                                } catch (_: Exception) {
                                    nowMs + idx
                                }
                            }
                            HealthEntryEntity(
                                id = (nowMs + idx).toString(),
                                entryType = parsed.entryType.ifBlank { "vitals" },
                                title = parsed.title.ifBlank { "Health Entry" },
                                dateStr = dStr,
                                timeStr = tStr,
                                recordedAt = recAt,
                                sugarMgDl = (parsed.sugarMgDl ?: parsed.fastingMgDl ?: parsed.ppMgDl)?.let { kotlin.math.round(it).toInt() },
                                sugarContext = parsed.sugarContext,
                                fastingMgDl = parsed.fastingMgDl?.let { kotlin.math.round(it).toInt() },
                                ppMgDl = parsed.ppMgDl?.let { kotlin.math.round(it).toInt() },
                                systolic = parsed.systolic?.let { kotlin.math.round(it).toInt() },
                                diastolic = parsed.diastolic?.let { kotlin.math.round(it).toInt() },
                                pulse = parsed.pulse?.let { kotlin.math.round(it).toInt() },
                                weightKg = parsed.weightKg,
                                hba1c = parsed.hba1c,
                                conditionGroup = parsed.conditionGroup.ifBlank { "General" },
                                providerName = parsed.providerName,
                                summary = parsed.summary,
                                status = parsed.status.ifBlank { "normal" },
                                biomarkersJson = gson.toJson(parsed.biomarkers),
                                medicinesJson = gson.toJson(parsed.medicines),
                                updatedAt = nowMs + idx
                            )
                        }
                        return@withContext Result.success(entities)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Health batch failed on $model: ${e.message}")
                    lastError = e
                }
            }
            if (!shouldTryNextKey) break
        }
        Result.failure(lastError ?: IllegalStateException("Failed to analyze health documents."))
    }

    suspend fun analyzeHealthMedia(
        mediaBytes: ByteArray?,
        mimeType: String?,
        textInput: String,
        settingsRepo: SettingsRepository
    ): Result<HealthEntryEntity> = withContext(Dispatchers.IO) {
        val pool = settingsRepo.getAllKeys().filter { !it.isExhausted }
            .ifEmpty { settingsRepo.getAllKeys() }
        if (pool.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Gemini API key configured in Settings."))
        }

        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val nowTime = SimpleDateFormat("HH:mm", Locale.US).format(Date())

        val prompt = """
You are an expert personal health assistant & medical document parser.
Analyze the attached image/PDF (glucometer, BP monitor, lab report, or prescription) and/or the user's text note.
User note: "$textInput"
Default date: "$todayIso", default time: "$nowTime".

Extract structured JSON with these exact keys:
- "entryType": "sugar" | "bp" | "lab" | "prescription" | "vitals"
- "title": short readable title (e.g., "Fasting Blood Sugar", "Morning BP Check", "Diabetes Lab Panel", "Dr. Visit")
- "dateStr": "YYYY-MM-DD" or "$todayIso"
- "timeStr": "HH:mm" or "$nowTime"
- "sugarMgDl": integer primary blood sugar in mg/dL (convert mmol/L * 18), or null
- "sugarContext": "Fasting" | "Post-Meal" | "Random" | null
- "fastingMgDl": integer Fasting Blood Sugar (FBS) in mg/dL if explicitly present, or null
- "ppMgDl": integer Post-Prandial / Post-Meal (PPBS / PP) blood sugar in mg/dL if explicitly present, or null
- "systolic": integer or null
- "diastolic": integer or null
- "pulse": integer or null
- "weightKg": number or null
- "hba1c": number or null
- "conditionGroup": primary group e.g. "Diabetes", "Blood Pressure", "Lipid Profile", "Thyroid", "Kidney & Liver", "Vitamins & Blood", "General"
- "providerName": doctor or lab name, or ""
- "summary": 1-3 sentence plain-English takeaway
- "status": "normal" | "borderline" | "high" | "low"
- "biomarkers": [ { "name": "", "value": "", "numericValue": 0.0, "unit": "", "refRange": "", "refMin": 0.0, "refMax": 0.0, "status": "normal", "group": "Diabetes" } ]
- "medicines": [ { "name": "", "dosage": "", "frequency": "", "duration": "" } ]

Return ONLY raw valid JSON.
        """.trimIndent()

        val partsList = mutableListOf<Map<String, Any>>(mapOf("text" to prompt))
        if (mediaBytes != null && mediaBytes.isNotEmpty()) {
            val isPdfMagic = mediaBytes.size >= 4 &&
                mediaBytes[0] == '%'.code.toByte() &&
                mediaBytes[1] == 'P'.code.toByte() &&
                mediaBytes[2] == 'D'.code.toByte() &&
                mediaBytes[3] == 'F'.code.toByte()
            val effectiveMime = when {
                isPdfMagic -> "application/pdf"
                !mimeType.isNullOrBlank() && mimeType != "application/octet-stream" -> mimeType
                else -> "image/jpeg"
            }
            val encoded = Base64.encodeToString(mediaBytes, Base64.NO_WRAP)
            partsList.add(
                mapOf(
                    "inline_data" to mapOf(
                        "mime_type" to effectiveMime,
                        "data" to encoded
                    )
                )
            )
        }

        val payload = mapOf(
            "contents" to listOf(mapOf("parts" to partsList)),
            "generationConfig" to mapOf(
                "temperature" to 0.1,
                "responseMimeType" to "application/json"
            )
        )

        var lastError: Exception? = null
        for (entry in pool) {
            for (model in listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-flash-latest")) {
                try {
                    val request = Request.Builder()
                        .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${entry.key}")
                        .post(gson.toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    val parsed = client.newCall(request).execute().use { resp ->
                        val bodyStr = resp.body?.string()
                        if (!resp.isSuccessful) {
                            Log.w(TAG, "Health analyze HTTP ${resp.code} on $model: ${bodyStr?.take(220)}")
                            lastError = IllegalStateException("HTTP ${resp.code}")
                            return@use null
                        }
                        if (bodyStr.isNullOrBlank()) return@use null
                        val root = gson.fromJson(bodyStr, JsonObject::class.java)
                        val text = root.getAsJsonArray("candidates")
                            ?.get(0)?.asJsonObject
                            ?.getAsJsonObject("content")
                            ?.getAsJsonArray("parts")
                            ?.get(0)?.asJsonObject
                            ?.get("text")?.asString ?: return@use null
                        val cleaned = text.trim()
                            .removePrefix("```json")
                            .removePrefix("```")
                            .removeSuffix("```")
                            .trim()
                        gson.fromJson(cleaned, ParsedHealthResponse::class.java)
                    }
                    if (parsed != null) {
                        val dStr = parsed.dateStr.ifBlank { todayIso }
                        val tStr = parsed.timeStr.ifBlank { nowTime }
                        val recAt = try {
                            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("$dStr $tStr")?.time
                                ?: System.currentTimeMillis()
                        } catch (_: Exception) {
                            System.currentTimeMillis()
                        }
                        val entity = HealthEntryEntity(
                            id = System.currentTimeMillis().toString(),
                            entryType = parsed.entryType.ifBlank { "vitals" },
                            title = parsed.title.ifBlank { "Health Entry" },
                            dateStr = dStr,
                            timeStr = tStr,
                            recordedAt = recAt,
                            sugarMgDl = (parsed.sugarMgDl ?: parsed.fastingMgDl ?: parsed.ppMgDl)?.let { kotlin.math.round(it).toInt() },
                            sugarContext = parsed.sugarContext,
                            fastingMgDl = parsed.fastingMgDl?.let { kotlin.math.round(it).toInt() },
                            ppMgDl = parsed.ppMgDl?.let { kotlin.math.round(it).toInt() },
                            systolic = parsed.systolic?.let { kotlin.math.round(it).toInt() },
                            diastolic = parsed.diastolic?.let { kotlin.math.round(it).toInt() },
                            pulse = parsed.pulse?.let { kotlin.math.round(it).toInt() },
                            weightKg = parsed.weightKg,
                            hba1c = parsed.hba1c,
                            conditionGroup = parsed.conditionGroup.ifBlank { "General" },
                            providerName = parsed.providerName,
                            summary = parsed.summary,
                            status = parsed.status.ifBlank { "normal" },
                            biomarkersJson = gson.toJson(parsed.biomarkers),
                            medicinesJson = gson.toJson(parsed.medicines),
                            updatedAt = System.currentTimeMillis()
                        )
                        return@withContext Result.success(entity)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Health analyze failed on $model: ${e.message}")
                    lastError = e
                }
            }
        }
        Result.failure(lastError ?: IllegalStateException("Failed to analyze health document."))
    }

    data class HealthReportNarrative(
        val overallSummary: String = "",
        val improvements: List<String> = emptyList(),
        val needsAttention: List<String> = emptyList(),
        val doctorQuestions: List<String> = emptyList()
    )

    suspend fun generateHealthRangeReport(
        startDate: String,
        endDate: String,
        statsText: String,
        settingsRepo: SettingsRepository
    ): Result<HealthReportNarrative> = withContext(Dispatchers.IO) {
        val pool = settingsRepo.getAllKeys().filter { !it.isExhausted }
            .ifEmpty { settingsRepo.getAllKeys() }
        if (pool.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Gemini API key configured in Settings."))
        }

        val prompt = """
You are a clear, supportive personal health analyst.
${settingsRepo.getLanguageInstruction()}
Based ONLY on the verified patient stats from $startDate to $endDate below, produce a concise, doctor-friendly summary. Do NOT invent any numbers not in the data.

Stats:
$statsText

Return ONLY raw JSON:
{
  "overallSummary": "2-3 sentence overview of how health trended in this period",
  "improvements": ["bullet 1", "bullet 2"],
  "needsAttention": ["bullet 1", "bullet 2"],
  "doctorQuestions": ["question 1", "question 2"]
}
        """.trimIndent()

        val payload = mapOf(
            "contents" to listOf(mapOf("parts" to listOf(mapOf("text" to prompt)))),
            "generationConfig" to mapOf("temperature" to 0.2, "responseMimeType" to "application/json")
        )

        var lastError: Exception? = null
        for (entry in pool) {
            var shouldTryNextKey = false
            for (model in listOf("gemini-3.5-flash-lite", "gemini-flash-latest", "gemini-3.8-flash")) {
                try {
                    val request = Request.Builder()
                        .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${entry.key}")
                        .post(gson.toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    val parsed = client.newCall(request).execute().use { resp ->
                        val bodyStr = resp.body?.string()
                        if (!resp.isSuccessful) {
                            lastError = IllegalStateException("HTTP ${resp.code}")
                            if (resp.code == 429 || resp.code == 403) shouldTryNextKey = true
                            return@use null
                        }
                        val root = gson.fromJson(bodyStr ?: return@use null, JsonObject::class.java)
                        val text = root.getAsJsonArray("candidates")
                            ?.get(0)?.asJsonObject
                            ?.getAsJsonObject("content")
                            ?.getAsJsonArray("parts")
                            ?.get(0)?.asJsonObject
                            ?.get("text")?.asString ?: return@use null
                        val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                        gson.fromJson(cleaned, HealthReportNarrative::class.java)
                    }
                    if (parsed != null) return@withContext Result.success(parsed)
                } catch (e: Exception) {
                    lastError = e
                }
            }
            if (!shouldTryNextKey) break
        }
        Result.failure(lastError ?: IllegalStateException("Failed to generate health report."))
    }

    data class HealthAskResult(
        val answer: String = "",
        val speakableText: String = ""
    )

    suspend fun answerHealthQuestion(
        question: String,
        healthContext: String,
        settingsRepo: SettingsRepository
    ): Result<HealthAskResult> = withContext(Dispatchers.IO) {
        val pool = settingsRepo.getAllKeys().filter { !it.isExhausted }
            .ifEmpty { settingsRepo.getAllKeys() }
        if (pool.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Gemini API key configured in Settings."))
        }

        val prompt = """
You are a clear, supportive personal health assistant answering the user's question based ONLY on their logged health history below.
${settingsRepo.getLanguageInstruction()}
Do NOT invent numbers or diagnoses. Keep the answer concise, warm, and easy to understand when spoken aloud (2-4 sentences).

User's Health History (compact):
$healthContext

User's Question:
$question

Return ONLY raw JSON:
{
  "answer": "Clear 2-4 sentence answer in the requested language",
  "speakableText": "Natural conversational version without markdown or emojis suitable for text-to-speech"
}
        """.trimIndent()

        val payload = mapOf(
            "contents" to listOf(mapOf("parts" to listOf(mapOf("text" to prompt)))),
            "generationConfig" to mapOf("temperature" to 0.25, "responseMimeType" to "application/json")
        )

        var lastError: Exception? = null
        for (entry in pool) {
            var shouldTryNextKey = false
            for (model in listOf("gemini-3.5-flash-lite", "gemini-flash-latest", "gemini-3.8-flash")) {
                try {
                    val request = Request.Builder()
                        .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${entry.key}")
                        .post(gson.toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    val parsed = client.newCall(request).execute().use { resp ->
                        val bodyStr = resp.body?.string()
                        if (!resp.isSuccessful) {
                            lastError = IllegalStateException("HTTP ${resp.code}")
                            if (resp.code == 429 || resp.code == 403) shouldTryNextKey = true
                            return@use null
                        }
                        val root = gson.fromJson(bodyStr ?: return@use null, JsonObject::class.java)
                        val text = root.getAsJsonArray("candidates")
                            ?.get(0)?.asJsonObject
                            ?.getAsJsonObject("content")
                            ?.getAsJsonArray("parts")
                            ?.get(0)?.asJsonObject
                            ?.get("text")?.asString ?: return@use null
                        val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                        gson.fromJson(cleaned, HealthAskResult::class.java)
                    }
                    if (parsed != null) return@withContext Result.success(parsed)
                } catch (e: Exception) {
                    lastError = e
                }
            }
            if (!shouldTryNextKey) break
        }
        Result.failure(lastError ?: IllegalStateException("Failed to answer health question."))
    }

    data class ParsedBillResult(
        val merchant: String = "Expense",
        val amount: Double = 0.0,
        val currency: String = "INR",
        val category: String = "Other",
        val dateStr: String = "",
        val isRecurring: Boolean = false,
        val billingCycle: String = "none",
        val nextDueDate: String = "",
        val notes: String = ""
    )

    suspend fun analyzeBillMedia(
        attachments: List<Pair<ByteArray, String>>,
        textInput: String,
        settingsRepo: SettingsRepository
    ): Result<ParsedBillResult> = withContext(Dispatchers.IO) {
        val pool = settingsRepo.getAllKeys().filter { !it.isExhausted }
            .ifEmpty { settingsRepo.getAllKeys() }
        if (pool.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Gemini API key configured in Settings."))
        }

        val todayIso = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val prompt = """
You are an accurate personal finance & receipt parser.
Extract the bill, receipt, or subscription details from the attached image/PDF and/or user text.
Today's date is $todayIso. Use the actual bill/receipt date if shown, otherwise $todayIso.
${if (textInput.isNotBlank()) "User note/text: $textInput" else ""}

Return ONLY raw JSON:
{
  "merchant": "Merchant or service name",
  "amount": 0.0,
  "currency": "INR",
  "category": "Subscriptions | Utilities | Groceries | Dining | Health | Shopping | Travel | Other",
  "dateStr": "YYYY-MM-DD",
  "isRecurring": false,
  "billingCycle": "none | monthly | yearly | weekly",
  "nextDueDate": "YYYY-MM-DD or empty string",
  "notes": "Short 1-line summary"
}
        """.trimIndent()

        val partsList = mutableListOf<Map<String, Any>>(mapOf("text" to prompt))
        for ((bytes, mime) in attachments) {
            val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            partsList.add(mapOf("inline_data" to mapOf("mime_type" to mime, "data" to b64)))
        }

        val payload = mapOf(
            "contents" to listOf(mapOf("parts" to partsList)),
            "generationConfig" to mapOf("temperature" to 0.1, "responseMimeType" to "application/json")
        )

        var lastError: Exception? = null
        for (entry in pool) {
            var shouldTryNextKey = false
            for (model in listOf("gemini-3.5-flash-lite", "gemini-flash-latest", "gemini-3.8-flash")) {
                try {
                    val request = Request.Builder()
                        .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${entry.key}")
                        .post(gson.toJson(payload).toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    val parsed = client.newCall(request).execute().use { resp ->
                        val bodyStr = resp.body?.string()
                        if (!resp.isSuccessful) {
                            lastError = IllegalStateException("HTTP ${resp.code}")
                            if (resp.code == 429 || resp.code == 403) shouldTryNextKey = true
                            return@use null
                        }
                        val root = gson.fromJson(bodyStr ?: return@use null, JsonObject::class.java)
                        val text = root.getAsJsonArray("candidates")
                            ?.get(0)?.asJsonObject
                            ?.getAsJsonObject("content")
                            ?.getAsJsonArray("parts")
                            ?.get(0)?.asJsonObject
                            ?.get("text")?.asString ?: return@use null
                        val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                        val res = gson.fromJson(cleaned, ParsedBillResult::class.java)
                        val validCats = setOf("Subscriptions", "Utilities", "Groceries", "Dining", "Health", "Shopping", "Travel", "Other")
                        res.copy(
                            category = if (res.category in validCats) res.category else "Other",
                            dateStr = res.dateStr.ifBlank { todayIso },
                            billingCycle = if (res.billingCycle in setOf("monthly", "yearly", "weekly")) res.billingCycle else "none"
                        )
                    }
                    if (parsed != null) return@withContext Result.success(parsed)
                } catch (e: Exception) {
                    lastError = e
                }
            }
            if (!shouldTryNextKey) break
        }
        Result.failure(lastError ?: IllegalStateException("Failed to analyze bill/receipt."))
    }
}
