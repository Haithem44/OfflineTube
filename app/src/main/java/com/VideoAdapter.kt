package com.haithem44.offlinetube

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.RectF
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
import android.graphics.drawable.BitmapDrawable
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.media.MediaMetadataRetriever
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.ImageLoader
import coil.load
import coil.request.videoFrameMillis
import coil.request.videoFrameOption
import coil.size.Size
import coil.transform.Transformation
import java.util.Locale

/** صف في القائمة: الفيديو + موضع المشاهدة + حالة "تمت المشاهدة" (DiffUtil يحدّث الصف عند تغيّر أي منها). */
data class VideoRow(
    val video: VideoItem,
    val position: Long,
    val watched: Boolean = false,
    val removeOnly: Boolean = false   // true في "تابع المشاهدة": إزالة من الخانة فقط
)

private object VideoRowDiff : DiffUtil.ItemCallback<VideoRow>() {
    override fun areItemsTheSame(a: VideoRow, b: VideoRow) = a.video.id == b.video.id
    override fun areContentsTheSame(a: VideoRow, b: VideoRow) = a == b
}

/** يزيد حدّة الصورة قليلًا؛ يعمل في الخلفية وتُحفظ النتيجة في ذاكرة Coil. */
private object SharpenTransformation : Transformation {
    override val cacheKey = "sharpen-v1"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        val src = IntArray(w * h)
        input.getPixels(src, 0, w, 0, 0, w, h)
        val out = src.copyOf()
        val amount = 0.3f
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                var color = 0xFF shl 24
                for (shift in intArrayOf(16, 8, 0)) {
                    val c = (src[i] shr shift) and 0xFF
                    val around = ((src[i - 1] shr shift) and 0xFF) + ((src[i + 1] shr shift) and 0xFF) +
                        ((src[i - w] shr shift) and 0xFF) + ((src[i + w] shr shift) and 0xFF)
                    val v = (c + amount * (c - around / 4f)).toInt().coerceIn(0, 255)
                    color = color or (v shl shift)
                }
                out[i] = color
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }
}


/** شخصية صغيرة مجنّحة (ولد أو بنت) تطير على يسار صورة الفيديو، من ملفي الصور fairy_girl و fairy_boy. */
class FairyFlightView(context: Context) : View(context) {
    /** true لشخصية السلايد، و false لشخصية أول فيديو. */
    var onSlider = false

    var watched = false
        set(value) { field = value; invalidate() }

    private var isBoy = false
    private val girl by lazy { android.graphics.BitmapFactory.decodeResource(resources, R.drawable.fairy_girl) }
    private val boy by lazy { android.graphics.BitmapFactory.decodeResource(resources, R.drawable.fairy_boy) }
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2400L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val d = resources.displayMetrics.density
        val a = phase * 2f * Math.PI.toFloat()
        // تدخل، تبقى 5 ثوانٍ تقريبًا، ثم تختفي في نجوم ذهبية، كل 12 ثانية
        val t = android.os.SystemClock.uptimeMillis() % 12000L
        if (t > 6400L) return
        // دورة على السلايد ودورة على أول فيديو، حتى لا تظهر شخصيتان معًا
        val cycle = android.os.SystemClock.uptimeMillis() / 12000L
        if ((cycle % 2L == 0L) != onSlider) return
        // مرة البنت ومرة الولد
        isBoy = (cycle / 2L) % 2L == 1L
        val image = (if (isBoy) boy else girl) ?: return
        val shown = (t / 700f).coerceAtMost(1f)
        val leave = ((t - 5400L) / 1000f).coerceIn(0f, 1f) // 0 = موجودة، 1 = اختفت
        val save = canvas.save()
        canvas.translate(-140f * d * (1f - shown), 0f)

        val w = 125f * d
        val h = w * image.height / image.width
        val x = 4f * d + 5f * d * kotlin.math.cos(a)
        val y = height * 0.52f - h / 2f + 7f * d * kotlin.math.sin(a)
        // أثر النجوم خلف الشخصية
        val trail = canvas.save()
        canvas.translate(x + 40f * d, y + h * 0.55f)
        canvas.scale(1.6f * d, 1.6f * d)
        drawTrail(canvas)
        canvas.restoreToCount(trail)

        imagePaint.alpha = (255 * (1f - (leave * 2f).coerceAtMost(1f))).toInt()
        canvas.drawBitmap(image, null, RectF(x, y, x + w, y + h), imagePaint)
        if (leave == 0f) {
            // العصا السحرية في يدها، تلوّح نحو الفيديو
            val handX = x + w * (if (isBoy) 0.82f else 0.66f)
            val handY = y + h * (if (isBoy) 0.70f else 0.80f)
            val tipX = handX + 36f * d
            val tipY = handY - (22f - 10f * kotlin.math.sin(a * 2f)) * d
            stroke(Color.rgb(150, 90, 30), 3f * d)
            canvas.drawLine(handX, handY, tipX, tipY, paint)
            drawStar(canvas, tipX, tipY, (10f + 2f * kotlin.math.sin(a * 4f)) * d)
            if (shown == 1f) drawBubble(canvas, d)
        } else {
            drawGoldBurst(canvas, x + w / 2f, y + h / 2f, leave, d)
        }
        canvas.restoreToCount(save)
    }

    private fun drawStar(c: Canvas, cx: Float, cy: Float, r: Float, alpha: Int = 255) {
        val path = Path()
        for (i in 0..9) {
            val angle = Math.PI * i / 5 - Math.PI / 2
            val radius = if (i % 2 == 0) r else r * 0.45f
            val px = cx + radius * kotlin.math.cos(angle).toFloat()
            val py = cy + radius * kotlin.math.sin(angle).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        fill(Color.argb(alpha, 255, 200, 30))
        c.drawPath(path, paint)
    }

    /** انفجار نجوم ذهبية عند اختفاء الشخصية. */
    private fun drawGoldBurst(c: Canvas, cx: Float, cy: Float, p: Float, d: Float) {
        val alpha = (255 * (1f - p)).toInt()
        for (i in 0 until 28) {
            val angle = i * 2.4f
            val dist = (15f + (i % 5) * 18f) * p * d * 1.4f
            drawStar(c, cx + dist * kotlin.math.cos(angle), cy + dist * kotlin.math.sin(angle) + 30f * p * p * d,
                (4f + i % 4 * 2f) * d, alpha)
        }
    }

    private fun drawBubble(c: Canvas, d: Float) {
        val text = if (watched) "شاهدني مرة أخرى! ▶" else "تعال شاهدني! ▶"
        val save = c.save()
        c.translate(120f * d, height * 0.52f - 60f * d)
        c.scale(d, d)
        paint.textSize = 12f
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        val w = paint.measureText(text) + 18f
        fill(Color.WHITE)
        c.drawRoundRect(RectF(0f, 0f, w, 24f), 12f, 12f, paint)
        c.drawPath(Path().apply { moveTo(8f, 20f); lineTo(-3f, 31f); lineTo(20f, 23f); close() }, paint)
        fill(Color.rgb(160, 30, 200))
        c.drawText(text, w / 2f, 16.5f, paint)
        c.restoreToCount(save)
    }

    private fun fill(color: Int) { paint.style = Paint.Style.FILL; paint.color = color }

    private fun stroke(color: Int, w: Float) {
        paint.style = Paint.Style.STROKE; paint.color = color
        paint.strokeWidth = w; paint.strokeCap = Paint.Cap.ROUND
    }

    private fun oval(c: Canvas, l: Float, t: Float, r: Float, b: Float) = c.drawOval(RectF(l, t, r, b), paint)

    /** أثر النجوم اللامعة خلف الشخصية. */
    private fun drawTrail(c: Canvas) {
        for (i in 0..6) {
            val t = (phase + i / 7f) % 1f
            val x = -8f - t * 24f
            val y = 10f + t * 16f + (i % 3) * 3f
            val r = 3f * (1f - t)
            stroke(Color.argb((255 * (1f - t)).toInt(), 255, 226, 110), 1.2f)
            c.drawLine(x - r, y, x + r, y, paint)
            c.drawLine(x, y - r, x, y + r, paint)
        }
    }

}

class VideoAdapter(
    private val style: Style,
    private val imageLoader: ImageLoader,
    private val onClick: (VideoItem) -> Unit
) : ListAdapter<VideoRow, VideoAdapter.VH>(VideoRowDiff) {

    class Style(
        val bold: Typeface,
        val regular: Typeface,
        val red: Int,
        val gray: Int,
        val density: Float,
        val screenWidth: Int
    ) {
        fun dp(v: Int): Int = (v * density).toInt()
    }

    class VH(
        val card: LinearLayout,
        val thumbFrame: FrameLayout,
        val thumb: ImageView,
        val fairyOverlay: FairyFlightView,
        val title: TextView,
        val duration: TextView,
        val bar: ProgressBar,
        val badge: TextView
    ) : RecyclerView.ViewHolder(card)

    init { setHasStableIds(true) }

    // خلفية مزخرفة: مربع صغير يُرسم مرة واحدة ثم يتكرر خلف الفيديوهات.
    private fun patternBackground(view: View): BitmapDrawable {
        val size = style.dp(72)
        val tile = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(tile)
        canvas.drawColor(Color.parseColor("#0C0A14"))

        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            strokeWidth = this@VideoAdapter.style.density * 1.2f
            color = Color.parseColor("#55A855F7")
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#55EC4899") }

        val c = size / 2f
        // معيّنان متداخلان في الوسط
        for (r in floatArrayOf(c, c * 0.55f)) {
            val diamond = Path().apply {
                moveTo(c, c - r); lineTo(c + r, c); lineTo(c, c + r); lineTo(c - r, c); close()
            }
            canvas.drawPath(diamond, line)
        }
        // نقطة في الوسط وأخرى في كل زاوية
        val radius = style.density * 2.5f
        canvas.drawCircle(c, c, radius, dot)
        for (x in intArrayOf(0, size)) for (y in intArrayOf(0, size)) {
            canvas.drawCircle(x.toFloat(), y.toFloat(), radius * 2, dot)
        }

        return BitmapDrawable(view.resources, tile).apply {
            setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    // يجعل كل فيديو يأخذ عرض الصف كاملًا حتى لو كانت القائمة عمودين.
    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        recyclerView.background = patternBackground(recyclerView)
        recyclerView.post {
            // إزالة الفراغ الجانبي للقائمة مع إبقاء الحشو العلوي والسفلي.
            recyclerView.setPadding(0, recyclerView.paddingTop, 0, recyclerView.paddingBottom)
            val grid = recyclerView.layoutManager as? GridLayoutManager ?: return@post
            grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int = grid.spanCount
            }
            recyclerView.requestLayout()
        }
    }

    override fun onCurrentListChanged(previousList: MutableList<VideoRow>, currentList: MutableList<VideoRow>) {
        if (previousList.firstOrNull()?.video?.id != currentList.firstOrNull()?.video?.id) notifyDataSetChanged()
    }

    override fun getItemId(position: Int): Long = getItem(position).video.id

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx: Context = parent.context
        val s = style

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, 0, 0, 0)   // بدون المربع الأسود حول البطاقة
            layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                setMargins(s.dp(2), 0, s.dp(2), 0)
            }
        }

        val thumb = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            // تشبّع أعلى قليلًا دون مبالغة حتى تبقى الألوان واقعية.
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.12f) })
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, s.dp(14).toFloat())
                }
            }
        }
        // إطار الصورة فقط: ألوان متناوبة وثابتة لكل فيديو، دون تغيير بقية البطاقة.
        val thumbFrame = FrameLayout(ctx).apply {
            setPadding(s.dp(3), s.dp(3), s.dp(3), s.dp(3))
        }
        thumbFrame.addView(thumb, FrameLayout.LayoutParams(-1, -1))
        // شخصية مجنّحة متحركة فوق الصورة مع إبقاء الصورة واضحة.
        val fairyOverlay = FairyFlightView(ctx).apply { alpha = 1f }
        thumbFrame.addView(fairyOverlay, FrameLayout.LayoutParams(-1, -1))
        fairyOverlay.bringToFront()
        // بطاقة واحدة في كل صف؛ الصورة بعرض الشاشة تقريبًا.
        val thumbW = s.screenWidth - s.dp(4)

        val badge = TextView(ctx).apply {
            text = "✓ تمت المشاهدة"
            setTextColor(Color.WHITE); textSize = 11f; typeface = s.bold
            setPadding(s.dp(8), s.dp(3), s.dp(8), s.dp(3))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC000000")); cornerRadius = s.dp(8).toFloat()
            }
            visibility = View.GONE
        }
        thumbFrame.addView(
            badge,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                setMargins(s.dp(8), s.dp(8), s.dp(8), s.dp(8))
            }
        )
        card.addView(thumbFrame, LinearLayout.LayoutParams(-1, thumbW * 9 / 16))

        val bottom = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        card.addView(bottom, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 0 })

        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bottom.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

        val title = TextView(ctx).apply {
            setTextColor(Color.WHITE); textSize = 12f; typeface = s.bold
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        info.addView(title)

        val duration = TextView(ctx).apply {
            setTextColor(Color.WHITE); textSize = 11f; typeface = s.bold
            setPadding(s.dp(6), s.dp(1), s.dp(6), s.dp(1))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC000000")); cornerRadius = s.dp(6).toFloat()
            }
        }
        thumbFrame.addView(
            duration,
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                setMargins(s.dp(9), s.dp(9), s.dp(9), s.dp(9))
            }
        )

        val bar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = ColorStateList.valueOf(s.red)
            visibility = View.GONE
        }
        info.addView(bar, LinearLayout.LayoutParams(-1, s.dp(6)).apply { topMargin = s.dp(6) })


        val holder = VH(card, thumbFrame, thumb, fairyOverlay, title, duration, bar, badge)
        card.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos).video)
        }
        return holder
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        val row = getItem(position)
        val v = row.video

        h.title.text = v.title
        h.duration.text = formatDuration(v.duration)

        // لون الإطار مرتبط بمعرّف الفيديو حتى لا يتغير عند إعادة ترتيب القائمة.
        val frameColors = intArrayOf(
            Color.parseColor("#A855F7"), // بنفسجي
            Color.parseColor("#EF4444"), // أحمر
            Color.parseColor("#F5C542"), // ذهبي
            Color.parseColor("#22D3EE"), // سماوي
            Color.parseColor("#22C55E"), // أخضر
            Color.parseColor("#EC4899")  // وردي
        )
        val colorIndex = ((v.id xor (v.id ushr 32)).toInt() and Int.MAX_VALUE) % frameColors.size
        h.thumbFrame.background = GradientDrawable().apply {
            setColor(frameColors[colorIndex])
            cornerRadius = style.dp(15).toFloat()
        }
        h.badge.visibility = if (row.watched) View.VISIBLE else View.GONE
        h.fairyOverlay.watched = row.watched
        // الشخصية على أول فيديو فقط حتى تراها دائمًا
        h.fairyOverlay.visibility = if (position == 0) View.VISIBLE else View.GONE

        if (row.position > 0L && v.duration > 0L) {
            h.bar.max = v.duration.toInt()
            h.bar.progress = row.position.toInt()
            h.bar.visibility = View.VISIBLE
        } else {
            h.bar.visibility = View.GONE
        }

        // Coil يلغي الطلب تلقائيًا عند إعادة استخدام الـ ViewHolder، ويخزّن الصور في الذاكرة
        val w = style.screenWidth - style.dp(4)
        h.thumb.load(v.uri, imageLoader) {
            videoFrameMillis(1000)
            videoFrameOption(MediaMetadataRetriever.OPTION_CLOSEST) // الإطار المطلوب بالضبط
            bitmapConfig(Bitmap.Config.ARGB_8888)                   // ألوان كاملة
            transformations(SharpenTransformation)                  // حدّة خفيفة
            size(w, w * 9 / 16)
            placeholder(ColorDrawable(Color.parseColor("#252331")))
            error(ColorDrawable(Color.parseColor("#252331")))
            crossfade(150)
        }
    }

    private fun formatDuration(ms: Long): String {
        val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%02d:%02d", m, sec)
    }
}
