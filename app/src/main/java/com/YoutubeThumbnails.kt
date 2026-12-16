package com.haithem44.offlinetube

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import coil.map.Mapper
import coil.request.Options
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** يجلب الغلاف الأصلي من يوتيوب أو تيك توك مرة واحدة ويحفظه للعمل بدون إنترنت */
class YoutubeThumbnails(private val context: Context) {

    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    @Volatile private var stopped = false

    /** يجعل Coil يعرض الغلاف المحفوظ بدل لقطة الفيديو (إن وُجد) */
    class ThumbMapper(private val context: Context) : Mapper<Uri, File> {
        override fun map(data: Uri, options: Options): File? {
            if (data.authority != MediaStore.AUTHORITY) return null
            val id = data.lastPathSegment?.toLongOrNull() ?: return null
            return File(dir(context), "$id.jpg").takeIf { it.exists() }
        }
    }

    fun fetchMissing(videos: List<VideoItem>, onUpdate: () -> Unit) {
        if (stopped || !running.compareAndSet(false, true)) return
        worker.execute {
            var found = 0
            var errors = 0
            try {
                val folder = dir(context)
                for (v in videos) {
                    // 3 أخطاء متتالية تعني غالبًا عدم وجود إنترنت
                    if (stopped || errors >= 3) break
                    val image = File(folder, "${v.id}.jpg")
                    val none = File(folder, "${v.id}.none2")
                    if (image.exists() || none.exists()) continue
                    try {
                        val tiktok = tiktokId(v)
                        val ok = if (tiktok != null) downloadTiktok(tiktok, image)
                                 else findVideoId(v)?.let { download(it, image) } == true
                        if (ok) {
                            found++
                            if (found % 5 == 0) notifyUi(onUpdate)
                        } else {
                            none.createNewFile()
                        }
                        errors = 0
                        Thread.sleep(400)
                    } catch (_: Exception) {
                        errors++
                    }
                }
            } finally {
                running.set(false)
                if (found % 5 != 0) notifyUi(onUpdate)
            }
        }
    }

    fun stop() {
        stopped = true
        worker.shutdownNow()
    }

    private fun notifyUi(onUpdate: () -> Unit) {
        ui.post { if (!stopped) onUpdate() }
    }

    /** نقبل النتيجة فقط إذا تطابقت المدة (بفارق ثانيتين) حتى لا يظهر غلاف خاطئ */
    private fun findVideoId(v: VideoItem): String? {
        val query = v.title
            .replace('_', ' ')
            .replace(Regex("\\(\\d+\\)$|\\b(144|240|360|480|720|1080|1440|2160)p\\b"), " ")
            .trim()
        if (query.isEmpty() || v.duration <= 0) return null
        val handler = ServiceList.YouTube.searchQHFactory.fromQuery(query)
        val info = SearchInfo.getInfo(ServiceList.YouTube, handler)
        val seconds = v.duration / 1000
        val match = info.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .firstOrNull { Math.abs(it.duration - seconds) <= 2 }
            ?: return null
        return Regex("(?:v=|youtu\\.be/|shorts/)([A-Za-z0-9_-]{11})")
            .find(match.url)?.groupValues?.get(1)
    }

    /** رقم فيديو تيك توك (19 رقمًا) من اسم الملف إن وُجد */
    private fun tiktokId(v: VideoItem): String? {
        val name = context.contentResolver.query(
            v.uri, arrayOf(MediaStore.Video.Media.DISPLAY_NAME), null, null, null
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: return null
        return Regex("(?<!\\d)[67]\\d{18}(?!\\d)").find(name)?.value
    }

    private fun downloadTiktok(id: String, target: File): Boolean {
        val page = "https://www.tiktok.com/@_/video/$id"
        val conn = URL("https://www.tiktok.com/oembed?url=" + Uri.encode(page))
            .openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        val cover = try {
            val code = conn.responseCode
            if (code == 429 || code >= 500) throw IOException("HTTP $code")
            if (code != 200) return false
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                .optString("thumbnail_url")
        } finally {
            conn.disconnect()
        }
        return cover.isNotEmpty() && save(cover, target)
    }

    private fun download(videoId: String, target: File): Boolean =
        listOf("maxresdefault", "hq720", "mqdefault").any {
            save("https://i.ytimg.com/vi/$videoId/$it.jpg", target)
        }

    private fun save(url: String, target: File): Boolean {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        try {
            if (conn.responseCode != 200) return false
            val tmp = File(target.path + ".tmp")
            conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            return tmp.renameTo(target)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        fun dir(context: Context): File =
            File(context.filesDir, "yt_thumbs").apply { mkdirs() }
    }
}
