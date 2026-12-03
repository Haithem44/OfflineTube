package com.haithem44.offlinetube

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * يرسل إشعارًا دوريًا يقترح فيديو من مكتبتك (مثل يوتيوب):
 * - أحيانًا "تابع من حيث توقفت" لفيديو بدأت مشاهدته
 * - وغالبًا فيديو لم تشاهده بعد
 * لا يرسل بين 11 مساءً و8 صباحًا.
 */
class SuggestionWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    override fun doWork(): Result {
        try { suggest() } catch (_: Exception) {}
        return Result.success()
    }

    private class Vid(val id: Long, val title: String, val duration: Long)

    private fun suggest() {
        val ctx = applicationContext

        // ساعات الهدوء
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour >= QUIET_FROM || hour < QUIET_TO) return

        // الأذونات
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val readPerm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
                       else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(ctx, readPerm) != PackageManager.PERMISSION_GRANTED) return

        val folder = MainActivity.Prefs(ctx).folderPath.trimEnd('/')
        if (folder.isEmpty()) return

        // فيديوهات المجلد المختار (بدون المجلدات الفرعية) كما في MainActivity
        val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                         else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val esc = folder.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        @Suppress("DEPRECATION") val col = MediaStore.Video.Media.DATA
        val sel = "$col LIKE ? ESCAPE '\\' AND $col NOT LIKE ? ESCAPE '\\'"
        val args = arrayOf("$esc/%", "$esc/%/%")

        val videos = ArrayList<Vid>()
        ctx.contentResolver.query(
            collection,
            arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.TITLE, MediaStore.Video.Media.DURATION),
            sel, args, null
        )?.use { c ->
            val i0 = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val i1 = c.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
            val i2 = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            while (c.moveToNext()) {
                val dur = c.getLong(i2)
                if (dur > SHORTS_MAX_MS) videos.add(Vid(c.getLong(i0), c.getString(i1) ?: "فيديو", dur))
            }
        }
        if (videos.isEmpty()) return

        val store = PositionStore(ctx)
        store.load()
        val inProgress = videos.filter { val p = store.getPosition(it.id); p > 0L && p < it.duration }
        val fresh = videos.filter { !store.isWatched(it.id) && store.getPosition(it.id) == 0L }

        val continueMode = inProgress.isNotEmpty() && (fresh.isEmpty() || Math.random() < 0.35)
        val pick: Vid = when {
            continueMode -> inProgress.random()
            fresh.isNotEmpty() -> fresh.random()
            else -> videos.random()
        }

        val open = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_ID, pick.id)
        }
        val pi = PendingIntent.getActivity(
            ctx, pick.id.toInt(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "اقتراحات الفيديوهات", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }

        val head = if (continueMode) "تابع من حيث توقفت" else "قد يعجبك هذا الفيديو"
        val b = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(head)
            .setContentText(pick.title)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)

        val bmp = thumbnail(ctx, ContentUris.withAppendedId(collection, pick.id))
        if (bmp != null) {
            b.setLargeIcon(bmp)
            b.setStyle(NotificationCompat.BigPictureStyle().bigPicture(bmp).bigLargeIcon(null as Bitmap?))
        }
        nm.notify(NOTIF_ID, b.build())
    }

    private fun thumbnail(ctx: Context, uri: android.net.Uri): Bitmap? {
        try {
            if (Build.VERSION.SDK_INT >= 29) return ctx.contentResolver.loadThumbnail(uri, Size(640, 360), null)
        } catch (_: Exception) {}
        return try {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, uri)
                r.getFrameAtTime(1_000_000L)
            } finally { try { r.release() } catch (_: Exception) {} }
        } catch (_: Exception) { null }
    }

    companion object {
        const val EXTRA_OPEN_ID = "open_video_id"
        private const val CHANNEL_ID = "video_suggestions"
        private const val NOTIF_ID = 4242
        private const val WORK_NAME = "video_suggestions_work"
        private const val SHORTS_MAX_MS = 180_000L

        /** كل كم دقيقة يصل اقتراح (غيّر الرقم كما تريد، الحد الأدنى 15 دقيقة) */
        private const val INTERVAL_MINUTES = 25L
        private const val QUIET_FROM = 23   // لا إشعارات من 11 مساءً
        private const val QUIET_TO = 8      // حتى 8 صباحًا

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequest.Builder(SuggestionWorker::class.java, INTERVAL_MINUTES, TimeUnit.MINUTES)
                .setInitialDelay(INTERVAL_MINUTES, TimeUnit.MINUTES)
                .build()
            // UPDATE: إن كان مجدولًا سابقًا بمدة أخرى (8 ساعات) تُستبدل بالمدة الجديدة
            WorkManager.getInstance(ctx.applicationContext)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
