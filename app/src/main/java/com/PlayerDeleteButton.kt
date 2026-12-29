package com.haithem44.offlinetube

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout

/** سلة بإحساس ثلاثي الأبعاد: جسم مرجاني وغطاء ذهبي مائل. */
private class SoftTrashIcon : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun gradient(top: String, bottom: String, y1: Float, y2: Float) =
        LinearGradient(0f, y1, 0f, y2, Color.parseColor(top), Color.parseColor(bottom), Shader.TileMode.CLAMP)

    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)

        // الجسم
        val body = Path().apply {
            moveTo(4.5f, 10f); lineTo(19.5f, 10f); lineTo(17.8f, 20f)
            quadTo(17.4f, 22.5f, 12f, 22.5f)
            quadTo(6.6f, 22.5f, 6.2f, 20f); close()
        }
        paint.shader = gradient("#FF8A65", "#D84363", 10f, 22.5f)
        canvas.drawPath(body, paint)

        // فتحة السلة
        paint.shader = null
        paint.color = Color.parseColor("#8E2442")
        canvas.drawOval(RectF(4.5f, 8.5f, 19.5f, 11.5f), paint)

        // لمعة وخطّان
        paint.color = Color.parseColor("#B3FFFFFF")
        canvas.drawRoundRect(RectF(9f, 13.5f, 10.6f, 19.5f), 0.8f, 0.8f, paint)
        canvas.drawRoundRect(RectF(13.4f, 13.5f, 15f, 19.5f), 0.8f, 0.8f, paint)

        // الغطاء المائل
        canvas.rotate(-12f, 12f, 6f)
        paint.color = Color.BLACK // لون معتم قبل التدرج
        paint.shader = gradient("#FFE082", "#FFB300", 2f, 8f)
        canvas.drawRoundRect(RectF(3.5f, 5f, 20.5f, 8f), 1.5f, 1.5f, paint)
        canvas.drawCircle(12f, 3.8f, 1.8f, paint)
        paint.shader = null
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** زر حذف صغير، يضاف إلى صف الأزرار السفلي. */
fun addPlayerDeleteButton(activity: Activity, row: LinearLayout, onDelete: () -> Unit): View {
    val density = activity.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()

    val button = ImageView(activity).apply {
        setImageDrawable(SoftTrashIcon())
        setPadding(dp(8), dp(8), dp(8), dp(8))
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#333333"))
        }
        contentDescription = "حذف الفيديو"
        setOnClickListener {
            AlertDialog.Builder(activity)
                .setMessage("هل تريد حذف هذا الفيديو من الهاتف؟")
                .setPositiveButton("حذف") { _, _ -> onDelete() }
                .setNegativeButton("إلغاء", null)
                .show()
        }
    }
    row.addView(button, 0, LinearLayout.LayoutParams(dp(40), dp(40)).apply {
        setMargins(dp(6), 0, dp(6), 0)
        gravity = android.view.Gravity.CENTER_VERTICAL
    })
    return button
}
