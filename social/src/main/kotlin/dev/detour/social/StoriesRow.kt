package dev.detour.social

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * One bubble in the stories row: "Your story" or someone you follow.
 * [owner] is whose story it is (for "Your story": your username), empty if there's no story to
 * watch. [watched] means you've already seen it.
 */
data class StoryItem(val name: String, val imageUrl: String, val owner: String = "", val watched: Boolean = false) {
    val isOwn: Boolean get() = name == OWN
    val hasStory: Boolean get() = owner.isNotEmpty()

    /** The page a tap opens: the story, or (your own bubble, nothing posted) the story camera. */
    val openUrl: String
        get() = if (hasStory) "${SocialUrlPolicy.BASE}/stories/$owner/" else "${SocialUrlPolicy.BASE}/create/story/"

    companion object {
        const val OWN = "Your story"

        /** Parses tray.js output, keeping only plausible usernames (and "Your story"). */
        fun parse(json: String): List<StoryItem>? {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
            if (!o.optBoolean("ok")) return null
            val arr = o.optJSONArray("items") ?: return null
            return (0 until arr.length()).mapNotNull { i ->
                val it = arr.getJSONObject(i)
                val name = it.optString("name").trim()
                val img = it.optString("img")
                val watched = it.optBoolean("watched")
                val owner = it.optString("owner").trim().lowercase().takeIf { o -> it.optBoolean("story") && SocialUrlPolicy.isUsername(o) } ?: ""
                when {
                    name == OWN -> StoryItem(name, img, owner, watched)
                    SocialUrlPolicy.isUsername(name.lowercase()) ->
                        // Someone you follow is only in the bar because they have a story.
                        StoryItem(name.lowercase(), img, owner.ifEmpty { name.lowercase() }, watched)
                    else -> null
                }
            }.takeIf { it.isNotEmpty() }
        }
    }
}

/**
 * The stories bar on top of Home. Instagram only shows it on its algorithmic home page (which is
 * mostly suggestions and ads) and doesn't allow its pages in frames. So an invisible second view
 * loads that home page, tray.js reads just the names and pictures from its stories bar, and this
 * row shows them natively. Tapping one opens that story in the main view, where the page rules
 * apply. The invisible view never leaves the home page and never plays anything.
 */
class StoriesRow(private val context: Context, private val userAgent: String, private val onOpen: (StoryItem) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val images = Executors.newFixedThreadPool(3)
    private val trayScript = context.assets.open("tray.js").bufferedReader().use { it.readText() }
    private var lastLoadMs = 0L
    private var attempts = 0

    private val strip = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(8), dp(6), dp(8), dp(4))
    }

    /** The visible row. Hidden until there's something to show, and only shown on Home. */
    val view: HorizontalScrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        visibility = View.GONE
        addView(strip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    }

    /** The invisible reader. Lay it out at full size behind the main view, set to INVISIBLE. */
    @SuppressLint("SetJavaScriptEnabled")
    val reader: WebView = WebView(context).apply {
        visibility = View.INVISIBLE
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = true
        settings.blockNetworkImage = true // we only need the picture addresses, not the pictures
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.userAgentString = userAgent
        webViewClient = object : WebViewClient() {
            // Stay on the home page: refuse every navigation away from it.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.isForMainFrame && request.url.path.let { it != null && it != "/" && it.isNotEmpty() }

            override fun onPageFinished(view: WebView, url: String) {
                attempts = 0
                scheduleRead()
            }
        }
    }

    private var onHome = false
    private var items: List<StoryItem> = emptyList()
    private var textColor = Color.WHITE
    private val labels = mutableListOf<TextView>()

    /** Name color, to contrast with the page background (see SocialActivity.applyBackground). */
    fun setTextColor(color: Int) {
        textColor = color
        labels.forEach { it.setTextColor(color) }
    }

    /** Call when the main view changes page: the row only shows on Home (the Following feed). */
    fun setOnHome(home: Boolean) {
        onHome = home
        view.visibility = if (home && items.isNotEmpty()) View.VISIBLE else View.GONE
        if (home) refresh()
    }

    /** Reloads the stories (at most once a minute). */
    fun refresh(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastLoadMs < 60_000) return
        lastLoadMs = now
        reader.loadUrl("${SocialUrlPolicy.BASE}/")
    }

    private fun scheduleRead() {
        main.postDelayed({
            reader.evaluateJavascript(trayScript) { raw ->
                // evaluateJavascript returns the string JSON-encoded; decode it first.
                val json = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull()
                val parsed = json?.let { StoryItem.parse(it) }
                if (BuildConfig.DEBUG) Log.d("DetourSocial", "stories row: ${parsed?.size ?: "not found"} (attempt $attempts)")
                if (parsed != null) show(parsed) else if (++attempts < 15) scheduleRead()
            }
        }, 1_000)
    }

    private fun show(list: List<StoryItem>) {
        items = list
        strip.removeAllViews()
        labels.clear()
        for (item in list) strip.addView(bubble(item))
        view.visibility = if (onHome) View.VISIBLE else View.GONE
    }

    private fun bubble(item: StoryItem): View {
        val ctx = view.context
        val avatar = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                // Colored ring: a story you haven't watched yet. Grey: watched, or nothing posted.
                setStroke(dp(2), if (item.hasStory && !item.watched) Color.parseColor("#C13584") else Color.GRAY)
            }
        }
        val label = TextView(ctx).apply {
            text = if (item.isOwn) "Your story" else item.name
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            maxWidth = dp(72)
            setTextColor(textColor)
        }
        labels += label
        loadAvatar(item.imageUrl, avatar)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(6), 0, dp(6), 0)
            addView(avatar, LinearLayout.LayoutParams(dp(62), dp(62)))
            addView(label, LinearLayout.LayoutParams(dp(72), WRAP_CONTENT))
            setOnClickListener { onOpen(item) }
        }
    }

    /** Profile pictures come from Instagram's image servers (https only). */
    private fun loadAvatar(url: String, into: ImageView) {
        if (!url.startsWith("https://")) return
        images.execute {
            val bitmap = runCatching {
                (URL(url).openConnection() as HttpURLConnection).run {
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    inputStream.use { BitmapFactory.decodeStream(it) }
                }
            }.getOrNull() ?: return@execute
            main.post {
                into.setImageDrawable(RoundedBitmapDrawableFactory.create(into.resources, bitmap).apply { isCircular = true })
            }
        }
    }

    fun destroy() {
        images.shutdownNow()
        reader.destroy()
    }

    // Uses the constructor's context: this runs while the views are still being created.
    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
}
