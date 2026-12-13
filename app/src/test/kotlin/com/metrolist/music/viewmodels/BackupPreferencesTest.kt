package com.metrolist.music.viewmodels

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupPreferencesTest {
    @Test fun exportOmitsCredentialsWithoutSigningOut() {
        val prefs = mutablePreferencesOf()
        val keys = listOf("innerTubeCookie", "telegramBotToken", "proxyPassword", "openRouterApiKey",
            "deeplApiKey", "lastfmSession", "listenTogetherSessionToken", "pulseMemory_a")
        keys.forEach { prefs[stringPreferencesKey(it)] = "private" }
        val theme = stringPreferencesKey("theme")
        prefs[theme] = "dark"
        val copy = prefs.forBackup()
        assertEquals("dark", copy[theme])
        assertEquals(1, copy.asMap().size)
        assertEquals(keys.size + 1, prefs.asMap().size)
    }
}
