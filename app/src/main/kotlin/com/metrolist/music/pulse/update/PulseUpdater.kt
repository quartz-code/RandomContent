package com.metrolist.music.pulse.update

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.metrolist.music.BuildConfig
import com.metrolist.music.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Pulse: updates without hunting for the APK. Asks GitHub for a newer `build-N`, downloads its
 * Pulse.apk into the cache and hands it to the system installer; every build is signed with the
 * same key, so it installs over this one and keeps everything.
 *
 * One state for the whole app: the download goes on when the dialog is closed or the screen
 * turns, and the dialog and the settings screen show the same progress.
 */
object PulseUpdater {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val update: PulseReleases.Update) : State
        data class Downloading(val update: PulseReleases.Update, val bytes: Long, val fallback: Boolean) : State
        data class Ready(val update: PulseReleases.Update, val file: File) : State
        data class Failed(val update: PulseReleases.Update?, val message: Int = R.string.pulse_update_download_failed, val status: Int = 0) : State
    }

    /** This build's number from CI; 0 for a build made by hand, which is never offered updates. */
    val currentBuild: Int get() = BuildConfig.PULSE_BUILD

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The start-up offer is made once a run: "Later" holds until Pulse is started again. */
    var offeredThisRun = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val checks = kotlinx.coroutines.sync.Mutex()
    private val downloader = ApkDownload()

    /** Looks for a newer build; null when there is none or GitHub could not be reached. */
    suspend fun checkForUpdate(testBuilds: Boolean): PulseReleases.Update? = withContext(Dispatchers.IO) {
        checks.withLock {
            (state.value as? State.Downloading)?.let { return@withContext it.update }
            val previous = state.value
            if (previous is State.Downloading || !_state.compareAndSet(previous, State.Checking)) return@withContext null
            val update = runCatching {
                PulseReleases.update(PulseReleases.parse(get(PulseReleases.API)), currentBuild, testBuilds, needApk = true)
            }
            _state.value = update.fold(
                onSuccess = { found -> found?.let { State.Available(it) } ?: State.UpToDate },
                onFailure = { State.Failed(null) },
            )
            update.getOrNull()
        }
    }

    /** Downloads the update, then opens the installer; a file already downloaded is reused. */
    fun install(context: Context, update: PulseReleases.Update) {
        val app = context.applicationContext
        (state.value as? State.Ready)?.takeIf { it.file.isFile && it.update.release.build == update.release.build }?.let {
            openInstaller(app, it.file)
            return
        }
        val before = state.value
        if (before is State.Downloading || before is State.Checking ||
            !_state.compareAndSet(before, State.Downloading(update, 0, false))
        ) return
        scope.launch {
            val file = File(app.cacheDir, "updates/Pulse-${update.release.build}.apk")
            try {
                downloader.fetch(update.release, file, currentBuild) { bytes, fallback ->
                    _state.value = State.Downloading(update, bytes, fallback)
                }
                _state.value = State.Ready(update, file)
                withContext(Dispatchers.Main) { openInstaller(app, file) }
            } catch (error: Exception) {
                val message = when (error) {
                    is ApkDownload.InvalidFile -> R.string.pulse_update_invalid
                    is ApkDownload.NoSpace -> R.string.pulse_update_space
                    is ApkDownload.HttpError -> R.string.pulse_update_http
                    is java.io.InterruptedIOException -> R.string.pulse_update_timeout
                    else -> R.string.pulse_update_download_failed
                }
                _state.value = State.Failed(update, message, (error as? ApkDownload.HttpError)?.status ?: 0)
            }
        }
    }

    /**
     * The system installer. Android asks once whether Pulse may install apps: until then the
     * settings switch for that opens instead, and the listener comes back and taps install again.
     */
    private fun openInstaller(context: Context, file: File) {
        runCatching {
            val intent = if (!context.packageManager.canRequestPackageInstalls()) {
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
            } else {
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", file), "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { _state.value = State.Failed((_state.value as? State.Ready)?.update, R.string.pulse_update_installer_error) }
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            // GitHub refuses API requests without a User-Agent.
            setRequestProperty("User-Agent", "Pulse/${currentBuild}")
        }

    private fun get(url: String): String {
        val connection = open(url)
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) { "GitHub: ${connection.responseCode}" }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
