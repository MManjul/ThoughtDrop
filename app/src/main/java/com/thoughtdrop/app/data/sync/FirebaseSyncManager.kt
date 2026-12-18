package com.thoughtdrop.app.data.sync

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.thoughtdrop.app.data.local.BillItemDao
import com.thoughtdrop.app.data.local.HealthEntryDao
import com.thoughtdrop.app.data.local.NoteDao
import com.thoughtdrop.app.data.local.VaultItemDao
import com.thoughtdrop.app.data.model.BiomarkerItem
import com.thoughtdrop.app.data.model.HealthEntryEntity
import com.thoughtdrop.app.data.model.MedicineItem
import com.thoughtdrop.app.data.model.NoteEntity
import com.thoughtdrop.app.data.model.VaultItemEntity
import com.thoughtdrop.app.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

sealed class SyncState {
    object Idle : SyncState()
    object Syncing : SyncState()
    data class Synced(val lastSyncTime: Long = System.currentTimeMillis()) : SyncState()
    data class Error(val message: String) : SyncState()
}

class FirebaseSyncManager private constructor() {

    companion object {
        private const val TAG = "FirebaseSyncManager"

        @Volatile
        private var instance: FirebaseSyncManager? = null

        fun getInstance(): FirebaseSyncManager {
            return instance ?: synchronized(this) {
                instance ?: FirebaseSyncManager().also { instance = it }
            }
        }
    }

    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()

    private val _currentUser = MutableStateFlow<FirebaseUser?>(auth.currentUser)
    val currentUser: StateFlow<FirebaseUser?> = _currentUser.asStateFlow()

    private val _syncState = MutableStateFlow<SyncState>(SyncState.Idle)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private var notesListener: ListenerRegistration? = null
    private var deletedNotesListener: ListenerRegistration? = null
    private var settingsListener: ListenerRegistration? = null
    private var healthListener: ListenerRegistration? = null
    private var billListener: ListenerRegistration? = null
    private var vaultListener: ListenerRegistration? = null
    private var vaultMetaListener: ListenerRegistration? = null
    private var proEntitlementListener: ListenerRegistration? = null
    private val gson = Gson()

    init {
        auth.addAuthStateListener { firebaseAuth ->
            _currentUser.value = firebaseAuth.currentUser
        }
    }

    suspend fun signInWithGoogleCredential(idToken: String): Result<FirebaseUser> {
        return try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            val authResult = auth.signInWithCredential(credential).await()
            val user = authResult.user ?: throw IllegalStateException("Firebase user is null after sign in.")
            _currentUser.value = user
            Result.success(user)
        } catch (e: Exception) {
            Log.e(TAG, "Firebase sign in with credential failed", e)
            Result.failure(e)
        }
    }

    fun signOut() {
        stopSync()
        auth.signOut()
        _currentUser.value = null
        _syncState.value = SyncState.Idle
    }

    fun startSync(
        noteDao: NoteDao,
        settingsRepo: SettingsRepository,
        scope: CoroutineScope,
        healthDao: HealthEntryDao? = null,
        vaultDao: VaultItemDao? = null,
        billDao: BillItemDao? = null
    ) {
        val user = auth.currentUser ?: return
        stopSync()

        _syncState.value = SyncState.Syncing

        // 1. Real-time Firestore notes listener
        val notesRef = firestore.collection("users").document(user.uid).collection("notes")
        notesListener = notesRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.e(TAG, "Error listening to cloud notes", error)
                _syncState.value = SyncState.Error(error.localizedMessage ?: "Sync error")
                return@addSnapshotListener
            }

            if (snapshot != null) {
                scope.launch(Dispatchers.IO) {
                    try {
                        // A. Process real-time REMOVALS immediately
                        for (change in snapshot.documentChanges) {
                            if (change.type == DocumentChange.Type.REMOVED) {
                                val doc = change.document
                                val noteIdStr = doc.id
                                val idAsLong = noteIdStr.toLongOrNull() ?: noteIdStr.removePrefix("note_").toLongOrNull()
                                if (idAsLong != null) {
                                    noteDao.deleteById(idAsLong)
                                }
                                val createdAt = (doc.data?.get("createdAt") as? Number)?.toLong()
                                if (createdAt != null) {
                                    val existing = noteDao.getNoteByCreatedAt(createdAt)
                                    if (existing != null) {
                                        noteDao.deleteById(existing.id)
                                    }
                                }
                                Log.d(TAG, "Deleted local note matching cloud removal: ${doc.id}")
                            }
                        }

                        // B. Process only ADDED / MODIFIED document changes (avoids rewriting unchanged notes)
                        for (change in snapshot.documentChanges) {
                            if (change.type == DocumentChange.Type.REMOVED) continue
                            val doc = change.document
                            val data = doc.data ?: continue
                            val noteIdStr = doc.id
                            val rawCreatedAt = (data["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
                            val cloudId = noteIdStr.toLongOrNull() 
                                ?: noteIdStr.removePrefix("note_").toLongOrNull() 
                                ?: rawCreatedAt

                            val isDeleted = data["isDeleted"] as? Boolean ?: false
                            if (isDeleted) {
                                noteDao.deleteById(cloudId)
                                val existing = noteDao.getNoteByCreatedAt(rawCreatedAt)
                                if (existing != null) {
                                    noteDao.deleteById(existing.id)
                                }
                                continue
                            }

                            val title = data["title"] as? String ?: "Untitled"
                            val category = data["category"] as? String ?: "Idea"
                            val summary = data["summary"] as? String ?: ""
                            val transcript = data["transcript"] as? String ?: ""
                            val isPinned = data["isPinned"] as? Boolean ?: false
                            val eventDate = data["eventDate"] as? String
                            val eventTime = data["eventTime"] as? String
                            val eventType = data["eventType"] as? String
                            val calendarEventId = data["calendarEventId"] as? String
                            val calendarSynced = data["calendarSynced"] as? Boolean ?: false
                            val recurrenceRule = data["recurrenceRule"] as? String
                            val recurrenceLabel = data["recurrenceLabel"] as? String

                            @Suppress("UNCHECKED_CAST")
                            val keyPointsList = data["keyPoints"] as? List<String> ?: emptyList()
                            @Suppress("UNCHECKED_CAST")
                            val actionItemsList = data["actionItems"] as? List<String> ?: emptyList()
                            @Suppress("UNCHECKED_CAST")
                            val completedList = data["completedActions"] as? List<String> ?: emptyList()

                            val keyPointsJson = gson.toJson(keyPointsList)
                            val actionItemsJson = gson.toJson(actionItemsList)
                            val completedActionsJson = gson.toJson(completedList.toSet())

                            val existingNote = noteDao.getNoteById(cloudId) ?: noteDao.getNoteByCreatedAt(rawCreatedAt)
                            if (existingNote == null) {
                                // New note from web / other device
                                val newNote = NoteEntity(
                                    id = cloudId,
                                    title = title,
                                    category = category,
                                    summary = summary,
                                    keyPointsJson = keyPointsJson,
                                    actionItemsJson = actionItemsJson,
                                    completedActionsJson = completedActionsJson,
                                    transcript = transcript,
                                    isPinned = isPinned,
                                    createdAt = rawCreatedAt,
                                    eventDate = eventDate,
                                    eventTime = eventTime,
                                    eventType = eventType,
                                    calendarEventId = calendarEventId,
                                    calendarSynced = calendarSynced,
                                    recurrenceRule = recurrenceRule,
                                    recurrenceLabel = recurrenceLabel
                                )
                                noteDao.insertNote(newNote)
                            } else {
                                // Check if cloud is newer or updated - include transcript and action items
                                val updated = existingNote.copy(
                                    title = title,
                                    category = category,
                                    summary = summary,
                                    keyPointsJson = keyPointsJson,
                                    actionItemsJson = actionItemsJson,
                                    completedActionsJson = completedActionsJson,
                                    transcript = transcript.ifBlank { existingNote.transcript },
                                    isPinned = isPinned,
                                    eventDate = if (data.containsKey("eventDate")) eventDate else existingNote.eventDate,
                                    eventTime = if (data.containsKey("eventTime")) eventTime else existingNote.eventTime,
                                    eventType = if (data.containsKey("eventType")) eventType else existingNote.eventType,
                                    calendarEventId = if (data.containsKey("calendarEventId")) calendarEventId else existingNote.calendarEventId,
                                    calendarSynced = calendarSynced || existingNote.calendarSynced,
                                    recurrenceRule = if (data.containsKey("recurrenceRule")) recurrenceRule else existingNote.recurrenceRule,
                                    recurrenceLabel = if (data.containsKey("recurrenceLabel")) recurrenceLabel else existingNote.recurrenceLabel
                                )
                                if (updated != existingNote) {
                                    noteDao.updateNote(updated)
                                }
                            }
                        }
                        _syncState.value = SyncState.Synced()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error applying cloud notes to local DB", e)
                    }
                }
            }
        }

        // 2. Real-time Deleted Notes Tombstone Listener (ensures deletes sync across offline/background states)
        val deletedNotesRef = firestore.collection("users").document(user.uid).collection("deleted_notes")
        deletedNotesListener = deletedNotesRef.addSnapshotListener { delSnap, delErr ->
            if (delErr != null || delSnap == null) return@addSnapshotListener
            scope.launch(Dispatchers.IO) {
                try {
                    for (delDoc in delSnap.documents) {
                        val delIdStr = delDoc.id
                        val idAsLong = delIdStr.toLongOrNull() ?: delIdStr.removePrefix("note_").toLongOrNull()
                        val deletedAt = (delDoc.data?.get("deletedAt") as? Number)?.toLong() ?: Long.MAX_VALUE

                        if (idAsLong != null) {
                            val existing = noteDao.getNoteById(idAsLong)
                            if (existing != null && existing.createdAt < deletedAt) {
                                noteDao.deleteById(idAsLong)
                            }
                        }
                        val createdAt = (delDoc.data?.get("createdAt") as? Number)?.toLong()
                        if (createdAt != null) {
                            val existing = noteDao.getNoteByCreatedAt(createdAt)
                            if (existing != null && existing.createdAt <= deletedAt) {
                                noteDao.deleteById(existing.id)
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error applying deleted notes tombstones", e)
                }
            }
        }

        // 3. Real-time settings listener (Gemini & Groq API key sync)
        val settingsRef = firestore.collection("users").document(user.uid).collection("settings").document("ai_keys")
        settingsListener = settingsRef.addSnapshotListener { doc, err ->
            if (err != null || doc == null || !doc.exists()) return@addSnapshotListener
            val data = doc.data ?: return@addSnapshotListener
            scope.launch(Dispatchers.IO) {
                val cloudGeminiKey = data["geminiApiKey"] as? String
                val cloudGroqKey = data["groqApiKey"] as? String
                val cloudModel = data["selectedModel"] as? String
                val cloudEngine = data["selectedEngine"] as? String

                if (!cloudGeminiKey.isNullOrBlank()) {
                    settingsRepo.addApiKey(cloudGeminiKey, "Web Sync Key")
                }
                if (!cloudGroqKey.isNullOrBlank()) {
                    settingsRepo.addGroqApiKey(cloudGroqKey, "Web Sync Key")
                }
                if (!cloudModel.isNullOrBlank()) {
                    settingsRepo.setSelectedModel(cloudModel)
                }
                if (!cloudEngine.isNullOrBlank()) {
                    settingsRepo.setSelectedEngine(cloudEngine)
                }
                val cloudLang = data["preferredLanguage"] as? String
                if (!cloudLang.isNullOrBlank()) {
                    settingsRepo.setPreferredLanguage(cloudLang)
                }
                val cloudOutputMode = data["outputLanguageMode"] as? String
                if (!cloudOutputMode.isNullOrBlank()) {
                    settingsRepo.setOutputLanguageMode(cloudOutputMode)
                }
            }
        }

        // 4. Initial reconciliation of local notes: purge deleted notes and push ONLY notes missing from cloud
        scope.launch(Dispatchers.IO) {
            try {
                val deletedDocs = try {
                    deletedNotesRef.get().await()
                } catch (e: Exception) {
                    null
                }

                val deletedMap = mutableMapOf<Long, Long>()
                val deletedCreatedMap = mutableMapOf<Long, Long>()
                if (deletedDocs != null) {
                    for (delDoc in deletedDocs.documents) {
                        val delId = delDoc.id.toLongOrNull() ?: delDoc.id.removePrefix("note_").toLongOrNull()
                        val deletedAt = (delDoc.data?.get("deletedAt") as? Number)?.toLong() ?: Long.MAX_VALUE
                        if (delId != null) deletedMap[delId] = deletedAt
                        val createdAt = (delDoc.data?.get("createdAt") as? Number)?.toLong()
                        if (createdAt != null) deletedCreatedMap[createdAt] = deletedAt
                    }
                }

                // Query existing cloud note IDs to avoid blindly overwriting newer edits made on the Web
                val existingCloudDocIds = try {
                    notesRef.get().await().documents.map { it.id }.toSet()
                } catch (e: Exception) {
                    emptySet()
                }

                val localNotes = noteDao.getAllNotesDirect()
                for (localNote in localNotes) {
                    val tombstoneTime = deletedMap[localNote.id] ?: deletedCreatedMap[localNote.createdAt]
                    if (tombstoneTime != null && localNote.createdAt < tombstoneTime) {
                        // Purge only if the note was created before the tombstone was recorded
                        noteDao.deleteById(localNote.id)
                        continue
                    }
                    // Only push local note if it does NOT already exist in cloud (prevents clobbering Web edits)
                    val noteIdStr = localNote.id.toString()
                    val altNoteIdStr = "note_${localNote.id}"
                    if (!existingCloudDocIds.contains(noteIdStr) && !existingCloudDocIds.contains(altNoteIdStr)) {
                        pushNoteToCloudInternal(user.uid, localNote)
                    }
                }
                // Push local API keys, pools and models to cloud so web gets them
                pushSettingsToCloudInternal(user.uid, settingsRepo)
                _syncState.value = SyncState.Synced()
            } catch (e: Exception) {
                Log.e(TAG, "Error in initial push to cloud", e)
            }
        }

        // 4. Real-time Health Entries listener (if DAO provided)
        if (healthDao != null) {
            val healthRef = firestore.collection("users").document(user.uid).collection("health_entries")
            healthListener = healthRef.addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                scope.launch(Dispatchers.IO) {
                    try {
                        for (change in snapshot.documentChanges) {
                            if (change.type == DocumentChange.Type.REMOVED) {
                                healthDao.deleteHealthEntryById(change.document.id)
                                continue
                            }
                            val doc = change.document
                            val d = doc.data ?: continue
                            val biomarkersJson = when (val b = d["biomarkers"]) {
                                is List<*> -> gson.toJson(b)
                                is String -> b
                                else -> "[]"
                            }
                            val medicinesJson = when (val m = d["medicines"]) {
                                is List<*> -> gson.toJson(m)
                                is String -> m
                                else -> "[]"
                            }
                            val entity = HealthEntryEntity(
                                id = doc.id,
                                entryType = (d["entryType"] as? String) ?: "vitals",
                                title = (d["title"] as? String) ?: "Health Entry",
                                dateStr = (d["dateStr"] as? String) ?: "",
                                timeStr = (d["timeStr"] as? String) ?: "",
                                recordedAt = (d["recordedAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                                sugarMgDl = (d["sugarMgDl"] as? Number)?.toInt(),
                                sugarContext = d["sugarContext"] as? String,
                                fastingMgDl = (d["fastingMgDl"] as? Number)?.toInt(),
                                ppMgDl = (d["ppMgDl"] as? Number)?.toInt(),
                                systolic = (d["systolic"] as? Number)?.toInt(),
                                diastolic = (d["diastolic"] as? Number)?.toInt(),
                                pulse = (d["pulse"] as? Number)?.toInt(),
                                weightKg = (d["weightKg"] as? Number)?.toDouble(),
                                hba1c = (d["hba1c"] as? Number)?.toDouble(),
                                conditionGroup = (d["conditionGroup"] as? String) ?: "General",
                                providerName = (d["providerName"] as? String) ?: "",
                                summary = (d["summary"] as? String) ?: "",
                                status = (d["status"] as? String) ?: "normal",
                                biomarkersJson = biomarkersJson,
                                medicinesJson = medicinesJson,
                                attachmentPreview = d["attachmentPreview"] as? String,
                                attachmentName = d["attachmentName"] as? String,
                                updatedAt = (d["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
                            )
                            healthDao.upsertHealthEntry(entity)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error processing cloud health entries", e)
                    }
                }
            }
        }

        // 5. Real-time Vault Items & Meta Listeners
        if (vaultDao != null) {
            val vaultRef = firestore.collection("users").document(user.uid).collection("vault_items")
            vaultListener = vaultRef.addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                scope.launch(Dispatchers.IO) {
                    try {
                        for (change in snapshot.documentChanges) {
                            if (change.type == DocumentChange.Type.REMOVED) {
                                vaultDao.deleteVaultItemById(change.document.id)
                                continue
                            }
                            val doc = change.document
                            val d = doc.data ?: continue
                            val item = VaultItemEntity(
                                id = doc.id,
                                itemType = (d["itemType"] as? String) ?: "card",
                                label = (d["label"] as? String) ?: "",
                                subtitle = (d["subtitle"] as? String) ?: "",
                                last4 = (d["last4"] as? String) ?: "",
                                accentColor = (d["accentColor"] as? String) ?: "emerald",
                                encryptedData = (d["encryptedData"] as? String) ?: "",
                                createdAt = (d["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                                updatedAt = (d["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
                            )
                            vaultDao.upsertVaultItem(item)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error processing cloud vault items", e)
                    }
                }
            }

            val metaRef = firestore.collection("users").document(user.uid).collection("settings").document("vault_meta")
            vaultMetaListener = metaRef.addSnapshotListener { docSnap, _ ->
                if (docSnap != null && docSnap.exists()) {
                    val salt = docSnap.getString("saltBase64")
                    val verifier = docSnap.getString("pinVerifier")
                    val recoveryBlob = docSnap.getString("recoveryBlob")
                    if (!salt.isNullOrBlank() && !verifier.isNullOrBlank()) {
                        settingsRepo.saveVaultMeta(salt, verifier, recoveryBlob)
                    }
                }
            }

            if (billDao != null) {
                val billsRef = firestore.collection("users").document(user.uid).collection("bill_items")
                billListener = billsRef.addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) return@addSnapshotListener
                    scope.launch(Dispatchers.IO) {
                        try {
                            val list = snapshot.documents.mapNotNull { d ->
                                if (d.getBoolean("isDeleted") == true) return@mapNotNull null
                                com.thoughtdrop.app.data.model.BillItemEntity(
                                    id = d.id,
                                    merchant = d.getString("merchant") ?: "Expense",
                                    amount = d.getDouble("amount") ?: 0.0,
                                    currency = d.getString("currency") ?: "INR",
                                    category = d.getString("category") ?: "Other",
                                    dateStr = d.getString("dateStr") ?: "",
                                    isRecurring = d.getBoolean("isRecurring") ?: false,
                                    billingCycle = d.getString("billingCycle") ?: "none",
                                    nextDueDate = d.getString("nextDueDate") ?: "",
                                    notes = d.getString("notes") ?: "",
                                    createdAt = d.getLong("createdAt") ?: System.currentTimeMillis(),
                                    updatedAt = d.getLong("updatedAt") ?: System.currentTimeMillis()
                                )
                            }
                            if (list.isNotEmpty()) billDao.upsertBills(list)
                        } catch (e: Exception) {
                            Log.e(TAG, "Error syncing bills", e)
                        }
                    }
                }
            }

            val entitlementRef = firestore.collection("users").document(user.uid).collection("settings").document("entitlement")
            proEntitlementListener = entitlementRef.addSnapshotListener { docSnap, _ ->
                if (docSnap != null && docSnap.exists()) {
                    val isPro = docSnap.getBoolean("isPro") == true
                    val via = docSnap.getString("unlockedVia") ?: "cloud"
                    if (isPro && !settingsRepo.isProUnlocked()) {
                        settingsRepo.setProUnlocked(true, via)
                    }
                } else if (settingsRepo.isProUnlocked()) {
                    // Push local Pro unlock to cloud if user just signed in
                    scope.launch(Dispatchers.IO) {
                        pushProEntitlementToCloud(true, settingsRepo.getProUnlockedVia(), null)
                    }
                }
            }
        }
    }

    fun stopSync() {
        notesListener?.remove()
        notesListener = null
        deletedNotesListener?.remove()
        deletedNotesListener = null
        settingsListener?.remove()
        settingsListener = null
        healthListener?.remove()
        healthListener = null
        vaultListener?.remove()
        vaultListener = null
        vaultMetaListener?.remove()
        vaultMetaListener = null
        billListener?.remove()
        billListener = null
        proEntitlementListener?.remove()
        proEntitlementListener = null
    }

    suspend fun pushNoteToCloud(note: NoteEntity) {
        val user = auth.currentUser ?: return
        pushNoteToCloudInternal(user.uid, note)
    }

    private suspend fun pushNoteToCloudInternal(userId: String, note: NoteEntity) {
        try {
            val docRef = firestore.collection("users")
                .document(userId)
                .collection("notes")
                .document(note.id.toString())

            val data = hashMapOf(
                "id" to note.id.toString(),
                "title" to note.title,
                "category" to note.category,
                "summary" to note.summary,
                "keyPoints" to note.getKeyPoints(),
                "actionItems" to note.getActionItems(),
                "completedActions" to note.getCompletedActions().toList(),
                "transcript" to note.transcript,
                "isPinned" to note.isPinned,
                "createdAt" to note.createdAt,
                "updatedAt" to System.currentTimeMillis(),
                "eventDate" to note.eventDate,
                "eventTime" to note.eventTime,
                "eventType" to note.eventType,
                "calendarEventId" to note.calendarEventId,
                "calendarSynced" to note.calendarSynced,
                "recurrenceRule" to note.recurrenceRule,
                "recurrenceLabel" to note.recurrenceLabel
            )

            docRef.set(data, SetOptions.merge()).await()

            // Crucial: remove from deleted_notes if this note ID had an old tombstone
            try {
                firestore.collection("users").document(userId)
                    .collection("deleted_notes")
                    .document(note.id.toString())
                    .delete()
            } catch (_: Exception) {}
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push note ${note.id} to cloud", e)
        }
    }

    suspend fun deleteNoteFromCloud(noteId: Long) {
        val user = auth.currentUser ?: return
        try {
            // Delete standard numeric document ID
            firestore.collection("users")
                .document(user.uid)
                .collection("notes")
                .document(noteId.toString())
                .delete()
                .await()

            // Also delete "note_$noteId" in case created by Web
            firestore.collection("users")
                .document(user.uid)
                .collection("notes")
                .document("note_$noteId")
                .delete()
                .await()

            // Write tombstone to deleted_notes
            val tombstone = hashMapOf(
                "id" to noteId.toString(),
                "deletedAt" to System.currentTimeMillis()
            )
            firestore.collection("users")
                .document(user.uid)
                .collection("deleted_notes")
                .document(noteId.toString())
                .set(tombstone)
                .await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete note $noteId from cloud", e)
        }
    }

    suspend fun pushSettingsToCloud(settingsRepo: SettingsRepository) {
        val user = auth.currentUser ?: return
        pushSettingsToCloudInternal(user.uid, settingsRepo)
    }

    private suspend fun pushSettingsToCloudInternal(userId: String, settingsRepo: SettingsRepository) {
        try {
            val docRef = firestore.collection("users")
                .document(userId)
                .collection("settings")
                .document("ai_keys")

            val geminiPool = settingsRepo.getAllKeys().map { entry ->
                mapOf(
                    "id" to entry.id,
                    "key" to entry.key,
                    "label" to entry.label,
                    "isExhausted" to entry.isExhausted,
                    "callCountToday" to entry.callCountToday
                )
            }

            val groqPool = settingsRepo.getAllGroqKeys().map { entry ->
                mapOf(
                    "id" to entry.id,
                    "key" to entry.key,
                    "label" to entry.label,
                    "isExhausted" to entry.isExhausted,
                    "callCountToday" to entry.callCountToday
                )
            }

            val data = hashMapOf<String, Any>(
                "updatedAt" to System.currentTimeMillis(),
                "geminiApiKey" to settingsRepo.getApiKey(),
                "groqApiKey" to settingsRepo.getGroqApiKey(),
                "geminiPool" to geminiPool,
                "groqPool" to groqPool,
                "selectedModel" to settingsRepo.getSelectedModel(),
                "selectedEngine" to settingsRepo.getSelectedEngine(),
                "preferredLanguage" to settingsRepo.getPreferredLanguage(),
                "outputLanguageMode" to settingsRepo.getOutputLanguageMode()
            )

            docRef.set(data, SetOptions.merge()).await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push settings to cloud", e)
        }
    }

    suspend fun pushHealthEntryToCloud(entry: HealthEntryEntity) {
        val user = auth.currentUser ?: return
        try {
            val biomarkersType = object : TypeToken<List<Map<String, Any>>>() {}.type
            val medsType = object : TypeToken<List<Map<String, Any>>>() {}.type
            val biomarkersList: List<Map<String, Any>> = try {
                gson.fromJson(entry.biomarkersJson, biomarkersType) ?: emptyList()
            } catch (_: Exception) { emptyList() }
            val medsList: List<Map<String, Any>> = try {
                gson.fromJson(entry.medicinesJson, medsType) ?: emptyList()
            } catch (_: Exception) { emptyList() }

            val data = hashMapOf<String, Any?>(
                "id" to entry.id,
                "entryType" to entry.entryType,
                "title" to entry.title,
                "dateStr" to entry.dateStr,
                "timeStr" to entry.timeStr,
                "recordedAt" to entry.recordedAt,
                "sugarMgDl" to entry.sugarMgDl,
                "sugarContext" to entry.sugarContext,
                "fastingMgDl" to entry.fastingMgDl,
                "ppMgDl" to entry.ppMgDl,
                "systolic" to entry.systolic,
                "diastolic" to entry.diastolic,
                "pulse" to entry.pulse,
                "weightKg" to entry.weightKg,
                "hba1c" to entry.hba1c,
                "conditionGroup" to entry.conditionGroup,
                "providerName" to entry.providerName,
                "summary" to entry.summary,
                "status" to entry.status,
                "biomarkers" to biomarkersList,
                "medicines" to medsList,
                "attachmentPreview" to entry.attachmentPreview,
                "attachmentName" to entry.attachmentName,
                "updatedAt" to entry.updatedAt
            )
            firestore.collection("users").document(user.uid)
                .collection("health_entries").document(entry.id)
                .set(data, SetOptions.merge()).await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push health entry to cloud", e)
        }
    }

    suspend fun deleteHealthEntryFromCloud(entryId: String) {
        val user = auth.currentUser ?: return
        try {
            firestore.collection("users").document(user.uid)
                .collection("health_entries").document(entryId)
                .delete().await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete health entry from cloud", e)
        }
    }

    suspend fun pushVaultMetaToCloud(saltBase64: String, pinVerifier: String, recoveryBlob: String? = null) {
        val user = auth.currentUser ?: return
        try {
            val data = hashMapOf<String, Any>(
                "saltBase64" to saltBase64,
                "pinVerifier" to pinVerifier,
                "updatedAt" to System.currentTimeMillis()
            )
            if (!recoveryBlob.isNullOrBlank()) {
                data["recoveryBlob"] = recoveryBlob
            }
            firestore.collection("users").document(user.uid)
                .collection("settings").document("vault_meta")
                .set(data, SetOptions.merge()).await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push vault meta to cloud", e)
        }
    }

    suspend fun pushVaultItemToCloud(item: VaultItemEntity) {
        val user = auth.currentUser ?: return
        try {
            val data = hashMapOf<String, Any>(
                "id" to item.id,
                "itemType" to item.itemType,
                "label" to item.label,
                "subtitle" to item.subtitle,
                "last4" to item.last4,
                "accentColor" to item.accentColor,
                "encryptedData" to item.encryptedData,
                "createdAt" to item.createdAt,
                "updatedAt" to item.updatedAt
            )
            firestore.collection("users").document(user.uid)
                .collection("vault_items").document(item.id)
                .set(data, SetOptions.merge()).await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push vault item to cloud", e)
        }
    }

    suspend fun deleteVaultItemFromCloud(itemId: String) {
        val user = auth.currentUser ?: return
        try {
            firestore.collection("users").document(user.uid)
                .collection("vault_items").document(itemId)
                .delete().await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete vault item from cloud", e)
        }
    }

    suspend fun pushBillItemToCloud(bill: com.thoughtdrop.app.data.model.BillItemEntity) {
        val user = auth.currentUser ?: return
        try {
            val data = hashMapOf<String, Any>(
                "id" to bill.id,
                "merchant" to bill.merchant,
                "amount" to bill.amount,
                "currency" to bill.currency,
                "category" to bill.category,
                "dateStr" to bill.dateStr,
                "isRecurring" to bill.isRecurring,
                "billingCycle" to bill.billingCycle,
                "nextDueDate" to bill.nextDueDate,
                "notes" to bill.notes,
                "createdAt" to bill.createdAt,
                "updatedAt" to bill.updatedAt
            )
            firestore.collection("users").document(user.uid)
                .collection("bill_items").document(bill.id)
                .set(data, SetOptions.merge()).await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push bill item to cloud", e)
        }
    }

    suspend fun deleteBillItemFromCloud(billId: String) {
        val user = auth.currentUser ?: return
        try {
            firestore.collection("users").document(user.uid)
                .collection("bill_items").document(billId)
                .delete().await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete bill item from cloud", e)
        }
    }

    suspend fun pushProEntitlementToCloud(isPro: Boolean, unlockedVia: String, orderId: String?) {
        val user = auth.currentUser ?: return
        try {
            val data = hashMapOf<String, Any>(
                "isPro" to isPro,
                "unlockedVia" to unlockedVia,
                "updatedAt" to System.currentTimeMillis()
            )
            if (!orderId.isNullOrBlank()) {
                data["orderId"] = orderId
            }
            firestore.collection("users").document(user.uid)
                .collection("settings").document("entitlement")
                .set(data, SetOptions.merge()).await()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to push Pro entitlement to cloud", e)
        }
    }
}
