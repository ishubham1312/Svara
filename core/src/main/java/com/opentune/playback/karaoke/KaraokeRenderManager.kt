package com.opentune.playback.karaoke

import android.content.Context
import android.net.Uri
import com.opentune.data.download.Downloads
import com.opentune.data.innertube.StreamResolver
import com.opentune.data.isYouTubeId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

enum class KaraokePhase {
    IDLE,
    PREPARING,
    DOWNLOADING,
    SEPARATING,
    READY,
    ERROR,
}

data class KaraokeRenderState(
    val trackId: String? = null,
    val phase: KaraokePhase = KaraokePhase.IDLE,
    val progress: Float = 0f,
    val message: String = "",
    val outputPath: String? = null,
    val durationMs: Long = 0L,
    val readyMs: Long = 0L,
    val firstChunkReady: Boolean = false,
    val fromCache: Boolean = false,
    val error: String? = null,
) {
    val isWorking: Boolean
        get() = phase == KaraokePhase.PREPARING ||
            phase == KaraokePhase.DOWNLOADING ||
            phase == KaraokePhase.SEPARATING

    val isReady: Boolean get() = phase == KaraokePhase.READY

    val progressFraction: Float
        get() = if (durationMs > 0L) {
            (readyMs.toFloat() / durationMs).coerceIn(0f, 1f)
        } else {
            progress.coerceIn(0f, 1f)
        }
}

/**
 * Owns the progressive karaoke pipeline for OpenTune and holds recently converted instrumental
 * stems in a **temporary LRU app cache** (`cacheDir/karaoke/`, NOT permanent storage):
 *
 * - Keeps up to [MAX_CACHED_SONGS] (10) converted songs (capped at [MAX_CACHE_BYTES]) so toggling
 *   Karaoke ON/OFF or skipping Song 1 -> 2 -> 3 -> 1 reuses Song 1 immediately without re-converting.
 * - Touches `lastModified` on every cache hit for true LRU eviction.
 * - Never cancels or evicts the currently active song when Karaoke is toggled OFF.
 */
class KaraokeRenderManager(context: Context) {

    companion object {
        const val MAX_CACHED_SONGS = 10
        const val MAX_CACHE_BYTES = 550L * 1024L * 1024L
        private const val ENGINE_VERSION = "v3"
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val renderLock = Mutex()

    private val cacheRoot = File(appContext.cacheDir, "karaoke").apply { mkdirs() }
    private val workRoot = File(cacheRoot, "work").apply { mkdirs() }

    private val _state = MutableStateFlow(KaraokeRenderState())
    val state: StateFlow<KaraokeRenderState> = _state.asStateFlow()

    private val generation = AtomicInteger(0)
    private var job: Job? = null

    private val sourceLock = Any()
    private var activeTrackId: String? = null
    private var activeSource: KaraokeByteSource? = null
    private val completed = ConcurrentHashMap<String, File>()

    @Volatile
    private var engine: SpleeterEngine? = null

    init {
        preloadCompletedIndex()
    }

    private fun preloadCompletedIndex() {
        runCatching {
            cacheRoot.listFiles { f -> f.isFile && f.extension == "wav" }?.forEach { wav ->
                val done = File(wav.parentFile, "${wav.name}.done")
                if (isCurrentDone(wav, done)) {
                    val key = wav.nameWithoutExtension
                    completed[key] = wav
                }
            }
            KaraokeEngine.updateCachedCount(completed.size)
        }
    }

    /**
     * Starts (or immediately activates from temporary LRU cache) karaoke separation for [trackId].
     * Never restarts if it is already working or ready for [trackId].
     */
    fun start(
        trackId: String,
        directUri: String? = null,
        durationSec: Int? = null,
    ) {
        if (trackId.isBlank()) return
        val current = _state.value
        if (current.trackId == trackId && (current.isWorking || current.isReady)) return

        val cached = completedFile(trackId)
        if (cached != null) {
            activateCompleted(trackId, cached)
            return
        }

        val token = generation.incrementAndGet()
        job?.cancel()
        closeActiveSource()
        _state.value = KaraokeRenderState(
            trackId = trackId,
            phase = KaraokePhase.PREPARING,
            message = "Preparing karaoke…",
        )
        job = scope.launch {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            delay(450L) // Let playback buffer and opening UI animations win CPU first
            renderLock.withLock {
                if (token != generation.get()) return@withLock
                runPipeline(token, trackId, directUri, durationSec)
            }
        }
    }

    fun isReady(trackId: String?): Boolean =
        trackId != null && (completedFile(trackId) != null || (_state.value.trackId == trackId && _state.value.isReady))

    fun hasCached(trackId: String?): Boolean =
        trackId != null && completedFile(trackId) != null

    /**
     * Byte source for `karaoke://` playback. Touches LRU timestamp on cache hits so frequently
     * revisited songs stay held in temporary cache.
     */
    fun byteSource(trackId: String): KaraokeByteSource? = synchronized(sourceLock) {
        if (activeTrackId == trackId && activeSource != null) {
            activeSource?.let { return NonClosingByteSource(it) }
        }
        val file = completedFile(trackId)
            ?.takeIf { it.isFile && it.length() > GrowingWavWriter.HEADER_BYTES }
        if (file != null) {
            touchLru(file)
            return FileByteSource(file)
        }
        return null
    }

    private fun activateCompleted(trackId: String, file: File) {
        generation.incrementAndGet()
        job?.cancel()
        job = null
        closeActiveSource()
        touchLru(file)
        completed[safeId(trackId)] = file
        val frames = ((file.length() - GrowingWavWriter.HEADER_BYTES) / 4L).coerceAtLeast(0L)
        val durationMs = frames * 1000L / SpleeterEngine.SAMPLE_RATE
        _state.value = KaraokeRenderState(
            trackId = trackId,
            phase = KaraokePhase.READY,
            progress = 1f,
            message = "Karaoke ready (held in cache)",
            outputPath = file.absolutePath,
            durationMs = durationMs,
            readyMs = durationMs,
            firstChunkReady = true,
            fromCache = true,
        )
        KaraokeEngine.updateCachedCount(completed.size)
    }

    private suspend fun resolveStream(
        trackId: String,
        directUri: String?,
    ): Pair<String, Map<String, String>> {
        if (directUri != null &&
            (directUri.startsWith("file:", ignoreCase = true) ||
                directUri.startsWith("content:", ignoreCase = true))
        ) {
            return directUri to emptyMap()
        }
        // Prefer local offline download if available (instant, zero re-download)
        val localFile = Downloads.fileFor(trackId)
        if (localFile != null && localFile.isFile && localFile.length() > 0L) {
            return Uri.fromFile(localFile).toString() to emptyMap()
        }
        if (isYouTubeId(trackId)) {
            val resolved = runCatching {
                val url = StreamResolver.resolve(trackId)
                url to StreamResolver.mediaHeadersFor(url)
            }
            resolved.getOrNull()?.let { return it }
            if (directUri == null ||
                (!directUri.startsWith("http://", ignoreCase = true) &&
                    !directUri.startsWith("https://", ignoreCase = true))
            ) {
                throw resolved.exceptionOrNull() ?: IOException("Could not resolve audio stream")
            }
        }
        if (directUri != null &&
            (directUri.startsWith("http://", ignoreCase = true) ||
                directUri.startsWith("https://", ignoreCase = true))
        ) {
            return directUri to emptyMap()
        }
        throw IOException("Could not resolve playable audio stream for karaoke")
    }

    private suspend fun runPipeline(
        token: Int,
        trackId: String,
        directUri: String?,
        durationSec: Int?,
    ) {
        val workDir = File(workRoot, safeId(trackId)).apply { mkdirs() }
        var pcm: ProgressivePcmFile? = null
        var decoder: ProgressivePcmDecoder? = null
        var writer: GrowingWavWriter? = null

        try {
            val (url, headers) = resolveStream(trackId, directUri)
            if (token != generation.get()) return
            val isLocal = url.startsWith("file:", ignoreCase = true) ||
                url.startsWith("content:", ignoreCase = true)
            update(token) {
                it.copy(
                    phase = KaraokePhase.DOWNLOADING,
                    message = if (isLocal) "Decoding local audio…" else "Downloading audio…",
                )
            }

            val pcmFile = File(workDir, "pcm.raw")
            pcmFile.delete()
            pcm = ProgressivePcmFile(pcmFile)
            decoder = ProgressivePcmDecoder(
                context = appContext,
                url = url,
                headers = headers,
                pcm = pcm,
                workDir = workDir,
                fallbackDurationSec = durationSec,
            )
            decoder.start(scope)

            val expected = pcm.awaitExpectedFrames(60_000L)
            if (expected <= 0L) {
                pcm.error?.let { throw IOException("Could not decode audio stream", it) }
                throw IOException("Could not determine the track length")
            }
            if (token != generation.get()) return

            val output = cacheFile(trackId)
            output.parentFile?.mkdirs()
            output.delete()
            File(output.parentFile, "${output.name}.done").delete()
            writer = GrowingWavWriter(output, expectedFrames = expected)

            synchronized(sourceLock) {
                activeTrackId = trackId
                activeSource = writer
            }

            val durationMs = expected * 1000L / SpleeterEngine.SAMPLE_RATE
            update(token) {
                it.copy(
                    phase = KaraokePhase.SEPARATING,
                    message = "Separating vocals…",
                    outputPath = output.absolutePath,
                    durationMs = durationMs,
                )
            }

            val spleeter = ensureEngine()
            spleeter.separateInstrumental(
                pcm = pcm,
                expectedFrames = expected,
                writer = writer,
                isCancelled = { token != generation.get() },
            ) { written, total ->
                if (token == generation.get()) {
                    val readyMs = written * 1000L / SpleeterEngine.SAMPLE_RATE
                    update(token) {
                        it.copy(
                            progress = (written.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                            readyMs = readyMs,
                            firstChunkReady = true,
                            message = "Karaoke ready · ${formatTime(readyMs)}",
                        )
                    }
                }
            }

            if (token != generation.get()) return
            writer.finish()
            markCompleted(output)
            touchLru(output)
            completed[safeId(trackId)] = output
            update(token) {
                it.copy(
                    phase = KaraokePhase.READY,
                    progress = 1f,
                    readyMs = durationMs,
                    firstChunkReady = true,
                    fromCache = false,
                    message = "Karaoke ready",
                )
            }
            pruneCache(keepKey = safeId(trackId))
            KaraokeEngine.updateCachedCount(completed.size)
        } catch (_: CancellationException) {
            // Track changed mid-render; clean up temp work files in finally.
        } catch (t: Throwable) {
            com.opentune.data.DebugLog.e("Karaoke", "Render failed for $trackId", t)
            if (token == generation.get()) {
                writer?.fail(t)
                val detail = buildString {
                    append(t::class.simpleName ?: "Error")
                    t.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
                }
                update(token) {
                    it.copy(
                        phase = KaraokePhase.ERROR,
                        message = "Karaoke unavailable",
                        error = detail,
                    )
                }
            }
        } finally {
            runCatching { decoder?.close() }
            runCatching { pcm?.close() }
            File(workDir, "pcm.raw").delete()
            File(workDir, "source.audio").delete()
            workDir.delete()
        }
    }

    private fun ensureEngine(): SpleeterEngine {
        engine?.let { return it }
        val models = StemModels.ensure(appContext)
        return SpleeterEngine(models.vocals, models.accompaniment).also {
            it.load()
            engine = it
        }
    }

    private fun update(token: Int, block: (KaraokeRenderState) -> KaraokeRenderState) {
        if (token != generation.get()) return
        _state.value = block(_state.value)
    }

    private fun closeActiveSource() {
        synchronized(sourceLock) {
            runCatching { activeSource?.close() }
            activeSource = null
            activeTrackId = null
        }
    }

    fun completedFile(trackId: String): File? {
        val key = safeId(trackId)
        val indexed = completed[key]
        if (indexed != null) {
            val m = File(indexed.parentFile, "${indexed.name}.done")
            if (isCurrentDone(indexed, m)) {
                return indexed
            }
            completed.remove(key)
        }
        val direct = cacheFile(trackId)
        val marker = File(direct.parentFile, "${direct.name}.done")
        if (isCurrentDone(direct, marker)) {
            completed[key] = direct
            return direct
        }
        return null
    }

    private fun isCurrentDone(wav: File, done: File): Boolean {
        if (!done.isFile || !wav.isFile || wav.length() <= GrowingWavWriter.HEADER_BYTES) return false
        return runCatching {
            done.readText().trim() == "$ENGINE_VERSION:${wav.length()}"
        }.getOrDefault(false)
    }

    private fun markCompleted(file: File) {
        runCatching {
            File(file.parentFile, "${file.name}.done").writeText("$ENGINE_VERSION:${file.length()}")
        }
    }

    private fun touchLru(file: File) {
        runCatching {
            val now = System.currentTimeMillis()
            file.setLastModified(now)
            File(file.parentFile, "${file.name}.done").setLastModified(now)
        }
    }

    private fun cacheFile(trackId: String): File =
        File(cacheRoot, "${safeId(trackId)}.wav")

    private fun safeId(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80)

    /**
     * Evicts oldest unused temporary renders beyond [MAX_CACHED_SONGS] or [MAX_CACHE_BYTES],
     * always preserving [keepKey] and the active track.
     */
    private fun pruneCache(keepKey: String?) {
        runCatching {
            val protectedKey = activeTrackId?.let(::safeId)
            val entries = cacheRoot.listFiles { file -> file.isFile && file.extension == "wav" }
                ?.filter { File(it.parentFile, "${it.name}.done").isFile }
                ?.sortedByDescending { it.lastModified() }
                ?: return

            var keptCount = 0
            var keptBytes = 0L
            for (file in entries) {
                val key = file.nameWithoutExtension
                val isProtected = key == keepKey || key == protectedKey
                val overCount = keptCount >= MAX_CACHED_SONGS
                val overBytes = keptBytes + file.length() > MAX_CACHE_BYTES
                if (isProtected || (!overCount && !overBytes)) {
                    keptCount++
                    keptBytes += file.length()
                } else {
                    file.delete()
                    File(file.parentFile, "${file.name}.done").delete()
                    completed.remove(key)
                }
            }
        }
    }

    fun release() {
        generation.incrementAndGet()
        job?.cancel()
        job = null
        closeActiveSource()
        runCatching { engine?.close() }
        engine = null
        // Temporary converted WAVs stay in cacheDir so quick reopens still skip re-conversion
        // until Android clears app cache or LRU evicts them.
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "%d:%02d".format(minutes, seconds)
    }
}
