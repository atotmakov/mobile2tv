package app.mobile2tv

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.w3c.dom.Element
import java.util.Locale

internal enum class TvState(val label: String) {
    Playing("Playing"), Paused("Paused"), Switching("TV is loading the video"),
    Stopped("TV stopped playback"), Error("TV reported a playback error"),
    OtherMedia("TV switched to another video"), Unknown("TV playback status unavailable")
}

internal data class Playback(
    val state: TvState,
    val position: String? = null,
    val midVideo: Boolean = false
) {
    fun canRecoverAfter(previous: Playback?) = state == TvState.Error &&
        previous?.state == TvState.Playing && previous.midVideo && previous.position != null
}

// Only use unique, direct children of the verified SOAP response.
internal fun Element.field(name: String): String? {
    val nodes = getElementsByTagNameNS("*", name)
    return if (nodes.length == 1 && nodes.item(0).parentNode == this) nodes.item(0).textContent else null
}

private val clockTime = Regex("""([0-9]{1,2}):([0-5][0-9]):([0-5][0-9])(?:\.[0-9]+)?""")

private fun seconds(raw: String?): Int? {
    val (h, m, s) = clockTime.matchEntire(raw ?: return null)?.destructured ?: return null
    return h.toInt() * 3600 + m.toInt() * 60 + s.toInt()
}

internal fun readPlayback(http: OkHttpClient, tv: Renderer, media: HttpUrl): Playback {
    val transport = post(http, tv, "GetTransportInfo", "")
    val status = transport.field("CurrentTransportStatus")
    val state = when (transport.field("CurrentTransportState")) {
        "PLAYING" -> TvState.Playing
        "PAUSED_PLAYBACK" -> TvState.Paused
        "TRANSITIONING" -> TvState.Switching
        "STOPPED" -> if (status == "ERROR_OCCURRED") TvState.Error else TvState.Stopped
        "NO_MEDIA_PRESENT" -> TvState.Stopped
        else -> TvState.Unknown
    }
    if (state != TvState.Playing && state != TvState.Paused) return Playback(state)
    val track = try {
        post(http, tv, "GetPositionInfo", "")
    } catch (_: TvFailure) {
        return Playback(TvState.Unknown)
    }
    val uri = track.field("TrackURI")
    if (uri.isNullOrBlank() || uri == "NOT_IMPLEMENTED") return Playback(TvState.Unknown)
    if (uri != media.toString()) return Playback(TvState.OtherMedia)
    val duration = seconds(track.field("TrackDuration"))?.takeIf { it > 0 }
    val time = seconds(track.field("RelTime")) ?: return Playback(state)
    if (time == 0 || duration != null && time >= duration) return Playback(state)
    val label = String.format(Locale.ROOT, "%02d:%02d:%02d", time / 3600, time / 60 % 60, time % 60)
    return Playback(state, label, status == "OK" && duration != null && duration - time > 15)
}
