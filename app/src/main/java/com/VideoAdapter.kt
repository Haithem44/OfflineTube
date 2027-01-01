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


/** طبقة جنيات خفيفة تُرسم مباشرة فوق صورة الفيديو دون ملفات صور إضافية. */
class FairyFlightView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 5200L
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
        val w = width.toFloat()
        val h = height.toFloat()
        val travel = phase * (w + h * 0.25f)
        val x1 = w * 0.12f + travel
        val y1 = h * (0.26f + 0.10f * kotlin.math.sin(phase * Math.PI * 2.0).toFloat())
        drawFairy(canvas, x1, y1, 0.82f, phase * 360f)
        val x2 = w * 0.72f - travel * 0.48f
        val y2 = h * (0.68f + 0.07f * kotlin.math.cos(phase * Math.PI * 2.0).toFloat())
        drawFairy(canvas, x2, y2, 0.58f, -phase * 360f)

        for (i in 0..5) {
            val t = (phase + i * 0.173f) % 1f
            val sx = (w * (0.10f + i * 0.16f) + t * w * 0.18f) % w
            val sy = h * (0.18f + (i % 3) * 0.27f) +
                kotlin.math.sin((phase * 6.28f + i).toDouble()).toFloat() * h * 0.035f
            val alpha = (90 + 130 * (0.5f + 0.5f *
                kotlin.math.sin((phase * 12.56f + i).toDouble()).toFloat())).toInt()
            paint.color = Color.argb(alpha, 255, 245, 190)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(sx, sy, resources.displayMetrics.density * 1.7f, paint)
            canvas.drawLine(sx - 4f, sy, sx + 4f, sy, paint)
            canvas.drawLine(sx, sy - 4f, sx, sy + 4f, paint)
        }
    }

    private fun drawFairy(canvas: Canvas, x: Float, y: Float, scale: Float, rotation: Float) {
        val save = canvas.save()
        canvas.translate(x, y)
        canvas.rotate(rotation * 0.12f)
        canvas.scale(scale, scale)
        val flap = kotlin.math.sin((phase * Math.PI * 8.0).toDouble()).toFloat()
        val wingSpread = 7f + kotlin.math.abs(flap) * 5f
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(175, 220, 245, 255)
        val leftWing = Path().apply {
            moveTo(-2f, -2f); cubicTo(-18f, -wingSpread - 13f, -22f, -wingSpread + 2f, -5f, 3f); close()
        }
        val rightWing = Path().apply {
            moveTo(2f, -2f); cubicTo(18f, -wingSpread - 13f, 22f, -wingSpread + 2f, 5f, 3f); close()
        }
        canvas.drawPath(leftWing, paint)
        canvas.drawPath(rightWing, paint)
        paint.color = Color.rgb(255, 218, 238)
        canvas.drawOval(RectF(-3.2f, -1f, 3.2f, 13f), paint)
        paint.color = Color.rgb(255, 232, 196)
        canvas.drawCircle(0f, -5f, 4.2f, paint)
        paint.color = Color.rgb(126, 65, 145)
        canvas.drawCircle(-1f, -8f, 3.8f, paint)
        paint.color = Color.rgb(255, 226, 105)
        val crown = Path().apply {
            moveTo(-3f, -9f); lineTo(-2f, -13f); lineTo(0f, -10f); lineTo(2f, -13f); lineTo(3f, -9f); close()
        }
        canvas.drawPath(crown, paint)
        paint.color = Color.rgb(255, 244, 160)
        paint.strokeWidth = 1.5f
        canvas.drawLine(3f, 5f, 10f, 0f, paint)
        canvas.drawCircle(11f, -1f, 2.3f, paint)
        canvas.restoreToCount(save)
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
        // جنيات متحركة فوق الصورة مع إبقاء الصورة واضحة.
        val fairyOverlay = FairyFlightView(ctx).apply { alpha = 0.92f }
        thumbFrame.addView(fairyOverlay, FrameLayout.LayoutParams(-1, -1))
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
