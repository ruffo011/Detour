package dev.detour.tube

import dev.detour.tube.TubeUrlPolicy.SUBSCRIPTIONS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TubeUrlPolicyTest {
    private val yt = "https://m.youtube.com"
    private fun decide(path: String) = TubeUrlPolicy.decide(yt + path)
    private fun assertAllowed(path: String) = assertEquals(path, UrlDecision.Allow, decide(path))
    private fun assertBlocked(path: String) = assertTrue(path, decide(path) is UrlDecision.Block)

    @Test
    fun homeIsYourSubscriptions() {
        assertEquals(UrlDecision.Rewrite(SUBSCRIPTIONS), decide("/"))
        assertEquals(UrlDecision.Rewrite(SUBSCRIPTIONS), decide(""))
        assertEquals(UrlDecision.Rewrite(SUBSCRIPTIONS), TubeUrlPolicy.decide("https://www.youtube.com/"))
        assertAllowed("/feed/subscriptions")
    }

    @Test
    fun yourLibraryIsAllowed() {
        assertAllowed("/feed/you")
        assertAllowed("/feed/library")
        assertAllowed("/feed/history")
        assertAllowed("/feed/playlists")
        assertAllowed("/feed/channels")
        assertAllowed("/playlist?list=WL")
        assertAllowed("/playlist?list=PL1234567890abcdef")
    }

    @Test
    fun videosSearchAndChannelsAreAllowed() {
        assertAllowed("/watch?v=XyH9fwr5gSk")
        assertAllowed("/watch?v=XyH9fwr5gSk&list=WL&index=2")
        assertAllowed("/results?search_query=piano+lessons")
        assertAllowed("/@NBATV")
        assertAllowed("/@NBATV/videos")
        assertAllowed("/@NBATV/playlists")
        assertAllowed("/channel/UCq0u6PunN5krAaXUkP7gFsw")
        assertAllowed("/channel/UCq0u6PunN5krAaXUkP7gFsw/videos")
        assertAllowed("/c/SomeChannel/about")
        assertAllowed("/post/UgkxAbCdEf")
    }

    @Test
    fun shortsBecomeNormalVideos() {
        assertEquals(UrlDecision.Rewrite("$yt/watch?v=I7P0qxmzjHk"), decide("/shorts/I7P0qxmzjHk"))
        assertEquals(UrlDecision.Rewrite("$yt/watch?v=I7P0qxmzjHk"), TubeUrlPolicy.decide("https://youtu.be/I7P0qxmzjHk"))
        assertEquals(UrlDecision.Rewrite("$yt/@NBATV/videos"), decide("/@NBATV/shorts"))
        assertEquals(UrlDecision.Rewrite("$yt/channel/UCq0u6PunN5krAaXUkP7gFsw/videos"), decide("/channel/UCq0u6PunN5krAaXUkP7gFsw/shorts"))
        assertBlocked("/shorts/") // the Shorts feed itself
    }

    @Test
    fun discoveryIsBlocked() {
        assertBlocked("/feed/explore")
        assertBlocked("/feed/trending")
        assertBlocked("/feed/storefront")
        assertBlocked("/gaming")
        assertBlocked("/hashtag/music")
        assertBlocked("/premium")
        assertBlocked("/watch") // no video
        assertBlocked("/watch?v=../../x")
        assertBlocked("/playlist") // no list
    }

    @Test
    fun signInStaysInsideOtherSitesOpenInTheBrowser() {
        assertEquals(UrlDecision.Allow, TubeUrlPolicy.decide("https://accounts.google.com/v3/signin/identifier"))
        assertEquals(UrlDecision.Allow, TubeUrlPolicy.decide("https://myaccount.google.com/verification/selfie/precollection"))
        assertEquals(UrlDecision.External("https://example.com/"), TubeUrlPolicy.decide("https://example.com/"))
        assertEquals(
            UrlDecision.External("https://example.com/shop"),
            decide("/redirect?event=video_description&q=https%3A%2F%2Fexample.com%2Fshop"),
        )
    }

    @Test
    fun pageScriptNeverRunsOnSignIn() {
        assertTrue(TubeUrlPolicy.shouldInject("$yt/feed/subscriptions"))
        assertFalse(TubeUrlPolicy.shouldInject("https://accounts.google.com/v3/signin/identifier"))
    }
}
