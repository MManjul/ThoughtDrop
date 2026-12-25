package com.thoughtdrop.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.thoughtdrop.app.ui.util.CardOcrUtils
import java.io.File
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thoughtdrop.app.data.crypto.VaultCrypto
import com.thoughtdrop.app.data.model.VaultCardSecret
import com.thoughtdrop.app.data.model.VaultItemEntity
import com.thoughtdrop.app.data.model.VaultPasswordSecret
import com.thoughtdrop.app.ui.theme.TextPrimary
import com.thoughtdrop.app.ui.theme.TextSecondary
import com.thoughtdrop.app.ui.viewmodel.MainViewModel

private fun cardGradient(theme: String): Brush = when (theme) {
    "sapphire" -> Brush.linearGradient(listOf(Color(0xD91E3A8A), Color(0xEB0F172A)))
    "crimson" -> Brush.linearGradient(listOf(Color(0xD9881337), Color(0xEB0F172A)))
    "amber" -> Brush.linearGradient(listOf(Color(0xD992400E), Color(0xEB0F172A)))
    "obsidian" -> Brush.linearGradient(listOf(Color(0xEB1E293B), Color(0xF5090D16)))
    else -> Brush.linearGradient(listOf(Color(0xD9064E3B), Color(0xEB0F172A)))
}

private fun formatDigits(num: String): String {
    return num.replace(Regex("\\s+"), "").chunked(4).joinToString(" ")
}

private fun copyToClipboard(context: Context, label: String, value: String) {
    if (value.isBlank()) return
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val clip = ClipData.newPlainText(label, value).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
    }
    cm?.setPrimaryClip(clip)
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}

fun LazyListScope.vaultDashboardSection(
    viewModel: MainViewModel,
    itemsList: List<VaultItemEntity>,
    isUnlocked: Boolean,
    secondsLeft: Int,
    pinError: String?,
    revealedItemId: String?,
    showPinDialog: Boolean,
    decryptedCards: Map<String, VaultCardSecret>,
    decryptedPasswords: Map<String, VaultPasswordSecret>,
    accentAmber: Color
) {
    item(key = "vault_header_and_controls") {
        val context = LocalContext.current
        var activeTab by remember { mutableStateOf("all") } // all, card, password
        var showAddDialog by remember { mutableStateOf(false) }
        var addType by remember { mutableStateOf("card") }

        // Enable FLAG_SECURE while Vault is unlocked so screenshots/recents cannot capture secrets
        DisposableEffect(isUnlocked) {
            val activity = context as? Activity
            if (isUnlocked) {
                activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            onDispose {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }

        fun requireUnlocked(action: () -> Unit) {
            viewModel.requestVaultUnlock(action)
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
                        Text("🔐 Encrypted Vault", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (isUnlocked) Color(0x3310B981) else Color(0x33F59E0B),
                            border = BorderStroke(1.dp, if (isUnlocked) Color(0x6610B981) else Color(0x66F59E0B))
                        ) {
                            Text(
                                text = if (isUnlocked) "OPEN · ${secondsLeft}s" else "AES-256 LOCKED",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isUnlocked) Color(0xFF6EE7B7) else Color(0xFFFCD34D),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text("Masked until PIN unlocked · Zero AI exposure", fontSize = 11.5.sp, color = TextSecondary)
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isUnlocked) Color(0x28EF4444) else Color(0x2838BDF8),
                    border = BorderStroke(1.dp, if (isUnlocked) Color(0x66EF4444) else Color(0x6638BDF8)),
                    modifier = Modifier.clickable {
                        if (isUnlocked) viewModel.lockVaultNow()
                        else viewModel.requestVaultUnlock {}
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            if (isUnlocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                            contentDescription = null,
                            tint = if (isUnlocked) Color(0xFFFCA5A5) else Color(0xFFBAE6FD),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            if (isUnlocked) "Lock" else "Unlock",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isUnlocked) Color(0xFFFCA5A5) else Color(0xFFBAE6FD)
                        )
                    }
                }
            }

            // Action Buttons (+ Add Card / + Add Password)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        viewModel.requirePro {
                            requireUnlocked {
                                addType = "card"
                                showAddDialog = true
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accentAmber, contentColor = Color.Black),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("+ Add Card", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        viewModel.requirePro {
                            requireUnlocked {
                                addType = "password"
                                showAddDialog = true
                            }
                        }
                    },
                    border = BorderStroke(1.dp, Color(0x6638BDF8)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFBAE6FD)),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("+ Add Password", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Sub-filter Pills
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "all" to "All (${itemsList.size})",
                    "card" to "💳 Cards (${itemsList.count { it.itemType == "card" }})",
                    "password" to "🔑 Passwords (${itemsList.count { it.itemType == "password" }})"
                ).forEach { (key, label) ->
                    val sel = activeTab == key
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (sel) accentAmber else Color(0xFF121418),
                        border = BorderStroke(1.dp, if (sel) accentAmber else Color(0xFF262930)),
                        modifier = Modifier.clickable { activeTab = key }
                    ) {
                        Text(
                            label,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (sel) Color.Black else TextSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        if (showPinDialog) {
            VaultPinDialog(
                isSetup = !viewModel.isVaultPinConfigured(),
                hasRecovery = viewModel.hasVaultRecoveryCode(),
                errorMsg = pinError,
                onSubmit = { pin, confirmPin ->
                    val onSuccess = {
                        viewModel.runPendingVaultAction()
                    }
                    if (!viewModel.isVaultPinConfigured()) {
                        viewModel.setupVaultPin(pin, confirmPin, onSuccess)
                    } else {
                        viewModel.unlockVaultWithPin(pin, onSuccess)
                    }
                },
                onRecover = { code, newPin ->
                    viewModel.recoverVaultWithCode(code, newPin) {
                        viewModel.runPendingVaultAction()
                    }
                },
                onDismiss = {
                    viewModel.dismissVaultPinDialog()
                }
            )
        }

        val generatedRecoveryCode by viewModel.generatedRecoveryCode.collectAsState()
        if (!generatedRecoveryCode.isNullOrBlank()) {
            VaultRecoveryCodeDialog(
                code = generatedRecoveryCode!!,
                onCopy = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Vault Recovery Code", generatedRecoveryCode))
                    Toast.makeText(context, "Recovery code copied!", Toast.LENGTH_SHORT).show()
                },
                onDismiss = { viewModel.dismissGeneratedRecoveryCode() }
            )
        }

        if (showAddDialog) {
            AddVaultItemDialog(
                itemType = addType,
                onBeforeExternalPicker = { viewModel.suppressNextBackgroundLock = true },
                onSaveCard = { label, net, theme, secret ->
                    viewModel.saveEncryptedCard(label, net, theme, secret)
                    showAddDialog = false
                },
                onSavePassword = { label, secret ->
                    viewModel.saveEncryptedPassword(label, secret)
                    showAddDialog = false
                },
                onDismiss = { showAddDialog = false }
            )
        }

        // Store filter in Tag? Better: render items below via itemsList directly or remember filter in ViewModel!
    }

    if (itemsList.isEmpty()) {
        item(key = "vault_empty") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF121418),
                border = BorderStroke(1.dp, Color(0xFF262930)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "No cards or passwords saved yet. Tap + Add Card or + Add Password above.",
                    fontSize = 12.5.sp,
                    color = TextSecondary,
                    modifier = Modifier.padding(20.dp)
                )
            }
        }
    } else {
        items(itemsList, key = { "vault_${it.id}" }) { item ->
            val context = LocalContext.current
            val isRevealed = isUnlocked && revealedItemId == item.id
            if (item.itemType == "card") {
                VaultBankCardItem(
                    item = item,
                    secret = if (isRevealed) decryptedCards[item.id] else null,
                    isRevealed = isRevealed,
                    onToggleReveal = {
                        viewModel.requestVaultUnlock { viewModel.toggleRevealVaultItem(item.id) }
                    },
                    onCopyField = { fieldLabel, selector ->
                        viewModel.requestVaultUnlock {
                            val sec = viewModel.decryptedCards.value[item.id]
                            val value = selector(sec)
                            if (!value.isNullOrBlank()) copyToClipboard(context, fieldLabel, value)
                            else Toast.makeText(context, "$fieldLabel is empty", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onCopyAll = {
                        viewModel.requestVaultUnlock {
                            val sec = viewModel.decryptedCards.value[item.id]
                            if (sec != null) {
                                val allText = listOfNotNull(
                                    "${item.label} (${item.subtitle.ifBlank { "Card" }})",
                                    sec.cardNumber.takeIf { it.isNotBlank() }?.let { "Card: ${formatDigits(it)}" },
                                    sec.expiry.takeIf { it.isNotBlank() }?.let { "Expiry: $it" },
                                    sec.cvv.takeIf { it.isNotBlank() }?.let { "CVV: $it" },
                                    sec.cardPin.takeIf { it.isNotBlank() }?.let { "PIN: $it" },
                                    sec.cardHolder.takeIf { it.isNotBlank() }?.let { "Holder: $it" },
                                    sec.notes.takeIf { it.isNotBlank() }?.let { "Notes: $it" }
                                ).joinToString("\n")
                                copyToClipboard(context, "All Card Details", allText)
                            }
                        }
                    },
                    onDelete = { viewModel.deleteVaultItem(item.id) }
                )
            } else {
                VaultPasswordCardItem(
                    item = item,
                    secret = if (isRevealed) decryptedPasswords[item.id] else null,
                    isRevealed = isRevealed,
                    onToggleReveal = {
                        viewModel.requestVaultUnlock { viewModel.toggleRevealVaultItem(item.id) }
                    },
                    onCopyField = { fieldLabel, selector ->
                        viewModel.requestVaultUnlock {
                            val sec = viewModel.decryptedPasswords.value[item.id]
                            val value = selector(sec)
                            if (!value.isNullOrBlank()) copyToClipboard(context, fieldLabel, value)
                            else Toast.makeText(context, "$fieldLabel is empty", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onCopyAll = {
                        viewModel.requestVaultUnlock {
                            val sec = viewModel.decryptedPasswords.value[item.id]
                            if (sec != null) {
                                val allText = listOfNotNull(
                                    item.label,
                                    sec.username.takeIf { it.isNotBlank() }?.let { "User: $it" },
                                    sec.password.takeIf { it.isNotBlank() }?.let { "Password: $it" },
                                    sec.url.takeIf { it.isNotBlank() }?.let { "URL: $it" },
                                    sec.notes.takeIf { it.isNotBlank() }?.let { "Notes: $it" }
                                ).joinToString("\n")
                                copyToClipboard(context, "All Login Details", allText)
                            }
                        }
                    },
                    onDelete = { viewModel.deleteVaultItem(item.id) }
                )
            }
        }
    }
}

@Composable
private fun VaultBankCardItem(
    item: VaultItemEntity,
    secret: VaultCardSecret?,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    onCopyField: (String, (VaultCardSecret?) -> String?) -> Unit,
    onCopyAll: () -> Unit,
    onDelete: () -> Unit
) {
    val masked = "••••  ••••  ••••  ${item.last4.ifBlank { "••••" }}"
    val displayNumber = if (isRevealed && secret != null && secret.cardNumber.isNotBlank()) {
        formatDigits(secret.cardNumber)
    } else masked

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(cardGradient(item.accentColor), RoundedCornerShape(20.dp))
            .padding(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text(item.label, fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    Text(item.subtitle.ifBlank { "Card" }, fontSize = 11.5.sp, color = Color(0xB3FFFFFF))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onToggleReveal, modifier = Modifier.size(30.dp)) {
                        Icon(
                            if (isRevealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (isRevealed) "Hide" else "Reveal",
                            tint = Color.White,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = Color(0xB3FFFFFF), modifier = Modifier.size(17.dp))
                    }
                }
            }

            Text(
                text = displayNumber,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.4.sp,
                color = Color.White
            )

            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    Text("EXPIRY", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color(0x88FFFFFF))
                    Text(if (isRevealed && secret != null && secret.expiry.isNotBlank()) secret.expiry else "••/••", fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Column {
                    Text("CVV", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color(0x88FFFFFF))
                    Text(if (isRevealed && secret != null && secret.cvv.isNotBlank()) secret.cvv else "•••", fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Column {
                    Text("PIN", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color(0x88FFFFFF))
                    Text(if (isRevealed && secret != null && secret.cardPin.isNotBlank()) secret.cardPin else "••••", fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (isRevealed && secret != null && secret.cardHolder.isNotBlank()) secret.cardHolder.uppercase() else "••••••••••",
                    fontSize = 11.sp,
                    color = Color(0xB3FFFFFF)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SmallCopyChip("📋 Number") { onCopyField("Card Number") { it?.cardNumber } }
                    SmallCopyChip("📋 Exp") { onCopyField("Expiry") { it?.expiry } }
                    SmallCopyChip("📋 CVV") { onCopyField("CVV") { it?.cvv } }
                    SmallCopyChip("📋 PIN") { onCopyField("PIN") { it?.cardPin } }
                    SmallCopyChip("📋 Copy All", highlight = true, onClick = onCopyAll)
                }
            }
        }
    }
}

@Composable
private fun VaultPasswordCardItem(
    item: VaultItemEntity,
    secret: VaultPasswordSecret?,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    onCopyField: (String, (VaultPasswordSecret?) -> String?) -> Unit,
    onCopyAll: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xC70F171C),
        border = BorderStroke(1.dp, Color(0x22FFFFFF)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("🔑 ${item.label}", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                    Text(item.subtitle.ifBlank { "Account" }, fontSize = 11.5.sp, color = TextSecondary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(onClick = onToggleReveal, modifier = Modifier.size(28.dp)) {
                        Icon(
                            if (isRevealed) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (isRevealed) "Hide" else "Reveal",
                            tint = TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }

            Surface(shape = RoundedCornerShape(10.dp), color = Color(0x44000000), border = BorderStroke(1.dp, Color(0x14FFFFFF))) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                    Text("PASSWORD", fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = TextSecondary)
                    Text(
                        text = if (isRevealed && secret != null && secret.password.isNotBlank()) secret.password else "••••••••••••",
                        fontSize = 13.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextPrimary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SmallCopyChip("📋 User") { onCopyField("Username") { it?.username ?: item.subtitle } }
                Spacer(Modifier.width(6.dp))
                SmallCopyChip("📋 Pass") { onCopyField("Password") { it?.password } }
                Spacer(Modifier.width(6.dp))
                SmallCopyChip("📋 URL") { onCopyField("URL") { it?.url } }
                Spacer(Modifier.width(6.dp))
                SmallCopyChip("📋 Copy All", highlight = true, onClick = onCopyAll)
            }
        }
    }
}

@Composable
private fun SmallCopyChip(text: String, highlight: Boolean = false, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (highlight) Color(0x3810B981) else Color(0x22FFFFFF),
        border = BorderStroke(1.dp, if (highlight) Color(0x8810B981) else Color(0x33FFFFFF)),
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (highlight) Color(0xFF6EE7B7) else Color.White,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun VaultPinDialog(
    isSetup: Boolean,
    hasRecovery: Boolean,
    errorMsg: String?,
    onSubmit: (String, String) -> Unit,
    onRecover: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var recoveryMode by remember { mutableStateOf(false) }
    var recoveryCode by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F1815),
        title = {
            Text(
                when {
                    recoveryMode -> "🔑 Recover Vault with Code"
                    isSetup -> "🔐 Set Your Vault PIN"
                    else -> "🔐 Enter Vault PIN"
                },
                color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (recoveryMode) {
                    Text(
                        "Enter your one-time Recovery Code (e.g. TD-XXXX-XXXX-XXXX) and choose a new 4–6 digit PIN.",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = recoveryCode,
                        onValueChange = { recoveryCode = it.uppercase() },
                        label = { Text("Recovery Code") },
                        placeholder = { Text("TD-XXXX-XXXX-XXXX") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) pin = it },
                        label = { Text("New 4–6 digit PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        if (isSetup) "Create a 4–6 digit PIN to encrypt your cards & passwords with AES-256-GCM. You will also get a one-time Recovery Code."
                        else "Enter your 4–6 digit Vault PIN to reveal sensitive details for 60 seconds.",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) pin = it },
                        label = { Text("4–6 digit PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isSetup) {
                        OutlinedTextField(
                            value = confirmPin,
                            onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) confirmPin = it },
                            label = { Text("Confirm PIN") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else if (hasRecovery) {
                        TextButton(
                            onClick = { recoveryMode = true; pin = "" },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text("Forgot PIN? Use Recovery Code", fontSize = 12.sp, color = Color(0xFF93C5FD))
                        }
                    }
                }
                if (!errorMsg.isNullOrBlank()) {
                    Text(errorMsg, fontSize = 12.sp, color = Color(0xFFFCA5A5))
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (recoveryMode) onRecover(recoveryCode, pin) else onSubmit(pin, confirmPin)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B), contentColor = Color.Black)
            ) {
                Text(
                    when {
                        recoveryMode -> "Reset PIN & Unlock"
                        isSetup -> "Set PIN"
                        else -> "Unlock"
                    },
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (recoveryMode) recoveryMode = false else onDismiss()
            }) { Text(if (recoveryMode) "Back" else "Cancel", color = TextSecondary) }
        }
    )
}

@Composable
private fun VaultRecoveryCodeDialog(
    code: String,
    onCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F1815),
        title = {
            Text("🔑 Save Your Vault Recovery Code", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "If you ever forget your Vault PIN, this code is the ONLY way to recover your cards and passwords. Save it somewhere safe — it is shown only once.",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0x2210B981),
                    border = BorderStroke(1.dp, Color(0x6610B981)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        code,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF6EE7B7),
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B), contentColor = Color.Black)
            ) {
                Text("I Saved It", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onCopy) { Text("📋 Copy Code", color = Color(0xFF93C5FD)) }
        }
    )
}

@Composable
private fun AddVaultItemDialog(
    itemType: String,
    onBeforeExternalPicker: () -> Unit = {},
    onSaveCard: (String, String, String, VaultCardSecret) -> Unit,
    onSavePassword: (String, VaultPasswordSecret) -> Unit,
    onDismiss: () -> Unit
) {
    var label by remember { mutableStateOf("") }
    var network by remember { mutableStateOf("Visa") }
    var theme by remember { mutableStateOf("emerald") }
    var cardNum by remember { mutableStateOf("") }
    var expiry by remember { mutableStateOf("") }
    var cvv by remember { mutableStateOf("") }
    var cardPin by remember { mutableStateOf("") }
    var holder by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var isScanning by remember { mutableStateOf(false) }

    val context = LocalContext.current
    var tempCameraFile by remember { mutableStateOf<File?>(null) }

    val galleryScanner = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            isScanning = true
            CardOcrUtils.scanCardUri(
                context = context,
                uri = uri,
                onResult = { res ->
                    isScanning = false
                    if (res.cardNumber.isNotBlank()) cardNum = res.cardNumber
                    if (res.expiry.isNotBlank()) expiry = res.expiry
                    if (res.cardHolder.isNotBlank()) holder = res.cardHolder
                    network = res.network
                    Toast.makeText(context, "Scanned on-device! Verify & save.", Toast.LENGTH_SHORT).show()
                },
                onError = { err ->
                    isScanning = false
                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    val cameraScanner = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val file = tempCameraFile
        if (success && file != null && file.exists()) {
            isScanning = true
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            CardOcrUtils.scanCardUri(
                context = context,
                uri = uri,
                onResult = { res ->
                    isScanning = false
                    try { file.delete() } catch (_: Exception) {}
                    if (res.cardNumber.isNotBlank()) cardNum = res.cardNumber
                    if (res.expiry.isNotBlank()) expiry = res.expiry
                    if (res.cardHolder.isNotBlank()) holder = res.cardHolder
                    network = res.network
                    Toast.makeText(context, "Scanned on-device! Verify & save.", Toast.LENGTH_SHORT).show()
                },
                onError = { err ->
                    isScanning = false
                    try { file.delete() } catch (_: Exception) {}
                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                }
            )
        } else {
            try { file?.delete() } catch (_: Exception) {}
        }
    }

    val launchCameraScan = {
        try {
            val dir = File(context.cacheDir, "note_images").apply { mkdirs() }
            val f = File(dir, "card_scan_${System.currentTimeMillis()}.jpg")
            tempCameraFile = f
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
            onBeforeExternalPicker()
            cameraScanner.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(context, "Camera error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCameraScan()
        else Toast.makeText(context, "Camera permission is required to scan a card", Toast.LENGTH_SHORT).show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F1815),
        title = {
            Text(if (itemType == "card") "💳 Add Encrypted Card" else "🔑 Add Encrypted Password", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(if (itemType == "card") "Bank / Card Name" else "App / Site Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (itemType == "card") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                    launchCameraScan()
                                } else {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            },
                            enabled = !isScanning,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isScanning) "Scanning…" else "📷 Scan Camera", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                onBeforeExternalPicker()
                                galleryScanner.launch("image/*")
                            },
                            enabled = !isScanning,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("🖼️ Scan Photo", fontSize = 11.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Visa", "Mastercard", "RuPay").forEach { net ->
                            FilterChip(
                                selected = network == net,
                                onClick = { network = net },
                                label = { Text(net, fontSize = 11.sp) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = cardNum,
                        onValueChange = { cardNum = it },
                        label = { Text("Card Number") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = expiry, onValueChange = { expiry = it }, label = { Text("MM/YY") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = cvv, onValueChange = { if (it.length <= 4) cvv = it }, label = { Text("CVV") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = cardPin, onValueChange = { if (it.length <= 6) cardPin = it }, label = { Text("PIN") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = holder, onValueChange = { holder = it }, label = { Text("Cardholder Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                } else {
                    OutlinedTextField(value = user, onValueChange = { user = it }, label = { Text("Username / Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.weight(1f))
                        TextButton(onClick = { pass = VaultCrypto.generateStrongPassword(16) }) {
                            Text("🎲", fontSize = 18.sp)
                        }
                    }
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Private Notes (optional)") }, maxLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (label.isBlank()) return@Button
                    if (itemType == "card") {
                        onSaveCard(label, network, theme, VaultCardSecret(cardNum, expiry, cvv, cardPin, holder, notes))
                    } else {
                        onSavePassword(label, VaultPasswordSecret(user, pass, url, notes))
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981), contentColor = Color.Black)
            ) {
                Text("🔐 Encrypt & Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextSecondary) }
        }
    )
}
