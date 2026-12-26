package app.mobile2tv

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.SocketTimeoutException

class DlnaTest {
    private val sender = InetAddress.getByName("192.168.0.44")
    private val url = "http://192.168.0.44:8080/root/desc.xml".toHttpUrl()
    private val service = "urn:schemas-upnp-org:service:AVTransport:2"
    private fun description(path: String) = """
        <root xmlns="urn:schemas-upnp-org:device-1-0"><device><friendlyName>Den &amp; TV</friendlyName>
        <serviceList><service><serviceType>$service</serviceType><controlURL>$path</controlURL>
        </service></serviceList></device></root>"""
    private val tv = parseRenderer(url, description("control"))!!

    private fun status(state: String, result: String = "OK", position: String = "0:06:25.500",
                       uri: String = url.toString(), duration: String = "0:20:00"): Playback {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val action = chain.request().header("SOAPACTION")!!.substringAfter('#').trimEnd('"')
            val output = when (action) {
                "GetTransportInfo" -> "<CurrentTransportState>$state</CurrentTransportState>" +
                    "<CurrentTransportStatus>$result</CurrentTransportStatus>"
                "GetPositionInfo" -> "<TrackURI>$uri</TrackURI><RelTime>$position</RelTime>" +
                    "<TrackDuration>$duration</TrackDuration>"
                else -> error("Unexpected command $action")
            }
            val xml = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
                <s:Body><u:${action}Response xmlns:u="$service">$output</u:${action}Response></s:Body></s:Envelope>"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(xml.toResponseBody()).build()
        }.build()
        return readPlayback(client, tv, url)
    }

    @Test fun onlyRecoverFromConfirmedErrorDuringThisMovie() {
        val playing = status("PLAYING")
        assertEquals("00:06:25", playing.position)
        val error = status("STOPPED", "ERROR_OCCURRED")
        assertTrue(error.canRecoverAfter(playing))
        assertFalse(status("STOPPED").canRecoverAfter(playing))
        assertFalse(status("NO_MEDIA_PRESENT", "ERROR_OCCURRED").canRecoverAfter(playing))
        assertFalse(error.canRecoverAfter(status("PAUSED_PLAYBACK")))
        assertFalse(error.canRecoverAfter(status("PLAYING", uri = "http://other/movie.mp4")))
        assertFalse(error.canRecoverAfter(status("PLAYING", duration = "00:06:28")))
        assertFalse(error.canRecoverAfter(error))
    }

    @Test fun untrustedPlaybackTimesAreNeverSentBack() {
        for (value in listOf("NOT_IMPLEMENTED", "00:00:00", "-1:02:03", "00:61:70", "01:00:00", "1:2:3", "00:03:04junk")) {
            assertNull(status("PLAYING", position = value).position)
        }
    }

    @Test fun matchesOnlyLocalResponder() {
        val reply = "HTTP/1.1 200 OK\r\nLoCaTiOn: $url\r\n\r\n"
        assertEquals(url, location(reply, sender))
        assertNull(location(reply, InetAddress.getByName("192.168.0.45")))
        assertNull(location(reply.replace("200", "404"), sender))
        assertNull(location(reply.replace("192.168.0.44", "8.8.8.8"), InetAddress.getByName("8.8.8.8")))
    }

    @Test fun parsesRelativeControlUrlAndServiceVersion() {
        assertEquals("Den & TV", tv.name)
        assertEquals(url.resolve("control"), tv.control)
        assertEquals(service, tv.service)
        assertNull(parseRenderer(url, description("http://192.168.0.99/control")))
        assertNull(parseRenderer(url, description("/control").replace("AVTransport", "Other")))
    }

    @Test fun forbidsDocumentTypes() {
        assertThrows(IllegalArgumentException::class.java) {
            parseRenderer(url, "<!DOCTYPE root>" + description("control"))
        }
    }

    @Test fun castEscapesQueryAndSetsUriBeforePlay() {
        val sent = mutableListOf<String>()
        cast("https://example.org/a.mp4?x=1&y=2".toHttpUrl()) { action, args ->
            sent += action
            if (action == "SetAVTransportURI") assertTrue(args.contains("x=1&amp;y=2"))
            if (action == "Play") assertEquals("<Speed>1</Speed>", args)
        }
        assertEquals(listOf("SetAVTransportURI", "Play"), sent)
    }

    @Test fun failedSetNeverPlays() {
        val sent = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            cast("https://example.org/a.mp4".toHttpUrl()) { action, _ ->
                sent += action
                error("rejected")
            }
        }
        assertEquals(listOf("SetAVTransportURI"), sent)
    }

    @Test fun controlActionsAndResponses() {
        assertEquals(listOf("Pause", "Play", "Stop"), Control.entries.map { it.action })
        val xml = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
            <s:Body><u:PlayResponse xmlns:u="$service"/></s:Body></s:Envelope>"""
        post(reply(200, xml), tv, "Play", Control.Resume.args)
        assertThrows(TvFailure::class.java) { post(reply(200, xml), tv, "Stop", "") }
        assertThrows(TvFailure::class.java) {
            post(reply(200, xml.replace("u:PlayResponse", "s:Fault")), tv, "Play", Control.Resume.args)
        }
    }

    private fun reply(status: Int, xml: String) = OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(status).message("Response").body(xml.toResponseBody()).build()
    }.build()

    private fun fault(code: Int) = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
        <s:Body><s:Fault><detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0">
        <errorCode>$code</errorCode><errorDescription>private link</errorDescription>
        </UPnPError></detail></s:Fault></s:Body></s:Envelope>"""

    @Test fun tvRejectionIncludesActionAndCodeWithoutRawText() {
        for (status in listOf(200, 500)) {
            val failure = assertThrows(Exception::class.java) {
                post(reply(status, fault(716)), tv, "Play", Control.Resume.args)
            }
            assertTrue(failure.message.orEmpty().contains("Play"))
            assertTrue(failure.message.orEmpty().contains("716"))
            assertFalse(failure.message.orEmpty().contains("private link"))
        }
    }

    @Test fun sendEscapedMp4DetailsFirstAndRetryExplicitRejectionOnceWithoutThem() {
        val actions = mutableListOf<String>()
        cast("https://example.org/a.mp4?x=1&y=2".toHttpUrl()) { action, args ->
            actions += action
            if (actions.size == 1) {
                assertTrue(args.contains("&lt;DIDL-Lite"))
                assertTrue(args.contains("http-get:*:video/mp4:*"))
                assertTrue(args.contains("a.mp4?x=1&amp;amp;y=2"))
                post(reply(500, fault(714)), tv, action, args)
            }
            if (actions.size == 2) assertTrue(args.contains("<CurrentURIMetaData></CurrentURIMetaData>"))
        }
        assertEquals(listOf("SetAVTransportURI", "SetAVTransportURI", "Play"), actions)
    }

    @Test fun neverPlayAfterRepeatedRejectionOrUnconfirmedLink() {
        val timeout = OkHttpClient.Builder().addInterceptor { throw SocketTimeoutException("private link") }.build()
        for ((client, expected, attempts) in listOf(
            Triple(reply(500, fault(402)), "402", 2),
            Triple(reply(500, fault(716)), "716", 1),
            Triple(reply(403, "private link"), "HTTP 403", 1),
            Triple(reply(200, "<html/>"), "unexpected", 1),
            Triple(timeout, "timed out", 1)
        )) {
            val actions = mutableListOf<String>()
            val failure = assertThrows(Exception::class.java) {
                cast("https://example.org/a.mp4".toHttpUrl()) { action, args ->
                    actions += action
                    post(client, tv, action, args)
                }
            }
            assertEquals(List(attempts) { "SetAVTransportURI" }, actions)
            val message = failure.message.orEmpty()
            assertTrue(message, message.contains(expected))
            assertFalse(message.contains("private link"))
        }
    }

    @Test fun timeoutRequiresExactLinkConfirmationBeforePlay() {
        val url = "https://example.org/a.mp4?x=1&y=2".toHttpUrl()
        val current = "<CurrentURI>https://example.org/a.mp4?x=1&amp;y=2</CurrentURI>"
        for (result in listOf(current, current.replace("y=2", "y=3"), current + current,
                "<CurrentURI/>", "", null)) {
            val actions = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val action = chain.request().header("SOAPACTION")!!.substringAfter('#').trimEnd('"')
                actions += action
                if (action == "SetAVTransportURI" || result == null) throw SocketTimeoutException()
                val xml = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>
                    <u:${action}Response xmlns:u="$service">$result</u:${action}Response></s:Body></s:Envelope>"""
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(xml.toResponseBody()).build()
            }.build()
            if (result == current) {
                castToTv(url, tv, client, client)
                assertEquals(listOf("SetAVTransportURI", "GetMediaInfo", "Play"), actions)
            } else {
                val failure = assertThrows(TvFailure::class.java) { castToTv(url, tv, client, client) }
                assertFalse(failure.message.orEmpty().contains("example.org"))
                assertEquals(listOf("SetAVTransportURI", "GetMediaInfo"), actions)
            }
        }
    }

    @Test fun simulatedRendererReceivesCompleteSession() {
        val actions = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(tv.control, request.url)
            assertEquals("POST", request.method)
            assertEquals("close", request.header("Connection"))
            val header = request.header("SOAPACTION")!!
            val action = header.substringAfter('#').removeSuffix("\"")
            assertEquals("\"$service#$action\"", header)
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            assertTrue(body.contains("<u:$action xmlns:u=\"$service\"><InstanceID>0</InstanceID>"))
            if (action == "SetAVTransportURI") {
                assertTrue(body.contains("<CurrentURI>https://example.org/film.mp4?x=1&amp;y=2</CurrentURI>"))
            }
            actions += action
            val xml = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
                <s:Body><u:${action}Response xmlns:u="$service"/></s:Body></s:Envelope>"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(xml.toResponseBody()).build()
        }.build()
        cast("https://example.org/film.mp4?x=1&y=2".toHttpUrl()) { action, args ->
            post(client, tv, action, args)
        }
        Control.entries.forEach { post(client, tv, it.action, it.args) }
        assertEquals(listOf("SetAVTransportURI", "Play", "Pause", "Play", "Stop"), actions)
    }
}
