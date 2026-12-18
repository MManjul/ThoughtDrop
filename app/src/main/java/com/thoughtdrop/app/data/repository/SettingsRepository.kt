package com.thoughtdrop.app.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.thoughtdrop.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class ApiKeyEntry(
    val id: String = UUID.randomUUID().toString(),
    val key: String,
    val label: String,
    val callCountToday: Int = 0,
    val isExhausted: Boolean = false,
    val exhaustedTimestamp: Long = 0L,
    val lastUsedDate: String = getTodayDateString()
) {
    fun getMaskedKey(): String {
        val trimmed = key.trim()
        if (trimmed.length <= 8) return "••••••••"
        return "${trimmed.take(6)}...${trimmed.takeLast(4)}"
    }
}

fun getTodayDateString(): String {
    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    return sdf.format(Date())
}

class SettingsRepository(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("thoughtdrop_settings", Context.MODE_PRIVATE)

    private val gson = Gson()

    // Gemini Pool
    private val _apiKeyPoolFlow: MutableStateFlow<List<ApiKeyEntry>>
    val apiKeyPoolFlow: StateFlow<List<ApiKeyEntry>>

    private val _apiKeyFlow: MutableStateFlow<String>
    val apiKeyFlow: StateFlow<String>

    // Groq Pool
    private val _groqPoolFlow: MutableStateFlow<List<ApiKeyEntry>>
    val groqPoolFlow: StateFlow<List<ApiKeyEntry>>

    private val _groqApiKeyFlow: MutableStateFlow<String>
    val groqApiKeyFlow: StateFlow<String>

    private val _aiEngineFlow: MutableStateFlow<String>
    val aiEngineFlow: StateFlow<String>

    private val _deviceLockEnabledFlow: MutableStateFlow<Boolean>
    val deviceLockEnabledFlow: StateFlow<Boolean>

    init {
        // Load Gemini Pool
        val loadedGeminiPool = loadStoredPool(KEY_API_POOL_JSON, KEY_API_KEY, BuildConfig.DEFAULT_GEMINI_KEY, "Gemini Account")
        _apiKeyPoolFlow = MutableStateFlow(loadedGeminiPool)
        apiKeyPoolFlow = _apiKeyPoolFlow.asStateFlow()

        val primaryGeminiKey = getActiveKeyFromPool(loadedGeminiPool)
        _apiKeyFlow = MutableStateFlow(primaryGeminiKey)
        apiKeyFlow = _apiKeyFlow.asStateFlow()

        // Load Groq Pool
        val loadedGroqPool = loadStoredPool(KEY_GROQ_POOL_JSON, KEY_GROQ_API_KEY, "", "Groq Account")
        _groqPoolFlow = MutableStateFlow(loadedGroqPool)
        groqPoolFlow = _groqPoolFlow.asStateFlow()

        val primaryGroqKey = getActiveKeyFromPool(loadedGroqPool)
        _groqApiKeyFlow = MutableStateFlow(primaryGroqKey)
        groqApiKeyFlow = _groqApiKeyFlow.asStateFlow()

        val storedEngine = prefs.getString(KEY_AI_ENGINE, ENGINE_AUTO) ?: ENGINE_AUTO
        _aiEngineFlow = MutableStateFlow(storedEngine)
        aiEngineFlow = _aiEngineFlow.asStateFlow()

        val isLockEnabled = prefs.getBoolean(KEY_DEVICE_LOCK_ENABLED, false)
        _deviceLockEnabledFlow = MutableStateFlow(isLockEnabled)
        deviceLockEnabledFlow = _deviceLockEnabledFlow.asStateFlow()
    }

    private fun loadStoredPool(
        poolKey: String,
        legacySingleKey: String,
        defaultKey: String,
        defaultLabelPrefix: String
    ): List<ApiKeyEntry> {
        val json = prefs.getString(poolKey, null)
        val today = getTodayDateString()

        if (!json.isNullOrBlank()) {
            try {
                val type = object : TypeToken<List<ApiKeyEntry>>() {}.type
                val rawList: List<ApiKeyEntry> = gson.fromJson(json, type) ?: emptyList()
                return rawList.map { entry ->
                    if (entry.lastUsedDate != today) {
                        entry.copy(
                            callCountToday = 0,
                            isExhausted = false,
                            exhaustedTimestamp = 0L,
                            lastUsedDate = today
                        )
                    } else {
                        entry
                    }
                }
            } catch (_: Exception) {
                // fall through to legacy migration
            }
        }

        val legacy = prefs.getString(legacySingleKey, "") ?: ""
        val initialList = mutableListOf<ApiKeyEntry>()

        if (legacy.isNotBlank()) {
            initialList.add(
                ApiKeyEntry(
                    key = legacy.trim(),
                    label = "$defaultLabelPrefix 1",
                    callCountToday = 0,
                    isExhausted = false,
                    lastUsedDate = today
                )
            )
        } else if (defaultKey.isNotBlank()) {
            initialList.add(
                ApiKeyEntry(
                    key = defaultKey.trim(),
                    label = "$defaultLabelPrefix (Default)",
                    callCountToday = 0,
                    isExhausted = false,
                    lastUsedDate = today
                )
            )
        }

        savePoolInternal(poolKey, initialList)
        return initialList
    }

    private fun savePoolInternal(poolKey: String, pool: List<ApiKeyEntry>) {
        val json = gson.toJson(pool)
        prefs.edit().putString(poolKey, json).apply()
    }

    private fun getActiveKeyFromPool(pool: List<ApiKeyEntry>): String {
        return pool.firstOrNull { !it.isExhausted }?.key
            ?: pool.firstOrNull()?.key
            ?: ""
    }

    // ==========================================
    // GEMINI POOL METHODS
    // ==========================================
    private fun saveGeminiPool(pool: List<ApiKeyEntry>) {
        savePoolInternal(KEY_API_POOL_JSON, pool)
        _apiKeyPoolFlow.value = pool
        val active = getActiveKeyFromPool(pool)
        prefs.edit().putString(KEY_API_KEY, active).apply()
        _apiKeyFlow.value = active
    }

    fun getApiKey(): String = _apiKeyFlow.value

    fun getAvailableApiKeyEntry(): ApiKeyEntry? {
        val today = getTodayDateString()
        var updated = false
        val currentPool = _apiKeyPoolFlow.value.map { entry ->
            if (entry.lastUsedDate != today) {
                updated = true
                entry.copy(
                    callCountToday = 0,
                    isExhausted = false,
                    exhaustedTimestamp = 0L,
                    lastUsedDate = today
                )
            } else {
                entry
            }
        }
        if (updated) {
            saveGeminiPool(currentPool)
        }
        return currentPool.firstOrNull { !it.isExhausted }
    }

    fun getAllKeys(): List<ApiKeyEntry> = _apiKeyPoolFlow.value

    fun addApiKey(key: String, label: String = ""): Boolean {
        val trimmedKey = key.trim()
        if (trimmedKey.isBlank()) return false

        val currentPool = _apiKeyPoolFlow.value.toMutableList()
        if (currentPool.any { it.key == trimmedKey }) {
            return false
        }

        val nextIndex = currentPool.size + 1
        val computedLabel = label.trim().ifBlank { "Account $nextIndex" }

        val newEntry = ApiKeyEntry(
            key = trimmedKey,
            label = computedLabel,
            callCountToday = 0,
            isExhausted = false,
            lastUsedDate = getTodayDateString()
        )
        currentPool.add(newEntry)
        saveGeminiPool(currentPool)
        return true
    }

    fun removeApiKey(id: String) {
        val currentPool = _apiKeyPoolFlow.value.filterNot { it.id == id }
        saveGeminiPool(currentPool)
    }

    fun resetKeyStatus(id: String) {
        val currentPool = _apiKeyPoolFlow.value.map { entry ->
            if (entry.id == id) {
                entry.copy(isExhausted = false, exhaustedTimestamp = 0L)
            } else {
                entry
            }
        }
        saveGeminiPool(currentPool)
    }

    fun markKeyExhausted(keyString: String) {
        val currentPool = _apiKeyPoolFlow.value.map { entry ->
            if (entry.key == keyString.trim()) {
                entry.copy(isExhausted = true, exhaustedTimestamp = System.currentTimeMillis())
            } else {
                entry
            }
        }
        saveGeminiPool(currentPool)
    }

    fun recordKeySuccess(keyString: String) {
        val currentPool = _apiKeyPoolFlow.value.map { entry ->
            if (entry.key == keyString.trim()) {
                entry.copy(
                    callCountToday = entry.callCountToday + 1,
                    lastUsedDate = getTodayDateString()
                )
            } else {
                entry
            }
        }
        saveGeminiPool(currentPool)
    }

    fun setApiKey(key: String) {
        addApiKey(key, "Primary Key")
    }

    fun getSelectedModel(): String {
        return prefs.getString(KEY_MODEL, "gemini-4-hydrogen") ?: "gemini-4-hydrogen"
    }

    fun setSelectedModel(model: String) {
        prefs.edit().putString(KEY_MODEL, model.trim()).apply()
    }

    // ==========================================
    // GROQ MULTI-KEY POOL METHODS
    // ==========================================
    private fun saveGroqPool(pool: List<ApiKeyEntry>) {
        savePoolInternal(KEY_GROQ_POOL_JSON, pool)
        _groqPoolFlow.value = pool
        val active = getActiveKeyFromPool(pool)
        prefs.edit().putString(KEY_GROQ_API_KEY, active).apply()
        _groqApiKeyFlow.value = active
    }

    fun getGroqApiKey(): String = _groqApiKeyFlow.value

    fun getAvailableGroqKeyEntry(): ApiKeyEntry? {
        val today = getTodayDateString()
        var updated = false
        val currentPool = _groqPoolFlow.value.map { entry ->
            if (entry.lastUsedDate != today) {
                updated = true
                entry.copy(
                    callCountToday = 0,
                    isExhausted = false,
                    exhaustedTimestamp = 0L,
                    lastUsedDate = today
                )
            } else {
                entry
            }
        }
        if (updated) {
            saveGroqPool(currentPool)
        }
        return currentPool.firstOrNull { !it.isExhausted }
    }

    fun getAllGroqKeys(): List<ApiKeyEntry> = _groqPoolFlow.value

    fun addGroqApiKey(key: String, label: String = ""): Boolean {
        val trimmedKey = key.trim()
        if (trimmedKey.isBlank()) return false

        val currentPool = _groqPoolFlow.value.toMutableList()
        if (currentPool.any { it.key == trimmedKey }) {
            return false
        }

        val nextIndex = currentPool.size + 1
        val computedLabel = label.trim().ifBlank { "Groq Account $nextIndex" }

        val newEntry = ApiKeyEntry(
            key = trimmedKey,
            label = computedLabel,
            callCountToday = 0,
            isExhausted = false,
            lastUsedDate = getTodayDateString()
        )
        currentPool.add(newEntry)
        saveGroqPool(currentPool)
        return true
    }

    fun removeGroqApiKey(id: String) {
        val currentPool = _groqPoolFlow.value.filterNot { it.id == id }
        saveGroqPool(currentPool)
    }

    fun resetGroqKeyStatus(id: String) {
        val currentPool = _groqPoolFlow.value.map { entry ->
            if (entry.id == id) {
                entry.copy(isExhausted = false, exhaustedTimestamp = 0L)
            } else {
                entry
            }
        }
        saveGroqPool(currentPool)
    }

    fun markGroqKeyExhausted(keyString: String) {
        val currentPool = _groqPoolFlow.value.map { entry ->
            if (entry.key == keyString.trim()) {
                entry.copy(isExhausted = true, exhaustedTimestamp = System.currentTimeMillis())
            } else {
                entry
            }
        }
        saveGroqPool(currentPool)
    }

    fun recordGroqKeySuccess(keyString: String) {
        val currentPool = _groqPoolFlow.value.map { entry ->
            if (entry.key == keyString.trim()) {
                entry.copy(
                    callCountToday = entry.callCountToday + 1,
                    lastUsedDate = getTodayDateString()
                )
            } else {
                entry
            }
        }
        saveGroqPool(currentPool)
    }

    fun setGroqApiKey(key: String) {
        addGroqApiKey(key, "Primary Groq Key")
    }

    // ==========================================
    // TOTAL USAGE & ENGINE ROUTING
    // ==========================================
    fun getTodayTotalCalls(): Int {
        val geminiCalls = _apiKeyPoolFlow.value.sumOf { it.callCountToday }
        val groqCalls = _groqPoolFlow.value.sumOf { it.callCountToday }
        return geminiCalls + groqCalls
    }

    fun getSelectedEngine(): String = _aiEngineFlow.value

    fun setSelectedEngine(engine: String) {
        val valid = when (engine) {
            ENGINE_GROQ, ENGINE_GEMINI -> engine
            else -> ENGINE_AUTO
        }
        prefs.edit().putString(KEY_AI_ENGINE, valid).apply()
        _aiEngineFlow.value = valid
    }

    fun isDeviceLockEnabled(): Boolean = _deviceLockEnabledFlow.value

    fun setDeviceLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DEVICE_LOCK_ENABLED, enabled).apply()
        _deviceLockEnabledFlow.value = enabled
    }

    fun hasRunSmartReorgV1(): Boolean {
        return prefs.getBoolean(KEY_SMART_REORG_V1, false)
    }

    fun markSmartReorgV1Done() {
        prefs.edit().putBoolean(KEY_SMART_REORG_V1, true).apply()
    }

    private val _proUnlockedFlow = MutableStateFlow(isProUnlocked())
    val proUnlockedFlow: StateFlow<Boolean> = _proUnlockedFlow.asStateFlow()

    fun isProUnlocked(): Boolean {
        return prefs.getBoolean(KEY_PRO_UNLOCKED, false)
    }

    fun getProUnlockedVia(): String {
        return prefs.getString(KEY_PRO_UNLOCKED_VIA, "") ?: ""
    }

    fun setProUnlocked(unlocked: Boolean, via: String = "play_billing") {
        prefs.edit()
            .putBoolean(KEY_PRO_UNLOCKED, unlocked)
            .putString(KEY_PRO_UNLOCKED_VIA, via)
            .putBoolean(KEY_HEALTH_PRO_UNLOCKED, unlocked)
            .apply()
        _proUnlockedFlow.value = unlocked
    }

    fun isHealthProUnlocked(): Boolean = isProUnlocked()

    fun setHealthProUnlocked(unlocked: Boolean) {
        setProUnlocked(unlocked, if (unlocked) "legacy" else "")
    }

    fun getPreferredLanguage(): String {
        return prefs.getString(KEY_PREFERRED_LANGUAGE, "auto") ?: "auto"
    }

    fun setPreferredLanguage(lang: String) {
        prefs.edit().putString(KEY_PREFERRED_LANGUAGE, lang).apply()
    }

    fun getOutputLanguageMode(): String {
        return prefs.getString(KEY_OUTPUT_LANGUAGE_MODE, "same") ?: "same"
    }

    fun getVaultSalt(): String? = prefs.getString(KEY_VAULT_SALT, null)

    fun getVaultPinVerifier(): String? = prefs.getString(KEY_VAULT_PIN_VERIFIER, null)

    fun getVaultRecoveryBlob(): String? = prefs.getString(KEY_VAULT_RECOVERY_BLOB, null)

    fun saveVaultMeta(saltBase64: String, pinVerifier: String, recoveryBlob: String? = null) {
        val editor = prefs.edit()
            .putString(KEY_VAULT_SALT, saltBase64)
            .putString(KEY_VAULT_PIN_VERIFIER, pinVerifier)
        if (!recoveryBlob.isNullOrBlank()) {
            editor.putString(KEY_VAULT_RECOVERY_BLOB, recoveryBlob)
        }
        editor.apply()
    }

    fun setOutputLanguageMode(mode: String) {
        prefs.edit().putString(KEY_OUTPUT_LANGUAGE_MODE, mode).apply()
    }

    fun getLanguageInstruction(): String {
        val pref = getPreferredLanguage()
        val mode = getOutputLanguageMode()
        val label = INDIAN_LANGUAGES.firstOrNull { it.first == pref }?.second ?: pref
        return if (mode == "english") {
            "LANGUAGE RULE: The user may speak or type in English, Hindi, Marathi, Gujarati, Tamil, Telugu, Kannada, Malayalam, Bengali, Punjabi, or Hinglish (hint: $label). Understand it accurately and write title, summary, keyPoints, actionItems, and narrative in clear English."
        } else {
            "LANGUAGE RULE: The user may speak or type in English, Hindi, Marathi, Gujarati, Tamil, Telugu, Kannada, Malayalam, Bengali, Punjabi, or Hinglish (hint: $label). Auto-detect the user's language and write title, summary, keyPoints, and actionItems in that SAME language (keep category as 1 English word for filtering)."
        }
    }

    companion object {
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_API_POOL_JSON = "gemini_api_pool_json"
        private const val KEY_MODEL = "gemini_model_name"

        private const val KEY_GROQ_API_KEY = "groq_api_key"
        private const val KEY_GROQ_POOL_JSON = "groq_api_pool_json"
        private const val KEY_AI_ENGINE = "selected_ai_engine"
        private const val KEY_DEVICE_LOCK_ENABLED = "device_lock_enabled"
        private const val KEY_SMART_REORG_V1 = "smart_reorg_v1_done"
        private const val KEY_HEALTH_PRO_UNLOCKED = "health_pro_unlocked"
        private const val KEY_PRO_UNLOCKED = "thoughtdrop_pro_unlocked"
        private const val KEY_PRO_UNLOCKED_VIA = "thoughtdrop_pro_unlocked_via"
        private const val KEY_PREFERRED_LANGUAGE = "preferred_language"
        private const val KEY_OUTPUT_LANGUAGE_MODE = "output_language_mode"
        private const val KEY_VAULT_SALT = "vault_salt_base64"
        private const val KEY_VAULT_PIN_VERIFIER = "vault_pin_verifier"
        private const val KEY_VAULT_RECOVERY_BLOB = "vault_recovery_blob"

        val INDIAN_LANGUAGES = listOf(
            "auto" to "Auto-Detect (Indian & English)",
            "en-IN" to "English (India)",
            "hi-IN" to "Hindi (हिन्दी)",
            "mr-IN" to "Marathi (मराठी)",
            "gu-IN" to "Gujarati (ગુજરાતી)",
            "ta-IN" to "Tamil (தமிழ்)",
            "te-IN" to "Telugu (తెలుగు)",
            "kn-IN" to "Kannada (ಕನ್ನಡ)",
            "ml-IN" to "Malayalam (മലയാളം)",
            "bn-IN" to "Bengali (বাংলা)",
            "pa-IN" to "Punjabi (ਪੰਜਾਬੀ)"
        )

        const val ENGINE_AUTO = "auto"     // Gemini primary -> Groq fallback
        const val ENGINE_GEMINI = "gemini" // Pure Gemini Multimodal
        const val ENGINE_GROQ = "groq"     // Pure Groq Whisper + Llama
    }
}
