package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "incidents")
data class Incident(
    @PrimaryKey val id: String,
    val caseNumber: String,
    val title: String,
    val timestamp: Long,
    val mediaType: String, // "VIDEO" or "AUDIO"
    val durationMs: Long,
    val totalChunks: Int,
    val totalSizeBytes: Long,
    val genesisHash: String,
    val finalChainHash: String,
    val merkleRoot: String,
    val isSealed: Boolean,
    val isTampered: Boolean = false,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitude: Double = 0.0,
    val locationDescription: String = "",
    val officerOrSubjectInfo: String = "",
    val transcript: String = "",
    val aiExecutiveSummary: String = "",
    val aiTimeline: String = "",
    val aiInconsistencies: String = "",
    val aiSuggestedQuestions: String = "",
    val isDecoy: Boolean = false
)
