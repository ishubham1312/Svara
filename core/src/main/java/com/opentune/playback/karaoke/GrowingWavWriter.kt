package com.opentune.playback.karaoke

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Arrays
import kotlin.math.min

/**
 * PCM WAV writer that is readable while it is still being written.
 */
class GrowingWavWriter(
    val file: File,
    private val sampleRate: Int = 44100,
    private val channels: Int = 2,
    val expectedFrames: Long,
) : KaraokeByteSource {

    companion object {
        const val HEADER_BYTES = 44L
    }

    private val raf: RandomAccessFile
    private val channel: FileChannel
    private val lock = Object()
    private val scratch = ByteArray(4096 * 4)

    @Volatile
    var framesWritten: Long = 0L
        private set

    @Volatile
    private var finished = false

    @Volatile
    private var failureCause: Throwable? = null

    @Volatile
    private var closed = false

    override val length: Long = HEADER_BYTES + expectedFrames * channels * 2
    override val availableBytes: Long get() = HEADER_BYTES + framesWritten * channels * 2
    override val isFinished: Boolean get() = finished
    override val failure: Throwable? get() = failureCause

    init {
        file.parentFile?.mkdirs()
        raf = RandomAccessFile(file, "rw").apply { setLength(0L) }
        channel = raf.channel
        writeHeader(expectedFrames * channels * 2)
    }

    fun append(samples: ShortArray, frames: Int) {
        if (frames <= 0) return
        val limit = (expectedFrames - framesWritten).coerceAtLeast(0L).toInt()
        val count = min(frames, limit)
        if (count <= 0) return

        var offset = 0
        while (offset < count) {
            val block = min(4096, count - offset)
            val buffer = ByteBuffer.wrap(scratch).order(ByteOrder.LITTLE_ENDIAN)
            buffer.asShortBuffer().put(samples, offset * channels, block * channels)
            val bytes = ByteBuffer.wrap(scratch, 0, block * channels * 2)
            var position = HEADER_BYTES + framesWritten * channels * 2
            while (bytes.hasRemaining()) {
                val written = channel.write(bytes, position)
                if (written <= 0) break
                position += written
            }
            framesWritten += block
            offset += block
        }
        synchronized(lock) { lock.notifyAll() }
    }

    fun finish() {
        if (finished) return
        if (framesWritten < expectedFrames) {
            var remaining = expectedFrames - framesWritten
            Arrays.fill(scratch, 0)
            var position = HEADER_BYTES + framesWritten * channels * 2
            while (remaining > 0) {
                val block = min(4096L, remaining)
                val bytes = ByteBuffer.wrap(scratch, 0, (block * channels * 2).toInt())
                while (bytes.hasRemaining()) {
                    val written = channel.write(bytes, position)
                    if (written <= 0) break
                    position += written
                }
                remaining -= block
            }
            framesWritten = expectedFrames
        }
        patchHeader(expectedFrames * channels * 2)
        synchronized(lock) {
            finished = true
            lock.notifyAll()
        }
    }

    fun fail(t: Throwable) {
        synchronized(lock) {
            failureCause = t
            finished = true
            lock.notifyAll()
        }
    }

    override fun awaitAtLeast(bytes: Long, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (availableBytes < bytes && !finished && failureCause == null && !closed) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) return false
                lock.wait(min(remaining, 250L))
            }
            return availableBytes >= bytes
        }
    }

    override fun readAt(position: Long, destination: ByteArray, offset: Int, size: Int): Int {
        if (size <= 0 || position >= length) return -1
        val buffer = ByteBuffer.wrap(destination, offset, size)
        var total = 0
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, position + total)
            if (read <= 0) break
            total += read
        }
        return if (total <= 0) -1 else total
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            lock.notifyAll()
        }
        runCatching { channel.close() }
        runCatching { raf.close() }
    }

    private fun writeHeader(dataSize: Long) {
        val header = ByteBuffer.allocate(HEADER_BYTES.toInt()).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt((36 + dataSize).toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(sampleRate * channels * 2)
        header.putShort((channels * 2).toShort())
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize.toInt())
        header.flip()
        var position = 0L
        while (header.hasRemaining()) {
            position += channel.write(header, position)
        }
    }

    private fun patchHeader(dataSize: Long) {
        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt((36 + dataSize).toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.flip()
        var position = 4L
        while (header.hasRemaining()) {
            position += channel.write(header, position)
        }
        val dataChunk = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        dataChunk.putInt(dataSize.toInt())
        dataChunk.flip()
        var dataPosition = 40L
        while (dataChunk.hasRemaining()) {
            dataPosition += channel.write(dataChunk, dataPosition)
        }
    }
}
