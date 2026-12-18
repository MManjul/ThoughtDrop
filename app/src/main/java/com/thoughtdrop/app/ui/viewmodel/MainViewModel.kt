package com.thoughtdrop.app.ui.viewmodel

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.thoughtdrop.app.R
import com.thoughtdrop.app.data.sync.FirebaseSyncManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.thoughtdrop.app.ThoughtDropApp
import com.thoughtdrop.app.audio.AudioPlayer
import com.thoughtdrop.app.audio.PlaybackState
import com.thoughtdrop.app.audio.RecordingState
import com.thoughtdrop.app.audio.VoiceRecorder
import com.thoughtdrop.app.data.ai.GeminiAudioClient
import com.thoughtdrop.app.data.crypto.VaultCrypto
import com.thoughtdrop.app.data.model.AudioRecord
import com.thoughtdrop.app.data.model.HealthEntryEntity
import com.thoughtdrop.app.data.model.NoteEntity
import com.thoughtdrop.app.data.model.VaultCardSecret
import com.thoughtdrop.app.data.model.VaultItemEntity
import com.thoughtdrop.app.data.model.VaultPasswordSecret
import com.thoughtdrop.app.data.repository.SettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed class UiProcessingState {
    object Idle : UiProcessingState()
    object Recording : UiProcessingState()
    data class Processing(val message: String = "Gemini is structuring your idea…") : UiProcessingState()
    data class Error(val error: String) : UiProcessingState()
}

sealed class FollowUpState {
    object Idle : FollowUpState()
    data class Recording(val noteId: Long) : FollowUpState()
    data class Processing(val noteId: Long, val message: String = "Gemini is updating your note…") : FollowUpState()
    data class Error(val message: String) : FollowUpState()
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ThoughtDropApp
    private val noteDao = app.database.noteDao()
    private val healthDao = app.database.healthEntryDao()
    private val vaultDao = app.database.vaultItemDao()
    private val billDao = app.database.billItemDao()
    val settingsRepo = app.settingsRepository

    val voiceRecorder = VoiceRecorder(application)
    val audioPlayer = AudioPlayer(application)
    private val geminiClient = GeminiAudioClient()
    private val groqClient = com.thoughtdrop.app.data.ai.GroqApiClient()
    val syncManager = FirebaseSyncManager.getInstance()
    val calendarManager = com.thoughtdrop.app.data.calendar.CalendarManager(application)

    private val _calendarConsentRequest = MutableStateFlow<Pair<android.app.PendingIntent, NoteEntity?>?>(null)
    val calendarConsentRequest: StateFlow<Pair<android.app.PendingIntent, NoteEntity?>?> = _calendarConsentRequest.asStateFlow()

    private val _calendarStatusMessage = MutableStateFlow<String?>(null)
    val calendarStatusMessage: StateFlow<String?> = _calendarStatusMessage.asStateFlow()

    val proBillingManager: com.thoughtdrop.app.billing.ProBillingManager =
        com.thoughtdrop.app.billing.ProBillingManager(application) { via, orderId ->
            grantProAccess(via, orderId)
        }

    init {
        viewModelScope.launch {
            syncManager.currentUser.collect { user ->
                if (user != null) {
                    syncManager.startSync(noteDao, settingsRepo, viewModelScope, healthDao, vaultDao, billDao)
                } else {
                    syncManager.stopSync()
                }
            }
        }
        proBillingManager.connectAndQuery()
    }

    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()

    // Device Lock / Privacy Shield State
    val isDeviceLockEnabled: StateFlow<Boolean> = settingsRepo.deviceLockEnabledFlow
    private val _isAppUnlocked = MutableStateFlow(!settingsRepo.isDeviceLockEnabled())
    val isAppUnlocked: StateFlow<Boolean> = _isAppUnlocked.asStateFlow()

    @Volatile
    var suppressNextBackgroundLock: Boolean = false

    fun unlockApp() {
        _isAppUnlocked.value = true
    }

    fun lockApp() {
        if (settingsRepo.isDeviceLockEnabled()) {
            _isAppUnlocked.value = false
        }
    }

    fun setDeviceLockEnabled(enabled: Boolean) {
        settingsRepo.setDeviceLockEnabled(enabled)
        if (!enabled) {
            _isAppUnlocked.value = true
        }
    }

    private val _selectedCategory = MutableStateFlow<String?>(null)
    val selectedCategory = _selectedCategory.asStateFlow()

    val categories: StateFlow<List<String>> = noteDao.getCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val notes: StateFlow<List<NoteEntity>> = combine(
        _searchQuery,
        _selectedCategory
    ) { query, category ->
        Pair(query, category)
    }.flatMapLatest { (query, category) ->
        when {
            query.isNotBlank() -> noteDao.searchNotes(query.trim())
            category != null -> noteDao.getNotesByCategory(category)
            else -> noteDao.getAllNotes()
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _uiProcessingState = MutableStateFlow<UiProcessingState>(UiProcessingState.Idle)
    val uiProcessingState: StateFlow<UiProcessingState> = _uiProcessingState.asStateFlow()

    private val _followUpState = MutableStateFlow<FollowUpState>(FollowUpState.Idle)
    val followUpState: StateFlow<FollowUpState> = _followUpState.asStateFlow()

    val recordingState: StateFlow<RecordingState> = voiceRecorder.recordingState
    val playbackState: StateFlow<PlaybackState> = audioPlayer.playbackState

    init {
        // One-time smart AI reclassification of existing notes & routine reminders
        viewModelScope.launch {
            if (!settingsRepo.hasRunSmartReorgV1()) {
                try {
                    val currentNotes = noteDao.getAllNotes().first {
                        it.isNotEmpty() && settingsRepo.getAllKeys().isNotEmpty()
                    }
                    if (!settingsRepo.hasRunSmartReorgV1()) {
                        val results = geminiClient.batchReclassifyNotes(currentNotes, settingsRepo)
                        if (results.isNotEmpty()) {
                            settingsRepo.markSmartReorgV1Done()
                            for (item in results) {
                                val existing = currentNotes.find { it.id.toString() == item.id } ?: continue
                                val newCat = item.category.ifBlank { existing.category }
                                val shouldClearDate = !existing.eventDate.isNullOrBlank() && !item.isImportantDate
                                if (newCat != existing.category || shouldClearDate) {
                                    val updated = if (shouldClearDate) {
                                        existing.copy(
                                            category = newCat,
                                            eventDate = null,
                                            eventTime = null,
                                            eventType = null,
                                            recurrenceRule = null,
                                            recurrenceLabel = null
                                        )
                                    } else {
                                        existing.copy(category = newCat)
                                    }
                                    noteDao.updateNote(updated)
                                    syncManager.pushNoteToCloud(updated)
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("MainViewModel", "One-time smart reorg failed: ${e.message}", e)
                }
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun selectCategory(category: String?) {
        _selectedCategory.value = category
    }

    fun startRecording(): Boolean {
        val engine = settingsRepo.getSelectedEngine()
        val hasGeminiKeys = settingsRepo.getAllKeys().isNotEmpty()
        val hasGroqKey = settingsRepo.getGroqApiKey().isNotBlank()

        if (engine == SettingsRepository.ENGINE_GROQ && !hasGroqKey) {
            _uiProcessingState.value = UiProcessingState.Error("Please set your Groq API key in Settings (⚙️).")
            return false
        }
        if (engine == SettingsRepository.ENGINE_GEMINI && !hasGeminiKeys) {
            _uiProcessingState.value = UiProcessingState.Error("Please add your Gemini API key in Settings first.")
            return false
        }
        if (engine == SettingsRepository.ENGINE_AUTO && !hasGeminiKeys && !hasGroqKey) {
            _uiProcessingState.value = UiProcessingState.Error("Please configure either a Gemini or Groq key in Settings (⚙️).")
            return false
        }

        val file = voiceRecorder.startRecording()
        if (file != null) {
            _uiProcessingState.value = UiProcessingState.Recording
            return true
        } else {
            _uiProcessingState.value = UiProcessingState.Error("Could not access microphone.")
            return false
        }
    }

    fun stopAndProcess() {
        val (audioFile, duration) = voiceRecorder.stopRecording()
        if (audioFile == null || !audioFile.exists() || audioFile.length() < 1024L) {
            _uiProcessingState.value = UiProcessingState.Error("Audio was too short or empty.")
            return
        }

        val engine = settingsRepo.getSelectedEngine()
        val groqKey = settingsRepo.getGroqApiKey()
        val model = settingsRepo.getSelectedModel()

        viewModelScope.launch {
            val hasGroqKeys = settingsRepo.getAllGroqKeys().isNotEmpty()
            val result = when {
                engine == SettingsRepository.ENGINE_GROQ -> {
                    _uiProcessingState.value = UiProcessingState.Processing("Groq is transcribing & structuring…")
                    groqClient.analyzeAudioWithGroq(audioFile, settingsRepo)
                }
                engine == SettingsRepository.ENGINE_GEMINI -> {
                    _uiProcessingState.value = UiProcessingState.Processing("Gemini is analyzing your voice…")
                    geminiClient.analyzeAudio(audioFile, settingsRepo, model)
                }
                else -> {
                    // ENGINE_AUTO: Try Gemini first, auto-failover to Groq for ANY Gemini failure!
                    _uiProcessingState.value = UiProcessingState.Processing("Analyzing with Gemini…")
                    val geminiResult = geminiClient.analyzeAudio(audioFile, settingsRepo, model)
                    if (geminiResult.isSuccess) {
                        geminiResult
                    } else if (hasGroqKeys) {
                        val errMsg = geminiResult.exceptionOrNull()?.message.orEmpty()
                        android.util.Log.w("MainViewModel", "Gemini failed ($errMsg). Auto-failing over to Groq Cloud...")
                        _uiProcessingState.value = UiProcessingState.Processing("Structuring with Groq Cloud…")
                        groqClient.analyzeAudioWithGroq(audioFile, settingsRepo)
                    } else {
                        geminiResult
                    }
                }
            }

            result.fold(
                onSuccess = { parsed ->
                    val now = System.currentTimeMillis()
                    val initialRecord = AudioRecord(
                        path = audioFile.absolutePath,
                        durationSeconds = duration,
                        timestamp = now,
                        label = "Original Voice Memo"
                    )
                    val isCal = parsed.isCalendarEvent && !parsed.eventDate.isNullOrBlank()
                    val note = NoteEntity(
                        id = now,
                        title = if (isCal && !parsed.eventTitle.isNullOrBlank()) parsed.eventTitle else parsed.title.ifBlank { "Voice Note" },
                        category = parsed.category.ifBlank { "Idea" },
                        summary = if (isCal && !parsed.eventDescription.isNullOrBlank()) parsed.eventDescription else parsed.summary,
                        keyPointsJson = Gson().toJson(parsed.keyPoints),
                        actionItemsJson = Gson().toJson(parsed.actionItems),
                        completedActionsJson = "[]",
                        transcript = parsed.transcript,
                        audioPath = audioFile.absolutePath,
                        audioListJson = Gson().toJson(listOf(initialRecord)),
                        durationSeconds = duration,
                        createdAt = now,
                        eventDate = if (isCal) parsed.eventDate else null,
                        eventTime = if (isCal) parsed.eventTime else null,
                        eventType = if (isCal) (parsed.eventType ?: if (!parsed.eventTime.isNullOrBlank()) "timed" else "early_morning") else null,
                        recurrenceRule = if (isCal && !parsed.recurrenceRule.isNullOrBlank()) parsed.recurrenceRule else null,
                        recurrenceLabel = if (isCal && !parsed.recurrenceRule.isNullOrBlank()) (parsed.recurrenceLabel ?: "Recurring") else null
                    )
                    val newId = noteDao.insertNote(note)
                    val finalId = if (newId > 0) newId else now
                    val savedNote = note.copy(id = finalId)
                    syncManager.pushNoteToCloud(savedNote)

                    // Automatic Google Calendar Background Sync
                    if (isCal) {
                        viewModelScope.launch {
                            val calRes = calendarManager.syncNoteToGoogleCalendar(savedNote)
                            if (calRes.synced) {
                                val syncedNote = savedNote.copy(
                                    calendarSynced = true,
                                    calendarEventId = calRes.calendarEventId
                                )
                                noteDao.updateNote(syncedNote)
                                syncManager.pushNoteToCloud(syncedNote)
                                _calendarStatusMessage.value = "✓ Added to Google Calendar (${savedNote.eventDate})"
                            } else if (calRes.needsResolution && calRes.pendingIntent != null) {
                                _calendarConsentRequest.value = calRes.pendingIntent to savedNote
                            } else {
                                _calendarStatusMessage.value = "Saved to Important Dates — tap Sync to add to Google Calendar"
                            }
                        }
                    }

                    // Voice Command Handler: Schedule cancellable in-app alarm for this note
                    if (parsed.hasReminder) {
                        val reminderTitle = parsed.reminderTask?.ifBlank { note.title } ?: note.title
                        val hour = parsed.reminderHour ?: 9
                        val minute = parsed.reminderMinute ?: 0
                        val scheduled = com.thoughtdrop.app.reminder.ReminderScheduler.scheduleReminder(
                            context = getApplication(),
                            noteId = savedNote.id,
                            title = reminderTitle,
                            hour = hour,
                            minute = minute
                        )
                        if (scheduled) {
                            android.util.Log.i("MainViewModel", "Auto-set cancellable alarm: $hour:$minute for $reminderTitle (id=${savedNote.id})")
                        }
                    }

                    _uiProcessingState.value = UiProcessingState.Idle
                },
                onFailure = { error ->
                    android.util.Log.e("MainViewModel", "Audio processing failed: ${error.message}", error)
                    _uiProcessingState.value = UiProcessingState.Error(error.message ?: "Failed to process audio")
                }
            )
        }
    }

    // Follow-up voice update for existing notes
    fun startFollowUpRecording(note: NoteEntity): Boolean {
        val engine = settingsRepo.getSelectedEngine()
        val hasGeminiKeys = settingsRepo.getAllKeys().isNotEmpty()
        val hasGroqKey = settingsRepo.getGroqApiKey().isNotBlank()

        if (engine == SettingsRepository.ENGINE_GROQ && !hasGroqKey) {
            _followUpState.value = FollowUpState.Error("Please set your Groq API key in Settings (⚙️).")
            return false
        }
        if (engine == SettingsRepository.ENGINE_GEMINI && !hasGeminiKeys) {
            _followUpState.value = FollowUpState.Error("Please add your Gemini API key in Settings.")
            return false
        }

        val file = voiceRecorder.startRecording()
        if (file != null) {
            _followUpState.value = FollowUpState.Recording(note.id)
            return true
        } else {
            _followUpState.value = FollowUpState.Error("Could not access microphone.")
            return false
        }
    }

    fun stopFollowUpAndRefine(note: NoteEntity) {
        val (audioFile, duration) = voiceRecorder.stopRecording()
        if (audioFile == null || !audioFile.exists() || audioFile.length() < 1024L) {
            _followUpState.value = FollowUpState.Error("Audio was too short.")
            return
        }

        val engine = settingsRepo.getSelectedEngine()
        val groqKey = settingsRepo.getGroqApiKey()
        val model = settingsRepo.getSelectedModel()
        _followUpState.value = FollowUpState.Processing(note.id)

        viewModelScope.launch {
            val hasGroqKeys = settingsRepo.getAllGroqKeys().isNotEmpty()
            val result = when {
                engine == SettingsRepository.ENGINE_GROQ -> {
                    groqClient.refineExistingNoteWithGroq(audioFile, note, settingsRepo)
                }
                engine == SettingsRepository.ENGINE_GEMINI -> {
                    geminiClient.refineExistingNoteWithAudio(audioFile, note, settingsRepo, model)
                }
                else -> {
                    // Try Gemini first, auto-failover to Groq on ANY failure
                    val geminiResult = geminiClient.refineExistingNoteWithAudio(audioFile, note, settingsRepo, model)
                    if (geminiResult.isSuccess) {
                        geminiResult
                    } else if (hasGroqKeys) {
                        val errMsg = geminiResult.exceptionOrNull()?.message.orEmpty()
                        android.util.Log.w("MainViewModel", "Gemini follow-up failed ($errMsg). Failing over to Groq...")
                        _followUpState.value = FollowUpState.Processing(note.id, "Updating with Groq Cloud…")
                        groqClient.refineExistingNoteWithGroq(audioFile, note, settingsRepo)
                    } else {
                        geminiResult
                    }
                }
            }
            result.fold(
                onSuccess = { parsed ->
                    val timeFormat = SimpleDateFormat("h:mm a, MMM d", Locale.getDefault())
                    val formattedTime = timeFormat.format(Date())

                    val appendedTranscript = if (note.transcript.isNotBlank()) {
                        "${note.transcript}\n\n✦ [Update $formattedTime]:\n${parsed.transcript}"
                    } else {
                        parsed.transcript
                    }

                    // Keep completed actions if still part of action items
                    val currentCompleted = note.getCompletedActions()
                    val newCompleted = currentCompleted.filter { parsed.actionItems.contains(it) }.toSet()

                    // Append new audio recording to audio history list (DO NOT OVERWRITE OLD AUDIO!)
                    val existingAudioList = note.getAudioRecords().toMutableList()
                    val updateIndex = existingAudioList.size
                    val timeFormatShort = SimpleDateFormat("h:mm a", Locale.getDefault())
                    val formattedTimeShort = timeFormatShort.format(Date())
                    existingAudioList.add(
                        AudioRecord(
                            path = audioFile.absolutePath,
                            durationSeconds = duration,
                            timestamp = System.currentTimeMillis(),
                            label = "Voice Update #$updateIndex • $formattedTimeShort"
                        )
                    )

                    val updatedNote = note.copy(
                        title = parsed.title.ifBlank { note.title },
                        category = parsed.category.ifBlank { note.category },
                        summary = parsed.summary.ifBlank { note.summary },
                        keyPointsJson = Gson().toJson(parsed.keyPoints),
                        actionItemsJson = Gson().toJson(parsed.actionItems),
                        completedActionsJson = Gson().toJson(newCompleted),
                        transcript = appendedTranscript,
                        audioPath = audioFile.absolutePath, // latest audio
                        audioListJson = Gson().toJson(existingAudioList), // All audio preserved in list!
                        durationSeconds = existingAudioList.sumOf { it.durationSeconds },
                        imagePath = note.imagePath,
                        imageListJson = note.imageListJson
                    )
                    noteDao.updateNote(updatedNote)
                    syncManager.pushNoteToCloud(updatedNote)

                    // Auto-set cancellable alarm if voice command was detected in follow-up
                    if (parsed.hasReminder) {
                        val reminderTitle = parsed.reminderTask?.ifBlank { updatedNote.title } ?: updatedNote.title
                        val hour = parsed.reminderHour ?: 9
                        val minute = parsed.reminderMinute ?: 0
                        com.thoughtdrop.app.reminder.ReminderScheduler.scheduleReminder(
                            context = getApplication(),
                            noteId = updatedNote.id,
                            title = reminderTitle,
                            hour = hour,
                            minute = minute
                        )
                    }

                    _followUpState.value = FollowUpState.Idle
                },
                onFailure = { error ->
                    _followUpState.value = FollowUpState.Error(error.message ?: "Failed to update note")
                }
            )
        }
    }

    fun cancelFollowUp() {
        voiceRecorder.cancelRecording()
        _followUpState.value = FollowUpState.Idle
    }

    fun dismissFollowUpError() {
        _followUpState.value = FollowUpState.Idle
    }

    // MULTIMODAL PHOTO SUPPORT: Create a new note from photo
    fun processImageNote(imageFile: File) {
        if (settingsRepo.getAllKeys().isEmpty()) {
            _uiProcessingState.value = UiProcessingState.Error("Please add your Gemini API key in Settings first.")
            return
        }

        val model = settingsRepo.getSelectedModel()
        _uiProcessingState.value = UiProcessingState.Processing("Gemini is reading and structuring your photo…")

        viewModelScope.launch {
            val result = geminiClient.analyzeImage(imageFile, settingsRepo, model)
            result.fold(
                onSuccess = { parsed ->
                    val now = System.currentTimeMillis()
                    val note = NoteEntity(
                        id = now,
                        title = parsed.title.ifBlank { "Photo Note" },
                        category = parsed.category.ifBlank { "Visual" },
                        summary = parsed.summary,
                        keyPointsJson = Gson().toJson(parsed.keyPoints),
                        actionItemsJson = Gson().toJson(parsed.actionItems),
                        completedActionsJson = "[]",
                        transcript = parsed.transcript,
                        audioPath = null,
                        audioListJson = "[]",
                        imagePath = imageFile.absolutePath,
                        imageListJson = Gson().toJson(listOf(imageFile.absolutePath)),
                        durationSeconds = 0,
                        createdAt = now
                    )
                    val newId = noteDao.insertNote(note)
                    val finalId = if (newId > 0) newId else now
                    syncManager.pushNoteToCloud(note.copy(id = finalId))
                    _uiProcessingState.value = UiProcessingState.Idle
                },
                onFailure = { error ->
                    _uiProcessingState.value = UiProcessingState.Error(error.message ?: "Failed to analyze photo")
                }
            )
        }
    }

    // MULTIMODAL PHOTO SUPPORT: Attach photo to existing note without overwriting existing content
    fun attachImageToNote(note: NoteEntity, imageFile: File) {
        if (settingsRepo.getAllKeys().isEmpty()) {
            _followUpState.value = FollowUpState.Error("Please add your Gemini API key in Settings.")
            return
        }

        val model = settingsRepo.getSelectedModel()
        _followUpState.value = FollowUpState.Processing(note.id, "Gemini is analyzing photo…")

        viewModelScope.launch {
            val result = geminiClient.refineExistingNoteWithImage(imageFile, note, settingsRepo, model)
            result.fold(
                onSuccess = { parsed ->
                    val timeFormat = SimpleDateFormat("h:mm a, MMM d", Locale.getDefault())
                    val formattedTime = timeFormat.format(Date())

                    val appendedTranscript = if (parsed.transcript.isNotBlank()) {
                        if (note.transcript.isNotBlank()) {
                            "${note.transcript}\n\n✦ [Photo OCR $formattedTime]:\n${parsed.transcript}"
                        } else {
                            "✦ [Photo OCR $formattedTime]:\n${parsed.transcript}"
                        }
                    } else {
                        note.transcript
                    }

                    // Preserve all existing images and append new one
                    val currentImages = note.getImagePaths().toMutableList()
                    if (!currentImages.contains(imageFile.absolutePath)) {
                        currentImages.add(imageFile.absolutePath)
                    }

                    // Non-destructive merge: preserve existing items and add newly discovered ones
                    val mergedKeyPoints = if (parsed.keyPoints.isNotEmpty()) {
                        (note.getKeyPoints() + parsed.keyPoints).distinct()
                    } else {
                        note.getKeyPoints()
                    }

                    val mergedActionItems = if (parsed.actionItems.isNotEmpty()) {
                        (note.getActionItems() + parsed.actionItems).distinct()
                    } else {
                        note.getActionItems()
                    }

                    val currentCompleted = note.getCompletedActions()
                    val newCompleted = currentCompleted.filter { mergedActionItems.contains(it) }.toSet()

                    val updatedNote = note.copy(
                        title = parsed.title.ifBlank { note.title },
                        category = if (note.category.isNotBlank() && note.category != "Visual") note.category else parsed.category.ifBlank { note.category },
                        summary = if (parsed.summary.isNotBlank()) {
                            if (note.summary.isNotBlank()) "${note.summary}\n\n✦ Photo Note: ${parsed.summary}" else parsed.summary
                        } else note.summary,
                        keyPointsJson = Gson().toJson(mergedKeyPoints),
                        actionItemsJson = Gson().toJson(mergedActionItems),
                        completedActionsJson = Gson().toJson(newCompleted),
                        transcript = appendedTranscript,
                        imagePath = imageFile.absolutePath,
                        imageListJson = Gson().toJson(currentImages),
                        audioPath = note.audioPath,
                        audioListJson = note.audioListJson,
                        durationSeconds = note.durationSeconds
                    )
                    noteDao.updateNote(updatedNote)
                    syncManager.pushNoteToCloud(updatedNote)
                    _followUpState.value = FollowUpState.Idle
                },
                onFailure = { error ->
                    _followUpState.value = FollowUpState.Error(error.message ?: "Failed to analyze photo")
                }
            )
        }
    }

    fun removeImageFromNote(note: NoteEntity, imagePathToRemove: String) {
        viewModelScope.launch {
            val updatedImages = note.getImagePaths().filter { it != imagePathToRemove }
            val newPrimary = updatedImages.firstOrNull()
            try { File(imagePathToRemove).delete() } catch (_: Exception) {}
            val updatedNote = note.copy(
                imagePath = newPrimary,
                imageListJson = Gson().toJson(updatedImages)
            )
            noteDao.updateNote(updatedNote)
        }
    }

    fun toggleActionItem(note: NoteEntity, actionItem: String) {
        viewModelScope.launch {
            val current = note.getCompletedActions().toMutableSet()
            if (current.contains(actionItem)) {
                current.remove(actionItem)
            } else {
                current.add(actionItem)
            }
            val updated = note.copy(completedActionsJson = Gson().toJson(current))
            noteDao.updateNote(updated)
            syncManager.pushNoteToCloud(updated)
        }
    }

    fun cancelRecording() {
        voiceRecorder.cancelRecording()
        _uiProcessingState.value = UiProcessingState.Idle
    }

    fun dismissError() {
        _uiProcessingState.value = UiProcessingState.Idle
    }

    fun togglePin(note: NoteEntity) {
        viewModelScope.launch {
            val updated = note.copy(isPinned = !note.isPinned)
            noteDao.updateNote(updated)
            syncManager.pushNoteToCloud(updated)
        }
    }

    fun deleteNote(note: NoteEntity) {
        viewModelScope.launch {
            audioPlayer.stop()
            com.thoughtdrop.app.reminder.ReminderScheduler.cancelReminder(getApplication(), note.id)
            com.thoughtdrop.app.ui.util.CalendarUtils.dismissDeviceAlarm(getApplication(), note.title)
            note.getAudioRecords().forEach { record ->
                try { File(record.path).delete() } catch (_: Exception) {}
            }
            note.imagePath?.let { try { File(it).delete() } catch (_: Exception) {} }
            noteDao.deleteNote(note)
            syncManager.deleteNoteFromCloud(note.id)
        }
    }

    fun signInWithGoogle(context: Context, onComplete: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            try {
                val credentialManager = CredentialManager.create(context)
                val serverClientId = context.getString(R.string.default_web_client_id)
                val googleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(serverClientId)
                    .setAutoSelectEnabled(false)
                    .build()

                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()

                val result = credentialManager.getCredential(context, request)
                val credential = result.credential
                if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                    val idToken = googleIdTokenCredential.idToken
                    val authResult = syncManager.signInWithGoogleCredential(idToken)
                    if (authResult.isSuccess) {
                        onComplete(true, null)
                    } else {
                        onComplete(false, authResult.exceptionOrNull()?.localizedMessage)
                    }
                } else {
                    onComplete(false, "Unexpected credential type")
                }
            } catch (e: Exception) {
                Log.e("MainViewModel", "Google Sign-in failed", e)
                onComplete(false, e.localizedMessage ?: "Sign-in cancelled or failed")
            }
        }
    }

    fun signOutCloud() {
        syncManager.signOut()
    }

    fun playAudio(note: NoteEntity) {
        val current = playbackState.value
        val defaultAudio = note.getAudioRecords().firstOrNull()?.path ?: note.audioPath
        if (defaultAudio != null) {
            playAudioPath(note.id, defaultAudio)
        }
    }

    fun playAudioPath(noteId: Long, audioPath: String) {
        audioPlayer.play(noteId, audioPath)
    }

    fun seekAudio(positionMs: Int) {
        audioPlayer.seekTo(positionMs)
    }

    fun pauseAudio() {
        audioPlayer.pause()
    }

    fun resumeAudio() {
        audioPlayer.resume()
    }

    fun syncNoteToCalendar(note: NoteEntity) {
        viewModelScope.launch {
            val res = calendarManager.syncNoteToGoogleCalendar(note)
            if (res.synced) {
                val updated = note.copy(calendarSynced = true, calendarEventId = res.calendarEventId)
                noteDao.updateNote(updated)
                syncManager.pushNoteToCloud(updated)
                _calendarStatusMessage.value = "✓ Added to Google Calendar (${note.eventDate})"
            } else if (res.needsResolution && res.pendingIntent != null) {
                _calendarConsentRequest.value = res.pendingIntent to note
            } else {
                // Open Google Calendar Intent fallback so user can always save in 1 tap
                calendarManager.openCalendarFallbackIntent(note)
                _calendarStatusMessage.value = "Opening Google Calendar app..."
            }
        }
    }

    fun onCalendarConsentResult(data: android.content.Intent?, targetNote: NoteEntity?) {
        _calendarConsentRequest.value = null
        val token = calendarManager.extractTokenFromResolutionIntent(data)
        if (token == null) {
            if (targetNote != null) {
                calendarManager.openCalendarFallbackIntent(targetNote)
            }
            return
        }
        viewModelScope.launch {
            if (targetNote != null) {
                val res = calendarManager.syncNoteToGoogleCalendar(targetNote, overrideToken = token)
                if (res.synced) {
                    val updated = targetNote.copy(calendarSynced = true, calendarEventId = res.calendarEventId)
                    noteDao.updateNote(updated)
                    syncManager.pushNoteToCloud(updated)
                    _calendarStatusMessage.value = "✓ Added to Google Calendar (${targetNote.eventDate})"
                } else {
                    calendarManager.openCalendarFallbackIntent(targetNote)
                }
            }
        }
    }

    fun dismissCalendarStatus() {
        _calendarStatusMessage.value = null
    }

    fun dismissCalendarConsent() {
        _calendarConsentRequest.value = null
    }

    // ==========================================
    // HEALTH VITALS & HISTORY (PRO HUB)
    // ==========================================
    val healthEntries: StateFlow<List<HealthEntryEntity>> = healthDao.getAllHealthEntries()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _healthAnalyzing = MutableStateFlow(false)
    val healthAnalyzing: StateFlow<Boolean> = _healthAnalyzing.asStateFlow()

    private val _healthDrafts = MutableStateFlow<List<HealthEntryEntity>>(emptyList())
    val healthDrafts: StateFlow<List<HealthEntryEntity>> = _healthDrafts.asStateFlow()

    private val _healthError = MutableStateFlow<String?>(null)
    val healthError: StateFlow<String?> = _healthError.asStateFlow()

    data class PendingHealthAttachment(
        val bytes: ByteArray,
        val mimeType: String,
        val fileName: String,
        val preview: String?
    )

    private val _pendingHealthAttachments = MutableStateFlow<List<PendingHealthAttachment>>(emptyList())
    val pendingHealthAttachments: StateFlow<List<PendingHealthAttachment>> = _pendingHealthAttachments.asStateFlow()

    fun addPendingHealthAttachments(items: List<PendingHealthAttachment>) {
        _pendingHealthAttachments.value = _pendingHealthAttachments.value + items
        _healthError.value = null
    }

    fun removePendingHealthAttachment(index: Int) {
        _pendingHealthAttachments.value = _pendingHealthAttachments.value.filterIndexed { i, _ -> i != index }
    }

    fun clearPendingHealthAttachments() {
        _pendingHealthAttachments.value = emptyList()
    }

    fun analyzeHealthBatch(textInput: String) {
        val attachments = _pendingHealthAttachments.value
        if (attachments.isEmpty() && textInput.isBlank()) return
        viewModelScope.launch {
            _healthAnalyzing.value = true
            _healthError.value = null
            val mediaPairs = attachments.map { it.bytes to it.mimeType }
            val res = geminiClient.analyzeHealthMediaBatch(mediaPairs, textInput, settingsRepo)
            _healthAnalyzing.value = false
            res.onSuccess { entities ->
                val firstPreview = attachments.firstOrNull { it.preview != null }?.preview
                val firstName = attachments.firstOrNull()?.fileName
                _healthDrafts.value = entities.mapIndexed { idx, e ->
                    e.copy(
                        attachmentPreview = if (idx == 0) firstPreview else null,
                        attachmentName = attachments.getOrNull(idx)?.fileName ?: firstName
                    )
                }
                _pendingHealthAttachments.value = emptyList()
            }.onFailure { err ->
                _healthError.value = err.message ?: "Failed to analyze health documents."
            }
        }
    }

    fun saveAllHealthDrafts(entries: List<HealthEntryEntity>) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            for (entry in entries) {
                healthDao.upsertHealthEntry(entry)
                syncManager.pushHealthEntryToCloud(entry)
            }
            _healthDrafts.value = emptyList()
        }
    }

    fun clearHealthDrafts() {
        _healthDrafts.value = emptyList()
        _healthError.value = null
    }

    fun deleteHealthEntry(id: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            healthDao.deleteHealthEntryById(id)
            syncManager.deleteHealthEntryFromCloud(id)
        }
    }

    data class HealthRangeReportResult(
        val startDate: String,
        val endDate: String,
        val fastingAvg: Int?,
        val ppAvg: Int?,
        val bpAvg: String?,
        val hba1cRange: String?,
        val targetPct: Int?,
        val narrative: GeminiAudioClient.HealthReportNarrative,
        val entries: List<HealthEntryEntity>
    )

    private val _healthReportLoading = MutableStateFlow(false)
    val healthReportLoading: StateFlow<Boolean> = _healthReportLoading.asStateFlow()

    private val _healthReport = MutableStateFlow<HealthRangeReportResult?>(null)
    val healthReport: StateFlow<HealthRangeReportResult?> = _healthReport.asStateFlow()

    fun generateHealthReport(startDate: String, endDate: String) {
        val inRange = healthEntries.value
            .filter { it.dateStr in startDate..endDate }
            .sortedBy { it.recordedAt }
        if (inRange.isEmpty()) {
            _healthError.value = "No health entries found between $startDate and $endDate."
            return
        }
        viewModelScope.launch {
            _healthReportLoading.value = true
            _healthError.value = null

            val fVals = inRange.mapNotNull {
                it.fastingMgDl ?: if ((it.sugarContext ?: "").contains("fast", true)) it.sugarMgDl else null
            }
            val pVals = inRange.mapNotNull {
                it.ppMgDl ?: if ((it.sugarContext ?: "").contains("post", true) || (it.sugarContext ?: "").contains("pp", true)) it.sugarMgDl else null
            }
            val bps = inRange.filter { it.systolic != null && it.diastolic != null }
            val hba1cs = inRange.mapNotNull { it.hba1c }

            val fAvg = if (fVals.isNotEmpty()) fVals.average().toInt() else null
            val pAvg = if (pVals.isNotEmpty()) pVals.average().toInt() else null
            val bpAvg = if (bps.isNotEmpty()) "${bps.mapNotNull { it.systolic }.average().toInt()}/${bps.mapNotNull { it.diastolic }.average().toInt()}" else null
            val hba1cRange = when {
                hba1cs.size >= 2 -> "${hba1cs.first()}% → ${hba1cs.last()}%"
                hba1cs.size == 1 -> "${hba1cs.first()}%"
                else -> null
            }
            val inTarget = fVals.count { it in 70..130 } + pVals.count { it in 70..160 }
            val totalSugar = fVals.size + pVals.size
            val targetPct = if (totalSugar > 0) (inTarget * 100) / totalSugar else null

            val statsText = buildString {
                appendLine("Records ($startDate to $endDate): ${inRange.size}")
                if (fAvg != null) appendLine("Fasting (${fVals.size}): Avg $fAvg, Min ${fVals.min()}, Max ${fVals.max()}")
                if (pAvg != null) appendLine("PP (${pVals.size}): Avg $pAvg, Min ${pVals.min()}, Max ${pVals.max()}")
                if (targetPct != null) appendLine("In Target: $targetPct%")
                if (hba1cRange != null) appendLine("HbA1c: $hba1cRange")
                if (bpAvg != null) appendLine("BP Avg: $bpAvg")
                inRange.takeLast(6).forEach { appendLine("${it.dateStr}: ${it.title} — ${it.summary}") }
            }

            val res = geminiClient.generateHealthRangeReport(startDate, endDate, statsText, settingsRepo)
            _healthReportLoading.value = false
            res.onSuccess { narrative ->
                _healthReport.value = HealthRangeReportResult(
                    startDate, endDate, fAvg, pAvg, bpAvg, hba1cRange, targetPct, narrative, inRange
                )
            }.onFailure { err ->
                _healthError.value = err.message ?: "Failed to generate health report."
            }
        }
    }

    fun clearHealthReport() {
        _healthReport.value = null
    }

    private val _healthAskLoading = MutableStateFlow(false)
    val healthAskLoading: StateFlow<Boolean> = _healthAskLoading.asStateFlow()

    private val _healthAskResult = MutableStateFlow<GeminiAudioClient.HealthAskResult?>(null)
    val healthAskResult: StateFlow<GeminiAudioClient.HealthAskResult?> = _healthAskResult.asStateFlow()

    fun getPreferredLanguageCode(): String = settingsRepo.getPreferredLanguage()

    fun askHealthQuestion(question: String) {
        val q = question.trim()
        if (q.isEmpty()) return
        viewModelScope.launch {
            _healthAskLoading.value = true
            _healthError.value = null
            val entries = healthEntries.value.sortedByDescending { it.recordedAt }.take(25)
            val compactContext = if (entries.isEmpty()) {
                "No health records logged yet."
            } else {
                entries.joinToString("\n") { e ->
                    buildString {
                        append("${e.dateStr} [${e.entryType}] ${e.title}")
                        if (e.fastingMgDl != null) append(" | Fasting:${e.fastingMgDl}")
                        if (e.ppMgDl != null) append(" | PP:${e.ppMgDl}")
                        if (e.sugarMgDl != null && e.fastingMgDl == null && e.ppMgDl == null) append(" | Sugar:${e.sugarMgDl}")
                        if (e.hba1c != null) append(" | HbA1c:${e.hba1c}%")
                        if (e.systolic != null && e.diastolic != null) append(" | BP:${e.systolic}/${e.diastolic}")
                        if (e.pulse != null) append(" | Pulse:${e.pulse}")
                        val labs = e.getBiomarkers().take(5)
                        if (labs.isNotEmpty()) append(" | Labs:" + labs.joinToString(",") { "${it.name}=${it.value}${it.unit}" })
                        val meds = e.getMedicines().take(5)
                        if (meds.isNotEmpty()) append(" | Meds:" + meds.joinToString(",") { "${it.name} ${it.dosage}" })
                        if (e.summary.isNotBlank()) append(" | ${e.summary.take(80)}")
                    }
                }
            }
            val res = geminiClient.answerHealthQuestion(q, compactContext, settingsRepo)
            _healthAskLoading.value = false
            res.onSuccess { result ->
                _healthAskResult.value = result
            }.onFailure { err ->
                _healthError.value = err.message ?: "Failed to answer question."
            }
        }
    }

    fun clearHealthAskResult() {
        _healthAskResult.value = null
    }

    // ==========================================
    // ENCRYPTED VAULT (CARDS & PASSWORDS)
    // ==========================================
    val vaultItems: StateFlow<List<VaultItemEntity>> = vaultDao.getAllVaultItems()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var activeVaultKey: javax.crypto.SecretKey? = null
    private var vaultAutoLockJob: kotlinx.coroutines.Job? = null

    private val _isVaultUnlocked = MutableStateFlow(false)
    val isVaultUnlocked: StateFlow<Boolean> = _isVaultUnlocked.asStateFlow()

    private val _vaultSecondsLeft = MutableStateFlow(0)
    val vaultSecondsLeft: StateFlow<Int> = _vaultSecondsLeft.asStateFlow()

    private val _vaultPinError = MutableStateFlow<String?>(null)
    val vaultPinError: StateFlow<String?> = _vaultPinError.asStateFlow()

    private val _decryptedCards = MutableStateFlow<Map<String, VaultCardSecret>>(emptyMap())
    val decryptedCards: StateFlow<Map<String, VaultCardSecret>> = _decryptedCards.asStateFlow()

    private val _decryptedPasswords = MutableStateFlow<Map<String, VaultPasswordSecret>>(emptyMap())
    val decryptedPasswords: StateFlow<Map<String, VaultPasswordSecret>> = _decryptedPasswords.asStateFlow()

    private val _revealedVaultItemId = MutableStateFlow<String?>(null)
    val revealedVaultItemId: StateFlow<String?> = _revealedVaultItemId.asStateFlow()
    private var vaultRevealAutoHideJob: kotlinx.coroutines.Job? = null

    private val _showVaultPinDialog = MutableStateFlow(false)
    val showVaultPinDialog: StateFlow<Boolean> = _showVaultPinDialog.asStateFlow()
    private var pendingVaultUnlockAction: (() -> Unit)? = null

    private val _generatedRecoveryCode = MutableStateFlow<String?>(null)
    val generatedRecoveryCode: StateFlow<String?> = _generatedRecoveryCode.asStateFlow()

    fun dismissGeneratedRecoveryCode() {
        _generatedRecoveryCode.value = null
    }

    fun buildFullBackupJson(): String {
        val gson = com.google.gson.GsonBuilder().setPrettyPrinting().create()
        val payload = mapOf(
            "app" to "ThoughtDrop",
            "version" to 1,
            "exportedAt" to java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }.format(java.util.Date()),
            "notes" to notes.value,
            "healthEntries" to healthEntries.value,
            "vaultMeta" to mapOf(
                "saltBase64" to settingsRepo.getVaultSalt(),
                "pinVerifier" to settingsRepo.getVaultPinVerifier(),
                "recoveryBlob" to settingsRepo.getVaultRecoveryBlob()
            ),
            "vaultItems" to vaultItems.value,
            "bills" to billItems.value
        )
        return gson.toJson(payload)
    }

    fun hasVaultRecoveryCode(): Boolean {
        return !settingsRepo.getVaultRecoveryBlob().isNullOrBlank()
    }

    fun requestVaultUnlock(onUnlocked: () -> Unit = {}) {
        if (_isVaultUnlocked.value) {
            onUnlocked()
        } else {
            _vaultPinError.value = null
            pendingVaultUnlockAction = onUnlocked
            _showVaultPinDialog.value = true
        }
    }

    fun dismissVaultPinDialog() {
        _showVaultPinDialog.value = false
        pendingVaultUnlockAction = null
        _vaultPinError.value = null
    }

    fun runPendingVaultAction() {
        _showVaultPinDialog.value = false
        val action = pendingVaultUnlockAction
        pendingVaultUnlockAction = null
        action?.invoke()
    }

    fun toggleRevealVaultItem(id: String) {
        vaultRevealAutoHideJob?.cancel()
        if (_revealedVaultItemId.value == id) {
            _revealedVaultItemId.value = null
        } else {
            _revealedVaultItemId.value = id
            vaultRevealAutoHideJob = viewModelScope.launch {
                kotlinx.coroutines.delay(25000)
                _revealedVaultItemId.value = null
            }
        }
    }

    fun isVaultPinConfigured(): Boolean {
        return !settingsRepo.getVaultSalt().isNullOrBlank() && !settingsRepo.getVaultPinVerifier().isNullOrBlank()
    }

    fun clearVaultPinError() {
        _vaultPinError.value = null
    }

    fun setupVaultPin(pin: String, confirmPin: String, onUnlocked: () -> Unit = {}) {
        if (!pin.matches(Regex("^\\d{4,6}$"))) {
            _vaultPinError.value = "Enter a 4 to 6 digit numeric PIN."
            return
        }
        if (pin != confirmPin) {
            _vaultPinError.value = "PINs do not match."
            return
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val salt = VaultCrypto.generateSaltBase64()
            val key = VaultCrypto.deriveVaultKey(pin, salt)
            val verifier = VaultCrypto.createPinVerifier(key)
            val recoveryCode = VaultCrypto.generateRecoveryCode()
            val recoveryBlob = VaultCrypto.createRecoveryBlob(pin, recoveryCode, salt)
            settingsRepo.saveVaultMeta(salt, verifier, recoveryBlob)
            syncManager.pushVaultMetaToCloud(salt, verifier, recoveryBlob)
            activateVaultSession(key)
            _generatedRecoveryCode.value = recoveryCode
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onUnlocked()
            }
        }
    }

    fun recoverVaultWithCode(recoveryCode: String, newPin: String, onUnlocked: () -> Unit = {}) {
        val code = recoveryCode.trim().uppercase()
        if (code.isBlank()) {
            _vaultPinError.value = "Enter your recovery code."
            return
        }
        if (!newPin.matches(Regex("^\\d{4,6}$"))) {
            _vaultPinError.value = "New PIN must be 4 to 6 digits."
            return
        }
        val salt = settingsRepo.getVaultSalt()
        val blob = settingsRepo.getVaultRecoveryBlob()
        if (salt.isNullOrBlank() || blob.isNullOrBlank()) {
            _vaultPinError.value = "No recovery code configured for this vault."
            return
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val oldPin = VaultCrypto.recoverPinFromBlob(code, salt, blob)
                val oldKey = VaultCrypto.deriveVaultKey(oldPin, salt)
                val newSalt = VaultCrypto.generateSaltBase64()
                val newKey = VaultCrypto.deriveVaultKey(newPin, newSalt)
                val newVerifier = VaultCrypto.createPinVerifier(newKey)
                val newRecoveryCode = VaultCrypto.generateRecoveryCode()
                val newRecoveryBlob = VaultCrypto.createRecoveryBlob(newPin, newRecoveryCode, newSalt)

                val items = vaultItems.value
                for (item in items) {
                    if (item.encryptedData.isBlank()) continue
                    try {
                        val plain = VaultCrypto.decryptVaultText(item.encryptedData, oldKey)
                        val reEncrypted = VaultCrypto.encryptVaultText(plain, newKey)
                        val updated = item.copy(encryptedData = reEncrypted, updatedAt = System.currentTimeMillis())
                        vaultDao.upsertVaultItem(updated)
                        syncManager.pushVaultItemToCloud(updated)
                    } catch (_: Exception) {}
                }

                settingsRepo.saveVaultMeta(newSalt, newVerifier, newRecoveryBlob)
                syncManager.pushVaultMetaToCloud(newSalt, newVerifier, newRecoveryBlob)
                activateVaultSession(newKey)
                _generatedRecoveryCode.value = newRecoveryCode
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onUnlocked()
                }
            } catch (_: Exception) {
                _vaultPinError.value = "Invalid recovery code."
            }
        }
    }

    fun unlockVaultWithPin(pin: String, onUnlocked: () -> Unit = {}) {
        val salt = settingsRepo.getVaultSalt()
        val verifier = settingsRepo.getVaultPinVerifier()
        if (salt.isNullOrBlank() || verifier.isNullOrBlank()) {
            _vaultPinError.value = "Vault PIN not set yet."
            return
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val key = VaultCrypto.verifyPinWithVerifier(pin, salt, verifier)
                activateVaultSession(key)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onUnlocked()
                }
            } catch (_: Exception) {
                _vaultPinError.value = "Incorrect Vault PIN."
            }
        }
    }

    private fun activateVaultSession(key: javax.crypto.SecretKey) {
        activeVaultKey = key
        _vaultPinError.value = null
        val cardMap = mutableMapOf<String, VaultCardSecret>()
        val passMap = mutableMapOf<String, VaultPasswordSecret>()
        for (item in vaultItems.value) {
            if (item.encryptedData.isBlank()) continue
            try {
                val json = VaultCrypto.decryptVaultText(item.encryptedData, key)
                if (item.itemType == "card") {
                    cardMap[item.id] = Gson().fromJson(json, VaultCardSecret::class.java)
                } else {
                    passMap[item.id] = Gson().fromJson(json, VaultPasswordSecret::class.java)
                }
            } catch (_: Exception) {}
        }
        _decryptedCards.value = cardMap
        _decryptedPasswords.value = passMap
        _isVaultUnlocked.value = true

        vaultAutoLockJob?.cancel()
        vaultAutoLockJob = viewModelScope.launch {
            for (s in 60 downTo 1) {
                _vaultSecondsLeft.value = s
                kotlinx.coroutines.delay(1000)
            }
            lockVaultNow()
        }
    }

    fun lockVaultNow() {
        vaultAutoLockJob?.cancel()
        vaultAutoLockJob = null
        vaultRevealAutoHideJob?.cancel()
        vaultRevealAutoHideJob = null
        activeVaultKey = null
        _isVaultUnlocked.value = false
        _revealedVaultItemId.value = null
        _vaultSecondsLeft.value = 0
        _decryptedCards.value = emptyMap()
        _decryptedPasswords.value = emptyMap()
    }

    fun saveEncryptedCard(
        label: String,
        network: String,
        accentColor: String,
        secret: VaultCardSecret
    ) {
        val key = activeVaultKey ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val cleanDigits = secret.cardNumber.replace(Regex("\\s+"), "")
            val enc = VaultCrypto.encryptVaultText(Gson().toJson(secret.copy(cardNumber = cleanDigits)), key)
            val now = System.currentTimeMillis()
            val item = VaultItemEntity(
                id = now.toString(),
                itemType = "card",
                label = label.trim(),
                subtitle = network,
                last4 = cleanDigits.takeLast(4),
                accentColor = accentColor,
                encryptedData = enc,
                createdAt = now,
                updatedAt = now
            )
            vaultDao.upsertVaultItem(item)
            _decryptedCards.value = _decryptedCards.value + (item.id to secret.copy(cardNumber = cleanDigits))
            syncManager.pushVaultItemToCloud(item)
        }
    }

    fun saveEncryptedPassword(
        label: String,
        secret: VaultPasswordSecret
    ) {
        val key = activeVaultKey ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val enc = VaultCrypto.encryptVaultText(Gson().toJson(secret), key)
            val now = System.currentTimeMillis()
            val item = VaultItemEntity(
                id = now.toString(),
                itemType = "password",
                label = label.trim(),
                subtitle = secret.username.trim(),
                last4 = "",
                accentColor = "obsidian",
                encryptedData = enc,
                createdAt = now,
                updatedAt = now
            )
            vaultDao.upsertVaultItem(item)
            _decryptedPasswords.value = _decryptedPasswords.value + (item.id to secret)
            syncManager.pushVaultItemToCloud(item)
        }
    }

    fun deleteVaultItem(id: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            vaultDao.deleteVaultItemById(id)
            _decryptedCards.value = _decryptedCards.value - id
            _decryptedPasswords.value = _decryptedPasswords.value - id
            syncManager.deleteVaultItemFromCloud(id)
        }
    }

    // ==========================================
    // BILLS, SUBSCRIPTIONS & RECEIPTS
    // ==========================================
    val billItems: StateFlow<List<com.thoughtdrop.app.data.model.BillItemEntity>> = billDao.getAllBills()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _billAnalyzing = MutableStateFlow(false)
    val billAnalyzing: StateFlow<Boolean> = _billAnalyzing.asStateFlow()

    private val _billError = MutableStateFlow<String?>(null)
    val billError: StateFlow<String?> = _billError.asStateFlow()

    fun analyzeAndSaveBill(attachments: List<Pair<ByteArray, String>>, textInput: String) {
        if (attachments.isEmpty() && textInput.isBlank()) return
        viewModelScope.launch {
            _billAnalyzing.value = true
            _billError.value = null
            val res = geminiClient.analyzeBillMedia(attachments, textInput, settingsRepo)
            _billAnalyzing.value = false
            res.onSuccess { parsed ->
                val bill = com.thoughtdrop.app.data.model.BillItemEntity(
                    merchant = parsed.merchant,
                    amount = parsed.amount,
                    currency = parsed.currency,
                    category = parsed.category,
                    dateStr = parsed.dateStr,
                    isRecurring = parsed.isRecurring,
                    billingCycle = parsed.billingCycle,
                    nextDueDate = parsed.nextDueDate,
                    notes = parsed.notes
                )
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    billDao.upsertBill(bill)
                    syncManager.pushBillItemToCloud(bill)
                }
            }.onFailure { err ->
                _billError.value = err.message ?: "Failed to analyze bill."
            }
        }
    }

    fun deleteBillItem(id: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            billDao.deleteBill(id)
            syncManager.deleteBillItemFromCloud(id)
        }
    }

    // ==========================================
    // THOUGHTDROP PRO (1-TIME UNLOCK & BILLING)
    // ==========================================
    val isProUnlocked: StateFlow<Boolean> = settingsRepo.proUnlockedFlow

    private val _showProUpgradeDialog = MutableStateFlow(false)
    val showProUpgradeDialog: StateFlow<Boolean> = _showProUpgradeDialog.asStateFlow()

    private val _proRedeemError = MutableStateFlow<String?>(null)
    val proRedeemError: StateFlow<String?> = _proRedeemError.asStateFlow()

    private var pendingProAction: (() -> Unit)? = null

    private fun grantProAccess(via: String, orderId: String? = null) {
        settingsRepo.setProUnlocked(true, via)
        _proRedeemError.value = null
        _showProUpgradeDialog.value = false
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            syncManager.pushProEntitlementToCloud(true, via, orderId)
        }
        val action = pendingProAction
        pendingProAction = null
        action?.invoke()
    }

    fun openProUpgrade(onUnlocked: (() -> Unit)? = null) {
        _proRedeemError.value = null
        proBillingManager.clearStatus()
        pendingProAction = onUnlocked
        _showProUpgradeDialog.value = true
    }

    fun dismissProUpgrade() {
        _showProUpgradeDialog.value = false
        _proRedeemError.value = null
        pendingProAction = null
    }

    fun requirePro(action: () -> Unit) {
        if (isProUnlocked.value) {
            action()
        } else {
            openProUpgrade(action)
        }
    }

    fun launchProPurchase(activity: android.app.Activity) {
        proBillingManager.launchPurchase(activity)
    }

    fun restoreProPurchase() {
        proBillingManager.restorePurchases(silent = false)
    }

    fun redeemProPromoCode(code: String) {
        if (com.thoughtdrop.app.billing.ProBillingManager.verifyPromoCode(code)) {
            grantProAccess("promo_code", null)
        } else {
            _proRedeemError.value = "Invalid license or promo code."
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioPlayer.stop()
        voiceRecorder.cancelRecording()
    }
}
