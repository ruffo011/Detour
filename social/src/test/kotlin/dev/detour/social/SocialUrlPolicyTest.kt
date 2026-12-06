package dev.detour.social

import dev.detour.social.SocialUrlPolicy.MESSAGES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialUrlPolicyTest {
    private val ig = "https://www.instagram.com"
    private fun decide(path: String) = SocialUrlPolicy.decide(ig + path)
    private fun assertAllowed(path: String) = assertEquals(path, UrlDecision.Allow, decide(path))
    private fun assertBlocked(path: String) = assertTrue(path, decide(path) is UrlDecision.Block)

    @Test
    fun messagesAreAllowed() {
        assertAllowed("/direct/inbox/")
        assertAllowed("/direct/t/1234567890/")
        assertAllowed("/direct/new/")
    }

    @Test
    fun homeIsAlwaysTheFollowingFeed() {
        // Found on the phone: filtering the algorithmic home feed left mostly blank gaps (it's
        // mostly suggestions and ads). The stories bar comes from a strip on top of Following.
        assertAllowed("/?variant=following")
        assertEquals(UrlDecision.Rewrite(SocialUrlPolicy.FOLLOWING), decide("/"))
        assertEquals(UrlDecision.Rewrite(SocialUrlPolicy.FOLLOWING), decide(""))
        assertEquals(UrlDecision.Rewrite(SocialUrlPolicy.FOLLOWING), decide("/?variant=home"))
    }

    @Test
    fun commentsAndLikesAreAllowed() {
        assertAllowed("/p/Cx1AbCdEf/comments/")
        assertAllowed("/p/Cx1AbCdEf/liked_by/")
        // Newer links carry the author's name.
        assertAllowed("/some.friend/p/Cx1AbCdEf/")
        assertAllowed("/some.friend/p/Cx1AbCdEf/comments/")
        assertAllowed("/some.friend/p/Cx1AbCdEf/liked_by/")
        assertEquals(UrlDecision.Rewrite("$ig/p/Cx1AbCdEf/"), decide("/some.friend/reel/Cx1AbCdEf/"))
    }

    @Test
    fun postingIsAllowed() {
        assertAllowed("/create/select/")
        assertAllowed("/create/story/")
        assertAllowed("/create/details/")
    }

    @Test
    fun notificationsAreAllowed() {
        // The heart: who liked and commented on your posts.
        assertAllowed("/notifications/")
    }

    @Test
    fun storiesPostsProfilesAndSearchAreAllowed() {
        assertAllowed("/stories/some.friend/3141592653/")
        assertAllowed("/p/Cx1AbCdEf/")
        assertAllowed("/some.friend/")
        assertAllowed("/some_friend/tagged/")
        assertAllowed("/some_friend/reels/") // a friend's own reels tab: their content, not a feed
        assertAllowed("/explore/search/")
        assertAllowed("/explore/search/?q=alex")
    }

    @Test
    fun keywordAndHashtagResultsAreBlocked() {
        // Found on the phone: Instagram forwards /explore/tags/x/ to keyword results, a grid of strangers' posts.
        assertBlocked("/explore/search/keyword/?q=%23cats")
        assertBlocked("/explore/search/keyword/?q=cats")
        assertEquals(SocialUrlPolicy.SEARCH, (decide("/explore/search/keyword/?q=cats") as UrlDecision.Block).url)
    }

    @Test
    fun reelsAndExploreAreBlocked() {
        assertBlocked("/reels/")
        assertBlocked("/reels/Cx1AbCdEf/")
        assertBlocked("/reel/")
        assertBlocked("/explore/")
        assertBlocked("/explore/tags/cats/")
        assertBlocked("/explore/locations/123/somewhere/")
        assertEquals(MESSAGES, (decide("/reels/") as UrlDecision.Block).url)
    }

    @Test
    fun aSharedReelOpensAsASinglePost() {
        assertEquals(UrlDecision.Rewrite("$ig/p/Cx1AbCdEf/"), decide("/reel/Cx1AbCdEf/"))
        assertEquals(UrlDecision.Rewrite("$ig/p/Cx1AbCdEf/"), decide("/reel/Cx1AbCdEf/?igsh=abc"))
        assertEquals(UrlDecision.Rewrite("$ig/p/Abc123/"), decide("/tv/Abc123/"))
    }

    @Test
    fun loginAndAccountPagesAreAllowed() {
        assertAllowed("/accounts/login/")
        assertAllowed("/accounts/onetap/?next=%2F")
        assertAllowed("/challenge/action/")
    }

    @Test
    fun unknownSectionsAreBlocked() {
        assertBlocked("/your_activity/")
        assertBlocked("/some.friend/feed/unknown/")
        assertBlocked("/some.friend/p/") // no post ID
        assertBlocked("/a-b-c/") // not a valid username
    }

    @Test
    fun otherSitesOpenInTheBrowser() {
        assertEquals(UrlDecision.External("https://example.com/x"), SocialUrlPolicy.decide("https://example.com/x"))
        // Look-alike hosts are not Instagram.
        assertTrue(SocialUrlPolicy.decide("https://instagram.com.evil.net/direct/") is UrlDecision.External)
        assertTrue(SocialUrlPolicy.decide("https://notinstagram.com/direct/") is UrlDecision.External)
        // Instagram's link redirector opens the real destination.
        assertEquals(
            UrlDecision.External("https://example.com/a?b=1"),
            SocialUrlPolicy.decide("https://l.instagram.com/?u=https%3A%2F%2Fexample.com%2Fa%3Fb%3D1&e=xyz"),
        )
        assertTrue(SocialUrlPolicy.decide("mailto:someone@example.com") is UrlDecision.External)
    }

    @Test
    fun otherInstagramHostsFollowTheSameRules() {
        assertEquals(UrlDecision.Allow, SocialUrlPolicy.decide("https://instagram.com/direct/inbox/"))
        assertTrue(SocialUrlPolicy.decide("https://m.instagram.com/reels/") is UrlDecision.Block)
        assertEquals(UrlDecision.Allow, SocialUrlPolicy.decide("https://WWW.Instagram.COM/Direct/inbox/"))
    }

    @Test
    fun internalSchemesAreLeftAlone() {
        assertEquals(UrlDecision.Allow, SocialUrlPolicy.decide("about:blank"))
        assertEquals(UrlDecision.Allow, SocialUrlPolicy.decide("blob:https://www.instagram.com/abc"))
    }

    @Test
    fun nothingIsInjectedOnLoginPages() {
        assertFalse(SocialUrlPolicy.shouldInject("$ig/accounts/login/"))
        assertFalse(SocialUrlPolicy.shouldInject("$ig/challenge/action/"))
        assertFalse(SocialUrlPolicy.shouldInject("https://example.com/"))
        assertTrue(SocialUrlPolicy.shouldInject("$ig/direct/inbox/"))
        assertTrue(SocialUrlPolicy.shouldInject("$ig/?variant=following"))
        assertTrue(SocialUrlPolicy.shouldInject("$ig/"))
    }
}
