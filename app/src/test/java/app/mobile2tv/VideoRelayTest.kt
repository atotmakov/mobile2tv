package app.mobile2tv

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class VideoRelayTest {
    private val local = InetAddress.getByName("127.0.0.1")
    private val source = "https://media.example.org/movie.mp4?secret=test".toHttpUrl()
    private val requests = CopyOnWriteArrayList<Request>()
    private val client = webClient.newBuilder().addInterceptor { chain ->
        val r = chain.request()
        requests += r
        val response = Response.Builder().request(r).protocol(Protocol.HTTP_1_1).message("Test")
            .header("Set-Cookie", "private").header("Content-Type", "video/mp4")
        val bytes = when (r.url.encodedPath) {
            "/redirect" -> {
                response.code(302).header("Location", "/movie.mp4")
                ""
            }
            "/private" -> {
                response.code(302).header("Location", "https://192.168.0.2/file.mp4")
                ""
            }
            "/login" -> {
                response.code(200).header("Content-Type", "text/html")
                "private"
            }
            else -> when (r.header("Range")) {
                "bytes=2-4" -> {
                    response.code(206).header("Content-Range", "bytes 2-4/6")
                    "cde"
                }
                "bytes=9-" -> {
                    response.code(416).header("Content-Range", "bytes */6")
                    "private"
                }
                else -> {
                    response.code(200).header("Accept-Ranges", "bytes")
                    "abcdef"
                }
            }
        }
        response.header("Content-Length", bytes.length.toString())
            .body(bytes.toResponseBody()).build()
    }.build()

    private fun relay(path: String? = null, peer: InetAddress = local) =
        VideoRelay(local, peer, path?.let { source.resolve(it)!! } ?: source, client)

    private fun fetch(url: okhttp3.HttpUrl, range: String? = null, head: Boolean = false): Response {
        val request = Request.Builder().url(url).header("Cookie", "private").header("Authorization", "private")
        if (head) request.head()
        if (range != null) request.header("Range", range)
        return tvClient.newCall(request.build()).execute()
    }

    @Test fun streamsWithoutExposingOriginalUrlOrCredentials() {
        relay().use { server ->
            assertFalse(server.url.toString().contains("secret"))
            assertTrue(server.url.encodedPath.endsWith(".mp4"))
            fetch(server.url, head = true).use {
                assertEquals(200, it.code)
                assertEquals("6", it.header("Content-Length"))
                assertEquals("", it.body!!.string())
            }
            assertFalse(server.sentVideo)
            fetch(server.url).use {
                assertEquals("video/mp4", it.header("Content-Type"))
                assertNull(it.header("Set-Cookie"))
                assertEquals("abcdef", it.body!!.string())
            }
            assertTrue(server.sentVideo)
            assertEquals(2, requests.size)
            for (r in requests) {
                assertEquals(source, r.url)
                assertNull(r.header("Cookie"))
                assertNull(r.header("Authorization"))
            }
        }
    }

    @Test fun seekPreservesOffsetsAndRangeFailure() {
        relay().use { server ->
            fetch(server.url, "bytes=2-4").use {
                assertEquals(206, it.code)
                assertEquals("bytes 2-4/6", it.header("Content-Range"))
                assertEquals("cde", it.body!!.string())
            }
            fetch(server.url, "bytes=9-").use {
                assertEquals(416, it.code)
                assertEquals("bytes */6", it.header("Content-Range"))
                assertEquals("", it.body!!.string())
            }
        }
    }

    @Test fun refusesWrongPeerPathOrMultipleRangesAndExpiresOnClose() {
        val server = relay()
        server.use {
            fetch(it.url.resolve("/other.mp4")!!).use { r -> assertEquals(404, r.code) }
            fetch(it.url, "bytes=1-3,5-6").use { r -> assertEquals(416, r.code) }
        }
        assertThrows(IOException::class.java) { fetch(server.url).close() }
        relay(peer = InetAddress.getByName("127.0.0.2")).use {
            assertNotEquals(server.url.encodedPath, it.url.encodedPath)
            try {
                fetch(it.url).use { r -> assertFalse(r.isSuccessful) }
            } catch (_: IOException) { /* connection rejected */ }
        }
        assertTrue(requests.isEmpty())
    }

    private val movie by lazy { ByteArray(8 * 1024 * 1024) { (it % 251).toByte() } }
    private fun largeRelay(event: (String) -> Unit) = VideoRelay(local, local, source,
        webClient.newBuilder().addInterceptor { chain ->
            requests += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("OK")
                .code(200).header("Content-Length", movie.size.toString())
                .body(movie.toResponseBody()).build()
        }.build()) { _, message -> event(message) }

    private fun reader(server: VideoRelay) = Socket().apply {
        receiveBufferSize = 32_768
        connect(java.net.InetSocketAddress(local, server.url.port))
        soTimeout = 5000
        getOutputStream().write(("GET " + server.url.encodedPath + " HTTP/1.1\r\n\r\n").toByteArray())
        val header = StringBuilder()
        while (!header.endsWith("\r\n\r\n")) {
            val byte = getInputStream().read()
            check(byte >= 0)
            header.append(byte.toChar())
        }
    }

    @Test fun reportsTvResetAndAllowsFreshRequestWithoutRetryingTheOrigin() {
        val disconnected = CountDownLatch(1)
        largeRelay { if (it.contains("TV closed")) disconnected.countDown() }.use { server ->
            reader(server).use { it.setSoLinger(true, 0) }
            assertTrue(disconnected.await(3, TimeUnit.SECONDS))
            assertEquals(1, requests.size)
            fetch(server.url).use { assertArrayEquals(movie, it.body!!.bytes()) }
        }
    }

    @Test fun bufferedTvCanStopReadingLongerThanTwentySeconds() {
        largeRelay {}.use { server ->
            reader(server).use {
                Thread.sleep(23_000)
                assertArrayEquals(movie, it.getInputStream().readBytes())
            }
            assertEquals(1, requests.size)
        }
    }

    @Test fun stoppingAnActiveTransferCancelsItsUpstreamCall() {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val waiting = webClient.newBuilder().addInterceptor { chain ->
            started.countDown()
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
            while (!chain.call().isCanceled() && System.nanoTime() < until) Thread.sleep(10)
            if (chain.call().isCanceled()) cancelled.countDown()
            throw IOException("closed")
        }.build()
        val server = VideoRelay(local, local, source, waiting)
        val reader = thread(isDaemon = true) {
            try { fetch(server.url).close() } catch (_: IOException) { }
        }
        server.use { assertTrue(started.await(2, TimeUnit.SECONDS)) }
        assertTrue(cancelled.await(2, TimeUnit.SECONDS))
        reader.join(1000)
        assertFalse(reader.isAlive)
    }

    @Test fun followsPublicRedirectsOnlyAndDoesNotServeLoginPages() {
        relay("/redirect").use { server ->
            fetch(server.url).use { assertEquals("abcdef", it.body!!.string()) }
        }
        for (path in listOf("/private", "/login")) {
            relay(path).use { server ->
                fetch(server.url).use {
                    assertEquals(502, it.code)
                    assertNull(it.header("Location"))
                    assertEquals("", it.body!!.string())
                }
            }
        }
        assertTrue(requests.all { it.url.host == source.host })
    }
}
