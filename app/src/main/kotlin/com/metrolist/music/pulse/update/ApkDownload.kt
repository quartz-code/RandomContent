package com.metrolist.music.pulse.update

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal class ApkDownload(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .followSslRedirects(false)
        .build(),
) {
    class InvalidFile : IOException()
    class NoSpace : IOException()
    class HttpError(val status: Int) : IOException()

    fun fetch(release: PulseReleases.Release, target: File, build: Int, progress: (Long, Boolean) -> Unit) {
        val folder = requireNotNull(target.parentFile)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Update cache unavailable")
        val partial = File(folder, "${target.name}.part")
        partial.delete()
        val free = folder.usableSpace
        if (free > 0 && free < release.apkSize) throw NoSpace()
        val sources = listOfNotNull(requireNotNull(release.apk), release.assetApi)
        for ((index, url) in sources.withIndex()) {
            progress(0, index > 0)
            try {
                val request = Request.Builder().url(url)
                    .header("User-Agent", "Pulse/$build")
                    .header("Accept", "application/octet-stream")
                    .header("Cache-Control", "no-cache")
                    .build()
                val hash = MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                client.newCall(request).execute().use { response ->
                    if (response.code != 200) throw HttpError(response.code)
                    val input = response.body.byteStream()
                    partial.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var lastShown = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            bytes += count
                            if (bytes > release.apkSize) throw InvalidFile()
                            output.write(buffer, 0, count)
                            hash.update(buffer, 0, count)
                            if (lastShown == 0L || bytes - lastShown >= 64 * 1024 || bytes == release.apkSize) {
                                progress(bytes, index > 0)
                                lastShown = bytes
                            }
                        }
                    }
                }
                if (bytes != release.apkSize ||
                    hash.digest().joinToString("", prefix = "sha256:") { "%02x".format(it) } != release.digest
                ) throw InvalidFile()
                if (!partial.renameTo(target)) throw IOException("Cannot publish update")
                folder.listFiles()?.filter { it != target && it.name.matches(Regex("Pulse-[0-9]+[.]apk")) }
                    ?.forEach { it.delete() }
                return
            } catch (error: IOException) {
                if (index == sources.lastIndex) throw error
            } finally {
                partial.delete()
            }
        }
    }
}
