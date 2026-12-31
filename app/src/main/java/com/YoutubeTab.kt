package com.haithem44.offlinetube

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class YoutubeTab(
    private val activity: MainActivity,
    private val getFolderPath: () -> String,
    private val onReload: () -> Unit,
    private val onPlay: (VideoItem) -> Unit,
    private val onDownload: (String?) -> Unit
) {
    val view: FrameLayout = FrameLayout(activity)
    private var web: WebView? = null
    private var initialized = false
    private var fab: ImageButton? = null

    // ملء الشاشة لفيديو يوتيوب
    private var fullView: View? = null
    private var fullCallback: WebChromeClient.CustomViewCallback? = null
    private var oldOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    /** غيّر هذه العبارة لتظهر نوعية الفيديوهات التي تحبها عند فتح الصفحة */
    private val startQuery = "فيديوهات منوعة"

    /** مسجّل الدخول: الصفحة الرئيسية (فيها اقتراحاتك). غير مسجّل: نتائج فيديوهات جاهزة */
    private fun startUrl(): String {
        val cookies = CookieManager.getInstance().getCookie("https://m.youtube.com") ?: ""
        return if (cookies.contains("LOGIN_INFO=")) "https://m.youtube.com/"
        else "https://m.youtube.com/results?search_query=" + Uri.encode(startQuery)
    }

    /** الصفحة الرئيسية الفارغة (لغير المسجّلين) تُستبدل بالفيديوهات دون إضافة خطوة لزر الرجوع */
    private fun skipEmptyHome(v: WebView?, url: String?) {
        if (v == null || url == null) return
        val u = Uri.parse(url)
        if (u.host != "m.youtube.com" && u.host != "www.youtube.com") return
        if (!u.path.isNullOrEmpty() && u.path != "/") return
        val target = startUrl()
        if (target.contains("/results")) v.evaluateJavascript("location.replace('${target.replace("'", "%27")}')", null)
    }

    private fun isWatchUrl(url: String?): Boolean =
        url != null && (url.contains("/watch") || url.contains("youtu.be/") || url.contains("/shorts/"))

    private fun updateFab(url: String?) {
        fab?.visibility = if (isWatchUrl(url)) View.VISIBLE else View.GONE
    }

    private fun enterFullscreen(v: View, callback: WebChromeClient.CustomViewCallback) {
        if (fullView != null) { callback.onCustomViewHidden(); return }
        fullView = v
        fullCallback = callback
        oldOrientation = activity.requestedOrientation

        v.setBackgroundColor(Color.BLACK)
        v.keepScreenOn = true
        v.elevation = 100 * activity.resources.displayMetrics.density
        (activity.window.decorView as ViewGroup).addView(v, FrameLayout.LayoutParams(-1, -1))

        // فيديوهات Shorts طولية فلا نقلب الشاشة لها
        if (web?.url?.contains("/shorts/") != true) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val bars = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun exitFullscreen() {
        val v = fullView ?: return
        fullView = null
        (activity.window.decorView as ViewGroup).removeView(v)
        activity.requestedOrientation = oldOrientation
        WindowCompat.setDecorFitsSystemWindows(activity.window, true)
        WindowInsetsControllerCompat(activity.window, activity.window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
        fullCallback?.onCustomViewHidden()
        fullCallback = null
    }

    fun isInitialized(): Boolean = initialized

    fun reload() { web?.reload() }

    fun onShown() {
        if (!initialized) {
            initialized = true
            setupWebView()
        }
        web?.onResume()
    }

    fun onHidden() {
        exitFullscreen()
        web?.onPause()
    }

    /** تحرير الـ WebView لمنع تسرب الذاكرة. */
    fun onDestroy() {
        exitFullscreen()
        web?.let {
            try {
                view.removeView(it)
                it.stopLoading()
                it.destroy()
            } catch (_: Exception) {}
        }
        web = null
    }

    fun handleBack(): Boolean {
        // زر الرجوع يخرج من ملء الشاشة أولاً
        if (fullView != null) { exitFullscreen(); return true }
        val w = web ?: return false
        if (w.canGoBack()) { w.goBack(); return true }
        return false
    }

    private fun setupWebView() {
        val w = WebView(activity)
        web = w
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.settings.loadWithOverviewMode = true
        w.settings.useWideViewPort = true

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)

        w.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(v: View, callback: CustomViewCallback) {
                enterFullscreen(v, callback)
            }
            override fun onHideCustomView() {
                exitFullscreen()
            }
        }
        w.webViewClient = object : WebViewClient() {
            @Suppress("OVERRIDE_DEPRECATION")
            override fun doUpdateVisitedHistory(v: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(v, url, isReload)
                updateFab(url)
                skipEmptyHome(v, url)
            }
            override fun onPageFinished(v: WebView?, url: String?) {
                super.onPageFinished(v, url)
                updateFab(url)
            }
            @Suppress("OVERRIDE_DEPRECATION")
            override fun shouldOverrideUrlLoading(v: WebView?, url: String?): Boolean {
                if (url != null && (url.contains("youtube.com/watch") || url.contains("youtu.be/"))) {
                    v?.loadUrl(url)
                    return true
                }
                return false
            }
        }
        w.loadUrl(startUrl())
        view.addView(w, FrameLayout.LayoutParams(-1, -1))

        val d = activity.resources.displayMetrics.density
        val b = ImageButton(activity)
        b.setImageDrawable(IconDrawable(IconDrawable.DOWNLOAD, Color.WHITE))
        b.background = GradientDrawable().apply { setColor(Color.parseColor("#FF0000")); shape = GradientDrawable.OVAL }
        b.elevation = 8 * d
        val pad = (15 * d).toInt()
        b.setPadding(pad, pad, pad, pad)
        b.visibility = View.GONE
        b.contentDescription = "تحميل الفيديو"
        b.setOnClickListener { onDownload(w.url) }
        val m = (16 * d).toInt()
        view.addView(b, FrameLayout.LayoutParams((56 * d).toInt(), (56 * d).toInt(), Gravity.BOTTOM or Gravity.END).apply { setMargins(m, m, m, m) })
        fab = b
    }
}
