package app.mobile2tv

import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.lifecycle.ViewModelProvider
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.ExternalResource
import java.net.Inet4Address
import java.io.IOException
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

@RunWith(AndroidJUnit4::class)
class EmulatorTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val lastLink get() = LastLink(context)
    @get:Rule(order = 0) val isolateLinks = object : ExternalResource() {
        private var original: String? = null
        override fun before() {
            original = lastLink.read()
            lastLink.clear()
        }
        override fun after() {
            lastLink.clear()
            original?.let { lastLink.save(it) }
        }
    }
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()

    private fun click(text: String) = ui.onNodeWithText(text).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)

    private fun assertProtection(expected: Boolean) {
        ui.runOnIdle {
            val power = ViewModelProvider(ui.activity)[CastModel::class.java].power
            val flags = ui.activity.window.attributes.flags
            assertEquals(expected, flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
            assertEquals(expected, power.wifiHeld)
            assertEquals(expected, power.requested)
        }
    }

    private fun awaitText(text: String, timeoutMs: Long = 10_000) {
        ui.waitUntil(timeoutMs) {
            ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun share(url: String) {
        ui.runOnIdle {
            val activity = ui.activity
            activity.startActivity(Intent(activity, MainActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "Watch this\n$url")
            })
        }
        awaitText(url)
    }

    @Test fun sharedLinkReplacesBrowserAndEditingInvalidatesSelection() {
        click("Browse")
        ui.onNodeWithText("Find videos").assertIsNotEnabled()
        share("https://media.example.org/shore.mp4")
        click("Find video")
        ui.onNodeWithText("media.example.org").assertIsSelected()
        ui.onNodeWithText("Cast to TV").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextReplacement("http://example.org/test.mp4")
        ui.onNodeWithText("media.example.org").assertDoesNotExist()
        click("Find video")
        awaitText("Enter a public HTTPS link")
    }

    // Serve local HTML to the real Android WebView. Keep all navigation callbacks in the app.
    private fun openBrowser() {
        click("Browse")
        ui.runOnIdle {
            val web = (ui.activity.window.decorView as ViewGroup).descendants.filterIsInstance<WebView>().first()
            val client = web.webViewClient
            web.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (request.url.host == "example.invalid") return client.shouldInterceptRequest(view, request)
                    val html = when (request.url.path) {
                        "/one" -> """<video preload="none" src="/old.mp4"></video>"""
                        "/two" -> """
                            <video preload="none" src="/first.mp4"></video>
                            <script>
                            const v = document.createElement("video");
                            v.preload = "none";
                            v.src = "https://cdn.example.org/second.mp4";
                            document.body.appendChild(v);
                            </script>"""
                        "/video/stock/sample-123" -> """
                            <video width="80" height="45" preload="none" src="/related.mp4"></video>
                            <video width="320" height="180" preload="none"
                                src="https://cdn.example.org/watermarks/video/main.mp4"></video>"""
                        else -> "<html><body>No videos</body></html>"
                    }
                    return WebResourceResponse("text/html", "UTF-8", html.byteInputStream())
                }
                override fun onPageStarted(view: WebView, url: String, icon: Bitmap?) =
                    client.onPageStarted(view, url, icon)
                override fun onPageFinished(view: WebView, url: String) = client.onPageFinished(view, url)
                override fun doUpdateVisitedHistory(view: WebView, url: String, reload: Boolean) =
                    client.doUpdateVisitedHistory(view, url, reload)
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) =
                    client.onReceivedHttpError(view, request, response)
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) =
                    client.onReceivedError(view, request, error)
            }
        }
    }

    private fun navigate(path: String) {
        val host = if (path.startsWith("video/stock/")) "www.storyblocks.com" else "example.org"
        ui.onNode(hasSetTextAction()).performTextReplacement("https://$host/$path")
        click("Go")
        ui.waitUntil(8_000) {
            ui.onAllNodes(hasText("Find videos") and isEnabled()).fetchSemanticsNodes().size == 1
        }
    }

    @Test fun navigationAndCurrentPageSelection() {
        openBrowser()
        navigate("one")
        navigate("two")
        click("Back")
        awaitText("https://example.org/one")
        navigate("two")
        click("Find videos")
        awaitText("second.mp4")
        ui.onNodeWithText("first.mp4", substring = true).assertIsNotSelected()
        ui.onNodeWithText("old.mp4", substring = true).assertDoesNotExist()
        click("cdn.example.org")
        ui.onNodeWithText("cdn.example.org").assertIsSelected()
        ui.onNodeWithText("Cast to TV").assertIsNotEnabled()
    }

    @Test fun failedPageDisablesScanAndAllowsRecovery() {
        openBrowser()
        // WebView rejects port 1 locally and issues a real main-frame error callback.
        ui.onNode(hasSetTextAction()).performTextReplacement("https://example.invalid:1/missing")
        click("Go")
        awaitText("another page")
        ui.onNodeWithText("Find videos").assertIsNotEnabled()
        navigate("empty")
        click("Find videos")
        awaitText("No public MP4 found")
        click("Close")
        ui.onNodeWithText("Cast to TV").assertIsNotEnabled()
    }

    @Test fun storyblocksFixtureSelectsMainPreviewOnly() {
        openBrowser()
        navigate("video/stock/sample-123")
        awaitText("Play the watermarked preview")
        click("Find videos")
        awaitText("main.mp4")
        ui.onNodeWithText("related.mp4", substring = true).assertDoesNotExist()
        ui.onNodeWithText("cdn.example.org").assertIsSelected()
    }

    private fun withSelectedTv(test: (TestRenderer) -> Unit) {
        assumeTrue(Build.MODEL.contains("sdk_gphone"))
        val cm = ui.activity.getSystemService(ConnectivityManager::class.java)
        val ip = cm.getLinkProperties(cm.activeNetwork)!!.linkAddresses
            .map { it.address }.filterIsInstance<Inet4Address>().first()
        TestRenderer(ip).use { tv ->
            share("https://media.example.org/shore.mp4")
            click("Find video")
            click("Find TVs")
            awaitText("Emulator TV")
            click("Emulator TV")
            assertEquals(emptyList<String>(), tv.actions.toList())
            test(tv)
        }
    }

    @Test fun rejectionKeepsSelectionAndSlowerRetrySucceeds() = withSelectedTv { tv ->
        tv.rejectLink = true
        click("Cast to TV")
        awaitText("UPnP 716")
        assertProtection(false)
        assertEquals(listOf("SetAVTransportURI"), tv.actions.toList())
        ui.onNodeWithText("Pause").assertDoesNotExist()
        tv.rejectLink = false
        tv.linkDelayMs = 3500
        click("Cast to TV")
        awaitText("TV accepted the video")
        assertEquals(listOf("SetAVTransportURI", "SetAVTransportURI", "Play"), tv.actions.toList())
    }

    @Test fun timedOutSetChecksSelectedLinkWithoutResending() = withSelectedTv { tv ->
        tv.withholdLinkReply = true
        click("Cast to TV")
        awaitText("TV accepted the video", 18_000)
        assertEquals(listOf("SetAVTransportURI", "GetMediaInfo", "Play"), tv.actions.toList())
        ui.onNodeWithText("Pause").assertIsEnabled()
    }

    @Test fun relayTransfersLargeBinaryRangeOnAndroidWifi() = checkTransfer(false)

    @Test fun relayResumesInterruptedSeekOnAndroidWifi() = checkTransfer(true)

    private fun checkTransfer(interrupt: Boolean) {
        assumeTrue(Build.MODEL.contains("sdk_gphone"))
        val cm = ui.activity.getSystemService(ConnectivityManager::class.java)
        val wifi = cm.activeNetwork!!
        val ip = cm.getLinkProperties(wifi)!!.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>().first()
        val bytes = ByteArray(256_000) { (it % 251).toByte() }
        val source = "https://media.example.org/shore.mp4?token=private".toHttpUrl()
        val offsets = java.util.concurrent.CopyOnWriteArrayList<String>()
        val origin = webClient.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url == source)
            offsets.add(request.header("Range")!!)
            val start = if (offsets.size == 1) 0 else 65_537
            val end = if (interrupt && start == 0) 65_537 else bytes.size
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Partial Content")
                .code(206).header("Content-Range", "bytes ${1000 + start}-256999/300000")
                .header("Content-Type", "video/mp4").header("Content-Length", (bytes.size - start).toString())
                .body(bytes.copyOfRange(start, end).toResponseBody()).build()
        }.build()
        VideoRelay(ip, ip, source, origin).use { relay ->
            val request = Request.Builder().url(relay.url).header("Range", "bytes=1000-256999").build()
            tvClient.newBuilder().socketFactory(wifi.socketFactory).build().newCall(request).execute().use {
                assertEquals(206, it.code)
                assertEquals("bytes 1000-256999/300000", it.header("Content-Range"))
                assertArrayEquals(bytes, it.body!!.bytes())
                val expected = if (interrupt) listOf("bytes=1000-256999", "bytes=66537-256999")
                    else listOf("bytes=1000-256999")
                assertEquals(expected, offsets.toList())
            }
        }
    }

    @Test fun phoneRouteUsesTemporaryAddressAndStopClosesIt() = withSelectedTv { tv ->
        assertProtection(false)
        ui.onNodeWithText("Stream through phone").assertIsOn()
        click("Cast to TV")
        awaitText("TV accepted the video")
        assertProtection(true)
        val local = tv.media!!
        assertTrue(local.startsWith("http://") && local.endsWith(".mp4") && !local.contains("example.org"))
        val wrong = Request.Builder().url(local.substringBeforeLast('/') + "/wrong.mp4").build()
        tvClient.newCall(wrong).execute().use { assertEquals(404, it.code) }
        click("Stop")
        awaitText("accepted the stop request")
        assertProtection(false)
        assertThrows(IOException::class.java) { tvClient.newCall(wrong).execute().close() }
    }

    @Test fun castProtectionSurvivesRecreationAndEndsOnNewShare() = withSelectedTv {
        click("Cast to TV")
        awaitText("Wi-Fi lock held")
        assertProtection(true)
        ui.activityRule.scenario.recreate()
        awaitText("Wi-Fi lock held")
        assertProtection(true)
        share("https://media.example.org/new.mp4")
        assertProtection(false)
    }

    @Test fun selectedNetworkLossReleasesProtectionAndReportsLastTime() = withSelectedTv { tv ->
        click("Cast to TV")
        awaitText("Playing · 00:06:25")
        assertProtection(true)
        ui.runOnIdle {
            val wifi = ui.activity.getSystemService(ConnectivityManager::class.java).activeNetwork!!
            ViewModelProvider(ui.activity)[CastModel::class.java].onWifiLost(wifi)
        }
        awaitText("Wi-Fi is still on")
        awaitText("Last TV position was 00:06:25")
        assertProtection(false)
        assertEquals(listOf("SetAVTransportURI", "Play"), tv.actions.toList())
        ui.onNodeWithText("Find TVs").assertIsEnabled()
    }

    @Test fun confirmedPlaybackFailureRecastsOnceAtLastTime() = withSelectedTv { tv ->
        click("Cast to TV")
        awaitText("Playing · 00:06:25")
        val original = tv.media
        tv.error = true
        tv.transport = "STOPPED"
        awaitText("Requested playback from 00:06:25", 15_000)
        assertEquals(original, tv.media)
        assertEquals("00:06:25", tv.seekTo)
        awaitText("TV reported a playback error", 12_000)
        assertEquals(2, tv.actions.count { it == "Play" })
        click("Stop")
        awaitText("accepted the stop request")
        ui.onNodeWithText("Reconnect at 00:06:25").assertDoesNotExist()
    }

    @Test fun stopDuringReconnectCancelsPlayAndSeek() = withSelectedTv { tv ->
        click("Cast to TV")
        awaitText("Playing · 00:06:25")
        tv.linkDelayMs = 2500
        tv.error = true
        tv.transport = "STOPPED"
        awaitText("Reconnecting to Emulator TV")
        click("Stop")
        awaitText("accepted the stop request")
        assertEquals(1, tv.actions.count { it == "Play" })
        assertEquals(0, tv.actions.count { it == "Seek" })
    }

    @Test fun changedMediaPreventsAutomaticRestart() = withSelectedTv { tv ->
        click("Cast to TV")
        awaitText("Playing · 00:06:25")
        tv.changedMedia = true
        tv.error = true
        tv.transport = "STOPPED"
        awaitText("TV no longer confirms")
        assertEquals(listOf("SetAVTransportURI", "Play", "GetMediaInfo"), tv.actions.toList())
    }

    @Test fun optingOutLeavesPlaybackErrorForManualRecovery() = withSelectedTv { tv ->
        click("Reconnect once if the TV reports a playback error")
        click("Cast to TV")
        awaitText("Playing · 00:06:25")
        tv.error = true
        tv.transport = "STOPPED"
        awaitText("TV reported a playback error")
        ui.onNodeWithText("Reconnect at 00:06:25").assertIsEnabled()
        assertEquals(listOf("SetAVTransportURI", "Play"), tv.actions.toList())
    }

    @Test fun ordinaryStopOnlyOffersManualRecovery() = withSelectedTv { tv ->
        click("Cast to TV")
        awaitText("Playing · 00:06:25")
        tv.transport = "STOPPED"
        awaitText("TV stopped playback")
        assertProtection(false)
        assertEquals(1, tv.actions.count { it == "Play" })
        click("Reconnect at 00:06:25")
        awaitText("Requested playback from 00:06:25")
        assertProtection(true)
        assertEquals("00:06:25", tv.seekTo)
        assertEquals(2, tv.actions.count { it == "Play" })
    }

    @Test fun relayRestoresPageAfterFreshLaunchAndForgetsIt() = withSelectedTv { tv ->
        val page = "https://www.storyblocks.com/video/stock/shore-123?clip=2"
        ui.runOnIdle {
            val model = ViewModelProvider(ui.activity)[CastModel::class.java]
            model.browse()
            model.usePage(page.toHttpUrl(), listOf("https://media.example.org/shore.mp4?token=temporary".toHttpUrl()))
        }
        click("Cast to TV")
        awaitText("TV accepted the video")
        assertEquals(null, lastLink.read())
        awaitText("Playing · 00:06:25")
        assertEquals(page, lastLink.read())
        click("Stop")
        awaitText("accepted the stop request")
        val actions = tv.actions.toList()
        ui.activityRule.scenario.close()
        ActivityScenario.launch(MainActivity::class.java).use { fresh ->
            fresh.onActivity {
                val model = ViewModelProvider(it)[CastModel::class.java]
                assertEquals(page, model.state.input)
                assertTrue(model.state.sources.isEmpty() && model.state.selected == null && !model.state.active)
                model.forget()
                assertEquals("", model.state.input)
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { fresh ->
            fresh.onActivity { assertEquals("", ViewModelProvider(it)[CastModel::class.java].state.input) }
        }
        assertEquals(actions, tv.actions.toList())
    }

    @Test fun directLinkSurvivesDraftAndRejectionAndYieldsToIncomingShare() = withSelectedTv { tv ->
        val original = "https://media.example.org/shore.mp4"
        val next = "https://media.example.org/another.mp4?quality=hd"
        click("Stream through phone")
        click("Cast to TV")
        awaitText("TV accepted the video")
        assertEquals(original, lastLink.read())
        click("Stop")
        awaitText("accepted the stop request")
        ui.onNode(hasSetTextAction()).performTextReplacement(next)
        click("Find video")
        tv.rejectLink = true
        click("Cast to TV")
        awaitText("UPnP 716")
        assertEquals(original, lastLink.read())
        tv.rejectLink = false
        click("Cast to TV")
        awaitText("TV accepted the video")
        assertEquals(next, lastLink.read())
        ui.activityRule.scenario.close()
        val share = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, original)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ActivityScenario.launch<MainActivity>(share).use { fresh ->
            fresh.onActivity { assertEquals(original, ViewModelProvider(it)[CastModel::class.java].state.input) }
        }
        assertEquals(next, lastLink.read())
    }

    @Test fun discoverAndControlEmulatedTv() {
        withSelectedTv { tv ->
            click("Stream through phone")
            ui.onNodeWithText("Stream through phone").assertIsOff()
            click("Cast to TV")
            awaitText("TV accepted the video")
            assertProtection(false)
            assertEquals("https://media.example.org/shore.mp4", tv.media)
            for (command in listOf("Pause", "Resume", "Stop")) {
                click(command)
                awaitText("accepted the ${command.lowercase()} request")
            }
            assertEquals(listOf("SetAVTransportURI", "Play", "Pause", "Play", "Stop"), tv.actions.toList())
            ui.onNodeWithText("Cast to TV").assertIsEnabled()
        }
    }
}
