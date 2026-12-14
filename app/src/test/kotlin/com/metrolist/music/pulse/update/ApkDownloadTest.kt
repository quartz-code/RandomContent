package com.metrolist.music.pulse.update

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.SocketTimeoutException

class ApkDownloadTest {
    @get:Rule val folder = TemporaryFolder()
    private val source = "https://github.com/quartz-code/RandomContent/releases/download/build-67/Pulse.apk"
    private val backup = "https://api.github.com/repos/quartz-code/RandomContent/releases/assets/123"
    private val release = PulseReleases.parse(
        """[{"tag_name":"build-67","html_url":"https://github.com/quartz-code/RandomContent/releases/tag/build-67",
        "assets":[{"id":123,"name":"Pulse.apk","size":3,"browser_download_url":"$source",
        "digest":"sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"}]}]"""
    ).single()

    private fun downloader(body: (String) -> String) = ApkDownload(
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("application/octet-stream", request.header("Accept"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body(request.url.toString()).toResponseBody()).build()
        }.build()
    )

    @Test fun timeoutOrShortReadSwitchesToApiAndChecksDigest() {
        for (timeout in listOf(true, false)) {
            val calls = mutableListOf<String>()
            val events = mutableListOf<Pair<Long, Boolean>>()
            val file = folder.root.resolve("Pulse-67.apk")
            downloader { url ->
                calls.add(url)
                if (url == backup) "abc" else if (timeout) throw SocketTimeoutException() else "a"
            }.fetch(release, file, 66) { n, fallback -> events.add(n to fallback) }
            assertEquals(listOf(source, backup), calls)
            assertEquals("abc", file.readText())
            assertTrue(0L to true in events)
            assertEquals(3L to true, events.last())
        }
    }

    @Test fun corruptedOrOversizedApkIsNeverInstalled() {
        val file = folder.newFile("Pulse-67.apk")
        file.writeText("previous")
        for (invalid in listOf("abd", "abcd", "")) {
            assertThrows(ApkDownload.InvalidFile::class.java) {
                downloader { invalid }.fetch(release, file, 66) { _, _ -> }
            }
            assertEquals("previous", file.readText())
            assertFalse(folder.root.resolve("Pulse-67.apk.part").exists())
        }
    }
}
