package com.haithem44.offlinetube

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListPopupWindow
import android.widget.TextView
import coil.ImageLoader
import coil.request.ImageRequest
import java.util.Locale

/**
 * محرّك بحث ذكي يعمل بدون إنترنت:
 *  1) تطبيع النص (تشكيل، همزات، ة/ه، ى/ي، أرقام)
 *  2) جذر تقريبي للكلمة (سيارات/السيارة/سيارتي = سيار)
 *  3) تحمّل الأخطاء الإملائية (Levenshtein) حسب طول الكلمة
 *  4) بحث أثناء الكتابة (الكلمة الأخيرة بادئة)
 *  5) ترتيب بالأهمية مثل يوتيوب
 *  6) مرادفات (سيارة = مركبة = car ...) — عدّل SYN_GROUPS كما تشاء
 *  7) كاش للعناوين المُطبَّعة لسرعة البحث
 */
class SmartSearch {

    class Term(val text: String, val stem: String, val isLast: Boolean, val syn: Set<String>)
    class Query(val phrase: String, val phraseStems: String, val compact: String, val terms: List<Term>)

    private class Prepared(
        val title: String,
        val norm: String,
        val words: List<String>,
        val stems: List<String>,
        val stemsJoined: String,
        val compact: String
    )

    private val cache = HashMap<Long, Prepared>()

    // ───────────── 6) المرادفات: كل سطر مجموعة كلمات متقاربة المعنى ─────────────
    companion object {
        val SYN_GROUPS = mutableListOf(
            "سيارة مركبة عربية car cars vehicle auto",
            "سرقة سطو نهب لص لصوص حرامي theft steal robbery thief burglary",
            "فيلم فلم movie film cinema سينما",
            "اغنية أغنية اغاني أغاني song music موسيقى كليب clip",
            "مسلسل مسلسلات series show حلقة episode",
            "كوميديا مضحك ضحك فكاهة comedy funny",
            "وثائقي documentary توثيقي",
            "مباراة كرة رياضة match football soccer sport",
            "طبخ وصفة اكل أكل cooking recipe food",
            "اطفال أطفال كرتون cartoon kids",
            "حرب معركة قتال war battle",
            "قران قرآن تلاوة quran",
            "شرطة بوليس police",
            "جريمة قتل crime murder",
            "حادث حوادث accident crash"
        )
        private val STOP = hashSetOf(
            "في", "من", "علي", "عن", "مع", "الي", "ما", "هذا", "هذه", "او", "ثم",
            "the", "of", "a", "an", "and", "to", "in", "on", "for"
        )
        private val PREFIXES = arrayOf("وال", "بال", "كال", "فال", "لل", "ال")
        private val SUFFIXES = arrayOf(
            "ات", "ان", "ون", "ين", "ها", "هم", "هن", "تي", "تك", "ته", "يه",
            "ه", "ي", "ك", "ت", "ا"
        )
    }

    private val synMap: Map<String, Set<String>> by lazy {
        val m = HashMap<String, MutableSet<String>>()
        for (g in SYN_GROUPS) {
            val set = g.split(' ').filter { it.isNotBlank() }.map { stem(normalize(it)) }.toSet()
            for (s in set) m.getOrPut(s) { HashSet() }.addAll(set)
        }
        m
    }

    // ───────────── 1) التطبيع ─────────────
    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s.lowercase(Locale.ROOT)) {
            when {
                ch in '\u064B'..'\u065F' || ch == '\u0640' || ch == '\u0670' -> {}
                ch == 'أ' || ch == 'إ' || ch == 'آ' || ch == 'ٱ' -> sb.append('ا')
                ch == 'ى' || ch == 'ئ' || ch == 'ی' -> sb.append('ي')
                ch == 'ة' -> sb.append('ه')
                ch == 'ؤ' -> sb.append('و')
                ch == 'ک' -> sb.append('ك')
                ch in '\u0660'..'\u0669' -> sb.append('0' + (ch - '\u0660'))
                ch in '\u06F0'..'\u06F9' -> sb.append('0' + (ch - '\u06F0'))
                ch.isLetterOrDigit() -> sb.append(ch)
                else -> sb.append(' ')
            }
        }
        return sb.toString().trim().replace(Regex("\\s+"), " ")
    }

    // ───────────── 2) الجذر التقريبي ─────────────
    fun stem(w: String): String {
        if (w.length < 3) return w
        val arabic = w.any { it in '\u0621'..'\u064A' }
        if (!arabic) {
            return if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss")) w.dropLast(1) else w
        }
        var x = w
        var cut = false
        for (p in PREFIXES) {
            if (x.startsWith(p) && x.length - p.length >= 3) { x = x.substring(p.length); cut = true; break }
        }
        if (!cut && x.length >= 5 && x[0] == 'و') x = x.substring(1)
        repeat(2) {
            for (s in SUFFIXES) {
                if (x.endsWith(s) && x.length - s.length >= 3) { x = x.dropLast(s.length); break }
            }
        }
        return x
    }

    // ───────────── 3) تحمّل الأخطاء ─────────────
    private fun allowedErrors(len: Int): Int = if (len < 4) 0 else if (len < 8) 1 else 2

    /** مسافة Levenshtein مع تبديل الحرفين المتجاورين، وتتوقف مبكرًا عند تجاوز الحد */
    private fun lev(a: String, b: String, max: Int): Int {
        if (Math.abs(a.length - b.length) > max) return max + 1
        if (a == b) return 0
        var prev2 = IntArray(b.length + 1)
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    v = minOf(v, prev2[j - 2] + 1)
                }
                cur[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > max) return max + 1
            val tmp = prev2; prev2 = prev; prev = cur; cur = tmp
        }
        return prev[b.length]
    }

    // ───────────── تجهيز الاستعلام والعناوين ─────────────
    fun prepareQuery(raw: String): Query? {
        val phrase = normalize(raw)
        if (phrase.isEmpty()) return null
        var ws = phrase.split(' ').filter { it.isNotEmpty() }
        val noStop = ws.filter { it !in STOP }
        if (noStop.isNotEmpty()) ws = noStop
        val terms = ws.mapIndexed { i, w ->
            val st = stem(w)
            Term(w, st, i == ws.size - 1, synMap[st] ?: emptySet())
        }
        return Query(phrase, terms.joinToString(" ") { it.stem }, phrase.replace(" ", ""), terms)
    }

    private fun prep(id: Long, title: String): Prepared {
        val c = cache[id]
        if (c != null && c.title == title) return c
        val norm = normalize(title)
        val words = if (norm.isEmpty()) emptyList() else norm.split(' ')
        val stems = words.map { stem(it) }
        val p = Prepared(title, norm, words, stems, stems.joinToString(" "), norm.replace(" ", ""))
        cache[id] = p
        return p
    }

    /** يحذف من الكاش الفيديوهات التي لم تعد موجودة */
    fun retain(ids: Set<Long>) { cache.keys.retainAll(ids) }

    // ───────────── 5) التقييم (0 = لا يطابق) ─────────────
    fun score(id: Long, title: String, q: Query): Int {
        val t = prep(id, title)
        if (t.norm.isEmpty()) return 0

        // عنوان مطابق تمامًا
        if (t.norm == q.phrase) return 3000

        // الجملة كما كُتبت داخل العنوان
        val idx = t.norm.indexOf(q.phrase)
        if (idx >= 0) {
            var s = 2500
            if (idx == 0) s += 100
            val e = idx + q.phrase.length
            if ((idx == 0 || t.norm[idx - 1] == ' ') && (e == t.norm.length || t.norm[e] == ' ')) s += 80
            return s
        }

        // نفس الجذور متتالية: "سرقة السيارات" = "سرقات السيارة"
        if (q.terms.size > 1 && (" " + t.stemsJoined + " ").contains(" " + q.phraseStems + " ")) return 2200

        // مطابقة كل كلمة على حدة
        val n = q.terms.size
        var matched = 0
        var sum = 0
        var firstPos = -1
        var lastPos = -1
        var inOrder = true
        for (term in q.terms) {
            val (sc, pos) = termMatch(term, t)
            if (sc > 0) {
                matched++
                sum += sc
                if (firstPos < 0 || pos < firstPos) firstPos = pos
                if (pos < lastPos) inOrder = false
                lastPos = pos
            }
        }

        var res = 0
        val need = (n + 1) / 2   // نصف الكلمات على الأقل (مثل يوتيوب: يظهر ما فيه بعض الكلمات)
        if (matched >= need) {
            res = if (matched == n) {
                1000 + sum * 3 + (if (inOrder) 100 else 0) + (if (firstPos == 0) 40 else 0)
            } else {
                100 + sum * matched / n
            }
        }

        // حروف متصلة مع تجاهل المسافات ("مقطع جديد" = "مقطعجديد")
        if (q.compact.length >= 2 && t.compact.contains(q.compact)) res = maxOf(res, 900)
        return res
    }

    /** أفضل درجة لكلمة البحث داخل العنوان + موضع الكلمة */
    private fun termMatch(term: Term, t: Prepared): Pair<Int, Int> {
        var best = 0
        var pos = -1
        val tl = term.text.length
        val allowW = allowedErrors(tl)
        val allowS = allowedErrors(term.stem.length)
        for (i in t.words.indices) {
            val w = t.words[i]
            val st = t.stems[i]
            val sc = when {
                w == term.text -> 100
                term.stem.length >= 2 && st == term.stem -> 85
                tl >= 2 && (w.startsWith(term.text) ||
                        (term.isLast && term.stem.length >= 2 && st.startsWith(term.stem))) -> 70
                tl >= 3 && w.contains(term.text) -> 50
                term.syn.isNotEmpty() && st in term.syn -> 45
                (allowW > 0 && lev(w, term.text, allowW) <= allowW) ||
                        (allowS > 0 && term.stem.length >= 4 && lev(st, term.stem, allowS) <= allowS) -> 40
                else -> 0
            }
            if (sc > best) { best = sc; pos = i }
            if (best == 100) break
        }
        return Pair(best, pos)
    }
}

/** 10) سجل البحث: آخر 12 عملية بحث */
class SearchHistory(ctx: Context) {
    private val sp = ctx.getSharedPreferences("tube_search", Context.MODE_PRIVATE)

    private fun all(): MutableList<String> =
        (sp.getString("h", "") ?: "").split('\n').filter { it.isNotBlank() }.toMutableList()

    fun items(n: Int): List<String> = all().take(n)

    fun add(q: String) {
        val t = q.trim().replace("\n", " ")
        if (t.isEmpty()) return
        val l = all()
        l.removeAll { it == t }
        l.add(0, t)
        sp.edit().putString("h", l.take(12).joinToString("\n")).apply()
    }

    fun clear() { sp.edit().remove("h").apply() }
}

/** 10) قائمة اقتراحات تحت مربع البحث: السجل عند الفراغ، وعناوين مطابقة أثناء الكتابة */
class SearchSuggest(
    private val ctx: Context,
    private val anchor: EditText,
    private val engine: SmartSearch,
    private val history: SearchHistory,
    private val videos: () -> List<VideoItem>,
    private val allowed: () -> Boolean,
    private val font: Typeface,
    private val imageLoader: ImageLoader
) {
    private val d = ctx.resources.displayMetrics.density
    private val clearLabel = "🗑  مسح سجل البحث"
    private var popup: ListPopupWindow? = null
    private var items: List<String> = emptyList()
    /** فيديو كل اقتراح (لعرض صورته). سجل البحث ليس له صور */
    private var thumbs: Map<String, VideoItem> = emptyMap()
    private var ignoreNext = false

    init {
        anchor.imeOptions = EditorInfo.IME_ACTION_SEARCH
        anchor.setOnFocusChangeListener { _, focused ->
            if (focused) update(anchor.text.toString()) else dismiss()
        }
        anchor.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                commit(anchor.text.toString())
                hideKeyboard()
                true
            } else false
        }
    }

    private fun hideKeyboard() {
        try {
            (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(anchor.windowToken, 0)
        } catch (_: Exception) {}
    }

    /** يُستدعى عند فتح فيديو أو الضغط على بحث: يحفظ في السجل ويغلق القائمة */
    fun commit(query: String) {
        val t = query.trim()
        if (t.length >= 2) history.add(t)
        dismiss()
    }

    fun dismiss() { try { popup?.dismiss() } catch (_: Exception) {} }

    fun update(query: String) {
        if (ignoreNext) { ignoreNext = false; return }
        if (!allowed() || !anchor.hasFocus()) { dismiss(); return }

        val list = ArrayList<String>()
        val found = HashMap<String, VideoItem>()
        val q = if (query.isBlank()) null else engine.prepareQuery(query)
        if (q == null) {
            list.addAll(history.items(6))
            if (list.isNotEmpty()) list.add(clearLabel)
        } else {
            val seen = HashSet<String>()
            videos().asSequence()
                .map { it to engine.score(it.id, it.title, q) }
                .filter { it.second > 0 }
                .sortedByDescending { it.second }
                .map { it.first }
                .filter { seen.add(it.title) }
                .take(50)
                .forEach { list.add(it.title); found[it.title] = it }
        }
        if (list.isEmpty()) { dismiss(); return }

        items = list
        thumbs = found
        try {
            val p = popup ?: createPopup()
            p.setAdapter(rowsAdapter(list))
            p.show()
        } catch (_: Exception) {}
    }

    /** كل صف: اسم الفيديو وتحته صورته */
    private fun rowsAdapter(list: List<String>) = object : BaseAdapter() {
        override fun getCount() = list.size
        override fun getItem(position: Int): Any = list[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: createRow()
            val name = row.getChildAt(0) as TextView
            val image = row.getChildAt(1) as ImageView
            name.text = list[position]
            val video = thumbs[list[position]]
            image.visibility = if (video == null) View.GONE else View.VISIBLE
            // طلب جديد على نفس ImageView يلغي الطلب السابق تلقائيًا
            imageLoader.enqueue(
                ImageRequest.Builder(ctx).data(video?.uri).target(image).build()
            )
            return row
        }
    }

    private fun createRow(): LinearLayout {
        val pad = (12 * d).toInt()
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.VERTICAL
        row.setPadding(pad, pad, pad, pad)

        val name = TextView(ctx)
        name.setTextColor(Color.WHITE)
        name.textSize = 12f
        name.typeface = font
        name.isSingleLine = true
        name.ellipsize = android.text.TextUtils.TruncateAt.END
        name.layoutDirection = View.LAYOUT_DIRECTION_RTL
        name.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        row.addView(name, LinearLayout.LayoutParams(-1, -2))

        val image = ImageView(ctx)
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        image.setBackgroundColor(Color.parseColor("#2A2A2A"))
        row.addView(image, LinearLayout.LayoutParams(-1, (160 * d).toInt()).apply { topMargin = (8 * d).toInt() })
        return row
    }

    private fun createPopup(): ListPopupWindow {
        val p = ListPopupWindow(ctx)
        p.anchorView = anchor
        p.width = ViewGroup.LayoutParams.MATCH_PARENT
        p.isModal = false
        p.inputMethodMode = ListPopupWindow.INPUT_METHOD_NEEDED
        p.setBackgroundDrawable(GradientDrawable().apply {
            setColor(Color.parseColor("#1F1F1F"))
            cornerRadius = 12f * d
            setStroke((1f * d).toInt().coerceAtLeast(1), Color.parseColor("#333333"))
        })
        p.setOnItemClickListener { _, _, pos, _ ->
            val t = items.getOrNull(pos)
            if (t != null) {
                if (t == clearLabel) {
                    history.clear()
                    dismiss()
                } else {
                    ignoreNext = true
                    anchor.setText(t)
                    anchor.setSelection(t.length)
                    history.add(t)
                    dismiss()
                    hideKeyboard()
                }
            }
        }
        popup = p
        return p
    }
}
