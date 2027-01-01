package com.opentune.playback.karaoke

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.min

/**
 * Random-access view of a karaoke WAV that may still be growing.
 */
interface KaraokeByteSource : Closeable {
    val length: Long
    val availableBytes: Long
    val isFinished: Boolean
    val failure: Throwable?
    fun awaitAtLeast(bytes: Long, timeoutMs: Long = 120_000L): Boolean
    fun readAt(position: Long, destination: ByteArray, offset: Int, size: Int): Int
    override fun close()
}

/** Delegating view whose [close] is a no-op so the player cannot tear down a live render. */
class NonClosingByteSource(private val delegate: KaraokeByteSource) : KaraokeByteSource by delegate {
    override fun close() = Unit
}

/** A finished WAV in the temporary karaoke cache. Each open gets its own channel. */
class FileByteSource(private val file: File) : KaraokeByteSource {

    private val raf: RandomAccessFile = RandomAccessFile(file, "r")
    private val channel: FileChannel = raf.channel

    override val length: Long = file.length()
    override val availableBytes: Long get() = length
    override val isFinished: Boolean get() = true
    override val failure: Throwable? get() = null

    override fun awaitAtLeast(bytes: Long, timeoutMs: Long): Boolean = bytes <= length

    override fun readAt(position: Long, destination: ByteArray, offset: Int, size: Int): Int {
        if (position >= length || size <= 0) return -1
        val wanted = min(size.toLong(), length - position).toInt()
        val buffer = ByteBuffer.wrap(destination, offset, wanted)
        var total = 0
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, position + total)
            if (read <= 0) break
            total += read
        }
        return if (total <= 0) -1 else total
    }

    override fun close() {
        runCatching { channel.close() }
        runCatching { raf.close() }
    }
}
