package app.mobile2tv

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.net.InetAddress

private val shared = Regex("""https://[^\s<>"']+""", RegexOption.IGNORE_CASE)
internal fun sharedLink(text: String) = shared.find(text)?.value ?: text.trim()

internal fun mediaUrl(text: String): HttpUrl? {
    val raw = text.trim()
    if (!raw.startsWith("https://", true) || raw.length > 8192 ||
        raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val url = raw.toHttpUrlOrNull() ?: return null
    if (!url.noCredentials() || !url.isHttps) return null
    val host = url.host.trimEnd('.')
    if (host == "localhost" || host.endsWith(".local") || host.endsWith(".localhost")) return null
    if (':' in host || host.all { it.isDigit() || it == '.' }) {
        val ip = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return null
        if (!ip.publicAddress()) return null
    } else if ('.' !in host) return null
    return url
}

private fun HttpUrl.mp4() = encodedPath.endsWith(".mp4", ignoreCase = true)

internal fun browserAddress(input: String): HttpUrl? {
    val address = input.trim()
    if (address.startsWith("https://", true)) return mediaUrl(address)
    if (address.startsWith('/') || ':' in address.substringBefore('/')) return null
    return mediaUrl("https://$address")
}

internal const val STORYBLOCKS = "https://www.storyblocks.com/"
internal fun HttpUrl.isStoryblocks() = host == "storyblocks.com" || host == "www.storyblocks.com"

internal fun HttpUrl.isStoryblocksClip() =
    isStoryblocks() && encodedPath.startsWith("/video/stock/") && pathSegments.getOrNull(2).orEmpty().isNotEmpty()

private fun supportedVideo(value: String, type: String?): HttpUrl? =
    mediaUrl(value)?.takeIf { it.mp4() || type?.substringBefore(';')?.trim().equals("video/mp4", true) }

internal fun browserSources(candidates: List<Pair<String, String>>): List<HttpUrl> =
    candidates.asSequence().take(128).mapNotNull { (src, type) -> supportedVideo(src, type) }
        .distinct().take(32).toList()

// Only inspect literal HTML media elements. Never execute scripts or load page assets.
private val tag = Regex("""(?is)<!--.*?-->|<(script|style)\b[^>]*>.*?</\1\s*>|<(/?video|source|base)\b([^<>]*)>""")
private val attribute = Regex("""(?i)\s+([a-z][\w:-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""")

internal fun pageSources(page: HttpUrl, html: String): List<HttpUrl> {
    val results = linkedSetOf<HttpUrl>()
    var inVideo = false
    var base = page
    for (match in tag.findAll(html)) {
        val name = match.groupValues[2].lowercase()
        when (name) {
            "video" -> inVideo = true
            "/video" -> { inVideo = false; continue }
            "source" -> if (!inVideo) continue
            "base" -> Unit
            else -> continue
        }
        val attrs = attribute.findAll(match.groupValues[3]).associate { part ->
            part.groupValues[1].lowercase() to part.groupValues.drop(2).joinToString("")
                .replace("&amp;", "&", true).replace("&#38;", "&")
        }
        if (name == "base") {
            attrs["href"]?.let { page.resolve(it) }?.let { base = it }
            continue
        }
        val src = attrs["src"]?.takeIf { it.isNotBlank() } ?: continue
        val url = supportedVideo(base.resolve(src)?.toString() ?: continue, attrs["type"]) ?: continue
        results.add(url)
        if (results.size == 32) break
    }
    return results.toList()
}

internal fun resolveMedia(input: String): List<HttpUrl> {
    var url = requireNotNull(mediaUrl(input))
    repeat(4) {
        if (url.mp4()) return listOf(url)
        val request = Request.Builder().url(url).build()
        webClient.newCall(request).execute().use { response ->
            if (response.isRedirect) {
                val target = response.header("Location")?.let { url.resolve(it) }
                url = requireNotNull(target?.let { mediaUrl(it.toString()) })
            } else {
                check(response.isSuccessful)
                return when (response.body?.contentType()?.subtype) {
                    "mp4" -> listOf(url)
                    "html", "xhtml+xml" -> pageSources(url, response.limitedText(2_000_000))
                    else -> emptyList()
                }
            }
        }
    }
    return emptyList()
}
