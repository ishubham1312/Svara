package com.opentune.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.opentune.BuildConfig
import com.opentune.data.UpdateCheck
import com.opentune.data.Updater
import com.opentune.ui.components.FloatingCard
import com.opentune.ui.components.ReleaseHero
import com.opentune.ui.components.ReleaseNotes
import com.opentune.ui.components.SvaraAppIconBadge
import com.opentune.ui.theme.AppIcons
import com.opentune.ui.theme.AppShapes
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import com.opentune.ui.theme.tabular
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Downloading a release's APK and handing it to Android's installer, with the
 * progress and the error to show: used by the mandatory update lock screen.
 */
internal class UpdateInstall(private val context: android.content.Context, private val scope: kotlinx.coroutines.CoroutineScope, found: UpdateCheck.Release) {
    /** Swapped for a newer release if one came out since it was found. */
    var release by mutableStateOf(found)
    var progress by mutableStateOf<Float?>(null)
    var error by mutableStateOf<String?>(null)
    var kept by mutableStateOf(Updater.cachedBytes(context))
    private var job: Job? = null

    fun start(onHandedOver: () -> Unit = {}) {
        if (!Updater.canInstall(context)) {
            runCatching { context.startActivity(Updater.allowInstallsIntent(context)) }
            error = "Allow Svara to install apps, then tap Update again."
            return
        }
        error = null
        progress = 0f
        job = scope.launch {
            try {
                release = UpdateCheck.newest(context, release)
                val file = Updater.download(context, release) { p -> progress = p }
                // Off the main thread: it copies the whole APK into the installer, which froze the screen.
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Updater.install(context, file) }
                onHandedOver()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Download failed"
            } finally {
                progress = null
                kept = Updater.cachedBytes(context)
            }
        }
    }

    fun cancel() { job?.cancel() }

    fun openReleasePage() {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, release.page.toUri())) }
    }
}

@Composable
internal fun rememberUpdateInstall(found: UpdateCheck.Release): UpdateInstall {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(found) { UpdateInstall(context, scope, found) }
}

/**
 * A newer Svara release: shows release details, live download progress, a
 * "Run in background" button (keeps downloading via notification), "Later"
 * (reminds again in 1 day), and auto-launches the installer on completion.
 */
@Composable
fun UpdateDialog(found: UpdateCheck.Release, onDismiss: () -> Unit, onNotNow: (UpdateCheck.Release) -> Unit = { onDismiss() }) {
    val context = LocalContext.current
    val downloadState by Updater.downloadState.collectAsState()
    var permissionError by remember { mutableStateOf<String?>(null) }
    var kept by remember { mutableStateOf(Updater.cachedBytes(context)) }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        onDismiss()
    }

    val activeDownload = downloadState as? Updater.DownloadState.Downloading
    val verifying = downloadState as? Updater.DownloadState.Verifying
    val installing = downloadState as? Updater.DownloadState.Installing
    val failed = downloadState as? Updater.DownloadState.Failed

    val activeRelease = activeDownload?.release ?: verifying?.release ?: installing?.release ?: found
    val isBusy = activeDownload != null || verifying != null
    val apk = activeRelease.apk

    // Close the dialog cleanly once the installer is handed off.
    LaunchedEffect(installing?.file?.absolutePath) {
        if (installing != null) {
            kept = Updater.cachedBytes(context)
            onDismiss()
        }
    }

    fun startDownload() {
        if (apk == null) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, activeRelease.page.toUri())) }
            onDismiss()
            return
        }
        if (!Updater.canInstall(context)) {
            runCatching { context.startActivity(Updater.allowInstallsIntent(context)) }
            permissionError = "Allow Svara to install apps, then tap Update now again."
            return
        }
        permissionError = null
        Updater.startDownload(context, activeRelease)
    }

    fun moveToBackground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onDismiss()
        }
    }

    FloatingCard(
        onDismiss = {
            if (isBusy) moveToBackground() else onDismiss()
        },
        title = if (isBusy) "Downloading update" else "Svara update available",
        dismissible = true,
        actions = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                when {
                    isBusy -> {
                        Button(onClick = ::moveToBackground, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                            Text("Run in background", fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = { Updater.cancelDownload(context) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Cancel download")
                        }
                    }
                    failed != null -> {
                        Button(onClick = ::startDownload, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                            Text("Retry download", fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = {
                            Updater.clearDownloadState()
                            onNotNow(activeRelease)
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text("Later")
                        }
                    }
                    else -> {
                        Button(onClick = ::startDownload, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                            Text(if (apk == null) "Open release page" else "Update now", fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = { onNotNow(activeRelease) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Later")
                        }
                        Text(
                            "Reminds you again in 1 day",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        )
                    }
                }
            }
        },
    ) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ReleaseHero(
                activeRelease.version,
                com.opentune.i18n.Tr.f("Current version {0} (build {1})", BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
            )
            ReleaseNotes(activeRelease.notes)
            if (apk != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(AppShapes.large)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f), AppShapes.large)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SvaraAppIconBadge(size = 42.dp, corner = 11.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                when {
                                    verifying != null -> "Verifying integrity…"
                                    activeDownload != null -> "Downloading Svara ${activeRelease.version}"
                                    else -> "Svara v${activeRelease.version}"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val sizeLine = buildString {
                                if (apk.bytes > 0) append(Formatter.formatShortFileSize(context, apk.bytes))
                                else append("Ready to download")
                                if (apk.sha256 != null || activeRelease.sums != null) append(" · SHA-256 verified")
                            }
                            Text(sizeLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    when {
                        verifying != null -> {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(99.dp)))
                            Text("Checking SHA-256 checksum before installing…", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        activeDownload != null -> {
                            LinearProgressIndicator(
                                progress = { activeDownload.progress },
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(99.dp)),
                            )
                            val pct = (activeDownload.progress * 100).toInt().coerceIn(0, 100)
                            val details = buildString {
                                append("$pct%")
                                if (activeDownload.totalBytes > 0) {
                                    append(" · ${Formatter.formatShortFileSize(context, activeDownload.downloadedBytes)} / ${Formatter.formatShortFileSize(context, activeDownload.totalBytes)}")
                                } else if (activeDownload.downloadedBytes > 0) {
                                    append(" · ${Formatter.formatShortFileSize(context, activeDownload.downloadedBytes)}")
                                }
                                if (activeDownload.speedBytesPerSec > 0) {
                                    append(" · ${Formatter.formatShortFileSize(context, activeDownload.speedBytesPerSec)}/s")
                                }
                            }
                            Text(details, style = MaterialTheme.typography.labelMedium.tabular, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "You can move this download to the background — progress will stay in your notifications and the installer opens automatically when finished.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        kept > 0 -> {
                            TextButton(onClick = { Updater.deleteCached(context); kept = 0 }) {
                                Text(com.opentune.i18n.Tr.f("Remove saved update ({0})", Formatter.formatShortFileSize(context, kept)))
                            }
                        }
                    }
                }
            }
            ReleaseNotes(activeRelease.notes)
            (permissionError ?: failed?.message)?.let { msg ->
                Text(
                    msg,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().clip(AppShapes.medium)
                        .background(MaterialTheme.colorScheme.errorContainer).padding(16.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
