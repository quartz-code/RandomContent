package com.metrolist.music.pulse

import android.content.Context
import androidx.datastore.preferences.core.stringPreferencesKey
import com.metrolist.music.constants.PulseFeedMemoryKey
import com.metrolist.music.playback.MusicService
import androidx.datastore.preferences.core.Preferences
import com.metrolist.innertube.utils.parseCookieString
import com.metrolist.music.constants.AccountChannelHandleKey
import com.metrolist.music.constants.AccountEmailKey
import com.metrolist.music.constants.AccountNameKey
import com.metrolist.music.constants.DataSyncIdKey
import com.metrolist.music.constants.InnerTubeCookieKey
import com.metrolist.music.constants.LastFullSyncKey
import com.metrolist.music.db.InternalDatabase
import com.metrolist.music.utils.SYNC_SNAPSHOT_FILES
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.reconcileMarker
import com.metrolist.music.utils.safeDataStoreEdit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest

/**
 * Pulse: each YouTube Music account (and each channel of one) gets its own library on the phone —
 * likes, playlists, downloads list, history and play counts. The database of the account in use
 * lives at the usual place; the others wait in `files/accounts/<key>/` and come back on sign-in.
 * Downloaded audio stays shared in the download cache, so going back to an account is instant.
 *
 * Runs before Room opens the database: a sign-in or channel switch restarts the process, so the
 * swap always happens on a closed database.
 */
object AccountLibrary {
    private const val DIR = "accounts"
    private const val OWNER = "owner"

    internal sealed interface Plan {
        /** Signed out, or the library already belongs to this account. */
        data object Keep : Plan

        /** The library has no owner yet (the first start of this version, or after "clear data"): it becomes this account's, cleaned of what the account does not have. */
        data class Adopt(val key: String) : Plan

        data class Switch(val from: String, val to: String) : Plan
    }

    internal fun plan(owner: String?, current: String?): Plan = when {
        current == null || owner == current -> Plan.Keep
        owner == null -> Plan.Adopt(current)
        else -> Plan.Switch(owner, current)
    }

    /** Email and channel name the account; signed out, null. */
    internal fun accountKey(prefs: Preferences): String? {
        val cookie = prefs[InnerTubeCookieKey].orEmpty()
        if ("SAPISID" !in runCatching { parseCookieString(cookie) }.getOrDefault(emptyMap())) return null
        val dataSyncId = prefs[DataSyncIdKey].orEmpty().substringBefore("||")
        val who = prefs[AccountEmailKey].orEmpty().ifBlank { prefs[AccountChannelHandleKey].orEmpty() }.ifBlank { prefs[AccountNameKey].orEmpty() }
        if (who.isBlank() && dataSyncId.isBlank()) return null
        return keyOf("$who|$dataSyncId")
    }

    internal fun keyOf(identity: String): String =
        MessageDigest.getInstance("SHA-256").digest(identity.lowercase().toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }

    internal fun memoryKey(account: String?) = stringPreferencesKey("pulseMemory_${account ?: "guest"}")

    fun prepare(context: Context) {
        val prefs = runBlocking { context.dataStore.data.first() }
        val root = File(context.filesDir, DIR).apply { mkdirs() }
        val files = LibraryFiles(root, accountFiles(context))
        files.finishRestore()
        val ownerFile = File(root, OWNER)
        val owner = ownerFile.takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { null }
        val current = accountKey(prefs)
        prefs[PulseFeedMemoryKey]?.let { previous ->
            runBlocking {
                check(context.safeDataStoreEdit {
                    it[memoryKey(owner ?: current)] = previous
                    it.remove(PulseFeedMemoryKey)
                })
            }
        }
        when (val plan = plan(owner, current)) {
            Plan.Keep -> Unit
            is Plan.Adopt -> {
                SYNC_SNAPSHOT_FILES.forEach { File(context.filesDir, reconcileMarker(it)).createNewFile() }
                files.replaceOwner(plan.key)
            }
            is Plan.Switch -> {
                runBlocking { check(context.safeDataStoreEdit { it[LastFullSyncKey] = 0L }) }
                files.switch(plan.from, plan.to)
            }
        }
    }

    suspend fun release(context: Context) {
        val owner = File(File(context.filesDir, DIR), OWNER)
        if (owner.exists()) {
            val key = memoryKey(owner.readText().trim())
            check(context.safeDataStoreEdit { it.remove(key) })
            check(owner.delete())
        }
        playerFiles(context).forEach { if (it.exists()) check(it.delete()) }
    }

    private fun playerFiles(context: Context) = listOf(
        MusicService.PERSISTENT_QUEUE_FILE,
        MusicService.PERSISTENT_AUTOMIX_FILE,
        MusicService.PERSISTENT_PLAYER_STATE_FILE,
    ).map { File(context.filesDir, it) }

    private fun accountFiles(context: Context): List<File> {
        val db = context.getDatabasePath(InternalDatabase.DB_NAME)
        return playerFiles(context) + listOf(db, File(db.path + "-wal"), File(db.path + "-shm"), File(db.path + "-journal")) +
            SYNC_SNAPSHOT_FILES.flatMap { listOf(File(context.filesDir, it), File(context.filesDir, reconcileMarker(it))) }
    }
}
