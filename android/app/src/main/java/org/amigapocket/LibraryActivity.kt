package org.amigapocket

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.amigapocket.Ui.add
import org.amigapocket.Ui.dp
import org.amigapocket.Ui.toast

/** Everything that goes into a drive. With "pick" set to a slot it returns one item, otherwise it manages the collection. */
class LibraryActivity : BaseActivity() {
    private val slot by lazy { intent.getStringExtra("pick") }
    private val kinds get() = when { slot == null -> Kind.values().toList(); slot!!.startsWith("df") -> listOf(Kind.FLOPPY); slot == "cd" -> listOf(Kind.CD); else -> listOf(Kind.HARD, Kind.WHDLOAD, Kind.CONFIG) }
    private var tab: Kind? = null
    private var find = ""
    private val chosen = LinkedHashSet<String>()
    private var choosing = false

    companion object {
        fun slotName(s: String) = when (s) { "hd" -> "Hard drive"; "cd" -> "CD drive"; else -> s.uppercase() }
        fun icon(i: Item) = when {
            i.folder || i.name.endsWith(".m3u", true) -> R.drawable.ic_folder
            i.kind == Kind.FLOPPY -> R.drawable.ic_disk; i.kind == Kind.HARD -> R.drawable.ic_hard
            i.kind == Kind.WHDLOAD -> R.drawable.ic_play; i.kind == Kind.CD -> R.drawable.ic_cd; else -> R.drawable.ic_settings
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        tab = kinds.singleOrNull() ?: s?.getString("tab")?.let { Kind.valueOf(it) }
        build()
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("tab", tab?.name) }

    private fun build() {
        val col = Ui.page(this, slot?.let { "For ${slotName(it)}" } ?: "Library")
        fun pair(a: TextView, b: TextView) = col.add(LinearLayout(this).apply {
            addView(a, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }); addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }, 8)
        if (choosing) {
            pair(Ui.button(this, "Make set (${chosen.size})", 0, true) { makeSet() }, Ui.button(this, "Cancel") { choosing = false; chosen.clear(); build() })
            col.add(Ui.text(this, "Tap the disks of one game in order. The first four go into DF0 to DF3, and all of them can be swapped while playing.", 14f, Ui.SOFT), 8)
        } else {
            pair(Ui.button(this, "Add files", R.drawable.ic_plus, true) { add() }, Ui.button(this, "Add a folder", R.drawable.ic_folder) { addFolder() })
            pair(Ui.button(this, "Use a file where it is", R.drawable.ic_check) { linkFile() },
                if (Kind.FLOPPY !in kinds) TextView(this) else Ui.button(this, "Blank disk", R.drawable.ic_disk) { Ui.ask(this, "Name for the blank disk", "Empty", "Create") { done(Store.newBlankDisk(it)) } })
        }
        val all = Store.items().filter { it.kind in kinds }
        if (kinds.size > 1 && !choosing) {
            val chips = LinearLayout(this)
            for (k in listOf<Kind?>(null) + kinds) {
                val n = if (k == null) all.size else all.count { it.kind == k }
                chips.addView(TextView(this).apply {
                    val on = tab == k
                    text = "${k?.title ?: "All"} $n"; textSize = 14f; gravity = android.view.Gravity.CENTER; setTextColor(if (on) 0xFFFFFFFF.toInt() else Ui.INK)
                    background = Ui.plate(this@LibraryActivity, if (on) Ui.BLUE else Ui.PLATE, 6, if (on) 0 else Ui.LINE); setPadding(dp(13), 0, dp(13), 0)
                    setOnClickListener { tab = k; build() }
                }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginEnd = dp(6) })
            }
            col.add(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, 12)
        }
        var list = all.filter { tab == null || it.kind == tab }
        if (choosing) list = all.filter { it.file != null && it.kind == Kind.FLOPPY && Store.ext(it.name) !in setOf("m3u", "zip", "7z") }
        if (list.size > 12 || find.isNotEmpty()) col.add(Ui.row(this, if (find.isEmpty()) "Search" else "Search: $find", null, R.drawable.ic_search) {
            if (find.isNotEmpty()) { find = ""; build() } else Ui.ask(this, "Search", "", "Search") { find = it; build() }
        }, 8)
        list = list.filter { it.name.contains(find, true) }
        if (!choosing && slot.let { it == null || it.startsWith("df") } && all.count { it.kind == Kind.FLOPPY && it.file != null } > 1 && tab.let { it == null || it == Kind.FLOPPY })
            col.add(Ui.button(this, "Make a multi-disk set") { choosing = true; build() }, 8)
        if (list.isEmpty()) col.add(Ui.text(this, "Nothing here yet.\n\nFloppy disks: ADF, ADZ, DMS, FDI, IPF, RAW\nHard drives: HDF, HDZ, or a folder\nWHDLoad: LHA, or a folder with the .slave file\nCDs: CUE with BIN, CCD, ISO, CHD, NRG, MDS\nPlus ZIP, 7Z, M3U playlists and .uae configurations", 15f, Ui.SOFT), 16)
        for (i in list.take(500)) {
            val type = if (i.folder) "Folder" else Store.ext(i.name).uppercase()
            val sub = if (i.link != null) "$type, used where it is, on the ${i.link.place}" else "$type, " + Store.size(i).let { if (it < 10_000_000) "${it / 1024} KB" else "${it / 1048576} MB" }
            val at = chosen.indexOf(i.ref)
            val r = Ui.row(this, (if (at >= 0) "${at + 1}.  " else "") + (if (i.folder) i.name else i.name.substringBeforeLast('.')), sub, if (at >= 0) R.drawable.ic_check else icon(i)) {
                when {
                    choosing -> { if (!chosen.remove(i.ref)) chosen += i.ref; build() }
                    slot != null -> done(i)
                    else -> options(i)
                }
            }
            if (!choosing) r.addView(Ui.icon(this, R.drawable.ic_more, "More for ${i.name}", Ui.SOFT) { options(i) }, LinearLayout.LayoutParams(dp(48), dp(48)))
            col.add(r, 8)
        }
        if (list.size > 500) col.add(Ui.text(this, "Showing the first 500 of ${list.size}. Search to find the others.", 14f, Ui.SOFT), 10)
    }

    /** Hands a new or tapped item over when one was asked for. */
    private fun done(i: Item) {
        if (slot != null && i.kind in kinds) { setResult(RESULT_OK, Intent().putExtra("ref", i.ref)); finish() } else build()
    }

    private fun options(i: Item) {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (slot == null) {
            val s = Store.slotFor(i.kind)
            fun put(k: String) { Store.setSlot(k, i.ref); toast("${slotName(k)}: ${i.name}") }
            if (!Emu.running) items += "Start now" to {
                for (k in listOf("df0", "df1", "df2", "df3", "hd", "cd")) Store.setSlot(k, null)
                put(s); startActivity(Intent(this, EmuActivity::class.java))
            }
            if (i.kind == Kind.FLOPPY) for (k in 0..3) items += "Put in DF$k" to { put("df$k") } else items += "Put in the ${slotName(s).lowercase().replace("cd", "CD")}" to { put(s) }
        }
        if (i.file?.isFile == true) items += "Export" to { export(i.file) }
        if (i.file != null) items += "Rename" to {
            Ui.ask(this, "Rename", if (i.folder) i.name else i.name.substringBeforeLast('.'), "Rename") { n -> if (!Store.rename(i, n)) toast("That name is taken"); build() }
        }
        if (i.link != null) items += "Remove from the library" to {
            val many = i.link.subs.size > 1
            Ui.confirm(this, "Remove ${if (many) "the folder ${i.link.name}" else i.name}?", (if (many) "All ${i.link.subs.size} files of this folder leave the library. " else "") + "The original on the ${i.link.place} is not deleted.", "Remove") { Store.delete(i); build() }
        } else items += "Delete" to { Ui.confirm(this, "Delete ${i.name}?", "The copy inside this app is deleted, with anything the Amiga saved on it.", "Delete") { Ui.busy(this, "Deleting\u2026", { Store.delete(i) }) { build() } } }
        Ui.menu(this, i.name, items)
    }

    private fun export(f: java.io.File) = launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, f.name)) { r ->
        Ui.busy(this, "Exporting\u2026", { Store.copyOut(f, r.data!!) }) { toast(if (it.isSuccess) "Exported ${f.name}" else "The export failed") }
    }

    private fun makeSet() {
        if (chosen.size < 2) return toast("Choose at least two disks")
        if (chosen.size > 20) return toast("A set can hold 20 disks at most")
        val first = chosen.first().substringAfterLast('/').substringBeforeLast('.').replace(Regex("(?i)[ _-]*(\\(?dis[ck] ?(1|a).*)$"), "").ifBlank { "Game" }
        Ui.ask(this, "Name for the set", first, "Create") { n -> val i = Store.makeSet(n, chosen.toList()); choosing = false; chosen.clear(); done(i) }
    }

    private fun add() = pickFiles { uris ->
        Ui.busy(this, "Adding\u2026", { Store.add(uris) }) { r ->
            r.onSuccess { (ok, bad) ->
                val gone = ok.flatMap { i -> i.file?.let { Store.missingParts(it) } ?: emptyList() }.distinct()
                if (gone.isNotEmpty()) Ui.tell(this, "Part of the CD is missing", "Also add ${gone.take(5).joinToString()}. Pick the CUE file and its data files together.")
                else toast(listOfNotNull(if (ok.isNotEmpty()) "Added ${ok.size} ${if (ok.size == 1) "item" else "items"}" else null,
                    if (bad.isNotEmpty()) "Not an Amiga file: ${bad.joinToString()}" else null).joinToString("\n").ifEmpty { "Added" })
                val one = ok.singleOrNull()
                if (one != null && gone.isEmpty() && slot != null) return@busy done(one)
            }.onFailure { toast("The files could not be read. Is there enough free space?") }
            build()
        }
    }

    private fun linkFile() = launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")) { r ->
        val u = r.data ?: return@launch
        val n = Store.nameOf(u)
        if (Store.kindOfName(n) == null) return@launch Ui.tell(this, "$n is not an Amiga file", "Its type is not one the emulator knows.")
        if (Store.ext(n) in setOf("cue", "ccd", "mds", "m3u")) return@launch Ui.tell(this, "Pick the folder instead", "$n needs the files beside it. Use Add a folder and choose the folder it is in.")
        if (Store.kindOfName(n) == Kind.FLOPPY) toast("The Amiga can write to the original. Floppy Write Protection in the settings stops that.")
        Ui.busy(this, "Opening $n\u2026", { Store.link(u, false, r.flags) }) { l -> l.getOrNull()?.let { done(Store.item(it.ref)!!) } ?: cannot(n) }
    }

    private fun cannot(n: String) = Ui.tell(this, "$n can't be used where it is", "This storage only allows copying. Use Add files instead.")

    private fun addFolder() = launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)) { r ->
        val u: Uri = r.data ?: return@launch
        val n = Store.treeName(u)
        Ui.busy(this, "Opening $n\u2026", { Store.link(u, true, r.flags)?.let { it to Sd.images(it) } }) { x ->
            val (l, images) = x.getOrNull() ?: return@busy copyFolder(u, n, true)
            val o = mutableListOf<Triple<String, String, () -> Unit>>()
            if (images.isNotEmpty()) o += Triple("Add the ${images.size} ${if (images.size == 1) "image" else "images"} in it", "Disks, CDs and games in this folder are used where they are and take no extra space.") {
                Store.setSubs(l, images); if (images.size == 1) done(Store.item("${l.ref}/${images[0]}")!!) else build()
            }
            o += Triple("Use the folder as a hard drive", "The Amiga sees the folder itself and can change what is in it.") { Store.setSubs(l, emptyList()); done(Store.item(l.ref)!!) }
            o += Triple("Copy the folder in as a hard drive", "Takes extra space. Your original never changes.") { Store.unlink(l); copyFolder(u, n, false) }
            Ui.choose(this, n, o)
        }
    }

    private fun copyFolder(u: Uri, n: String, must: Boolean) {
        fun go() = Ui.busy(this, "Copying $n\u2026", { Store.importFolder(u) }) { c -> c.onSuccess { (i, k) -> toast("$k files copied"); done(i) }.onFailure { toast("The folder could not be copied"); build() } }
        if (must) Ui.confirm(this, "Copy $n?", "This storage can't be used directly, so the folder has to be copied in as a hard drive.", "Copy") { go() } else go()
    }
}
