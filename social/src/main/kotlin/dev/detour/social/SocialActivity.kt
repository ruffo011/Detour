package dev.detour.social

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Instagram's website, limited to messages, friends' posts, stories, profiles and search.
 *
 * - [SocialUrlPolicy] decides which pages may be shown; it's enforced for full page loads
 *   ([WebViewClient.shouldOverrideUrlLoading]) and for in-page navigation
 *   ([WebViewClient.doUpdateVisitedHistory]), so a blocked page never stays on screen.
 * - assets/social.js hides Reels/Explore links and "Suggested" sections on allowed pages.
 * - The bottom bar is native (Messages · Following · Search), so Instagram changing its website
 *   can't take it away.
 */
class SocialActivity : ComponentActivity() {
    private lateinit var web: WebView
    private val pageScript by lazy { assets.open("social.js").bufferedReader().use { it.readText() } }
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    /** Photo picker for attaching images in messages. */
    private val pickFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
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

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                web, pageScript, setOf("https://www.instagram.com", "https://instagram.com", "https://m.instagram.com"),
            )
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(navButton("Messages", SocialUrlPolicy.MESSAGES))
            addView(navButton("Following", SocialUrlPolicy.FOLLOWING))
            addView(navButton("Search", SocialUrlPolicy.SEARCH))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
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

        if (savedInstanceState != null) web.restoreState(savedInstanceState) else web.loadUrl(SocialUrlPolicy.MESSAGES)
        openDebugUrl(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openDebugUrl(intent)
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

    private fun navButton(label: String, url: String) = Button(this).apply {
        text = label
        isAllCaps = false
        setBackgroundColor(Color.TRANSPARENT)
        layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        setOnClickListener { web.loadUrl(url) }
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
        Log.d("DetourSocial", "${d.javaClass.simpleName} /$section -> ${(d as? UrlDecision.Rewrite)?.url?.let { Uri.parse(it).path?.split('/')?.getOrNull(1) } ?: ""}")
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            return enforce(view, request.url.toString())
        }

        /** Also fires for Instagram's in-page navigation (history.pushState). */
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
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
        /** Lets you attach photos in messages. */
        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = callback
            return try {
                pickFile.launch(params.createIntent())
                true
            } catch (_: ActivityNotFoundException) {
                fileCallback = null
                false
            }
        }
    }
}
