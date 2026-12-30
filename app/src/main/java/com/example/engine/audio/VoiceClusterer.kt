package com.example.engine.audio

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Pure-Kotlin multi-speaker acoustic clustering engine (safe to unit-test on JVM).
 * Uses log fundamental frequency (semitones) + ZCR + FFT-free spectral brightness ratio
 * (`rms(x[n]-x[n-1]) / rms(x[n])`) and evaluates ALL candidate speaker counts `2..maxClusters`
 * via mean silhouette score instead of breaking early at K=2 on real noisy movie dialogue.
 */
object VoiceClusterer {

    data class Sample(
        val id: Long,
        val startMs: Long,
        val endMs: Long,
        val pitchHz: Float,
        val rmsEnergy: Float = 0.08f,
        val zcr: Float = 0.10f,
        val spectralBrightness: Float = 0.35f,
    )

    data class Cluster(
        val clusterIndex: Int,
        val label: String,
        val registerName: String,
        val medianPitchHz: Float,
        val medianBrightness: Float,
        val sampleIds: Set<Long>,
    )

    data class Result(
        val clusters: List<Cluster>,
        val assignmentBySampleId: Map<Long, Int>,
        val labelBySampleId: Map<Long, String>,
    )

    private data class Feature(
        val sample: Sample,
        val x: Float, // log-pitch in semitones relative to 100 Hz (primary discriminator)
        val y: Float, // weighted spectral brightness (timbre proxy)
        val z: Float, // gently weighted ZCR
    )

    private data class Centroid(val x: Float, val y: Float, val z: Float)

    private data class CandidateEval(
        val k: Int,
        val assignments: IntArray,
        val silhouette: Float,
        val minPitchGapSemitones: Float,
    )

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
            val medPitch = median(valid.map { it.pitchHz })
            val medBright = median(valid.map { it.spectralBrightness })
            val reg = registerNameForPitch(medPitch, 0, 1)
            val label = "$labelPrefix 1 ($reg)"
            val ids = valid.map { it.id }.toSet()
            val single = Cluster(0, label, reg, medPitch, medBright, ids)
            return Result(
                clusters = listOf(single),
                assignmentBySampleId = valid.associate { it.id to 0 },
                labelBySampleId = valid.associate { it.id to label },
            )
        }

        // Convert pitch to semitones relative to 100 Hz: 12 * log2(f / 100).
        // Scale spectral brightness (16 kHz derivative ratio: dark ~0.15-0.30, crisp ~0.50-0.85)
        // and ZCR on physical acoustic scales so a 50/50 bimodal split isn't compressed by MAD.
        val features = valid.map { s ->
            val semitones = (12.0 * (ln((s.pitchHz / 100f).toDouble()) / ln(2.0))).toFloat()
            val bright = (s.spectralBrightness.coerceIn(0f, 1.5f) - 0.35f) * 6.0f
            val zcrScaled = (s.zcr.coerceIn(0f, 0.35f) - 0.10f) * 14.0f
            Feature(s, x = semitones, y = bright, z = zcrScaled)
        }

        val sortedPitches = valid.map { it.pitchHz }.sorted()
        val p10 = sortedPitches[(sortedPitches.size * 0.10f).toInt().coerceIn(0, sortedPitches.lastIndex)]
        val p90 = sortedPitches[(sortedPitches.size * 0.90f).toInt().coerceIn(0, sortedPitches.lastIndex)]
        val semitoneSpread = (12.0 * (ln((p90 / p10.coerceAtLeast(65f)).toDouble()) / ln(2.0))).toFloat()

        // Cap candidate K sensibly based on sample count
        val sampleCap = when {
            valid.size >= 100 -> maxClusters
            valid.size >= 45 -> minOf(maxClusters, 7)
            valid.size >= 24 -> minOf(maxClusters, 6)
            valid.size >= 14 -> minOf(maxClusters, 4)
            valid.size >= 8 -> minOf(maxClusters, 3)
            else -> minOf(maxClusters, 2)
        }.coerceAtLeast(1)

        val sortedBrights = features.map { it.y }.sorted()
        val b10 = sortedBrights[(sortedBrights.size * 0.10f).toInt().coerceIn(0, sortedBrights.lastIndex)]
        val b90 = sortedBrights[(sortedBrights.size * 0.90f).toInt().coerceIn(0, sortedBrights.lastIndex)]
        val timbreSpread = (b90 - b10)

        if ((semitoneSpread < 2.2f && timbreSpread < 2.0f) || sampleCap == 1) {
            val medPitch = median(valid.map { it.pitchHz })
            val medBright = median(valid.map { it.spectralBrightness })
            val reg = registerNameForPitch(medPitch, 0, 1)
            val label = "$labelPrefix 1 ($reg)"
            val ids = valid.map { it.id }.toSet()
            return Result(
                clusters = listOf(Cluster(0, label, reg, medPitch, medBright, ids)),
                assignmentBySampleId = valid.associate { it.id to 0 },
                labelBySampleId = valid.associate { it.id to label },
            )
        }

        // Subsample up to 240 evenly spaced points for fast silhouette evaluation on long movies
        val silStep = (features.size / 240).coerceAtLeast(1)
        val silIndices = features.indices.filter { it % silStep == 0 }
        val minClusterSize = (valid.size / 45).coerceIn(2, 6)

        val candidates = mutableListOf<CandidateEval>()
        for (k in 2..sampleCap) {
            val (assignments, _) = runDeterministicKMeans(features, k)
            val counts = IntArray(k)
            assignments.forEach { counts[it]++ }
            if (counts.any { it < minClusterSize }) continue

            val clusterMedians = (0 until k).map { cIdx ->
                median(features.indices.filter { assignments[it] == cIdx }.map { features[it].sample.pitchHz })
            }.sorted()
            var minSemitoneGap = Float.MAX_VALUE
            for (i in 1 until clusterMedians.size) {
                val gap = abs(12.0 * (ln((clusterMedians[i] / clusterMedians[i - 1]).toDouble()) / ln(2.0))).toFloat()
                if (gap < minSemitoneGap) minSemitoneGap = gap
            }

            // Also allow close-pitch splits if timbre (y) genuinely separates them;
            // otherwise require at least 1.5 semitones (~9% pitch difference).
            val minCentroidDist = computeMinCentroidDistance(features, assignments, k)
            if (minSemitoneGap < 1.5f && minCentroidDist < 2.2f) continue

            val silhouette = computeMeanSilhouette(features, assignments, k, silIndices)
            candidates.add(CandidateEval(k, assignments, silhouette, minSemitoneGap))
        }

        // Pick the best K: require clear cluster cohesion (silhouette >= 0.36).
        // When multiple K have strong silhouettes (common in 5-8 character movies), prefer the richest
        // distinct speaker count within 0.14 of the peak silhouette (so K=5 isn't discarded in favor of K=2).
        val peakSilhouette = candidates.maxOfOrNull { it.silhouette } ?: -1f
        val chosen = if (peakSilhouette >= 0.36f) {
            val threshold = (peakSilhouette - 0.14f).coerceAtLeast(0.38f)
            candidates
                .filter { it.silhouette >= threshold }
                .maxWithOrNull(compareBy<CandidateEval> { it.k }.thenBy { it.silhouette })
        } else {
            null
        }

        val bestK = chosen?.k ?: 1
        val bestAssignments = chosen?.assignments ?: IntArray(features.size) { 0 }

        // Order clusters from lowest median pitch to highest (tie-break by brightness)
        val rawIndicesByPitch = (0 until bestK).sortedWith(
            compareBy<Int> { cIdx ->
                val pitches = features.indices.filter { bestAssignments[it] == cIdx }.map { features[it].sample.pitchHz }
                if (pitches.isNotEmpty()) median(pitches) else 150f
            }.thenBy { cIdx ->
                val brights = features.indices.filter { bestAssignments[it] == cIdx }.map { features[it].sample.spectralBrightness }
                if (brights.isNotEmpty()) median(brights) else 0.35f
            }
        )
        val remap = IntArray(bestK)
        rawIndicesByPitch.forEachIndexed { newIdx, oldIdx -> remap[oldIdx] = newIdx }

        val remappedAssignments = IntArray(features.size) { remap[bestAssignments[it]] }
        val clusters = (0 until bestK).map { cIdx ->
            val memberIndices = features.indices.filter { remappedAssignments[it] == cIdx }
            val medPitch = median(memberIndices.map { features[it].sample.pitchHz })
            val medBright = median(memberIndices.map { features[it].sample.spectralBrightness })
            val reg = registerNameForPitch(medPitch, cIdx, bestK)
            val label = "$labelPrefix ${cIdx + 1} ($reg)"
            Cluster(
                clusterIndex = cIdx,
                label = label,
                registerName = reg,
                medianPitchHz = medPitch,
                medianBrightness = medBright,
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

    private val GENERIC_SPEAKER_REGEX = Regex(
        "^(?:(?:speaker|voice|متحدث|صوت)\\s*\\d+.*|screen\\s*ocr|ocr|caption|subtitle)$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Checks whether all speaker labels are generic placeholders ("Speaker 1", "Speaker 2", "Voice 1").
     */
    fun hasOnlyGenericLabels(labels: Collection<String>): Boolean {
        if (labels.isEmpty()) return true
        return labels.all { GENERIC_SPEAKER_REGEX.matches(it.trim()) }
    }

    /**
     * Checks whether at least [threshold] (default 80%) of cues use generic speaker labels.
     * Prevents a single stray subtitle tag like "Note:" or "Music:" from disabling auto-diarization.
     */
    fun hasMostlyGenericCueLabels(cueSpeakerLabels: Collection<String>, threshold: Float = 0.80f): Boolean {
        if (cueSpeakerLabels.isEmpty()) return true
        val genericCount = cueSpeakerLabels.count { GENERIC_SPEAKER_REGEX.matches(it.trim()) }
        return genericCount.toFloat() / cueSpeakerLabels.size.toFloat() >= threshold
    }

    private fun runDeterministicKMeans(
        features: List<Feature>,
        k: Int,
        maxIterations: Int = 30,
    ): Pair<IntArray, List<Centroid>> {
        // Deterministic 3D farthest-point initialization across pitch (x), brightness (y), and ZCR (z)
        // so speakers separated by either pitch OR vocal timbre seed cleanly.
        val mean = computeMean(features)
        val firstSeed = features.maxBy { distSq(it, mean) }
        val centroids = mutableListOf(Centroid(firstSeed.x, firstSeed.y, firstSeed.z))
        while (centroids.size < k) {
            val nextSeed = features.maxBy { f ->
                centroids.minOf { c -> distSq(f, c) }
            }
            centroids.add(Centroid(nextSeed.x, nextSeed.y, nextSeed.z))
        }

        val assignments = IntArray(features.size)
        repeat(maxIterations) {
            var changed = false
            for (i in features.indices) {
                val f = features[i]
                var bestC = 0
                var bestDist = Float.MAX_VALUE
                for (c in 0 until k) {
                    val d = distSq(f, centroids[c])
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
                var sumZ = 0f
                var count = 0
                for (i in features.indices) {
                    if (assignments[i] == c) {
                        sumX += features[i].x
                        sumY += features[i].y
                        sumZ += features[i].z
                        count++
                    }
                }
                if (count > 0) {
                    centroids[c] = Centroid(sumX / count, sumY / count, sumZ / count)
                }
            }
        }
        return assignments to centroids
    }

    private fun computeMinCentroidDistance(features: List<Feature>, assignments: IntArray, k: Int): Float {
        val centroids = (0 until k).map { c ->
            val members = features.indices.filter { assignments[it] == c }
            if (members.isEmpty()) Centroid(0f, 0f, 0f)
            else Centroid(
                members.map { features[it].x }.average().toFloat(),
                members.map { features[it].y }.average().toFloat(),
                members.map { features[it].z }.average().toFloat(),
            )
        }
        var minD = Float.MAX_VALUE
        for (i in 0 until k) {
            for (j in i + 1 until k) {
                val dx = centroids[i].x - centroids[j].x
                val dy = centroids[i].y - centroids[j].y
                val dz = centroids[i].z - centroids[j].z
                val d = sqrt(dx * dx + dy * dy + dz * dz)
                if (d < minD) minD = d
            }
        }
        return minD
    }

    private fun computeMeanSilhouette(
        features: List<Feature>,
        assignments: IntArray,
        k: Int,
        sampleIndices: List<Int>,
    ): Float {
        if (sampleIndices.size < 4 || k < 2) return 0f
        var total = 0f
        var counted = 0
        for (i in sampleIndices) {
            val fi = features[i]
            val ci = assignments[i]
            val sums = FloatArray(k)
            val counts = IntArray(k)
            for (j in sampleIndices) {
                if (i == j) continue
                val cj = assignments[j]
                sums[cj] += dist(fi, features[j])
                counts[cj]++
            }
            val a = if (counts[ci] > 0) sums[ci] / counts[ci] else 0f
            var b = Float.MAX_VALUE
            for (c in 0 until k) {
                if (c == ci || counts[c] == 0) continue
                val avg = sums[c] / counts[c]
                if (avg < b) b = avg
            }
            if (b == Float.MAX_VALUE) continue
            val denom = maxOf(a, b)
            total += if (denom > 0.0001f) (b - a) / denom else 0f
            counted++
        }
        return if (counted > 0) total / counted else 0f
    }

    private fun computeMean(features: List<Feature>): Centroid {
        if (features.isEmpty()) return Centroid(0f, 0f, 0f)
        var sx = 0f
        var sy = 0f
        var sz = 0f
        for (f in features) {
            sx += f.x
            sy += f.y
            sz += f.z
        }
        val n = features.size.toFloat()
        return Centroid(sx / n, sy / n, sz / n)
    }

    private fun distSq(a: Feature, c: Centroid): Float {
        val dx = a.x - c.x
        val dy = a.y - c.y
        val dz = a.z - c.z
        return dx * dx + dy * dy + dz * dz
    }

    private fun dist(a: Feature, b: Feature): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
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
