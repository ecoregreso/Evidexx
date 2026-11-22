package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo

@Entity(tableName = "ledger_blocks")
data class LedgerBlock(
    @PrimaryKey(autoGenerate = true) val blockNumber: Long = 0,
    val incidentId: String,
    val caseNumber: String,
    val timestamp: Long,
    val prevBlockHash: String,
    val blockHash: String,
    val merkleRoot: String,
    val chunkCount: Int,
    val byteSize: Long,
    val isVerified: Boolean = true,
    val verificationTimestamp: Long = 0L,
    val tamperNotes: String = "",
    @ColumnInfo(defaultValue = "1") val sealVersion: Int = 1,
    @ColumnInfo(defaultValue = "''") val metadataHash: String = ""
)
