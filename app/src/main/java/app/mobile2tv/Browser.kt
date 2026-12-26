package app.mobile2tv

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import okhttp3.HttpUrl
import org.json.JSONArray

// Read only the current document. No JavaScript interface or native actions are exposed.
private const val VIDEO_SCAN = """
((mainPreviewOnly) => {
    const found = [];
    function add(url, type) {
        if (url && url.length <= 8192 && found.length < 128)
            found.push([url, (type || '').slice(0, 128)]);
    }
    let videos = Array.from(document.querySelectorAll('video'));
    if (mainPreviewOnly) {
        // Storyblocks detail pages can also contain several smaller related clips.
        const area = v => v.clientWidth * v.clientHeight;
        videos = videos.filter(v => area(v) > 0).sort((a, b) => area(b) - area(a)).slice(0, 1);
    }
    for (const video of videos) {
        if (video.mediaKeys) continue;
        add(video.currentSrc, '');
        add(video.src, video.type);
        for (const source of video.querySelectorAll('source[src]')) {
            add(source.src, source.type);
            if (found.length >= 128) break;
        }
        if (found.length >= 128) break;
    }
    return found;
})
"""

private fun scanResults(json: String?): List<HttpUrl> {
    if (json == null || json.length > 1_200_000) return emptyList()
    return runCatching {
        val entries = JSONArray(json)
        browserSources(List(minOf(entries.length(), 128)) { i ->
            val pair = entries.getJSONArray(i)
            pair.getString(0) to pair.getString(1)
        })
    }.getOrDefault(emptyList())
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun Browser(initial: String, close: () -> Unit, usePage: (HttpUrl, List<HttpUrl>) -> Unit) {
    var address by remember { mutableStateOf(initial) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(browserAddress(initial) != null) }
    var loadFailed by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf<HttpUrl?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current

    fun open() {
        val url = browserAddress(address)
        if (url == null) {
            notice = "Enter a public website address or HTTPS link."
            return
        }
        focus.clearFocus()
        page = null
        loading = true
        notice = ""
        web?.loadUrl(url.toString())
    }

    fun back() {
        val view = web
        if (view != null && view.canGoBack()) view.goBack() else close()
    }

    fun scan() {
        val view = web ?: return
        val current = view.url?.let(::mediaUrl) ?: return
        if (current.isStoryblocks() && !current.isStoryblocksClip()) {
            notice = "Open a Storyblocks video detail page first, then play its preview."
            return
        }
        val ticket = ++generation
        scanning = true
        notice = ""
        view.evaluateJavascript("$VIDEO_SCAN(${current.isStoryblocksClip()})") { json ->
            if (ticket != generation || web !== view) return@evaluateJavascript
            scanning = false
            if (view.url?.let(::mediaUrl) != current) {
                notice = "The page changed. Try again."
                return@evaluateJavascript
            }
            val videos = (browserSources(listOf(current.toString() to "")) + scanResults(json))
                .distinct().take(32)
            if (videos.isEmpty()) {
                notice = "No public MP4 found. Start the video on this page and try again, or open another site."
            } else usePage(current, videos)
        }
    }

    BackHandler { back() }
    LaunchedEffect(generation, loading, scanning) {
        if (loading || scanning) {
            delay(if (scanning) 5_000L else 25_000L)
            generation++
            if (loading) {
                loadFailed = true
                page = null
                web?.stopLoading()
            }
            loading = false
            scanning = false
            notice = "Timed out. Try again or open another page."
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().zIndex(1f).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = address, onValueChange = { address = it; notice = "" },
                modifier = Modifier.weight(1f), singleLine = true,
                label = { Text("Website address") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { open() })
            )
            TextButton(onClick = ::open) { Text("Go") }
        }
        if (loading || scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        web = this
                        isSaveEnabled = false
                        settings.apply {
                            javaScriptEnabled = true
                            javaScriptCanOpenWindowsAutomatically = false
                            allowFileAccess = false
                            allowContentAccess = false
                            domStorageEnabled = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            cacheMode = WebSettings.LOAD_NO_CACHE
                            mediaPlaybackRequiresUserGesture = true
                            setGeolocationEnabled(false)
                        }
                        CookieManager.getInstance().setAcceptCookie(false)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (mediaUrl(request.url.toString()) != null) return false
                                if (request.isForMainFrame) notice = "Only public HTTPS pages can open here."
                                return true
                            }

                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                if (mediaUrl(request.url.toString()) != null) return null
                                return WebResourceResponse("text/plain", "UTF-8", null)
                            }

                            override fun onPageStarted(view: WebView, url: String, icon: Bitmap?) {
                                generation++
                                scanning = false
                                loading = true
                                loadFailed = false
                                page = null
                                notice = ""
                                address = url
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                if (view.url != url) return
                                loading = false
                                canGoBack = view.canGoBack()
                                if (!loadFailed) page = mediaUrl(url)
                            }

                            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                                address = url
                                canGoBack = view.canGoBack()
                                if (!loading && !loadFailed) page = mediaUrl(url)
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) {
                                    loadFailed = true
                                    loading = false
                                    page = null
                                    notice = "Couldn’t load this site. Check the address or try another page."
                                }
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                if (request.isForMainFrame) {
                                    loadFailed = true
                                    loading = false
                                    page = null
                                    notice = "This page returned an error (${response.statusCode}). Try another page."
                                }
                            }
                        }
                        browserAddress(initial)?.let { loadUrl(it.toString()) }
                    }
                },
                onRelease = { view ->
                    web = null
                    view.stopLoading()
                    view.webViewClient = WebViewClient()
                    view.clearHistory()
                    view.destroy()
                }
            )
            if (page == null && !loading && notice.isEmpty()) {
                Text("Enter a site above, open a video, then tap Find videos.",
                    Modifier.align(Alignment.Center).padding(28.dp))
            }
        }
        val hint = when {
            notice.isNotEmpty() -> notice
            page?.isStoryblocksClip() == true -> "Play the watermarked preview, then tap Find videos."
            page?.isStoryblocks() == true -> "Open a clip to select its watermarked preview."
            else -> ""
        }
        if (hint.isNotEmpty()) Text(hint, Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            color = if (notice.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = ::back, enabled = canGoBack) { Text("Back") }
            TextButton(onClick = close) { Text("Close") }
            Spacer(Modifier.weight(1f))
            Button(onClick = ::scan, enabled = page != null && !loading && !scanning) { Text("Find videos") }
        }
    }
}
