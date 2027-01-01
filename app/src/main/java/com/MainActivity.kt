package com.haithem44.offlinetube

import android.Manifest
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import coil.load
import coil.memory.MemoryCache
import org.schabi.newpipe.extractor.MediaFormat as NpFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class VideoItem(val id: Long, val title: String, val duration: Long, val uri: Uri)

class MainActivity : AppCompatActivity() {

    private val appName: String by lazy {
        try { getString(R.string.app_name) } catch (_: Exception) { "TUBE TV PRO" }
    }

    private fun setBrandTitle(view: TextView) {
        val name = appName
        val styled = android.text.SpannableString(name)
        val start = name.lastIndexOf("PRO")
        if (start >= 0) {
            styled.setSpan(
                android.text.style.ForegroundColorSpan(Color.parseColor("#E040FB")),
                start, start + 3, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        view.text = styled
    }

    private lateinit var prefs: Prefs
    private val store by lazy { PositionStore(this) }
    private val bg = Color.parseColor("#0B0A12")
    private val red = Color.parseColor("#C000FF")
    private val gray = Color.parseColor("#AAA7B8")
    private val navActive = Color.parseColor("#E040FB")
    private val navInactive = Color.parseColor("#E0E0E0")

    private val all = ArrayList<VideoItem>()
    private val shown = ArrayList<VideoItem>()
    private val expandedCommentIds = HashSet<Long>()

    private lateinit var recycler: RecyclerView
    private lateinit var adapter: VideoAdapter
    private lateinit var continueHeader: LinearLayout
    private lateinit var logo: LinearLayout
    private lateinit var searchBox: EditText
    private lateinit var emptyText: TextView
    private lateinit var ytTab: YoutubeTab
    private lateinit var ytPanel: FrameLayout
    private lateinit var slider: ImageSlider
    private lateinit var shortsSlider: ImageSlider
    private val YT_TAB = 5
    private val SHORTS_TAB = 4

    /** أقصى مدة لفيديو Shorts: 3 دقائق بالميلي ثانية */
    private val SHORTS_MAX_MS = 180_000L

    /** Short = مدته من 1ms إلى 3 دقائق (شاملة). الفيديو ذو المدة 0 (غير مفهرس بعد) لا يُعدّ Short. */
    private fun isShort(v: VideoItem): Boolean = v.duration in 1L..SHORTS_MAX_MS

    /** عدد الفيديوهات في كل دفعة بالسلايدر */
    private val SLIDER_BATCH = 10
    /** طابور عشوائي: لا يُعاد فيديو حتى تنتهي كل فيديوهات المكتبة */
    private val sliderQueue = ArrayList<VideoItem>()
    /** طابور عشوائي للشورتس: لا يتكرر فيديو حتى تنتهي كل الشورتس */
    private val shortsQueue = ArrayList<VideoItem>()

    private fun nextSliderBatch(): List<VideoItem> {
        val valid = all.filter { !isShort(it) }
        val validIds = valid.map { it.id }.toSet()
        sliderQueue.removeAll { it.id !in validIds }
        if (sliderQueue.size < SLIDER_BATCH) {
            val inQueue = sliderQueue.map { it.id }.toSet()
            sliderQueue.addAll(valid.filter { it.id !in inQueue }.shuffled())
        }
        val batch = sliderQueue.take(SLIDER_BATCH)
        sliderQueue.removeAll(batch.toSet())
        return batch
    }

    private fun nextShortsBatch(): List<VideoItem> {
        val valid = all.filter { isShort(it) }
        val validIds = valid.map { it.id }.toSet()
        shortsQueue.removeAll { it.id !in validIds }
        if (shortsQueue.size < SLIDER_BATCH) {
            val inQueue = shortsQueue.map { it.id }.toSet()
            shortsQueue.addAll(valid.filter { it.id !in inQueue }.shuffled())
        }
        val batch = shortsQueue.take(SLIDER_BATCH)
        shortsQueue.removeAll(batch.toSet())
        return batch
    }

    private var tab = 0
    private var query = ""
    /** نص بحث القسم الآخر: لكل من Shorts وباقي الأقسام بحث مستقل */
    private var otherQuery = ""

    // ── البحث الذكي (SmartSearch.kt) ──
    private val smart = SmartSearch()
    private lateinit var suggest: SearchSuggest
    // ملاحظة: لوحة النتائج الجديدة (resultsPanel) حلّت محل قائمة الاقتراحات، لذلك لا نستدعي suggest.update هنا
    private val searchRunnable = Runnable {
        applyFilter()
    }

    // ───────────── لوحة نتائج البحث (بطاقات أفقية بحركة 3D) ─────────────
    private lateinit var resultsPanel: HorizontalScrollView
    private lateinit var resultsRow: LinearLayout
    private var resultsKey = ""

    private fun buildResultsPanel() {
        resultsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            clipChildren = false
        }
        resultsPanel = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            setBackgroundColor(Color.parseColor("#F0151515"))
            elevation = dp(12).toFloat()
            visibility = View.GONE
            addView(resultsRow)
        }
    }

    private fun resultCard(v: VideoItem): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.background = GradientDrawable().apply { setColor(Color.parseColor("#1F1F1F")); cornerRadius = dp(14).toFloat() }
        card.elevation = dp(6).toFloat()
        card.setPadding(dp(6), dp(6), dp(6), dp(8))

        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) { o.setRoundRect(0, 0, view.width, view.height, dp(10).toFloat()) }
        }
        img.clipToOutline = true
        img.load(v.uri, imageLoader)
        card.addView(img, LinearLayout.LayoutParams(dp(150), dp(88)))

        val t = TextView(this)
        t.text = v.title; t.setTextColor(Color.WHITE); t.textSize = 12f
        t.maxLines = 2; t.ellipsize = android.text.TextUtils.TruncateAt.END
        t.typeface = fontRegular
        t.setPadding(dp(2), dp(6), dp(2), 0)
        card.addView(t, LinearLayout.LayoutParams(dp(150), -2))

        // ميل 3D عند اللمس
        card.cameraDistance = 9000f * resources.displayMetrics.density
        card.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val nx = (e.x / view.width - 0.5f) * 2f
                    view.animate().rotationY(nx * 10f).scaleX(0.95f).scaleY(0.95f).setDuration(120).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().rotationY(0f).scaleX(1f).scaleY(1f).setDuration(160).start()
            }
            false
        }
        card.setOnClickListener {
            buzz(it)
            openPlayer(v)              // يحفظ البحث في السجل
            hideResultsPanel()
            searchBox.setText("")      // الخانة ترجع كما كانت
            searchBox.clearFocus()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(searchBox.windowToken, 0)
        }
        return card
    }

    private fun hideResultsPanel() {
        if (::resultsPanel.isInitialized) { resultsPanel.visibility = View.GONE; resultsKey = "" }
    }

    private fun updateResultsPanel(list: List<VideoItem>, searching: Boolean) {
        if (!::resultsPanel.isInitialized) return
        if (!searching || tab == YT_TAB || playerRoot.visibility == View.VISIBLE || list.isEmpty()) {
            hideResultsPanel(); return
        }
        val top = list.take(12)
        val key = top.joinToString(",") { it.id.toString() }
        if (key == resultsKey) return          // نفس النتائج: لا إعادة بناء ولا وميض
        resultsKey = key
        resultsRow.removeAllViews()
        top.forEachIndexed { i, v ->
            val c = resultCard(v)
            resultsRow.addView(c, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            // دخول 3D متتابع
            c.alpha = 0f; c.rotationY = -60f; c.translationX = dp(50).toFloat()
            c.post {
                c.pivotX = c.width / 2f; c.pivotY = c.height / 2f
                c.animate().alpha(1f).rotationY(0f).translationX(0f)
                    .setStartDelay(i * 60L).setDuration(380)
                    .setInterpolator(DecelerateInterpolator()).start()
            }
        }
        resultsPanel.scrollTo(0, 0)
        resultsPanel.visibility = View.VISIBLE
    }

    private lateinit var refreshBar: TextView
    private var refreshing = false
    private var refreshStartedAt = 0L
    private var firstResume = true
    private var skipResumeReload = false

    private var folderPath: String = ""
    private var pendingDelete: VideoItem? = null
    private var deleteNeedsRetry = false
    private var pendingOpenId: Long = -1L
    private var pendingRestoreComments = false
    private var observerRegistered = false

    private lateinit var dlPanel: LinearLayout
    private lateinit var dlList: LinearLayout
    private lateinit var dlEmpty: TextView
    private lateinit var dlBadge: TextView
    private val dlRows = HashMap<Int, DlRow>()
    private val notifiedDone = HashSet<Int>()
    private val refreshViews = ArrayList<View>()
    private var spinAnim: ValueAnimator? = null

    private class DlRow(val root: LinearLayout, val title: TextView, val bar: ProgressBar, val status: TextView, val action: TextView, val toggle: TextView) {
        var lastBytes = 0L; var lastTime = 0L; var speed = 0L
    }

    private val dlTicker = object : Runnable {
        override fun run() {
            try { refreshDownloads() } catch (_: Exception) {}
            ui.postDelayed(this, 500)
        }
    }

    private val tabNames = arrayOf("الصفحة الرئيسية", "تابع المشاهدة", "الأطول", "تمت المشاهدة", "Shorts", "YouTube")
    private val tabTexts = ArrayList<TextView>()
    private val tabLines = ArrayList<View>()

    private class NavRef(val tabIdx: Int, val icon: IconDrawable, val label: TextView)
    private val navRefs = ArrayList<NavRef>()

    private val pool = Executors.newFixedThreadPool(3)
    private val ui = Handler(Looper.getMainLooper())

    private var loadGen = 0
    private var loadedOnce = false
    private var refreshManual = true
    private var shuffleNext = false
    private val shuffleRank = HashMap<Long, Int>()

    // Coil: يستخرج إطار الفيديو كصورة مصغّرة ويخزّنها في الذاكرة
    private val thumbs by lazy { YoutubeThumbnails(applicationContext) }

    private val imageLoader: ImageLoader by lazy {
        ImageLoader.Builder(this)
            .components {
                add(VideoFrameDecoder.Factory())
                add(YoutubeThumbnails.ThumbMapper(applicationContext))
            }
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
            .build()
    }

    private fun loadFont(name: String): Typeface? {
        if (Build.VERSION.SDK_INT < 26) return null
        return try {
            val id = resources.getIdentifier(name, "font", packageName)
            if (id == 0) null else resources.getFont(id)
        } catch (e: Exception) { null }
    }
    private val fontRegular: Typeface by lazy { loadFont("cairo_regular") ?: Typeface.DEFAULT }
    private val fontBold: Typeface by lazy { loadFont("cairo_bold") ?: Typeface.DEFAULT_BOLD }

    private fun applyFont(v: View) {
        if (v is TextView) {
            val bold = v.typeface === fontBold || v.typeface?.isBold == true
            v.typeface = if (bold) fontBold else fontRegular
        }
        if (v is ViewGroup) { for (i in 0 until v.childCount) applyFont(v.getChildAt(i)) }
    }

    private fun buzz(v: View) { try { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) } catch (_: Exception) {} }

    private lateinit var rootFrame: FrameLayout
    private lateinit var playerRoot: FrameLayout
    private lateinit var aspectLayout: AspectRatioFrameLayout
    private lateinit var surfaceView: SurfaceView
    /** يُستخدم فقط عند تفعيل الوضع السينمائي لأنه يقبل فلتر الألوان */
    private lateinit var textureView: TextureView
    private lateinit var controls: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var playerTitle: TextView
    private lateinit var playPause: ImageView
    private lateinit var seekBar: SeekBar
    private lateinit var timeText: TextView
    private lateinit var speedBtn: TextView
    private lateinit var colorBtn: TextView
    private lateinit var fsBtn: ImageView
    private lateinit var unlockBtn: ImageView
    private lateinit var hudText: TextView
    private lateinit var commentsPanel: LinearLayout
    private lateinit var commentsList: LinearLayout
    private lateinit var commentsTitle: TextView
    private lateinit var commentBadge: GlyphButton
    private lateinit var gestureOverlay: View
    private var commentsOpen = false
    private var commentsCount = 0
    private lateinit var gestures: GestureDetector
    private var zoomHelper: ZoomHelper? = null   // الزوم بإصبعين
    private val pauseDrawable = IconDrawable(IconDrawable.PAUSE, Color.WHITE)
    private val playDrawable = IconDrawable(IconDrawable.PLAY_FILLED, Color.WHITE)

    private var player: ExoPlayer? = null
    private var prepared = false
    private var current: VideoItem? = null
    private var videoW = 0
    private var videoH = 0
    private var currentHdr = false
    private var userSeeking = false
    private var lastSaveTime = 0L
    private var locked = false
    private var fullscreen = false
    private val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private var speedIdx = 2
    private var gestureMode = 0
    private val hideHud = Runnable { hudText.visibility = View.GONE }
    private val hideUnlock = Runnable { if (locked) unlockBtn.visibility = View.GONE }

    // ── [ميزة 2] التشغيل التلقائي للتالي / التكرار ──
    // 0 = إيقاف، 1 = التالي تلقائياً، 2 = تكرار الفيديو
    private var endMode = 1
    private val endIcons = arrayOf("⏹", "⏭", "🔂")
    private val endKinds = intArrayOf(Glyphs.STOP, Glyphs.NEXT, Glyphs.REPEAT1)
    private val endLabels = arrayOf("إيقاف بعد الانتهاء", "تشغيل التالي تلقائياً", "تكرار الفيديو")
    private lateinit var endModeBtn: GlyphButton
    private lateinit var repeatBtn: GlyphButton
    private var repeatCurrent = false

    // ── [ميزة 3] مؤقت النوم ──
    private lateinit var sleepBtn: GlyphButton
    private var sleepRunnable: Runnable? = null

    /** عنوان المشغّل: يضيف علامة "تمت المشاهدة" إذا كان الفيديو مشاهدًا */
    private fun titleFor(v: VideoItem): String =
        if (store.isWatched(v.id)) "✓ تمت المشاهدة • ${v.title}" else v.title

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            val p = player ?: return
            if (state == Player.STATE_READY) {
                prepared = true
                val dur = p.duration
                if (dur != C.TIME_UNSET && dur > 0) {
                    seekBar.max = dur.toInt()
                }
            } else if (state == Player.STATE_ENDED) {
                current?.let {
                    saveProgress(p, it)
                    playerTitle.text = "✓ تمت المشاهدة • ${it.title}"
                    // [ميزة 2] ماذا نفعل عند انتهاء الفيديو
                    if (repeatCurrent) {
                        p.seekTo(0)
                        p.play()
                    } else {
                        when (endMode) {
                            1 -> ui.postDelayed({
                                if (current?.id == it.id && player?.playbackState == Player.STATE_ENDED) playAdjacent(1)
                            }, 800)
                            else -> {}
                        }
                    }
                }
            }
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // الشاشة تبقى مضيئة أثناء التشغيل فقط
            playerRoot.keepScreenOn = isPlaying
            playPause.setImageDrawable(if (isPlaying) pauseDrawable else playDrawable)
            showControls()
        }
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            videoW = videoSize.width; videoH = videoSize.height
            if (videoH > 0) {
                aspectLayout.setAspectRatio(videoW.toFloat() / videoH.toFloat())
            }
        }

        /** يعرض دقة الفيديو ونوع HDR، ويفعّل وضع HDR في الشاشة فقط إذا كانت تدعمه */
        @androidx.annotation.OptIn(UnstableApi::class)
        override fun onRenderedFirstFrame() {
            val f = player?.videoFormat ?: return
            val long = maxOf(f.width, f.height)
            val short = minOf(f.width, f.height)
            val res = when {
                long >= 3840 || short >= 2160 -> "4K"
                long >= 2560 || short >= 1440 -> "2K"
                long >= 1920 || short >= 1080 -> "FHD"
                else -> "${short}p"
            }
            val type = when (f.colorInfo?.colorTransfer) {
                C.COLOR_TRANSFER_ST2084 -> "HDR (PQ)"
                C.COLOR_TRANSFER_HLG -> "HDR (HLG)"
                else -> ""
            }
            val isHdr = type.isNotEmpty()
            currentHdr = isHdr
            if (isHdr && (prefs.cinematic || prefs.sharp)) applySaturation()
            var screenHdr = false
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    @Suppress("DEPRECATION")
                    screenHdr = windowManager.defaultDisplay.isHdr
                    window.colorMode = if (isHdr && screenHdr) ActivityInfo.COLOR_MODE_HDR
                                       else ActivityInfo.COLOR_MODE_DEFAULT
                } catch (_: Throwable) {}
            }
            val note = if (isHdr && !screenHdr) " (الشاشة لا تدعم HDR)" else ""
            hud(res + if (isHdr) " • $type$note" else "")
        }
    }

    private fun saveProgress(p: ExoPlayer, c: VideoItem) {
        try {
            val dur = p.duration
            if (dur == C.TIME_UNSET || dur <= 0) return
            val ended = p.playbackState == Player.STATE_ENDED
            val pos = if (ended) 0L else p.currentPosition
            store.save(c.id, pos, ended)
        } catch (_: Exception) {}
    }

    private val ticker = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && prepared) {
                try {
                    val pos = p.currentPosition
                    val dur = p.duration
                    if (dur != C.TIME_UNSET && dur > 0) {
                        if (!userSeeking) {
                            seekBar.max = dur.toInt()
                            seekBar.progress = pos.toInt()
                        }
                        timeText.text = fmt(pos) + " / " + fmt(dur)
                        val now = System.currentTimeMillis()
                        if (now - lastSaveTime > 5000) {
                            current?.let { saveProgress(p, it) }
                            lastSaveTime = now
                        }
                    }
                } catch (_: Exception) {}
            }
            ui.postDelayed(this, 500)
        }
    }

    private val pickFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Toast.makeText(this@MainActivity, "تعذّر حفظ صلاحية المجلد", Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        val path = treeToPath(uri)
        if (path == null) {
            Toast.makeText(this@MainActivity, "تعذّر قراءة المجلد", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        folderPath = path; prefs.folderPath = path; loadVideos()
    }

    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val v = pendingDelete ?: return@registerForActivityResult
        val needsRetry = deleteNeedsRetry
        if (result.resultCode == RESULT_OK) {
            if (needsRetry) {
                try {
                    if (contentResolver.delete(v.uri, null, null) > 0) afterDeleted(v)
                    else Toast.makeText(this@MainActivity, "تعذّر الحذف", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) { Toast.makeText(this@MainActivity, "تعذّر الحذف", Toast.LENGTH_SHORT).show() }
            } else { afterDeleted(v) }
        }
        pendingDelete = null; deleteNeedsRetry = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        // Throwable (وليس Exception): أخطاء مثل NoSuchMethodError على أندرويد 10 لا يمسكها Exception
        try { DownloadCenter.init(this) } catch (_: Throwable) {}
        try { NewPipe.init(SimpleDownloader()) } catch (_: Throwable) {}
        folderPath = prefs.folderPath
        // لا خلط تلقائي عند الفتح: الخلط فقط عند زر التحديث أو السحب للأسفل
        shuffleNext = false
        tab = savedInstanceState?.getInt("tab") ?: prefs.lastTab
        query = savedInstanceState?.getString("query") ?: ""
        otherQuery = savedInstanceState?.getString("otherQuery") ?: ""
        pendingOpenId = savedInstanceState?.let { if (it.getBoolean("player_open")) it.getLong("current_id", -1L) else -1L } ?: -1L
        pendingRestoreComments = savedInstanceState?.getBoolean("comments_open") == true

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (::dlPanel.isInitialized && dlPanel.visibility == View.VISIBLE) {
                    hideDownloads()
                } else if (playerRoot.visibility == View.VISIBLE) {
                    if (locked) showUnlockBtn()
                    else if (commentsPanel.visibility == View.VISIBLE) hideComments()
                    else if (fullscreen) setFullscreen(false)
                    else closePlayer()
                } else if (::resultsPanel.isInitialized && resultsPanel.visibility == View.VISIBLE) {
                    // الرجوع يغلق لوحة النتائج أولًا
                    hideResultsPanel()
                } else if (tab == YT_TAB) {
                    if (!ytTab.handleBack()) selectTab(0)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        window.statusBarColor = bg
        window.navigationBarColor = bg
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        rootFrame = FrameLayout(this)
        rootFrame.setBackgroundColor(bg)

        val main = LinearLayout(this)
        main.orientation = LinearLayout.VERTICAL
        main.layoutDirection = View.LAYOUT_DIRECTION_RTL

        main.addView(buildTopBlock())

        // ── القائمة: RecyclerView + ViewHolder + DiffUtil ──
        recycler = RecyclerView(this).apply {
            // الواجهة الرئيسية تعرض الفيديوهات في بطاقتين كبيرتين بكل صف.
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            setPadding(dp(4), 0, dp(4), 0)
            setBackgroundColor(bg)
            clipToPadding = false
            (itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        }
        val style = VideoAdapter.Style(
            fontBold, fontRegular, red, gray,
            resources.displayMetrics.density, resources.displayMetrics.widthPixels
        )
        adapter = VideoAdapter(style, imageLoader, { openPlayer(it) })
        recycler.adapter = adapter
        setup3dList()

        continueHeader = LinearLayout(this)
        continueHeader.orientation = LinearLayout.VERTICAL

        // ── سلايدر الصور (يظهر فوق الفيديوهات في الرئيسية فقط) ──
        slider = ImageSlider(
            this, imageLoader,
            { openPlayer(it) },
            { slider.setVideos(nextSliderBatch(), force = true) }
        )

        // ── سلايدر الشورتس (يظهر فوق الفيديوهات في تبويب Shorts فقط) ──
        shortsSlider = ImageSlider(
            this, imageLoader,
            { openPlayer(it) },
            { shortsSlider.setVideos(nextShortsBatch(), force = true) }
        )

        val listColumn = LinearLayout(this)
        listColumn.orientation = LinearLayout.VERTICAL
        // السلايدر وفوقه الشخصية المجنّحة
        // ارتفاع ثابت بقدر السلايدر فقط، وصفر عندما يكون مخفيًا
        val sliderBox = object : FrameLayout(this) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val h = if (slider.visibility == View.GONE) 0 else dp(217)
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            }
        }
        sliderBox.clipChildren = false
        sliderBox.addView(slider, FrameLayout.LayoutParams(-1, dp(205)).apply {
            setMargins(dp(8), dp(8), dp(8), dp(4))
        })
        val sliderFairy = FairyFlightView(this).apply {
            onSlider = true
            elevation = dp(12).toFloat()   // أعلى من ظل السلايدر حتى تظهر فوقه
        }
        sliderBox.addView(sliderFairy, FrameLayout.LayoutParams(-1, -1))
        listColumn.addView(sliderBox, LinearLayout.LayoutParams(-1, -2))
        listColumn.addView(shortsSlider, LinearLayout.LayoutParams(-1, dp(205)).apply {
            setMargins(dp(8), dp(8), dp(8), dp(4))
        })
        // الأقسام أسفل السلايدر مباشرة لتكون الصور المميزة أول ما يراه المستخدم
        listColumn.addView(buildTabs(), LinearLayout.LayoutParams(-1, -2))
        shortsSlider.visibility = View.GONE
        // 3D: السلايدرات ترتفع عن الصفحة بظل وزوايا مدوّرة
        listColumn.clipChildren = false
        for (sv in listOf<View>(slider, shortsSlider)) {
            sv.elevation = dp(10).toFloat()
            sv.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(16).toFloat()) }
            }
            sv.clipToOutline = true
        }
        listColumn.addView(continueHeader, LinearLayout.LayoutParams(-1, -2))
        listColumn.addView(recycler, LinearLayout.LayoutParams(-1, 0, 1f))

        emptyText = TextView(this)
        emptyText.text = "جارٍ تحميل الفيديوهات..."
        emptyText.setTextColor(gray)
        emptyText.textSize = 16f
        emptyText.gravity = Gravity.CENTER
        emptyText.setPadding(dp(24), dp(24), dp(24), dp(24))

        val listFrame = FrameLayout(this)
        listFrame.addView(listColumn, FrameLayout.LayoutParams(-1, -1))
        listFrame.addView(emptyText, FrameLayout.LayoutParams(-1, -1))

        ytTab = YoutubeTab(this, { folderPath }, { /* التحديث التلقائي موقوف: التحديث بالزر أو السحب فقط */ }, { openPlayer(it) }, { startDownloadFromUrl(it) })
        ytPanel = ytTab.view
        listFrame.addView(ytPanel, FrameLayout.LayoutParams(-1, -1))
        ytPanel.visibility = if (tab == YT_TAB) View.VISIBLE else View.GONE
        if (tab == YT_TAB) ytTab.onShown()

        // ── لوحة نتائج البحث (تظهر أعلى القائمة تحت خانة البحث) ──
        buildResultsPanel()
        listFrame.addView(resultsPanel, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        refreshBar = TextView(this)
        refreshBar.text = "↻ جارٍ التحديث..."
        refreshBar.setTextColor(Color.WHITE)
        refreshBar.textSize = 14f
        refreshBar.gravity = Gravity.CENTER
        refreshBar.setPadding(dp(16), dp(8), dp(16), dp(8))
        refreshBar.background = GradientDrawable().apply { setColor(red); cornerRadius = dp(20).toFloat() }
        refreshBar.elevation = dp(8).toFloat()
        refreshBar.visibility = View.GONE
        listFrame.addView(refreshBar, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(10) })

        main.addView(listFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        main.addView(buildBottomNav(), LinearLayout.LayoutParams(-1, dp(68)))
        rootFrame.addView(main, FrameLayout.LayoutParams(-1, -1))
        buildDownloadsPanel()

        buildPlayer()
        playerRoot.layoutDirection = View.LAYOUT_DIRECTION_LTR
        rootFrame.addView(playerRoot, FrameLayout.LayoutParams(-1, -1))
        playerRoot.visibility = View.GONE

        addSplash()
        setContentView(rootFrame)
        applyFont(rootFrame)
        ui.post(ticker)
        ui.post(dlTicker)

        // إشعارات اقتراح الفيديوهات + فتح الفيديو إذا جئنا من إشعار
        try { SuggestionWorker.schedule(this) } catch (_: Throwable) {}
        if (savedInstanceState == null) handleOpenIntent(intent)

        // Room لا يسمح بالاستعلام على الخيط الرئيسي: نحمّل المواضع أولًا ثم نبدأ تحميل الفيديوهات
        pool.execute {
            try {
                listOf("thumbs_hq_v2", "thumbs_hq_v3", "thumbs_hq_v4").forEach { File(cacheDir, it).deleteRecursively() }
            } catch (_: Exception) {}
            try { store.load() } catch (_: Throwable) {}
            ui.post {
                if (isFinishing || isDestroyed) return@post
                applyFilter()
                checkPermissionAndLoad()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenIntent(intent)
    }

    /** فتح فيديو مقترح عند الضغط على الإشعار */
    private fun handleOpenIntent(i: Intent?) {
        val id = i?.getLongExtra(SuggestionWorker.EXTRA_OPEN_ID, -1L) ?: -1L
        if (id == -1L) return
        i?.removeExtra(SuggestionWorker.EXTRA_OPEN_ID)
        pendingOpenId = id
        // إن كانت القائمة محمّلة نفتحه الآن، وإلا يُفتح تلقائيًا بعد انتهاء loadVideos
        if (loadedOnce) restorePendingPlayer()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
        outState.putString("query", query)
        outState.putString("otherQuery", otherQuery)
        outState.putBoolean("player_open", playerRoot.visibility == View.VISIBLE)
        outState.putBoolean("fullscreen", fullscreen)
        outState.putBoolean("comments_open", commentsOpen && commentsPanel.visibility == View.VISIBLE)
        current?.let { c ->
            outState.putLong("current_id", c.id)
            val p = player
            if (p != null && prepared) saveProgress(p, c)
        }
    }

    private fun addSplash() {
        val splash = LinearLayout(this)
        splash.orientation = LinearLayout.VERTICAL
        splash.gravity = Gravity.CENTER
        splash.setBackgroundColor(bg)
        splash.isClickable = true

        val sIcon = TextView(this)
        sIcon.text = "▶"; sIcon.setTextColor(Color.WHITE); sIcon.textSize = 30f; sIcon.gravity = Gravity.CENTER
        sIcon.background = GradientDrawable().apply { setColor(red); cornerRadius = dp(16).toFloat() }
        sIcon.setPadding(dp(22), dp(10), dp(22), dp(10))
        splash.addView(sIcon, LinearLayout.LayoutParams(-2, -2))

        val sName = TextView(this)
        setBrandTitle(sName); sName.setTextColor(Color.WHITE); sName.textSize = 28f; sName.typeface = Typeface.DEFAULT_BOLD; sName.gravity = Gravity.CENTER
        splash.addView(sName, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })

        rootFrame.addView(splash, FrameLayout.LayoutParams(-1, -1))

        sIcon.scaleX = 0.7f; sIcon.scaleY = 0.7f
        sIcon.animate().scaleX(1f).scaleY(1f).setDuration(500).setInterpolator(DecelerateInterpolator()).start()
        ui.postDelayed({ splash.animate().alpha(0f).setDuration(350).withEndAction { rootFrame.removeView(splash) }.start() }, 900)
    }

    // ───────────── تأثير 3D لبطاقات الفيديو ─────────────
    // تميل البطاقة حسب بعدها عن وسط القائمة (مثل أسطوانة) وتميل نحو إصبعك عند اللمس
    private var pressedRow: View? = null
    private val tiltScroll = 12f   // درجات الميل حسب الموضع؛ اجعلها سالبة لعكس الاتجاه
    private val tiltTouch = 7f     // درجات الميل عند اللمس

    private fun apply3D(child: View) {
        val h = recycler.height.toFloat()
        if (h <= 0f || child.width == 0) return
        val off = ((child.top + child.height / 2f - h / 2f) / (h / 2f)).coerceIn(-1f, 1f)
        child.cameraDistance = 9000f * resources.displayMetrics.density
        child.pivotX = child.width / 2f
        child.pivotY = child.height / 2f
        val shortsCard = recycler.adapter === shortsGrid   // الميلان يبقى في Shorts فقط
        child.rotationX = if (shortsCard) off * tiltScroll else 0f
        if (child !== pressedRow) {
            val sc = if (shortsCard) 1f - Math.abs(off) * 0.05f else 1f
            child.rotationY = 0f; child.scaleX = sc; child.scaleY = sc
        }
    }

    private fun tiltToTouch(child: View, x: Float) {
        val nx = ((x - child.left) / child.width.toFloat() - 0.5f) * 2f
        pressedRow = child
        child.animate().cancel()
        child.animate().rotationY(nx * tiltTouch).scaleX(0.96f).scaleY(0.96f).setDuration(120).start()
    }

    private fun releaseTouch() {
        val c = pressedRow ?: return
        pressedRow = null
        c.animate().cancel()
        c.animate().rotationY(0f).setDuration(180).withEndAction { apply3D(c) }.start()
    }

    // ── شبكة Shorts: بطاقتان طويلتان في كل صف والعنوان فوق الصورة ──
    private val shortsGrid = ShortsGridAdapter()

    private fun showShortsAsGrid(grid: Boolean) {
        if (grid) {
            shortsGrid.submit(shown)
            if (recycler.adapter !== shortsGrid) {
                recycler.layoutManager = GridLayoutManager(this, 2)
                recycler.adapter = shortsGrid
            }
            recycler.setPadding(dp(4), 0, dp(4), 0)
        } else {
            if (recycler.adapter !== adapter) recycler.adapter = adapter
            // تبويبات الفيديو العادية والمفضلة والمتابعة تستخدم الشبكة ذات العمودين أيضًا.
            if (recycler.layoutManager !is GridLayoutManager) {
                recycler.layoutManager = GridLayoutManager(this, 2)
            }
            recycler.setPadding(dp(4), 0, dp(4), 0)
        }
    }

    private class ShortHolder(
        card: FrameLayout, val thumb: ImageView, val title: TextView, val time: TextView, val more: TextView
    ) : RecyclerView.ViewHolder(card)

    private inner class ShortsGridAdapter : RecyclerView.Adapter<ShortHolder>() {
        private val items = ArrayList<VideoItem>()

        fun submit(list: List<VideoItem>) {
            if (items == list) return
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ShortHolder {
            val ctx = parent.context
            val card = FrameLayout(ctx)
            val height = (resources.displayMetrics.widthPixels / 2 * 1.6f).toInt()
            card.layoutParams = RecyclerView.LayoutParams(-1, height).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            card.background = GradientDrawable().apply { setColor(Color.parseColor("#222222")); cornerRadius = dp(12).toFloat() }
            card.clipToOutline = true

            val thumb = ImageView(ctx)
            thumb.scaleType = ImageView.ScaleType.CENTER_CROP
            card.addView(thumb, FrameLayout.LayoutParams(-1, -1))

            // تدرّج داكن أسفل الصورة ليبقى العنوان واضحًا
            val bottom = LinearLayout(ctx)
            bottom.orientation = LinearLayout.VERTICAL
            bottom.setPadding(dp(10), dp(28), dp(10), dp(8))
            bottom.background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.parseColor("#E6000000"), Color.TRANSPARENT)
            )
            val title = TextView(ctx)
            title.setTextColor(Color.WHITE); title.textSize = 15f; title.typeface = fontBold
            title.maxLines = 2
            title.ellipsize = android.text.TextUtils.TruncateAt.END
            bottom.addView(title)
            val time = TextView(ctx)
            time.setTextColor(Color.WHITE); time.textSize = 12f; time.typeface = fontRegular
            bottom.addView(time)
            card.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

            val more = TextView(ctx)
            more.text = "⋮"; more.textSize = 22f; more.setTextColor(Color.WHITE)
            more.gravity = Gravity.CENTER
            more.setShadowLayer(6f, 0f, 0f, Color.BLACK)
            more.contentDescription = "خيارات"
            card.addView(more, FrameLayout.LayoutParams(dp(40), dp(44), Gravity.TOP or Gravity.LEFT))

            return ShortHolder(card, thumb, title, time, more)
        }

        override fun onBindViewHolder(holder: ShortHolder, position: Int) {
            val v = items[position]
            holder.thumb.load(v.uri, imageLoader)
            holder.title.text = v.title
            holder.time.text = fmt(v.duration) + if (store.isWatched(v.id)) "  •  ✓ تمت المشاهدة" else ""
            holder.itemView.setOnClickListener { buzz(it); openPlayer(v) }
            holder.itemView.setOnLongClickListener { showDeleteDialog(v); true }
            holder.more.setOnClickListener { buzz(it); showDeleteDialog(v) }
        }
    }

    private fun setup3dList() {
        recycler.clipChildren = false
        recycler.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) { view.post { apply3D(view) } }
            override fun onChildViewDetachedFromWindow(view: View) {
                view.animate().cancel()
                view.rotationX = 0f; view.rotationY = 0f; view.scaleX = 1f; view.scaleY = 1f
                if (pressedRow === view) pressedRow = null
            }
        })
        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                for (i in 0 until rv.childCount) apply3D(rv.getChildAt(i))
            }
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) releaseTouch()
            }
        })
        recycler.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> rv.findChildViewUnder(e.x, e.y)?.let { tiltToTouch(it, e.x) }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> releaseTouch()
                }
                return false
            }
        })
        recycler.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            for (i in 0 until recycler.childCount) apply3D(recycler.getChildAt(i))
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fmt(ms: Long): String {
        val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%02d:%02d", m, sec)
    }

    private fun buildTopBlock(): View {
        val top = LinearLayout(this)
        top.orientation = LinearLayout.VERTICAL
        top.setBackgroundColor(bg)
        top.setPadding(dp(14), dp(14), dp(14), dp(6))

        logo = LinearLayout(this)
        logo.orientation = LinearLayout.HORIZONTAL
        logo.gravity = Gravity.CENTER_VERTICAL

        val iconBox = TextView(this)
        iconBox.text = "▶"; iconBox.setTextColor(Color.WHITE); iconBox.textSize = 15f
        iconBox.gravity = Gravity.CENTER
        iconBox.background = GradientDrawable().apply { setColor(red); cornerRadius = dp(10).toFloat() }
        val ibLp = LinearLayout.LayoutParams(dp(34), dp(34))
        logo.addView(iconBox, ibLp)

        val title = TextView(this)
        setBrandTitle(title); title.setTextColor(Color.WHITE); title.textSize = 19f; title.typeface = fontBold
        title.setPadding(dp(10), 0, 0, 0)
        logo.addView(title)

        val spacer = View(this)
        logo.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))

        val refreshBtn = ImageButton(this)
        refreshBtn.setImageDrawable(IconDrawable(IconDrawable.REFRESH, navInactive))
        refreshBtn.background = null
        refreshBtn.contentDescription = "تحديث"
        refreshBtn.setOnClickListener { buzz(it); reloadVideos() }
        logo.addView(refreshBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
        refreshViews.add(refreshBtn)

        val folderBtn = ImageButton(this)
        folderBtn.setImageDrawable(IconDrawable(IconDrawable.FOLDER, navInactive))
        folderBtn.background = null
        folderBtn.contentDescription = "اختيار مجلد"
        folderBtn.setOnClickListener { buzz(it); skipResumeReload = true; pickFolderLauncher.launch(null) }
        logo.addView(folderBtn, LinearLayout.LayoutParams(dp(40), dp(40)))

        val dlBox = FrameLayout(this)
        val dlBtn = ImageButton(this)
        dlBtn.setImageDrawable(IconDrawable(IconDrawable.DOWNLOAD, navInactive))
        dlBtn.background = null
        dlBtn.contentDescription = "التنزيلات"
        dlBtn.setOnClickListener { buzz(it); if (dlPanel.visibility == View.VISIBLE) hideDownloads() else showDownloads() }
        dlBox.addView(dlBtn, FrameLayout.LayoutParams(dp(40), dp(40)))
        dlBadge = TextView(this)
        dlBadge.setTextColor(Color.WHITE); dlBadge.textSize = 10f; dlBadge.gravity = Gravity.CENTER
        dlBadge.background = GradientDrawable().apply { setColor(red); shape = GradientDrawable.OVAL }
        dlBadge.visibility = View.GONE
        dlBox.addView(dlBadge, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP or Gravity.END))
        logo.addView(dlBox, LinearLayout.LayoutParams(dp(40), dp(40)))

        top.addView(logo)

        searchBox = EditText(this)
        searchBox.hint = "ابحث عن فيديو..."
        searchBox.setTextColor(Color.WHITE); searchBox.setHintTextColor(Color.parseColor("#777777"))
        searchBox.textSize = 15f; searchBox.isSingleLine = true
        searchBox.background = GradientDrawable().apply {
            setColor(Color.parseColor("#1F1F1F")); cornerRadius = dp(22).toFloat()
            setStroke(dp(1), Color.parseColor("#7130A0"))
        }
        searchBox.setPadding(dp(18), dp(10), dp(18), dp(10))
        searchBox.setText(query)
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString() ?: ""
                ui.removeCallbacks(searchRunnable)
                // الفراغ فورًا، والكتابة بتأخير 200ms (Debounce)
                if (query.isBlank()) searchRunnable.run() else ui.postDelayed(searchRunnable, 200)
            }
        })
        suggest = SearchSuggest(
            this, searchBox, smart, SearchHistory(this),
            { if (tab == SHORTS_TAB) all.filter { isShort(it) } else all },
            { tab != YT_TAB && playerRoot.visibility != View.VISIBLE },
            fontRegular, imageLoader
        )
        top.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        return top
    }

    private fun buildTabs(): View {
        val scroll = HorizontalScrollView(this)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.setBackgroundColor(bg)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(dp(10), dp(6), dp(10), dp(6))
        row.layoutDirection = View.LAYOUT_DIRECTION_RTL

        for ((i, name) in tabNames.withIndex()) {
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER

            val tv = TextView(this)
            tv.text = name; tv.textSize = 14f; tv.setPadding(dp(14), dp(8), dp(14), dp(6))
            tv.setTextColor(if (i == tab) Color.WHITE else gray)
            tv.typeface = if (i == tab) fontBold else fontRegular

            val line = View(this)
            line.setBackgroundColor(red)
            val lp = LinearLayout.LayoutParams(-1, dp(3))
            lp.marginStart = dp(10); lp.marginEnd = dp(10)
            line.layoutParams = lp
            line.visibility = if (i == tab) View.VISIBLE else View.INVISIBLE

            col.addView(tv); col.addView(line)
            tv.setOnClickListener { buzz(it); selectTab(i) }
            tabTexts.add(tv); tabLines.add(line)
            row.addView(col, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(2) })
        }
        scroll.addView(row)
        return scroll
    }

    private fun selectTab(idx: Int) {
        if (tab == idx && idx != YT_TAB) return
        val old = tab
        tab = idx; prefs.lastTab = idx
        // عند الدخول إلى Shorts أو الخروج منه: بدّل نص البحث
        if ((old == SHORTS_TAB) != (idx == SHORTS_TAB)) {
            searchBox.clearFocus()
            val t = otherQuery
            otherQuery = query
            searchBox.setText(t)
        }
        for (i in tabTexts.indices) {
            tabTexts[i].setTextColor(if (i == idx) Color.WHITE else gray)
            tabTexts[i].typeface = if (i == idx) fontBold else fontRegular
            tabLines[i].visibility = if (i == idx) View.VISIBLE else View.INVISIBLE
        }
        ytPanel.visibility = if (idx == YT_TAB) View.VISIBLE else View.GONE
        if (idx == YT_TAB) {
            hideResultsPanel()
            ytTab.onShown()
        } else if (old == YT_TAB) {
            ytTab.onHidden()
        }
        applyFilter()
    }

    private fun buildBottomNav(): View {
        val nav = LinearLayout(this)
        nav.orientation = LinearLayout.HORIZONTAL
        nav.setBackgroundColor(Color.parseColor("#151515"))
        nav.gravity = Gravity.CENTER
        nav.layoutDirection = View.LAYOUT_DIRECTION_RTL

        val items = arrayOf(
            "الرئيسية" to IconDrawable.HOME,
            "Shorts" to IconDrawable.PLAY_FILLED,
            "بحث" to IconDrawable.SEARCH,
            "المجلد" to IconDrawable.FOLDER,
            "YouTube" to IconDrawable.PLAY,
            "تحديث" to IconDrawable.REFRESH
        )
        for ((i, item) in items.withIndex()) {
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER
            col.setPadding(0, dp(6), 0, dp(5))

            val isRefresh = i == 5
            val icon = IconDrawable(item.second, if (isRefresh) Color.WHITE else if (i == 0) navActive else navInactive)
            val iv = ImageView(this)
            iv.setImageDrawable(icon)
            if (isRefresh) {
                iv.background = GradientDrawable().apply { setColor(red); shape = GradientDrawable.OVAL }
                iv.setPadding(dp(6), dp(6), dp(6), dp(6))
                iv.elevation = dp(3).toFloat()
                col.addView(iv, LinearLayout.LayoutParams(dp(32), dp(32)))
                refreshViews.add(iv)
            } else {
                col.addView(iv, LinearLayout.LayoutParams(dp(29), dp(29)))
            }

            val tv = TextView(this)
            tv.text = item.first; tv.textSize = 11.5f
            tv.setTextColor(if (i == 0) navActive else navInactive)
            col.addView(tv)

            col.setOnClickListener { buzz(it); handleNav(i) }
            if (!isRefresh) navRefs.add(NavRef(i, icon, tv))
            nav.addView(col, LinearLayout.LayoutParams(0, -1, 1f))
        }
        return nav
    }

    /** يفتح القسم ثم يرجع القائمة لأولها (حتى لو كنت في نفس القسم ومتمرراً لأسفل) */
    private fun openSection(idx: Int) {
        selectTab(idx)
        hideResultsPanel()
        scrollToTop()
    }

    private fun scrollToTop() {
        val lm = recycler.layoutManager as LinearLayoutManager
        recycler.stopScroll()
        // القفز قريباً من الأعلى أولاً حتى لا يطول التمرير
        if (lm.findFirstVisibleItemPosition() > 8) recycler.scrollToPosition(8)
        recycler.post { recycler.smoothScrollToPosition(0) }
    }

    private fun handleNav(i: Int) {
        when (i) {
            0 -> openSection(0)
            1 -> openSection(SHORTS_TAB)
            2 -> {
                searchBox.requestFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(searchBox, InputMethodManager.SHOW_IMPLICIT)
            }
            3 -> { skipResumeReload = true; pickFolderLauncher.launch(null) }
            4 -> selectTab(YT_TAB)
            5 -> { reloadVideos(); return }
        }
        updateNavForTab()
    }

    private fun updateNavForTab() {
        val activeIdx = when (tab) { 0 -> 0; SHORTS_TAB -> 1; YT_TAB -> 4; else -> -1 }
        for (ref in navRefs) {
            val active = ref.tabIdx == activeIdx
            ref.icon.setIconColor(if (active) navActive else navInactive)
            ref.label.setTextColor(if (active) navActive else navInactive)
        }
    }

    private fun applyFilter() {
        if (tab == YT_TAB) return
        val searching = query.isNotBlank()
        searchBox.hint = if (tab == SHORTS_TAB) "ابحث في Shorts..." else "ابحث عن فيديو..."

        // أول دفعة فقط؛ بعدها يطلب كل سلايدر دفعاته الجديدة بنفسه
        if (!slider.hasItems() && all.any { !isShort(it) }) slider.setVideos(nextSliderBatch())
        if (!shortsSlider.hasItems() && all.any { isShort(it) }) shortsSlider.setVideos(nextShortsBatch())
        // السلايدر العادي في الرئيسية، وسلايدر الشورتس في تبويب Shorts، ويختفيان أثناء البحث
        slider.visibility = if (tab == 0 && !searching && slider.hasItems()) View.VISIBLE else View.GONE
        shortsSlider.visibility = if (tab == SHORTS_TAB && !searching && shortsSlider.hasItems()) View.VISIBLE else View.GONE

        shown.clear()
        // البحث الذكي: جذور الكلمات + أخطاء إملائية + مرادفات + ترتيب بالأهمية
        val sq = if (searching) smart.prepareQuery(query) else null
        val scores = HashMap<Long, Int>()
        val filtered = if (sq == null) all else all.filter { v ->
            val s = smart.score(v.id, v.title, sq)
            if (s > 0) scores[v.id] = s
            s > 0
        }
        // الشورتس تظهر وتُبحث في قسم Shorts فقط، وباقي الأقسام للفيديوهات الأخرى
        val base = filtered.filter { isShort(it) == (tab == SHORTS_TAB) }
        val ordered: List<VideoItem> = when {
            tab == 2 && searching -> base.sortedWith(
                compareByDescending<VideoItem> { scores[it.id] ?: 0 }.thenByDescending { it.duration }
            )
            tab == 2 -> base.sortedByDescending { it.duration }
            searching -> base.sortedByDescending { scores[it.id] ?: 0 }   // ترتيب ثابت للمتساوي
            else -> base
        }
        when (tab) {
            0, SHORTS_TAB -> shown.addAll(ordered)
            1 -> shown.addAll(ordered.filter { val pos = store.getPosition(it.id); pos > 0L && pos < it.duration })
            2 -> shown.addAll(ordered)
            3 -> shown.addAll(ordered.filter { store.isWatched(it.id) })
        }
        updateContinueHeader()
        adapter.submitList(shown.map { VideoRow(it, store.getPosition(it.id), store.isWatched(it.id), tab == 1) })
        showShortsAsGrid(tab == SHORTS_TAB)
        emptyText.text = if (shown.isEmpty()) {
            if (folderPath.isEmpty()) "اختر مجلداً أولاً من أيقونة 📁"
            else if (searching) "لا توجد نتائج لـ \"$query\""
            else if (tab == 1) "لا توجد فيديوهات قيد المشاهدة" else "لا توجد فيديوهات"
        } else ""
        emptyText.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        // لوحة نتائج البحث: بطاقات أفقية بحركة 3D فوق القائمة
        updateResultsPanel(shown, searching)
        updateNavForTab()
    }

    private fun updateContinueHeader() {
        continueHeader.removeAllViews()
        if (tab != 1 || shown.isEmpty()) { continueHeader.visibility = View.GONE; return }
        continueHeader.visibility = View.VISIBLE
        val title = TextView(this)
        title.text = "تابع من حيث توقفت"; title.setTextColor(Color.WHITE); title.textSize = 16f; title.typeface = fontBold
        title.setPadding(dp(16), dp(12), dp(16), dp(8))
        continueHeader.addView(title)

        val clear = TextView(this)
        clear.text = "✕ إزالة التي لم أشاهدها"
        clear.setTextColor(red); clear.textSize = 13f; clear.typeface = fontBold
        clear.setPadding(dp(16), dp(4), dp(16), dp(8))
        clear.setOnClickListener {
            buzz(it)
            // أقل من دقيقة = لم تتم مشاهدته فعليًا
            val list = shown.filter { v -> store.getPosition(v.id) < 60_000L }
            if (list.isEmpty()) Toast.makeText(this, "لا توجد فيديوهات للإزالة", Toast.LENGTH_SHORT).show()
            else confirmRemoveFromContinue(list)
        }
        continueHeader.addView(clear)
    }

    private fun setSpinning(on: Boolean) {
        spinAnim?.cancel(); spinAnim = null
        refreshViews.forEach { it.rotation = 0f }
        if (!on) return
        spinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 800; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { a -> val r = a.animatedValue as Float; refreshViews.forEach { v -> v.rotation = r } }
            start()
        }
    }

    /** يُدخل في مكتبة الجهاز الفيديوهات الجديدة فقط (غير المفهرسة) داخل المجلد المختار */
    @Suppress("DEPRECATION")
    private fun scanMediaFolders() {
        try {
            if (folderPath.isEmpty()) return
            val exts = setOf("mp4", "mkv", "webm", "3gp", "mov", "avi", "m4v")
            val dirs = ArrayList<File>()
            val depth: Int
            if (folderPath.isNotEmpty()) {
                dirs.add(File(folderPath))
                depth = if (includeSubfolders) 3 else 1
            } else {
                dirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES))
                dirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
                depth = 3
            }
            val indexed = HashSet<String>()
            val (sel, args) = folderSelection()
            contentResolver.query(videoCollection(), arrayOf(MediaStore.Video.Media.DATA), sel, args, null)?.use { c ->
                val i = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
                while (c.moveToNext()) c.getString(i)?.let { indexed.add(it) }
            }
            val files = ArrayList<String>()
            for (d in dirs.distinct()) {
                d.walkTopDown().maxDepth(depth)
                    .filter { it.isFile && it.extension.lowercase() in exts && it.path !in indexed }
                    .forEach { if (files.size < 300) files.add(it.path) }
            }
            if (files.isEmpty()) return
            val latch = CountDownLatch(files.size)
            MediaScannerConnection.scanFile(this, files.toTypedArray(), null) { _, _ -> latch.countDown() }
            latch.await(4, TimeUnit.SECONDS)
        } catch (_: Exception) {}
    }

    /** يُنهي حالة التحديث دائمًا (إخفاء الشريط + إيقاف الدوران) حتى لا يتعطل الزر */
    private fun finishRefresh() {
        if (!refreshing) return
        refreshing = false
        refreshBar.visibility = View.GONE
        setSpinning(false)
        if (refreshManual) Toast.makeText(this@MainActivity, "تم التحديث  (" + all.size + " فيديو)", Toast.LENGTH_SHORT).show()
    }

    private fun reloadVideos(manual: Boolean = true) {
        if (tab == YT_TAB && manual) {
            ytTab.reload()
            Toast.makeText(this, "تم تحديث صفحة YouTube", Toast.LENGTH_SHORT).show()
            return
        }
        if (refreshing) {
            // إن علقت حالة التحديث أكثر من 8 ثوانٍ نفكّها بدل تجاهل الضغط
            if (System.currentTimeMillis() - refreshStartedAt < 8000) return
            refreshing = false
            refreshBar.visibility = View.GONE
            setSpinning(false)
        }
        refreshing = true
        refreshStartedAt = System.currentTimeMillis()
        refreshManual = manual
        if (manual) {
            shuffleNext = true
            refreshBar.visibility = View.VISIBLE
            setSpinning(true)
        }
        val started = System.currentTimeMillis()
        try {
            pool.execute {
                scanMediaFolders()
                if (manual) {
                    val wait = 700L - (System.currentTimeMillis() - started)
                    if (wait > 0) { try { Thread.sleep(wait) } catch (_: Exception) {} }
                }
                ui.post { loadVideos() }
            }
        } catch (_: Exception) {
            refreshing = false
            refreshBar.visibility = View.GONE
            setSpinning(false)
        }
        // شبكة أمان: إن لم تنتهِ العملية خلال 10 ثوانٍ نُنهي حالة التحديث
        ui.postDelayed({
            if (refreshing && System.currentTimeMillis() - refreshStartedAt >= 9500) finishRefresh()
        }, 10000)
    }

    private fun afterDeleted(v: VideoItem) {
        // إذا كان المحذوف هو المعروض نغلق المشغّل أولاً (قبل حذف موضع المشاهدة)
        if (current?.id == v.id) closePlayer()
        all.removeAll { it.id == v.id }
        store.remove(v.id)
        applyFilter()
    }

    private fun checkPermissionAndLoad() {
        if (Build.VERSION.SDK_INT >= 33) {
            val perm = Manifest.permission.READ_MEDIA_VIDEO
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(perm), 100)
                return
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 100)
                return
            }
        }
        loadVideos()
        requestNotificationPermissionIfNeeded()
    }

    /** إذن الإشعارات (أندرويد 13+): لازم لظهور إشعار التشغيل في الخلفية */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100) {
            loadVideos()
            requestNotificationPermissionIfNeeded()
        }
    }

    /** true = يشمل المجلدات الفرعية داخل المجلد المختار، false = المجلد نفسه فقط */
    private val includeSubfolders = false

    /** شرط الاستعلام: فيديوهات المجلد المختار فقط. إن لم يُختر مجلد بعد تُعرض كل الفيديوهات. */
    @Suppress("DEPRECATION")
    private fun folderSelection(): Pair<String?, Array<String>?> {
        val dir = folderPath.trimEnd('/')
        if (dir.isEmpty()) return Pair("0=1", null)
        val esc = dir.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val col = MediaStore.Video.Media.DATA
        return if (includeSubfolders) {
            Pair("$col LIKE ? ESCAPE '\\'", arrayOf("$esc/%"))
        } else {
            Pair(
                "$col LIKE ? ESCAPE '\\' AND $col NOT LIKE ? ESCAPE '\\'",
                arrayOf("$esc/%", "$esc/%/%")
            )
        }
    }

    private fun videoCollection(): Uri =
        if (Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    @Suppress("DEPRECATION")
    private fun loadVideos() {
        val gen = ++loadGen
        pool.execute {
            val result = ArrayList<VideoItem>()
            try {
                val collection = videoCollection()
                val proj = arrayOf(
                    MediaStore.Video.Media._ID,
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.DURATION,
                    MediaStore.Video.Media.DATA,
                    MediaStore.Video.Media.TITLE
                )
                val sort = MediaStore.Video.Media.DATE_ADDED + " DESC"

                val (selection, args) = folderSelection()
                contentResolver.query(collection, proj, selection, args, sort)?.use { c ->
                    val idIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val tIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val dIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                    val pIdx = c.getColumnIndex(MediaStore.Video.Media.DATA)
                    val mIdx = c.getColumnIndex(MediaStore.Video.Media.TITLE)
                    while (c.moveToNext()) {
                        val id = c.getLong(idIdx)
                        // اسم الملف الحقيقي من المسار، بدون الامتداد
                        val path = if (pIdx >= 0) c.getString(pIdx) else null
                        val rawName = if (!path.isNullOrEmpty()) File(path).name
                                      else (c.getString(tIdx) ?: "فيديو")
                        val fileTitle = rawName.substringBeforeLast('.')
                        // إن كان اسم الملف أرقامًا فقط نستخدم عنوان الفيديو المخزّن (إن وُجد)
                        val numericName = fileTitle.isNotEmpty() && fileTitle.all { ch -> ch.isDigit() || ch == '-' || ch == '_' || ch == ' ' || ch == '.' }
                        val metaTitle = if (mIdx >= 0) c.getString(mIdx)?.trim() else null
                        val title = if (numericName && !metaTitle.isNullOrBlank() && metaTitle != fileTitle) metaTitle else fileTitle
                        val dur = c.getLong(dIdx)
                        val uri = ContentUris.withAppendedId(collection, id)
                        result.add(VideoItem(id, title, dur, uri))
                    }
                }
            } catch (_: Exception) {}
            ui.post {
                // نتيجة قديمة سبقتها نتيجة أحدث: نتجاهلها
                if (gen != loadGen) return@post
                try {
                    // زر التحديث: خلط جديد للترتيب
                    val didShuffle = shuffleNext
                    if (shuffleNext) {
                        shuffleNext = false
                        shuffleRank.clear()
                        result.shuffled().forEachIndexed { i, item -> shuffleRank[item.id] = i }
                    }
                    // يبقى الخلط ثابتًا في التحديثات التلقائية؛ والفيديو الجديد يظهر في الأعلى
                    val ordered: List<VideoItem> =
                        if (shuffleRank.isEmpty()) result else result.sortedBy { shuffleRank[it.id] ?: -1 }
                    // لا نعيد بناء القائمة إن لم يتغير شيء (يمنع الوميض)
                    if (!loadedOnce || ordered != all || didShuffle) {
                        all.clear(); all.addAll(ordered)
                        smart.retain(all.map { it.id }.toHashSet())
                        loadedOnce = true
                        // عند التحديث: دفعات جديدة للسلايدرين (الرئيسية + الشورتس)
                        if (didShuffle) {
                            slider.setVideos(nextSliderBatch(), force = true)
                            shortsSlider.setVideos(nextShortsBatch(), force = true)
                        }
                        applyFilter()
                        if (didShuffle) recycler.scrollToPosition(0)
                    }
                } catch (_: Exception) {
                } finally {
                    finishRefresh()
                }
                try {
                    thumbs.fetchMissing(all.toList()) {
                        imageLoader.memoryCache?.clear()
                        adapter.notifyDataSetChanged()
                        shortsGrid.notifyDataSetChanged()
                    }
                } catch (_: Throwable) {}
                try { restorePendingPlayer() } catch (_: Exception) {}
            }
        }
    }

    private fun restorePendingPlayer() {
        if (pendingOpenId != -1L) {
            val v = all.find { it.id == pendingOpenId }
            pendingOpenId = -1L
            if (v != null) openPlayer(v)
        }
        updateNavForTab()
    }

    private fun buildPlayer() {
        playerRoot = FrameLayout(this)
        playerRoot.setBackgroundColor(Color.BLACK)

        aspectLayout = AspectRatioFrameLayout(this)
        aspectLayout.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        // SurfaceView: عرض مباشر بألوان أصفى ودعم أفضل لـ HDR (لا يدعم فلتر الألوان)
        surfaceView = SurfaceView(this)
        aspectLayout.addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
        textureView = TextureView(this)
        textureView.setLayerType(View.LAYER_TYPE_HARDWARE, cinematicPaint())
        textureView.visibility = View.GONE
        aspectLayout.addView(textureView, FrameLayout.LayoutParams(-1, -1))
        playerRoot.addView(aspectLayout, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

        gestureOverlay = View(this)
        playerRoot.addView(gestureOverlay, FrameLayout.LayoutParams(-1, -1))

        hudText = TextView(this)
        hudText.setTextColor(Color.WHITE); hudText.textSize = 16f; hudText.typeface = fontBold
        hudText.background = GradientDrawable().apply { setColor(Color.parseColor("#CC000000")); cornerRadius = dp(12).toFloat() }
        hudText.setPadding(dp(16), dp(10), dp(16), dp(10))
        hudText.visibility = View.GONE
        playerRoot.addView(hudText, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        controls = LinearLayout(this)
        controls.orientation = LinearLayout.VERTICAL
        controls.gravity = Gravity.CENTER
        controls.setBackgroundColor(Color.TRANSPARENT)

        topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setPadding(dp(12), dp(10), dp(12), dp(10))
        topBar.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor("#CC000000"), Color.TRANSPARENT))

        val backBtn = ImageButton(this)
        backBtn.setImageDrawable(IconDrawable(IconDrawable.BACK, Color.WHITE))
        backBtn.background = null
        backBtn.contentDescription = "رجوع"
        backBtn.setOnClickListener { buzz(it); closePlayer() }
        topBar.addView(backBtn, LinearLayout.LayoutParams(dp(40), dp(40)))

        playerTitle = TextView(this)
        playerTitle.setTextColor(Color.WHITE); playerTitle.textSize = 14f; playerTitle.typeface = fontBold
        playerTitle.isSingleLine = true; playerTitle.ellipsize = android.text.TextUtils.TruncateAt.END
        topBar.addView(playerTitle, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })

        // [ميزة 1] زر فتح القفل لم يعد في شريط العنوان؛ صار زرًا عائمًا في وسط الشاشة (يُضاف بعد controls)

        controls.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        val midSpace = View(this)
        controls.addView(midSpace, LinearLayout.LayoutParams(-1, 0, 1f))

        val midRow = LinearLayout(this)
        midRow.orientation = LinearLayout.HORIZONTAL
        midRow.gravity = Gravity.CENTER

        // زر الفيديو السابق (مثل يوتيوب)
        val prevBtn = ImageButton(this)
        prevBtn.setImageDrawable(SkipDrawable(false, Color.WHITE))
        prevBtn.background = null
        prevBtn.setPadding(dp(10), dp(10), dp(10), dp(10))
        prevBtn.contentDescription = "الفيديو السابق"
        prevBtn.setOnClickListener { buzz(it); playAdjacent(-1) }
        midRow.addView(prevBtn, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })

        val rewind = ImageButton(this)
        rewind.setImageDrawable(GlyphDrawable(Glyphs.REW10, Color.WHITE))
        rewind.background = null
        rewind.setPadding(dp(6), dp(6), dp(6), dp(6))
        rewind.contentDescription = "رجوع 10 ثوانٍ"
        rewind.setOnClickListener { buzz(it); player?.seekBack(); showControls() }
        midRow.addView(rewind, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(30) })

        playPause = ImageView(this)
        playPause.setImageDrawable(pauseDrawable)
        playPause.background = GradientDrawable().apply { setColor(Color.parseColor("#55000000")); shape = GradientDrawable.OVAL }
        playPause.setPadding(dp(14), dp(14), dp(14), dp(14))
        playPause.contentDescription = "تشغيل / إيقاف مؤقت"
        playPause.setOnClickListener { buzz(it); togglePlay() }
        midRow.addView(playPause, LinearLayout.LayoutParams(dp(72), dp(72)))

        val forward = ImageButton(this)
        forward.setImageDrawable(GlyphDrawable(Glyphs.FWD10, Color.WHITE))
        forward.background = null
        forward.setPadding(dp(6), dp(6), dp(6), dp(6))
        forward.contentDescription = "تقديم 10 ثوانٍ"
        forward.setOnClickListener { buzz(it); player?.seekForward(); showControls() }
        midRow.addView(forward, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(30) })

        // زر الفيديو التالي (مثل يوتيوب)
        val nextBtn = ImageButton(this)
        nextBtn.setImageDrawable(SkipDrawable(true, Color.WHITE))
        nextBtn.background = null
        nextBtn.setPadding(dp(10), dp(10), dp(10), dp(10))
        nextBtn.contentDescription = "الفيديو التالي"
        nextBtn.setOnClickListener { buzz(it); playAdjacent(1) }
        midRow.addView(nextBtn, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(12) })

        controls.addView(midRow, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER })

        val midSpace2 = View(this)
        controls.addView(midSpace2, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottomBar = LinearLayout(this)
        bottomBar.orientation = LinearLayout.VERTICAL
        bottomBar.setPadding(dp(12), dp(8), dp(12), dp(12))
        bottomBar.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(Color.parseColor("#CC000000"), Color.TRANSPARENT))

        val timeRow = LinearLayout(this)
        timeRow.orientation = LinearLayout.HORIZONTAL
        timeRow.gravity = Gravity.CENTER_VERTICAL

        timeText = TextView(this)
        timeText.setTextColor(Color.WHITE); timeText.textSize = 12f
        timeRow.addView(timeText, LinearLayout.LayoutParams(-2, -2))

        val sp = View(this)
        timeRow.addView(sp, LinearLayout.LayoutParams(0, 1, 1f))

        speedBtn = TextView(this)
        speedBtn.text = "1x"; speedBtn.setTextColor(Color.WHITE); speedBtn.textSize = 13f
        speedBtn.setPadding(dp(12), dp(4), dp(12), dp(4))
        speedBtn.background = GradientDrawable().apply { setColor(Color.parseColor("#44FFFFFF")); cornerRadius = dp(12).toFloat() }
        speedBtn.setOnClickListener { buzz(it); cycleSpeed() }
        timeRow.addView(speedBtn)

        // ── زر الألوان المشبعة ──
        colorBtn = TextView(this)
        colorBtn.text = "ألوان مشبعة"; colorBtn.textSize = 13f
        colorBtn.setPadding(dp(12), dp(4), dp(12), dp(4))
        colorBtn.setOnClickListener {
            buzz(it)
            prefs.cinematic = !prefs.cinematic
            applySaturation()
            hud(when {
                !prefs.cinematic -> "🎬 الوضع السينمائي: إيقاف"
                currentHdr -> "🎬 السينمائي مُعطّل لفيديو HDR (للحفاظ على ألوانه)"
                else -> "🎬 الوضع السينمائي: تشغيل"
            })
            showControls()
        }
        timeRow.addView(colorBtn, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        applySaturation()

        // ── زر الحدة (أندرويد 13+ فقط) ──
        if (Build.VERSION.SDK_INT >= 33) {
            val sharpBtn = TextView(this)
            sharpBtn.textSize = 13f
            sharpBtn.setTextColor(Color.WHITE)
            sharpBtn.setPadding(dp(16), dp(10), dp(16), dp(10))
            fun style() {
                sharpBtn.text = if (prefs.sharp) "حدة ✓" else "حدة"
                sharpBtn.background = GradientDrawable().apply {
                    setColor(if (prefs.sharp) red else Color.parseColor("#44FFFFFF"))
                    cornerRadius = dp(18).toFloat()
                }
            }
            style()
            sharpBtn.setOnClickListener {
                buzz(it)
                prefs.sharp = !prefs.sharp
                style()
                applySaturation()
                hud(if (currentHdr) "الحدة لا تعمل مع HDR" else if (prefs.sharp) "الحدة: تشغيل" else "الحدة: إيقاف")
                showControls()
            }
            timeRow.addView(sharpBtn, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        }

        // صف الأزرار (منفصل عن صف الوقت حتى لا يضيق العرض)
        val btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.gravity = Gravity.CENTER
        val btnLp = { LinearLayout.LayoutParams(-2, dp(36)).apply { marginStart = dp(4); marginEnd = dp(4) } }

        // ── [ميزة 1] زر القفل ──
        val lockBtn = GlyphButton(this, Glyphs.LOCK)
        lockBtn.contentDescription = "قفل الشاشة"
        lockBtn.setOnClickListener { buzz(it); lockPlayer() }
        btnRow.addView(lockBtn, btnLp())

        // زر اختيار ما يحدث بعد نهاية الفيديو (إيقاف / التالي)
        endModeBtn = GlyphButton(this, endKinds[endMode])
        endModeBtn.contentDescription = "إيقاف أو تشغيل الفيديو التالي تلقائياً"
        endModeBtn.setOnClickListener { buzz(it); cycleEndMode() }
        btnRow.addView(endModeBtn, btnLp())

        // زر مستقل وواضح لتكرار الفيديو الحالي
        repeatBtn = GlyphButton(this, Glyphs.REPEAT1)
        repeatBtn.compact = true
        repeatBtn.highlight = repeatCurrent
        repeatBtn.contentDescription = "تكرار الفيديو الحالي تلقائياً"
        repeatBtn.setOnClickListener {
            buzz(it)
            repeatCurrent = !repeatCurrent
            repeatBtn.highlight = repeatCurrent
            hud(if (repeatCurrent) "🔁 تكرار الفيديو: تشغيل" else "تكرار الفيديو: إيقاف")
            showControls()
        }
        btnRow.addView(repeatBtn, LinearLayout.LayoutParams(dp(30), dp(30)).apply {
            marginStart = dp(3); marginEnd = dp(3)
        })

        // ── [ميزة 3] زر مؤقت النوم ──
        sleepBtn = GlyphButton(this, Glyphs.MOON)
        sleepBtn.contentDescription = "مؤقت النوم"
        sleepBtn.setOnClickListener { buzz(it); showSleepDialog() }
        btnRow.addView(sleepBtn, btnLp())

        commentBadge = GlyphButton(this, Glyphs.CHAT)
        commentBadge.contentDescription = "التعليقات"
        commentBadge.setOnClickListener { buzz(it); toggleComments() }
        btnRow.addView(commentBadge, btnLp())

        // الزر الجديد: الرجوع إلى القائمة الرئيسية (بجانب زر التكبير)
        val homeBtn = ImageButton(this)
        homeBtn.setImageDrawable(IconDrawable(IconDrawable.HOME, Color.WHITE))
        homeBtn.background = null
        homeBtn.contentDescription = "الرئيسية"
        homeBtn.setOnClickListener { buzz(it); closePlayer(); openSection(0) }
        btnRow.addView(homeBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(4); marginEnd = dp(4) })

        fsBtn = ImageButton(this)
        fsBtn.setImageDrawable(IconDrawable(IconDrawable.EXPAND, Color.WHITE))
        fsBtn.background = null
        fsBtn.contentDescription = "ملء الشاشة"
        fsBtn.setOnClickListener { buzz(it); setFullscreen(!fullscreen) }
        btnRow.addView(fsBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(4); marginEnd = dp(4) })

        // زر حذف الفيديو الحالي (يختفي مع بقية الأزرار وعند القفل)
        addPlayerDeleteButton(this, btnRow) { confirmDeleteCurrent() }

        bottomBar.addView(timeRow)
        bottomBar.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        seekBar = SeekBar(this)
        seekBar.max = 1000
        seekBar.progressTintList = android.content.res.ColorStateList.valueOf(red)
        seekBar.thumbTintList = android.content.res.ColorStateList.valueOf(red)
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val d = player?.duration ?: 0L
                    timeText.text = fmt(progress.toLong()) + " / " + fmt(if (d > 0L) d else 0L)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { userSeeking = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                userSeeking = false
                player?.seekTo((sb?.progress ?: 0).toLong())
            }
        })
        bottomBar.addView(seekBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        controls.addView(bottomBar, LinearLayout.LayoutParams(-1, -2))

        playerRoot.addView(controls, FrameLayout.LayoutParams(-1, -1))

        // ── [ميزة 1] زر فتح القفل العائم (يظهر فقط أثناء القفل) ──
        unlockBtn = ImageButton(this)
        unlockBtn.setImageDrawable(IconDrawable(IconDrawable.UNLOCK, Color.WHITE))
        unlockBtn.background = GradientDrawable().apply {
            setColor(Color.parseColor("#88000000")); shape = GradientDrawable.OVAL
        }
        unlockBtn.visibility = View.GONE
        unlockBtn.contentDescription = "فتح القفل"
        unlockBtn.setOnClickListener { buzz(it); unlockPlayer() }
        playerRoot.addView(unlockBtn, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))

        commentsPanel = LinearLayout(this)
        commentsPanel.orientation = LinearLayout.VERTICAL
        commentsPanel.setBackgroundColor(Color.parseColor("#F0121212"))
        commentsPanel.visibility = View.GONE

        val cHead = LinearLayout(this)
        cHead.orientation = LinearLayout.HORIZONTAL
        cHead.gravity = Gravity.CENTER_VERTICAL
        cHead.setPadding(dp(14), dp(12), dp(14), dp(12))

        commentsTitle = TextView(this)
        commentsTitle.text = "التعليقات"; commentsTitle.setTextColor(Color.WHITE); commentsTitle.textSize = 16f; commentsTitle.typeface = fontBold
        cHead.addView(commentsTitle, LinearLayout.LayoutParams(0, -2, 1f))

        val closeC = ImageButton(this)
        closeC.setImageDrawable(IconDrawable(IconDrawable.BACK, Color.WHITE))
        closeC.background = null
        closeC.contentDescription = "إغلاق التعليقات"
        closeC.setOnClickListener { hideComments() }
        cHead.addView(closeC, LinearLayout.LayoutParams(dp(40), dp(40)))

        commentsPanel.addView(cHead)

        val cScroll = ScrollView(this)
        commentsList = LinearLayout(this)
        commentsList.orientation = LinearLayout.VERTICAL
        cScroll.addView(commentsList)
        commentsPanel.addView(cScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        playerRoot.addView(commentsPanel, FrameLayout.LayoutParams(dp(320), -1, Gravity.END))

        setupGestures()
        zoomHelper = ZoomHelper(this, aspectLayout)
    }

    // الزوم يعمل فقط والمشغّل ظاهر وغير مقفل والتعليقات مغلقة
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val zoom = zoomHelper
        if (zoom == null || playerRoot.visibility != View.VISIBLE || locked || commentsOpen) {
            return super.dispatchTouchEvent(ev)
        }
        return zoom.dispatch(ev) { super.dispatchTouchEvent(it) }
    }

    private var glowAnim: ValueAnimator? = null

    /** ألوان الوضع السينمائي: تشبّع + تباين + دفء خفيف + سطوع بسيط (بدون أي مكتبة إضافية) */
    private fun cinematicPaint(): Paint {
        val matrix = ColorMatrix().apply { setSaturation(1.03f) }
        val c = 1.12f
        val shift = (1f - c) * 128f + 5f
        matrix.postConcat(ColorMatrix(floatArrayOf(
            c * 1.04f, 0f, 0f, 0f, shift,
            0f, c, 0f, 0f, shift,
            0f, 0f, c * 0.96f, 0f, shift,
            0f, 0f, 0f, 1f, 0f
        )))
        return Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
    }

    /** يربط المشغّل بسطح العرض المناسب: العادي للجودة الأصلية وHDR، والآخر للسينمائي */
    @androidx.annotation.RequiresApi(33)
    private fun sharpenEffect(): RenderEffect {
        val shader = RuntimeShader("""
            uniform shader img;
            half4 main(float2 p) {
                half4 c = img.eval(p);
                half3 n = img.eval(p + float2(1.5, 0.0)).rgb
                        + img.eval(p - float2(1.5, 0.0)).rgb
                        + img.eval(p + float2(0.0, 1.5)).rgb
                        + img.eval(p - float2(0.0, 1.5)).rgb;
                half3 s = c.rgb + (c.rgb * 4.0 - n) * 0.25;
                return half4(clamp(s, 0.0, 1.0), c.a);
            }
        """)
        return RenderEffect.createRuntimeShaderEffect(shader, "img")
    }

    private fun attachVideoOutput() {
        val cine = prefs.cinematic && !currentHdr
        val sharp = prefs.sharp && !currentHdr && Build.VERSION.SDK_INT >= 33
        val useTexture = cine || sharp
        textureView.setLayerType(View.LAYER_TYPE_HARDWARE, if (cine) cinematicPaint() else null)
        if (Build.VERSION.SDK_INT >= 33) {
            textureView.setRenderEffect(if (sharp) sharpenEffect() else null)
        }
        textureView.visibility = if (useTexture) View.VISIBLE else View.GONE
        surfaceView.visibility = if (useTexture) View.GONE else View.VISIBLE
        val p = player ?: return
        try {
            if (useTexture) p.setVideoTextureView(textureView) else p.setVideoSurfaceView(surfaceView)
            // إعادة رسم الإطار الحالي إن كان الفيديو متوقفًا مؤقتًا
            if (prepared && !p.isPlaying) p.seekTo(p.currentPosition)
        } catch (_: Exception) {}
    }

    /** يطبّق/يزيل الوضع السينمائي. يُعطَّل تلقائياً لفيديو HDR حتى لا تتغير ألوانه. */
    private fun applySaturation() {
        attachVideoOutput()
        styleCinemaButton(prefs.cinematic && !currentHdr)
    }

    /** زر متوهّج بلون ذهبي ينبض عند تفعيل الوضع، ورمادي شفاف عند إيقافه */
    private fun styleCinemaButton(on: Boolean) {
        glowAnim?.cancel()
        glowAnim = null

        fun pill(color: String) = GradientDrawable().apply {
            setColor(Color.parseColor(color))
            cornerRadius = dp(18).toFloat()
        }

        colorBtn.text = if (on) "🎬 سينمائي ✓" else "🎬 سينمائي"
        colorBtn.setTextColor(if (on) Color.BLACK else Color.WHITE)

        // هالة من ثلاث طبقات شفافة حول الزر
        val halo = arrayOf(
            pill(if (on) "#33FFC107" else "#00000000"),
            pill(if (on) "#55FFC107" else "#00000000"),
            pill(if (on) "#88FFC107" else "#00000000")
        )
        val core = pill(if (on) "#FFFFC107" else "#44FFFFFF")
        val bg = android.graphics.drawable.LayerDrawable(arrayOf(halo[0], halo[1], halo[2], core))
        for (i in 1..3) bg.setLayerInset(i, dp(2 * i), dp(2 * i), dp(2 * i), dp(2 * i))
        colorBtn.background = bg
        colorBtn.setPadding(dp(16), dp(10), dp(16), dp(10))

        if (on) {
            // بضع نبضات ثم يثبت التوهّج (لا يستهلك البطارية)
            glowAnim = ValueAnimator.ofInt(255, 60, 255).apply {
                duration = 900L
                repeatCount = 3
                addUpdateListener { a ->
                    val alpha = a.animatedValue as Int
                    halo.forEach { it.alpha = alpha }
                }
                start()
            }
        }
    }

    private fun setupGestures() {
        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (controls.visibility == View.VISIBLE && controls.alpha > 0f) hideControls() else showControls()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val w = gestureOverlay.width
                if (e.x < w / 3f) {
                    player?.seekBack(); hud("⏪ 10 ثوانٍ")
                } else if (e.x > 2 * w / 3f) {
                    player?.seekForward(); hud("⏩ 10 ثوانٍ")
                } else {
                    togglePlay()
                }
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (e1 == null) return false
                val w = gestureOverlay.width.toFloat()
                val h = gestureOverlay.height.toFloat()
                if (w <= 0f || h <= 0f) return false

                if (gestureMode == 0) {
                    val ddx = Math.abs(e2.x - e1.x)
                    val ddy = Math.abs(e2.y - e1.y)
                    gestureMode = if (ddx > ddy) 2 else 1
                    // Shorts: السحب العمودي في وسط الشاشة ينقل بين الفيديوهات
                    // (الحافتان تبقيان للسطوع والصوت)
                    val isShortNow = current?.let { isShort(it) } == true
                    if (gestureMode == 1 && isShortNow && zoomHelper?.isZoomed != true && e1.x > w * 0.15f && e1.x < w * 0.85f) gestureMode = 3
                }

                if (gestureMode == 3) {
                    // الفيديو يتحرك مع الإصبع
                    aspectLayout.translationY = e2.y - e1.y
                    return true
                }

                if (gestureMode == 1) {
                    if (e1.x < w / 2f) {
                        val lp = window.attributes
                        val cur = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                        // أقل سطوع 1% (كان 5%)
                        val nb = (cur + dy / h).coerceIn(0.01f, 1f)
                        lp.screenBrightness = nb
                        window.attributes = lp
                        hud("🔆 السطوع " + Math.round(nb * 100) + "%")
                    } else {
                        val cur = player?.volume ?: 1f
                        val nv = (cur + dy / h).coerceIn(0f, 1f)
                        player?.volume = nv
                        hud("🔊 الصوت " + (nv * 100).toInt() + "%")
                    }
                } else if (gestureMode == 2) {
                    val p = player ?: return false
                    val dur = p.duration
                    if (dur != C.TIME_UNSET && dur > 0L) {
                        val delta = (dx / w * 60000f).toLong()
                        val np = (p.currentPosition - delta).coerceIn(0L, dur)
                        p.seekTo(np)
                        hud(fmt(np) + " / " + fmt(dur))
                    }
                }
                return true
            }

            override fun onDown(e: MotionEvent): Boolean = true
        })

        // [ميزة 1] أثناء القفل: نبتلع كل اللمسات ونُظهر زر الفتح فقط
        gestureOverlay.setOnTouchListener { v, e ->
            if (locked) {
                if (e.action == MotionEvent.ACTION_UP) showUnlockBtn()
                return@setOnTouchListener true
            }
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { gestureMode = 0; v.performClick() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (gestureMode == 3) finishShortSwipe(e.action == MotionEvent.ACTION_UP)
                    gestureMode = 0; ui.postDelayed(hideHud, 800)
                }
            }
            gestures.onTouchEvent(e)
        }
    }

    /** عند رفع الإصبع: سحب كافٍ للأعلى = التالي، للأسفل = السابق، وإلا يرجع الفيديو لمكانه */
    private fun finishShortSwipe(released: Boolean) {
        val h = gestureOverlay.height.toFloat()
        val moved = aspectLayout.translationY
        val step = if (moved < 0f) 1 else -1
        val c = current
        val list = playlist()
        val i = list.indexOfFirst { it.id == c?.id }
        val canMove = released && i != -1 && i + step in list.indices && Math.abs(moved) > h * 0.12f
        if (!canMove) {
            aspectLayout.animate().translationY(0f).setDuration(180).start()
            return
        }
        aspectLayout.animate().translationY(if (step > 0) -h else h).setDuration(160).withEndAction {
            // إن أُغلق المشغّل أو تغيّر الفيديو أثناء الحركة فلا ننتقل
            if (playerRoot.visibility == View.VISIBLE && current?.id == c?.id) {
                playAdjacent(step)
                // الفيديو الجديد يدخل من الجهة المقابلة
                aspectLayout.translationY = if (step > 0) h else -h
                aspectLayout.animate().translationY(0f).setDuration(200).start()
            } else {
                aspectLayout.translationY = 0f
            }
        }.start()
    }

    private fun hud(msg: String) {
        hudText.text = msg; hudText.visibility = View.VISIBLE
        ui.removeCallbacks(hideHud); ui.postDelayed(hideHud, 1200)
    }

    /** يُظهر عناصر التحكم وبيانات الفيديو (يلغي أي حركة إخفاء جارية حتى لا تبقى مخفية) */
    private fun showControls() {
        if (locked) return   // [ميزة 1] لا تظهر الأزرار أثناء القفل
        controls.animate().cancel()
        controls.visibility = View.VISIBLE
        controls.animate().alpha(1f).setDuration(150).start()
        ui.removeCallbacks(hideControlsRunnable)
        ui.postDelayed(hideControlsRunnable, 3500)
    }

    private val hideControlsRunnable = Runnable {
        if (!commentsOpen && player?.isPlaying == true) hideControls()
    }

    private fun hideControls() {
        controls.animate().cancel()
        controls.animate().alpha(0f).setDuration(200)
            .withEndAction { if (controls.alpha == 0f) controls.visibility = View.INVISIBLE }
            .start()
    }

    private fun showUnlockBtn() {
        unlockBtn.visibility = View.VISIBLE
        ui.removeCallbacks(hideUnlock)
        ui.postDelayed(hideUnlock, 2500)
    }

    // ───────────── [ميزة 1] القفل ─────────────

    private fun lockPlayer() {
        locked = true
        commentsOpen = false
        commentsPanel.visibility = View.GONE
        ui.removeCallbacks(hideControlsRunnable)
        controls.animate().cancel()
        controls.alpha = 0f
        controls.visibility = View.INVISIBLE
        hud("🔒 الشاشة مقفلة، المس الشاشة لإظهار زر الفتح")
        showUnlockBtn()
    }

    private fun unlockPlayer() {
        locked = false
        ui.removeCallbacks(hideUnlock)
        unlockBtn.visibility = View.GONE
        gestureOverlay.visibility = View.VISIBLE
        showControls()
    }

    // ───────────── [ميزة 2] وضع نهاية الفيديو ─────────────

    private fun cycleEndMode() {
        endMode = if (endMode == 1) 0 else 1
        endModeBtn.kind = endKinds[endMode]
        hud(if (endMode == 1) "⏭ تشغيل التالي تلقائياً" else "⏹ إيقاف بعد الانتهاء")
        showControls()
    }

    // ───────────── [ميزة 3] مؤقت النوم ─────────────

    private fun showSleepDialog() {
        val labels = arrayOf("إيقاف المؤقت", "15 دقيقة", "30 دقيقة", "45 دقيقة", "60 دقيقة", "90 دقيقة")
        val mins = intArrayOf(0, 15, 30, 45, 60, 90)
        AlertDialog.Builder(this)
            .setTitle("مؤقت النوم")
            .setItems(labels) { _, i -> setSleepTimer(mins[i]) }
            .show()
    }

    private fun setSleepTimer(min: Int) {
        sleepRunnable?.let { ui.removeCallbacks(it) }
        sleepRunnable = null
        sleepBtn.label = ""; sleepBtn.highlight = false
        if (min == 0) { hud("تم إيقاف المؤقت"); return }
        val r = Runnable {
            player?.pause()
            sleepRunnable = null
            sleepBtn.label = ""; sleepBtn.highlight = false
            Toast.makeText(this, "تم إيقاف الفيديو بمؤقت النوم", Toast.LENGTH_LONG).show()
        }
        sleepRunnable = r
        ui.postDelayed(r, min * 60_000L)
        sleepBtn.label = "${min}د"; sleepBtn.highlight = true
        hud("سيتوقف الفيديو بعد $min دقيقة")
    }

    /** أيقونات واضحة مرسومة بالكود على شبكة 24×24 (لا تعتمد على الإيموجي ولا ملفات صور) */
    private object Glyphs {
        const val LOCK = 0
        const val STOP = 1
        const val NEXT = 2
        const val REPEAT1 = 3
        const val MOON = 4
        const val CHAT = 5
        const val REW10 = 6
        const val FWD10 = 7

        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 2.2f
        }
        private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
        }
        private val rect = RectF()

        private fun tri(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
            val p = Path(); p.moveTo(x1, y1); p.lineTo(x2, y2); p.lineTo(x3, y3); p.close()
            c.drawPath(p, fillP)
        }

        fun draw(c: Canvas, kind: Int, tint: Int, left: Float, top: Float, size: Float) {
            fillP.color = tint; strokeP.color = tint; textP.color = tint
            c.save()
            c.translate(left, top)
            val k = size / 24f
            c.scale(k, k)
            when (kind) {
                LOCK -> {
                    rect.set(5f, 11f, 19f, 21.5f); c.drawRoundRect(rect, 2.2f, 2.2f, fillP)
                    val p = Path()
                    p.moveTo(8f, 11f); p.lineTo(8f, 8f); p.cubicTo(8f, 1.5f, 16f, 1.5f, 16f, 8f); p.lineTo(16f, 11f)
                    c.drawPath(p, strokeP)
                    fillP.color = Color.parseColor("#FF1B1B1B")
                    c.drawCircle(12f, 15.2f, 1.7f, fillP)
                    rect.set(11.2f, 15.5f, 12.8f, 18.5f); c.drawRect(rect, fillP)
                }
                STOP -> { rect.set(6f, 6f, 18f, 18f); c.drawRoundRect(rect, 2f, 2f, fillP) }
                NEXT -> {
                    tri(c, 5.5f, 5.5f, 16f, 12f, 5.5f, 18.5f)
                    rect.set(17.2f, 5.5f, 19.8f, 18.5f); c.drawRoundRect(rect, 1f, 1f, fillP)
                }
                REPEAT1 -> {
                    val top1 = Path()
                    top1.moveTo(7f, 12f); top1.lineTo(7f, 9.5f); top1.quadTo(7f, 7f, 9.5f, 7f); top1.lineTo(16.5f, 7f)
                    c.drawPath(top1, strokeP)
                    tri(c, 16f, 4.3f, 20.5f, 7f, 16f, 9.7f)
                    val bot = Path()
                    bot.moveTo(17f, 12f); bot.lineTo(17f, 14.5f); bot.quadTo(17f, 17f, 14.5f, 17f); bot.lineTo(7.5f, 17f)
                    c.drawPath(bot, strokeP)
                    tri(c, 8f, 14.3f, 3.5f, 17f, 8f, 19.7f)
                    textP.textSize = 8f
                    c.drawText("1", 12f, 14.8f, textP)
                }
                MOON -> {
                    val a = Path(); a.addCircle(12f, 12f, 8.5f, Path.Direction.CW)
                    val b = Path(); b.addCircle(16.5f, 8.5f, 7.2f, Path.Direction.CW)
                    a.op(b, Path.Op.DIFFERENCE)
                    c.drawPath(a, fillP)
                }
                CHAT -> {
                    val p = Path()
                    p.moveTo(6f, 4f); p.lineTo(18f, 4f); p.quadTo(21f, 4f, 21f, 7f); p.lineTo(21f, 13f)
                    p.quadTo(21f, 16f, 18f, 16f); p.lineTo(11f, 16f); p.lineTo(7f, 20f); p.lineTo(7f, 16f)
                    p.lineTo(6f, 16f); p.quadTo(3f, 16f, 3f, 13f); p.lineTo(3f, 7f); p.quadTo(3f, 4f, 6f, 4f); p.close()
                    c.drawPath(p, strokeP)
                    c.drawCircle(8f, 10f, 1.3f, fillP); c.drawCircle(12f, 10f, 1.3f, fillP); c.drawCircle(16f, 10f, 1.3f, fillP)
                }
                REW10, FWD10 -> {
                    val mirror = kind == REW10
                    if (mirror) { c.save(); c.scale(-1f, 1f, 12f, 12f) }
                    rect.set(4f, 5f, 20f, 21f)
                    c.drawArc(rect, -40f, 300f, false, strokeP)
                    val ang = Math.toRadians(-100.0)
                    val px = 12f + 8f * Math.cos(ang).toFloat()
                    val py = 13f + 8f * Math.sin(ang).toFloat()
                    val dx = (-Math.sin(ang)).toFloat(); val dy = Math.cos(ang).toFloat()
                    val nx = -dy; val ny = dx
                    tri(c, px + dx * 3.4f, py + dy * 3.4f,
                        px - dx * 1.2f + nx * 3.2f, py - dy * 1.2f + ny * 3.2f,
                        px - dx * 1.2f - nx * 3.2f, py - dy * 1.2f - ny * 3.2f)
                    if (mirror) c.restore()
                    textP.textSize = 8.2f
                    c.drawText("10", 12f, 16f, textP)
                }
            }
            c.restore()
        }
    }

    private class GlyphDrawable(private val kind: Int, private val tint: Int) : Drawable() {
        override fun draw(c: Canvas) {
            val b = bounds
            val sz = minOf(b.width(), b.height()).toFloat()
            Glyphs.draw(c, kind, tint, b.left + (b.width() - sz) / 2f, b.top + (b.height() - sz) / 2f, sz)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Suppress("DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** زر أيقونة صغير بخلفية مدوّرة، مع نص اختياري بجانبها (دقائق المؤقت / عدد التعليقات) */
    private class GlyphButton(ctx: Context, kind: Int) : View(ctx) {
        var kind: Int = kind
            set(v) { field = v; invalidate() }
        var label: String = ""
            set(v) { field = v; requestLayout(); invalidate() }
        var highlight: Boolean = false
            set(v) { field = v; invalidate() }
        // نمط مدمج للأزرار الصغيرة؛ يُستخدم لزر تكرار الفيديو.
        var compact: Boolean = false
            set(v) { field = v; requestLayout(); invalidate() }
        private val d = resources.displayMetrics.density
        private val bgP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.3f * d
        }
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 12f * d; typeface = Typeface.DEFAULT_BOLD
        }
        init { isClickable = true; isFocusable = true }

        private fun textW(): Float = if (label.isEmpty()) 0f else tp.measureText(label) + 4f * d

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val wanted = if (compact) (30f * d).toInt() else (22f * d + textW() + 18f * d).toInt()
            val wantedHeight = if (compact) (30f * d).toInt() else (36f * d).toInt()
            setMeasuredDimension(resolveSize(wanted, wSpec), resolveSize(wantedHeight, hSpec))
        }

        override fun onDraw(c: Canvas) {
            if (compact) {
                bgP.color = if (highlight) Color.parseColor("#FF00BFA6") else Color.parseColor("#663B82F6")
                borderP.color = if (highlight) Color.parseColor("#FF8BFFE8") else Color.parseColor("#8893C5FD")
                val r = 10f * d
                c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, bgP)
                c.drawRoundRect(0.7f * d, 0.7f * d, width - 0.7f * d, height - 0.7f * d, r, r, borderP)
            } else {
                bgP.color = if (highlight) Color.parseColor("#CCE62117") else Color.parseColor("#55FFFFFF")
                c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 12f * d, 12f * d, bgP)
            }
            val icon = (if (compact) 18f else 22f) * d
            val x = (width - (icon + textW())) / 2f
            Glyphs.draw(c, kind, Color.WHITE, x, (height - icon) / 2f, icon)
            if (label.isNotEmpty()) {
                c.drawText(label, x + icon + 4f * d, height / 2f - (tp.ascent() + tp.descent()) / 2f, tp)
            }
        }
    }

    /** أيقونة السابق/التالي: مثلث + شريط (مرسومة بالكود، لا تحتاج ملفات صور) */
    private class SkipDrawable(private val next: Boolean, tint: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint; style = Paint.Style.FILL }
        override fun draw(c: Canvas) {
            val b = bounds
            val w = b.width().toFloat(); val h = b.height().toFloat()
            val l = b.left + w * 0.2f; val r = b.left + w * 0.8f
            val t = b.top + h * 0.22f; val bt = b.top + h * 0.78f
            val barW = w * 0.1f
            val mid = (t + bt) / 2f
            val tri = Path()
            if (next) {
                tri.moveTo(l, t); tri.lineTo(r - barW * 1.6f, mid); tri.lineTo(l, bt); tri.close()
                c.drawPath(tri, paint)
                c.drawRect(r - barW, t, r, bt, paint)
            } else {
                tri.moveTo(r, t); tri.lineTo(l + barW * 1.6f, mid); tri.lineTo(r, bt); tri.close()
                c.drawPath(tri, paint)
                c.drawRect(l, t, l + barW, bt, paint)
            }
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
        @Suppress("DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /** القائمة التي يُتنقَّل فيها: القائمة المعروضة حاليًا، وإلا كل الفيديوهات (مثلًا عند الفتح من تبويب YouTube) */
    private fun playlist(): List<VideoItem> {
        val c = current ?: return emptyList()
        val list = if (shown.any { it.id == c.id }) shown else all
        // داخل Shorts نتنقل بين الشورتس فقط
        return if (isShort(c)) list.filter { isShort(it) } else list
    }

    /** step = 1 للتالي، -1 للسابق */
    private fun playAdjacent(step: Int) {
        val c = current ?: return
        val list = playlist()
        val i = list.indexOfFirst { it.id == c.id }
        if (i == -1) return
        val n = i + step
        if (n < 0 || n >= list.size) {
            hud(if (step > 0) "لا يوجد فيديو تالٍ" else "لا يوجد فيديو سابق")
            showControls()
            return
        }
        val p = player
        if (p != null && prepared) saveProgress(p, c)
        openPlayer(list[n])
    }

    private fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) { p.pause(); playPause.setImageDrawable(playDrawable) }
        else { p.play(); playPause.setImageDrawable(pauseDrawable) }
        showControls()
    }

    private fun cycleSpeed() {
        speedIdx = (speedIdx + 1) % speeds.size
        val sp = speeds[speedIdx]
        player?.setPlaybackSpeed(sp)
        speedBtn.text = if (sp == sp.toInt().toFloat()) "${sp.toInt()}x" else "${sp}x"
        showControls()
    }

    private fun setCutoutMode(always: Boolean) {
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                if (always && Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
    }

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (on) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            WindowCompat.setDecorFitsSystemWindows(window, false)
            setCutoutMode(true)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            // FIT يُبقي كامل الصورة ظاهرة (ومعها الترجمة المدمجة أسفل الفيديو) بدل قصّ الأطراف
            aspectLayout.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            // شريط العنوان يبقى ظاهرًا (اسم الفيديو + "تمت المشاهدة") مع هامش بعيد عن النوتش
            topBar.visibility = View.VISIBLE
            topBar.setPadding(dp(48), dp(10), dp(48), dp(10))
            fsBtn.setImageDrawable(IconDrawable(IconDrawable.COMPRESS, Color.WHITE))
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            controller.show(WindowInsetsCompat.Type.systemBars())
            WindowCompat.setDecorFitsSystemWindows(window, true)
            setCutoutMode(false)
            aspectLayout.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            topBar.visibility = View.VISIBLE
            topBar.setPadding(dp(12), dp(10), dp(12), dp(10))
            fsBtn.setImageDrawable(IconDrawable(IconDrawable.EXPAND, Color.WHITE))
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && fullscreen) {
            WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    // ───────────── التشغيل في الخلفية (الشاشة مطفأة) ─────────────

    private fun startPlaybackService(title: String) {
        try {
            val i = Intent(this, PlaybackService::class.java).putExtra("title", title)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (_: Exception) {}
    }

    private fun stopPlaybackService() {
        try { stopService(Intent(this, PlaybackService::class.java)) } catch (_: Exception) {}
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun openPlayer(v: VideoItem) {
        zoomHelper?.reset()
        current = v
        suggest.commit(query)
        playerTitle.text = titleFor(v)
        commentsOpen = false
        commentsPanel.visibility = View.GONE
        commentsList.removeAllViews()
        commentsCount = 0
        expandedCommentIds.clear()
        commentBadge.label = ""

        playerRoot.visibility = View.VISIBLE
        controls.animate().cancel()
        controls.visibility = View.VISIBLE
        controls.alpha = 1f
        playPause.setImageDrawable(pauseDrawable)
        speedIdx = 2; speedBtn.text = "1x"

        // 4K: بلا حدود على الدقة/البت ريت + فك ترميز بديل إذا فشل الأساسي
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        val selector = DefaultTrackSelector(this).apply {
            setParameters(
                buildUponParameters()
                    .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
                    .setMaxVideoBitrate(Int.MAX_VALUE)
                    .setExceedVideoConstraintsIfNecessary(true)
                    .setExceedRendererCapabilitiesIfNecessary(true)
            )
        }

        val p = player ?: ExoPlayer.Builder(this, renderers)
            .setTrackSelector(selector)
            .setSeekBackIncrementMs(10_000L)
            .setSeekForwardIncrementMs(10_000L)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .also { player = it }

        prepared = false
        currentHdr = false
        applySaturation()
        p.removeListener(playerListener)
        p.addListener(playerListener)
        p.setPlaybackSpeed(1f)
        p.clearMediaItems()
        p.setMediaItem(MediaItem.fromUri(v.uri))

        val savedPos = store.getPosition(v.id)
        p.prepare()
        p.playWhenReady = true
        if (savedPos > 0L) {
            p.seekTo(savedPos)
        }

        startPlaybackService(v.title)

        showControls()
        if (pendingRestoreComments) {
            pendingRestoreComments = false
            commentsOpen = true
            commentsPanel.visibility = View.VISIBLE
            fetchComments(v)
        }
    }

    private fun closePlayer() {
        zoomHelper?.reset()
        val p = player
        val c = current
        if (p != null && c != null && prepared) saveProgress(p, c)
        playerRoot.visibility = View.GONE
        // إعادة وضع الألوان الافتراضي حتى لا يبقى HDR مفعّلاً في قوائم التطبيق
        if (Build.VERSION.SDK_INT >= 26) window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        playerRoot.keepScreenOn = false
        if (fullscreen) setFullscreen(false)
        p?.stop()
        p?.clearMediaItems()
        prepared = false
        current = null
        commentsPanel.visibility = View.GONE
        commentsOpen = false
        // [ميزة 1] إلغاء القفل  [ميزة 3] إلغاء مؤقت النوم
        locked = false
        unlockBtn.visibility = View.GONE
        setSleepTimer(0)
        stopPlaybackService()
        // مسح نص البحث بعد اختيار الفيديو (عند الرجوع تظهر الخانة فارغة)
        hideResultsPanel()
        searchBox.setText("")
        searchBox.clearFocus()
        applyFilter()
    }

    private fun toggleComments() {
        if (commentsOpen) hideComments() else showComments()
    }

    private fun showComments() {
        commentsOpen = true
        commentsPanel.visibility = View.VISIBLE
        val v = current ?: return
        fetchComments(v)
    }

    private fun hideComments() {
        commentsOpen = false
        commentsPanel.visibility = View.GONE
    }

    private fun fetchComments(v: VideoItem) {
        commentsList.removeAllViews()
        val loading = TextView(this)
        loading.text = "جارٍ تحميل التعليقات..."; loading.setTextColor(gray); loading.textSize = 14f
        loading.setPadding(dp(16), dp(16), dp(16), dp(16))
        commentsList.addView(loading)

        val title = v.title
        pool.execute {
            try {
                val url = "https://www.youtube.com/results?search_query=" + Uri.encode(title)
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                val html = conn.inputStream.bufferedReader().readText()
                conn.disconnect()

                val videoIdMatch = Regex("\"videoId\":\"([a-zA-Z0-9_-]{11})\"").find(html)
                if (videoIdMatch == null) {
                    ui.post { showCommentsError("لم يتم العثور على الفيديو") }
                    return@execute
                }
                val videoId = videoIdMatch.groupValues[1]
                loadRealComments(videoId)
            } catch (e: Throwable) {
                ui.post { showCommentsError("تعذّر تحميل التعليقات: ${e.message}") }
            }
        }
    }

    private fun showCommentsError(msg: String) {
        commentsList.removeAllViews()
        val tv = TextView(this)
        tv.text = msg; tv.setTextColor(gray); tv.textSize = 14f
        tv.setPadding(dp(16), dp(16), dp(16), dp(16))
        commentsList.addView(tv)
    }

    // تُنفَّذ على خيط خلفي (فيها طلب شبكة)
    private fun loadRealComments(videoId: String) {
        try {
            val videoUrl = "https://www.youtube.com/watch?v=$videoId"
            val ci = CommentsInfo.getInfo(ServiceList.YouTube, videoUrl)
            val items = ci.relatedItems
            val count = ci.commentsCount
            ui.post {
                commentsCount = count
                commentBadge.label = if (count > 0) "$count" else ""
                commentsTitle.text = "التعليقات ($count)"
                commentsList.removeAllViews()
                if (items.isEmpty()) {
                    showCommentsError("لا توجد تعليقات")
                } else {
                    for (item in items) {
                        addCommentView(item)
                    }
                }
            }
        } catch (e: Throwable) {
            ui.post { showCommentsError("تعذّر تحميل التعليقات: ${e.message}") }
        }
    }

    private fun addCommentView(item: CommentsInfoItem) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.setPadding(dp(14), dp(8), dp(14), dp(8))

        val author = TextView(this)
        author.text = item.uploaderName ?: "مجهول"
        author.setTextColor(red); author.textSize = 13f; author.typeface = fontBold
        row.addView(author)

        val comment = TextView(this)
        comment.text = item.commentText?.content ?: ""
        comment.setTextColor(Color.WHITE); comment.textSize = 13f
        comment.setPadding(0, dp(4), 0, dp(4))
        row.addView(comment)

        val likes = TextView(this)
        likes.text = "👍 ${item.likeCount}"
        likes.setTextColor(gray); likes.textSize = 11f
        row.addView(likes)

        commentsList.addView(row)

        val divider = View(this)
        divider.setBackgroundColor(Color.parseColor("#2A2A2A"))
        commentsList.addView(divider, LinearLayout.LayoutParams(-1, dp(1)))
    }

    override fun onPause() {
        super.onPause()
        val p = player; val c = current
        if (p != null && c != null && prepared) saveProgress(p, c)
        // لا نوقف التشغيل هنا: الخدمة الأمامية تُبقيه يعمل والشاشة مطفأة.
        // نافذة PiP فقط عند الخروج من التطبيق والشاشة مضيئة (وليس عند القفل).
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (p != null && p.isPlaying && playerRoot.visibility == View.VISIBLE &&
            pm.isInteractive && Build.VERSION.SDK_INT >= 26) {
            try {
                enterPictureInPictureMode(PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9)).build())
            } catch (_: Exception) {}
        }
    }

    override fun onResume() {
        super.onResume()
        // السطح يُدمَّر عند إطفاء الشاشة، فنعيد ربطه لتعود الصورة
        if (playerRoot.visibility == View.VISIBLE) {
            attachVideoOutput()
        }
        // لا تحديث تلقائي عند العودة للتطبيق ولا عند تغيّر ملفات الجهاز:
        // القائمة تتحدّث فقط بزر التحديث أو بالسحب للأسفل
        firstResume = false
        skipResumeReload = false
    }

    override fun onStop() {
        super.onStop()
        // أُزيل player?.pause() ليستمر الصوت عند إغلاق الشاشة
    }

    override fun onDestroy() {
        super.onDestroy()
        thumbs.stop()
        glowAnim?.cancel()
        ui.removeCallbacks(searchRunnable)
        if (::suggest.isInitialized) suggest.dismiss()
        ui.removeCallbacks(dlTicker)
        ui.removeCallbacks(ticker)
        sleepRunnable?.let { ui.removeCallbacks(it) }   // [ميزة 3]
        pool.shutdown()
        player?.release()
        player = null
        stopPlaybackService()
        ytTab.onDestroy()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            controls.visibility = View.GONE
            commentsPanel.visibility = View.GONE
        } else {
            controls.visibility = View.VISIBLE
            controls.alpha = 1f
        }
    }

    private fun treeToPath(uri: Uri): String? {
        if (Build.VERSION.SDK_INT >= 21 && DocumentsContract.isTreeUri(uri)) {
            val docId = DocumentsContract.getTreeDocumentId(uri)
            val parts = docId.split(":")
            return if (parts.size >= 2) {
                val type = parts[0]; val path = parts[1]
                @Suppress("DEPRECATION")
                if (type == "primary") Environment.getExternalStorageDirectory().path + "/" + path
                else "/storage/$type/$path"
            } else null
        }
        return null
    }

    // ───────────── التنزيلات ─────────────

    private class QualityOption(val label: String, val videoUrl: String, val audioUrl: String?, val ext: String)

    private fun startDownloadFromUrl(url: String?) {
        if (url == null) return
        Toast.makeText(this, "جارٍ جلب الجودات المتاحة...", Toast.LENGTH_SHORT).show()
        pool.execute {
            try {
                val info = StreamInfo.getInfo(ServiceList.YouTube, url)
                val options = ArrayList<QualityOption>()

                // جودات عالية: فيديو بدون صوت (H.264) + أفضل صوت M4A ثم دمجهما
                val bestAudio = info.audioStreams
                    .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.format == NpFormat.M4A }
                    .maxByOrNull { it.averageBitrate }
                if (bestAudio != null) {
                    info.videoOnlyStreams
                        .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                                  it.format == NpFormat.MPEG_4 &&
                                  it.codec?.startsWith("avc1") == true }
                        .groupBy { it.height }
                        .forEach { (_, list) ->
                            val best = list.maxByOrNull { it.bitrate } ?: list.first()
                            options.add(QualityOption("${best.resolution} • mp4 (دمج صوت)", best.content, bestAudio.content, "mp4"))
                        }
                }
                // 1440p / 2160p (4K) وما فوق: VP9 + Opus داخل WebM (الدمج يحتاج أندرويد 10+)
                // يوتيوب يكتب ترميز VP9 أحياناً "vp9" وأحياناً "vp09.xx" فنقبل الاثنين
                if (Build.VERSION.SDK_INT >= 29) {
                    val opus = info.audioStreams
                        .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                                  it.format?.suffix == "webm" &&
                                  it.codec.orEmpty().let { c -> c.isEmpty() || c.contains("opus", ignoreCase = true) } }
                        .maxByOrNull { it.averageBitrate }
                    if (opus != null) {
                        info.videoOnlyStreams
                            .filter { v ->
                                val c = v.codec.orEmpty()
                                v.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP &&
                                    v.format?.suffix == "webm" &&
                                    (c.isEmpty() || c.startsWith("vp9") || c.startsWith("vp09")) &&
                                    v.height >= 1440
                            }
                            .groupBy { v ->
                                val c = v.codec.orEmpty()
                                v.height to (c.startsWith("vp09.02") || c.startsWith("vp9.2"))
                            }
                            .forEach { (key, list) ->
                                val best = list.maxByOrNull { it.bitrate } ?: list.first()
                                val hdr = if (key.second) " HDR" else ""
                                options.add(QualityOption("${best.resolution} • WebM VP9$hdr (دمج صوت)", best.content, opus.content, "webm"))
                            }
                    }
                }
                // جودات جاهزة بصوتها (غالبًا 360p)
                val haveHeights = options.map { it.label.substringBefore("p") }.toSet()
                info.videoStreams
                    .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                    .forEach {
                        if (it.resolution.substringBefore("p") !in haveHeights) {
                            options.add(QualityOption("${it.resolution} • ${it.format?.suffix ?: "mp4"}", it.content, null, it.format?.suffix ?: "mp4"))
                        }
                    }
                options.sortByDescending { it.label.substringBefore("p").toIntOrNull() ?: 0 }

                ui.post {
                    if (isFinishing || isDestroyed) return@post
                    if (options.isEmpty()) {
                        Toast.makeText(this, "لا توجد جودة متاحة للتحميل لهذا الفيديو", Toast.LENGTH_LONG).show()
                        return@post
                    }
                    val labels = options.map { it.label }.toTypedArray()
                    AlertDialog.Builder(this)
                        .setTitle("اختر الجودة")
                        .setItems(labels) { _, which ->
                            val o = options[which]
                            DownloadCenter.enqueue(info.name, o.videoUrl, o.ext, o.audioUrl, url)
                            Toast.makeText(this, "بدأ التحميل (${DownloadCenter.SEGMENTS} أجزاء متوازية)", Toast.LENGTH_SHORT).show()
                            showDownloads()
                        }
                        .setNegativeButton("إلغاء", null)
                        .show()
                }
            } catch (e: Throwable) {
                ui.post { Toast.makeText(this, "تعذّر جلب الفيديو: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    // أقسام التنزيلات: قيد التنزيل / مكتملة / فشلت أو أُلغيت
    private val dlSectionNames = arrayOf("⬇ قيد التنزيل", "✓ مكتملة", "✕ فشلت أو أُلغيت")
    private val dlHeaders = ArrayList<TextView>()
    private val dlBoxes = ArrayList<LinearLayout>()

    private fun dlSectionOf(t: DownloadTask): Int = when (t.state) {
        DownloadTask.DONE -> 1
        DownloadTask.FAILED, DownloadTask.CANCELED -> 2
        else -> 0
    }

    private fun buildDownloadsPanel() {
        dlPanel = LinearLayout(this)
        dlPanel.orientation = LinearLayout.VERTICAL
        dlPanel.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val r = dp(18).toFloat()
        dlPanel.background = GradientDrawable().apply {
            setColor(Color.parseColor("#F2151515"))
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        dlPanel.elevation = dp(16).toFloat()
        dlPanel.isClickable = true
        dlPanel.visibility = View.GONE

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(16), dp(12), dp(8), dp(8))
        val title = TextView(this)
        title.text = "التنزيلات"; title.setTextColor(Color.WHITE); title.textSize = 16f; title.typeface = fontBold
        head.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val close = TextView(this)
        close.text = "✕"; close.setTextColor(Color.WHITE); close.textSize = 18f
        close.setPadding(dp(12), dp(6), dp(12), dp(6))
        close.contentDescription = "إغلاق"
        close.setOnClickListener { buzz(it); hideDownloads() }
        head.addView(close)
        dlPanel.addView(head)

        dlEmpty = TextView(this)
        dlEmpty.text = "لا توجد تنزيلات.\nافتح فيديو في تبويب YouTube ثم اضغط زر التحميل الأحمر."
        dlEmpty.setTextColor(gray); dlEmpty.textSize = 14f; dlEmpty.gravity = Gravity.CENTER
        dlEmpty.setPadding(dp(24), dp(24), dp(24), dp(24))
        dlPanel.addView(dlEmpty, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(this)
        dlList = LinearLayout(this)
        dlList.orientation = LinearLayout.VERTICAL
        dlList.setPadding(dp(8), 0, dp(8), dp(12))
        scroll.addView(dlList)
        dlHeaders.clear(); dlBoxes.clear()
        for (name in dlSectionNames) {
            val header = TextView(this)
            header.text = name; header.setTextColor(Color.WHITE); header.textSize = 14f; header.typeface = fontBold
            header.setPadding(dp(8), dp(12), dp(8), dp(4))
            header.visibility = View.GONE
            val box = LinearLayout(this)
            box.orientation = LinearLayout.VERTICAL
            dlList.addView(header)
            dlList.addView(box)
            dlHeaders.add(header); dlBoxes.add(box)
        }
        dlPanel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        applyFont(dlPanel)
        rootFrame.addView(dlPanel, FrameLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.6f).toInt(), Gravity.BOTTOM))
    }

    private fun showDownloads() { dlPanel.visibility = View.VISIBLE; refreshDownloads() }
    private fun hideDownloads() { dlPanel.visibility = View.GONE }

    private fun createDlRow(t: DownloadTask): DlRow {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12), dp(10), dp(12), dp(10))
        root.background = GradientDrawable().apply { setColor(Color.parseColor("#1F1F1F")); cornerRadius = dp(12).toFloat() }
        root.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(4), 0, dp(4)) }

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(this)
        title.text = t.title; title.setTextColor(Color.WHITE); title.textSize = 13f; title.typeface = fontBold
        title.isSingleLine = true; title.ellipsize = android.text.TextUtils.TruncateAt.END
        top.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val action = TextView(this)
        action.setTextColor(Color.WHITE); action.textSize = 12f
        action.setPadding(dp(12), dp(4), dp(12), dp(4))
        action.background = GradientDrawable().apply { setColor(Color.parseColor("#44FFFFFF")); cornerRadius = dp(12).toFloat() }
        action.setOnClickListener {
            buzz(it)
            if (t.isActive) DownloadCenter.cancel(t) else { DownloadCenter.remove(t); refreshDownloads() }
        }
        top.addView(action, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        // ── زر الإيقاف المؤقت / الاستكمال ──
        val toggle = TextView(this)
        toggle.setTextColor(Color.WHITE); toggle.textSize = 12f
        toggle.setPadding(dp(12), dp(4), dp(12), dp(4))
        toggle.background = GradientDrawable().apply { setColor(red); cornerRadius = dp(12).toFloat() }
        toggle.setOnClickListener {
            buzz(it)
            if (t.state == DownloadTask.PAUSED || t.state == DownloadTask.FAILED) DownloadCenter.resume(t)
            else DownloadCenter.pause(t)
            refreshDownloads()
        }
        top.addView(toggle, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        root.addView(top)

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 1000
        bar.progressTintList = android.content.res.ColorStateList.valueOf(red)
        bar.indeterminateTintList = android.content.res.ColorStateList.valueOf(red)
        root.addView(bar, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(8) })

        val status = TextView(this)
        status.setTextColor(gray); status.textSize = 11f
        status.setPadding(0, dp(6), 0, 0)
        root.addView(status)

        applyFont(root)
        return DlRow(root, title, bar, status, action, toggle)
    }

    private fun fmtSize(b: Long): String =
        if (b >= 1_048_576L) String.format(Locale.US, "%.1f MB", b / 1048576.0)
        else String.format(Locale.US, "%d KB", b / 1024)

    private fun updateDlRow(r: DlRow, t: DownloadTask) {
        val done = t.downloaded.get()
        val total = t.total
        val now = System.currentTimeMillis()
        if (t.state == DownloadTask.DOWNLOADING) {
            if (r.lastTime == 0L) { r.lastTime = now; r.lastBytes = done }
            else if (now - r.lastTime >= 1000) {
                r.speed = (done - r.lastBytes) * 1000 / (now - r.lastTime)
                r.lastBytes = done; r.lastTime = now
            }
        }
        if (t.state != DownloadTask.DOWNLOADING) { r.lastTime = 0L; r.speed = 0L }
        r.action.text = if (t.isActive) "إلغاء" else "إزالة"
        r.toggle.text = when (t.state) {
            DownloadTask.PAUSED, DownloadTask.FAILED -> "استكمال"
            else -> "إيقاف مؤقت"
        }
        r.toggle.visibility = when (t.state) {
            DownloadTask.QUEUED, DownloadTask.DOWNLOADING, DownloadTask.PAUSED, DownloadTask.FAILED -> View.VISIBLE
            else -> View.GONE
        }
        when (t.state) {
            DownloadTask.QUEUED -> {
                r.bar.isIndeterminate = true
                r.status.text = "جارٍ التحضير..."
            }
            DownloadTask.DOWNLOADING -> {
                val parts = if (t.segments > 1) "${t.segments} أجزاء" else "اتصال واحد"
                if (total > 0) {
                    r.bar.isIndeterminate = false
                    r.bar.progress = (done * 1000 / total).toInt().coerceIn(0, 1000)
                    r.status.text = "${done * 100 / total}% • ${fmtSize(done)} / ${fmtSize(total)} • ${fmtSize(r.speed)}/ث • $parts"
                } else {
                    r.bar.isIndeterminate = true
                    r.status.text = "${fmtSize(done)} • ${fmtSize(r.speed)}/ث • $parts"
                }
            }
            DownloadTask.SAVING -> {
                r.bar.isIndeterminate = true
                r.status.text = if (t.audioUrl != null) "جارٍ دمج الصوت والصورة وحفظ الملف..." else "جارٍ الحفظ في المعرض..."
            }
            DownloadTask.DONE -> {
                r.bar.isIndeterminate = false; r.bar.progress = 1000
                r.status.text = "اكتمل ✓ (Movies/TubeTV)"
            }
            DownloadTask.FAILED -> {
                r.bar.isIndeterminate = false
                r.status.text = "فشل: ${t.error ?: ""}"
            }
            DownloadTask.PAUSED -> {
                r.bar.isIndeterminate = false
                r.bar.progress = if (total > 0) (done * 1000 / total).toInt().coerceIn(0, 1000) else 0
                r.status.text = if (total > 0) "متوقف مؤقتًا • ${done * 100 / total}% • ${fmtSize(done)} / ${fmtSize(total)}" else "متوقف مؤقتًا"
            }
            DownloadTask.CANCELED -> {
                r.bar.isIndeterminate = false
                r.status.text = "أُلغي"
            }
        }
    }

    private fun refreshDownloads() {
        val tasks = DownloadCenter.tasks
        val active = tasks.count { it.isActive }
        // لا تحديث تلقائي عند اكتمال التنزيل: اضغط زر التحديث ليظهر الفيديو الجديد
        dlBadge.visibility = if (active > 0) View.VISIBLE else View.GONE
        dlBadge.text = active.toString()
        if (dlPanel.visibility != View.VISIBLE) return

        val counts = IntArray(dlSectionNames.size)
        for (t in tasks) {
            val row = dlRows.getOrPut(t.id) { createDlRow(t) }
            updateDlRow(row, t)
            // انقل البطاقة إلى قسمها الحالي (الأحدث في الأعلى)
            val section = dlSectionOf(t)
            counts[section]++
            val box = dlBoxes[section]
            if (row.root.parent !== box) {
                (row.root.parent as? ViewGroup)?.removeView(row.root)
                box.addView(row.root, 0)
            }
        }
        val ids = tasks.map { it.id }.toSet()
        for (id in dlRows.keys.filter { it !in ids }) {
            dlRows.remove(id)?.let { (it.root.parent as? ViewGroup)?.removeView(it.root) }
        }
        for (i in dlHeaders.indices) {
            dlHeaders[i].text = "${dlSectionNames[i]} (${counts[i]})"
            dlHeaders[i].visibility = if (counts[i] > 0) View.VISIBLE else View.GONE
        }
        dlEmpty.visibility = if (tasks.isEmpty()) View.VISIBLE else View.GONE
    }

    /** يزيل من "تابع المشاهدة" فقط دون حذف الملف */
    private fun confirmRemoveFromContinue(list: List<VideoItem>) {
        AlertDialog.Builder(this)
            .setTitle("إزالة من تابع المشاهدة")
            .setMessage("إزالة ${list.size} فيديو من هذه الخانة؟ لن تُحذف الملفات.")
            .setPositiveButton("إزالة") { _, _ ->
                list.forEach { store.save(it.id, 0L, store.isWatched(it.id)) }
                applyFilter()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showDeleteDialog(v: VideoItem) {
        if (tab == 1) { confirmRemoveFromContinue(listOf(v)); return }
        AlertDialog.Builder(this)
            .setTitle("حذف الفيديو")
            .setMessage("هل أنت متأكد من حذف \"${v.title}\"؟")
            .setPositiveButton("حذف") { _, _ -> deleteVideo(v) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** تأكيد حذف الفيديو المعروض في المشغّل */
    private fun confirmDeleteCurrent() {
        // نثبّت الفيديو الآن حتى لا يُحذف غيره إذا انتقل التشغيل للتالي والنافذة مفتوحة
        val v = current ?: return
        AlertDialog.Builder(this)
            .setTitle("حذف الفيديو")
            .setMessage("هل أنت متأكد من حذف \"${v.title}\"؟")
            .setPositiveButton("حذف") { _, _ -> deleteVideo(v) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun deleteVideo(v: VideoItem) {
        pendingDelete = v
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val deleteRequest = MediaStore.createDeleteRequest(contentResolver, listOf(v.uri))
                deleteNeedsRetry = false
                deleteLauncher.launch(IntentSenderRequest.Builder(deleteRequest.intentSender).build())
            } else {
                if (contentResolver.delete(v.uri, null, null) > 0) afterDeleted(v)
                else Toast.makeText(this, "تعذّر الحذف", Toast.LENGTH_SHORT).show()
            }
        } catch (e: RecoverableSecurityException) {
            deleteNeedsRetry = true
            try {
                deleteLauncher.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
            } catch (_: Exception) {
                Toast.makeText(this, "تعذّر الحذف", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "تعذّر الحذف", Toast.LENGTH_SHORT).show()
        }
    }

    /** إعدادات بسيطة فقط (المجلد والتبويب). مواضع المشاهدة انتقلت إلى Room عبر PositionStore. */
    class Prefs(context: Context) {
        private val sp: SharedPreferences = context.getSharedPreferences("tube_pro", Context.MODE_PRIVATE)

        var folderPath: String
            get() = sp.getString("folder", "") ?: ""
            set(v) { sp.edit().putString("folder", v).apply() }

        var saturated: Boolean
            get() = sp.getBoolean("saturated", true)
            set(v) { sp.edit().putBoolean("saturated", v).apply() }

        var cinematic: Boolean
            get() = sp.getBoolean("cinematic", true)
            set(v) { sp.edit().putBoolean("cinematic", v).apply() }

        var sharp: Boolean
            get() = sp.getBoolean("sharp", false)
            set(v) { sp.edit().putBoolean("sharp", v).apply() }

        var lastTab: Int
            get() = sp.getInt("tab", 0)
            set(v) { sp.edit().putInt("tab", v).apply() }
    }
}
