package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CompassCalibration
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.example.ui.theme.EviddexSans
import com.example.ui.theme.EviddexMono
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.TelemetryData
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.EmeraldGlow
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate850
import com.example.ui.theme.Slate900

@Composable
fun TelemetryHud(
    telemetry: TelemetryData,
    modifier: Modifier = Modifier,
    isRecording: Boolean = false,
    chunkCount: Int = 0,
    rollingHash: String = ""
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Slate900.copy(alpha = 0.92f))
            .border(1.dp, if (isRecording) CyberCyan.copy(alpha = 0.6f) else Slate700, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Row 1: Header / Atomic Clock
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (isRecording) EmeraldVerified else CyberCyan)
                )
                Text(
                    text = "TELEMETRY HUD // LIVE",
                    fontSize = 10.sp,
                    fontFamily = EviddexMono,
                    fontWeight = FontWeight.Bold,
                    color = CyberCyan
                )
            }
            Text(
                text = telemetry.timestampIso.ifEmpty { "SYNCING ATOMIC UTC..." },
                fontSize = 10.sp,
                fontFamily = EviddexMono,
                color = Color.White
            )
        }

        // Row 2: GPS Telemetry Grid
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Slate850)
                .padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = CyberCyan,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "GPS COORD",
                        fontSize = 9.sp,
                        fontFamily = EviddexMono,
                        color = Color.Gray
                    )
                }
                Text(
                    text = "%.5f, %.5f".format(telemetry.latitude, telemetry.longitude),
                    fontSize = 11.sp,
                    fontFamily = EviddexMono,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "ALT / ACCURACY",
                    fontSize = 9.sp,
                    fontFamily = EviddexMono,
                    color = Color.Gray
                )
                Text(
                    text = "%.1fm (±%.1fm)".format(telemetry.altitudeMeters, telemetry.accuracyMeters),
                    fontSize = 11.sp,
                    fontFamily = EviddexMono,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }

        // Row 3: Motion & Compass Grid
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Compass
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Slate850)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CompassCalibration,
                    contentDescription = null,
                    tint = EmeraldGlow,
                    modifier = Modifier.size(16.dp)
                )
                Column {
                    Text(
                        text = "HEADING",
                        fontSize = 9.sp,
                        fontFamily = EviddexMono,
                        color = Color.Gray
                    )
                    Text(
                        text = "${telemetry.compassDegrees.toInt()}° ${telemetry.compassDirection}",
                        fontSize = 11.sp,
                        fontFamily = EviddexMono,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            // G-Force Motion
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Slate850)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Vibration,
                    contentDescription = null,
                    tint = CyberCyan,
                    modifier = Modifier.size(16.dp)
                )
                Column {
                    Text(
                        text = "G-FORCE",
                        fontSize = 9.sp,
                        fontFamily = EviddexMono,
                        color = Color.Gray
                    )
                    Text(
                        text = "%.2f g".format(telemetry.motionIntensityG),
                        fontSize = 11.sp,
                        fontFamily = EviddexMono,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }

        // Audio VU Meter
        AudioVuMeter(
            normalizedLevel = telemetry.audioNormalizedLevel,
            db = telemetry.audioAmplitudeDb
        )

        // Rolling Hash Chaining Display (if recording)
        if (isRecording) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "CHUNK #$chunkCount ROLLING CHAIN:",
                    fontSize = 9.sp,
                    fontFamily = EviddexMono,
                    color = EmeraldGlow,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (rollingHash.length > 16) "${rollingHash.take(8)}...${rollingHash.takeLast(8)}" else rollingHash,
                    fontSize = 9.sp,
                    fontFamily = EviddexMono,
                    color = Color.White
                )
            }
        }
    }
}
