package com.haithem44.offlinetube

import android.content.Context
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View

/** تكبير الفيديو بإصبعين حتى 6 مرات، مع تحريك الصورة بالإصبعين. */
class ZoomHelper(context: Context, private val video: View) {

    private val maxZoom = 6f
    private var zoom = 1f
    private var zooming = false
    private var lastX = 0f
    private var lastY = 0f

    val isZoomed: Boolean get() = zoom > 1f

    init {
        // عند تدوير الشاشة أو تغيّر حجم الفيديو نرجع للحجم الطبيعي
        video.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) reset()
        }
    }

    private val detector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val old = zoom
                zoom = (zoom * d.scaleFactor).coerceIn(1f, maxZoom)
                // التكبير حول المكان الذي بين الإصبعين
                val location = IntArray(2)
                (video.parent as View).getLocationInWindow(location)
                val fromCenterX = d.focusX - (location[0] + video.left + video.width / 2f)
                val fromCenterY = d.focusY - (location[1] + video.top + video.height / 2f)
                val ratio = zoom / old
                move(
                    fromCenterX - (fromCenterX - video.translationX) * ratio,
                    fromCenterY - (fromCenterY - video.translationY) * ratio
                )
                return true
            }
        }
    ).apply { isQuickScaleEnabled = false }

    private fun move(x: Float, y: Float) {
        val maxX = video.width * (zoom - 1f) / 2f
        val maxY = video.height * (zoom - 1f) / 2f
        video.scaleX = zoom
        video.scaleY = zoom
        video.translationX = x.coerceIn(-maxX, maxX)
        video.translationY = y.coerceIn(-maxY, maxY)
    }

    /** يُستدعى من dispatchTouchEvent؛ لمسة الإصبع الواحد تبقى للأزرار كالمعتاد. */
    fun dispatch(event: MotionEvent, normal: (MotionEvent) -> Boolean): Boolean {
        detector.onTouchEvent(event)

        if (event.actionMasked == MotionEvent.ACTION_DOWN) zooming = false

        if (event.pointerCount > 1) {
            if (!zooming) {
                // إلغاء لمسة الإصبع الأول حتى لا تُحسب ضغطة
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                normal(cancel)
                cancel.recycle()
                zooming = true
            }
            val x = (event.getX(0) + event.getX(1)) / 2f
            val y = (event.getY(0) + event.getY(1)) / 2f
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                move(video.translationX + x - lastX, video.translationY + y - lastY)
            }
            lastX = x
            lastY = y
        }

        return if (zooming) true else normal(event)
    }

    /** يُعيد الحجم الطبيعي، مثلًا عند تشغيل فيديو آخر أو تدوير الشاشة. */
    fun reset() {
        zoom = 1f
        move(0f, 0f)
    }
}
