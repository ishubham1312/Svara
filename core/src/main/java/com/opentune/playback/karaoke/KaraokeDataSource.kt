package com.opentune.playback.karaoke

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import kotlin.math.min

/**
 * Serves `karaoke://render/<id>` directly from the growing or cached instrumental WAV.
 */
@OptIn(UnstableApi::class)
class KaraokeDataSourceFactory(
    private val manager: KaraokeRenderManager,
) : DataSource.Factory {
    override fun createDataSource(): DataSource = KaraokeDataSource(manager)
}

@OptIn(UnstableApi::class)
private class KaraokeDataSource(
    private val manager: KaraokeRenderManager,
) : DataSource {

    private var source: KaraokeByteSource? = null
    private var position = 0L
    private var uri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) = Unit

    override fun open(dataSpec: DataSpec): Long {
        closeSource()
        uri = dataSpec.uri
        if (dataSpec.uri.scheme != KaraokeEngine.KARAOKE_SCHEME) {
            throw IOException("Unsupported karaoke URI: ${dataSpec.uri}")
        }
        val trackId = dataSpec.uri.lastPathSegment
            ?: throw IOException("Malformed karaoke URI")
        val live = manager.byteSource(trackId)
            ?: throw IOException("Karaoke audio is not ready for this track")
        source = live
        position = dataSpec.position.coerceAtLeast(0L)
        return live.length - position
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val live = source ?: return C.RESULT_END_OF_INPUT
        if (length == 0) return 0
        if (position >= live.length) return C.RESULT_END_OF_INPUT

        while (true) {
            if (!live.awaitAtLeast(position + 1, 120_000L)) {
                live.failure?.let { throw IOException("Karaoke generation failed", it) }
                if (live.isFinished) return C.RESULT_END_OF_INPUT
                throw IOException("Karaoke generation stalled")
            }
            val available = live.availableBytes
            if (available <= position) {
                if (live.isFinished) return C.RESULT_END_OF_INPUT
                continue
            }
            val wanted = min(length.toLong(), available - position).toInt()
            val read = live.readAt(position, buffer, offset, wanted)
            if (read > 0) {
                position += read
                return read
            }
            if (live.isFinished) return C.RESULT_END_OF_INPUT
        }
    }

    override fun getUri(): Uri? = uri

    override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()

    override fun close() {
        closeSource()
        uri = null
    }

    private fun closeSource() {
        source?.let { runCatching { it.close() } }
        source = null
    }
}
