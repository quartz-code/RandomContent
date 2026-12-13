package app.pulse.desktop

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AudioDownloaderTest {
    @get:Rule val folder = TemporaryFolder()

    private fun download(second: Int, bytes: String, offset: Int = 3): File {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val first = exchange.requestHeaders.getFirst("Range") == "bytes=0-2"
            val body = if (first) "abc" else bytes
            exchange.responseHeaders.add("Content-Range", if (first) "bytes 0-2/6" else "bytes $offset-5/6")
            exchange.sendResponseHeaders(if (first) 206 else second, body.length.toLong())
            exchange.responseBody.use { it.write(body.toByteArray()) }
        }
        server.start()
        try {
            val request = Request.Builder().url("http://127.0.0.1:${server.address.port}/").build()
            return runBlocking {
                AudioDownloader.downloadTo(File(folder.root, "song.webm"), request, null, 3) { _, _ -> }
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun completeContiguousRangesArePublished() {
        assertEquals("abcdef", download(206, "def").readText())
    }

    @Test
    fun failedRangeNeverPublishesPartialAudio() {
        assertFailsWith<IOException> { download(416, "bad") }
        assertFailsWith<IOException> { download(206, "d") }
        assertFailsWith<IOException> { download(206, "def", 2) }
        assertFailsWith<IOException> { download(200, "abcdef") }
        assertEquals(0, folder.root.listFiles()!!.size)
    }
}
