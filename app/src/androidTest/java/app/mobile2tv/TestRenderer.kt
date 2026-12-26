package app.mobile2tv

import java.io.Closeable
import java.net.*
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Respond only to the emulator's own discovery packets. Never fetch or play a URL. */
internal class TestRenderer(private val ip: Inet4Address) : Closeable {
    private val service = "urn:schemas-upnp-org:service:AVTransport:1"
    private val server = ServerSocket(0, 4, ip)
    private val ssdp = MulticastSocket(1900).apply {
        joinGroup(InetSocketAddress("239.255.255.250", 1900), NetworkInterface.getByInetAddress(ip))
    }
    val actions = CopyOnWriteArrayList<String>()
    @Volatile var rejectLink = false
    @Volatile var withholdLinkReply = false
    @Volatile var linkDelayMs = 0L
    @Volatile var transport = "PLAYING"
    @Volatile var error = false
    @Volatile var changedMedia = false
    @Volatile var seekTo: String? = null
    @Volatile var media: String? = null
        private set

    private val discovery = thread(isDaemon = true) {
        val reply = ("HTTP/1.1 200 OK\r\nLOCATION: http://${ip.hostAddress}:${server.localPort}/tv.xml\r\n" +
            "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n").toByteArray()
        while (!ssdp.isClosed) {
            val request = DatagramPacket(ByteArray(2048), 2048)
            try {
                ssdp.receive(request)
                if (request.address == ip && String(request.data, 0, request.length).startsWith("M-SEARCH ")) {
                    ssdp.send(DatagramPacket(reply, reply.size, request.socketAddress))
                }
            } catch (e: SocketException) {
                if (!ssdp.isClosed) throw e
            }
        }
    }

    private val http = thread(isDaemon = true) {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (e: SocketException) {
                if (server.isClosed) break else throw e
            }
            socket.use {
                if (it.inetAddress != ip) return@use
                it.soTimeout = 3000
                val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val headers = generateSequence { input.readLine() }.takeWhile { line -> line.isNotEmpty() }.toList()
                var status = "200 OK"
                val xml = if (headers.first().startsWith("GET /tv.xml ")) {
                    """<root xmlns="urn:schemas-upnp-org:device-1-0"><device>
                        <friendlyName>Emulator TV</friendlyName><serviceList><service>
                        <serviceType>$service</serviceType><controlURL>/control</controlURL>
                        </service></serviceList></device></root>"""
                } else {
                    check(headers.first().startsWith("POST /control "))
                    val length = headers.first { h -> h.startsWith("Content-Length:", true) }
                        .substringAfter(':').trim().toInt()
                    val body = CharArray(length).apply { input.readFully(this) }.concatToString()
                    val action = headers.first { h -> h.startsWith("SOAPACTION:", true) }
                        .substringAfter('#').trimEnd('"')
                    check(body.contains("<u:$action "))
                    if (action == "SetAVTransportURI") {
                        media = body.substringAfter("<CurrentURI>").substringBefore("</CurrentURI>")
                        Thread.sleep(linkDelayMs)
                    }
                    if (action == "Seek") {
                        check(body.contains("<Unit>REL_TIME</Unit>"))
                        seekTo = body.substringAfter("<Target>").substringBefore("</Target>")
                    }
                    if (action != "GetTransportInfo" && action != "GetPositionInfo") actions += action
                    if (action == "SetAVTransportURI" && withholdLinkReply) {
                        // The TV loaded the URI but the controller never got an acknowledgement.
                        it.soTimeout = 15_000
                        input.read()
                        return@use
                    }
                    val output = when (action) {
                        "GetMediaInfo" -> if (changedMedia) "<CurrentURI>http://example.org/other.mp4</CurrentURI>"
                            else "<CurrentURI>$media</CurrentURI>"
                        "GetTransportInfo" -> "<CurrentTransportState>$transport</CurrentTransportState>" +
                            "<CurrentTransportStatus>" + (if (error) "ERROR_OCCURRED" else "OK") + "</CurrentTransportStatus>"
                        "GetPositionInfo" -> "<TrackURI>$media</TrackURI><RelTime>0:06:25.124</RelTime>" +
                            "<TrackDuration>0:20:00</TrackDuration>"
                        else -> ""
                    }
                    if (action == "SetAVTransportURI" && rejectLink) {
                        status = "500 Internal Server Error"
                        """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
                            <s:Body><s:Fault><detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0">
                            <errorCode>716</errorCode></UPnPError></detail></s:Fault></s:Body></s:Envelope>"""
                    } else """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
                        <s:Body><u:${action}Response xmlns:u="$service">$output</u:${action}Response></s:Body></s:Envelope>"""
                }
                val out = it.getOutputStream()
                out.write(("HTTP/1.1 $status\r\nConnection: close\r\nContent-Type: text/xml\r\n" +
                    "Content-Length: ${xml.length}\r\n\r\n$xml").toByteArray())
            }
        }
    }

    private fun java.io.Reader.readFully(chars: CharArray) {
        var pos = 0
        while (pos < chars.size) {
            val count = read(chars, pos, chars.size - pos)
            check(count > 0)
            pos += count
        }
    }

    override fun close() {
        ssdp.close()
        server.close()
        discovery.join(1000)
        http.join(1000)
    }
}
