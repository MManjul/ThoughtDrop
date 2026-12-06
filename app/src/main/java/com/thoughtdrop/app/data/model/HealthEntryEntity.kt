package com.thoughtdrop.app.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

data class BiomarkerItem(
    val name: String = "",
    val value: String = "",
    val numericValue: Double? = null,
    val unit: String = "",
    val refRange: String = "",
    val refMin: Double? = null,
    val refMax: Double? = null,
    val status: String = "normal",
    val group: String = "General"
)

data class MedicineItem(
    val name: String = "",
    val dosage: String = "",
    val frequency: String = "",
    val duration: String = ""
)

@Entity(tableName = "health_entries")
data class HealthEntryEntity(
    @PrimaryKey
    val id: String = System.currentTimeMillis().toString(),
    val entryType: String = "vitals", // sugar, bp, lab, prescription, vitals
    val title: String = "Health Entry",
    val dateStr: String = "",
    val timeStr: String = "",
    val recordedAt: Long = System.currentTimeMillis(),
    val sugarMgDl: Int? = null,
    val sugarContext: String? = null, // Fasting, Post-Meal, Random
    val fastingMgDl: Int? = null,
    val ppMgDl: Int? = null,
    val systolic: Int? = null,
    val diastolic: Int? = null,
    val pulse: Int? = null,
    val weightKg: Double? = null,
    val hba1c: Double? = null,
    val conditionGroup: String = "General",
    val providerName: String = "",
    val summary: String = "",
    val status: String = "normal", // normal, borderline, high, low
    val biomarkersJson: String = "[]",
    val medicinesJson: String = "[]",
    val attachmentPreview: String? = null,
    val attachmentName: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun getBiomarkers(): List<BiomarkerItem> {
        return try {
            val type = object : TypeToken<List<BiomarkerItem>>() {}.type
            Gson().fromJson(biomarkersJson, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getMedicines(): List<MedicineItem> {
        return try {
            val type = object : TypeToken<List<MedicineItem>>() {}.type
            Gson().fromJson(medicinesJson, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }
}
