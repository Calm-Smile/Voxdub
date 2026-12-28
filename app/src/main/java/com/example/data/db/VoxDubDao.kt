package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface VoxDubDao {
    @Query("SELECT * FROM video_projects ORDER BY lastPlayedAtMs DESC")
    fun observeProjects(): Flow<List<VideoProjectEntity>>

    @Query("SELECT * FROM video_projects WHERE id = :projectId")
    fun observeProjectById(projectId: Long): Flow<VideoProjectEntity?>

    @Query("SELECT * FROM video_projects WHERE id = :projectId")
    suspend fun getProjectById(projectId: Long): VideoProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: VideoProjectEntity): Long

    @Update
    suspend fun updateProject(project: VideoProjectEntity)

    @Query("UPDATE video_projects SET lastPositionMs = :positionMs, lastPlayedAtMs = :timestamp WHERE id = :projectId")
    suspend fun updatePlaybackPosition(projectId: Long, positionMs: Long, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE video_projects SET durationMs = :durationMs WHERE id = :projectId AND :durationMs > 0")
    suspend fun updateDuration(projectId: Long, durationMs: Long)

    @Query("DELETE FROM video_projects WHERE id = :projectId")
    suspend fun deleteProjectById(projectId: Long)

    @Query("SELECT * FROM subtitle_cues WHERE projectId = :projectId ORDER BY startMs ASC, cueIndex ASC")
    fun observeCuesForProject(projectId: Long): Flow<List<SubtitleCueEntity>>

    @Query("SELECT * FROM subtitle_cues WHERE projectId = :projectId ORDER BY startMs ASC, cueIndex ASC")
    suspend fun getCuesForProject(projectId: Long): List<SubtitleCueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCues(cues: List<SubtitleCueEntity>)

    @Query("DELETE FROM subtitle_cues WHERE projectId = :projectId")
    suspend fun deleteCuesForProject(projectId: Long)

    @Query("UPDATE subtitle_cues SET detectedPitchHz = :pitchHz, detectedEnergy = :energy WHERE id = :cueId")
    suspend fun updateCueAudioMetrics(cueId: Long, pitchHz: Float?, energy: Float?)

    @Query("UPDATE subtitle_cues SET text = :text, languageCode = :languageCode, isRtl = :isRtl, hasHarakat = :hasHarakat WHERE id = :cueId")
    suspend fun updateCueText(cueId: Long, text: String, languageCode: String, isRtl: Boolean, hasHarakat: Boolean)

    @Query("UPDATE subtitle_cues SET speakerLabel = :speakerLabel WHERE id = :cueId")
    suspend fun updateCueSpeaker(cueId: Long, speakerLabel: String)

    @Query("SELECT * FROM speaker_profiles WHERE projectId = :projectId ORDER BY cueCount DESC, label ASC")
    fun observeSpeakersForProject(projectId: Long): Flow<List<SpeakerProfileEntity>>

    @Query("SELECT * FROM speaker_profiles WHERE projectId = :projectId ORDER BY cueCount DESC, label ASC")
    suspend fun getSpeakersForProject(projectId: Long): List<SpeakerProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSpeakers(speakers: List<SpeakerProfileEntity>)

    @Update
    suspend fun updateSpeaker(speaker: SpeakerProfileEntity)

    @Query("DELETE FROM speaker_profiles WHERE projectId = :projectId")
    suspend fun deleteSpeakersForProject(projectId: Long)

    @Transaction
    suspend fun replaceProjectTranscript(
        projectId: Long,
        cues: List<SubtitleCueEntity>,
        speakers: List<SpeakerProfileEntity>,
        subtitleUri: String?,
        format: String?,
        languageCode: String,
        hasHarakat: Boolean,
    ) {
        deleteCuesForProject(projectId)
        deleteSpeakersForProject(projectId)
        insertSpeakers(speakers)
        insertCues(cues)
        val project = getProjectById(projectId) ?: return
        updateProject(
            project.copy(
                subtitleUriString = subtitleUri,
                subtitleFormat = format,
                languageCode = languageCode,
                hasHarakat = hasHarakat,
                cueCount = cues.size,
                speakerCount = speakers.size,
                pitchAnalyzed = false,
            )
        )
    }

    @Transaction
    suspend fun replaceProjectSpeakers(
        projectId: Long,
        speakers: List<SpeakerProfileEntity>,
        cueSpeakerAssignments: Map<Long, String>,
    ) {
        deleteSpeakersForProject(projectId)
        insertSpeakers(speakers)
        cueSpeakerAssignments.forEach { (cueId, label) ->
            updateCueSpeaker(cueId, label)
        }
        val project = getProjectById(projectId) ?: return
        updateProject(project.copy(speakerCount = speakers.size, pitchAnalyzed = true))
    }
}
