package com.thoughtdrop.app.ui.util

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

data class ScannedCardResult(
    val cardNumber: String = "",
    val expiry: String = "",
    val network: String = "Visa",
    val cardHolder: String = ""
)

object CardOcrUtils {
    fun scanCardUri(
        context: Context,
        uri: Uri,
        onResult: (ScannedCardResult) -> Unit,
        onError: (String) -> Unit
    ) {
        try {
            val image = InputImage.fromFilePath(context, uri)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    val parsed = parseCardText(visionText.text)
                    onResult(parsed)
                }
                .addOnFailureListener { e ->
                    onError(e.message ?: "Card scan failed")
                }
        } catch (e: Exception) {
            onError(e.message ?: "Could not open image")
        }
    }

    fun parseCardText(rawText: String): ScannedCardResult {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }

        // 1. Extract 13-19 digit card number (allowing spaces or hyphens)
        val numRegex = Regex("(?:\\d[ -]?){13,19}")
        var bestNumber = ""
        for (line in lines) {
            val match = numRegex.find(line)
            if (match != null) {
                val digits = match.value.filter(Char::isDigit)
                if (digits.length in 13..19 && digits.length > bestNumber.length) {
                    bestNumber = digits
                }
            }
        }

        // 2. Extract expiry MM/YY or MM/YYYY
        val expRegex = Regex("\\b(0[1-9]|1[0-2])\\s*/\\s*(\\d{2,4})\\b")
        var expiry = ""
        for (line in lines) {
            val m = expRegex.find(line)
            if (m != null) {
                val mm = m.groupValues[1]
                val yy = m.groupValues[2].takeLast(2)
                expiry = "$mm/$yy"
                break
            }
        }

        // 3. Detect network
        val network = when {
            bestNumber.startsWith("4") -> "Visa"
            bestNumber.startsWith("5") || bestNumber.startsWith("2") -> "Mastercard"
            bestNumber.startsWith("34") || bestNumber.startsWith("37") -> "Amex"
            bestNumber.startsWith("6") || rawText.contains("RUPAY", ignoreCase = true) -> "RuPay"
            else -> "Visa"
        }

        // 4. Heuristic cardholder name: uppercase 2+ word line without digits or common card keywords
        val skipWords = setOf("VALID", "THRU", "FROM", "EXPIRES", "DEBIT", "CREDIT", "BANK", "VISA", "MASTERCARD", "RUPAY", "PLATINUM", "GOLD", "CLASSIC")
        val holder = lines.firstOrNull { line ->
            val words = line.split(Regex("\\s+"))
            words.size in 2..4 &&
                line.none(Char::isDigit) &&
                line == line.uppercase() &&
                words.none { skipWords.contains(it) }
        } ?: ""

        return ScannedCardResult(
            cardNumber = bestNumber,
            expiry = expiry,
            network = network,
            cardHolder = holder
        )
    }
}
