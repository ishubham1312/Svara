package com.opentune.playback.karaoke

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.min

/**
 * Interleaved stereo 16-bit PCM that grows while the decoder is still running.
 */
class ProgressivePcmFile(val file: File) : Closeable {

    private val raf: RandomAccessFile
    private val channel: FileChannel
    private val lock = Object()
    private val scratch = ByteArray(4096 * 4)

    @Volatile
    var framesAvailable: Long = 0L
        private set

    @Volatile
    var totalFrames: Long = 0L
        private set

    @Volatile
    var expectedFrames: Long = 0L
        private set

    @Volatile
    var finished: Boolean = false
        private set

    @Volatile
    var error: Throwable? = null
        private set

    @Volatile
    private var closed = false

    init {
        file.parentFile?.mkdirs()
        raf = RandomAccessFile(file, "rw").apply { setLength(0L) }
        channel = raf.channel
    }

    fun append(samples: ShortArray, frames: Int) {
        if (frames <= 0) return
        var offset = 0
        while (offset < frames) {
            val count = min(4096, frames - offset)
            val buffer = ByteBuffer.wrap(scratch).order(ByteOrder.LITTLE_ENDIAN)
            buffer.asShortBuffer().put(samples, offset * 2, count * 2)
            val bytes = ByteBuffer.wrap(scratch, 0, count * 4)
            var position = framesAvailable * 4L
            while (bytes.hasRemaining()) {
                val written = channel.write(bytes, position)
                if (written <= 0) break
                position += written
            }
            framesAvailable += count
            offset += count
        }
        synchronized(lock) { lock.notifyAll() }
    }

    fun setExpectedFrames(frames: Long) {
        if (frames <= 0L) return
        synchronized(lock) {
            expectedFrames = frames
            lock.notifyAll()
        }
    }

    fun awaitExpectedFrames(timeoutMs: Long = 45_000L): Long {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (expectedFrames <= 0L && !finished && error == null && !closed) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) break
                lock.wait(min(remaining, 250L))
            }
            return expectedFrames
        }
    }

    fun finish() {
        synchronized(lock) {
            totalFrames = framesAvailable
            finished = true
            lock.notifyAll()
        }
    }

    fun fail(t: Throwable) {
        synchronized(lock) {
            error = t
            finished = true
            lock.notifyAll()
        }
    }

    fun awaitFrames(
        required: Long,
        timeoutMs: Long = 180_000L,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (framesAvailable < required && !finished && error == null && !closed) {
                if (isCancelled()) return false
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) return false
                lock.wait(min(remaining, 250L))
            }
            return framesAvailable >= required || (finished && framesAvailable > 0L)
        }
    }

    fun readChunk(startFrame: Long, destination: ShortArray, frames: Int): Int {
        if (frames <= 0) return 0
        val available = synchronized(lock) { framesAvailable }
        val count = min(frames.toLong(), available - startFrame).coerceAtLeast(0L).toInt()
        if (count <= 0) return 0

        val bytes = ByteArray(count * 4)
        val buffer = ByteBuffer.wrap(bytes)
        var read = 0
        while (buffer.hasRemaining()) {
            val n = channel.read(buffer, startFrame * 4L + read)
            if (n <= 0) break
            read += n
        }
        val shorts = ByteBuffer.wrap(bytes, 0, read).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        shorts.get(destination, 0, min(count * 2, shorts.remaining()))
        return count
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            lock.notifyAll()
        }
        runCatching { channel.close() }
        runCatching { raf.close() }
    }
}
