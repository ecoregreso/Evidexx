package com.example.ui.stealth

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.example.ui.theme.EviddexSans
import com.example.ui.theme.EviddexMono
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.stealth.StealthPreferences
import com.example.ui.theme.AmberAlert
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate900

@Composable
fun DecoyCalculatorScreen(
    onUnlockRealVault: () -> Unit,
    onUnlockDecoyVault: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var unlocking by remember { mutableStateOf(false) }

    var displayValue by remember { mutableStateOf("0") }
    var inputSequence by remember { mutableStateOf("") }
    var storedOperand by remember { mutableStateOf<Double?>(null) }
    var pendingOperator by remember { mutableStateOf<String?>(null) }
    var isNewNumber by remember { mutableStateOf(true) }

    fun onDigit(d: String) {
        inputSequence += d
        if (isNewNumber || displayValue == "0") {
            displayValue = d
            isNewNumber = false
        } else {
            displayValue += d
        }
    }

    fun onOperator(op: String) {
        inputSequence = ""
        val current = displayValue.toDoubleOrNull() ?: 0.0
        storedOperand = current
        pendingOperator = op
        isNewNumber = true
    }

    fun onEquals() {
        val enteredPin = inputSequence
        val access = (context.applicationContext as com.example.EviddexApplication).vaultAccess
        if (unlocking) return
        if (pendingOperator == null && enteredPin.matches(Regex("[0-9]{6,12}"))) {
            unlocking=true
            val attempt=access.attemptEpoch()
            scope.launch {
                try {
                    when(withContext(Dispatchers.Default) { access.unlock(enteredPin,attempt) }) {
                        com.example.security.VaultSession.REAL -> onUnlockRealVault()
                        com.example.security.VaultSession.DECOY -> onUnlockDecoyVault()
                        else -> Unit
                    }
                } finally { unlocking=false }
            }
            return
        }

        // Perform standard arithmetic calculation
        val current = displayValue.toDoubleOrNull() ?: 0.0
        val stored = storedOperand
        val op = pendingOperator

        if (stored != null && op != null) {
            val result = when (op) {
                "+" -> stored + current
                "-" -> stored - current
                "×" -> stored * current
                "÷" -> if (current != 0.0) stored / current else 0.0
                else -> current
            }
            displayValue = if (result % 1.0 == 0.0) {
                result.toLong().toString()
            } else {
                "%.4f".format(result).trimEnd('0').trimEnd('.')
            }
            storedOperand = null
            pendingOperator = null
            isNewNumber = true
        }
        inputSequence = ""
    }

    fun onClear() {
        displayValue = "0"
        storedOperand = null
        pendingOperator = null
        inputSequence = ""
        isNewNumber = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(16.dp),
        verticalArrangement = Arrangement.Bottom
    ) {
        // Calculator Screen Display
        Text(
            text = displayValue,
            color = Color.White,
            fontSize = 48.sp,
            fontWeight = FontWeight.Light,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 20.dp)
                .testTag("calculator_display")
        )

        // Keypad Grid (Standard 4x5 layout)
        val buttons = listOf(
            listOf("C", "±", "%", "÷"),
            listOf("7", "8", "9", "×"),
            listOf("4", "5", "6", "-"),
            listOf("1", "2", "3", "+"),
            listOf("0", ".", "=")
        )

        buttons.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                row.forEach { label ->
                    val isWide = label == "0"
                    val isOperator = label in listOf("÷", "×", "-", "+", "=")
                    val isSpecial = label in listOf("C", "±", "%")

                    val btnColor = when {
                        isOperator -> CyberCyan
                        isSpecial -> Slate700
                        else -> Slate900
                    }
                    val textColor = when {
                        isOperator -> Color.Black
                        isSpecial -> Color.White
                        else -> Color.White
                    }

                    Box(
                        modifier = Modifier
                            .weight(if (isWide) 2.1f else 1f)
                            .height(68.dp)
                            .clip(if (isWide) RoundedCornerShape(34.dp) else CircleShape)
                            .background(btnColor)
                            .clickable {
                                when (label) {
                                    "C" -> onClear()
                                    "±" -> {
                                        val cur = displayValue.toDoubleOrNull() ?: 0.0
                                        displayValue = (-cur).toString().removeSuffix(".0")
                                    }
                                    "%" -> {
                                        val cur = displayValue.toDoubleOrNull() ?: 0.0
                                        displayValue = (cur / 100).toString()
                                    }
                                    "÷", "×", "-", "+" -> onOperator(label)
                                    "=" -> onEquals()
                                    "." -> if (!displayValue.contains(".")) displayValue += "."
                                    else -> onDigit(label)
                                }
                            }
                            .testTag("calc_btn_$label"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = textColor,
                            fontSize = 24.sp,
                            fontWeight = if (isOperator) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}
