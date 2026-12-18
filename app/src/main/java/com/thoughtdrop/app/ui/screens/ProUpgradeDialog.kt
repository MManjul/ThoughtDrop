package com.thoughtdrop.app.ui.screens

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thoughtdrop.app.ui.theme.TextPrimary
import com.thoughtdrop.app.ui.theme.TextSecondary
import com.thoughtdrop.app.ui.viewmodel.MainViewModel

@Composable
fun ProUpgradeDialog(
    viewModel: MainViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val priceLabel by viewModel.proBillingManager.priceLabel.collectAsState()
    val billingStatus by viewModel.proBillingManager.statusMessage.collectAsState()
    val redeemError by viewModel.proRedeemError.collectAsState()
    var promoCode by remember { mutableStateOf("") }
    var showPromoBox by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0C1712),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("✨ Unlock ThoughtDrop Pro", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "One-time purchase unlocks all Pro intelligence across both Android & Web Studio (synced via your Google account):",
                    fontSize = 12.sp,
                    color = TextSecondary
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0x1810B981),
                    border = BorderStroke(1.dp, Color(0x4410B981)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("🩺 Health Hub — Multi-PDF Lab Analyzer, Ask Health AI + Voice", fontSize = 12.sp, color = TextPrimary)
                        Text("🔐 Encrypted Vault — Add Unlimited Cards, Passwords & Card OCR", fontSize = 12.sp, color = TextPrimary)
                        Text("💸 Bills & Receipts — AI Receipt Parser & Spending Charts", fontSize = 12.sp, color = TextPrimary)
                        Text("📄 Executive PDF Exports & 💾 Full JSON Backups", fontSize = 12.sp, color = TextPrimary)
                    }
                }

                if (!billingStatus.isNullOrBlank()) {
                    Text(billingStatus!!, fontSize = 11.5.sp, color = Color(0xFFFCD34D))
                }

                if (showPromoBox) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = promoCode,
                            onValueChange = { promoCode = it.uppercase() },
                            placeholder = { Text("Enter License / Promo Code", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { viewModel.redeemProPromoCode(promoCode) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981), contentColor = Color.Black),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Apply", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (!redeemError.isNullOrBlank()) {
                        Text(redeemError!!, fontSize = 11.5.sp, color = Color(0xFFFCA5A5))
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(
                            onClick = { viewModel.restoreProPurchase() },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text("Restore Purchase", fontSize = 11.5.sp, color = Color(0xFF93C5FD))
                        }
                        TextButton(
                            onClick = { showPromoBox = true },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text("Have a Promo Code?", fontSize = 11.5.sp, color = Color(0xFF6EE7B7))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (activity != null) {
                        viewModel.launchProPurchase(activity)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B), contentColor = Color.Black),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Unlock ${priceLabel ?: "Pro"}", fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Maybe Later", color = TextSecondary)
            }
        }
    )
}
