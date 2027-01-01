package com.opentune.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.opentune.core.BuildConfig
import com.opentune.data.DebugLog as Log
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Downloads a release's APK (optionally in the background with a live progress
 * notification via WorkManager) and hands it to Android's package installer as
 * soon as the download completes and passes SHA-256 verification.
 */
object Updater {
    private const val TAG = "Updater"
    private const val WORK_DOWNLOAD = "svara-update-download"
    private const val CHANNEL_PROGRESS = "update_downloads"
    private const val CHANNEL_DONE = "updates"
    private const val NOTIF_PROGRESS_ID = 41_201
    private const val NOTIF_DONE_ID = 41_202

    private const val KEY_VERSION = "version"
    private const val KEY_PAGE = "page"
    private const val KEY_NOTES = "notes"
    private const val KEY_APK_NAME = "apk_name"
    private const val KEY_APK_URL = "apk_url"
    private const val KEY_APK_BYTES = "apk_bytes"
    private const val KEY_APK_SHA = "apk_sha"
    private const val KEY_SUMS_URL = "sums_url"
    private const val EXTRA_APK_PATH = "apk_path"

    sealed interface DownloadState {
        data object Idle : DownloadState
        data class Downloading(
            val release: UpdateCheck.Release,
            val progress: Float,
            val downloadedBytes: Long,
            val totalBytes: Long,
            val speedBytesPerSec: Long,
        ) : DownloadState
        data class Verifying(val release: UpdateCheck.Release) : DownloadState
        data class Installing(val release: UpdateCheck.Release, val file: File) : DownloadState
        data class Failed(val release: UpdateCheck.Release, val message: String) : DownloadState
    }

    private val _downloadState = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val downloadState: StateFlow<DownloadState> = _downloadState.asStateFlow()

    /** Whether Android lets the app install apps; if not, [allowInstallsIntent] opens the switch. */
    fun canInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun allowInstallsIntent(context: Context) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())

    private fun dir(context: Context) = File(context.cacheDir, "updates")
    private val VERSION_IN_NAME = Regex("""^(?:Svara|NepTune|OpenTune)-v([0-9][0-9.]*)(?:-(?!TV-|Wear-)[A-Za-z0-9_\-]+)?\.apk$""", RegexOption.IGNORE_CASE)

    /** The version an update APK's file name carries (e.g. 1.2.0 in Svara-v1.2.0.apk). */
    internal fun versionOf(fileName: String): String? = VERSION_IN_NAME.find(fileName)?.groupValues?.get(1)

    /** Starts downloading [release] in a WorkManager foreground job with live notification progress. */
    fun startDownload(context: Context, release: UpdateCheck.Release) {
        val apk = release.apk ?: return
        val app = context.applicationContext
        _downloadState.value = DownloadState.Downloading(release, 0f, 0L, apk.bytes, 0L)
        val input = workDataOf(
            KEY_VERSION to release.version,
            KEY_PAGE to release.page,
            KEY_NOTES to release.notes,
            KEY_APK_NAME to apk.name,
            KEY_APK_URL to apk.url,
            KEY_APK_BYTES to apk.bytes,
            KEY_APK_SHA to apk.sha256.orEmpty(),
            KEY_SUMS_URL to release.sums?.url.orEmpty(),
        )
        val req = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(input)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK_DOWNLOAD, ExistingWorkPolicy.REPLACE, req)
    }

    /** Cancels any active background download and clears its notification. */
    fun cancelDownload(context: Context) {
        val app = context.applicationContext
        runCatching { WorkManager.getInstance(app).cancelUniqueWork(WORK_DOWNLOAD) }
        runCatching { NotificationManagerCompat.from(app).cancel(NOTIF_PROGRESS_ID) }
        _downloadState.value = DownloadState.Idle
    }

    fun clearDownloadState() {
        if (_downloadState.value !is DownloadState.Downloading && _downloadState.value !is DownloadState.Verifying) {
            _downloadState.value = DownloadState.Idle
        }
    }

    /** Update APKs kept from earlier downloads, in bytes. */
    fun cachedBytes(context: Context): Long =
        dir(context).listFiles().orEmpty().sumOf { it.length() }

    /** Deletes every downloaded update APK. */
    fun deleteCached(context: Context): Boolean = dir(context).deleteRecursively()

    /**
     * Deletes downloads this version no longer needs: the APK of the
     * version now installed (or an older one), and unfinished downloads.
     */
    fun clearInstalled(context: Context) {
        dir(context).listFiles().orEmpty().forEach { f ->
            val version = versionOf(f.name)
            if (version == null || !UpdateCheck.isNewer(version, BuildConfig.VERSION_NAME)) f.delete()
        }
    }

    /**
     * Downloads [release]'s APK into the cache, reporting progress metrics;
     * checks SHA-256 (asset digest or SHA256SUMS.txt) and returns the file.
     * Reuses a valid cached APK for the same release without re-downloading.
     */
    suspend fun download(
        context: Context,
        release: UpdateCheck.Release,
        onProgress: (Float) -> Unit,
    ): File = downloadWithMetrics(context, release) { progress, _, _, _ -> onProgress(progress) }

    suspend fun downloadWithMetrics(
        context: Context,
        release: UpdateCheck.Release,
        onVerifying: () -> Unit = {},
        onProgress: (progress: Float, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val apk = release.apk ?: throw IOException("This release has no APK for this phone")
        val dir = dir(context).apply { mkdirs() }
        // Only this release's APK is worth keeping.
        dir.listFiles().orEmpty().filter { it.name != apk.name }.forEach { it.delete() }
        val target = File(dir, apk.name)
        if (target.isFile && target.length() > 0 && (apk.bytes <= 0 || target.length() == apk.bytes)) {
            onVerifying()
            val expected = apk.sha256 ?: release.sums?.let { runCatching { listedSum(it, apk.name) }.getOrNull() }
            if (expected == null || expected.equals(sha256(target), ignoreCase = true)) {
                onProgress(1f, target.length(), target.length(), 0L)
                return@withContext target
            }
            target.delete()
        }
        val part = File(dir, apk.name + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        Http.client.newCall(Request.Builder().url(apk.url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("GitHub answered ${r.code}")
            val body = r.body ?: throw IOException("Empty download")
            val total = body.contentLength().takeIf { it > 0 } ?: apk.bytes
            val startMs = android.os.SystemClock.elapsedRealtime()
            var lastReportMs = 0L
            body.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        val nowMs = android.os.SystemClock.elapsedRealtime()
                        if (nowMs - lastReportMs >= 200L || (total > 0 && done >= total)) {
                            val elapsedSec = ((nowMs - startMs).coerceAtLeast(1L)) / 1000.0
                            val speed = (done / elapsedSec).toLong()
                            val pct = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                            onProgress(pct, done, total, speed)
                            lastReportMs = nowMs
                        }
                    }
                }
            }
        }
        // Cut short, with no checksum to catch it, it went to the installer and failed there.
        if (apk.bytes > 0 && part.length() != apk.bytes) {
            part.delete()
            throw IOException("The download stopped before the end; try again")
        }
        onVerifying()
        val actual = digest.digest().hex()
        val expected = apk.sha256 ?: release.sums?.let { runCatching { listedSum(it, apk.name) }.getOrNull() }
        if (expected != null && !expected.equals(actual, ignoreCase = true)) {
            part.delete()
            throw IOException("The download is damaged (checksum mismatch)")
        }
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) throw IOException("Couldn't save the download")
        target
    }

    private fun listedSum(sums: UpdateCheck.Asset, fileName: String): String? =
        Http.client.newCall(Request.Builder().url(sums.url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Couldn't fetch the checksums (${r.code})")
            expectedSum(r.body?.string().orEmpty(), fileName)
        }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().hex()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** The hash `sha256sum` lists for [fileName]. */
    internal fun expectedSum(sums: String, fileName: String): String? =
        sums.lineSequence().map { it.trim().split(Regex("\\s+"), limit = 2) }
            .firstOrNull { it.size == 2 && it[1].removePrefix("*") == fileName }
            ?.get(0)

    /** Starts installing [apk]; Android asks the user to confirm. */
    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val status = PendingIntent.getBroadcast(
                    context,
                    id,
                    Intent(context, StatusReceiver::class.java),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                session.commit(status.intentSender)
            }
        } catch (e: Exception) {
            // A session left open holds its copy of the APK until Android clears it, days later.
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_PROGRESS) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, com.opentune.i18n.Tr.t("Update downloads"), NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows progress while downloading a Svara update"
                    setShowBadge(false)
                },
            )
        }
        if (nm.getNotificationChannel(CHANNEL_DONE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, com.opentune.i18n.Tr.t("App updates"), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }

    private fun progressForeground(
        context: Context,
        release: UpdateCheck.Release,
        progress: Float,
        downloaded: Long,
        total: Long,
        speedBps: Long,
        verifying: Boolean = false,
    ): ForegroundInfo {
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context,
            NOTIF_PROGRESS_ID,
            AppHooks.openApp(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancel = PendingIntent.getBroadcast(
            context,
            NOTIF_PROGRESS_ID + 1,
            Intent(context, CancelReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pct = (progress * 100).toInt().coerceIn(0, 100)
        val text = when {
            verifying -> com.opentune.i18n.Tr.t("Verifying download…")
            total > 0 -> {
                val doneStr = Formatter.formatShortFileSize(context, downloaded)
                val totalStr = Formatter.formatShortFileSize(context, total)
                val speedStr = if (speedBps > 0) " · ${Formatter.formatShortFileSize(context, speedBps)}/s" else ""
                "$pct% · $doneStr / $totalStr$speedStr"
            }
            downloaded > 0 -> Formatter.formatShortFileSize(context, downloaded)
            else -> com.opentune.i18n.Tr.t("Starting download…")
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(com.opentune.core.R.drawable.ic_stat_opentune)
            .setContentTitle(com.opentune.i18n.Tr.f("Downloading Svara {0}", release.version))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, pct, verifying || total <= 0)
            .setContentIntent(open)
            .addAction(0, com.opentune.i18n.Tr.t("Cancel"), cancel)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIF_PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIF_PROGRESS_ID, notification)
        }
    }

    private fun notifyReadyToInstall(context: Context, release: UpdateCheck.Release, file: File) {
        if (!com.opentune.data.releases.NewReleases.canNotify(context)) return
        ensureChannels(context)
        val installIntent = PendingIntent.getBroadcast(
            context,
            NOTIF_DONE_ID,
            Intent(context, InstallReceiver::class.java).putExtra(EXTRA_APK_PATH, file.absolutePath),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(com.opentune.core.R.drawable.ic_stat_opentune)
            .setContentTitle(com.opentune.i18n.Tr.f("Svara {0} ready to install", release.version))
            .setContentText(com.opentune.i18n.Tr.t("Tap to install the downloaded update"))
            .setContentIntent(installIntent)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIF_DONE_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to post update ready notification", e)
        }
    }

    /** Background APK downloader with live foreground notification and automatic install on finish. */
    class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun getForegroundInfo(): ForegroundInfo {
            val release = readRelease() ?: return ForegroundInfo(
                NOTIF_PROGRESS_ID,
                NotificationCompat.Builder(applicationContext, CHANNEL_PROGRESS)
                    .setSmallIcon(com.opentune.core.R.drawable.ic_stat_opentune)
                    .setContentTitle("Downloading Svara update")
                    .setOngoing(true)
                    .build(),
            )
            return progressForeground(applicationContext, release, 0f, 0L, release.apk?.bytes ?: 0L, 0L)
        }

        private fun readRelease(): UpdateCheck.Release? {
            val version = inputData.getString(KEY_VERSION) ?: return null
            val apkName = inputData.getString(KEY_APK_NAME) ?: return null
            val apkUrl = inputData.getString(KEY_APK_URL) ?: return null
            val apkBytes = inputData.getLong(KEY_APK_BYTES, 0L)
            val apkSha = inputData.getString(KEY_APK_SHA)?.takeIf { it.isNotBlank() }
            val sumsUrl = inputData.getString(KEY_SUMS_URL)?.takeIf { it.isNotBlank() }
            return UpdateCheck.Release(
                version = version,
                page = inputData.getString(KEY_PAGE).orEmpty().ifBlank { UpdateCheck.RELEASES_PAGE },
                notes = inputData.getString(KEY_NOTES).orEmpty(),
                apk = UpdateCheck.Asset(apkName, apkUrl, apkBytes, apkSha),
                sums = sumsUrl?.let { UpdateCheck.Asset("SHA256SUMS.txt", it, 0) },
            )
        }

        override suspend fun doWork(): Result {
            val release = readRelease() ?: return Result.failure()
            runCatching { setForeground(progressForeground(applicationContext, release, 0f, 0L, release.apk?.bytes ?: 0L, 0L)) }
            return try {
                var lastNotifMs = 0L
                val file = downloadWithMetrics(
                    context = applicationContext,
                    release = release,
                    onVerifying = {
                        _downloadState.value = DownloadState.Verifying(release)
                        runCatching { setForegroundAsync(progressForeground(applicationContext, release, 1f, release.apk?.bytes ?: 0L, release.apk?.bytes ?: 0L, 0L, verifying = true)) }
                    },
                    onProgress = { pct, done, total, speed ->
                        _downloadState.value = DownloadState.Downloading(release, pct, done, total, speed)
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastNotifMs >= 500L || pct >= 1f) {
                            lastNotifMs = now
                            runCatching { setForegroundAsync(progressForeground(applicationContext, release, pct, done, total, speed)) }
                        }
                    },
                )
                _downloadState.value = DownloadState.Installing(release, file)
                notifyReadyToInstall(applicationContext, release, file)
                runCatching { NotificationManagerCompat.from(applicationContext).cancel(NOTIF_PROGRESS_ID) }
                withContext(Dispatchers.IO) { install(applicationContext, file) }
                Result.success()
            } catch (e: CancellationException) {
                runCatching { NotificationManagerCompat.from(applicationContext).cancel(NOTIF_PROGRESS_ID) }
                _downloadState.value = DownloadState.Idle
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update download failed", e)
                runCatching { NotificationManagerCompat.from(applicationContext).cancel(NOTIF_PROGRESS_ID) }
                val message = e.message ?: "Download failed"
                _downloadState.value = DownloadState.Failed(release, message)
                Result.failure()
            }
        }
    }

    /** Handles Cancel button on the download progress notification. */
    class CancelReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            cancelDownload(context)
        }
    }

    /** Handles tapping the "ready to install" notification. */
    class InstallReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val path = intent.getStringExtra(EXTRA_APK_PATH) ?: return
            val file = File(path)
            if (!file.isFile) return
            runCatching { NotificationManagerCompat.from(context).cancel(NOTIF_DONE_ID) }
            runCatching { install(context, file) }.onFailure {
                Pills.error(it.message ?: "Couldn't open installer", context)
            }
        }
    }

    /** The installer's answers: the confirmation to show, or why it failed. */
    class StatusReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        ?.let { runCatching { context.startActivity(it) } }
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    _downloadState.value = DownloadState.Idle
                }
                else -> {
                    val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    Log.w(TAG, "Install failed: $status $message")
                    val text = when (status) {
                        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                            "This update is signed differently from the installed app. Uninstall Svara, then install the update."
                        PackageInstaller.STATUS_FAILURE_ABORTED -> "Update cancelled"
                        PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough space for the update"
                        else -> "Update failed${message?.let { ": $it" } ?: ""}"
                    }
                    _downloadState.value = DownloadState.Idle
                    Pills.error(text, context)
                }
            }
        }
    }
}
