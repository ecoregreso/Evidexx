package com.example.data.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Local processing journal, outside the immutable seal. Old attempts are retained for provenance. */
@Entity(tableName = "transcription_attempts", indices = [Index("incidentId")],
    foreignKeys = [ForeignKey(entity = Incident::class, parentColumns = ["id"],
        childColumns = ["incidentId"], onDelete = ForeignKey.CASCADE)])
data class TranscriptionAttempt(
    @PrimaryKey val id: String,
    val incidentId: String,
    val createdAt: Long,
    val sourceTranscript: String,
    val previousTranscript: String,
    val speech: String = "",
    val state: String = "PENDING",
    val processedChunks: Int = 0,
    val error: String = ""
)
