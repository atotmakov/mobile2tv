package app.mobile2tv

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class MediaTest {
    private val page = "https://example.org/watch/17".toHttpUrl()

    @Test fun storyblocksDetailPageIsDistinctFromHomeAndOtherHosts() {
        val detail = "https://www.storyblocks.com/video/stock/gentle-ocean-waves-texture-loop-352540639"
        assertTrue(mediaUrl(sharedLink("Take a look\n$detail"))!!.isStoryblocksClip())
        assertTrue(STORYBLOCKS.toHttpUrl().isStoryblocks())
        assertFalse(STORYBLOCKS.toHttpUrl().isStoryblocksClip())
        assertFalse("https://storyblocks.com.example.org/video/stock/foo".toHttpUrl().isStoryblocks())
        assertFalse("https://www.storyblocks.com/video/stock/".toHttpUrl().isStoryblocksClip())
    }

    @Test fun browserAcceptsTypedAndDirectVideosOnceAndDropsUnsafeResults() {
        val sources = listOf(
            "https://example.org/video.MP4?sig=x%2By" to "",
            "https://example.org/video.MP4?sig=x%2By" to "video/mp4",
            "https://cdn.example.org/play" to "video/mp4; codecs=avc1",
            "blob:https://example.org/id" to "video/mp4",
            "https://192.168.1.2/film.mp4" to "",
            "https://user:secret@example.org/v.mp4" to "",
            "https://example.org/audio" to "audio/mp4",
            "http://example.org/video.mp4" to "",
            "https://example.org/live.m3u8" to ""
        )
        assertEquals(listOf(sources[0].first, sources[2].first),
            browserSources(sources).map { it.toString() })
    }

    @Test fun browserBoundsResultsAndSupportsBareDomains() {
        assertEquals(page, browserAddress("example.org/watch/17"))
        assertNull(browserAddress("javascript:alert(1)"))
        assertNull(browserAddress("file:///sdcard/clip.mp4"))
        assertNull(browserAddress("http://example.org"))
        assertEquals(32, browserSources((1..100).map { "https://example.org/$it.mp4" to "" }).size)
    }

    @Test fun selectsSharedLinkAndPreservesSignedQuery() {
        val link = "https://example.org/v.MP4?x=1&token=a%2Bb"
        assertEquals(link, sharedLink("Movie\n$link more text"))
        assertEquals(listOf(link.toHttpUrl()), resolveMedia(link))
    }

    @Test fun rejectsInvalidAndNonPublicInputs() {
        for (value in listOf("file:///private", "text", "https://", "http://example.org/",
            "https://me:secret@example.org/a.mp4", "https://127.0.0.1/v.mp4",
            "https://192.168.1.10/a.mp4", "https://[::1]/v.mp4", "https://localhost/")) {
            assertNull(value, mediaUrl(value))
        }
    }

    @Test fun resolvesDistinctVideoSourcesAcrossHosts() {
        val html = """<video src="../first.mp4"></video>
            <video><source type='video/mp4' src='//cdn.example.net/play?a=1&amp;b=2'>
            <source src="/first.mp4"><source src="/other.webm"></video>"""
        assertEquals(listOf("https://example.org/first.mp4", "https://cdn.example.net/play?a=1&b=2"),
            pageSources(page, html).map { it.toString() })
    }

    @Test fun ignoresUnsupportedAndHiddenSources() {
        val html = """<!-- <video src="old.mp4"> --><script>let tag='<video src="ad.mp4">'</script>
            <audio><source src="audio.mp4"></audio><video data-src="hidden.mp4">
            <source src="http://example.net/insecure.mp4"><source src="https://user:pass@example.org/a.mp4">
            <source src="stream.m3u8"></video>"""
        assertTrue(pageSources(page, html).isEmpty())
    }
}
