package com.metrolist.music.viewmodels

import androidx.datastore.preferences.core.Preferences

private val privatePrefixes = listOf(
    "innerTube", "visitorData", "dataSyncId", "account", "telegram", "proxy", "lastfm",
    "listenTogetherSession", "discord", "vkUser", "pulseMemory_", "pulseFeedMemory",
)

internal fun Preferences.forBackup(): Preferences = toMutablePreferences().also { copy ->
    asMap().keys.forEach { key ->
        if (privatePrefixes.any { key.name.startsWith(it, ignoreCase = true) } ||
            key.name.endsWith("ApiKey", ignoreCase = true)
        ) {
            copy.remove(key)
        }
    }
}
