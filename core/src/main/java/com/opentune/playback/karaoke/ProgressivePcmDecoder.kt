package com.opentune.playback.karaoke

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.opentune.data.innertube.StreamResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Streams a remote or local track through `MediaExtractor` + `MediaCodec` into [ProgressivePcmFile]
 * at 44.1 kHz stereo.
 */
class ProgressivePcmDecoder(
    private val context: Context,
    private val url: String,
    private val headers: Map<String, String>,
    private val pcm: ProgressivePcmFile,
    private val workDir: File,
    private val fallbackDurationSec: Int? = null,
) : Closeable {

    private val sourceFile = File(workDir, "source.audio")

    @Volatile
    private var download: StreamingDownload? = null

    @Volatile
    private var cancelled = false

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) { run() }
    }

    private fun run() {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var dataSource: GrowingMediaDataSource? = null
        var resampler: StereoResampler? = null

        try {
            val isLocalUri = url.startsWith("file:", ignoreCase = true) ||
                url.startsWith("content:", ignoreCase = true)
            val lower = url.lowercase()
            if (!isLocalUri && (lower.contains(".m3u8") || lower.contains(".mpd"))) {
                throw IOException("Adaptive manifest streams cannot be separated directly")
            }

            extractor = MediaExtractor()
            if (isLocalUri) {
                extractor.setDataSource(context, Uri.parse(url), null)
            } else {
                sourceFile.parentFile?.mkdirs()
                sourceFile.delete()

                val effectiveHeaders = buildMap {
                    putAll(StreamResolver.mediaHeadersFor(url))
                    putAll(headers)
                    if (!keys.any { it.equals("User-Agent", ignoreCase = true) }) {
                        put("User-Agent", DEFAULT_USER_AGENT)
                    }
                }

                val downloader = StreamingDownload(
                    url = url,
                    headers = effectiveHeaders,
                    contentLength = runCatching { Uri.parse(url).getQueryParameter("clen")?.toLongOrNull() }.getOrNull(),
                    file = sourceFile,
                )
                download = downloader
                downloader.start(scope = CoroutineScope(Dispatchers.IO))

                downloader.awaitAtLeast(128 * 1024, 45_000)

                dataSource = GrowingMediaDataSource(downloader)
                try {
                    extractor.setDataSource(dataSource)
                } catch (_: Exception) {
                    downloader.awaitAtLeast(Long.MAX_VALUE, 180_000)
                    downloader.error?.let { throw IOException("Could not download this track", it) }
                    runCatching { extractor?.release() }
                    dataSource.close()
                    dataSource = null
                    extractor = MediaExtractor()
                    extractor.setDataSource(sourceFile.absolutePath)
                }
            }

            var trackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    inputFormat = format
                    break
                }
            }
            if (trackIndex < 0 || inputFormat == null) {
                throw IOException("This track has no decodable audio stream")
            }
            extractor.selectTrack(trackIndex)

            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("The audio stream has no MIME type")
            val durationFallbackSec = fallbackDurationSec ?: 0
            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                durationFallbackSec * 1_000_000L
            }
            val expectedFrames = if (durationUs > 0L) {
                durationUs * SAMPLE_RATE / 1_000_000L
            } else {
                durationFallbackSec.toLong() * SAMPLE_RATE
            }
            if (expectedFrames > 0L) pcm.setExpectedFrames(expectedFrames)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var outputFormat: MediaFormat? = null
            var sawOutput = false
            var sawInputEos = false
            var sawOutputEos = false

            fun ensurePipeline(format: MediaFormat) {
                if (resampler != null) return
                val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (rate <= 0 || channels <= 0) {
                    throw IOException("The decoder reported an invalid audio format")
                }
                resampler = StereoResampler(rate, SAMPLE_RATE) { samples, frames ->
                    pcm.append(samples, frames)
                }
            }

            while (!sawOutputEos) {
                if (cancelled) break

                if (!sawInputEos) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                            ?: throw IOException("The audio decoder returned no input buffer")
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        outputFormat = codec.outputFormat
                        ensurePipeline(outputFormat)
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER,
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                    else -> if (outputIndex >= 0) {
                        val buffer = codec.getOutputBuffer(outputIndex)
                        if (buffer != null && bufferInfo.size > 0) {
                            val format = outputFormat ?: codec.outputFormat.also { outputFormat = it }
                            ensurePipeline(format)
                            buffer.position(bufferInfo.offset)
                            buffer.limit(bufferInfo.offset + bufferInfo.size)
                            val converted = convertToStereo(buffer, format)
                            if (converted != null && converted.second > 0) {
                                resampler?.process(converted.first, converted.second)
                                sawOutput = true
                            }
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            sawOutputEos = true
                        }
                    }
                }
            }

            if (!sawOutput) throw IOException("The audio decoder produced no samples")
            resampler?.finish()
            pcm.finish()
        } catch (t: Throwable) {
            if (!cancelled) pcm.fail(t)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { dataSource?.close() }
            runCatching { download?.close() }
            runCatching { extractor?.release() }
            sourceFile.delete()
        }
    }

    private fun convertToStereo(buffer: ByteBuffer, format: MediaFormat): Pair<ShortArray, Int>? {
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        if (channels <= 0) return null
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }

        val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            AudioFormat.ENCODING_PCM_8BIT -> 1
            else -> 2
        }
        val frameCount = buffer.remaining() / (bytesPerSample * channels)
        if (frameCount <= 0) return null
        val out = ShortArray(frameCount * 2)

        when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val floats = buffer.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                when (channels) {
                    1 -> for (i in 0 until frameCount) {
                        val s = floatToShort(floats.get())
                        out[2 * i] = s; out[2 * i + 1] = s
                    }
                    2 -> for (i in 0 until frameCount) {
                        out[2 * i] = floatToShort(floats.get())
                        out[2 * i + 1] = floatToShort(floats.get())
                    }
                    else -> for (i in 0 until frameCount) {
                        val l = floats.get(); val r = floats.get()
                        repeat(channels - 2) { floats.get() }
                        out[2 * i] = floatToShort(l); out[2 * i + 1] = floatToShort(r)
                    }
                }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                when (channels) {
                    1 -> for (i in 0 until frameCount) {
                        val s = (((buffer.get().toInt() and 0xFF) - 128) shl 8).toShort()
                        out[2 * i] = s; out[2 * i + 1] = s
                    }
                    2 -> for (i in 0 until frameCount) {
                        out[2 * i] = (((buffer.get().toInt() and 0xFF) - 128) shl 8).toShort()
                        out[2 * i + 1] = (((buffer.get().toInt() and 0xFF) - 128) shl 8).toShort()
                    }
                    else -> for (i in 0 until frameCount) {
                        val l = (((buffer.get().toInt() and 0xFF) - 128) shl 8).toShort()
                        val r = (((buffer.get().toInt() and 0xFF) - 128) shl 8).toShort()
                        repeat(channels - 2) { buffer.get() }
                        out[2 * i] = l; out[2 * i + 1] = r
                    }
                }
            }
            else -> {
                val shorts = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                when (channels) {
                    1 -> for (i in 0 until frameCount) {
                        val s = shorts.get()
                        out[2 * i] = s; out[2 * i + 1] = s
                    }
                    2 -> shorts.get(out, 0, frameCount * 2)
                    else -> for (i in 0 until frameCount) {
                        val l = shorts.get(); val r = shorts.get()
                        repeat(channels - 2) { shorts.get() }
                        out[2 * i] = l; out[2 * i + 1] = r
                    }
                }
            }
        }
        return out to frameCount
    }

    private fun floatToShort(value: Float): Short =
        (value.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()

    override fun close() {
        cancelled = true
        runCatching { download?.close() }
    }

    companion object {
        const val SAMPLE_RATE = 44100
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }

    private class StereoResampler(
        private val sourceRate: Int,
        private val targetRate: Int,
        private val emit: (ShortArray, Int) -> Unit,
    ) {
        private val step = sourceRate.toDouble() / targetRate.toDouble()
        private var buffer = ShortArray(8192 * 2)
        private var bufferFrames = 0
        private var bufferStart = 0L
        private var position = 0.0
        private val output = ShortArray(4096 * 2)
        private var outputFrames = 0

        fun process(frames: ShortArray, count: Int) {
            if (count <= 0) return
            if (sourceRate == targetRate) {
                emit(frames, count)
                return
            }
            ensureCapacity(bufferFrames + count)
            System.arraycopy(frames, 0, buffer, bufferFrames * 2, count * 2)
            bufferFrames += count
            drain(finishing = false)
        }

        fun finish() {
            if (sourceRate == targetRate) return
            drain(finishing = true)
            flushOutput()
        }

        private fun drain(finishing: Boolean) {
            val last = bufferStart + bufferFrames - 1
            while (true) {
                val index = floor(position).toLong()
                if (index > last) break
                if (!finishing && index + 2 > last) break

                val t = (position - index).toFloat()
                val i0 = max(bufferStart, index - 1)
                val i1 = min(last, max(bufferStart, index))
                val i2 = min(last, index + 1)
                val i3 = min(last, index + 2)

                val base0 = ((i0 - bufferStart).toInt()) * 2
                val base1 = ((i1 - bufferStart).toInt()) * 2
                val base2 = ((i2 - bufferStart).toInt()) * 2
                val base3 = ((i3 - bufferStart).toInt()) * 2

                output[outputFrames * 2] = cubic(buffer[base0].toInt(), buffer[base1].toInt(), buffer[base2].toInt(), buffer[base3].toInt(), t).toShort()
                output[outputFrames * 2 + 1] = cubic(buffer[base0 + 1].toInt(), buffer[base1 + 1].toInt(), buffer[base2 + 1].toInt(), buffer[base3 + 1].toInt(), t).toShort()

                outputFrames++
                if (outputFrames == 4096) flushOutput()
                position += step
            }
            compact()
        }

        private fun flushOutput() {
            if (outputFrames > 0) {
                emit(output, outputFrames)
                outputFrames = 0
            }
        }

        private fun compact() {
            val keepFrom = max(bufferStart, floor(position).toLong() - 1)
            val drop = (keepFrom - bufferStart).toInt()
            if (drop < 2048 || drop > bufferFrames) return
            System.arraycopy(buffer, drop * 2, buffer, 0, (bufferFrames - drop) * 2)
            bufferFrames -= drop
            bufferStart = keepFrom
        }

        private fun ensureCapacity(requiredFrames: Int) {
            if (requiredFrames * 2 <= buffer.size) return
            var newSize = buffer.size
            while (newSize < requiredFrames * 2) newSize *= 2
            buffer = buffer.copyOf(newSize)
        }

        private fun cubic(y0: Int, y1: Int, y2: Int, y3: Int, t: Float): Int {
            val a = -0.5f * y0 + 1.5f * y1 - 1.5f * y2 + 0.5f * y3
            val b = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3
            val c = -0.5f * y0 + 0.5f * y2
            val d = y1.toFloat()
            return (((a * t + b) * t + c) * t + d).roundToInt().coerceIn(-32768, 32767)
        }
    }
}
