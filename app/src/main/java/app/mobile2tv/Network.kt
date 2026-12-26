package app.mobile2tv

import android.net.Network
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

internal fun InetAddress.publicAddress(): Boolean =
    !isLoopbackAddress && !isSiteLocalAddress && !isLinkLocalAddress &&
        !isAnyLocalAddress && !isMulticastAddress &&
        !(address.size == 16 && address[0].toInt() and 0xfe == 0xfc) &&
        !(address.size == 4 && address[0].toInt() == 100 && address[1].toInt() and 0xc0 == 64)

internal fun HttpUrl.noCredentials() = username.isEmpty() && password.isEmpty()

private val base = OkHttpClient.Builder()
    .proxy(Proxy.NO_PROXY)
    .retryOnConnectionFailure(false)
    .followRedirects(false)
    .callTimeout(4, TimeUnit.SECONDS)
    .build()

internal val tvClient = base.newBuilder().callTimeout(3, TimeUnit.SECONDS).build()

internal val webClient = base.newBuilder()
    .dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            Dns.SYSTEM.lookup(hostname).filter { it.publicAddress() }
                .ifEmpty { throw UnknownHostException("No public address") }
    })
    .callTimeout(8, TimeUnit.SECONDS)
    .build()

internal fun phoneRelay(
    network: Network, tv: Renderer, media: HttpUrl, update: (VideoRelay, String) -> Unit
): VideoRelay {
    val peer = InetAddress.getByName(tv.control.host)
    require(peer is Inet4Address && peer.isSiteLocalAddress)
    // Ask the routing table which address reaches this TV. No datagram is sent.
    val local = DatagramSocket(null).use {
        network.bindSocket(it)
        it.connect(peer, tv.control.port)
        it.localAddress
    }
    if (local !is Inet4Address || local.isAnyLocalAddress || local.isLoopbackAddress) {
        throw IOException("No Wi-Fi route")
    }
    val client = webClient.newBuilder().socketFactory(network.socketFactory)
        .dns(object : Dns {
            override fun lookup(hostname: String) =
                network.getAllByName(hostname).filter { it.publicAddress() }
                    .ifEmpty { throw UnknownHostException("No public address") }
        }).build()
    return VideoRelay(local, peer, media, client, update)
}

internal fun Response.limitedText(maxBytes: Long): String {
    val content = body ?: throw IOException("Missing body")
    if (content.contentLength() > maxBytes || content.source().request(maxBytes + 1)) {
        throw IOException("Response too large")
    }
    return content.string()
}
