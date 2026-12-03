package com.haithem44.offlinetube

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2

/** سلايدر صور بتمرير تلقائي ونقاط مؤشر. الصور من res/drawable. */
class ImageSlider(ctx: Context, private val images: List<Int>) : FrameLayout(ctx) {

    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val pager = ViewPager2(ctx)
    private val dots = LinearLayout(ctx)
    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    private val auto = object : Runnable {
        override fun run() {
            if (images.size > 1) {
                pager.setCurrentItem((pager.currentItem + 1) % images.size, true)
            }
            handler.postDelayed(this, 4000)
        }
    }

    init {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat())
            }
        }

        pager.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
                val iv = ImageView(p.context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = ViewGroup.LayoutParams(-1, -1)
                }
                return object : RecyclerView.ViewHolder(iv) {}
            }

            override fun onBindViewHolder(h: RecyclerView.ViewHolder, i: Int) {
                (h.itemView as ImageView).setImageResource(images[i])
            }

            override fun getItemCount() = images.size
        }
        addView(pager, LayoutParams(-1, -1))

        dots.orientation = LinearLayout.HORIZONTAL
        for (i in images.indices) {
            dots.addView(View(ctx), LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginStart = dp(3); marginEnd = dp(3)
            })
        }
        addView(
            dots,
            LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(8) }
        )
        paintDots(0)

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = paintDots(position)
        })
    }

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
        handler.postDelayed(auto, 4000)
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
