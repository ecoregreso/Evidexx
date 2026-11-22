package com.example.data.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "evidence_chunks",
    foreignKeys = [
        ForeignKey(
            entity = Incident::class,
            parentColumns = ["id"],
            childColumns = ["incidentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["incidentId"])]
)
data class EvidenceChunk(
    @PrimaryKey val chunkId: String,
    val incidentId: String,
    val chunkIndex: Int,
    val filePath: String,
    val byteLength: Long,
    val durationMs: Long,
    val timestamp: Long,
    val chunkContentHash: String,
    val prevChainHash: String,
    val chainedHash: String,
    val latitude: Double,
    val longitude: Double,
    val motionIntensity: Float,
    val orientationDegrees: Float
)
