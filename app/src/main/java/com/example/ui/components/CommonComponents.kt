package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.example.ui.theme.EviddexSans
import com.example.ui.theme.EviddexMono
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AmberAlert
import com.example.ui.theme.CrimsonTamper
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.EmeraldGlow
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate850
import com.example.ui.theme.Slate900

@Composable
fun TacticalCard(
    modifier: Modifier = Modifier,
    borderColor: Color = Slate700,
    backgroundColor: Color = Slate900,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = backgroundColor),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}

@Composable
fun StatusBadge(
    text: String,
    type: BadgeType,
    modifier: Modifier = Modifier
) {
    val (bg, fg, icon) = when (type) {
        BadgeType.VERIFIED -> Triple(EmeraldVerified.copy(alpha = 0.15f), EmeraldGlow, Icons.Default.CheckCircle)
        BadgeType.RECORDING -> Triple(CrimsonTamper.copy(alpha = 0.2f), CrimsonTamper, null)
        BadgeType.WARNING -> Triple(AmberAlert.copy(alpha = 0.15f), AmberAlert, Icons.Default.Warning)
        BadgeType.CYAN -> Triple(CyberCyan.copy(alpha = 0.15f), CyberCyan, null)
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (type == BadgeType.RECORDING) {
                BlinkingDot(color = fg)
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(12.dp)
                )
            }
            Text(
                text = text,
                color = fg,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = EviddexMono
            )
        }
    }
}

enum class BadgeType {
    VERIFIED, RECORDING, WARNING, CYAN
}

@Composable
fun BlinkingDot(color: Color = CrimsonTamper) {
    val infiniteTransition = rememberInfiniteTransition(label = "blink")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(600),
            repeatMode = RepeatMode.Reverse
        ),
        label = "blinkAlpha"
    )
    Box(
        modifier = Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = alpha))
    )
}

@Composable
fun MonospaceHashText(
    hash: String,
    label: String = "",
    modifier: Modifier = Modifier,
    truncate: Boolean = true
) {
    val clipboardManager = LocalClipboardManager.current
    val displayText = if (truncate && hash.length > 20) {
        "${hash.take(10)}...${hash.takeLast(10)}"
    } else {
        hash
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Slate850)
            .clickable { clipboardManager.setText(AnnotatedString(hash)) }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (label.isNotBlank()) {
            Text(
                text = "$label:",
                color = CyberCyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = EviddexMono
            )
        }
        Text(
            text = displayText,
            color = Color.White,
            fontSize = 11.sp,
            fontFamily = EviddexMono
        )
        Icon(
            imageVector = Icons.Default.ContentCopy,
            contentDescription = "Copy Hash",
            tint = CyberCyan.copy(alpha = 0.7f),
            modifier = Modifier.size(12.dp)
        )
    }
}

@Composable
fun AudioVuMeter(
    normalizedLevel: Float,
    db: Float,
    modifier: Modifier = Modifier,
    height: Dp = 10.dp
) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "AUDIO VU LEVEL",
                fontSize = 10.sp,
                color = CyberCyan,
                fontFamily = EviddexMono,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "%.1f dB".format(db),
                fontSize = 10.sp,
                color = Color.White,
                fontFamily = EviddexMono
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clip(RoundedCornerShape(4.dp))
                .background(Slate800)
        ) {
            val levelPercent = normalizedLevel.coerceIn(0f, 1f)
            val barColor = when {
                levelPercent > 0.85f -> CrimsonTamper
                levelPercent > 0.65f -> AmberAlert
                else -> EmeraldVerified
            }
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(levelPercent)
                    .clip(RoundedCornerShape(4.dp))
                    .background(barColor)
            )
        }
    }
}
