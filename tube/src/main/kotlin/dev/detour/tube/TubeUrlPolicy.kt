package dev.detour.tube

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** What to do with a page the WebView is about to show. */
sealed class UrlDecision {
    /** Show it. */
    object Allow : UrlDecision()

    /** Show this other page instead (e.g. a Short as a normal video). */
    data class Rewrite(val url: String) : UrlDecision()

    /** Not allowed here (Explore, Trending, …): go to [url] instead and say why. */
    data class Block(val url: String, val reason: String) : UrlDecision()

    /** Not YouTube or Google sign-in: open in the normal browser (Chrome, where Detour Filter applies). */
    data class External(val url: String) : UrlDecision()
}

/**
 * Which parts of youtube.com Detour Tube shows. Decided by the page address, which is far more
 * stable than YouTube's page layout.
 *
 * Allowed: your Subscriptions feed (Home), search results, videos, playlists, channels (except
 * their Shorts tab), your library (You, history, playlists), community posts, settings, and
 * Google's sign-in pages. Rewritten: the recommended home feed → Subscriptions, a Short → the same
 * video as a normal video. Blocked: Explore, Trending, Shorts feeds, and anything unrecognized.
 */
object TubeUrlPolicy {
    const val BASE = "https://m.youtube.com"
    const val SUBSCRIPTIONS = "$BASE/feed/subscriptions"
    const val LIBRARY = "$BASE/feed/you"

    /** Your own pages under /feed/. Everything else there (explore, trending, …) is discovery. */
    private val FEEDS = setOf("subscriptions", "you", "library", "history", "playlists", "channels")

    /** A channel's tabs: its own uploads and info. Its Shorts tab is rewritten to Videos. */
    private val CHANNEL_TABS = setOf("featured", "videos", "streams", "playlists", "community", "posts", "about", "search", "releases", "podcasts")

    /** Google pages the sign-in flow passes through (including identity checks). */
    private val SIGN_IN_HOSTS = setOf(
        "accounts.google.com", "accounts.youtube.com", "consent.youtube.com", "consent.google.com",
        "myaccount.google.com", "gds.google.com",
    )

    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{6,20}$")

    fun isYouTubeHost(host: String?): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        return h == "youtube.com" || h == "m.youtube.com" || h == "www.youtube.com"
    }

    fun isSignInHost(host: String?): Boolean = host?.lowercase()?.trimEnd('.') in SIGN_IN_HOSTS

    fun decide(url: String): UrlDecision {
        val uri = runCatching { URI(url) }.getOrNull() ?: return block()
        val scheme = uri.scheme?.lowercase()
        if (scheme == "about" || scheme == "blob" || scheme == "data" || scheme == "javascript") return UrlDecision.Allow
        if (scheme != "https" && scheme != "http") return UrlDecision.External(url)

        val host = uri.host?.lowercase()?.trimEnd('.')
        if (isSignInHost(host)) return UrlDecision.Allow
        if (host == "youtu.be") {
            val id = (uri.path ?: "").trim('/')
            return if (VIDEO_ID.matches(id)) UrlDecision.Rewrite(watch(id)) else block()
        }
        if (!isYouTubeHost(host)) return UrlDecision.External(url)

        val q = query(uri)
        // Match case-insensitively, but keep the original case for IDs (they're case-sensitive).
        val original = (uri.path ?: "").split('/').filter { it.isNotEmpty() }
        val segments = original.map { it.lowercase() }
        val first = segments.firstOrNull()

        return when {
            first == null -> UrlDecision.Rewrite(SUBSCRIPTIONS) // the recommended home feed
            // YouTube's outbound-link redirector: open the real destination in the browser.
            first == "redirect" -> q["q"]?.let { UrlDecision.External(it) } ?: block()
            first == "feed" -> if (segments.getOrNull(1) in FEEDS) UrlDecision.Allow else block()
            first == "watch" -> if (q["v"]?.let { VIDEO_ID.matches(it) } == true) UrlDecision.Allow else block()
            first == "shorts" -> original.getOrNull(1)?.takeIf { VIDEO_ID.matches(it) }?.let { UrlDecision.Rewrite(watch(it)) } ?: block()
            first == "results" -> UrlDecision.Allow
            first == "playlist" -> if (q["list"] != null) UrlDecision.Allow else block()
            first == "post" -> UrlDecision.Allow // a channel's community post
            first == "select_site" || first.startsWith("account") || first == "signin" || first == "logout" -> UrlDecision.Allow
            first.startsWith("@") -> channel(original, tabIndex = 1)
            first == "channel" || first == "c" || first == "user" ->
                if (original.size >= 2) channel(original, tabIndex = 2) else block()
            else -> block()
        }
    }

    /** A channel page: its home or one of its own tabs. The Shorts tab shows Videos instead. */
    private fun channel(original: List<String>, tabIndex: Int): UrlDecision {
        val tab = original.getOrNull(tabIndex)?.lowercase() ?: return UrlDecision.Allow
        return when (tab) {
            in CHANNEL_TABS -> UrlDecision.Allow
            "shorts" -> UrlDecision.Rewrite("$BASE/" + original.take(tabIndex).joinToString("/") + "/videos")
            else -> block()
        }
    }

    /**
     * Whether to run the page script. Never on Google's sign-in pages, so nothing of ours runs
     * where you type your password.
     */
    fun shouldInject(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return isYouTubeHost(uri.host)
    }

    private fun watch(id: String) = "$BASE/watch?v=" + URLEncoder.encode(id, "UTF-8")

    private fun block() = UrlDecision.Block(SUBSCRIPTIONS, "That part of YouTube isn't available in Detour Tube.")

    private fun query(uri: URI): Map<String, String> =
        (uri.rawQuery ?: "").split('&').filter { '=' in it }.associate {
            val (k, v) = it.split('=', limit = 2)
            runCatching { URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8") }.getOrDefault(k to v)
        }
}
