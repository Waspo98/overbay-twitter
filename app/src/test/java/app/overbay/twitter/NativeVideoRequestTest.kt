package app.overbay.twitter

import app.overbay.twitter.video.NativeVideoRequest
import app.overbay.twitter.video.formatTimeMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeVideoRequestTest {

    @Test
    fun parseJsonValidatesTrustedStreamsAndMetadata() {
        val raw = """
            {
              "url": "https://video.twimg.com/ext_tw_video/12345/pu/vid/avc1/720x1280/clip.mp4?tag=12",
              "fallbackUrl": "https://video.twimg.com/ext_tw_video/12345/pu/pl/master.m3u8",
              "tweetId": "18999999999",
              "positionMs": 4250,
              "muted": false,
              "isGif": false,
              "poster": "https://pbs.twimg.com/ext_tw_video_thumb/12345/pu/img/thumb.jpg",
              "handle": "@jack"
            }
        """.trimIndent()

        val req = NativeVideoRequest.parseJson(raw)
        assertNotNull(req)
        req!!
        assertEquals("https://video.twimg.com/ext_tw_video/12345/pu/vid/avc1/720x1280/clip.mp4?tag=12", req.url)
        assertEquals("https://video.twimg.com/ext_tw_video/12345/pu/pl/master.m3u8", req.fallbackUrl)
        assertEquals("18999999999", req.tweetId)
        assertEquals(4250L, req.startPositionMs)
        assertFalse(req.initiallyMuted)
        assertFalse(req.isGif)
        assertEquals("jack", req.authorHandle)
        assertEquals(req.url, req.downloadableMp4Url)
    }

    @Test
    fun parseJsonRejectsUntrustedHostsAndNonHttpsSchemes() {
        assertNull(NativeVideoRequest.parseJson(""))
        assertNull(NativeVideoRequest.parseJson("{bad json"))
        assertNull(NativeVideoRequest.parseJson("""{"url":"http://video.twimg.com/clip.mp4"}"""))
        assertNull(NativeVideoRequest.parseJson("""{"url":"https://evil.example.com/clip.mp4"}"""))
        assertNull(NativeVideoRequest.parseJson("""{"url":"https://twimg.com.evil.com/clip.mp4"}"""))
        assertNull(NativeVideoRequest.parseJson("""{"url":"blob:https://x.com/1234"}"""))

        // Untrusted primary falls back to trusted fallback
        val promoted = NativeVideoRequest.parseJson(
            """{"url":"https://evil.example.com/a.mp4","fallbackUrl":"https://video.twimg.com/b.m3u8"}"""
        )
        assertNotNull(promoted)
        assertEquals("https://video.twimg.com/b.m3u8", promoted!!.url)
        assertNull(promoted.fallbackUrl)
        assertNull(promoted.downloadableMp4Url)
    }

    @Test
    fun parseJsonForcesMutedForGifsAndClampsNegativePosition() {
        val req = NativeVideoRequest.parseJson(
            """{"url":"https://video.twimg.com/tweet_video/abc.mp4","positionMs":-500,"muted":false,"isGif":true,"tweetId":"not-digits","handle":"bad handle!"}"""
        )
        assertNotNull(req)
        req!!
        assertTrue(req.isGif)
        assertTrue(req.initiallyMuted)
        assertEquals(0L, req.startPositionMs)
        assertEquals("", req.tweetId)
        assertEquals("", req.authorHandle)
    }

    @Test
    fun formatTimeMsFormatsSecondsMinutesAndHours() {
        assertEquals("0:00", formatTimeMs(-100L))
        assertEquals("0:09", formatTimeMs(9_000L))
        assertEquals("1:05", formatTimeMs(65_000L))
        assertEquals("1:02:03", formatTimeMs(3_723_000L))
    }
}
