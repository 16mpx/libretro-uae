package org.amigapocket

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import org.amigapocket.Ui.add
import org.amigapocket.Ui.dp
import org.amigapocket.Ui.toast
import java.io.File

/**
 * Looks through a ZIP or 7Z of the library, its folders and the archives in it. Only what is chosen is unpacked, into the
 * library. Returns its ref. With "pick" set to a slot only things for that drive are shown.
 */
class ArchiveActivity : BaseActivity() {
    /** An open archive: the one from the library, or one that was inside the level below it. */
    private class Level(val name: String, val a: Archive, val all: List<Archive.Entry>, val shown: List<Archive.Entry>, val tmp: File?) {
        var dir = ""; var top = ""
        var at: android.os.Parcelable? = null
    }
    private class Row(val title: String, val sub: String, val icon: Int, val mark: Boolean = false, val tap: () -> Unit)

    private val slot by lazy { intent.getStringExtra("pick") }
    private val kinds by lazy { Kind.of(slot) }
    private val levels = ArrayList<Level>()
    private val level get() = levels.last()
    private var find = ""
    private var choosing = false
    private val chosen = LinkedHashSet<Archive.Entry>()
    private var had: Map<String, String> = emptyMap()
    /** Rows, and entries that only become one when they come into view. */
    private var rows: List<Any> = emptyList()
    private val inside by lazy { File(cacheDir, "inside") }

    private var list: ListView? = null
    private lateinit var title: TextView
    private lateinit var where: TextView
    private lateinit var bar: LinearLayout

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        layout()
        val i = Store.item(intent.getStringExtra("ref")) ?: return finish()
        title.text = i.name
        Ui.busy(this, "Opening ${i.name}\u2026", { inside.deleteRecursively(); had = Store.unpacked(); Archive.of(i).let { level(i.name, it, Archive.seen?.takeIf { s -> s.first == i.ref }?.second ?: it.list(), null) } }) { r ->
            Archive.seen = null
            r.onSuccess { levels += it; show() }.onFailure { toast("${i.name} can't be opened. ${(it as? ArchiveError)?.message ?: ""}"); finish() }
        }
    }
    override fun onDestroy() { super.onDestroy(); if (isFinishing) { Archive.stop = true; Thread { inside.deleteRecursively() }.start() } }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); val p = list?.onSaveInstanceState(); layout(); if (levels.isNotEmpty()) { show(); list?.onRestoreInstanceState(p) } }

    /** Not for the UI thread: a collection can have tens of thousands of files. */
    private fun level(name: String, a: Archive, all: List<Archive.Entry>, tmp: File?): Level {
        val shown = all.filter { it.nested || it.kind in kinds }.map { it to sortKey(it.path) }.sortedBy { it.second }.map { it.first }
        return Level(name, a, all, shown, tmp).apply {
            // start where there is something to choose
            while (shown.isNotEmpty()) {
                val p = if (dir.isEmpty()) "" else "$dir/"
                val d = shown[0].path.removePrefix(p).substringBefore('/', "")
                if (d.isEmpty() || shown.any { !it.path.startsWith("$p$d/") }) break
                dir = p + d
            }
            top = dir
        }
    }

    /** Small letters, and numbers filled up with zeros so that disk 2 comes before disk 10. */
    private fun sortKey(s: String): String {
        val b = StringBuilder(s.length + 16); var i = 0
        while (i < s.length) {
            if (s[i] !in '0'..'9') { b.append(s[i++].lowercaseChar()); continue }
            var k = i
            while (k < s.length && s[k] in '0'..'9') k++
            for (x in k - i until 6) b.append('0')
            b.append(s, i, k); i = k
        }
        return b.toString()
    }

    private fun layout() {
        title = Ui.text(this, "", 21f, bold = true).apply { setPadding(dp(6), 0, 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }
        where = Ui.text(this, "", 14f, Ui.SOFT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.START; setPadding(dp(2), dp(8), dp(2), 0) }
        bar = LinearLayout(this)
        val search = EditText(this).apply {
            hint = "Search in this file"; setText(find); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; textSize = 16f; imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = Ui.plate(context); setPadding(dp(14), 0, dp(14), 0); setTextColor(Ui.INK); setHintTextColor(Ui.SOFT)
            val d = getDrawable(R.drawable.ic_search)!!.mutate(); d.setTint(Ui.SOFT); d.setBounds(0, 0, dp(20), dp(20)); setCompoundDrawables(d, null, null, null); compoundDrawablePadding = dp(10)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(e: Editable) { if (e.toString().trim() != find) { find = e.toString().trim(); if (levels.isNotEmpty()) { show(); list?.setSelection(0) } } }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            setOnEditorActionListener { _, _, _ -> keysAway(); true }
        }
        this.search = search
        val l = ListView(this).apply {
            divider = null; dividerHeight = dp(8); isFastScrollEnabled = true; clipToPadding = false; setPadding(dp(14), dp(8), dp(14), dp(28)); selector = android.graphics.drawable.ColorDrawable(0)
            scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY
            adapter = rowsAdapter
        }
        list = l
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), 0)
                add(search, 0, -1, dp(48)); add(bar, 8); add(where)
            })
            addView(l, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.CASE)
            isFocusableInTouchMode = true // so the keyboard only comes up when the search is tapped
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, dp(8), 0)
                addView(Ui.icon(context, R.drawable.ic_back, "Back", Ui.INK) { back() }, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            }, -1, dp(56))
            val wide = minOf(resources.displayMetrics.widthPixels, dp(640))
            addView(FrameLayout(context).apply { addView(col, FrameLayout.LayoutParams(wide, -1, Gravity.CENTER_HORIZONTAL)) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(root)
        Ui.insets(root)
    }
    private lateinit var search: EditText
    private fun keysAway() { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(search.windowToken, 0); search.clearFocus() }

    private val rowsAdapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val r = rows[i].let { if (it is Archive.Entry) fileRow(it) else it as Row }
            val v = old as LinearLayout? ?: Ui.row(this@ArchiveActivity, " ", " ", R.drawable.ic_disk, null)
            (v.getChildAt(0) as ImageView).setImageResource(r.icon)
            val t = v.getChildAt(1) as LinearLayout
            (t.getChildAt(0) as TextView).text = r.title
            (t.getChildAt(1) as TextView).text = r.sub
            v.background = if (r.mark) Ui.plate(this@ArchiveActivity, 0xFFFAF8F1.toInt(), 8, Ui.BLUE) else Ui.plate(this@ArchiveActivity)
            v.setOnClickListener { keysAway(); r.tap() }
            return v
        }
    }

    private fun size(n: Long) = if (n < 10_000_000) "${maxOf(1, n / 1024)} KB" else "${n / 1048576} MB"
    private fun n(k: Int, one: String) = "$k $one${if (k == 1) "" else "s"}"

    private fun fileRow(e: Archive.Entry): Row {
        val at = chosen.indexOf(e)
        val type = Store.ext(e.path).uppercase()
        return Row((if (at >= 0) "${at + 1}.  " else "") + e.leaf.substringBeforeLast('.'),
            listOfNotNull(type, size(e.size), if (e.key in had) "in the library" else null, e.dir.takeIf { find.isNotEmpty() && it.isNotEmpty() }).joinToString(", "),
            if (at >= 0) R.drawable.ic_check else if (e.nested || type == "M3U") R.drawable.ic_folder else when (e.kind) { Kind.HARD -> R.drawable.ic_hard; Kind.WHDLOAD -> R.drawable.ic_play; Kind.CD -> R.drawable.ic_cd; Kind.CONFIG -> R.drawable.ic_settings; else -> R.drawable.ic_disk }, at >= 0) { tap(e) }
    }

    private fun show() {
        val l = level; val p = if (l.dir.isEmpty()) "" else l.dir + "/"
        title.text = l.name
        val here = if (p.isEmpty()) l.shown else l.shown.filter { it.path.startsWith(p) }
        val out = ArrayList<Any>()
        if (find.isNotEmpty()) {
            val words = find.split(' ').filter { it.isNotEmpty() }
            here.forEach { e -> if (words.all { w -> e.path.indexOf(w, p.length, true) >= 0 }) out += e }
        } else {
            val dirs = LinkedHashMap<String, Int>(); val files = ArrayList<Archive.Entry>()
            for (e in here) { val k = e.path.indexOf('/', p.length); if (k < 0) files += e else e.path.substring(p.length, k).let { dirs[it] = (dirs[it] ?: 0) + 1 } }
            val set = files.takeIf { f -> !choosing && dirs.isEmpty() && f.size in 2..20 && together(f) }
            if (set != null) out += Row(if (set.size == 2) "Use both together" else "Use all ${set.size} together", if (set[0].kind == Kind.HARD) "As DH0, DH1 and so on" else "As one set: the first go into the drives, and all can be swapped while playing", R.drawable.ic_check) { make(set) }
            dirs.forEach { (d, k) -> out += Row(d, n(k, "file"), R.drawable.ic_folder) { l.at = null; l.dir = p + d; show(); list?.setSelection(0) } }
            out.addAll(files)
        }
        rows = out
        rowsAdapter.notifyDataSetChanged()
        val rest = l.all.size - l.shown.size
        where.text = when {
            out.isEmpty() && find.isNotEmpty() -> "Nothing here is called $find."
            out.isEmpty() -> "There is nothing for ${slot?.let { LibraryActivity.slotName(it) } ?: "an Amiga"} in it."
            find.isNotEmpty() -> n(out.size, "file") + " found" + if (l.dir.length > l.top.length) " in ${l.dir.substringAfterLast('/')}" else ""
            l.dir.length > l.top.length -> l.dir.removePrefix(l.top).trim('/').replace("/", " \u203A ")
            else -> n(l.shown.size, "file") + if (rest == 0) "" else if (slot != null) " for ${LibraryActivity.slotName(slot!!)}. ${n(rest, "other")} not shown" else ". ${n(rest, "other")} not shown"
        }
        bar.removeAllViews()
        fun button(b: TextView, end: Int = 0) = bar.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = end })
        if (choosing) {
            button(Ui.button(this, if (slot != null && chosen.size > 1) "Use ${chosen.size} together" else "Add ${chosen.size}", 0, true) { addChosen() }, dp(8))
            button(Ui.button(this, "Cancel") { stopChoosing(); show() })
        } else if (slot != "cd" && l.shown.count { !it.nested } > 1) button(Ui.button(this, "Choose several", R.drawable.ic_check) { choosing = true; show() })
    }
    private fun stopChoosing() { choosing = false; chosen.clear() }

    /** Only disks or only hard drives make a set. */
    private fun together(l: List<Archive.Entry>) = l.all { it.image && it.kind == l[0].kind } && (l[0].kind == Kind.FLOPPY || l[0].kind == Kind.HARD)

    private fun tap(e: Archive.Entry) {
        if (choosing) {
            if (e.nested) return toast("Open this file on its own first. Cancel choosing several, then tap it.")
            if (!chosen.remove(e)) chosen += e
            val p = list?.onSaveInstanceState(); show(); list?.onRestoreInstanceState(p)
            return
        }
        val l = level
        if (e.nested) {
            had[e.key]?.let { return back(it) }
            return openInside(l, e)
        }
        work(e.leaf, { Store.unpack(l.a, l.all, listOf(e))[0].ref }) { back(it) }
    }

    private fun openInside(l: Level, e: Archive.Entry) = work(e.leaf, {
        val f = File(File(inside, "${levels.size}").apply { deleteRecursively(); mkdirs() }, Store.clean(e.leaf))
        l.a.extract(listOf(e to f))
        val a = Archive.of(f); val all = a.list()
        if (Archive.kinds(all).none { it in kinds }) throw ArchiveError("There is nothing for ${slot?.let { LibraryActivity.slotName(it) } ?: "an Amiga"} in it.")
        if (!Archive.whole(all)) level(e.leaf, a, all, f.parentFile)
        else {
            val one = all.singleOrNull { it.image && Store.ext(it.path) != "slave" }
            (if (one != null) Store.unpack(a, all, listOf(one))[0] else if (all.any { it.image } || all.none { Store.ext(it.path) == "m3u" }) Store.keepPacked(f, e) else Store.unpack(a, all, listOf(all.first { it.kind != null }))[0]).ref
        }
    }) { r ->
        if (r is Level) { l.at = list?.onSaveInstanceState(); levels += r; clearFind(); show(); list?.setSelection(0) } else back(r as String)
    }

    private fun make(l: List<Archive.Entry>) {
        if (!together(l)) return toast("Only floppy disks, or only hard drives, can be used together.")
        if (l.size > 20) return toast("A set can hold 20 at most")
        val v = level
        work(n(l.size, "file"), { Store.unpack(v.a, v.all, l).map { it.ref }.let { r -> Store.makeSet(Store.setName(l[0].leaf), r).ref } }) { back(it) }
    }

    private fun addChosen() {
        val l = chosen.toList(); val v = level
        if (l.isEmpty()) return toast("Tap the files you want first, in order")
        if (l.size == 1) return work(l[0].leaf, { Store.unpack(v.a, v.all, l)[0].ref }) { back(it) }
        if (slot != null) return make(l)
        fun apart() = work(n(l.size, "file"), { Store.unpack(v.a, v.all, l); Store.unpacked() }) { had = it; toast("Added ${l.size} to the library"); stopChoosing(); show() }
        if (!together(l) || l.size > 20) return apart()
        Ui.choose(this, "Add ${l.size} files", listOf(
            Triple("As one set", if (l[0].kind == Kind.HARD) "All of them are used at once, as DH0, DH1 and so on." else "The disks of one game, in the order you tapped them.") { make(l) },
            Triple("Each on its own", "They are separate in the library.") { apart() }))
    }

    private fun <T> work(name: String, f: () -> T, then: (T) -> Unit) = Ui.unpacking(this, "Unpacking $name", f) { r ->
        r.onSuccess(then).onFailure { if (!Archive.stop) { android.util.Log.w("amigapocket", "unpack", it); Ui.tell(this, "$name can't be used", (it as? ArchiveError)?.message ?: "Something went wrong while unpacking it.") } }
    }

    private fun back(ref: String) { setResult(RESULT_OK, Intent().putExtra("ref", ref)); finish() }
    private fun clearFind() { find = ""; search.setText("") }

    /** One step out: choosing, the search, a folder, an archive in the archive, and then the screen itself. */
    private fun back() {
        when {
            levels.isEmpty() -> finish()
            choosing -> { stopChoosing(); show() }
            find.isNotEmpty() -> { clearFind(); show() }
            level.dir.length > level.top.length -> { level.dir = level.dir.substringBeforeLast('/', ""); show(); list?.setSelection(0) }
            levels.size > 1 -> { level.tmp?.deleteRecursively(); levels.removeAt(levels.size - 1); show(); level.at?.let { list?.onRestoreInstanceState(it) } }
            else -> finish()
        }
    }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = back()
}
