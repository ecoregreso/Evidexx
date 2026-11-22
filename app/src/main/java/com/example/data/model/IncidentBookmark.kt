package com.example.data.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "incident_bookmarks",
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
data class IncidentBookmark(
    @PrimaryKey val bookmarkId: String,
    val incidentId: String,
    val timestampMs: Long,
    val elapsedDurationMs: Long,
    val tag: String, // e.g. "Verbal Warning", "Force Used", "Badge ID", "Vehicle Tag", "Weapon Sighted"
    val notes: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val bookmarkHash: String = ""
)
