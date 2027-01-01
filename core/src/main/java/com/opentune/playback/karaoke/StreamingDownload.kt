package com.opentune.playback.karaoke

import android.media.MediaDataSource
import com.opentune.data.Http
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Downloads an HTTP audio stream into a temp file while `MediaExtractor` consumes it progressively.
 * Reuses OpenTune's shared OkHttp stack so googlevideo accepts the exact minting connection context.
 */
class StreamingDownload(
    private val url: String,
    private val headers: Map<String, String>,
    val contentLength: Long?,
    file: File,
) : Closeable {

    companion object {
        private val client: OkHttpClient by lazy {
            Http.client.newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }

    private val raf: RandomAccessFile
    private val channel: FileChannel
    private val lock = Object()

    @Volatile
    var availableBytes: Long = 0L
        private set

    @Volatile
    var totalContentLength: Long? = contentLength
        private set

    @Volatile
    var finished: Boolean = false
        private set

    @Volatile
    var error: Throwable? = null
        private set

    @Volatile
    private var cancelled = false

    init {
        file.parentFile?.mkdirs()
        raf = RandomAccessFile(file, "rw").apply { setLength(0L) }
        channel = raf.channel
    }

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) { run() }
    }

    private fun run() {
        try {
            val request = Request.Builder()
                .url(url)
                .apply {
                    headers.forEach { (k, v) -> header(k, v) }
                    if (!headers.keys.any { it.equals("Accept", ignoreCase = true) }) {
                        header("Accept", "*/*")
                    }
                    if (contentLength != null && !headers.keys.any { it.equals("Range", ignoreCase = true) }) {
                        header("Range", "bytes=0-")
                    }
                }
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Stream download failed with HTTP ${response.code}")
                }
                val body = response.body
                val reportedLen = body.contentLength()
                if (totalContentLength == null && reportedLen > 0L) {
                    totalContentLength = reportedLen
                }
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (!cancelled) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        writeAt(buffer, read)
                    }
                }
            }
            synchronized(lock) {
                finished = true
                lock.notifyAll()
            }
        } catch (t: Throwable) {
            if (!cancelled) {
                synchronized(lock) {
                    error = t
                    finished = true
                    lock.notifyAll()
                }
            }
        }
    }

    private fun writeAt(buffer: ByteArray, length: Int) {
        synchronized(lock) {
            if (cancelled) return
            val byteBuffer = ByteBuffer.wrap(buffer, 0, length)
            var offset = availableBytes
            while (byteBuffer.hasRemaining()) {
                val written = channel.write(byteBuffer, offset)
                if (written <= 0) break
                offset += written
            }
            availableBytes = offset
            lock.notifyAll()
        }
    }

    fun awaitAtLeast(required: Long, timeoutMs: Long = 180_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (availableBytes < required && !finished && error == null && !cancelled) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) return false
                lock.wait(min(remaining, 250L))
            }
            return availableBytes >= required || (finished && availableBytes > 0L)
        }
    }

    fun readAt(position: Long, destination: ByteArray, offset: Int, length: Int): Int {
        val byteBuffer = ByteBuffer.wrap(destination, offset, length)
        var total = 0
        while (byteBuffer.hasRemaining()) {
            val read = channel.read(byteBuffer, position + total)
            if (read <= 0) break
            total += read
        }
        return total
    }

    override fun close() {
        synchronized(lock) {
            cancelled = true
            lock.notifyAll()
        }
        runCatching { channel.close() }
        runCatching { raf.close() }
    }
}

class GrowingMediaDataSource(private val download: StreamingDownload) : MediaDataSource() {

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size <= 0) return 0
        if (!download.awaitAtLeast(position + 1, 180_000L)) {
            download.error?.let { throw IOException("Stream download failed", it) }
            return -1
        }
        val available = download.availableBytes
        val toRead = min(size.toLong(), available - position).toInt()
        if (toRead <= 0) return -1
        return download.readAt(position, buffer, offset, toRead)
    }

    override fun getSize(): Long = download.totalContentLength ?: -1L

    override fun close() {
        download.close()
    }
}
