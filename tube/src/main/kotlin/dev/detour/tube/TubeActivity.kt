package dev.detour.tube

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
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
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Detour Tube: YouTube's own mobile website, limited to your subscriptions, search, your library
 * and the videos you choose.
 *
 * - [TubeUrlPolicy] decides which pages may be shown; it's enforced for full page loads
 *   ([WebViewClient.shouldOverrideUrlLoading]) and for in-page navigation
 *   ([WebViewClient.doUpdateVisitedHistory]), so a blocked page never stays on screen.
 * - assets/tube.js hides Shorts, suggested videos and YouTube's own navigation, stops autoplay
 *   into another video, and tells the app the page color so its bars match.
 * - The bottom bar is native (Home · Search · Library), so YouTube changing its website can't take
 *   it away.
 */
class TubeActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var root: LinearLayout
    private lateinit var navBar: LinearLayout
    private val pageScript by lazy { assets.open("tube.js").bufferedReader().use { it.readText() } }
    private val prefs by lazy { getSharedPreferences("tube", MODE_PRIVATE) }

    /** Full-screen video (YouTube's full-screen button), shown over everything. */
    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null

    /** The Search tab was pressed while not on a YouTube page: open search once one loads. */
    private var pendingSearch = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = true // nothing plays by itself
            settings.setSupportMultipleWindows(false)
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            // Look like regular mobile Chrome (drop the WebView marker), as Detour Social does.
            settings.userAgentString = settings.userAgentString
                .replace("; wv", "")
                .replace(Regex("Version/\\d+(\\.\\d+)* "), "")
            webViewClient = Client()
            webChromeClient = Chrome()
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        // Only YouTube pages get the script and the bridge: never Google's sign-in pages.
        val origins = setOf("https://m.youtube.com", "https://www.youtube.com", "https://youtube.com")
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, pageScript, origins)
        }
        // The only message understood is "bg:#rrggbb" (the page's background color).
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "DetourTubeBridge", origins) { _, message, _, _, _ ->
                val data = message.data ?: return@addWebMessageListener
                if (data.startsWith("bg:")) {
                    PageColors.parse(data.removePrefix("bg:"))?.let { color ->
                        applyBackground(color)
                        if (color != prefs.getInt(K_BACKGROUND, PageColors.YOUTUBE_DARK)) prefs.edit { putInt(K_BACKGROUND, color) }
                    }
                }
            }
        }

        navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(navButton("Home") { web.loadUrl(TubeUrlPolicy.SUBSCRIPTIONS) })
            addView(navButton("Search") { openSearch() })
            addView(navButton("Library") { web.loadUrl(TubeUrlPolicy.LIBRARY) })
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(navBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        applyBackground(prefs.getInt(K_BACKGROUND, PageColors.YOUTUBE_DARK))
        // Edge-to-edge (Android 15+): keep content clear of the status bar, nav bar and keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)

        // Back: leave full screen, else go back a page, else close the app.
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when {
                        fullscreenView != null -> exitFullscreen()
                        web.canGoBack() -> web.goBack()
                        else -> finish()
                    }
                }
            },
        )

        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(TubeUrlPolicy.SUBSCRIPTIONS)
        openDebugUrl(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openDebugUrl(intent)
    }

    /** YouTube's search box, opened by pressing YouTube's own search button. */
    private fun openSearch() {
        web.evaluateJavascript("window.__detourTube ? window.__detourTube.openSearch() : false") { result ->
            if (result != "true") {
                pendingSearch = true
                web.loadUrl(TubeUrlPolicy.SUBSCRIPTIONS)
            }
        }
    }

    /**
     * Debug builds only: `adb shell am start -n dev.detour.tube/.TubeActivity --es debug_url <url>`
     * opens an address directly, to test the page rules on a real phone. Release builds ignore it.
     */
    private fun openDebugUrl(intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        val url = intent?.getStringExtra("debug_url") ?: return
        val uri = Uri.parse(url)
        if (uri.scheme == "https" && (TubeUrlPolicy.isYouTubeHost(uri.host) || uri.host == "youtu.be")) web.loadUrl(url)
    }

    private fun navButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setBackgroundColor(Color.TRANSPARENT)
        layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        setOnClickListener { onClick() }
    }

    /**
     * One background everywhere: the page's own color behind the status bar, bottom bar and nav
     * bar, with text and system icons in the matching contrast.
     */
    private fun applyBackground(color: Int) {
        val dark = PageColors.isDark(color)
        val text = if (dark) Color.WHITE else Color.BLACK
        root.setBackgroundColor(color)
        web.setBackgroundColor(color)
        for (i in 0 until navBar.childCount) (navBar.getChildAt(i) as? Button)?.setTextColor(text)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    /** The phone switched dark/light: recolor at once, then ask the page for its real color. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val night = (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (fullscreenView == null) applyBackground(if (night) PageColors.YOUTUBE_DARK else Color.WHITE)
        for (delay in longArrayOf(300, 1_000, 2_500)) {
            web.postDelayed({
                web.evaluateJavascript("window.__detourTube && window.__detourTube.refreshBackground()", null)
            }, delay)
        }
    }

    private fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (fullscreenView != null) {
            callback.onCustomViewHidden()
            return
        }
        fullscreenView = view
        fullscreenCallback = callback
        view.setBackgroundColor(Color.BLACK)
        (window.decorView as ViewGroup).addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun exitFullscreen() {
        val view = fullscreenView ?: return
        (window.decorView as ViewGroup).removeView(view)
        fullscreenView = null
        WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush() // stay signed in
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    /** Carries out a policy decision. Returns true if the page must not be shown as is. */
    private fun enforce(view: WebView, url: String): Boolean = when (val d = TubeUrlPolicy.decide(url).also { logDecision(url, it) }) {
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

    /** Debug builds only: which kind of page was allowed/blocked (path only, no IDs or queries). */
    private fun logDecision(url: String, d: UrlDecision) {
        if (!BuildConfig.DEBUG) return
        val u = Uri.parse(url)
        val section = u.pathSegments.take(2).joinToString("/")
        Log.d(TAG, "${d.javaClass.simpleName} ${u.host}/$section")
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            return enforce(view, request.url.toString())
        }

        /** Also fires for YouTube's in-page navigation (history.pushState). */
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            val d = TubeUrlPolicy.decide(url)
            if (d !is UrlDecision.Allow && d !is UrlDecision.External) enforce(view, url)
        }

        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            if (!TubeUrlPolicy.shouldInject(url)) return
            // Fallback when document-start scripts aren't supported; the script is idempotent.
            view.evaluateJavascript(pageScript, null)
            if (pendingSearch) {
                pendingSearch = false
                view.postDelayed({ view.evaluateJavascript("window.__detourTube && window.__detourTube.openSearch()", null) }, 600)
            }
        }
    }

    private inner class Chrome : WebChromeClient() {
        /** Debug builds only: forward the page script's own counters ("[detour] …") to the log. */
        override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage): Boolean {
            val msg = consoleMessage.message()
            if (BuildConfig.DEBUG && msg.startsWith("[detour]")) Log.d(TAG, msg)
            return true
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) = enterFullscreen(view, callback)

        override fun onHideCustomView() = exitFullscreen()
    }

    companion object {
        private const val TAG = "DetourTube"
        private const val K_BACKGROUND = "background"
    }
}
