package app.mobile2tv

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl

internal data class CastState(
    val browserStart: String? = null,
    val input: String = "",
    val sources: List<HttpUrl> = emptyList(),
    val media: HttpUrl? = null,
    val devices: List<Renderer> = emptyList(),
    val selected: Renderer? = null,
    val throughPhone: Boolean = true,
    val autoReconnect: Boolean = true,
    val reconnecting: Boolean = false,
    val playback: Playback? = null,
    val lastPosition: String? = null,
    val powerStatus: String? = null,
    val relayStatus: String = "",
    val active: Boolean = false,
    val busy: Boolean = false,
    val message: String = "",
    val error: Boolean = false
)

internal class CastModel(app: Application) : AndroidViewModel(app) {
    val power = CastPower(app)
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private var network: Network? = null
    private var job: Job? = null
    private var relay: VideoRelay? = null
    private var monitor: Job? = null
    private var retryAvailable = false
    private var pauseRequested = false
    private val networkMonitor = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(lost: Network) {
            viewModelScope.launch { onWifiLost(lost) }
        }
    }

    fun onWifiLost(lost: Network) {
        if (lost != network || relay == null) return
        val message = power.lossMessage(state.lastPosition)
        job?.cancel()
        closeRelay()
        network = null
        state = state.copy(devices = emptyList(), selected = null)
        fail(message)
    }

    init {
        // Android may prefer mobile data during an internet outage while the TV is still reachable.
        val wifiNetworks = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        connectivity.registerNetworkCallback(wifiNetworks, networkMonitor)
    }

    override fun onCleared() {
        connectivity.unregisterNetworkCallback(networkMonitor)
        closeRelay()
    }

    private val lastLink = LastLink(app)
    var savedLink by mutableStateOf(lastLink.read())
        private set
    var state by mutableStateOf(CastState(input = savedLink.orEmpty()))
        private set

    private fun rememberCast() {
        val input = state.input.trim()
        if (input == savedLink) return
        lastLink.save(input)
        savedLink = lastLink.read()
    }

    fun forget() {
        if (state.busy || state.active || state.input != savedLink) return
        lastLink.clear()
        savedLink = null
        edit("")
    }

    fun route(throughPhone: Boolean) {
        if (!state.busy && !state.active) {
            state = state.copy(throughPhone = throughPhone, relayStatus = "", message = "", error = false)
        }
    }

    fun allowReconnect(allowed: Boolean) {
        if (!state.busy && !state.active) state = state.copy(autoReconnect = allowed)
    }

    private fun closeRelay() {
        monitor?.cancel()
        monitor = null
        retryAvailable = false
        pauseRequested = false
        if (state.reconnecting) job?.cancel()
        val old = relay
        relay = null
        power.release()
        old?.close()
        state = state.copy(active = false, relayStatus = "", playback = null, lastPosition = null, powerStatus = null,
            reconnecting = false, busy = state.busy && !state.reconnecting)
    }

    private fun relayUpdate(sender: VideoRelay, message: String) {
        viewModelScope.launch {
            if (relay !== sender) return@launch
            if (sender.closed) {
                closeRelay()
                fail(message)
            } else {
                state = state.copy(relayStatus = message)
                if (state.active && sender.sentVideo) rememberCast()
            }
        }
    }

    fun shared(text: String) {
        job?.cancel()
        closeRelay()
        val link = sharedLink(text)
        state = if (link.length <= 8192) CastState(input = link, autoReconnect = state.autoReconnect)
            else CastState(error = true, message = "This link is too long. Try a shorter public video link.")
    }

    fun edit(text: String) {
        closeRelay()
        state = state.copy(input = text, sources = emptyList(), media = null, active = false,
            message = "", error = false)
    }

    fun browse(address: String = state.input) {
        if (!state.busy) state = state.copy(browserStart = address)
    }

    fun closeBrowser() {
        state = state.copy(browserStart = null)
    }

    fun usePage(page: HttpUrl, videos: List<HttpUrl>) {
        if (state.browserStart == null || videos.isEmpty()) return
        closeRelay()
        state = state.copy(browserStart = null, input = page.toString(), sources = videos,
            media = videos.singleOrNull(), active = false, message = "", error = false)
    }

    fun select(media: HttpUrl) {
        if (media == state.media) return
        closeRelay()
        state = state.copy(media = media, active = false, message = "", error = false)
    }

    fun select(tv: Renderer) {
        if (tv == state.selected) return
        closeRelay()
        state = state.copy(selected = tv, active = false, message = "", error = false)
    }

    private fun fail(message: String) {
        if (!state.active && relay != null) {
            val detail = state.relayStatus
            closeRelay()
            state = state.copy(relayStatus = detail.ifEmpty { "TV didn’t request the phone stream." })
        }
        state = state.copy(busy = false, reconnecting = false, message = message, error = true)
    }

    private fun <T> request(progress: String, failure: String, work: suspend () -> T, done: (T) -> Unit) {
        if (state.busy) return
        monitor?.cancel()
        state = state.copy(busy = true, message = progress, error = false)
        job = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { work() }
                state = state.copy(busy = false, message = "")
                done(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (rejected: TvFailure) {
                currentCoroutineContext().ensureActive()
                fail(rejected.message ?: failure)
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                fail(failure)
            }
            if (state.active) watch()
        }
    }

    fun findVideos() {
        val input = state.input
        edit(input)
        val url = mediaUrl(input) ?: return fail("Enter a public HTTPS link without a username or password.")
        if (url.isStoryblocks() && !url.encodedPath.endsWith(".mp4", true)) return browse()
        request("Looking for videos…", "Couldn’t open this link. Check the address or use a direct MP4 link.",
            { resolveMedia(input) }) { videos ->
            if (videos.isEmpty()) fail("No MP4 found in the page source. Try opening the page in Browse.")
            else state = state.copy(sources = videos, media = videos.singleOrNull())
        }
    }

    private fun wifi() = connectivity.activeNetwork?.takeIf {
        connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    fun discover() {
        closeRelay()
        state = state.copy(devices = emptyList(), selected = null, active = false)
        val current = wifi() ?: return fail("Connect your phone to Wi-Fi on the TV’s network, then search again.")
        network = current
        request("Looking for TVs…", "Search failed. Check Wi-Fi and try again.",
            { Dlna(current).discover() }) { devices ->
            if (devices.isEmpty()) fail("No TVs found. Check Wi-Fi and enable DLNA playback on your TV.")
            else state = state.copy(devices = devices)
        }
    }

    private suspend fun startRelay(current: Network, tv: Renderer, media: HttpUrl): HttpUrl {
        val server = try {
            phoneRelay(current, tv, media, ::relayUpdate)
        } catch (_: Exception) {
            throw TvFailure("Phone stream", "Couldn’t open the local address. Check Wi-Fi and search again.")
        }
        try {
            withContext(Dispatchers.Main.immediate) {
                if (wifi() != current) throw TvFailure("Phone stream", "Wi-Fi changed. Search again.")
                relay = server
                state = state.copy(relayStatus = "", powerStatus = power.acquire())
            }
            currentCoroutineContext().ensureActive()
            return server.url
        } catch (failure: Exception) {
            server.close()
            throw failure
        }
    }

    private fun watch() {
        val server = relay ?: return
        val current = network ?: return
        val tv = state.selected ?: return
        monitor = viewModelScope.launch {
            val dlna = Dlna(current)
            var previous: Playback? = null
            while (relay === server && !server.closed) {
                delay(5_000)
                val report = withContext(Dispatchers.IO) {
                    try {
                        dlna.playback(tv, server.url)
                    } catch (_: TvFailure) {
                        Playback(TvState.Unknown)
                    }
                }
                if (relay !== server || server.closed) break
                if (report.state == TvState.OtherMedia) {
                    closeRelay()
                    fail("TV switched to another video. Phone stream closed.")
                    break
                }
                state = state.copy(playback = report, lastPosition = report.position ?: state.lastPosition)
                if (report.state == TvState.Playing) rememberCast()
                if (retryAvailable && !pauseRequested && report.canRecoverAfter(previous)) {
                    retryAvailable = false
                    reconnect(automatic = true)
                    break
                }
                if (report.state == TvState.Stopped || report.state == TvState.Error) {
                    power.release()
                    state = state.copy(powerStatus = null)
                } else if (state.powerStatus == null && report.state == TvState.Playing) {
                    state = state.copy(powerStatus = power.acquire())
                }
                previous = report
            }
        }
    }

    fun reconnect(automatic: Boolean = false) {
        val server = relay ?: return
        val current = network ?: return
        val tv = state.selected ?: return
        if (state.busy || !state.active || server.closed) return
        if (connectivity.getNetworkCapabilities(current)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
            return onWifiLost(current)
        }
        val position = state.lastPosition
        state = state.copy(reconnecting = true, powerStatus = power.acquire())
        request("Reconnecting to ${tv.name}…", "Couldn’t reconnect. Check the TV screen.", {
            val dlna = Dlna(current)
            val context = currentCoroutineContext()
            fun checkSession() {
                context.ensureActive()
                if (server.closed) throw CancellationException()
            }
            if (automatic && !dlna.confirmsFailure(tv, server.url)) {
                throw TvFailure("Reconnect", "TV no longer confirms the error on this video. Check the screen.")
            }
            dlna.start(tv, server.url, ::checkSession)
            if (position != null) {
                delay(750)
                checkSession()
                try {
                    dlna.send(tv, "Seek", "<Unit>REL_TIME</Unit><Target>$position</Target>")
                } catch (_: TvFailure) {
                    throw TvFailure("Seek", "TV accepted the video but didn’t confirm $position. Playback may start from the beginning.")
                }
            }
        }) {
            pauseRequested = false
            state = state.copy(reconnecting = false, playback = null,
                message = if (position == null) "TV accepted the restart. Check the screen."
                    else "Requested playback from $position. Check the TV screen.")
        }
    }

    fun send(control: Control? = null) {
        if (control == Control.Stop && state.reconnecting) {
            job?.cancel()
            state = state.copy(busy = false, reconnecting = false)
        }
        if (state.busy) return
        val tv = state.selected ?: return
        val media = state.media ?: return
        if (control == null && state.active || control != null && !state.active) return
        val current = if (relay != null) network?.takeIf {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } else wifi()
        if (current == null || current != network) {
            if (relay != null) network?.let { return onWifiLost(it) }
            closeRelay()
            return fail("Wi-Fi changed. Search for your TV again.")
        }
        val proxy = state.throughPhone
        if (control == Control.Pause) pauseRequested = true
        if (control == Control.Resume && proxy) state = state.copy(powerStatus = power.acquire())
        if (control == Control.Stop && proxy) closeRelay()
        request("Sending to ${tv.name}…", "TV didn’t confirm the request. Retry or search again.", {
            val dlna = Dlna(current)
            if (control == null) {
                val url = if (proxy) startRelay(current, tv, media) else media
                val context = currentCoroutineContext()
                dlna.start(tv, url) { context.ensureActive() }
            } else dlna.send(tv, control.action, control.args)
        }) {
            state = state.copy(active = control != Control.Stop, playback = null,
                message = if (control == null) "TV accepted the video. Check the screen for playback."
                else "TV accepted the ${control.name.lowercase()} request.")
            if (control == null) {
                retryAvailable = state.autoReconnect
                // A renderer may have fetched bytes before acknowledging Play.
                if (!proxy || relay?.sentVideo == true) rememberCast()
            }
            if (control == Control.Resume) pauseRequested = false
        }
    }
}
