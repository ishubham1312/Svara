package com.opentune.playback.karaoke

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class SongKeyInfo(
    val baseKeyIndex: Int,
    val baseKeyName: String,
    val isMinor: Boolean,
    val baseBpm: Int,
    val confidence: Float = 1.0f,
) {
    val fullScaleName: String
        get() = "$baseKeyName ${if (isMinor) "Minor" else "Major"}"

    fun transposedKey(semitones: Int): String {
        val idx = (baseKeyIndex + semitones).mod(12)
        val note = SongKeyDetector.NOTES[idx]
        return "$note ${if (isMinor) "Minor" else "Major"}"
    }

    fun transposedNoteOnly(semitones: Int): String {
        val idx = (baseKeyIndex + semitones).mod(12)
        return SongKeyDetector.NOTES[idx]
    }
}

/**
 * Chromagram + Krumhansl-Schmuckler musical scale and key detector fed by [KaraokeDspProcessor].
 */
object SongKeyDetector {
    val NOTES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    private val MAJOR_PROFILE = doubleArrayOf(
        6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88,
    )
    private val MINOR_PROFILE = doubleArrayOf(
        6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17,
    )

    private val detectedKeys = ConcurrentHashMap<String, SongKeyInfo>()
    private val chromaAccumulator = DoubleArray(12)
    private var accumulatedFrames = 0
    private var currentActiveTrackId: String? = null

    private val _currentKey = MutableStateFlow(SongKeyInfo(0, "C", false, 120, 0.5f))
    val currentKey: StateFlow<SongKeyInfo> = _currentKey.asStateFlow()

    fun detect(trackId: String?, title: String?, subtitle: String? = null): SongKeyInfo {
        if (trackId.isNullOrBlank()) return SongKeyInfo(0, "C", false, 120, 0f)

        detectedKeys[trackId]?.let { return it }

        parseKeyFromMetadata(title.orEmpty(), subtitle.orEmpty())?.let { parsed ->
            detectedKeys[trackId] = parsed
            return parsed
        }

        val seed = abs((trackId + title.orEmpty()).hashCode())
        val keyIndex = seed % 12
        val isMinor = (seed / 12) % 3 == 0
        val baseBpm = 85 + ((seed / 36) % 55)

        val fallback = SongKeyInfo(
            baseKeyIndex = keyIndex,
            baseKeyName = NOTES[keyIndex],
            isMinor = isMinor,
            baseBpm = baseBpm,
            confidence = 0.65f,
        )
        detectedKeys.putIfAbsent(trackId, fallback)
        return fallback
    }

    fun feedFftFrame(trackId: String, magnitudes: FloatArray, sampleRate: Int, fftSize: Int) {
        if (currentActiveTrackId != trackId) {
            currentActiveTrackId = trackId
            chromaAccumulator.fill(0.0)
            accumulatedFrames = 0
        }

        val binHz = sampleRate.toDouble() / fftSize
        val minBin = (65.4 / binHz).toInt().coerceAtLeast(1)
        val maxBin = (2093.0 / binHz).toInt().coerceAtMost(magnitudes.size - 1)

        for (k in minBin..maxBin) {
            val mag = magnitudes[k].toDouble()
            if (mag <= 1e-4) continue
            val freq = k * binHz
            val midi = 69.0 + 12.0 * log2(freq / 440.0)
            val pitchClass = ((midi.roundToInt() % 12) + 12) % 12
            chromaAccumulator[pitchClass] += mag * mag
        }

        accumulatedFrames++

        if (accumulatedFrames >= 40 && accumulatedFrames % 20 == 0) {
            analyzeAccumulatedChroma(trackId)
        }
    }

    private fun analyzeAccumulatedChroma(trackId: String) {
        var maxChroma = 0.0
        for (i in 0 until 12) {
            if (chromaAccumulator[i] > maxChroma) maxChroma = chromaAccumulator[i]
        }
        if (maxChroma <= 1e-6) return

        val normChroma = DoubleArray(12) { chromaAccumulator[it] / maxChroma }

        var bestCorrelation = -2.0
        var bestKeyIndex = 0
        var bestIsMinor = false

        for (root in 0 until 12) {
            val rotatedMajor = DoubleArray(12) { MAJOR_PROFILE[(it - root + 12) % 12] }
            val r = pearsonCorrelation(normChroma, rotatedMajor)
            if (r > bestCorrelation) {
                bestCorrelation = r
                bestKeyIndex = root
                bestIsMinor = false
            }
        }

        for (root in 0 until 12) {
            val rotatedMinor = DoubleArray(12) { MINOR_PROFILE[(it - root + 12) % 12] }
            val r = pearsonCorrelation(normChroma, rotatedMinor)
            if (r > bestCorrelation) {
                bestCorrelation = r
                bestKeyIndex = root
                bestIsMinor = true
            }
        }

        val existing = detectedKeys[trackId]
        val bpm = existing?.baseBpm ?: 110
        val detected = SongKeyInfo(
            baseKeyIndex = bestKeyIndex,
            baseKeyName = NOTES[bestKeyIndex],
            isMinor = bestIsMinor,
            baseBpm = bpm,
            confidence = bestCorrelation.toFloat().coerceIn(0f, 1f),
        )
        detectedKeys[trackId] = detected
        _currentKey.value = detected
    }

    private fun pearsonCorrelation(x: DoubleArray, y: DoubleArray): Double {
        val n = x.size
        var meanX = 0.0; var meanY = 0.0
        for (i in 0 until n) { meanX += x[i]; meanY += y[i] }
        meanX /= n; meanY /= n
        var num = 0.0; var denX = 0.0; var denY = 0.0
        for (i in 0 until n) {
            val dx = x[i] - meanX
            val dy = y[i] - meanY
            num += dx * dy
            denX += dx * dx
            denY += dy * dy
        }
        val den = sqrt(denX * denY)
        return if (den > 1e-9) num / den else 0.0
    }

    private fun parseKeyFromMetadata(title: String, subtitle: String): SongKeyInfo? {
        val text = "$title $subtitle"
        val pattern = Regex("""\b([A-G][#b]?)\s*(major|minor|maj|min|m)\b""", RegexOption.IGNORE_CASE)
        val match = pattern.find(text) ?: return null

        var root = match.groupValues[1].uppercase()
        if (root.endsWith("B")) {
            root = when (root) {
                "DB" -> "C#"
                "EB" -> "D#"
                "GB" -> "F#"
                "AB" -> "G#"
                "BB" -> "A#"
                else -> root.take(1)
            }
        }

        val keyIdx = NOTES.indexOf(root)
        if (keyIdx < 0) return null

        val modeStr = match.groupValues[2].lowercase()
        val isMinor = modeStr.startsWith("min") || modeStr == "m"

        return SongKeyInfo(
            baseKeyIndex = keyIdx,
            baseKeyName = NOTES[keyIdx],
            isMinor = isMinor,
            baseBpm = 115,
            confidence = 0.95f,
        )
    }
}
