package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "video_projects")
data class VideoProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val uriString: String,
    val subtitleUriString: String? = null,
    val subtitleFormat: String? = null,
    val durationMs: Long = 0L,
    val lastPositionMs: Long = 0L,
    val languageCode: String = "en",
    val hasHarakat: Boolean = false,
    val isDemoScript: Boolean = false,
    val pitchAnalyzed: Boolean = false,
    val cueCount: Int = 0,
    val speakerCount: Int = 0,
    val addedAtMs: Long = System.currentTimeMillis(),
    val lastPlayedAtMs: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "speaker_profiles",
    foreignKeys = [
        ForeignKey(
            entity = VideoProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("projectId"), Index(value = ["projectId", "label"], unique = true)],
)
data class SpeakerProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val label: String,
    val colorHex: String,
    val voiceName: String? = null,
    val localeTag: String? = null,
    val pitchMultiplier: Float = 1.0f,
    val rateMultiplier: Float = 1.0f,
    val tonePreset: String = "BALANCED",
    val estimatedPitchHz: Float? = null,
    val cueCount: Int = 0,
)

@Entity(
    tableName = "subtitle_cues",
    foreignKeys = [
        ForeignKey(
            entity = VideoProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("projectId"), Index(value = ["projectId", "startMs"])],
)
data class SubtitleCueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val cueIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val rawText: String,
    val speakerLabel: String,
    val languageCode: String = "en",
    val isRtl: Boolean = false,
    val hasHarakat: Boolean = false,
    val detectedPitchHz: Float? = null,
    val detectedEnergy: Float? = null,
)
