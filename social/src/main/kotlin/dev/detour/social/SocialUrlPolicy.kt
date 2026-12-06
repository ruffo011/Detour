package dev.detour.social

import java.net.URI
import java.net.URLDecoder

/** What to do with a page the WebView is about to show. */
sealed class UrlDecision {
    /** Show it. */
    object Allow : UrlDecision()

    /** Show this other page instead (e.g. a reel as a plain single post). */
    data class Rewrite(val url: String) : UrlDecision()

    /** Not allowed here (Reels, Explore, …): go to [url] instead and say why. */
    data class Block(val url: String, val reason: String) : UrlDecision()

    /** Not Instagram: open in the normal browser (Chrome, where Detour Filter applies). */
    data class External(val url: String) : UrlDecision()
}

/**
 * Which parts of instagram.com Detour Social shows. Decided by the page address, which is far
 * more stable than Instagram's page layout.
 *
 * Allowed: messages, the chronological Following feed (with a stories strip on top, added by the
 * page script), stories, single posts with their comments and likes, people's profiles, posting
 * (new post / new story), search, login/account pages. Blocked: Reels, Explore,
 * hashtag/keyword/place discovery, the algorithmic home feed (rewritten to Following), and
 * anything unrecognized.
 */
object SocialUrlPolicy {
    const val BASE = "https://www.instagram.com"
    const val MESSAGES = "$BASE/direct/inbox/"
    const val FOLLOWING = "$BASE/?variant=following"
    const val SEARCH = "$BASE/explore/search/"

    private val USERNAME = Regex("^[a-z0-9._]{1,30}$")

    /** First path segments that are Instagram sections, not usernames. */
    private val RESERVED = setOf(
        "direct", "stories", "p", "reel", "reels", "tv", "explore", "accounts", "challenge",
        "about", "legal", "developer", "web", "api", "graphql", "ajax", "oauth", "emails", "session",
        "create", "notifications", "your_activity", "threads", "lite", "download",
        // note: "create" and "notifications" are reserved (not usernames) but allowed below as their own sections
    )

    /** Second segments allowed on a profile (a person's own posts and lists, never a discovery feed). */
    private val PROFILE_TABS = setOf("tagged", "reels", "saved", "followers", "following")

    /** A plausible Instagram username (and not one of Instagram's own sections). */
    fun isUsername(name: String): Boolean = USERNAME.matches(name) && name !in RESERVED

    fun isInstagramHost(host: String?): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        return h == "instagram.com" || h.endsWith(".instagram.com")
    }

    fun decide(url: String): UrlDecision {
        val uri = runCatching { URI(url) }.getOrNull() ?: return UrlDecision.Block(MESSAGES, "That address couldn't be opened here.")
        val scheme = uri.scheme?.lowercase()
        if (scheme == "about" || scheme == "blob" || scheme == "data" || scheme == "javascript") return UrlDecision.Allow
        if (scheme != "https" && scheme != "http") return UrlDecision.External(url)

        val host = uri.host?.lowercase()
        if (!isInstagramHost(host)) return UrlDecision.External(url)

        // Instagram's outbound-link redirector: open the real destination in the browser.
        if (host == "l.instagram.com") {
            val target = query(uri)["u"]
            return UrlDecision.External(target ?: url)
        }

        // Match case-insensitively, but keep the original case for post IDs (they're case-sensitive).
        val original = (uri.path ?: "").split('/').filter { it.isNotEmpty() }
        val segments = original.map { it.lowercase() }
        val first = segments.firstOrNull()

        return when {
            // Home in the main view is always the chronological Following feed (friends only). The
            // algorithmic home page is mostly suggestions and ads; it's only ever loaded inside the
            // small stories strip on top of Following (a frame, which these page rules don't see).
            first == null ->
                if (query(uri)["variant"] == "following") UrlDecision.Allow else UrlDecision.Rewrite(FOLLOWING)

            first == "direct" -> UrlDecision.Allow
            first == "create" -> UrlDecision.Allow // posting: new post, new story
            first == "notifications" -> UrlDecision.Allow // the heart: likes and comments on your posts
            first == "stories" -> UrlDecision.Allow
            first == "p" && segments.size >= 2 -> UrlDecision.Allow

            // A reel someone sends you opens as a single post, not in the swipeable Reels player.
            (first == "reel" || first == "tv") && segments.size >= 2 -> UrlDecision.Rewrite("$BASE/p/${original[1]}/")
            first == "reel" || first == "reels" -> UrlDecision.Block(MESSAGES, "Reels aren't available in Detour Social.")

            // Search for people is fine; the Explore grid and hashtag/place feeds are discovery feeds.
            // Instagram forwards hashtag pages to keyword results (/explore/search/keyword/…), which
            // are a grid of strangers' posts: blocked too.
            first == "explore" && segments.getOrNull(1) == "search" && segments.getOrNull(2) == "keyword" ->
                UrlDecision.Block(SEARCH, "Keyword and hashtag results aren't available. Search finds people.")
            first == "explore" && segments.getOrNull(1) == "search" -> UrlDecision.Allow
            first == "explore" -> UrlDecision.Block(MESSAGES, "Explore isn't available in Detour Social.")

            first == "accounts" || first == "challenge" -> UrlDecision.Allow

            // Newer post links carry the author's name: /<username>/p/<id>/ (also .../comments/, .../liked_by/).
            first !in RESERVED && USERNAME.matches(first) && segments.getOrNull(1) == "p" && segments.size >= 3 ->
                UrlDecision.Allow
            first !in RESERVED && USERNAME.matches(first) && segments.getOrNull(1) == "reel" && segments.size >= 3 ->
                UrlDecision.Rewrite("$BASE/p/${original[2]}/")

            first !in RESERVED && USERNAME.matches(first) && (segments.size == 1 || segments[1] in PROFILE_TABS) ->
                UrlDecision.Allow

            else -> UrlDecision.Block(MESSAGES, "That part of Instagram isn't available in Detour Social.")
        }
    }

    /**
     * Whether to inject the hiding CSS/JS on this page. Never on login or security-check pages, so
     * nothing of ours runs where you type your password.
     */
    fun shouldInject(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (!isInstagramHost(uri.host)) return false
        val path = (uri.path ?: "").lowercase()
        return !(path.startsWith("/accounts/") || path.startsWith("/challenge/"))
    }

    private fun query(uri: URI): Map<String, String> =
        (uri.rawQuery ?: "").split('&').filter { '=' in it }.associate {
            val (k, v) = it.split('=', limit = 2)
            URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
        }
}
