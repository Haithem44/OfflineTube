package com.haithem44.offlinetube

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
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
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.ImageLoader
import coil.load
import coil.request.videoFrameMillis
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

/** أيقونة خطية مرسومة بالكود (سلة أو ✕) دون الحاجة لملفات موارد. */
private class ActionIcon(private val cross: Boolean, density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#FF6B6B")
    }

    override fun draw(canvas: Canvas) {
        // الرسم على شبكة 24×24 ثم تكبيرها حسب حجم الأيقونة
        val k = bounds.width() / 24f
        val path = Path()
        fun move(x: Float, y: Float) = path.moveTo(bounds.left + x * k, bounds.top + y * k)
        fun line(x: Float, y: Float) = path.lineTo(bounds.left + x * k, bounds.top + y * k)

        if (cross) {
            move(6f, 6f); line(18f, 18f)
            move(18f, 6f); line(6f, 18f)
        } else {
            move(3f, 6f); line(21f, 6f)                                   // الغطاء
            move(9f, 6f); line(9f, 3f); line(15f, 3f); line(15f, 6f)      // المقبض
            move(5.5f, 6f); line(7f, 21f); line(17f, 21f); line(18.5f, 6f) // الجسم
            move(10f, 10f); line(10f, 17f)
            move(14f, 10f); line(14f, 17f)
        }
        canvas.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

class VideoAdapter(
    private val style: Style,
    private val imageLoader: ImageLoader,
    private val onClick: (VideoItem) -> Unit,
    private val onDelete: (VideoItem) -> Unit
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
        val thumb: ImageView,
        val title: TextView,
        val duration: TextView,
        val bar: ProgressBar,
        val delete: ImageView,
        val badge: TextView
    ) : RecyclerView.ViewHolder(card)

    init { setHasStableIds(true) }

    override fun getItemId(position: Int): Long = getItem(position).video.id

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx: Context = parent.context
        val s = style

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(s.dp(8), s.dp(8), s.dp(8), s.dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1A1A1A")); cornerRadius = s.dp(14).toFloat()
            }
            layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                setMargins(s.dp(8), s.dp(6), s.dp(8), s.dp(6))
            }
        }

        val thumb = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            // ترشيح الصورة عند تغيير حجمها لتقليل الحواف الخشنة.
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, s.dp(10).toFloat())
                }
            }
        }
        val thumbW = s.screenWidth - s.dp(32)
        val thumbFrame = FrameLayout(ctx)
        thumbFrame.addView(thumb, FrameLayout.LayoutParams(-1, -1))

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
        card.addView(bottom, LinearLayout.LayoutParams(-1, -2).apply { topMargin = s.dp(8) })

        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bottom.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

        val title = TextView(ctx).apply {
            setTextColor(Color.WHITE); textSize = 15f; typeface = s.bold
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        info.addView(title)

        val duration = TextView(ctx).apply {
            setTextColor(s.gray); textSize = 12f; typeface = s.regular
            setPadding(0, s.dp(4), 0, 0)
        }
        info.addView(duration)

        val bar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = ColorStateList.valueOf(s.red)
            visibility = View.GONE
        }
        info.addView(bar, LinearLayout.LayoutParams(-1, s.dp(6)).apply { topMargin = s.dp(6) })

        // زر أيقونة صغير: دائرة خفيفة 28dp مع تأثير موجة
        val delete = ImageView(ctx).apply {
            setPadding(s.dp(7), s.dp(7), s.dp(7), s.dp(7))
            val circle = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#262626"))
            }
            background = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#55FF4D4D")), circle, null)
            isClickable = true
            isFocusable = true
        }
        bottom.addView(delete, LinearLayout.LayoutParams(s.dp(28), s.dp(28)).apply { marginStart = s.dp(8) })

        val holder = VH(card, thumb, title, duration, bar, delete, badge)
        card.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onClick(getItem(pos).video)
        }
        delete.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onDelete(getItem(pos).video)
        }
        return holder
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        val row = getItem(position)
        val v = row.video

        h.title.text = v.title
        h.duration.text = formatDuration(v.duration)
        h.badge.visibility = if (row.watched) View.VISIBLE else View.GONE
        h.delete.setImageDrawable(ActionIcon(row.removeOnly, style.density))
        h.delete.contentDescription = if (row.removeOnly) "إزالة من تابع المشاهدة" else "حذف الفيديو"

        if (row.position > 0L && v.duration > 0L) {
            h.bar.max = v.duration.toInt()
            h.bar.progress = row.position.toInt()
            h.bar.visibility = View.VISIBLE
        } else {
            h.bar.visibility = View.GONE
        }

        // Coil يلغي الطلب تلقائيًا عند إعادة استخدام الـ ViewHolder، ويخزّن الصور في الذاكرة
        val w = style.screenWidth - style.dp(32)
        h.thumb.load(v.uri, imageLoader) {
            // استخراج الإطار بدقة أعلى من مساحة العرض ثم تصغيره بسلاسة على الشاشة.
            // جودة الصورة تظل مرتبطة بدقة الفيديو الأصلي.
            videoFrameMillis(1000)
            size(w * 2, (w * 9 / 16) * 2)
            placeholder(ColorDrawable(Color.parseColor("#2A2A2A")))
            error(ColorDrawable(Color.parseColor("#2A2A2A")))
            crossfade(180)
        }
    }

    private fun formatDuration(ms: Long): String {
        val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%02d:%02d", m, sec)
    }
}
