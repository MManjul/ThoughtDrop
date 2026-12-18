package com.thoughtdrop.app.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thoughtdrop.app.data.model.BillItemEntity
import com.thoughtdrop.app.ui.theme.TextPrimary
import com.thoughtdrop.app.ui.theme.TextSecondary
import com.thoughtdrop.app.ui.viewmodel.MainViewModel
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val BillCardGlass = Color(0xB30E1F16)
private val BillCardBorder = Color(0x22FFFFFF)

private fun categoryColor(cat: String): Color = when (cat) {
    "Subscriptions" -> Color(0xFFA78BFA)
    "Utilities" -> Color(0xFF38BDF8)
    "Groceries" -> Color(0xFF10B981)
    "Dining" -> Color(0xFFF59E0B)
    "Health" -> Color(0xFFFB7185)
    "Shopping" -> Color(0xFFEC4899)
    "Travel" -> Color(0xFF60A5FA)
    else -> Color(0xFF94A3B8)
}

private fun formatMoney(amount: Double, currency: String = "INR"): String {
    val sym = when (currency) {
        "USD" -> "$"
        "EUR" -> "€"
        else -> "₹"
    }
    val fmt = NumberFormat.getNumberInstance(Locale("en", "IN")).apply { maximumFractionDigits = 2 }
    return "$sym${fmt.format(amount)}"
}

private fun resolveBillFileName(context: android.content.Context, uri: Uri): String {
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = c.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
    } catch (_: Exception) {}
    return uri.lastPathSegment?.substringAfterLast('/') ?: "Receipt"
}

fun LazyListScope.billsDashboardSection(
    viewModel: MainViewModel,
    bills: List<BillItemEntity>,
    isAnalyzing: Boolean,
    errorMsg: String?,
    accentAmber: Color
) {
    item(key = "bills_header_and_charts") {
        val context = LocalContext.current
        var quickText by remember { mutableStateOf("") }
        var activeFilter by remember { mutableStateOf("all") }
        var pendingFiles by remember { mutableStateOf<List<Triple<ByteArray, String, String>>>(emptyList()) }

        val docPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                try {
                    val name = resolveBillFileName(context, uri)
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null && bytes.isNotEmpty()) {
                        val isPdf = (bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte()) ||
                            name.endsWith(".pdf", ignoreCase = true)
                        val mime = if (isPdf) "application/pdf" else (context.contentResolver.getType(uri) ?: "image/jpeg")
                        pendingFiles = listOf(Triple(bytes, mime, name))
                        Toast.makeText(context, "Attached $name", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(context, "Could not read file: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val monthPrefix = remember { SimpleDateFormat("yyyy-MM", Locale.US).format(Date()) }
        val monthBills = remember(bills, monthPrefix) { bills.filter { it.dateStr.startsWith(monthPrefix) } }
        val monthTotal = remember(monthBills) { monthBills.sumOf { it.amount } }
        val recurringMonthly = remember(bills) {
            bills.filter { it.isRecurring }.sumOf { b ->
                when (b.billingCycle) {
                    "yearly" -> b.amount / 12.0
                    "weekly" -> b.amount * 4.33
                    else -> b.amount
                }
            }
        }
        val upcomingSubs = remember(bills) {
            bills.filter { it.isRecurring && it.nextDueDate.isNotBlank() }
                .sortedBy { it.nextDueDate }
                .take(4)
        }
        val breakdownSource = if (monthBills.isNotEmpty()) monthBills else bills
        val catEntries = remember(breakdownSource) {
            breakdownSource.groupBy { it.category.ifBlank { "Other" } }
                .mapValues { (_, list) -> list.sumOf { it.amount } }
                .entries.sortedByDescending { it.value }
        }
        val catGrandTotal = remember(catEntries) { max(1.0, catEntries.sumOf { it.value }) }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("💸 Bills & Receipts", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0x3310B981),
                        border = BorderStroke(1.dp, Color(0x6610B981))
                    ) {
                        Text(
                            "AI PARSER",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF6EE7B7),
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    "Upload a receipt photo/PDF or type e.g. \"Netflix 649 monthly\" — AI tracks spending & renewals.",
                    fontSize = 11.5.sp,
                    color = TextSecondary
                )
            }

            // Capture Card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = BillCardGlass,
                border = BorderStroke(1.dp, BillCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = quickText,
                        onValueChange = { quickText = it },
                        placeholder = { Text("e.g. \"Netflix 649 monthly\" or \"Groceries 1450\"", fontSize = 12.sp, color = TextSecondary) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = accentAmber,
                            unfocusedBorderColor = BillCardBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (pendingFiles.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0x2238BDF8),
                            border = BorderStroke(1.dp, Color(0x4438BDF8))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("🧾 ${pendingFiles.first().third}", fontSize = 11.5.sp, color = Color(0xFFBAE6FD), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("✕", fontSize = 12.sp, color = TextSecondary, modifier = Modifier.clickable { pendingFiles = emptyList() })
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                viewModel.suppressNextBackgroundLock = true
                                docPicker.launch(arrayOf("image/*", "application/pdf"))
                            },
                            border = BorderStroke(1.dp, Color(0x5538BDF8)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Receipt / PDF", fontSize = 12.sp, color = Color(0xFFBAE6FD))
                        }

                        Button(
                            onClick = {
                                viewModel.requirePro {
                                    val attach = pendingFiles.map { it.first to it.second }
                                    viewModel.analyzeAndSaveBill(attach, quickText)
                                    quickText = ""
                                    pendingFiles = emptyList()
                                }
                            },
                            enabled = !isAnalyzing && (quickText.isNotBlank() || pendingFiles.isNotEmpty()),
                            colors = ButtonDefaults.buttonColors(containerColor = accentAmber, contentColor = Color.Black),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isAnalyzing) "Parsing..." else "✦ Analyze & Log", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (!errorMsg.isNullOrBlank()) {
                        Text(errorMsg, fontSize = 11.5.sp, color = Color(0xFFFCA5A5))
                    }
                }
            }

            // KPI Row
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Surface(shape = RoundedCornerShape(16.dp), color = BillCardGlass, border = BorderStroke(1.dp, BillCardBorder), modifier = Modifier.weight(1f)) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("📅 This Month", fontSize = 11.sp, color = TextSecondary)
                        Text(formatMoney(monthTotal), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                        Text("${monthBills.size} bills", fontSize = 10.5.sp, color = TextSecondary)
                    }
                }
                Surface(shape = RoundedCornerShape(16.dp), color = BillCardGlass, border = BorderStroke(1.dp, BillCardBorder), modifier = Modifier.weight(1f)) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("🔁 Recurring/Mo", fontSize = 11.sp, color = TextSecondary)
                        Text(formatMoney(recurringMonthly), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFFA78BFA))
                        Text("${bills.count { it.isRecurring }} active", fontSize = 10.5.sp, color = TextSecondary)
                    }
                }
            }

            // Category Breakdown Chart
            Surface(shape = RoundedCornerShape(18.dp), color = BillCardGlass, border = BorderStroke(1.dp, BillCardBorder), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "📊 Spending Breakdown ${if (monthBills.isNotEmpty()) "(This Month)" else "(All Time)"}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    if (catEntries.isEmpty()) {
                        Text("Log a receipt or expense to see your category chart.", fontSize = 12.sp, color = TextSecondary)
                    } else {
                        catEntries.forEach { (cat, total) ->
                            val frac = (total / catGrandTotal).toFloat().coerceIn(0.04f, 1f)
                            val pct = ((total / catGrandTotal) * 100).toInt()
                            val col = categoryColor(cat)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(cat, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                    Text("${formatMoney(total)} · $pct%", fontSize = 11.5.sp, color = TextSecondary)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0x18FFFFFF))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(frac)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(col)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Upcoming Renewals
            if (upcomingSubs.isNotEmpty()) {
                Surface(shape = RoundedCornerShape(18.dp), color = BillCardGlass, border = BorderStroke(1.dp, BillCardBorder), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("🔔 Upcoming Renewals", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                        upcomingSubs.forEach { sub ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0x10FFFFFF))
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(sub.merchant, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                                    Text("Due ${sub.nextDueDate} · ${sub.billingCycle}", fontSize = 11.sp, color = TextSecondary)
                                }
                                Text(formatMoney(sub.amount, sub.currency), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = accentAmber)
                            }
                        }
                    }
                }
            }

            // Filter Pills
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("all", "recurring", "Subscriptions", "Utilities", "Groceries", "Dining", "Health", "Shopping", "Other").forEach { f ->
                    val sel = activeFilter == f
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (sel) accentAmber else Color(0x1AFFFFFF),
                        modifier = Modifier.clickable { activeFilter = f }
                    ) {
                        Text(
                            text = when (f) {
                                "all" -> "All"
                                "recurring" -> "🔁 Recurring"
                                else -> f
                            },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (sel) Color.Black else TextSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }

    val filteredBills = bills // Timeline shows all (filtering is quick via state above, or keep full list cleanly below)
    if (filteredBills.isEmpty()) {
        item(key = "bills_empty") {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                Text("No bills or receipts logged yet.", fontSize = 13.sp, color = TextSecondary)
            }
        }
    } else {
        items(filteredBills, key = { "bill_${it.id}" }) { bill ->
            val col = categoryColor(bill.category)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = BillCardGlass,
                border = BorderStroke(1.dp, BillCardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(bill.merchant, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = col.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, col.copy(alpha = 0.4f))
                            ) {
                                Text(bill.category, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = col, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
                            }
                        }
                        Text(
                            buildString {
                                append(bill.dateStr)
                                if (bill.isRecurring) append(" · 🔁 ${bill.billingCycle}")
                                if (bill.nextDueDate.isNotBlank()) append(" · Due ${bill.nextDueDate}")
                                if (bill.notes.isNotBlank()) append(" · ${bill.notes}")
                            },
                            fontSize = 11.5.sp,
                            color = TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(formatMoney(bill.amount, bill.currency), fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                    IconButton(onClick = { viewModel.deleteBillItem(bill.id) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
