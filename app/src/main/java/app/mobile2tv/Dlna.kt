package app.mobile2tv

import android.net.Network
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.InterruptedIOException
import java.io.StringReader
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

internal data class Renderer(val name: String, val control: HttpUrl, val service: String)
internal enum class Control(val action: String, val args: String = "") {
    Pause("Pause"), Resume("Play", "<Speed>1</Speed>"), Stop("Stop")
}

private val search = listOf(
    "M-SEARCH * HTTP/1.1", "HOST: 239.255.255.250:1900", "MAN: \"ssdp:discover\"",
    "MX: 2", "ST: urn:schemas-upnp-org:device:MediaRenderer:1", "", ""
).joinToString("\r\n").toByteArray()

internal fun location(packet: String, sender: InetAddress): HttpUrl? {
    if (sender !is Inet4Address || !sender.isSiteLocalAddress) return null
    if (packet.substringBefore('\n').split(' ').getOrNull(1) != "200") return null
    val header = packet.lineSequence().firstOrNull { it.startsWith("location:", true) } ?: return null
    return header.substringAfter(':').trim().toHttpUrlOrNull()?.takeIf {
        it.host == sender.hostAddress && it.noCredentials()
    }
}

private fun descriptions(wifi: Network): Set<HttpUrl> {
    val targets = linkedSetOf<HttpUrl>()
    MulticastSocket().use { socket ->
        wifi.bindSocket(socket)
        socket.timeToLive = 1
        val group = InetAddress.getByName("239.255.255.250")
        repeat(2) { socket.send(DatagramPacket(search, search.size, group, 1900)) }
        val until = System.nanoTime() + 2_600_000_000L
        val bytes = ByteArray(8192)
        while (targets.size < 12) {
            val remaining = (until - System.nanoTime()) / 1_000_000
            if (remaining <= 0) break
            socket.soTimeout = remaining.toInt()
            val packet = DatagramPacket(bytes, bytes.size)
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                break
            }
            location(String(bytes, 0, packet.length, Charsets.US_ASCII), packet.address)?.let(targets::add)
        }
    }
    return targets
}

private fun root(xml: String): Element {
    require(!xml.contains("<!DOCTYPE", ignoreCase = true))
    val builder = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder()
    builder.setEntityResolver { _, _ -> throw IllegalArgumentException("External entity") }
    builder.setErrorHandler(DefaultHandler())
    return builder.parse(InputSource(StringReader(xml))).documentElement
}

private fun Element.value(name: String) =
    getElementsByTagNameNS("*", name).item(0)?.textContent?.trim()

internal fun parseRenderer(location: HttpUrl, xml: String): Renderer? {
    val device = root(xml)
    val base = device.value("URLBase")?.takeIf { it.isNotEmpty() }?.let {
        location.resolve(it) ?: return null
    } ?: location
    val services = device.getElementsByTagNameNS("*", "service")
    for (i in 0 until services.length) {
        val node = services.item(i) as Element
        val type = node.value("serviceType") ?: continue
        if (!type.matches(Regex("urn:schemas-upnp-org:service:AVTransport:[1-9][0-9]*"))) continue
        val path = node.value("controlURL")?.takeIf { it.isNotEmpty() } ?: continue
        val control = base.resolve(path) ?: continue
        if (control.host != location.host || !control.noCredentials()) continue
        return Renderer(device.value("friendlyName")?.take(80) ?: "DLNA TV", control, type)
    }
    return null
}

internal class Dlna(private val wifi: Network) {
    private val http = tvClient.newBuilder().socketFactory(wifi.socketFactory).build()
    // A TV may inspect the remote video before acknowledging a command.
    private val commands = http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()

    suspend fun discover(): List<Renderer> = coroutineScope {
        descriptions(wifi).map { url ->
            async {
                try {
                    http.newCall(Request.Builder().url(url).build()).execute().use {
                        if (!it.isSuccessful) null else parseRenderer(url, it.limitedText(256_000))
                    }
                } catch (_: Exception) {
                    // A malformed or offline TV must not hide the other responders.
                    null
                }
            }
        }.awaitAll().filterNotNull().distinctBy { it.control }.sortedBy { it.name }
    }

    fun playback(tv: Renderer, media: HttpUrl) = readPlayback(http, tv, media)

    fun confirmsFailure(tv: Renderer, media: HttpUrl): Boolean =
        playback(tv, media).state == TvState.Error &&
            post(http, tv, "GetMediaInfo", "").field("CurrentURI") == media.toString()

    fun start(tv: Renderer, media: HttpUrl, checkSession: () -> Unit = {}) =
        castToTv(media, tv, commands, http, checkSession)

    fun send(tv: Renderer, action: String, args: String) {
        post(commands, tv, action, args)
    }
}

internal fun castToTv(media: HttpUrl, tv: Renderer, commands: OkHttpClient, queries: OkHttpClient,
                      checkSession: () -> Unit = {}) {
    cast(media) { action, args ->
        checkSession()
        try {
            post(commands, tv, action, args)
        } catch (failure: TvFailure) {
            if (action != "SetAVTransportURI" || !failure.timedOut) throw failure
            // The command might have succeeded. Never replay it or start unrelated media.
            val status = try {
                post(queries, tv, "GetMediaInfo", "")
            } catch (query: TvFailure) {
                val hint = if (query.timedOut) "TV also timed out on the status check. Check for a permission prompt or enable remote playback."
                    else "TV status unavailable. Check the TV screen before retrying."
                throw TvFailure(action, "Request timed out. $hint")
            }
            if (status.field("CurrentURI") != media.toString()) {
                throw TvFailure(action, "Request timed out. TV replied but didn’t confirm this link. Try a fresh public MP4.")
            }
        }
    }
}

private fun String.xmlText() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

internal fun cast(media: HttpUrl, send: (String, String) -> Unit) {
    val uri = media.toString().xmlText()
    fun setUri(metadata: String) {
        send("SetAVTransportURI", "<CurrentURI>$uri</CurrentURI><CurrentURIMetaData>$metadata</CurrentURIMetaData>")
    }
    // DIDL is itself XML embedded as text inside the SOAP envelope.
    val metadata = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"
            xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
            <item id="1" parentID="0" restricted="1"><dc:title>Mobile2TV</dc:title>
            <upnp:class>object.item.videoItem</upnp:class>
            <res protocolInfo="http-get:*:video/mp4:*">$uri</res></item></DIDL-Lite>"""
    try {
        setUri(metadata.xmlText())
    } catch (failure: TvFailure) {
        if (failure.code != 402 && failure.code != 714) throw failure
        setUri("")
    }
    send(Control.Resume.action, Control.Resume.args)
}

internal class TvFailure(action: String, detail: String, val code: Int? = null, val timedOut: Boolean = false) :
    IOException((if (action == "SetAVTransportURI") "Send video link" else action) + " — " + detail)

private fun faultHint(code: Int?) = when (code) {
    401, 718 -> "TV doesn’t support this command. Check its remote playback settings."
    402 -> "TV rejected the command arguments. Check its remote playback settings."
    701, 715 -> "TV isn’t ready. Wait a few seconds and try again."
    704, 714 -> "TV rejected the format. Try another MP4."
    716 -> "TV couldn’t find the video. Check its internet connection or try a fresh link."
    719, 720, 721 -> "Check access to this video or try another public MP4."
    else -> "TV rejected the request. Check the TV screen and try again."
}

private fun verifyReply(xml: String, action: String, status: Int): Element {
    val body = try {
        root(xml).getElementsByTagNameNS("*", "Body").item(0) as? Element
    } catch (_: Exception) {
        null
    }
    val fault = body?.getElementsByTagNameNS("*", "Fault")?.item(0) as? Element
    if (fault != null) {
        val code = fault.value("errorCode")?.toIntOrNull()?.takeIf { it in 100..999 }
        val label = if (code != null) "UPnP $code" else "SOAP fault, HTTP $status"
        throw TvFailure(action, "$label. ${faultHint(code)}", code)
    }
    if (status !in 200..299) {
        val hint = if (status == 401 || status == 403) "Check permission for remote playback on the TV."
            else "Check the TV screen and try again."
        throw TvFailure(action, "HTTP $status. $hint")
    }
    val replies = body?.getElementsByTagNameNS("*", action + "Response")
    if (replies?.length != 1 || replies.item(0).parentNode != body) {
        throw TvFailure(action, "TV sent an unexpected reply (HTTP $status). Check the TV screen before retrying.")
    }
    return replies.item(0) as Element
}

internal fun post(http: OkHttpClient, tv: Renderer, action: String, args: String): Element {
    val envelope = """
        <?xml version="1.0" encoding="utf-8"?>
        <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
          <s:Body><u:$action xmlns:u="${tv.service}"><InstanceID>0</InstanceID>$args</u:$action></s:Body>
        </s:Envelope>
    """.trimIndent()
    val request = Request.Builder().url(tv.control)
        .header("Connection", "close")
        .header("Accept-Encoding", "identity")
        .header("SOAPACTION", "\"${tv.service}#$action\"")
        .post(envelope.toRequestBody("text/xml; charset=utf-8".toMediaType())).build()
    try {
        return http.newCall(request).execute().use {
            verifyReply(it.limitedText(64_000), action, it.code)
        }
    } catch (failure: TvFailure) {
        throw failure
    } catch (_: InterruptedIOException) {
        throw TvFailure(action, "Request timed out. Check the TV screen before retrying.", timedOut = true)
    } catch (_: IOException) {
        throw TvFailure(action, "Connection failed. Check the TV and search again.")
    }
}
