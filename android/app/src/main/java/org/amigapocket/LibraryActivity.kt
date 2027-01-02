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
    private val kinds get() = Kind.of(slot)
    private var tab: Kind? = null
    private var find = ""
    private val chosen = LinkedHashSet<String>()
    /** What a set is being made of, or null. */
    private var joining: Kind? = null
    private val choosing get() = joining != null

    companion object {
        fun slotName(s: String) = when (s) { "hd" -> "Hard drive"; "cd" -> "CD drive"; else -> s.uppercase() }
        fun icon(i: Item) = when {
            i.folder || i.name.endsWith(".m3u", true) || i.kinds.size > 1 -> R.drawable.ic_folder
            i.kind == Kind.FLOPPY -> R.drawable.ic_disk; i.kind == Kind.HARD -> R.drawable.ic_hard
            i.kind == Kind.WHDLOAD -> R.drawable.ic_play; i.kind == Kind.CD -> R.drawable.ic_cd; else -> R.drawable.ic_settings
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        tab = kinds.singleOrNull() ?: s?.getString("tab")?.let { Kind.valueOf(it) }
        build()
    }
    // staying as it is keeps the answer of a picker or of an open ZIP when the tablet is turned
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); build() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("tab", tab?.name) }

    private fun build() {
        val col = Ui.page(this, slot?.let { "For ${slotName(it)}" } ?: "Library")
        fun pair(a: TextView, b: TextView) = col.add(LinearLayout(this).apply {
            addView(a, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }); addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }, 8)
        if (choosing) {
            pair(Ui.button(this, "Make set (${chosen.size})", 0, true) { makeSet() }, Ui.button(this, "Cancel") { stopJoining(); build() })
            col.add(Ui.text(this, if (joining == Kind.HARD) "Tap the hard drives in order. The first becomes DH0, the next DH1 and so on, all at once. The Amiga normally starts from DH0. Tap a drive again to take it out."
                else "Tap the disks of one game in order. The first four go into DF0 to DF3, and all of them can be swapped while playing.", 14f, Ui.SOFT), 8)
        } else {
            pair(Ui.button(this, "Add files", R.drawable.ic_plus, true) { add() }, Ui.button(this, "Add a folder", R.drawable.ic_folder) { addFolder() })
            col.add(Ui.button(this, "Open a ZIP or 7Z and choose from it", R.drawable.ic_search) { openPacked() }, 8)
            pair(Ui.button(this, "Use files where they are", R.drawable.ic_check) { linkFiles() },
                if (slot == "hd") Ui.button(this, "Join hard drives", R.drawable.ic_hard) { join() } else if (Kind.FLOPPY !in kinds) TextView(this) else Ui.button(this, "Blank disk", R.drawable.ic_disk) { Ui.ask(this, "Name for the blank disk", "Empty", "Create") { done(Store.newBlankDisk(it)) } })
        }
        val all = Store.items().filter { i -> i.kinds.any { it in kinds } }
        if (kinds.size > 1 && !choosing) {
            val chips = LinearLayout(this)
            for (k in listOf<Kind?>(null) + kinds) {
                val n = if (k == null) all.size else all.count { k in it.kinds }
                chips.addView(TextView(this).apply {
                    val on = tab == k
                    text = "${k?.title ?: "All"} $n"; textSize = 14f; gravity = android.view.Gravity.CENTER; setTextColor(if (on) 0xFFFFFFFF.toInt() else Ui.INK)
                    background = Ui.plate(this@LibraryActivity, if (on) Ui.BLUE else Ui.PLATE, 6, if (on) 0 else Ui.LINE); setPadding(dp(13), 0, dp(13), 0)
                    setOnClickListener { tab = k; build() }
                }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginEnd = dp(6) })
            }
            col.add(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, 12)
        }
        var list = all.filter { tab == null || tab in it.kinds }
        if (choosing) list = single(all)
        if (list.size > 12 || find.isNotEmpty()) col.add(Ui.row(this, if (find.isEmpty()) "Search" else "Search: $find", null, R.drawable.ic_search) {
            if (find.isNotEmpty()) { find = ""; build() } else Ui.ask(this, "Search", "", "Search") { find = it; build() }
        }, 8)
        list = list.filter { it.name.contains(find, true) }
        if (!choosing && slot.let { it == null || it.startsWith("df") } && all.count { it.kind == Kind.FLOPPY } > 1 && tab.let { it == null || it == Kind.FLOPPY })
            col.add(Ui.button(this, "Make a multi-disk set") { joining = Kind.FLOPPY; build() }, 8)
        if (!choosing && slot == null && all.count { it.kind == Kind.HARD } > 1 && tab.let { it == null || it == Kind.HARD })
            col.add(Ui.button(this, "Join hard drives") { join() }, 8)
        if (list.isEmpty()) col.add(Ui.text(this, "Nothing here yet.\n\nFloppy disks: ADF, ADZ, DMS, FDI, IPF, RAW\nHard drives: HDF, HDZ, or a folder\nWHDLoad: LHA, or a folder with the .slave file\nCDs: CUE with BIN, CCD, ISO, CHD, NRG, MDS\nPlus ZIP, 7Z, M3U playlists and .uae configurations", 15f, Ui.SOFT), 16)
        for (i in list.take(500)) {
            val type = if (i.folder) "Folder" else Store.ext(i.name).uppercase()
            val sub = if (i.file != null && i.kind == Kind.HARD && Store.isSet(i)) Store.setFiles(i).let { "${it.size} hard drives: " + it.joinToString { r -> Store.title(r) } }
                else if (i.link != null) "$type, used where it is, on the ${i.link.place}" else "$type, " + Store.size(i).let { if (it < 10_000_000) "${it / 1024} KB" else "${it / 1048576} MB" }
            val at = chosen.indexOf(i.ref)
            val r = Ui.row(this, (if (at >= 0) "${at + 1}.  " else "") + (if (i.folder) i.name else i.name.substringBeforeLast('.')), sub, if (at >= 0) R.drawable.ic_check else icon(i)) {
                when {
                    choosing -> { if (!chosen.remove(i.ref)) chosen += i.ref; build() }
                    else -> open(i)
                }
            }
            if (!choosing) r.addView(Ui.icon(this, R.drawable.ic_more, "More for ${i.name}", Ui.SOFT) { options(i) }, LinearLayout.LayoutParams(dp(48), dp(48)))
            col.add(r, 8)
        }
        if (list.size > 500) col.add(Ui.text(this, "Showing the first 500 of ${list.size}. Search to find the others.", 14f, Ui.SOFT), 10)
    }

    private fun single(l: List<Item>) = l.filter { it.kind == joining && (it.folder || Store.ext(it.name) !in setOf("m3u", "zip", "7z")) }
    private fun stopJoining() { joining = null; chosen.clear() }
    private fun join(refs: List<String> = emptyList()) {
        joining = Kind.HARD; chosen.clear(); chosen += refs; find = ""
        if (single(Store.items()).size < 2) { stopJoining(); Ui.tell(this, "Add the hard drives first", "Tap Use files where they are and pick all of them together. Nothing is copied.") }
        else build()
    }

    /** Hands a new or tapped item over when one was asked for. */
    private fun done(i: Item) {
        if (slot != null && i.kinds.any { it in kinds }) { setResult(RESULT_OK, Intent().putExtra("ref", i.ref)); finish() } else build()
    }

    private fun take(i: Item) = if (slot != null) done(i) else options(i)

    /** Uses an item, or looks through it first when it is a ZIP or 7Z with more than one thing in it. */
    private fun open(i: Item) {
        if (i.folder || !Archive.isArchive(i.name)) return take(i)
        Ui.busy(this, "Looking into ${i.name}\u2026", { Archive.of(i).list().also { Store.notePack(i.ref, Archive.kinds(it)) } }) { r ->
            val l = r.getOrElse { build(); return@busy Ui.tell(this, "${i.name} can't be opened", (it as? ArchiveError)?.message ?: "It is damaged or not complete.") }
            if (Archive.whole(l)) { val now = Store.item(i.ref) ?: i; if (slot == null || now.kinds.any { it in kinds }) take(now) else { build(); toast("There is nothing for ${slotName(slot!!)} in it") } }
            else { Archive.seen = i.ref to l; look(i) }
        }
    }
    private fun look(i: Item) {
        build()
        launch(Intent(this, ArchiveActivity::class.java).putExtra("ref", i.ref).putExtra("pick", slot)) { r -> Store.item(r.getStringExtra("ref"))?.let { build(); take(it) } }
    }

    /** Picks an archive once. It stays where it is and in the library, so from then on everything in it is found in the app. */
    private fun openPacked() = launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")) { r ->
        val u = r.data ?: return@launch
        val n = Store.nameOf(u)
        if (!Archive.isArchive(n)) return@launch Ui.tell(this, "Not a ZIP or 7Z", "$n: use Add files or Use files where they are for other files.")
        Ui.busy(this, "Opening $n\u2026", { Store.link(u, false, r.flags) }) { x ->
            val l = x.getOrNull()
            if (l != null) return@busy open(Store.item(l.ref)!!)
            Ui.confirm(this, "Copy $n?", "This storage can't be used directly, so the whole file has to be copied into the app first.", "Copy") {
                Ui.busy(this, "Copying $n\u2026", { Store.add(listOf(u)).first[0] }) { c -> c.onSuccess { open(it) }.onFailure { build(); toast("The file could not be copied. Is there enough free space?") } }
            }
        }
    }

    private fun options(i: Item) {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (!i.folder && Archive.isArchive(i.name)) items += "Look inside" to { look(i) }
        if (slot == null) {
            val s = Store.slotFor(i.kind)
            fun put(k: String) { Store.setSlot(k, i.ref); toast("${slotName(k)} of ${Store.modelTitle()}: ${i.name}") }
            if (!Emu.running) items += "Start now" to {
                for (k in Store.SLOTS) Store.setSlot(k, null)
                put(s); startActivity(Intent(this, EmuActivity::class.java))
            }
            if (i.kind == Kind.FLOPPY) for (k in 0..3) items += "Put in DF$k of ${Machine.current.name}" to { put("df$k") } else items += "Put in the ${slotName(s).lowercase().replace("cd", "CD")} of ${Machine.current.name}" to { put(s) }
        }
        if (Store.isSet(i)) items += "Show what is in it" to {
            val l = Store.setFiles(i).mapIndexed { n, r ->
                (if (i.kind == Kind.HARD) "DH$n" else "${n + 1}") + ":  ${r.substringAfterLast('/')}\n" +
                    (Store.item(r)?.link?.let { "Used where it is: ${it.place}, ${it.where(r.removePrefix(it.ref).trim('/'))}" } ?: "A copy inside this app")
            }
            Ui.tell(this, i.name.substringBeforeLast('.'), l.joinToString("\n\n").ifEmpty { "None of its files can be reached now." })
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
        val hard = joining == Kind.HARD
        if (chosen.size < 2) return toast(if (hard) "Choose at least two hard drives" else "Choose at least two disks")
        if (chosen.size > 20) return toast("A set can hold 20 at most")
        val first = if (hard) "My hard drives" else Store.setName(chosen.first())
        Ui.ask(this, "Name for the set", first, "Create") { n -> val i = Store.makeSet(n, chosen.toList()); stopJoining(); done(i) }
    }

    private fun add() = pickFiles { uris ->
        Ui.busy(this, "Adding\u2026", { Store.add(uris) }) { r ->
            r.onSuccess { (ok, bad) ->
                val gone = ok.flatMap { i -> i.file?.let { Store.missingParts(it) } ?: emptyList() }.distinct()
                if (gone.isNotEmpty()) Ui.tell(this, "Part of the CD is missing", "Also add ${gone.take(5).joinToString()}. Pick the CUE file and its data files together.")
                else toast(listOfNotNull(if (ok.isNotEmpty()) "Added ${ok.size} ${if (ok.size == 1) "item" else "items"}" else null,
                    if (bad.isNotEmpty()) "Not an Amiga file: ${bad.joinToString()}" else null).joinToString("\n").ifEmpty { "Added" })
                val one = ok.singleOrNull()
                if (one != null && gone.isEmpty() && (slot != null || Archive.isArchive(one.name))) return@busy open(one)
            }.onFailure { toast("The files could not be read. Is there enough free space?") }
            build()
        }
    }

    private fun linkFiles() = launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)) { r ->
        val c = r.clipData
        val uris = if (c != null) (0 until c.itemCount).map { c.getItemAt(it).uri } else listOfNotNull(r.data)
        class Got(val links: List<Link>, val sets: List<Item>, val lonely: List<String>, val no: List<String>, val odd: List<String>)
        Ui.busy(this, "Opening\u2026", {
            val names = uris.map { it to Store.nameOf(it) }
            val odd = names.filter { Store.kindOfName(it.second) == null }.map { it.second }
            val parts = names.filter { Store.ext(it.second) in setOf("cue", "ccd", "mds") }.map { it.second }
            val m3u = names.filter { Store.ext(it.second) == "m3u" }
            val no = ArrayList<String>()
            val links = names.filter { (_, n) -> n !in odd && n !in parts && Store.ext(n) != "m3u" }.mapNotNull { (u, n) -> Store.link(u, false, r.flags) ?: run { no += n; null } }
            // the files an M3U names have to be in the library by now
            val sets = m3u.map { (u, n) -> n to Store.importSet(u, links) }
            Got(links, sets.mapNotNull { it.second }, parts + sets.filter { it.second == null }.map { it.first }, no, odd)
        }) { x ->
            val g = x.getOrNull() ?: return@busy toast("The files could not be opened")
            val links = g.links.sortedBy { it.name.lowercase() }.map { Store.item(it.ref)!! }
            if (links.any { it.kind == Kind.FLOPPY }) toast("The Amiga can write to the originals. Floppy Write Protection in the settings stops that.")
            when {
                g.odd.isNotEmpty() -> { build(); Ui.tell(this, "Not an Amiga file", "${g.odd.joinToString()}: the emulator does not know this type.") }
                g.no.isNotEmpty() -> { build(); cannot(g.no.joinToString()) }
                g.lonely.isNotEmpty() -> { build(); Ui.tell(this, "The files it names are needed too", "${g.lonely.joinToString()} only names other files. Pick those together with it, or use Add a folder and choose the folder they are in. Nothing is copied.") }
                g.sets.size == 1 -> done(g.sets[0])
                g.sets.isEmpty() && links.size == 1 -> if (Archive.isArchive(links[0].name)) open(links[0]) else done(links[0])
                g.sets.isEmpty() && links.size > 1 && links.all { it.kind == Kind.HARD } && (slot == null || slot == "hd") -> join(links.map { it.ref })
                else -> build()
            }
        }
    }

    private fun cannot(n: String) = Ui.tell(this, "$n can't be used where it is", "This storage only allows copying. Use Add files instead.")

    private fun addFolder() = launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)) { r ->
        val u: Uri = r.data ?: return@launch
        val n = Store.treeName(u)
        Ui.busy(this, "Opening $n\u2026", { Store.link(u, true, r.flags)?.let { it to Sd.images(it) } }) { x ->
            val (l, images) = x.getOrNull() ?: return@busy copyFolder(u, n, true)
            val o = mutableListOf<Triple<String, String, () -> Unit>>()
            if (images.isNotEmpty()) o += Triple("Add the ${images.size} ${if (images.size == 1) "image" else "images"} in it", "Disks, CDs and games in this folder are used where they are and take no extra space.") {
                subs(l, images) { if (images.size == 1) done(Store.item("${l.ref}/${images[0]}")!!) else build() }
            }
            o += Triple("Use the folder as a hard drive", "The Amiga sees the folder itself and can change what is in it.") { subs(l, emptyList()) { done(Store.item(l.ref)!!) } }
            o += Triple("Copy the folder in as a hard drive", "Takes extra space. Your original never changes.") { Store.unlink(l); copyFolder(u, n, false) }
            Ui.choose(this, n, o)
        }
    }

    private fun subs(l: Link, images: List<String>, then: () -> Unit) = Ui.busy(this, "Opening\u2026", { Store.setSubs(l, images) }) { then() }

    private fun copyFolder(u: Uri, n: String, must: Boolean) {
        fun go() = Ui.busy(this, "Copying $n\u2026", { Store.importFolder(u) }) { c -> c.onSuccess { (i, k) -> toast("$k files copied"); done(i) }.onFailure { toast("The folder could not be copied"); build() } }
        if (must) Ui.confirm(this, "Copy $n?", "This storage can't be used directly, so the folder has to be copied in as a hard drive.", "Copy") { go() } else go()
    }
}
