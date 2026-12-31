package com.haithem44.offlinetube

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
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
    override val cacheKey = "natural-clarity-v2"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        val src = IntArray(w * h)
        input.getPixels(src, 0, w, 0, 0, w, h)
        val out = src.copyOf()
        val amount = 0.16f
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                var color = 0xFF shl 24
                for (shift in CHANNEL_SHIFTS) {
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

    private val CHANNEL_SHIFTS = intArrayOf(16, 8, 0)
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
            // توازن طبيعي: إزالة البهتان برفع بسيط للتباين والتشبّع دون تغيير ألوان البشرة بقوة.
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply {
                setSaturation(1.07f)
                postConcat(ColorMatrix(floatArrayOf(
                    1.07f, 0f, 0f, 0f, 2f,
                    0f, 1.07f, 0f, 0f, 2f,
                    0f, 0f, 1.07f, 0f, 2f,
                    0f, 0f, 0f, 1f, 0f
                )))
            })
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


        val holder = VH(card, thumbFrame, thumb, title, duration, bar, badge)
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
            // نختار لقطة من ثلث الفيديو بدل أول ثانية؛ غالبًا تكون أوضح وتمثل المحتوى أفضل.
            videoFrameMillis((v.duration / 3L).coerceAtLeast(0L))
            videoFrameOption(MediaMetadataRetriever.OPTION_CLOSEST)
            bitmapConfig(Bitmap.Config.ARGB_8888)
            transformations(SharpenTransformation)
            // فك الصورة بحجم أكبر قليلًا من العرض النهائي لتحسين الحواف عند تصغيرها.
            val decodeWidth = (w * 1.25f).toInt().coerceAtLeast(w)
            size(decodeWidth, decodeWidth * 9 / 16)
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
