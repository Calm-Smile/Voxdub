package com.example.data.repository

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.db.SpeakerProfileEntity
import com.example.data.db.SubtitleCueEntity
import com.example.data.db.VideoProjectEntity
import com.example.data.db.VoxDubDao
import com.example.engine.audio.AudioPitchProfiler
import com.example.engine.audio.PitchAnalysisSummary
import com.example.engine.subtitle.SubtitleParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class VoxDubRepository(
    private val context: Context,
    private val dao: VoxDubDao,
    private val pitchProfiler: AudioPitchProfiler,
) {
    val projectsFlow: Flow<List<VideoProjectEntity>> = dao.observeProjects()

    fun observeProject(projectId: Long): Flow<VideoProjectEntity?> = dao.observeProjectById(projectId)

    fun observeCues(projectId: Long): Flow<List<SubtitleCueEntity>> = dao.observeCuesForProject(projectId)

    fun observeSpeakers(projectId: Long): Flow<List<SpeakerProfileEntity>> = dao.observeSpeakersForProject(projectId)

    suspend fun importVideoUri(uri: Uri): Long = withContext(Dispatchers.IO) {
        val title = queryDisplayName(uri)?.substringBeforeLast('.')?.ifBlank { "Untitled Video" } ?: "Untitled Video"
        val durationMs = queryVideoDurationMs(uri)
        val project = VideoProjectEntity(
            title = title,
            uriString = uri.toString(),
            durationMs = durationMs,
            lastPlayedAtMs = System.currentTimeMillis(),
        )
        dao.insertProject(project)
    }

    suspend fun attachSubtitleUri(
        projectId: Long,
        subtitleUri: Uri,
        preserveHarakat: Boolean,
        availableVoices: List<com.example.engine.audio.TtsVoiceInfo> = emptyList(),
        offlineOnly: Boolean = true,
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = queryDisplayName(subtitleUri)
            val bytes = context.contentResolver.openInputStream(subtitleUri)?.use { it.readBytes() }
                ?: error("Unable to open subtitle file")
            val content = SubtitleParser.decodeBytes(bytes)
            val parsed = SubtitleParser.parse(content, fileName, preserveHarakat)
            if (parsed.cues.isEmpty()) {
                error("No valid timed cues found. Supported formats: SRT, VTT, ASS/SSA.")
            }

            val rawSpeakers = parsed.speakers.map { sp ->
                SpeakerProfileEntity(
                    projectId = projectId,
                    label = sp.label,
                    colorHex = sp.colorHex,
                    pitchMultiplier = sp.pitchMultiplier,
                    rateMultiplier = sp.rateMultiplier,
                    tonePreset = sp.tonePreset.name,
                    cueCount = sp.cueCount,
                )
            }
            val speakers = com.example.engine.audio.TtsDubEngine.assignDistinctVoices(
                speakers = rawSpeakers,
                availableVoices = availableVoices,
                languageCode = parsed.primaryLanguage,
                offlineOnly = offlineOnly,
            )
            val cues = parsed.cues.map { c ->
                SubtitleCueEntity(
                    projectId = projectId,
                    cueIndex = c.cueIndex,
                    startMs = c.startMs,
                    endMs = c.endMs,
                    text = c.text,
                    rawText = c.rawText,
                    speakerLabel = c.speakerLabel,
                    languageCode = c.languageCode,
                    isRtl = c.isRtl,
                    hasHarakat = c.hasHarakat,
                )
            }
            dao.replaceProjectTranscript(
                projectId = projectId,
                cues = cues,
                speakers = speakers,
                subtitleUri = subtitleUri.toString(),
                format = parsed.format,
                languageCode = parsed.primaryLanguage,
                hasHarakat = parsed.hasHarakat,
            )
            cues.size
        }
    }

    /**
     * Explicit user-triggered sample script featuring native Arabic with full harakat
     * and multi-speaker dialogue turns so users can audition TTS & speaker matching immediately
     * without even importing a video file yet.
     */
    suspend fun createArabicDemoScript(
        preserveHarakat: Boolean,
        availableVoices: List<com.example.engine.audio.TtsVoiceInfo> = emptyList(),
        offlineOnly: Boolean = true,
    ): Long = withContext(Dispatchers.IO) {
        val sampleSrt = """
            1
            00:00:00,400 --> 00:00:04,500
            الراوي: مَرْحَبًا بِكُمْ فِي فُوكْس دَابْ، مُشَغِّلُ الْفِيدْيُو الذَّكِيُّ بِالتَّشْكِيلِ الْكَامِلِ.

            2
            00:00:04,900 --> 00:00:09,200
            سارة: هَلْ يَقْرَأُ هٰذَا التَّطْبِيقُ النُّصُوصَ الْعَرَبِيَّةَ دُونَ الْحَاجَةِ إِلَى الْإِنْتَرْنِت؟

            3
            00:00:09,600 --> 00:00:14,400
            عمر: نَعَمْ بِالْتَّأْكِيدِ! وَيُمَيِّزُ كُلَّ مُتَحَدِّثٍ بِطَبَقَةِ صَوْتِهِ وَنَبْرَتِهِ الْخَاصَّةِ.

            4
            00:00:14,900 --> 00:00:19,800
            الراوي: يُمْكِنُكَ أَيْضًا تَفْعِيلُ قِرَاءَةِ الشَّاشَةِ أَوْ التَّرْجَمَةِ الصَّوْتِيَّةِ الْفَوْرِيَّةِ.

            5
            00:00:20,300 --> 00:00:25,000
            سارة: رَائِعٌ جِدًّا! التَّشْكِيلُ يَجْعَلُ النُّطْقَ وَاضِحًا وَطَبِيعِيًّا لِلْغَايَةِ.
        """.trimIndent()

        val parsed = SubtitleParser.parse(sampleSrt, "arabic_demo.srt", preserveHarakat)
        val projectId = dao.insertProject(
            VideoProjectEntity(
                title = "Arabic Harakat Studio Demo",
                uriString = "",
                subtitleFormat = "SRT",
                durationMs = 26_000L,
                languageCode = "ar",
                hasHarakat = true,
                isDemoScript = true,
                cueCount = parsed.cues.size,
                speakerCount = parsed.speakers.size,
                lastPlayedAtMs = System.currentTimeMillis(),
            )
        )
        val rawSpeakers = parsed.speakers.map { sp ->
            SpeakerProfileEntity(
                projectId = projectId,
                label = sp.label,
                colorHex = sp.colorHex,
                pitchMultiplier = sp.pitchMultiplier,
                rateMultiplier = sp.rateMultiplier,
                tonePreset = sp.tonePreset.name,
                cueCount = sp.cueCount,
            )
        }
        val speakers = com.example.engine.audio.TtsDubEngine.assignDistinctVoices(
            speakers = rawSpeakers,
            availableVoices = availableVoices,
            languageCode = "ar",
            offlineOnly = offlineOnly,
        )
        val cues = parsed.cues.map { c ->
            SubtitleCueEntity(
                projectId = projectId,
                cueIndex = c.cueIndex,
                startMs = c.startMs,
                endMs = c.endMs,
                text = c.text,
                rawText = c.rawText,
                speakerLabel = c.speakerLabel,
                languageCode = c.languageCode,
                isRtl = c.isRtl,
                hasHarakat = c.hasHarakat,
            )
        }
        dao.replaceProjectTranscript(
            projectId = projectId,
            cues = cues,
            speakers = speakers,
            subtitleUri = null,
            format = "SRT",
            languageCode = "ar",
            hasHarakat = true,
        )
        projectId
    }

    suspend fun analyzeProjectPitch(
        projectId: Long,
        availableVoices: List<com.example.engine.audio.TtsVoiceInfo> = emptyList(),
        targetVoiceLanguage: String? = null,
        offlineOnly: Boolean = true,
    ): PitchAnalysisSummary = withContext(Dispatchers.IO) {
        val project = dao.getProjectById(projectId) ?: return@withContext PitchAnalysisSummary(
            emptyList(), emptyList(), 0, "Project not found."
        )
        val cues = dao.getCuesForProject(projectId)
        val speakers = dao.getSpeakersForProject(projectId)
        val summary = pitchProfiler.analyzeVideoCues(
            videoUriString = project.uriString,
            cues = cues,
            speakers = speakers,
            availableVoices = availableVoices,
            targetVoiceLanguage = targetVoiceLanguage,
            offlineOnly = offlineOnly,
        )
        summary.cueResults.forEach { res ->
            dao.updateCueAudioMetrics(res.cueId, res.pitchHz, res.rmsEnergy)
        }
        if (summary.didRediarize && summary.updatedSpeakers.isNotEmpty()) {
            dao.replaceProjectSpeakers(
                projectId = projectId,
                speakers = summary.updatedSpeakers,
                cueSpeakerAssignments = summary.cueSpeakerAssignments,
            )
        } else {
            summary.updatedSpeakers.forEach { sp ->
                dao.updateSpeaker(sp)
            }
            if (summary.analyzedCount > 0) {
                dao.updateProject(project.copy(pitchAnalyzed = true))
            }
        }
        summary
    }

    suspend fun saveStrippedTranscript(
        projectId: Long,
        segments: List<com.example.engine.audio.StrippedSpeechSegment>,
        speakerPitchesHz: Map<String, Float>,
        cueTexts: List<String>,
        languageCode: String,
        preserveHarakat: Boolean,
        availableVoices: List<com.example.engine.audio.TtsVoiceInfo> = emptyList(),
        offlineOnly: Boolean = true,
    ): Int = withContext(Dispatchers.IO) {
        val uniqueLabels = segments.map { it.speakerLabel }.distinct()
        val rawSpeakers = uniqueLabels.mapIndexed { idx, label ->
            val pitchHz = speakerPitchesHz[label]
            val wantsHigh = (pitchHz ?: 150f) >= 175f
            val baseHz = if (wantsHigh) 195f else 135f
            val rawMult = if (pitchHz != null) pitchHz / baseHz else 1.0f
            val naturalMult = (1f + (rawMult - 1f) * 0.55f).coerceIn(0.82f, 1.22f)
            val tone = when {
                pitchHz == null -> com.example.engine.subtitle.TonePreset.BALANCED
                pitchHz < 125f -> com.example.engine.subtitle.TonePreset.DEEP_CALM
                pitchHz < 150f -> com.example.engine.subtitle.TonePreset.WARM_NARRATOR
                pitchHz > 205f -> com.example.engine.subtitle.TonePreset.BRIGHT_CLEAR
                else -> com.example.engine.subtitle.TonePreset.EXPRESSIVE
            }
            SpeakerProfileEntity(
                projectId = projectId,
                label = label,
                colorHex = com.example.ui.theme.SpeakerColorsHex[idx % com.example.ui.theme.SpeakerColorsHex.size],
                pitchMultiplier = ((naturalMult * 50f).toInt() / 50f),
                rateMultiplier = tone.rateBias,
                tonePreset = tone.name,
                estimatedPitchHz = pitchHz,
                cueCount = segments.count { it.speakerLabel == label },
            )
        }
        val speakers = com.example.engine.audio.TtsDubEngine.assignDistinctVoicesForced(
            speakers = rawSpeakers,
            availableVoices = availableVoices,
            languageCode = languageCode,
            offlineOnly = offlineOnly,
        )
        val cues = segments.mapIndexed { idx, seg ->
            val raw = cueTexts.getOrElse(idx) { "" }.trim()
            val cleaned = if (raw.isBlank()) "" else com.example.engine.subtitle.ArabicTextUtils.cleanSubtitleText(raw, preserveHarakat)
            SubtitleCueEntity(
                projectId = projectId,
                cueIndex = idx,
                startMs = seg.startMs,
                endMs = seg.endMs,
                text = cleaned,
                rawText = raw,
                speakerLabel = seg.speakerLabel,
                languageCode = languageCode,
                isRtl = com.example.engine.subtitle.ArabicTextUtils.isMostlyRtl(cleaned),
                hasHarakat = com.example.engine.subtitle.ArabicTextUtils.containsHarakat(cleaned),
                detectedPitchHz = seg.pitchHz,
                detectedEnergy = seg.rmsEnergy,
            )
        }
        dao.replaceProjectTranscript(
            projectId = projectId,
            cues = cues,
            speakers = speakers,
            subtitleUri = null,
            format = "AUDIO",
            languageCode = languageCode,
            hasHarakat = cues.any { it.hasHarakat },
        )
        val project = dao.getProjectById(projectId)
        if (project != null) {
            dao.updateProject(project.copy(pitchAnalyzed = true))
        }
        cues.size
    }

    suspend fun saveScannedOcrSubtitles(
        projectId: Long,
        mergedCues: List<com.example.engine.ocr.MergedSubtitleCue>,
        availableVoices: List<com.example.engine.audio.TtsVoiceInfo> = emptyList(),
        offlineOnly: Boolean = true,
    ): Int = withContext(Dispatchers.IO) {
        if (mergedCues.isEmpty()) return@withContext 0
        val primaryLang = mergedCues
            .groupingBy { it.languageCode.ifBlank { "ar" } }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key ?: "ar"
        val rawSpeaker = listOf(
            SpeakerProfileEntity(
                projectId = projectId,
                label = "Speaker 1",
                colorHex = com.example.ui.theme.SpeakerColorsHex[0],
                pitchMultiplier = 1.0f,
                rateMultiplier = 1.0f,
                tonePreset = com.example.engine.subtitle.TonePreset.BALANCED.name,
                cueCount = mergedCues.size,
            )
        )
        val speakers = com.example.engine.audio.TtsDubEngine.assignDistinctVoices(
            speakers = rawSpeaker,
            availableVoices = availableVoices,
            languageCode = primaryLang,
            offlineOnly = offlineOnly,
        )
        val cues = mergedCues.mapIndexed { idx, c ->
            SubtitleCueEntity(
                projectId = projectId,
                cueIndex = idx,
                startMs = c.startMs,
                endMs = c.endMs,
                text = c.text,
                rawText = c.text,
                speakerLabel = "Speaker 1",
                languageCode = c.languageCode.ifBlank { primaryLang },
                isRtl = c.isRtl,
                hasHarakat = c.hasHarakat,
            )
        }
        dao.replaceProjectTranscript(
            projectId = projectId,
            cues = cues,
            speakers = speakers,
            subtitleUri = null,
            format = "OCR",
            languageCode = primaryLang,
            hasHarakat = cues.any { it.hasHarakat },
        )
        cues.size
    }

    suspend fun exportSubtitlesToUri(
        projectId: Long,
        outputUri: Uri,
        preserveHarakat: Boolean,
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val cues = dao.getCuesForProject(projectId)
            if (cues.isEmpty()) error("No subtitles available to export.")
            val srtText = com.example.engine.subtitle.SubtitleExporter.toSrt(
                cues = cues,
                preserveHarakat = preserveHarakat,
                includeSpeakerPrefix = false,
                includeUtf8Bom = true,
            )
            context.contentResolver.openOutputStream(outputUri, "wt")?.use { out ->
                out.write(srtText.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Unable to open output file for writing.")
            cues.count { it.text.isNotBlank() }
        }
    }

    suspend fun updateCueText(cueId: Long, newText: String, languageCode: String, preserveHarakat: Boolean) = withContext(Dispatchers.IO) {
        val cleaned = com.example.engine.subtitle.ArabicTextUtils.cleanSubtitleText(newText, preserveHarakat)
        val detectedLang = if (cleaned.isNotBlank()) com.example.engine.subtitle.ArabicTextUtils.detectLanguageCode(cleaned) else languageCode
        dao.updateCueText(
            cueId = cueId,
            text = cleaned,
            languageCode = detectedLang,
            isRtl = com.example.engine.subtitle.ArabicTextUtils.isMostlyRtl(cleaned),
            hasHarakat = com.example.engine.subtitle.ArabicTextUtils.containsHarakat(cleaned),
        )
    }

    suspend fun updatePlaybackPosition(projectId: Long, positionMs: Long) {
        dao.updatePlaybackPosition(projectId, positionMs)
    }

    suspend fun updateDuration(projectId: Long, durationMs: Long) {
        dao.updateDuration(projectId, durationMs)
    }

    suspend fun updateSpeaker(speaker: SpeakerProfileEntity) {
        dao.updateSpeaker(speaker)
    }

    suspend fun deleteProject(projectId: Long) {
        dao.deleteProjectById(projectId)
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()

    private fun queryVideoDurationMs(uri: Uri): Long = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            retriever.release()
        }
    }.getOrDefault(0L)
}
