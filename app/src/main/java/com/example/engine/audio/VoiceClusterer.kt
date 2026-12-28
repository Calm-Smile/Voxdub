package com.example.engine.audio

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Pure-Kotlin multi-speaker acoustic clustering engine (safe to unit-test on JVM).
 * Groups speech turns into distinct voices (1..maxClusters) using log fundamental
 * frequency (Hz) weighted with zero-crossing brightness so a 2-hour movie with many
 * characters separates cleanly into deep bass, baritone, mid, alto, bright, and high voices.
 */
object VoiceClusterer {

    data class Sample(
        val id: Long,
        val startMs: Long,
        val endMs: Long,
        val pitchHz: Float,
        val rmsEnergy: Float = 0.08f,
        val zcr: Float = 0.10f,
    )

    data class Cluster(
        val clusterIndex: Int,
        val label: String,
        val registerName: String,
        val medianPitchHz: Float,
        val sampleIds: Set<Long>,
    )

    data class Result(
        val clusters: List<Cluster>,
        val assignmentBySampleId: Map<Long, Int>,
        val labelBySampleId: Map<Long, String>,
    )

    private data class Feature(
        val sample: Sample,
        val x: Float, // normalized log-pitch (primary discriminator)
        val y: Float, // gently weighted ZCR brightness
    )

    private data class Centroid(val x: Float, val y: Float)

    fun cluster(
        samples: List<Sample>,
        labelPrefix: String = "Speaker",
        maxClusters: Int = 8,
    ): Result {
        val valid = samples.filter { it.pitchHz in 65f..420f }
        if (valid.isEmpty()) {
            return Result(emptyList(), emptyMap(), emptyMap())
        }
        if (valid.size < 4 || maxClusters <= 1) {
            val med = median(valid.map { it.pitchHz })
            val reg = registerNameForPitch(med, 0, 1)
            val label = "$labelPrefix 1 ($reg)"
            val ids = valid.map { it.id }.toSet()
            val single = Cluster(0, label, reg, med, ids)
            return Result(
                clusters = listOf(single),
                assignmentBySampleId = valid.associate { it.id to 0 },
                labelBySampleId = valid.associate { it.id to label },
            )
        }

        // Convert pitch to semitones relative to 100 Hz: 12 * log2(f / 100)
        // A 12-semitone octave shift = 12.0 units; gentle ZCR weight (max ~1.2 units) helps
        // distinguish breathy/bright voices from dark voices that share a similar pitch.
        val features = valid.map { s ->
            val semitones = (12.0 * (ln((s.pitchHz / 100f).toDouble()) / ln(2.0))).toFloat()
            val brightness = (s.zcr.coerceIn(0f, 0.35f) * 3.5f)
            Feature(s, x = semitones, y = brightness)
        }

        val sortedPitches = valid.map { it.pitchHz }.sorted()
        val p10 = sortedPitches[(sortedPitches.size * 0.10f).toInt().coerceIn(0, sortedPitches.lastIndex)]
        val p90 = sortedPitches[(sortedPitches.size * 0.90f).toInt().coerceIn(0, sortedPitches.lastIndex)]
        val semitoneSpread = (12.0 * (ln((p90 / p10.coerceAtLeast(65f)).toDouble()) / ln(2.0))).toFloat()

        // Cap candidate K sensibly based on how many samples we actually have and pitch spread
        val sampleCap = when {
            valid.size >= 120 -> maxClusters
            valid.size >= 60 -> minOf(maxClusters, 7)
            valid.size >= 30 -> minOf(maxClusters, 6)
            valid.size >= 16 -> minOf(maxClusters, 4)
            valid.size >= 8 -> minOf(maxClusters, 3)
            else -> minOf(maxClusters, 2)
        }.coerceAtLeast(1)

        if (semitoneSpread < 2.2f || sampleCap == 1) {
            val med = median(valid.map { it.pitchHz })
            val reg = registerNameForPitch(med, 0, 1)
            val label = "$labelPrefix 1 ($reg)"
            val ids = valid.map { it.id }.toSet()
            return Result(
                clusters = listOf(Cluster(0, label, reg, med, ids)),
                assignmentBySampleId = valid.associate { it.id to 0 },
                labelBySampleId = valid.associate { it.id to label },
            )
        }

        var bestAssignments = IntArray(features.size) { 0 }
        var bestK = 1
        var prevWcss = computeWcss(features, bestAssignments, listOf(computeMean(features)))
        val minClusterSize = (valid.size / 30).coerceIn(2, 5)

        for (k in 2..sampleCap) {
            val (assignments, centroids) = runDeterministicKMeans(features, k)
            val counts = IntArray(k)
            assignments.forEach { counts[it]++ }

            // Reject clustering that creates tiny empty/noise clusters
            if (counts.any { it < minClusterSize }) continue

            // Check that every pair of cluster median pitches is meaningfully distinct
            val clusterMedians = (0 until k).map { cIdx ->
                median(features.indices.filter { assignments[it] == cIdx }.map { features[it].sample.pitchHz })
            }.sorted()
            var minSemitoneGap = Float.MAX_VALUE
            for (i in 1 until clusterMedians.size) {
                val gap = abs(12.0 * (ln((clusterMedians[i] / clusterMedians[i - 1]).toDouble()) / ln(2.0))).toFloat()
                if (gap < minSemitoneGap) minSemitoneGap = gap
            }

            // Require at least ~1.8 semitones (~11% pitch difference, e.g. 120 Hz vs 133 Hz)
            val requiredGap = if (k <= 3) 2.2f else 1.7f
            if (minSemitoneGap < requiredGap) continue

            val wcss = computeWcss(features, assignments, centroids)
            val reduction = if (prevWcss > 0.001f) (prevWcss - wcss) / prevWcss else 0f
            val requiredReduction = when (k) {
                2 -> 0.40f
                3 -> 0.30f
                4 -> 0.24f
                else -> 0.18f
            }
            if (reduction >= requiredReduction) {
                bestAssignments = assignments
                bestK = k
                prevWcss = wcss
            } else {
                // Variance improvement plateaued — stop adding unnecessary speakers
                break
            }
        }

        // Order clusters from lowest median pitch to highest so labels are intuitive
        val rawIndicesByPitch = (0 until bestK).sortedBy { cIdx ->
            val pitches = features.indices.filter { bestAssignments[it] == cIdx }.map { features[it].sample.pitchHz }
            if (pitches.isNotEmpty()) median(pitches) else 150f
        }
        val remap = IntArray(bestK)
        rawIndicesByPitch.forEachIndexed { newIdx, oldIdx -> remap[oldIdx] = newIdx }

        val remappedAssignments = IntArray(features.size) { remap[bestAssignments[it]] }
        val clusters = (0 until bestK).map { cIdx ->
            val memberIndices = features.indices.filter { remappedAssignments[it] == cIdx }
            val medPitch = median(memberIndices.map { features[it].sample.pitchHz })
            val reg = registerNameForPitch(medPitch, cIdx, bestK)
            val label = "$labelPrefix ${cIdx + 1} ($reg)"
            Cluster(
                clusterIndex = cIdx,
                label = label,
                registerName = reg,
                medianPitchHz = medPitch,
                sampleIds = memberIndices.map { features[it].sample.id }.toSet(),
            )
        }

        val assignmentMap = mutableMapOf<Long, Int>()
        val labelMap = mutableMapOf<Long, String>()
        features.forEachIndexed { idx, f ->
            val cIdx = remappedAssignments[idx]
            assignmentMap[f.sample.id] = cIdx
            labelMap[f.sample.id] = clusters[cIdx].label
        }

        return Result(
            clusters = clusters,
            assignmentBySampleId = assignmentMap,
            labelBySampleId = labelMap,
        )
    }

    /**
     * Checks whether a subtitle track's speaker labels are generic placeholders
     * ("Speaker 1", "Speaker 2", "Voice 1") rather than explicit character names.
     */
    fun hasOnlyGenericLabels(labels: Collection<String>): Boolean {
        if (labels.isEmpty()) return true
        val genericRegex = Regex("^(speaker|voice|متحدث|صوت)\\s*\\d+.*$", RegexOption.IGNORE_CASE)
        return labels.all { genericRegex.matches(it.trim()) }
    }

    private fun runDeterministicKMeans(
        features: List<Feature>,
        k: Int,
        maxIterations: Int = 24,
    ): Pair<IntArray, List<Centroid>> {
        // Deterministic quantile initialization along log-pitch x-axis
        val sortedByX = features.sortedBy { it.x }
        val centroids = MutableList(k) { idx ->
            val pos = (((idx + 0.5f) / k.toFloat()) * sortedByX.size).toInt().coerceIn(0, sortedByX.lastIndex)
            val f = sortedByX[pos]
            Centroid(f.x, f.y)
        }

        val assignments = IntArray(features.size)
        repeat(maxIterations) {
            var changed = false
            for (i in features.indices) {
                val f = features[i]
                var bestC = 0
                var bestDist = Float.MAX_VALUE
                for (c in 0 until k) {
                    val dx = f.x - centroids[c].x
                    val dy = f.y - centroids[c].y
                    val d = dx * dx + dy * dy
                    if (d < bestDist) {
                        bestDist = d
                        bestC = c
                    }
                }
                if (assignments[i] != bestC) {
                    assignments[i] = bestC
                    changed = true
                }
            }
            if (!changed) return assignments to centroids

            for (c in 0 until k) {
                var sumX = 0f
                var sumY = 0f
                var count = 0
                for (i in features.indices) {
                    if (assignments[i] == c) {
                        sumX += features[i].x
                        sumY += features[i].y
                        count++
                    }
                }
                if (count > 0) {
                    centroids[c] = Centroid(sumX / count, sumY / count)
                }
            }
        }
        return assignments to centroids
    }

    private fun computeMean(features: List<Feature>): Centroid {
        if (features.isEmpty()) return Centroid(0f, 0f)
        var sx = 0f
        var sy = 0f
        features.forEach {
            sx += it.x
            sy += it.y
        }
        return Centroid(sx / features.size, sy / features.size)
    }

    private fun computeWcss(features: List<Feature>, assignments: IntArray, centroids: List<Centroid>): Float {
        var total = 0f
        for (i in features.indices) {
            val f = features[i]
            val c = centroids[assignments[i]]
            val dx = f.x - c.x
            val dy = f.y - c.y
            total += dx * dx + dy * dy
        }
        return total
    }

    internal fun registerNameForPitch(pitchHz: Float, index: Int, total: Int): String {
        if (total == 1) return "Main"
        return when {
            pitchHz < 110f -> "Deep"
            pitchHz < 135f -> "Baritone"
            pitchHz < 162f -> "Mid"
            pitchHz < 188f -> "Alto"
            pitchHz < 220f -> "Bright"
            pitchHz < 260f -> "High"
            else -> "Soprano"
        }
    }

    private fun median(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2f else sorted[mid]
    }
}
