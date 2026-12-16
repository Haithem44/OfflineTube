package com.haithem44.offlinetube

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

/** يستقبل المنبّه كل 25 دقيقة، ويعيد جدولة التالي، ثم يرسل الاقتراح. وبعد إعادة تشغيل الهاتف يعيد الجدولة. */
class SuggestionAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> SuggestionAlarm.ensureScheduled(app)
            else -> {
                SuggestionAlarm.scheduleNext(app)
                WorkManager.getInstance(app).enqueue(OneTimeWorkRequestBuilder<SuggestionWorker>().build())
            }
        }
    }
}

object SuggestionAlarm {
    const val ACTION = "com.haithem44.offlinetube.SUGGEST"

    /** كل كم دقيقة يصل اقتراح (ثابتة) */
    const val INTERVAL_MINUTES = 25L
    private const val INTERVAL_MS = INTERVAL_MINUTES * 60_000L

    private const val PREF = "suggest_alarm"
    private const val KEY_NEXT = "next"
    private const val REQ = 7

    private fun intent(ctx: Context) =
        Intent(ctx, SuggestionAlarmReceiver::class.java).setAction(ACTION)

    /** يجدول المنبّه فقط إن لم يكن مجدولًا (حتى لا يتأخر الموعد كلما فتحت التطبيق). */
    fun ensureScheduled(ctx: Context) {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val next = sp.getLong(KEY_NEXT, 0L)
        val exists = PendingIntent.getBroadcast(
            ctx, REQ, intent(ctx), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) != null
        if (next > System.currentTimeMillis() && exists) return
        scheduleNext(ctx)
    }

    /** يحدد الموعد التالي على نفس الشبكة الزمنية (كل 25 دقيقة بالضبط). */
    fun scheduleNext(ctx: Context) {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = sp.getLong(KEY_NEXT, 0L)
        var next = if (last <= 0L) now + INTERVAL_MS else last + INTERVAL_MS
        while (next <= now + 1000L) next += INTERVAL_MS

        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            ctx, REQ, intent(ctx), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        }
        sp.edit().putLong(KEY_NEXT, next).apply()
    }
}
