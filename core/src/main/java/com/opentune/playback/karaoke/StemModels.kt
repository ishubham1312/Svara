package com.opentune.playback.karaoke

import android.content.Context
import java.io.File

/**
 * The two Spleeter 2-stem graphs ship inside the APK (from :core assets). They are copied to app
 * storage once so ONNX Runtime can memory-map them; the APK copy is kept uncompressed by
 * `androidResources.noCompress`.
 */
object StemModels {

    data class Files(val vocals: File, val accompaniment: File)

    private const val VOCALS = "vocals.fp16.onnx"
    private const val ACCOMPANIMENT = "accompaniment.fp16.onnx"

    @Volatile
    private var cached: Files? = null

    fun ensure(context: Context): Files {
        cached?.let { if (it.vocals.isFile && it.accompaniment.isFile) return it }
        synchronized(this) {
            cached?.let { if (it.vocals.isFile && it.accompaniment.isFile) return it }
            val dir = File(context.filesDir, "stem-models").apply { mkdirs() }
            val files = Files(
                vocals = copyAsset(context, VOCALS, dir),
                accompaniment = copyAsset(context, ACCOMPANIMENT, dir),
            )
            cached = files
            return files
        }
    }

    private fun copyAsset(context: Context, name: String, dir: File): File {
        val target = File(dir, name)
        val expected = runCatching { context.assets.openFd(name).length }.getOrDefault(-1L)
        if (target.isFile && target.length() > 0L && (expected <= 0L || target.length() == expected)) {
            return target
        }
        val temp = File(dir, "$name.part")
        temp.delete()
        context.assets.open(name).use { input ->
            temp.outputStream().use { output -> input.copyTo(output, 1 shl 16) }
        }
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        return target
    }
}
