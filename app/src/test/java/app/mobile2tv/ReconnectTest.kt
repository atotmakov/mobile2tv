package app.mobile2tv

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.Protocol
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ReconnectTest {
    private val local = InetAddress.getByName("127.0.0.1")
    private val media = "https://media.example.org/video.mp4".toHttpUrl()
    private val requests = CopyOnWriteArrayList<Request>()
    private val events = CopyOnWriteArrayList<String>()
    private fun relay(respond: (Int, Response.Builder) -> Response): VideoRelay {
        val client = webClient.newBuilder().addInterceptor { chain ->
            requests.add(chain.request())
            respond(requests.size, Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("Test").header("Content-Type", "video/mp4").header("ETag", "\"same\""))
        }.build()
        return VideoRelay(local, local, media, client) { _, text -> events.add(text) }
    }

    private fun Response.Builder.data(body: String, length: Int, range: String? = null): Response {
        if (range != null) header("Content-Range", "bytes $range")
        return code(if (range == null) 200 else 206).header("Content-Length", length.toString())
            .body(body.toResponseBody()).build()
    }

    private fun read(relay: VideoRelay, range: String? = null): Response {
        val request = Request.Builder().url(relay.url)
        if (range != null) request.header("Range", range)
        return tvClient.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
            .newCall(request.build()).execute()
    }

    @Test fun retriesNetworkAndTemporaryServerFailureBeforeHeaders() {
        relay { attempt, r ->
            when (attempt) {
                1 -> throw IOException("temporary")
                2 -> r.code(503).body("busy".toResponseBody()).build()
                else -> r.data("abcdef", 6)
            }
        }.use { server ->
            read(server).use { assertEquals("abcdef", it.body!!.string()) }
            assertEquals(3, requests.size)
            assertTrue(events.any { it.contains("Reconnecting") })
        }
    }

    @Test fun repeatedTruncationContinuesAtNextByte() {
        relay { attempt, r ->
            when (attempt) {
                1 -> r.data("abc", 9)
                2 -> r.data("de", 6, "3-8/9")
                else -> r.data("fghi", 4, "5-8/9")
            }
        }.use { server ->
            read(server).use { assertEquals("abcdefghi", it.body!!.string()) }
            assertEquals(listOf(null, "bytes=3-8", "bytes=5-8"), requests.map { it.header("Range") })
            assertEquals("\"same\"", requests.last().header("If-Range"))
        }
    }

    @Test fun partialRequestPreservesOriginalEndOffset() {
        relay { attempt, r ->
            if (attempt == 1) r.data("cd", 5, "2-6/10") else r.data("efg", 3, "4-6/10")
        }.use { server ->
            read(server, "bytes=2-6").use {
                assertEquals(206, it.code)
                assertEquals("bytes 2-6/10", it.header("Content-Range"))
                assertEquals("cdefg", it.body!!.string())
            }
            assertEquals("bytes=4-6", requests.last().header("Range"))
        }
    }

    @Test fun incompatibleResponseCannotSpliceBytes() {
        for (problem in listOf("ignored", "offset", "changed", "size")) {
            requests.clear()
            relay { attempt, r ->
                if (attempt == 1) r.data("ab", 6) else when (problem) {
                    "ignored" -> r.data("abcdef", 6)
                    "offset" -> r.data("bcdef", 5, "1-5/6")
                    "size" -> r.data("cdef", 4, "2-5/7")
                    else -> r.header("ETag", "\"changed\"").data("cdef", 4, "2-5/6")
                }
            }.use { server ->
                assertThrows(IOException::class.java) { read(server).use { it.body!!.bytes() } }
                assertEquals(2, requests.size)
            }
        }
    }

    @Test fun permanentFailureDoesNotLoop() {
        relay { _, r -> r.code(403).body("blocked".toResponseBody()).build() }.use { server ->
            read(server).use { assertEquals(502, it.code) }
            assertEquals(1, requests.size)
        }
    }

    @Test fun outageHasFiniteBudget() {
        relay { _, _ -> throw IOException("offline") }.use { server ->
            read(server).use { assertEquals(502, it.code) }
            assertEquals(6, requests.size)
        }
    }

    @Test fun shutdownCancelsBackoff() {
        val started = CountDownLatch(1)
        val server = relay { _, _ -> started.countDown(); throw IOException("offline") }
        val reader = thread(isDaemon = true) { runCatching { read(server).close() } }
        server.use { assertTrue(started.await(2, TimeUnit.SECONDS)) }
        reader.join(1500)
        assertFalse(reader.isAlive)
        assertEquals(1, requests.size)
    }
}
