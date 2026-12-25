package com.thoughtdrop.app.ui.screens

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thoughtdrop.app.data.model.BiomarkerItem
import com.thoughtdrop.app.data.model.HealthEntryEntity
import com.thoughtdrop.app.ui.theme.TextPrimary
import com.thoughtdrop.app.ui.theme.TextSecondary
import com.thoughtdrop.app.ui.viewmodel.MainViewModel
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

private val HealthCyan = Color(0xFF38BDF8)
private val HealthAmber = Color(0xFFF59E0B)
private val HealthEmerald = Color(0xFF10B981)
private val HealthCoral = Color(0xFFFB7185)
private val HealthViolet = Color(0xFFA78BFA)
private val CardGlass = Color(0xB30E1F16)
private val CardBorder = Color(0x22FFFFFF)

private fun statusColor(status: String): Color = when (status.lowercase()) {
    "high" -> Color(0xFFEF4444)
    "borderline" -> HealthAmber
    "low" -> HealthCyan
    else -> HealthEmerald
}

private fun resolveDisplayName(context: android.content.Context, uri: Uri): String {
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
    } catch (_: Exception) {}
    return uri.lastPathSegment?.substringAfterLast('/') ?: "Health_Document"
}

private fun makeCompressedPreview(bytes: ByteArray, mimeType: String?): String? {
    if (mimeType?.startsWith("image/") != true) return null
    return try {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val maxW = 420f
        val scale = min(1f, maxW / bmp.width.toFloat())
        val scaled = Bitmap.createScaledBitmap(
            bmp,
            max(1, (bmp.width * scale).toInt()),
            max(1, (bmp.height * scale).toInt()),
            true
        )
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 65, out)
        "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } catch (_: Exception) {
        null
    }
}

private data class SugarPoint(val dateStr: String, val value: Int, val recordedAt: Long)

private fun extractSugarSeries(entries: List<HealthEntryEntity>): Triple<List<SugarPoint>, List<SugarPoint>, List<SugarPoint>> {
    val sorted = entries.sortedBy { it.recordedAt }
    val fasting = mutableListOf<SugarPoint>()
    val pp = mutableListOf<SugarPoint>()
    val other = mutableListOf<SugarPoint>()

    for (e in sorted) {
        if (e.fastingMgDl != null && e.fastingMgDl > 0) {
            fasting.add(SugarPoint(e.dateStr, e.fastingMgDl, e.recordedAt))
        }
        if (e.ppMgDl != null && e.ppMgDl > 0) {
            pp.add(SugarPoint(e.dateStr, e.ppMgDl, e.recordedAt))
        }
        if (e.sugarMgDl != null && e.sugarMgDl > 0) {
            val ctx = (e.sugarContext ?: "").lowercase()
            if (ctx.contains("fast") && e.fastingMgDl == null) {
                fasting.add(SugarPoint(e.dateStr, e.sugarMgDl, e.recordedAt))
            } else if ((ctx.contains("post") || ctx.contains("pp")) && e.ppMgDl == null) {
                pp.add(SugarPoint(e.dateStr, e.sugarMgDl, e.recordedAt))
            } else if (e.fastingMgDl == null && e.ppMgDl == null) {
                other.add(SugarPoint(e.dateStr, e.sugarMgDl, e.recordedAt))
            }
        }
    }
    return Triple(fasting, pp, other)
}

private fun buildDoctorCallBrief(entries: List<HealthEntryEntity>): String {
    val (fasting, pp, _) = extractSugarSeries(entries)
    val bps = entries.filter { it.systolic != null && it.diastolic != null }.take(5)
    val hba1c = entries.firstOrNull { it.hba1c != null }
    val rx = entries.firstOrNull { it.getMedicines().isNotEmpty() }

    return buildString {
        appendLine("🩺 THOUGHTDROP HEALTH SUMMARY (Doctor Brief)")
        appendLine()
        if (fasting.isNotEmpty()) {
            val avg = fasting.map { it.value }.average().toInt()
            appendLine("🩸 Fasting Sugar (Avg $avg mg/dL): ${fasting.takeLast(4).joinToString { "${it.dateStr}: ${it.value}" }}")
        }
        if (pp.isNotEmpty()) {
            val avg = pp.map { it.value }.average().toInt()
            appendLine("🍽️ PP Sugar (Avg $avg mg/dL): ${pp.takeLast(4).joinToString { "${it.dateStr}: ${it.value}" }}")
        }
        if (hba1c != null) {
            appendLine("🧪 Latest HbA1c: ${hba1c.hba1c}% (${hba1c.dateStr})")
        }
        if (bps.isNotEmpty()) {
            appendLine("💓 Recent BP: ${bps.joinToString { "${it.dateStr}: ${it.systolic}/${it.diastolic}" }}")
        }
        if (rx != null) {
            appendLine()
            appendLine("💊 Current Medications (${rx.dateStr}):")
            rx.getMedicines().forEach { m ->
                appendLine("  • ${m.name} ${m.dosage} — ${m.frequency}")
            }
        }
    }
}

fun LazyListScope.healthDashboardSection(
    viewModel: MainViewModel,
    entries: List<HealthEntryEntity>,
    isAnalyzing: Boolean,
    drafts: List<HealthEntryEntity>,
    errorMsg: String?,
    accentAmber: Color
) {
    item(key = "health_header_and_controls") {
        val context = LocalContext.current
        var quickText by remember { mutableStateOf("") }
        var showReportPanel by remember { mutableStateOf(false) }
        val pendingAttachments by viewModel.pendingHealthAttachments.collectAsState()
        val healthReport by viewModel.healthReport.collectAsState()
        val healthReportLoading by viewModel.healthReportLoading.collectAsState()
        val healthAskLoading by viewModel.healthAskLoading.collectAsState()
        val healthAskResult by viewModel.healthAskResult.collectAsState()
        val isPro by viewModel.isProUnlocked.collectAsState()
        var askQuestionText by remember { mutableStateOf("") }
        var isTtsReady by remember { mutableStateOf(false) }
        var isSpeaking by remember { mutableStateOf(false) }
        var ttsRef by remember { mutableStateOf<TextToSpeech?>(null) }

        DisposableEffect(context) {
            var engine: TextToSpeech? = null
            engine = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val code = viewModel.getPreferredLanguageCode()
                    val locale = when (code) {
                        "hi" -> java.util.Locale("hi", "IN")
                        "ta" -> java.util.Locale("ta", "IN")
                        "te" -> java.util.Locale("te", "IN")
                        "kn" -> java.util.Locale("kn", "IN")
                        "ml" -> java.util.Locale("ml", "IN")
                        "mr" -> java.util.Locale("mr", "IN")
                        "bn" -> java.util.Locale("bn", "IN")
                        "gu" -> java.util.Locale("gu", "IN")
                        "pa" -> java.util.Locale("pa", "IN")
                        else -> java.util.Locale("en", "IN")
                    }
                    engine?.language = locale
                    engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) { isSpeaking = true }
                        override fun onDone(utteranceId: String?) { isSpeaking = false }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { isSpeaking = false }
                    })
                    isTtsReady = true
                }
            }
            ttsRef = engine
            onDispose {
                engine?.stop()
                engine?.shutdown()
            }
        }

        fun speakText(text: String) {
            val engine = ttsRef ?: return
            if (!isTtsReady || text.isBlank()) return
            isSpeaking = true
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "health_ask_${System.currentTimeMillis()}")
        }

        LaunchedEffect(healthAskResult) {
            val res = healthAskResult
            if (res != null && isTtsReady) {
                speakText(res.speakableText.ifBlank { res.answer })
            }
        }

        val voiceAskLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                if (!spoken.isNullOrBlank()) {
                    askQuestionText = spoken
                    viewModel.askHealthQuestion(spoken)
                }
            }
        }

        val docPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenMultipleDocuments()
        ) { uris: List<Uri> ->
            if (uris.isNotEmpty()) {
                val added = mutableListOf<MainViewModel.PendingHealthAttachment>()
                for (uri in uris) {
                    try {
                        val fileName = resolveDisplayName(context, uri)
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        if (bytes != null && bytes.isNotEmpty()) {
                            val isPdfMagic = bytes.size >= 4 &&
                                bytes[0] == '%'.code.toByte() &&
                                bytes[1] == 'P'.code.toByte() &&
                                bytes[2] == 'D'.code.toByte() &&
                                bytes[3] == 'F'.code.toByte()
                            val rawMime = context.contentResolver.getType(uri)
                            val effectiveMime = when {
                                isPdfMagic || fileName.endsWith(".pdf", ignoreCase = true) -> "application/pdf"
                                !rawMime.isNullOrBlank() && rawMime != "application/octet-stream" -> rawMime
                                else -> "image/jpeg"
                            }
                            val preview = makeCompressedPreview(bytes, effectiveMime)
                            added.add(MainViewModel.PendingHealthAttachment(bytes, effectiveMime, fileName, preview))
                        }
                    } catch (e: Exception) {
                        Toast.makeText(context, "Could not read file: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
                if (added.isNotEmpty()) {
                    viewModel.addPendingHealthAttachments(added)
                    Toast.makeText(context, "Attached ${added.size} file(s)", Toast.LENGTH_SHORT).show()
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("🩺 Health Vitals", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (isPro) Color(0x3310B981) else Color(0x33F59E0B),
                            border = BorderStroke(1.dp, if (isPro) Color(0x6610B981) else Color(0x66F59E0B)),
                            modifier = Modifier.clickable { if (!isPro) viewModel.openProUpgrade() }
                        ) {
                            Text(
                                text = if (isPro) "PRO ACTIVE" else "🔒 PRO",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isPro) Color(0xFF6EE7B7) else Color(0xFFFCD34D),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text("Adaptive Fasting/PP/HbA1c, BP & Lab PDFs", fontSize = 12.sp, color = TextSecondary)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0x2838BDF8),
                        border = BorderStroke(1.dp, Color(0x6638BDF8)),
                        modifier = Modifier.clickable {
                            viewModel.requirePro { showReportPanel = !showReportPanel }
                        }
                    ) {
                        Text(
                            text = "📊 Report",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFBAE6FD),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = accentAmber,
                        modifier = Modifier.clickable {
                            val brief = buildDoctorCallBrief(entries)
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, brief)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Share Doctor Call Brief"))
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, tint = Color.Black, modifier = Modifier.size(14.dp))
                            Text("Brief", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                        }
                    }
                }
            }

            if (showReportPanel) {
                HealthRangeReportCard(
                    report = healthReport,
                    isLoading = healthReportLoading,
                    onGenerate = { s, e -> viewModel.generateHealthReport(s, e) },
                    onExportPdf = { r ->
                        com.thoughtdrop.app.ui.util.PdfExportUtils.exportHealthReportAsPdf(
                            context = context,
                            startDate = r.startDate,
                            endDate = r.endDate,
                            fastingAvg = r.fastingAvg,
                            ppAvg = r.ppAvg,
                            bpAvg = r.bpAvg,
                            hba1cRange = r.hba1cRange,
                            overallSummary = r.narrative.overallSummary,
                            improvements = r.narrative.improvements,
                            needsAttention = r.narrative.needsAttention,
                            doctorQuestions = r.narrative.doctorQuestions,
                            entries = r.entries
                        )
                    },
                    onClose = { showReportPanel = false }
                )
            }

            // Ask Health AI + Spoken Reply
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0x188B5CF6),
                border = BorderStroke(1.dp, Color(0x4DA78BFA)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "🤖 Ask Health AI (Voice or Text + Spoken Reply)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFDDD6FE)
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "How is my sugar trending?" to "Sugar trend",
                            "Summarize my latest lab report" to "Latest labs",
                            "What medicines am I taking?" to "My medicines"
                        ).forEach { (promptQ, chipLabel) ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color(0x28A78BFA),
                                border = BorderStroke(1.dp, Color(0x44A78BFA)),
                                modifier = Modifier.clickable {
                                    viewModel.requirePro {
                                        askQuestionText = promptQ
                                        viewModel.askHealthQuestion(promptQ)
                                    }
                                }
                            ) {
                                Text(
                                    chipLabel,
                                    fontSize = 11.sp,
                                    color = Color(0xFFE9D5FF),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0x33A78BFA),
                            modifier = Modifier.clickable {
                                viewModel.requirePro {
                                    try {
                                        viewModel.suppressNextBackgroundLock = true
                                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask about your health...")
                                        }
                                        voiceAskLauncher.launch(intent)
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "Voice input unavailable on this device", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        ) {
                            Icon(
                                Icons.Rounded.Mic,
                                contentDescription = "Ask by Voice",
                                tint = Color(0xFFDDD6FE),
                                modifier = Modifier.padding(10.dp).size(20.dp)
                            )
                        }
                        OutlinedTextField(
                            value = askQuestionText,
                            onValueChange = { askQuestionText = it },
                            placeholder = { Text("Ask sugar, BP, labs, or meds...", fontSize = 12.sp, color = TextSecondary) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                focusedBorderColor = HealthViolet,
                                unfocusedBorderColor = CardBorder
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { viewModel.requirePro { viewModel.askHealthQuestion(askQuestionText) } },
                            enabled = !healthAskLoading && askQuestionText.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = HealthViolet),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(if (healthAskLoading) "..." else "Ask", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                        }
                    }

                    if (healthAskLoading || isSpeaking) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            GlowingEmberOrb(
                                size = 58.dp,
                                isThinking = healthAskLoading,
                                isSpeaking = isSpeaking
                            )
                            Text(
                                text = if (healthAskLoading) "Reasoning over your health history..." else "Speaking answer...",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (healthAskLoading) Color(0xFFFCD34D) else Color(0xFF6EE7B7)
                            )
                        }
                    }

                    if (healthAskResult != null) {
                        val ans = healthAskResult!!
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0x880F172A),
                            border = BorderStroke(1.dp, Color(0x44A78BFA)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(ans.answer, fontSize = 12.5.sp, color = TextPrimary, lineHeight = 18.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0x33A78BFA),
                                        modifier = Modifier.clickable {
                                            if (isSpeaking) {
                                                ttsRef?.stop()
                                                isSpeaking = false
                                            } else {
                                                speakText(ans.speakableText.ifBlank { ans.answer })
                                            }
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                if (isSpeaking) Icons.Rounded.Stop else Icons.Rounded.VolumeUp,
                                                contentDescription = null,
                                                tint = Color(0xFFDDD6FE),
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Text(
                                                if (isSpeaking) "Stop" else "Speak",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFDDD6FE)
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            ttsRef?.stop()
                                            isSpeaking = false
                                            viewModel.clearHealthAskResult()
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text("Dismiss", fontSize = 11.5.sp, color = TextSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Capture Card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CardGlass,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = quickText,
                        onValueChange = { quickText = it },
                        placeholder = {
                            Text("e.g. \"Fasting 110, PP 145, HbA1c 6.4\" or \"BP 122/78\"", fontSize = 12.sp, color = TextSecondary)
                        },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = HealthCyan,
                            unfocusedBorderColor = CardBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (pendingAttachments.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            pendingAttachments.forEachIndexed { idx, att ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = Color(0x2610B981),
                                    border = BorderStroke(1.dp, Color(0x5510B981))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "📄 ${att.fileName} (${att.bytes.size / 1024} KB)",
                                            fontSize = 11.sp,
                                            color = Color(0xFF6EE7B7),
                                            maxLines = 1
                                        )
                                        Text(
                                            "✕",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF6EE7B7),
                                            modifier = Modifier.clickable { viewModel.removePendingHealthAttachment(idx) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                viewModel.suppressNextBackgroundLock = true
                                docPicker.launch(arrayOf("application/pdf", "image/*", "*/*"))
                            },
                            border = BorderStroke(1.dp, Color(0x5538BDF8)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFBAE6FD)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Photos / PDFs", fontSize = 12.sp, maxLines = 1)
                        }

                        Button(
                            onClick = {
                                viewModel.requirePro {
                                    if (pendingAttachments.isEmpty() && quickText.isBlank()) {
                                        Toast.makeText(context, "Attach one or more photos/PDFs or type a reading first.", Toast.LENGTH_SHORT).show()
                                    } else {
                                        viewModel.analyzeHealthBatch(quickText.trim())
                                        quickText = ""
                                    }
                                }
                            },
                            enabled = !isAnalyzing,
                            colors = ButtonDefaults.buttonColors(containerColor = HealthEmerald, contentColor = Color.Black),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (isAnalyzing) "Analyzing…" else if (pendingAttachments.size > 1) "✦ Analyze (${pendingAttachments.size})" else "✦ Analyze & Log",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (!errorMsg.isNullOrBlank()) {
                        Text(errorMsg, fontSize = 12.sp, color = Color(0xFFFCA5A5))
                    }
                }
            }

            if (drafts.isNotEmpty()) {
                HealthDraftsBatchReviewCard(
                    drafts = drafts,
                    onSaveAll = { viewModel.saveAllHealthDrafts(it) },
                    onCancel = { viewModel.clearHealthDrafts() }
                )
            }
        }
    }

    // Adaptive KPIs, Charts & Dynamic Condition Groups
    item(key = "health_kpis_and_charts") {
        var chartRange by remember { mutableStateOf("30D") }
        val cutoff = when (chartRange) {
            "7D" -> System.currentTimeMillis() - 7L * 86400000L
            "30D" -> System.currentTimeMillis() - 30L * 86400000L
            else -> 0L
        }
        val ranged = entries.filter { it.recordedAt >= cutoff }.sortedBy { it.recordedAt }

        val (allFasting, allPp, _) = extractSugarSeries(entries)
        val latestFasting = allFasting.lastOrNull()
        val latestPp = allPp.lastOrNull()
        val latestSugar = entries.firstOrNull { it.sugarMgDl != null || it.fastingMgDl != null || it.ppMgDl != null }
        val latestBp = entries.firstOrNull { it.systolic != null && it.diastolic != null }
        val latestHba1c = entries.firstOrNull { it.hba1c != null }
        val latestRx = entries.firstOrNull { it.getMedicines().isNotEmpty() }

        val hasDiabetes = allFasting.isNotEmpty() || allPp.isNotEmpty() || latestSugar != null || latestHba1c != null
        val hasBp = latestBp != null

        // Dynamic Condition Groups from biomarkers
        val conditionGroups = remember(entries) {
            val map = linkedMapOf<String, LinkedHashMap<String, BiomarkerItem>>()
            for (e in entries.sortedByDescending { it.recordedAt }) {
                for (b in e.getBiomarkers()) {
                    val g = b.group.ifBlank { e.conditionGroup.ifBlank { "Lab Biomarkers" } }
                    val inner = map.getOrPut(g) { linkedMapOf() }
                    if (!inner.containsKey(b.name)) {
                        inner[b.name] = b
                    }
                }
            }
            map
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KpiMiniCard(
                    title = "🩸 Fasting / PP",
                    value = when {
                        latestFasting != null -> "${latestFasting.value} (F)"
                        latestPp != null -> "${latestPp.value} (PP)"
                        latestSugar?.sugarMgDl != null -> "${latestSugar.sugarMgDl}"
                        else -> "—"
                    },
                    meta = if (latestFasting != null && latestPp != null) "F ${latestFasting.value} · PP ${latestPp.value}"
                    else (latestSugar?.dateStr ?: "No checks"),
                    dotColor = latestSugar?.let { statusColor(it.status) } ?: HealthEmerald,
                    modifier = Modifier.weight(1f)
                )
                KpiMiniCard(
                    title = "💓 Blood Pressure",
                    value = latestBp?.let { "${it.systolic}/${it.diastolic}" } ?: "—",
                    meta = latestBp?.let { "${it.pulse?.let { p -> "Pulse $p · " } ?: ""}${it.dateStr}" } ?: "No checks",
                    dotColor = latestBp?.let { statusColor(it.status) } ?: HealthEmerald,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KpiMiniCard(
                    title = "🧪 Latest HbA1c",
                    value = latestHba1c?.hba1c?.let { "$it%" } ?: "—",
                    meta = latestHba1c?.dateStr ?: "Upload lab PDF",
                    dotColor = latestHba1c?.let { statusColor(it.status) } ?: HealthCyan,
                    modifier = Modifier.weight(1f)
                )
                KpiMiniCard(
                    title = "💊 Active Meds",
                    value = "${latestRx?.getMedicines()?.size ?: 0}",
                    meta = latestRx?.getMedicines()?.firstOrNull()?.name ?: "Upload Rx",
                    dotColor = HealthViolet,
                    modifier = Modifier.weight(1f)
                )
            }

            if (hasDiabetes || hasBp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("📈 Adaptive Vitals Trends", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("7D", "30D", "ALL").forEach { r ->
                            val active = chartRange == r
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (active) HealthCyan else CardGlass,
                                border = BorderStroke(1.dp, if (active) HealthCyan else CardBorder),
                                modifier = Modifier.clickable { chartRange = r }
                            ) {
                                Text(
                                    text = r,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) Color.Black else TextSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (hasDiabetes) {
                DiabetesFastingPpCanvasCard(ranged, latestHba1c?.hba1c)
            }
            if (hasBp) {
                BpTrendCanvasCard(ranged.filter { it.systolic != null && it.diastolic != null })
            }

            if (conditionGroups.isNotEmpty()) {
                Text("🧬 Smart Condition Groups", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                conditionGroups.forEach { (groupName, bioMap) ->
                    ConditionGroupCard(groupName = groupName, items = bioMap.values.toList())
                }
            }
        }
    }

    item(key = "health_timeline_header") {
        Text(
            text = "🗓️ Date-by-Date Health History (${entries.size})",
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            color = TextPrimary,
            modifier = Modifier.padding(top = 4.dp)
        )
    }

    if (entries.isEmpty()) {
        item(key = "health_empty") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = CardGlass,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "No health entries yet. Attach a Lab PDF, glucometer photo, or type a quick reading above.",
                    fontSize = 12.5.sp,
                    color = TextSecondary,
                    modifier = Modifier.padding(20.dp)
                )
            }
        }
    } else {
        items(entries, key = { "health_${it.id}" }) { entry ->
            HealthTimelineItemCard(
                entry = entry,
                onDelete = { viewModel.deleteHealthEntry(entry.id) }
            )
        }
    }
}

@Composable
private fun ConditionGroupCard(groupName: String, items: List<BiomarkerItem>) {
    val attentionCount = items.count { !it.status.equals("normal", ignoreCase = true) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xB30F171C),
        border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(groupName, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (attentionCount > 0) Color(0x28F59E0B) else Color(0x2810B981)
                ) {
                    Text(
                        text = if (attentionCount > 0) "$attentionCount Attention" else "All Normal",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (attentionCount > 0) HealthAmber else HealthEmerald,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            items.forEach { b ->
                val dotCol = statusColor(b.status)
                val frac = remember(b) {
                    val v = b.numericValue ?: b.value.toDoubleOrNull()
                    val rMin = b.refMin
                    val rMax = b.refMax
                    when {
                        v != null && rMin != null && rMax != null && rMax > rMin -> {
                            val span = rMax - rMin
                            val lo = rMin - span * 0.4
                            val hi = rMax + span * 0.4
                            ((v - lo) / (hi - lo)).toFloat().coerceIn(0.06f, 0.94f)
                        }
                        b.status.equals("high", ignoreCase = true) -> 0.86f
                        b.status.equals("low", ignoreCase = true) -> 0.14f
                        else -> 0.50f
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(b.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                        Text(
                            text = "${b.value} ${b.unit}${if (b.refRange.isNotBlank()) " (${b.refRange})" else ""}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = dotCol
                        )
                    }
                    Canvas(modifier = Modifier.fillMaxWidth().height(10.dp)) {
                        val cy = size.height / 2f
                        drawRoundRect(
                            color = Color(0x18FFFFFF),
                            topLeft = Offset(0f, cy - 3.dp.toPx()),
                            size = Size(size.width, 6.dp.toPx()),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                        drawRoundRect(
                            color = Color(0x3810B981),
                            topLeft = Offset(size.width * 0.22f, cy - 3.dp.toPx()),
                            size = Size(size.width * 0.56f, 6.dp.toPx()),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                        drawCircle(color = Color(0xFF0F172A), radius = 6.dp.toPx(), center = Offset(size.width * frac, cy))
                        drawCircle(color = dotCol, radius = 4.5.dp.toPx(), center = Offset(size.width * frac, cy))
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiMiniCard(
    title: String,
    value: String,
    meta: String,
    dotColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CardGlass,
        border = BorderStroke(1.dp, CardBorder),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(title, fontSize = 11.sp, color = TextSecondary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(value, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary, maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                Text(meta, fontSize = 11.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun DiabetesFastingPpCanvasCard(entries: List<HealthEntryEntity>, latestHba1c: Double?) {
    val (fasting, pp, other) = remember(entries) { extractSugarSeries(entries) }
    val allPts = fasting + pp + other
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xB30F171C),
        border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🩸 Diabetes: Fasting vs PP", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendDot("Fasting", HealthCyan)
                    LegendDot("PP", HealthAmber)
                    if (latestHba1c != null) {
                        Text("HbA1c $latestHba1c%", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = HealthEmerald)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (allPts.isEmpty()) {
                Text("No Fasting/PP readings in this range.", fontSize = 12.sp, color = TextSecondary, modifier = Modifier.padding(vertical = 20.dp))
            } else {
                Canvas(modifier = Modifier.fillMaxWidth().height(150.dp)) {
                    val vals = allPts.map { it.value.toFloat() }
                    val minV = min(65f, vals.minOrNull() ?: 65f) - 10f
                    val maxV = max(190f, vals.maxOrNull() ?: 190f) + 15f
                    val padH = 18f
                    val padV = 16f
                    val plotW = size.width - padH * 2
                    val plotH = size.height - padV * 2
                    val minT = allPts.minOf { it.recordedAt }
                    val maxT = max(minT + 1L, allPts.maxOf { it.recordedAt })

                    fun yOf(v: Float) = padV + plotH - ((v - minV) / (maxV - minV)) * plotH
                    fun xOf(t: Long) = if (maxT == minT + 1L) padH + plotW / 2f else padH + ((t - minT).toFloat() / (maxT - minT)) * plotW

                    val topY = yOf(min(maxV, 140f))
                    val botY = yOf(max(minV, 70f))
                    drawRoundRect(
                        color = Color(0x1E10B981),
                        topLeft = Offset(padH, topY),
                        size = Size(plotW, max(4f, botY - topY)),
                        cornerRadius = CornerRadius(8f, 8f)
                    )

                    fun drawSeries(pts: List<SugarPoint>, col: Color) {
                        if (pts.isEmpty()) return
                        val path = Path()
                        pts.forEachIndexed { idx, p ->
                            val x = xOf(p.recordedAt)
                            val y = yOf(p.value.toFloat())
                            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        if (pts.size > 1) {
                            drawPath(path, col, style = Stroke(width = 4.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                        pts.forEach { p ->
                            val x = xOf(p.recordedAt)
                            val y = yOf(p.value.toFloat())
                            drawCircle(Color(0xFF0F172A), radius = 10f, center = Offset(x, y))
                            drawCircle(col, radius = 7f, center = Offset(x, y))
                        }
                    }

                    drawSeries(fasting, HealthCyan)
                    drawSeries(pp, HealthAmber)
                    drawSeries(other, HealthViolet)
                }
            }
        }
    }
}

@Composable
private fun BpTrendCanvasCard(points: List<HealthEntryEntity>) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xB30F171C),
        border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("💓 Blood Pressure (mmHg)", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendDot("Systolic", HealthCoral)
                    LegendDot("Diastolic", HealthViolet)
                }
            }
            Spacer(Modifier.height(10.dp))
            if (points.isEmpty()) {
                Text("No blood pressure readings in this range.", fontSize = 12.sp, color = TextSecondary, modifier = Modifier.padding(vertical = 20.dp))
            } else {
                Canvas(modifier = Modifier.fillMaxWidth().height(150.dp)) {
                    val sysVals = points.mapNotNull { it.systolic?.toFloat() }
                    val diaVals = points.mapNotNull { it.diastolic?.toFloat() }
                    val minV = min(55f, diaVals.minOrNull() ?: 60f) - 10f
                    val maxV = max(150f, sysVals.maxOrNull() ?: 140f) + 12f
                    val padH = 18f
                    val padV = 16f
                    val plotW = size.width - padH * 2
                    val plotH = size.height - padV * 2

                    fun yOf(v: Float) = padV + plotH - ((v - minV) / (maxV - minV)) * plotH
                    fun xOf(i: Int) = if (points.size == 1) padH + plotW / 2f else padH + (i.toFloat() / (points.size - 1)) * plotW

                    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                    drawLine(Color(0x5510B981), Offset(padH, yOf(120f)), Offset(size.width - padH, yOf(120f)), strokeWidth = 2f, pathEffect = dash)
                    drawLine(Color(0x5510B981), Offset(padH, yOf(80f)), Offset(size.width - padH, yOf(80f)), strokeWidth = 2f, pathEffect = dash)

                    val sysPath = Path()
                    val diaPath = Path()
                    points.forEachIndexed { idx, p ->
                        val x = xOf(idx)
                        val yS = yOf((p.systolic ?: 120).toFloat())
                        val yD = yOf((p.diastolic ?: 80).toFloat())
                        drawLine(Color(0x44FB7185), Offset(x, yS), Offset(x, yD), strokeWidth = 10f, cap = StrokeCap.Round)
                        if (idx == 0) {
                            sysPath.moveTo(x, yS)
                            diaPath.moveTo(x, yD)
                        } else {
                            sysPath.lineTo(x, yS)
                            diaPath.lineTo(x, yD)
                        }
                    }

                    if (points.size > 1) {
                        drawPath(sysPath, HealthCoral, style = Stroke(width = 4.5f, cap = StrokeCap.Round))
                        drawPath(diaPath, HealthViolet, style = Stroke(width = 4.5f, cap = StrokeCap.Round))
                    }

                    points.forEachIndexed { idx, p ->
                        val x = xOf(idx)
                        drawCircle(HealthCoral, radius = 7f, center = Offset(x, yOf((p.systolic ?: 120).toFloat())))
                        drawCircle(HealthViolet, radius = 7f, center = Offset(x, yOf((p.diastolic ?: 80).toFloat())))
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, fontSize = 11.sp, color = TextSecondary)
    }
}

@Composable
private fun HealthDraftsBatchReviewCard(
    drafts: List<HealthEntryEntity>,
    onSaveAll: (List<HealthEntryEntity>) -> Unit,
    onCancel: () -> Unit
) {
    val editable = remember(drafts) { mutableStateListOf(*drafts.toTypedArray()) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xDD10201C),
        border = BorderStroke(1.5.dp, HealthEmerald),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "✦ AI Extracted ${editable.size} ${if (editable.size == 1) "Entry" else "Entries"} — Verify & Save",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF6EE7B7)
                )
                Text("✕", fontSize = 15.sp, color = TextSecondary, modifier = Modifier.clickable { onCancel() })
            }

            editable.forEachIndexed { idx, item ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (idx > 0) HorizontalDivider(color = Color(0x22FFFFFF))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = item.title,
                            onValueChange = { editable[idx] = item.copy(title = it) },
                            label = { Text("Title", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f)
                        )
                        OutlinedTextField(
                            value = item.dateStr,
                            onValueChange = { newDate ->
                                val ts = try {
                                    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(newDate.trim())?.time
                                } catch (_: Exception) { null }
                                editable[idx] = item.copy(
                                    dateStr = newDate,
                                    recordedAt = ts ?: item.recordedAt
                                )
                            },
                            label = { Text("Report Date", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = item.fastingMgDl?.toString() ?: "",
                            onValueChange = {
                                val v = it.toIntOrNull()
                                editable[idx] = item.copy(fastingMgDl = v, sugarMgDl = item.sugarMgDl ?: v)
                            },
                            label = { Text("Fasting", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = item.ppMgDl?.toString() ?: "",
                            onValueChange = {
                                val v = it.toIntOrNull()
                                editable[idx] = item.copy(ppMgDl = v, sugarMgDl = item.sugarMgDl ?: v)
                            },
                            label = { Text("PP", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = item.hba1c?.toString() ?: "",
                            onValueChange = { editable[idx] = item.copy(hba1c = it.toDoubleOrNull()) },
                            label = { Text("HbA1c %", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = item.systolic?.toString() ?: "",
                            onValueChange = { editable[idx] = item.copy(systolic = it.toIntOrNull()) },
                            label = { Text("Sys BP", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = item.diastolic?.toString() ?: "",
                            onValueChange = { editable[idx] = item.copy(diastolic = it.toIntOrNull()) },
                            label = { Text("Dia BP", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = item.summary,
                        onValueChange = { editable[idx] = item.copy(summary = it) },
                        label = { Text("Summary", fontSize = 11.sp) },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Button(
                onClick = { onSaveAll(editable.toList()) },
                colors = ButtonDefaults.buttonColors(containerColor = HealthEmerald, contentColor = Color.Black),
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(
                    "✓ Save ${if (editable.size > 1) "All (${editable.size})" else ""} to Health History",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp
                )
            }
        }
    }
}

@Composable
private fun HealthTimelineItemCard(
    entry: HealthEntryEntity,
    onDelete: () -> Unit
) {
    val icon = when (entry.entryType) {
        "sugar" -> "🩸"
        "bp" -> "💓"
        "lab" -> "🧪"
        "prescription" -> "💊"
        else -> "🩺"
    }
    val biomarkers = remember(entry.biomarkersJson) { entry.getBiomarkers() }
    val meds = remember(entry.medicinesJson) { entry.getMedicines() }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = CardGlass,
        border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(icon, fontSize = 18.sp)
                    Column {
                        Text(entry.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                        Text(
                            "${entry.dateStr}${if (entry.timeStr.isNotBlank()) " · ${entry.timeStr}" else ""}${if (entry.providerName.isNotBlank()) " · ${entry.providerName}" else ""}",
                            fontSize = 11.sp,
                            color = TextSecondary
                        )
                    }
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = TextSecondary, modifier = Modifier.size(16.dp))
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                entry.fastingMgDl?.let { MetricChip("🩸 Fasting $it mg/dL", HealthCyan) }
                entry.ppMgDl?.let { MetricChip("🍽️ PP $it mg/dL", HealthAmber) }
                if (entry.fastingMgDl == null && entry.ppMgDl == null) {
                    entry.sugarMgDl?.let { MetricChip("🩸 $it mg/dL (${entry.sugarContext ?: "Sugar"})", HealthCyan) }
                }
                if (entry.systolic != null && entry.diastolic != null) {
                    MetricChip("💓 ${entry.systolic}/${entry.diastolic} mmHg", HealthCoral)
                }
                entry.hba1c?.let { MetricChip("🧪 HbA1c $it%", HealthEmerald) }
                MetricChip(entry.status.uppercase(), statusColor(entry.status))
            }

            if (entry.summary.isNotBlank()) {
                Text(entry.summary, fontSize = 12.5.sp, color = Color(0xFFCBD5E1), lineHeight = 18.sp)
            }

            if (biomarkers.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    biomarkers.forEach { b ->
                        MetricChip("${b.name}: ${b.value} ${b.unit}", statusColor(b.status))
                    }
                }
            }

            if (meds.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    meds.forEach { m ->
                        Text("💊 ${m.name} ${m.dosage} — ${m.frequency}", fontSize = 11.5.sp, color = Color(0xFFE2E8F0))
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricChip(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun HealthRangeReportCard(
    report: MainViewModel.HealthRangeReportResult?,
    isLoading: Boolean,
    onGenerate: (String, String) -> Unit,
    onExportPdf: (MainViewModel.HealthRangeReportResult) -> Unit,
    onClose: () -> Unit
) {
    val sdf = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US) }
    var endDate by remember { mutableStateOf(sdf.format(java.util.Date())) }
    var startDate by remember { mutableStateOf(sdf.format(java.util.Date(System.currentTimeMillis() - 30L * 86400000L))) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xDD0C1822),
        border = BorderStroke(1.5.dp, HealthCyan),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("📊 Date-Range Health Report", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF7DD3FC))
                Text("✕", fontSize = 15.sp, color = TextSecondary, modifier = Modifier.clickable { onClose() })
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(7 to "7D", 30 to "30D", 90 to "3M", 180 to "6M").forEach { (days, label) ->
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = CardGlass,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.clickable {
                            endDate = sdf.format(java.util.Date())
                            startDate = sdf.format(java.util.Date(System.currentTimeMillis() - days.toLong() * 86400000L))
                        }
                    ) {
                        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = TextSecondary, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = startDate,
                    onValueChange = { startDate = it },
                    label = { Text("Start (YYYY-MM-DD)", fontSize = 10.5.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = endDate,
                    onValueChange = { endDate = it },
                    label = { Text("End (YYYY-MM-DD)", fontSize = 10.5.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Button(
                onClick = { onGenerate(startDate.trim(), endDate.trim()) },
                enabled = !isLoading,
                colors = ButtonDefaults.buttonColors(containerColor = HealthCyan, contentColor = Color.Black),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isLoading) "Generating Report…" else "✦ Generate Report", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }

            if (report != null) {
                HorizontalDivider(color = Color(0x22FFFFFF))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiMiniCard("Fasting Avg", report.fastingAvg?.let { "$it" } ?: "—", "mg/dL", HealthCyan, Modifier.weight(1f))
                    KpiMiniCard("PP Avg", report.ppAvg?.let { "$it" } ?: "—", "mg/dL", HealthAmber, Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiMiniCard("BP Avg", report.bpAvg ?: "—", "mmHg", HealthCoral, Modifier.weight(1f))
                    KpiMiniCard("HbA1c / Target", report.hba1cRange ?: report.targetPct?.let { "$it%" } ?: "—", "${report.entries.size} logs", HealthEmerald, Modifier.weight(1f))
                }
                if (report.narrative.overallSummary.isNotBlank()) {
                    Text(report.narrative.overallSummary, fontSize = 12.5.sp, color = TextPrimary, lineHeight = 18.sp)
                }
                if (report.narrative.improvements.isNotEmpty()) {
                    Text("✓ What Improved:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = HealthEmerald)
                    report.narrative.improvements.forEach { Text("• $it", fontSize = 11.5.sp, color = Color(0xFFCBD5E1)) }
                }
                if (report.narrative.needsAttention.isNotEmpty()) {
                    Text("⚠ Needs Attention:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = HealthAmber)
                    report.narrative.needsAttention.forEach { Text("• $it", fontSize = 11.5.sp, color = Color(0xFFCBD5E1)) }
                }
                if (report.narrative.doctorQuestions.isNotEmpty()) {
                    Text("🩺 Questions for Doctor:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = HealthCyan)
                    report.narrative.doctorQuestions.forEach { Text("• $it", fontSize = 11.5.sp, color = Color(0xFFCBD5E1)) }
                }
                Button(
                    onClick = { onExportPdf(report) },
                    colors = ButtonDefaults.buttonColors(containerColor = HealthAmber, contentColor = Color.Black),
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("📄 Export PDF", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}
