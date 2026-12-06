package com.thoughtdrop.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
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

private fun buildDoctorCallBrief(entries: List<HealthEntryEntity>): String {
    val sugars = entries.filter { it.sugarMgDl != null }.take(7)
    val bps = entries.filter { it.systolic != null && it.diastolic != null }.take(5)
    val hba1c = entries.firstOrNull { it.hba1c != null }
    val rx = entries.firstOrNull { it.getMedicines().isNotEmpty() }

    return buildString {
        appendLine("🩺 THOUGHTDROP HEALTH SUMMARY (Doctor Brief)")
        appendLine()
        if (sugars.isNotEmpty()) {
            val avg = sugars.mapNotNull { it.sugarMgDl }.average().toInt()
            appendLine("🩸 Recent Blood Sugar (Last ${sugars.size}, Avg $avg mg/dL):")
            sugars.forEach { s ->
                appendLine("  • ${s.dateStr} (${s.sugarContext ?: "Check"}): ${s.sugarMgDl} mg/dL")
            }
            appendLine()
        }
        if (bps.isNotEmpty()) {
            appendLine("💓 Recent Blood Pressure:")
            bps.forEach { b ->
                val pulsePart = if (b.pulse != null) " (Pulse ${b.pulse})" else ""
                appendLine("  • ${b.dateStr}: ${b.systolic}/${b.diastolic} mmHg$pulsePart")
            }
            appendLine()
        }
        if (hba1c != null) {
            appendLine("🧪 Latest HbA1c: ${hba1c.hba1c}% (${hba1c.dateStr})")
            appendLine()
        }
        if (rx != null) {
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
    draft: HealthEntryEntity?,
    errorMsg: String?,
    accentAmber: Color
) {
    item(key = "health_header_and_controls") {
        val context = LocalContext.current
        var quickText by remember { mutableStateOf("") }
        var pickedFileBytes by remember { mutableStateOf<ByteArray?>(null) }
        var pickedMime by remember { mutableStateOf<String?>(null) }
        var pickedName by remember { mutableStateOf<String?>(null) }

        val docPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->
            if (uri != null) {
                try {
                    val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null && bytes.isNotEmpty()) {
                        pickedFileBytes = bytes
                        pickedMime = mime
                        pickedName = uri.lastPathSegment?.substringAfterLast('/') ?: "Health Report"
                    }
                } catch (e: Exception) {
                    Toast.makeText(context, "Could not read file: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Top Title + Share Doctor Brief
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
                        Text(
                            text = "🩺 Health Vitals",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimary
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0x3338BDF8),
                            border = BorderStroke(1.dp, Color(0x6638BDF8))
                        ) {
                            Text(
                                text = "PRO",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF7DD3FC),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "Glucometer, BP, Lab PDFs & Rx charts",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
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
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, tint = Color.Black, modifier = Modifier.size(15.dp))
                        Text("Doctor Brief", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                    }
                }
            }

            // Capture Card (Photo/PDF + Quick Reading)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CardGlass,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = quickText,
                        onValueChange = { quickText = it },
                        placeholder = {
                            Text("Type e.g. \"Fasting sugar 114\" or \"BP 122/78\"", fontSize = 12.5.sp, color = TextSecondary)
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

                    if (pickedName != null) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0x2610B981),
                            border = BorderStroke(1.dp, Color(0x5510B981))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("📄 $pickedName", fontSize = 11.5.sp, color = Color(0xFF6EE7B7), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "✕",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF6EE7B7),
                                    modifier = Modifier.clickable {
                                        pickedFileBytes = null
                                        pickedMime = null
                                        pickedName = null
                                    }
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { docPicker.launch(arrayOf("image/*", "application/pdf")) },
                            border = BorderStroke(1.dp, Color(0x5538BDF8)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFBAE6FD)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Photo / PDF", fontSize = 12.sp, maxLines = 1)
                        }

                        Button(
                            onClick = {
                                if (pickedFileBytes == null && quickText.isBlank()) {
                                    Toast.makeText(context, "Add a photo/PDF or type a reading first.", Toast.LENGTH_SHORT).show()
                                } else {
                                    val preview = pickedFileBytes?.let { makeCompressedPreview(it, pickedMime) }
                                    viewModel.analyzeHealthInput(
                                        bytes = pickedFileBytes,
                                        mimeType = pickedMime,
                                        textInput = quickText.trim(),
                                        attachmentPreview = preview,
                                        attachmentName = pickedName
                                    )
                                    quickText = ""
                                    pickedFileBytes = null
                                    pickedMime = null
                                    pickedName = null
                                }
                            },
                            enabled = !isAnalyzing,
                            colors = ButtonDefaults.buttonColors(containerColor = HealthEmerald, contentColor = Color.Black),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isAnalyzing) "Analyzing…" else "✦ Analyze & Log", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (!errorMsg.isNullOrBlank()) {
                        Text(errorMsg, fontSize = 12.sp, color = Color(0xFFFCA5A5))
                    }
                }
            }

            // Editable AI Draft Review Card
            if (draft != null) {
                HealthDraftReviewCard(
                    draft = draft,
                    onSave = { viewModel.saveHealthDraft(it) },
                    onCancel = { viewModel.clearHealthDraft() }
                )
            }
        }
    }

    // At-a-Glance KPI Grid + Native Canvas Charts
    item(key = "health_kpis_and_charts") {
        var chartRange by remember { mutableStateOf("30D") } // 7D, 30D, ALL
        val latestSugar = entries.firstOrNull { it.sugarMgDl != null }
        val latestBp = entries.firstOrNull { it.systolic != null && it.diastolic != null }
        val latestHba1c = entries.firstOrNull { it.hba1c != null }
        val latestRx = entries.firstOrNull { it.getMedicines().isNotEmpty() }

        val cutoff = when (chartRange) {
            "7D" -> System.currentTimeMillis() - 7L * 86400000L
            "30D" -> System.currentTimeMillis() - 30L * 86400000L
            else -> 0L
        }
        val ranged = entries.filter { it.recordedAt >= cutoff }.sortedBy { it.recordedAt }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                KpiMiniCard(
                    title = "🩸 Blood Sugar",
                    value = latestSugar?.sugarMgDl?.let { "$it mg/dL" } ?: "—",
                    meta = latestSugar?.let { "${it.sugarContext ?: "Check"} · ${it.dateStr}" } ?: "No checks",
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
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

            // Chart Range Switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("📈 Visual Vitals Trends", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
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

            // Blood Sugar Canvas Chart
            SugarTrendCanvasCard(ranged.filter { it.sugarMgDl != null })

            // Blood Pressure Canvas Chart
            BpTrendCanvasCard(ranged.filter { it.systolic != null && it.diastolic != null })
        }
    }

    // Timeline Header + Entries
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
                    text = "No health entries yet. Upload a glucometer photo, BP monitor photo, lab PDF, or type a quick reading above.",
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
            Text(value, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary, maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                Text(meta, fontSize = 11.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SugarTrendCanvasCard(points: List<HealthEntryEntity>) {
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
                Text("🩸 Blood Sugar (mg/dL)", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendDot("Fasting", HealthCyan)
                    LegendDot("Post-Meal", HealthAmber)
                }
            }
            Spacer(Modifier.height(10.dp))
            if (points.isEmpty()) {
                Text(
                    "No blood sugar readings in this range.",
                    fontSize = 12.sp,
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                ) {
                    val vals = points.mapNotNull { it.sugarMgDl?.toFloat() }
                    val minV = min(60f, vals.minOrNull() ?: 60f) - 10f
                    val maxV = max(180f, vals.maxOrNull() ?: 180f) + 15f
                    val padH = 18f
                    val padV = 16f
                    val plotW = size.width - padH * 2
                    val plotH = size.height - padV * 2

                    fun yOf(v: Float) = padV + plotH - ((v - minV) / (maxV - minV)) * plotH
                    fun xOf(i: Int) = if (points.size == 1) padH + plotW / 2f else padH + (i.toFloat() / (points.size - 1)) * plotW

                    // Shaded target zone 70..140
                    val topY = yOf(min(maxV, 140f))
                    val botY = yOf(max(minV, 70f))
                    drawRoundRect(
                        color = Color(0x1E10B981),
                        topLeft = Offset(padH, topY),
                        size = Size(plotW, max(4f, botY - topY)),
                        cornerRadius = CornerRadius(8f, 8f)
                    )

                    val path = Path()
                    val fillPath = Path()
                    points.forEachIndexed { idx, p ->
                        val x = xOf(idx)
                        val y = yOf((p.sugarMgDl ?: 100).toFloat())
                        if (idx == 0) {
                            path.moveTo(x, y)
                            fillPath.moveTo(x, padV + plotH)
                            fillPath.lineTo(x, y)
                        } else {
                            path.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }
                    if (points.size > 1) {
                        fillPath.lineTo(xOf(points.lastIndex), padV + plotH)
                        fillPath.close()
                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(listOf(Color(0x4438BDF8), Color.Transparent))
                        )
                        drawPath(
                            path = path,
                            color = HealthCyan,
                            style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }

                    points.forEachIndexed { idx, p ->
                        val x = xOf(idx)
                        val y = yOf((p.sugarMgDl ?: 100).toFloat())
                        val isPost = (p.sugarContext ?: "").contains("post", ignoreCase = true)
                        drawCircle(color = Color(0xFF0F172A), radius = 11f, center = Offset(x, y))
                        drawCircle(color = if (isPost) HealthAmber else HealthCyan, radius = 7.5f, center = Offset(x, y))
                    }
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
                Text(
                    "No blood pressure readings in this range.",
                    fontSize = 12.sp,
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                ) {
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
private fun HealthDraftReviewCard(
    draft: HealthEntryEntity,
    onSave: (HealthEntryEntity) -> Unit,
    onCancel: () -> Unit
) {
    var title by remember(draft.id) { mutableStateOf(draft.title) }
    var sugarStr by remember(draft.id) { mutableStateOf(draft.sugarMgDl?.toString() ?: "") }
    var sysStr by remember(draft.id) { mutableStateOf(draft.systolic?.toString() ?: "") }
    var diaStr by remember(draft.id) { mutableStateOf(draft.diastolic?.toString() ?: "") }
    var summary by remember(draft.id) { mutableStateOf(draft.summary) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xDD10201C),
        border = BorderStroke(1.5.dp, HealthEmerald),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("✦ AI Preview — Verify & Save", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF6EE7B7))
                Text("✕", fontSize = 15.sp, color = TextSecondary, modifier = Modifier.clickable { onCancel() })
            }
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Title", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = sugarStr,
                    onValueChange = { sugarStr = it },
                    label = { Text("Sugar mg/dL", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = sysStr,
                    onValueChange = { sysStr = it },
                    label = { Text("Sys BP", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = diaStr,
                    onValueChange = { diaStr = it },
                    label = { Text("Dia BP", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            OutlinedTextField(
                value = summary,
                onValueChange = { summary = it },
                label = { Text("Summary", fontSize = 11.sp) },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    onSave(
                        draft.copy(
                            title = title.ifBlank { draft.title },
                            sugarMgDl = sugarStr.toIntOrNull(),
                            systolic = sysStr.toIntOrNull(),
                            diastolic = diaStr.toIntOrNull(),
                            summary = summary
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = HealthEmerald, contentColor = Color.Black),
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("✓ Save to Health History", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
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

            // Metric Chips
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                entry.sugarMgDl?.let {
                    MetricChip("🩸 $it mg/dL (${entry.sugarContext ?: "Sugar"})", HealthCyan)
                }
                if (entry.systolic != null && entry.diastolic != null) {
                    MetricChip("💓 ${entry.systolic}/${entry.diastolic} mmHg", HealthCoral)
                }
                entry.hba1c?.let {
                    MetricChip("🧪 HbA1c $it%", HealthAmber)
                }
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
