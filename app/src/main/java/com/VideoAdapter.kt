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


/** شخصية صغيرة مجنّحة (ولد أو بنت) تطير على يسار صورة الفيديو، مرسومة بالكود دون ملفات صور. */
class FairyFlightView(context: Context) : View(context) {
    var isBoy = false
        set(value) { field = value; invalidate() }

    /** رقم الدور (0..4) حتى لا تظهر كل الشخصيات في نفس الوقت. */
    var turn = 0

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
        // تظهر 4.5 ثوانٍ كل 25 ثانية، ثم تختفي
        val t = (android.os.SystemClock.uptimeMillis() + turn * 5000L) % 25000L
        if (t > 4500L) return
        // تدخل من اليسار ثم تخرج منه
        val shown = (minOf(t, 4500L - t) / 700f).coerceAtMost(1f)
        val save = canvas.save()
        canvas.translate(-110f * d * (1f - shown), 0f)
        if (shown == 1f) drawBubble(canvas, d)
        canvas.translate((52f + 5f * kotlin.math.cos(a)) * d, height * 0.45f + 7f * kotlin.math.sin(a) * d)
        canvas.scale(1.4f * d, 1.4f * d)
        drawTrail(canvas)
        canvas.rotate(8f)
        drawWings(canvas, kotlin.math.sin(a * 14f))
        drawBody(canvas)
        drawHead(canvas)
        canvas.restoreToCount(save)
    }

    private fun drawBubble(c: Canvas, d: Float) {
        val text = if (isBoy) "شاهدني مرة أخرى! ▶" else "تعال شاهدني! ▶"
        val save = c.save()
        c.translate(80f * d, height * 0.45f - 48f * d)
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

    /** أجنحة شفافة مثل أجنحة النحلة ترفرف بسرعة. */
    private fun drawWings(c: Canvas, flap: Float) {
        for (side in floatArrayOf(-1f, 1f)) {
            val save = c.save()
            c.translate(side * 3f, 1f)
            c.scale(side, 1f)
            c.rotate(-30f + flap * 18f)
            fill(Color.argb(150, 190, 235, 255)); oval(c, 0f, -8f, 24f, 5f)
            stroke(Color.argb(230, 255, 255, 255), 0.8f); oval(c, 0f, -8f, 24f, 5f)
            c.drawLine(2f, -1f, 19f, -3f, paint)
            fill(Color.argb(130, 220, 200, 255)); oval(c, 0f, 1f, 15f, 10f)
            c.restoreToCount(save)
        }
    }

    private fun drawBody(c: Canvas) {
        val skin = Color.rgb(255, 219, 188)
        stroke(if (isBoy) Color.rgb(45, 55, 95) else skin, 3.2f)
        c.drawLine(-2f, 12f, -7f, 21f, paint)
        c.drawLine(2f, 12f, 0f, 23f, paint)
        fill(Color.rgb(60, 35, 30))
        oval(c, -11f, 19f, -5f, 24f); oval(c, -3f, 21f, 3f, 26f)

        if (isBoy) {
            fill(Color.rgb(45, 50, 70)); c.drawRoundRect(RectF(-6f, -1f, 6f, 13f), 4f, 4f, paint)
            fill(Color.rgb(230, 55, 55)); c.drawRect(-2f, 0f, 2f, 12f, paint)
        } else {
            fill(Color.rgb(255, 125, 185))
            c.drawPath(Path().apply {
                moveTo(-4f, 0f); lineTo(4f, 0f); lineTo(10f, 15f)
                quadTo(0f, 19f, -10f, 15f); close()
            }, paint)
        }
        // ذراع تشير إلى الأمام وأخرى للخلف
        stroke(skin, 2.8f)
        c.drawLine(4f, 3f, 15f, 5f, paint)
        c.drawLine(-4f, 3f, -10f, 9f, paint)
    }

    private fun drawHead(c: Canvas) {
        val hair = if (isBoy) Color.rgb(75, 45, 35) else Color.rgb(105, 60, 40)
        fill(hair)
        if (!isBoy) oval(c, -13f, -22f, 13f, 4f)
        fill(Color.rgb(255, 219, 188)); c.drawCircle(0f, -10f, 10f, paint)
        // الشعر
        fill(hair)
        c.drawPath(Path().apply {
            moveTo(-11f, -9f)
            cubicTo(-13f, -26f, 13f, -26f, 11f, -9f)
            lineTo(7f, -15f); lineTo(3f, -12f); lineTo(0f, -16f); lineTo(-5f, -12f); lineTo(-7f, -15f)
            close()
        }, paint)

        if (isBoy) {
            // عينان ضاحكتان
            stroke(Color.rgb(50, 30, 25), 1.2f)
            c.drawArc(RectF(-6f, -10f, -2f, -6f), 180f, 180f, false, paint)
            c.drawArc(RectF(2f, -10f, 6f, -6f), 180f, 180f, false, paint)
        } else {
            fill(Color.rgb(70, 40, 30))
            oval(c, -5.5f, -11f, -2.5f, -6.5f); oval(c, 2.5f, -11f, 5.5f, -6.5f)
            fill(Color.WHITE)
            c.drawCircle(-3.5f, -10f, 0.7f, paint); c.drawCircle(4.5f, -10f, 0.7f, paint)
            // الفيونكة
            fill(Color.rgb(255, 80, 150))
            oval(c, 2f, -24f, 9f, -19f); oval(c, 8f, -22f, 14f, -16f); c.drawCircle(8.5f, -20f, 2f, paint)
        }
        fill(Color.argb(110, 255, 110, 130))
        c.drawCircle(-6.5f, -5f, 1.8f, paint); c.drawCircle(6.5f, -5f, 1.8f, paint)
        stroke(Color.rgb(170, 60, 60), 1.1f)
        c.drawArc(RectF(-3f, -7f, 3f, -3f), 20f, 140f, false, paint)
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
        h.fairyOverlay.isBoy = row.watched // ولد لما تمت مشاهدته، وبنت للباقي
        h.fairyOverlay.turn = position % 5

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
