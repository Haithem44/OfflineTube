package com.haithem44.offlinetube

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil.ImageLoader
import coil.load
import coil.request.videoFrameMillis

/** سلايدر يعرض لقطات من فيديوهاتك. الضغط على الصورة يفتح الفيديو. */
class ImageSlider(
    ctx: Context,
    private val imageLoader: ImageLoader,
    private val onClick: (VideoItem) -> Unit,
    /** يُستدعى عند الوصول لآخر صورة: ضع فيه دفعة جديدة من فيديوهات لم تُعرض بعد */
    private val onNeedMore: () -> Unit
) : FrameLayout(ctx) {

    private companion object {
        /** مدة بقاء كل فيديو: 5 ثوانٍ */
        const val INTERVAL_MS = 5000L
    }

    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val items = ArrayList<VideoItem>()
    private val pager = ViewPager2(ctx)
    private val dots = LinearLayout(ctx)
    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    private val auto = object : Runnable {
        override fun run() {
            if (items.size > 1) {
                if (pager.currentItem < items.size - 1) {
                    pager.setCurrentItem(pager.currentItem + 1, true)
                } else {
                    // انتهت الدفعة: نطلب فيديوهات جديدة بدل الرجوع للأولى
                    onNeedMore()
                }
            }
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    private val sliderAdapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
            val c = p.context
            val root = FrameLayout(c).apply { layoutParams = ViewGroup.LayoutParams(-1, -1) }

            val iv = ImageView(c).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                tag = "img"
            }
            root.addView(iv, FrameLayout.LayoutParams(-1, -1))

            val shade = View(c).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.BOTTOM_TOP,
                    intArrayOf(Color.parseColor("#CC000000"), Color.TRANSPARENT)
                )
            }
            root.addView(shade, FrameLayout.LayoutParams(-1, dp(80), Gravity.BOTTOM))

            val title = TextView(c).apply {
                setTextColor(Color.WHITE); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                tag = "title"
            }
            root.addView(
                title,
                FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                    setMargins(dp(12), 0, dp(12), dp(24))
                }
            )

            val holder = object : RecyclerView.ViewHolder(root) {}
            root.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION && pos < items.size) onClick(items[pos])
            }
            return holder
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
            val v = items[i]
            val root = h.itemView as FrameLayout
            root.findViewWithTag<TextView>("title").text = v.title
            root.findViewWithTag<ImageView>("img").load(v.uri, imageLoader) {
                // لقطة من ربع الفيديو (تتجنب الشاشة السوداء في البداية)
                videoFrameMillis((v.duration / 4).coerceIn(1000L, 60_000L))
                size(800, 450)
                placeholder(ColorDrawable(Color.parseColor("#2A2A2A")))
                error(ColorDrawable(Color.parseColor("#2A2A2A")))
                crossfade(200)
            }
        }

        override fun getItemCount() = items.size
    }

    init {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat())
            }
        }

        pager.adapter = sliderAdapter
        addView(pager, LayoutParams(-1, -1))

        dots.orientation = LinearLayout.HORIZONTAL
        addView(
            dots,
            LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(8) }
        )

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = paintDots(position)
        })
    }

    /** يحدّث الفيديوهات المعروضة. لا يفعل شيئًا إن لم تتغير القائمة (حتى لا يرجع السلايدر للأول). */
    fun setVideos(list: List<VideoItem>, force: Boolean = false) {
        if (!force && items.map { it.id } == list.map { it.id }) return
        items.clear()
        items.addAll(list)
        sliderAdapter.notifyDataSetChanged()

        dots.removeAllViews()
        for (i in items.indices) {
            dots.addView(View(context), LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginStart = dp(3); marginEnd = dp(3)
            })
        }
        paintDots(0)
        if (items.isNotEmpty()) pager.setCurrentItem(0, false)
    }

    fun hasItems(): Boolean = items.isNotEmpty()

    private fun paintDots(sel: Int) {
        for (i in 0 until dots.childCount) {
            dots.getChildAt(i).background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (i == sel) Color.parseColor("#FF0000") else Color.parseColor("#88FFFFFF"))
            }
        }
    }

    private fun start() {
        if (running) return
        running = true
        handler.postDelayed(auto, INTERVAL_MS)
    }

    private fun stop() {
        running = false
        handler.removeCallbacks(auto)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); start() }
    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) start() else stop()
    }
}
