package com.example.ui.ledger

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.EviddexApplication
import com.example.crypto.IntegrityResult
import com.example.crypto.LedgerVerifier
import com.example.data.model.LedgerBlock
import com.example.ui.components.BadgeType
import com.example.ui.components.MonospaceHashText
import com.example.ui.components.StatusBadge
import com.example.ui.components.TacticalCard
import com.example.ui.theme.AmberAlert
import com.example.ui.theme.CrimsonTamper
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.EmeraldGlow
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate850
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LedgerScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as EviddexApplication
    val dao = app.database.evidenceDao()
    val scope = rememberCoroutineScope()

    val blocks by dao.getAllLedgerBlocks().collectAsState(initial = emptyList())
    var isVerifying by remember { mutableStateOf(false) }
    var verificationResult by remember { mutableStateOf<IntegrityResult?>(null) }
    var selectedBlockForInspection by remember { mutableStateOf<LedgerBlock?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Slate950)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Spacer(modifier = Modifier.height(6.dp))

        com.example.ui.components.PageHeading("Cryptographic Ledger", "Audit local media, metadata, transcripts, and ledger links.", Icons.Default.Link)

        // Verification Banner & Action Button
        TacticalCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "INDEPENDENT CHAIN AUDITOR",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontFamily = EviddexMono
                    )
                    Text(
                        text = "Recalculates raw media disk hashes against Merkle root & genesis seed.",
                        fontSize = 11.sp,
                        color = Color.Gray
                    )
                }

                Button(
                    onClick = {
                        isVerifying = true
                        scope.launch {
                            val verifier = LedgerVerifier(dao)
                            try {
                                verificationResult = withContext(Dispatchers.IO) {
                                    app.database.withTransaction {
                                        val snapshot = dao.getLedgerBlocksSnapshot()
                                        val result = verifier.verifyAllLedgers(snapshot)
                                        snapshot.forEach { block ->
                                            val check = if (result is IntegrityResult.Tampered && result.incidentId == block.incidentId) result else verifier.verifyIncident(block)
                                            app.verificationReceipts.record(block, check)
                                        }
                                        dao.getSealedIncidentsSnapshot().filter { incident -> snapshot.none { it.incidentId==incident.id } }.forEach { incident ->
                                            app.verificationReceipts.recordMissingSeal(incident,IntegrityResult.Tampered(0,incident.id,"Sealed incident has no ledger block."))
                                        }
                                        result
                                    }
                                }
                            } finally {
                                isVerifying = false
                            }
                        }
                    },
                    enabled = !isVerifying,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldVerified),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag("verify_chain_button")
                ) {
                    if (isVerifying) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "VERIFY INTEGRITY",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            fontFamily = EviddexMono
                        )
                    }
                }
            }

            // Verification Result Alert
            verificationResult?.let { res ->
                Spacer(modifier = Modifier.height(10.dp))
                when (res) {
                    is IntegrityResult.Valid -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = EmeraldVerified.copy(alpha = 0.15f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, EmeraldVerified)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = EmeraldGlow,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = if (res.totalBlocksVerified == 0) "NO SEALED EVIDENCE" else "LOCAL INTEGRITY CHECK PASSED",
                                        fontWeight = FontWeight.Bold,
                                        color = EmeraldGlow,
                                        fontSize = 12.sp,
                                        fontFamily = EviddexMono
                                    )
                                    Text(
                                        text = "Checked ${res.totalBlocksVerified} ledger blocks and ${res.totalChunksVerified} media files." +
                                            if (res.legacyBlocks > 0) " ${res.legacyBlocks} older seals do not protect metadata or transcripts." else " Captured metadata and transcripts match their local seals.",
                                        fontSize = 10.sp,
                                        color = Color.LightGray
                                    )
                                }
                            }
                        }
                    }
                    is IntegrityResult.Tampered -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = CrimsonTamper.copy(alpha = 0.2f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonTamper)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = CrimsonTamper,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = "TAMPER DETECTED IN BLOCK #${res.blockNumber}",
                                        fontWeight = FontWeight.Bold,
                                        color = CrimsonTamper,
                                        fontSize = 12.sp,
                                        fontFamily = EviddexMono
                                    )
                                    Text(
                                        text = res.reason,
                                        fontSize = 10.sp,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Ledger Block List
        Text(
            text = "BLOCKCHAIN INSPECTOR",
            fontSize = 11.sp,
            fontFamily = EviddexMono,
            color = CyberCyan,
            fontWeight = FontWeight.Bold
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(blocks, key = { it.blockNumber }) { block ->
                BlockCard(
                    block = block,
                    onClick = { selectedBlockForInspection = block }
                )
            }
            item {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    // Block Inspector Dialog
    selectedBlockForInspection?.let { block ->
        AlertDialog(
            onDismissRequest = { selectedBlockForInspection = null },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = EmeraldVerified
                    )
                    Text(
                        text = "BLOCK #${block.blockNumber} INSPECTION",
                        fontFamily = EviddexMono,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = Color.White
                    )
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(text = "Case Number: ${block.caseNumber}", fontSize = 12.sp, color = CyberCyan, fontFamily = EviddexMono)
                    Text(text = "Timestamp: ${Date(block.timestamp)}", fontSize = 11.sp, color = Color.Gray, fontFamily = EviddexMono)
                    Text(text = "Sealed Chunks: ${block.chunkCount} (${block.byteSize} bytes)", fontSize = 11.sp, color = Color.LightGray)

                    Spacer(modifier = Modifier.height(6.dp))

                    MonospaceHashText(hash = block.blockHash, label = "BLOCK HASH", truncate = false)
                    MonospaceHashText(hash = block.prevBlockHash, label = "PREV HASH", truncate = false)
                    MonospaceHashText(hash = block.merkleRoot, label = "MERKLE ROOT", truncate = false)
                }
            },
            confirmButton = {
                Button(
                    onClick = { selectedBlockForInspection = null },
                    colors = ButtonDefaults.buttonColors(containerColor = CyberCyan)
                ) {
                    Text("CLOSE", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            containerColor = Slate900
        )
    }
}

@Composable
fun BlockCard(
    block: LedgerBlock,
    onClick: () -> Unit
) {
    TacticalCard(onClick = onClick) {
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
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Slate850)
                        .border(1.dp, CyberCyan, RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "#${block.blockNumber}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = CyberCyan,
                        fontFamily = EviddexMono
                    )
                }
                Column {
                    Text(
                        text = block.caseNumber,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontFamily = EviddexMono
                    )
                    Text(
                        text = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(block.timestamp)),
                        fontSize = 10.sp,
                        color = Color.Gray,
                        fontFamily = EviddexMono
                    )
                }
            }

            StatusBadge(text = "SEALED", type = BadgeType.VERIFIED)
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Block Hashes
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(Slate850)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "PREV HASH:", fontSize = 9.sp, fontFamily = EviddexMono, color = Color.Gray)
                Text(
                    text = "${block.prevBlockHash.take(8)}...${block.prevBlockHash.takeLast(8)}",
                    fontSize = 9.sp,
                    fontFamily = EviddexMono,
                    color = Color.White
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "BLOCK HASH:", fontSize = 9.sp, fontFamily = EviddexMono, color = CyberCyan)
                Text(
                    text = "${block.blockHash.take(8)}...${block.blockHash.takeLast(8)}",
                    fontSize = 9.sp,
                    fontFamily = EviddexMono,
                    color = CyberCyan
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = "MERKLE ROOT:", fontSize = 9.sp, fontFamily = EviddexMono, color = EmeraldGlow)
                Text(
                    text = "${block.merkleRoot.take(8)}...${block.merkleRoot.takeLast(8)}",
                    fontSize = 9.sp,
                    fontFamily = EviddexMono,
                    color = EmeraldGlow
                )
            }
        }
    }
}
