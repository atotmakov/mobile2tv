package app.mobile2tv

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSink
import okio.buffer
import okio.sink
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ProtocolException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.concurrent.thread

/** One immutable upstream, one renderer, one temporary path. No arbitrary URL forwarding. */
internal class VideoRelay(
    address: InetAddress,
    private val peer: InetAddress,
    private val media: HttpUrl,
    upstream: OkHttpClient,
    private val update: (VideoRelay, String) -> Unit = { _, _ -> }
) : Closeable {
    private val client = upstream.newBuilder()
        .followRedirects(false)
        .callTimeout(6, TimeUnit.HOURS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()
    private val started = System.nanoTime()
    private val stopped = CountDownLatch(1)
    private var lastUse = started
    private val peers = mutableSetOf<Socket>()
    private val activeGets = linkedSetOf<Socket>()
    private val fetches = mutableMapOf<Socket, Call>()
    private val path = "/${UUID.randomUUID()}.mp4"
    private val server = ServerSocket(0, 4, address).apply { soTimeout = 10_000 }
    val url = "http://${address.hostAddress}:${server.localPort}$path".toHttpUrl()
    val closed get() = server.isClosed
    @Volatile var sentVideo = false
        private set

    init {
        thread(name = "VideoRelay", isDaemon = true) {
            try {
                while (!closed) {
                    val now = System.nanoTime()
                    val idle = synchronized(peers) { peers.isEmpty() && now - lastUse > TimeUnit.MINUTES.toNanos(15) }
                    if (idle || now - started > TimeUnit.HOURS.toNanos(6)) break
                    val socket = try {
                        server.accept()
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val allowed = synchronized(peers) {
                        !closed && socket.inetAddress == peer && peers.size < 4 && peers.add(socket)
                    }
                    if (!allowed) {
                        socket.close()
                        continue
                    }
                    thread(name = "VideoTransfer", isDaemon = true) {
                        try {
                            socket.use { serve(it) }
                        } catch (failure: IOException) {
                            synchronized(peers) {
                                if (!closed && activeGets.lastOrNull() === socket) {
                                    val reason = if (failure is SocketTimeoutException)
                                        "TV stopped reading video data for 2 minutes."
                                    else "TV closed the video connection."
                                    update(this@VideoRelay, "$reason Waiting for another request…")
                                }
                            }
                        } finally {
                            synchronized(peers) {
                                activeGets.remove(socket)
                                peers.remove(socket)
                                fetches.remove(socket)
                                lastUse = System.nanoTime()
                            }
                        }
                    }
                }
            } catch (_: IOException) {
                // Closing the listener unblocks accept().
            } finally {
                if (!closed) {
                    close()
                    update(this, "Phone stream ended. Cast again to reconnect.")
                }
            }
        }
    }

    override fun close() {
        val (sockets, calls) = synchronized(peers) {
            if (closed) return
            runCatching { server.close() }
            stopped.countDown()
            peers.toList() to fetches.values.toList()
        }
        sockets.forEach { runCatching { it.close() } }
        calls.forEach { it.cancel() }
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 5000
        socket.keepAlive = true
        val out = socket.sink().buffer()
        out.timeout().timeout(20, TimeUnit.SECONDS)
        val input = socket.getInputStream().buffered()
        val header = StringBuilder()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!header.endsWith("\r\n\r\n")) {
            if (header.length >= 16_384 || System.nanoTime() > deadline) return
            val byte = input.read()
            if (byte < 0) return
            header.append(byte.toChar())
        }
        val lines = header.toString().split("\r\n")
        val parts = lines.first().split(' ')
        if (parts.size != 3 || parts[1] != path) return out.error("404 Not Found")
        val head = parts[0] == "HEAD"
        if (!head && parts[0] != "GET") return out.error("405 Method Not Allowed")
        val ranges = lines.drop(1).filter { it.substringBefore(':').trim().equals("range", true) }
        val range = ranges.firstOrNull()?.substringAfter(':')?.trim()
        if (ranges.size > 1 || range != null && !byteRange.matches(range)) {
            return out.error("416 Range Not Satisfiable")
        }
        synchronized(peers) {
            if (!head) activeGets.add(socket)
            if (activeGets.isEmpty() || !head) update(this, "TV connected. Opening the video…")
        }
        val recovery = Recovery(socket)
        val response = try {
            recovery.fetch(head, range)
        } catch (_: IOException) {
            if (!closed) update(this, "Couldn’t connect to the video site. Check the connection and cast again.")
            return out.error("502 Bad Gateway")
        }
        response.use { origin ->
            val contentRange = origin.header("Content-Range")
            if (origin.code == 416) {
                val unsatisfied = contentRange?.takeIf { it.matches(Regex("bytes \\*/[0-9]+")) }
                return out.error("416 Range Not Satisfiable", unsatisfied)
            }
            val partial = origin.code == 206
            val span = origin.span()
            if (origin.code !in listOf(200, 206) || partial && span == null || !origin.isVideo()) {
                update(this, "TV connected, but the site didn’t return an MP4 (HTTP ${origin.code}). Try a fresh link.")
                return out.error("502 Bad Gateway")
            }
            val length = span?.length ?: origin.header("Content-Length")?.toLongOrNull()?.takeIf { it >= 0 }
            val seek = partial || origin.header("Accept-Ranges").equals("bytes", true)
            // A renderer with a full playback buffer may stop draining TCP for tens of seconds.
            if (!head) out.timeout().timeout(2, TimeUnit.MINUTES)
            out.writeUtf8(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            out.writeUtf8("Content-Type: video/mp4\r\nConnection: close\r\n")
            if (length != null) out.writeUtf8("Content-Length: $length\r\n")
            if (partial) out.writeUtf8("Content-Range: $contentRange\r\n")
            if (seek) out.writeUtf8("Accept-Ranges: bytes\r\n")
            out.writeUtf8("transferMode.dlna.org: Streaming\r\n")
            val op = if (seek) "01" else "00"
            out.writeUtf8("contentFeatures.dlna.org: DLNA.ORG_OP=$op;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n\r\n")
            out.flush()
            if (head) {
                synchronized(peers) {
                    if (activeGets.isEmpty()) update(this, "TV checked the video. Waiting for playback…")
                }
                return
            }
            recovery.stream(origin, span, length, out)
        }
    }

    private fun openSource(socket: Socket, head: Boolean, range: String?, validator: String?): Response {
        var target = media
        var useHead = head
        repeat(5) {
            if (closed || mediaUrl(target.toString()) == null) throw ProtocolException()
            val builder = Request.Builder().url(target).header("Accept-Encoding", "identity")
            if (useHead) builder.head()
            if (range != null) builder.header("Range", range)
            if (validator != null) builder.header("If-Range", validator)
            val call = client.newCall(builder.build())
            // Keep the call cancellable even after execute() has returned the headers.
            synchronized(peers) {
                if (closed) throw IOException()
                fetches[socket] = call
            }
            val reply = call.execute()
            if (useHead && reply.code in listOf(405, 501)) {
                reply.close()
                useHead = false
            } else if (reply.isRedirect) {
                reply.use {
                    target = it.header("Location")?.let(target::resolve) ?: throw ProtocolException()
                }
            } else return reply
        }
        throw ProtocolException()
    }

    private data class Span(val start: Long, val end: Long, val total: Long?) {
        val length get() = end - start + 1
    }

    private fun Response.span(): Span? {
        if (code != 206) return null
        val match = partialRange.matchEntire(header("Content-Range") ?: return null) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val rawSize = match.groupValues[3]
        val total = if (rawSize == "*") null else rawSize.toLongOrNull() ?: return null
        if (end < start || end == Long.MAX_VALUE || total != null && end >= total) return null
        val span = Span(start, end, total)
        val length = header("Content-Length")
        if (length != null && length.toLongOrNull() != span.length) return null
        return span
    }

    private fun Response.isVideo(): Boolean {
        val type = header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
        return type in listOf(null, "video/mp4", "application/mp4", "application/octet-stream", "video/x-m4v") &&
            header("Content-Encoding", "identity").equals("identity", true)
    }

    // The TV keeps a single response. Each concurrent seek has its own offset and retry budget.
    private inner class Recovery(private val socket: Socket) {
        private var attempts = 0
        private var streamingSince = 0L

        private fun backoff() {
            if (streamingSince != 0L && System.nanoTime() - streamingSince >= TimeUnit.SECONDS.toNanos(30)) {
                attempts = 0
            }
            streamingSince = 0L
            if (closed || attempts >= delays.size) throw IOException()
            val delay = delays[attempts++]
            update(this@VideoRelay, "Reconnecting to the video site (attempt $attempts of " + delays.size + ")…")
            if (stopped.await(delay, TimeUnit.MILLISECONDS)) throw IOException()
        }

        fun fetch(head: Boolean, range: String?, validator: String? = null): Response {
            while (!closed) {
                try {
                    val reply = openSource(socket, head, range, validator)
                    if (reply.code !in temporaryErrors || reply.header("Retry-After") != null) return reply
                    reply.close()
                } catch (failure: IOException) {
                    if (failure is ProtocolException || failure is SSLHandshakeException ||
                        failure is SSLPeerUnverifiedException) throw failure
                }
                backoff()
            }
            throw IOException()
        }

        fun stream(first: Response, span: Span?, length: Long?, out: BufferedSink) {
            var offset = span?.start ?: 0L
            val end = span?.end ?: length?.minus(1)
            val total = if (span != null) span.total else length
            val etag = first.header("ETag")?.takeIf { it.startsWith('"') && it.endsWith('"') }
            val modified = first.header("Last-Modified")
            val bytes = ByteArray(32_768)
            var reply = first
            try {
                while (!closed && (end == null || offset <= end)) {
                    val input = reply.body!!.byteStream()
                    var notify = true
                    while (!closed && (end == null || offset <= end)) {
                        val limit = if (end == null) bytes.size else minOf(bytes.size.toLong(), end - offset + 1).toInt()
                        val count = try {
                            input.read(bytes, 0, limit)
                        } catch (_: IOException) {
                            break
                        }
                        if (count < 0) {
                            if (end == null) return
                            break
                        }
                        // A failed TV write ends this request. Never turn it into a source retry.
                        out.write(bytes, 0, count).emit()
                        offset += count
                        if (notify) {
                            sentVideo = true
                            streamingSince = System.nanoTime()
                            val status = if (attempts == 0) "TV requested video data through this phone."
                                else "Reconnected. Streaming through this phone."
                            synchronized(peers) {
                                if (activeGets.lastOrNull() === socket) update(this@VideoRelay, status)
                            }
                            notify = false
                        }
                    }
                    if (closed || end != null && offset > end) return
                    reply.close()
                    val range = "bytes=$offset-" + (end ?: "")
                    reply = try {
                        backoff()
                        fetch(false, range, etag ?: modified)
                    } catch (_: IOException) {
                        if (!closed) update(this@VideoRelay, "Couldn’t reconnect. Check the connection and cast again.")
                        return
                    }
                    val resumed = reply.span()
                    if (reply.code !in 200..299) {
                        update(this@VideoRelay, "The video site refused to resume (HTTP ${reply.code}). Try a fresh link.")
                        return
                    }
                    if (resumed == null || !reply.isVideo() || resumed.start != offset ||
                        end != null && resumed.end != end || total != null && resumed.total != total ||
                        end == null && resumed.total != resumed.end + 1 ||
                        etag != null && reply.header("ETag") != etag ||
                        etag == null && modified != null && reply.header("Last-Modified") != modified) {
                        update(this@VideoRelay, "The site couldn’t resume this video safely. Try a fresh link.")
                        return
                    }
                }
            } finally {
                if (reply !== first) reply.close()
            }
        }
    }

    private fun BufferedSink.error(status: String, range: String? = null) {
        writeUtf8("HTTP/1.1 $status\r\nConnection: close\r\nContent-Length: 0\r\n")
        if (range != null) writeUtf8("Content-Range: $range\r\n")
        writeUtf8("\r\n")
        flush()
    }

    private companion object {
        val byteRange = Regex("bytes=(?:[0-9]{1,19}-[0-9]{0,19}|-[0-9]{1,19})")
        val partialRange = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+|\\*)", RegexOption.IGNORE_CASE)
        val temporaryErrors = setOf(408, 500, 502, 503, 504)
        val delays = longArrayOf(250, 500, 1000, 2000, 4000)
    }
}
