package app.pulse.desktop

import com.metrolist.innertubex.extraction.ExtractedStream
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Pulse desktop: a song is downloaded whole before it plays (a few MB, a second or two), which
 * makes seeking instant and leaves a cache for replays. Requests mirror the Android app's: the
 * stream's headers, and bounded Range chunks when the stream asks for them.
 */
object AudioDownloader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private const val FALLBACK_CHUNK = 1L shl 20

    fun cached(videoId: String): File? = listOf("webm", "m4a").firstNotNullOfOrNull { extension ->
        File(AppDirs.audioCache, "$videoId.$extension").takeIf { it.isFile && it.length() > 0 }
    }

    suspend fun download(videoId: String, stream: ExtractedStream, onProgress: (Long, Long?) -> Unit): File = withContext(Dispatchers.IO) {
        cached(videoId)?.let { return@withContext it }
        val ext = if (stream.mimeType.orEmpty().contains("webm")) "webm" else "m4a"
        val chunk = if (stream.useRangeChunks || stream.requireBoundedRange) {
            stream.rangeChunkSizeBytes.takeIf { it > 0 } ?: FALLBACK_CHUNK
        } else null
        val request = Request.Builder().url(stream.audioUrl).apply {
            stream.headers.forEach { (k, v) -> header(k, v) }
        }.build()
        downloadTo(File(AppDirs.audioCache, "$videoId.$ext"), request, stream.contentLengthBytes, chunk, onProgress)
    }

    internal suspend fun downloadTo(
        target: File, request: Request, length: Long?, chunk: Long?, onProgress: (Long, Long?) -> Unit,
    ): File = coroutineScope {
        // Preview and queue prefetch can request the same song at the same time.
        val part = File.createTempFile("audio-", ".part", target.parentFile)
        try {
            writeStream(part, request, length, chunk, onProgress)
            ensureActive()
            if (part.length() == 0L) throw IOException("empty stream")
            if (!part.renameTo(target) && !target.isFile) throw IOException("cache write failed")
            target
        } finally {
            part.delete()
        }
    }

    private val rangeHeader = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

    private suspend fun writeStream(
        part: File, request: Request, length: Long?, chunk: Long?, onProgress: (Long, Long?) -> Unit,
    ) = coroutineScope {
        var total = length?.takeIf { it > 0 }
        val buffer = ByteArray(64 * 1024)
        part.outputStream().use { out ->
            var position = 0L
            while (true) {
                ensureActive()
                val end = chunk?.let { minOf(position + it - 1, (total ?: Long.MAX_VALUE) - 1) }
                val range = "bytes=$position-${end ?: ""}"
                val call = client.newCall(request.newBuilder().header("Range", range).build())
                // A cancelled prefetch must also interrupt a blocked socket read.
                val cancellation = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { call.cancel() }
                }
                try {
                    call.execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        val partial = response.code == 206
                        val expected = if (partial) {
                            val bounds = rangeHeader.matchEntire(response.header("Content-Range").orEmpty())?.groupValues
                                ?: throw IOException("Missing range")
                            val last = bounds[2].toLongOrNull() ?: throw IOException("Invalid range")
                            if (bounds[1].toLongOrNull() != position || last < position) throw IOException("Unexpected offset")
                            val size = bounds[3].toLongOrNull()
                            if (size != null) {
                                if (total != null && total != size) throw IOException("Stream size changed")
                                total = size
                            }
                            last - position + 1
                        } else {
                            if (position != 0L) throw IOException("Server ignored range")
                            total ?: response.body.contentLength().takeIf { it >= 0 }
                        }
                        val start = position
                        val input = response.body.byteStream()
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            position += n
                            onProgress(position, total)
                        }
                        if (position == start || expected != null && position - start != expected ||
                            position > (total ?: Long.MAX_VALUE)
                        ) throw IOException("Incomplete or oversized audio")
                        if (partial && total == null) throw IOException("Unknown range length")
                    }
                } finally {
                    cancellation.cancel()
                }
                if (total == null || position == total) break
            }
        }
    }
}
