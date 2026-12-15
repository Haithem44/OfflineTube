package com.haithem44.offlinetube

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

/** Downloader مطلوب لتهيئة NewPipe قبل أي استخراج (جلب الجودات والتعليقات). */
class SimpleDownloader : Downloader() {
    override fun execute(request: Request): Response {
        val conn = URL(request.url()).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20000
            conn.readTimeout = 20000
            conn.requestMethod = request.httpMethod()
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0")
            for ((k, values) in request.headers()) {
                if (k.equals("Accept-Encoding", true)) continue
                conn.setRequestProperty(k, values.joinToString(", "))
            }
            val data = request.dataToSend()
            if (data != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(data) }
            }
            val code = conn.responseCode
            if (code == 429) throw ReCaptchaException("reCaptcha Challenge requested", request.url())
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val headers = HashMap<String, List<String>>()
            for ((k, v) in conn.headerFields) { if (k != null) headers[k] = v }
            return Response(code, conn.responseMessage, headers, body, conn.url.toString())
        } finally {
            conn.disconnect()
        }
    }
}

/** تقدّم ملف واحد (فيديو أو صوت): حجمه، وأين وصل كل جزء منه */
class FilePart {
    @Volatile var size = -1L
    @Volatile var pos: AtomicLongArray? = null   // null = الخادم لا يدعم الاستكمال

    fun start(i: Int): Long = i * (size / pos!!.length())
    fun end(i: Int): Long = if (i == pos!!.length() - 1) size - 1 else start(i + 1) - 1
    fun done(): Long {
        val p = pos ?: return 0L
        return (0 until p.length()).sumOf { p.get(it) - start(it) }
    }
}

/** الرابط انتهت صلاحيته ويحتاج إلى تجديد */
private class LinkExpired(code: Int) : IOException("انتهت صلاحية الرابط (HTTP $code)")

class DownloadTask(
    val id: Int, val title: String, @Volatile var url: String, val fileName: String,
    @Volatile var audioUrl: String? = null, val pageUrl: String? = null
) {
    companion object {
        const val QUEUED = 0; const val DOWNLOADING = 1; const val SAVING = 2
        const val DONE = 3; const val FAILED = 4; const val CANCELED = 5; const val PAUSED = 6
    }
    @Volatile var state = QUEUED
    @Volatile var total = -1L
    @Volatile var segments = 1
    @Volatile var error: String? = null
    val downloaded = AtomicLong(0L)
    val abort = AtomicBoolean(false)
    val cancelled = AtomicBoolean(false)
    val paused = AtomicBoolean(false)
    @Volatile var expired = false
    val video = FilePart()
    val audio = FilePart()
    val isActive: Boolean get() = state == QUEUED || state == DOWNLOADING || state == SAVING
}

/** مدير تنزيل على مستوى التطبيق: عدة فيديوهات معًا، وكل فيديو يُقسَّم إلى 6 أجزاء متوازية. */
object DownloadCenter {
    const val SEGMENTS = 6
    private const val UA = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private val executor = Executors.newCachedThreadPool()
    private var appCtx: Context? = null
    private var nextId = 1
    val tasks = CopyOnWriteArrayList<DownloadTask>()

    fun init(ctx: Context) {
        if (appCtx != null) return
        appCtx = ctx.applicationContext
        restore()
    }

    @Synchronized
    fun enqueue(title: String, url: String, ext: String, audioUrl: String? = null, pageUrl: String? = null): DownloadTask {
        val safe = title.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").trim().take(80).ifEmpty { "video" }
        val t = DownloadTask(nextId++, title, url, "$safe.$ext", audioUrl, pageUrl)
        tasks.add(0, t)
        save(t)
        executor.execute { process(t) }
        return t
    }

    fun pause(t: DownloadTask) {
        if (t.state != DownloadTask.QUEUED && t.state != DownloadTask.DOWNLOADING) return
        t.paused.set(true); t.abort.set(true)
    }

    @Synchronized
    fun resume(t: DownloadTask) {
        if (t.state != DownloadTask.PAUSED && t.state != DownloadTask.FAILED) return
        t.paused.set(false); t.abort.set(false); t.cancelled.set(false)
        t.error = null
        t.state = DownloadTask.QUEUED
        executor.execute { process(t) }
    }

    fun cancel(t: DownloadTask) { t.cancelled.set(true); t.abort.set(true) }
    fun remove(t: DownloadTask) { if (!t.isActive) { tasks.remove(t); deleteFiles(t) } }

    // ───── حفظ التقدّم على الجهاز حتى يبقى بعد إغلاق التطبيق ─────

    private fun dir(): File = File(appCtx!!.filesDir, "downloads").apply { mkdirs() }
    private fun partFile(t: DownloadTask, kind: String) = File(dir(), "${t.id}_$kind.part")
    private fun metaFile(t: DownloadTask) = File(dir(), "${t.id}.json")

    private fun deleteFiles(t: DownloadTask) {
        metaFile(t).delete()
        partFile(t, "v").delete(); partFile(t, "a").delete()
        File(dir(), "${t.id}_o.mp4").delete()
        File(dir(), "${t.id}_o.webm").delete()
    }

    private fun partToJson(p: FilePart): JSONObject {
        val o = JSONObject().put("size", p.size)
        p.pos?.let { a -> o.put("pos", JSONArray((0 until a.length()).map { a.get(it) })) }
        return o
    }

    private fun partFromJson(p: FilePart, o: JSONObject) {
        p.size = o.optLong("size", -1L)
        val a = o.optJSONArray("pos") ?: return
        p.pos = AtomicLongArray(LongArray(a.length()) { a.getLong(it) })
    }

    private fun save(t: DownloadTask) {
        synchronized(t) {
            try {
                val o = JSONObject()
                    .put("id", t.id).put("title", t.title).put("url", t.url).put("file", t.fileName)
                    .put("audioUrl", t.audioUrl ?: "").put("pageUrl", t.pageUrl ?: "")
                    .put("total", t.total).put("failed", t.state == DownloadTask.FAILED)
                    .put("error", t.error ?: "")
                    .put("video", partToJson(t.video)).put("audio", partToJson(t.audio))
                val tmp = File(dir(), "${t.id}.tmp")
                tmp.writeText(o.toString())
                tmp.renameTo(metaFile(t))
            } catch (_: Exception) {}
        }
    }

    private fun restore() {
        val files = dir().listFiles { f -> f.name.endsWith(".json") } ?: return
        for (f in files.sortedBy { it.nameWithoutExtension.toIntOrNull() ?: 0 }) {
            try {
                val o = JSONObject(f.readText())
                val t = DownloadTask(
                    o.getInt("id"), o.getString("title"), o.getString("url"), o.getString("file"),
                    o.optString("audioUrl").ifEmpty { null }, o.optString("pageUrl").ifEmpty { null }
                )
                t.total = o.optLong("total", -1L)
                partFromJson(t.video, o.getJSONObject("video"))
                partFromJson(t.audio, o.getJSONObject("audio"))
                t.downloaded.set(t.video.done() + t.audio.done())
                t.error = o.optString("error").ifEmpty { null }
                t.state = if (o.optBoolean("failed")) DownloadTask.FAILED else DownloadTask.PAUSED
                tasks.add(0, t)
                nextId = maxOf(nextId, t.id + 1)
            } catch (_: Exception) { f.delete() }
        }
    }

    private fun fail(t: DownloadTask, e: Exception) {
        if (t.cancelled.get() || t.paused.get()) return
        if (t.abort.compareAndSet(false, true)) {
            t.expired = e is LinkExpired
            t.error = e.message ?: e.javaClass.simpleName
        }
    }

    /** يجهّز ملف الجزء: يحتفظ بما نزل سابقًا إن كان صالحًا، وإلا يبدأ من الصفر */
    private fun prepare(part: FilePart, tmp: File, info: Pair<Long, Boolean>) {
        val (size, ranges) = info
        if (ranges && size > 0) {
            if (part.pos != null && part.size == size && tmp.length() == size) return
            tmp.delete()
            RandomAccessFile(tmp, "rw").use { it.setLength(size) }
            part.size = size
            val n = if (size > 1_000_000L) SEGMENTS else 1
            part.pos = AtomicLongArray(LongArray(n) { it * (size / n) })
        } else {
            tmp.delete()
            part.size = size
            part.pos = null
        }
    }

    private fun fetchFile(t: DownloadTask, url: String, tmp: File, part: FilePart) {
        val n = part.pos?.length() ?: 1
        t.segments = n
        val futures = (0 until n).map { i ->
            executor.submit {
                try { downloadRange(t, url, tmp, part, i) } catch (e: Exception) { fail(t, e) }
            }
        }
        // نحفظ التقدّم دوريًا أثناء التنزيل
        while (futures.any { !it.isDone }) {
            Thread.sleep(500)
            save(t)
        }
    }

    /** يجلب روابط جديدة لنفس الجودة (بنفس itag) عندما تنتهي صلاحية القديمة */
    private fun refreshLinks(t: DownloadTask) {
        val page = t.pageUrl ?: throw IOException("انتهت صلاحية الرابط، ابدأ التحميل من جديد")
        val info = StreamInfo.getInfo(ServiceList.YouTube, page)
        val fresh = info.videoOnlyStreams.map { it.content } +
            info.videoStreams.map { it.content } + info.audioStreams.map { it.content }
        fun itag(u: String) = Regex("[?&]itag=(\\d+)").find(u)?.groupValues?.get(1)
        fun match(old: String): String {
            val tag = itag(old)
            return fresh.firstOrNull { tag != null && itag(it) == tag }
                ?: throw IOException("الجودة نفسها لم تعد متاحة")
        }
        t.url = match(t.url)
        t.audioUrl?.let { t.audioUrl = match(it) }
        save(t)
    }

    private fun transfer(t: DownloadTask, vTmp: File, aTmp: File) {
        val v = probe(t.url)
        val a = t.audioUrl?.let { probe(it) }
        if (t.abort.get()) return
        prepare(t.video, vTmp, v)
        if (a != null) prepare(t.audio, aTmp, a)
        t.total = if (v.first > 0 && (a == null || a.first > 0)) v.first + (a?.first ?: 0L) else -1L
        t.downloaded.set(t.video.done() + t.audio.done())
        t.state = DownloadTask.DOWNLOADING
        save(t)

        fetchFile(t, t.url, vTmp, t.video)
        val audioUrl = t.audioUrl
        if (audioUrl != null && !t.abort.get()) fetchFile(t, audioUrl, aTmp, t.audio)
    }

    private fun process(t: DownloadTask) {
        val ctx = appCtx ?: return
        val vTmp = partFile(t, "v")
        val aTmp = partFile(t, "a")
        // امتداد الملف النهائي المدموج: webm لـ VP9+Opus، وإلا mp4
        val oTmp = File(dir(), "${t.id}_o.${t.fileName.substringAfterLast('.')}")
        var result = DownloadTask.FAILED
        try {
            var refreshed = false
            while (true) {
                t.expired = false
                try { transfer(t, vTmp, aTmp) } catch (e: LinkExpired) { fail(t, e) }
                if (!t.expired || refreshed || t.paused.get() || t.cancelled.get()) break
                refreshed = true
                t.abort.set(false); t.error = null
                // قد يضغط المستخدم إيقاف في هذه اللحظة
                if (t.paused.get() || t.cancelled.get()) { t.abort.set(true); break }
                refreshLinks(t)
            }

            if (t.cancelled.get()) result = DownloadTask.CANCELED
            else if (t.paused.get()) result = DownloadTask.PAUSED
            else if (!t.abort.get()) {
                t.state = DownloadTask.SAVING
                val finalFile = if (t.audioUrl != null) { mux(vTmp, aTmp, oTmp); oTmp } else vTmp
                saveToGallery(ctx, t, finalFile)
                result = DownloadTask.DONE
            }
        } catch (e: Exception) {
            result = when {
                t.cancelled.get() -> DownloadTask.CANCELED
                t.paused.get() -> DownloadTask.PAUSED
                else -> { t.error = e.message ?: e.javaClass.simpleName; DownloadTask.FAILED }
            }
        } finally {
            oTmp.delete()
            // الأجزاء تُحذف فقط عند الاكتمال أو الإلغاء، وتبقى للإيقاف المؤقت والفشل
            t.state = result
            if (result == DownloadTask.DONE || result == DownloadTask.CANCELED) deleteFiles(t)
            else save(t)
        }
    }

    /** دمج مسار الفيديو مع مسار الصوت في ملف واحد: WebM (VP9+Opus) أو MP4 (H.264+AAC) حسب امتداد الملف */
    private fun mux(video: File, audio: File, out: File) {
        val vEx = MediaExtractor()
        val aEx = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            vEx.setDataSource(video.path)
            aEx.setDataSource(audio.path)
            val vi = findTrack(vEx, "video/")
            val ai = findTrack(aEx, "audio/")
            if (vi < 0 || ai < 0) throw IOException("تعذّر دمج الصوت والصورة (صيغة غير مدعومة)")
            vEx.selectTrack(vi); aEx.selectTrack(ai)
            val webm = out.name.endsWith(".webm")
            muxer = MediaMuxer(
                out.path,
                if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )
            val vt = muxer.addTrack(vEx.getTrackFormat(vi))
            val at = muxer.addTrack(aEx.getTrackFormat(ai))
            muxer.start()
            copyTrack(vEx, muxer, vt)
            copyTrack(aEx, muxer, at)
            muxer.stop()
        } finally {
            try { vEx.release() } catch (_: Exception) {}
            try { aEx.release() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun findTrack(ex: MediaExtractor, prefix: String): Int {
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME)?.startsWith(prefix) == true) return i
        }
        return -1
    }

    private fun copyTrack(ex: MediaExtractor, muxer: MediaMuxer, track: Int) {
        val buf = ByteBuffer.allocate(8 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            buf.clear()
            val size = ex.readSampleData(buf, 0)
            if (size < 0) break
            val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            info.set(0, size, ex.sampleTime, flags)
            muxer.writeSampleData(track, buf, info)
            ex.advance()
        }
    }

    /** يرجع (الحجم الكلي، هل الخادم يدعم Range) */
    private fun probe(url: String): Pair<Long, Boolean> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000; c.readTimeout = 15000
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Range", "bytes=0-0")
            c.connect()
            val code = c.responseCode
            if (code == 206) {
                val total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
                if (total > 0) return Pair(total, true)
            }
            if (code == 403 || code == 410) throw LinkExpired(code)
            if (code in 200..299) return Pair(c.contentLengthLong, false)
            throw IOException("HTTP $code")
        } finally { c.disconnect() }
    }

    private fun downloadRange(t: DownloadTask, url: String, file: File, part: FilePart, i: Int) {
        val positions = part.pos
        val end = if (positions != null) part.end(i) else -1L
        var attempt = 0
        while (!t.abort.get()) {
            var pos = positions?.get(i) ?: 0L
            if (positions != null && pos > end) return   // هذا الجزء اكتمل سابقًا
            var conn: HttpURLConnection? = null
            try {
                conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000; conn.readTimeout = 20000
                conn.setRequestProperty("User-Agent", UA)
                if (positions != null) conn.setRequestProperty("Range", "bytes=$pos-$end")
                conn.connect()
                val code = conn.responseCode
                if (code == 403 || code == 410) throw LinkExpired(code)
                if (positions != null && code != 206) throw IOException("HTTP $code")
                if (positions == null && code !in 200..299) throw IOException("HTTP $code")
                conn.inputStream.use { input ->
                    RandomAccessFile(file, "rw").use { raf ->
                        raf.seek(pos)
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (t.abort.get()) return
                            val n = input.read(buf)
                            if (n < 0) break
                            raf.write(buf, 0, n)
                            pos += n
                            positions?.set(i, pos)
                            t.downloaded.addAndGet(n.toLong())
                            attempt = 0
                        }
                    }
                }
                if (positions == null || pos > end) return
                throw IOException("انقطع الاتصال")
            } catch (e: Exception) {
                if (t.abort.get()) return
                if (e is LinkExpired || positions == null || ++attempt >= 4) throw e
                Thread.sleep(1000L * attempt)
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun saveToGallery(ctx: Context, t: DownloadTask, src: File) {
        val mime = if (t.fileName.endsWith(".webm")) "video/webm" else "video/mp4"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, t.fileName)
                put(MediaStore.Video.Media.MIME_TYPE, mime)
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/TubeTV")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val coll = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = ctx.contentResolver.insert(coll, values) ?: throw IOException("تعذّر إنشاء الملف")
            val out = ctx.contentResolver.openOutputStream(uri) ?: throw IOException("تعذّر فتح الملف للكتابة")
            out.use { o -> src.inputStream().use { it.copyTo(o, 256 * 1024) } }
            values.clear(); values.put(MediaStore.Video.Media.IS_PENDING, 0)
            ctx.contentResolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "TubeTV")
            dir.mkdirs()
            var dest = File(dir, t.fileName)
            var n = 1
            while (dest.exists()) { dest = File(dir, t.fileName.substringBeforeLast('.') + " ($n)." + t.fileName.substringAfterLast('.')); n++ }
            src.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(ctx, arrayOf(dest.path), arrayOf(mime), null)
        }
    }
}
