package dev.detour.social

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Instagram's website, limited to messages, friends' posts, stories, profiles, posting and search.
 *
 * - [SocialUrlPolicy] decides which pages may be shown; it's enforced for full page loads
 *   ([WebViewClient.shouldOverrideUrlLoading]) and for in-page navigation
 *   ([WebViewClient.doUpdateVisitedHistory]), so a blocked page never stays on screen.
 * - assets/social.js hides Reels/Explore links, suggestions, ads and (on Home) posts from accounts
 *   you don't follow, and tells the app your username for the Profile tab.
 * - The bottom bar is native (Home · Messages · Search · Profile), so Instagram changing its
 *   website can't take it away.
 */
class SocialActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var stories: StoriesRow
    private lateinit var root: LinearLayout
    private lateinit var navBar: LinearLayout
    private val pageScript by lazy { assets.open("social.js").bufferedReader().use { it.readText() } }
    private val prefs by lazy { getSharedPreferences("social", MODE_PRIVATE) }
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    /** File picker for photos in messages, new posts and stories. */
    private val pickFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uris = if (result.resultCode == Activity.RESULT_OK) pickedUris(result.data) else null
        if (BuildConfig.DEBUG) Log.d(TAG, "file picker returned ${uris?.size ?: "nothing"}")
        fileCallback?.onReceiveValue(uris)
        fileCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = true // nothing plays by itself
            settings.setSupportMultipleWindows(false)
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            // Look like regular mobile Chrome (drop the WebView marker) so Instagram serves its
            // normal mobile site with messages.
            settings.userAgentString = settings.userAgentString
                .replace("; wv", "")
                .replace(Regex("Version/\\d+(\\.\\d+)* "), "")
            webViewClient = Client()
            webChromeClient = Chrome()
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        val origins = setOf("https://www.instagram.com", "https://instagram.com", "https://m.instagram.com")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, pageScript, origins)
        }
        // The page script reports which account is logged in, for the Profile tab. Only Instagram
        // pages can send to it, and the only messages understood are "username:<name>" and
        // "bg:#rrggbb" (the page's background color, so the app's own bars match it).
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "DetourSocialBridge", origins) { _, message, _, _, _ ->
                val data = message.data ?: return@addWebMessageListener
                if (data.startsWith("bg:")) {
                    PageColors.parse(data.removePrefix("bg:"))?.let { color ->
                        applyBackground(color)
                        if (color != prefs.getInt(K_BACKGROUND, PageColors.INSTAGRAM_DARK)) prefs.edit { putInt(K_BACKGROUND, color) }
                    }
                } else if (data.startsWith("username:")) {
                    val name = data.removePrefix("username:").lowercase()
                    if (SocialUrlPolicy.isUsername(name) && name != prefs.getString(K_USERNAME, null)) {
                        prefs.edit { putString(K_USERNAME, name) }
                    }
                }
            }
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(navButton("Home") {
                stories.refresh(force = true)
                web.loadUrl(SocialUrlPolicy.FOLLOWING)
            })
            addView(navButton("Messages") { web.loadUrl(SocialUrlPolicy.MESSAGES) })
            addView(navButton("Search") { web.loadUrl(SocialUrlPolicy.SEARCH) })
            addView(navButton("Profile") { openProfile() })
        }
        stories = StoriesRow(this, web.settings.userAgentString) { item ->
            web.loadUrl(item.openUrl)
        }
        // The stories reader sits behind the main view at full size (invisible), so Instagram lays
        // its home page out normally; the main view covers it.
        val content = FrameLayout(this).apply {
            addView(stories.reader, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(web, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        navBar = bar
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(stories.view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        // Until a page reports its color: the last one seen, else Instagram's dark background.
        applyBackground(prefs.getInt(K_BACKGROUND, PageColors.INSTAGRAM_DARK))
        // Edge-to-edge (Android 15+): keep content clear of the status bar, nav bar and keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)

        // Back (button or gesture) goes back a page inside Instagram; at the first page it closes the app.
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (web.canGoBack()) web.goBack() else finish()
                }
            },
        )

        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(SocialUrlPolicy.FOLLOWING) // opens on Home
        openDebugUrl(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openDebugUrl(intent)
    }

    /**
     * One background everywhere: the page's own color behind the status bar, stories row, bottom
     * bar and nav bar, with text and system icons in the matching contrast.
     */
    private fun applyBackground(color: Int) {
        val dark = PageColors.isDark(color)
        val text = if (dark) Color.WHITE else Color.BLACK
        root.setBackgroundColor(color)
        web.setBackgroundColor(color) // also what shows before a page has drawn
        for (i in 0 until navBar.childCount) (navBar.getChildAt(i) as? Button)?.setTextColor(text)
        stories.setTextColor(text)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    /**
     * The phone switched dark/light (the activity handles uiMode itself, so the page isn't
     * reloaded). Recolor at once with the likely color, then ask the page for its real one: it
     * takes Instagram a moment to restyle.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val night = (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        applyBackground(if (night) PageColors.INSTAGRAM_DARK else Color.WHITE)
        for (delay in longArrayOf(300, 1_000, 2_500)) {
            web.postDelayed({
                web.evaluateJavascript("window.__detourSocial && window.__detourSocial.refreshBackground()", null)
            }, delay)
        }
    }

    /** Your own profile, from the username the page script reported; otherwise via Instagram's own link. */
    private fun openProfile() {
        val name = prefs.getString(K_USERNAME, null)
        if (name != null) {
            web.loadUrl("${SocialUrlPolicy.BASE}/$name/")
        } else {
            web.evaluateJavascript("window.__detourSocial && window.__detourSocial.openOwnProfile()", null)
        }
    }

    /**
     * Debug builds only: `adb shell am start -n dev.detour.social/.SocialActivity --es debug_url <url>`
     * opens an address directly, to test the page rules on a real phone. It goes through the same
     * enforcement as Instagram's own in-page navigation. Release builds ignore it.
     */
    private fun openDebugUrl(intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        val url = intent?.getStringExtra("debug_url") ?: return
        // Only Instagram addresses: the activity is reachable by other apps, which must never be able
        // to make Detour Social show some other website.
        if (SocialUrlPolicy.isInstagramHost(Uri.parse(url).host) && Uri.parse(url).scheme == "https") web.loadUrl(url)
    }

    private fun navButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setBackgroundColor(Color.TRANSPARENT)
        layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        setOnClickListener { onClick() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush() // stay logged in
    }

    override fun onDestroy() {
        stories.destroy()
        web.destroy()
        super.onDestroy()
    }

    /** Carries out a policy decision. Returns true if the page must not be shown as is. */
    private fun enforce(view: WebView, url: String): Boolean = when (val d = SocialUrlPolicy.decide(url).also { logDecision(url, it) }) {
        UrlDecision.Allow -> false
        is UrlDecision.Rewrite -> {
            view.loadUrl(d.url)
            true
        }
        is UrlDecision.Block -> {
            Toast.makeText(this, d.reason, Toast.LENGTH_SHORT).show()
            view.loadUrl(d.url)
            true
        }
        is UrlDecision.External -> {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(d.url)))
            } catch (_: ActivityNotFoundException) {
            }
            true
        }
    }

    /** Debug builds only: which kind of page was allowed/blocked (first path segment, no IDs or names). */
    private fun logDecision(url: String, d: UrlDecision) {
        if (!BuildConfig.DEBUG) return
        val section = runCatching { Uri.parse(url).pathSegments.firstOrNull() ?: "/" }.getOrDefault("?")
        Log.d(TAG, "${d.javaClass.simpleName} /$section -> ${(d as? UrlDecision.Rewrite)?.url?.let { Uri.parse(it).path?.split('/')?.getOrNull(1) } ?: ""}")
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            return enforce(view, request.url.toString())
        }

        /** Also fires for Instagram's in-page navigation (history.pushState). */
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            stories.setOnHome(url.contains("variant=following"))
            val d = SocialUrlPolicy.decide(url)
            if (d !is UrlDecision.Allow && d !is UrlDecision.External) enforce(view, url)
        }

        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            // Fallback when document-start scripts aren't supported; the script is idempotent.
            if (SocialUrlPolicy.shouldInject(url)) view.evaluateJavascript(pageScript, null)
        }
    }

    private inner class Chrome : WebChromeClient() {
        /** Debug builds only: forward the page script's own counters ("[detour] …") to the log. */
        override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage): Boolean {
            val msg = consoleMessage.message()
            if (BuildConfig.DEBUG && msg.startsWith("[detour]")) Log.d(TAG, msg)
            return true
        }

        /**
         * Photo/video picker for messages, new posts and stories.
         *
         * Not `params.createIntent()`: Instagram lists file *extensions* (".jpg,.png,…") as accepted
         * types, which makes that intent unusable (nothing can open it), so the picker never appeared.
         */
        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = callback
            val mimeTypes = FilePicker.mimeTypes(params.acceptTypes.toList()) { ext ->
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            }
            val multiple = params.mode == FileChooserParams.MODE_OPEN_MULTIPLE
            if (BuildConfig.DEBUG) Log.d(TAG, "file picker: accept=${params.acceptTypes.joinToString()} -> $mimeTypes multiple=$multiple")
            val intent = Intent(Intent.ACTION_GET_CONTENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(if (mimeTypes.size == 1) mimeTypes.single() else "*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
            if (mimeTypes.size > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
            return try {
                pickFile.launch(intent)
                true
            } catch (_: ActivityNotFoundException) {
                fileCallback = null
                false
            }
        }
    }

    private fun pickedUris(data: Intent?): Array<Uri>? {
        if (data == null) return null
        val clip = data.clipData
        if (clip != null && clip.itemCount > 0) return Array(clip.itemCount) { clip.getItemAt(it).uri }
        return data.data?.let { arrayOf(it) }
    }

    companion object {
        private const val TAG = "DetourSocial"
        private const val K_USERNAME = "username"

        private const val K_BACKGROUND = "background"
    }
}

/** The page background the app's own bars copy. Pure; unit-tested. */
object PageColors {
    /** Instagram's page background in dark mode: the default until a page reports its own. */
    const val INSTAGRAM_DARK: Int = 0xFF0C1014.toInt()

    /** "#rrggbb" from the page script, opaque; anything else is ignored. */
    fun parse(hex: String): Int? {
        if (!Regex("#[0-9a-fA-F]{6}").matches(hex)) return null
        return (0xFF shl 24) or hex.substring(1).toInt(16)
    }

    /** Dark enough for white text (perceived brightness below the midpoint). */
    fun isDark(color: Int): Boolean {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000 < 128
    }
}

/** Turns an HTML `accept` list into file types a picker understands. Pure; unit-tested. */
object FilePicker {
    // ".jpg,.png" becomes image/jpeg, image/png; real types and wildcards (like image/any) stay;
    // unknown extensions are dropped; nothing usable gives an empty list (pick any file).
    fun mimeTypes(accept: List<String>, mimeForExtension: (String) -> String?): List<String> =
        accept.flatMap { it.split(',') }
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .mapNotNull { if (it.startsWith(".")) mimeForExtension(it.drop(1)) else it.takeIf { t -> '/' in t } }
            .distinct()
}
