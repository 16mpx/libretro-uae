package org.amigapocket

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class Opt(val key: String, val title: String, val info: String, val cat: String, val def: String, val values: List<Pair<String, String>>) {
    /** 0 applies at once, 1 needs a reset, 2 needs the machine switched off and on. */
    val needs = when { "restart required" in info -> 2; "reset required" in info -> 1; else -> 0 }
}
class OptCat(val key: String, val title: String, val info: String)

enum class Kind(val title: String) { FLOPPY("Floppy disks"), HARD("Hard drives"), WHDLOAD("WHDLoad"), CD("CDs"), CONFIG("Configurations");
    companion object {
        /** What fits in a drive, or everything when none is named. */
        fun of(slot: String?): List<Kind> = when { slot == null -> values().toList(); slot.startsWith("df") -> listOf(FLOPPY); slot == "cd" -> listOf(CD); else -> listOf(HARD, WHDLOAD, CONFIG) }
    }
}

/** Something that can go into a drive. The ref is its path below the app's files folder. */
class Item(val ref: String, val name: String, val kind: Kind, val file: File?, val link: Link?) {
    /** A ZIP or 7Z can hold things for several drives. */
    val kinds: Set<Kind> by lazy { (if (Archive.isArchive(name)) Store.pack(ref) else null) ?: setOf(kind) }
    val folder get() = file?.isDirectory ?: (link!!.tree && ref == link.ref)
}

/**
 * An image or folder that is used where it is instead of being copied. subs are the images inside a folder, or empty for
 * the folder itself, and lists says what the M3U files among them hold.
 */
class Link(val id: Int, val name: String, val uri: Uri, val tree: Boolean, val subs: List<String> = emptyList(), val lists: Map<String, Kind> = emptyMap()) {
    /** What the core sees: a path that front.c hands on to Sd. */
    val ref get() = "links/@$id/$name"
    /** Where it is as the picker calls it, such as Amiga/Drives, for telling files of the same name apart. */
    fun where(inner: String): String {
        val d = runCatching { if (tree) DocumentsContract.getTreeDocumentId(uri) else DocumentsContract.getDocumentId(uri) }.getOrDefault("")
        return (if (tree) d.substringAfter(':') + "/" + inner else if (':' in d) d.substringAfter(':') else name).trim('/')
    }
    val place: String get() {
        if (uri.authority != "com.android.externalstorage.documents") return "device storage"
        val d = if (tree) DocumentsContract.getTreeDocumentId(uri) else DocumentsContract.getDocumentId(uri)
        return if (d.startsWith("primary:") || d.startsWith("home:")) "device storage" else "memory card"
    }
}

/** Files, settings and the core's own option table. */
object Store {
    lateinit var app: Context
    lateinit var prefs: SharedPreferences
        private set
    lateinit var root: File; private set
    lateinit var system: File; private set
    lateinit var carts: File; private set
    lateinit var saves: File; private set
    lateinit var media: File; private set
    lateinit var states: File; private set

    var categories: List<OptCat> = emptyList(); private set
    var controllers: List<List<Pair<Int, String>>> = emptyList(); private set
    private var defs: List<Opt> = emptyList()

    private val FLOPPY = setOf("adf", "adz", "dms", "fdi", "raw", "ipf")
    private val HARD = setOf("hdf", "hdz")
    private val CD = setOf("cue", "ccd", "nrg", "mds", "iso", "chd")
    private val PACKED = setOf("zip", "7z", "m3u")
    /** Data files that belong to a CD description and are not shown on their own. */
    private val PARTS = setOf("bin", "img", "sub", "mdf", "wav", "mp3", "flac", "ogg")

    /** These only fold other options away in RetroArch. Here everything is always shown. */
    private val FOLDS = setOf("puae_model_options_display", "puae_video_options_display", "puae_audio_options_display", "puae_mapping_options_display")

    /** Option pages where every model keeps its own values, under "m.<model>.<key>". The rest is shared, under "o.<key>". */
    private val OWN_CATS = setOf("system", "video", "audio", "media")
    private const val MODEL = "puae_model"
    /** On the system page but not about one model: which one is chosen, and what "Automatic" may choose. */
    private val CHOICES = setOf(MODEL, "puae_model_fd", "puae_model_hd", "puae_model_cd")
    private var ownKeys: Set<String> = emptySet()

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        app = ctx.applicationContext
        root = app.filesDir
        system = dir("system"); saves = dir("saves"); media = dir("media"); states = dir("states"); dir("links")
        carts = File(system, "uae_data").apply { mkdirs() }
        prefs = app.getSharedPreferences("amiga", Context.MODE_PRIVATE)
        app.assets.list("uae_data")?.forEach { n ->
            val f = File(carts, n)
            if (!f.exists()) app.assets.open("uae_data/$n").use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        Native.setDirs(system.path, saves.path, File(root, "links").path)
        parse(Native.queryOptions() ?: throw IllegalStateException("The emulator core did not load"))
        if (!prefs.getBoolean("ownSettings", false)) splitSettings()
        if (!prefs.getBoolean("ownDrives", false)) splitDrives()
        // folders added before M3U files were looked into
        links().filter { l -> l.lists.isEmpty() && l.subs.any { ext(it) == "m3u" } }.let { old -> if (old.isNotEmpty()) Thread { old.forEach { setSubs(it, it.subs) } }.start() }
        Native.controllers()?.let { j ->
            val a = JSONArray(j)
            controllers = (0 until a.length()).map { p -> a.getJSONArray(p).let { t -> (0 until t.length()).map { t.getJSONArray(it).run { getInt(1) to getString(0) } } } }
        }
    }

    /** Up to version 1.2 most settings were shared. Every model starts with a copy of them, so nothing changes until the player does. */
    private fun splitSettings() {
        // these were separate already, with those of the chosen model in the shared place
        val before = setOf("kickstart", "chipmem_size", "bogomem_size", "fastmem_size", "z3mem_size", "cpu_model", "fpu_model").map { "puae_$it" }
        val now = model; val e = prefs.edit()
        for (k in ownKeys) {
            val v = prefs.getString("o.$k", null)
            for (m in Machine.MODELS) if (k !in before || m == now) { if (v != null) e.putString("m.$m.$k", v) else e.remove("m.$m.$k") }
            e.remove("o.$k")
        }
        e.putBoolean("ownSettings", true).commit()
    }

    /** Up to version 1.3 all models shared what is in the drives. Every model starts with a copy of that too. */
    private fun splitDrives() {
        val e = prefs.edit()
        for (k in SLOTS) { prefs.getString("a.$k", null)?.let { v -> for (m in Machine.MODELS) e.putString("m.$m.$k", v) }; e.remove("a.$k") }
        for (k in PLUGS) { if (prefs.getBoolean("a.$k", false)) for (m in Machine.MODELS) e.putBoolean("m.$m.$k", true); e.remove("a.$k") }
        e.putBoolean("ownDrives", true).commit()
    }

    private fun dir(n: String) = File(root, n).apply { mkdirs() }

    private fun parse(json: String) {
        val o = JSONObject(json)
        val c = o.getJSONArray("categories")
        categories = (0 until c.length()).map { c.getJSONArray(it).run { OptCat(getString(0), getString(1), getString(2)) } }
        val a = o.getJSONArray("options")
        defs = (0 until a.length()).map { i ->
            val d = a.getJSONObject(i)
            val v = d.getJSONArray("values")
            val vals = (0 until v.length()).map { k -> v.getJSONArray(k).run { getString(0) to getString(1) } }
            Opt(d.getString("key"), d.getString("desc"), d.getString("info"), d.getString("cat"), d.getString("def").ifEmpty { vals.firstOrNull()?.first ?: "" }, vals)
        }
        ownKeys = defs.filter { it.cat in OWN_CATS && it.key !in FOLDS && it.key !in CHOICES }.map { it.key }.toSet()
    }

    // ---- options ----

    /** The option with its live value list; file-based lists are rescanned every time. */
    fun opt(key: String): Opt {
        val d = defs.first { it.key == key }
        val v = when (key) {
            "puae_kickstart" -> d.values.filter { it.first == "auto" || it.first == "aros" } + kicks().filter { it.name !in Kick.EXTENDED }.map { it.name to kickTitle(it) }
            "puae_cart_file" -> d.values.filter { it.first == "none" } + cartFiles().map { it.name to it.nameWithoutExtension }
            else -> return d
        }
        return Opt(d.key, d.title, d.info, d.cat, d.def, v)
    }

    fun options(cat: String) = defs.filter { it.cat == cat && it.key !in FOLDS }.map { opt(it.key) }
    fun allOptions() = defs.filter { it.key !in FOLDS }

    /** The chosen model preset, which is also whose settings are shown and used. */
    val model: String get() = prefs.getString("o.$MODEL", null) ?: default(MODEL)
    fun isOwnPage(cat: String) = cat in OWN_CATS
    private fun at(key: String, m: String = model) = if (key in ownKeys) "m.$m.$key" else "o.$key"

    fun get(key: String): String = get(key, model)
    private fun get(key: String, m: String): String = prefs.getString(at(key, m), null) ?: default(key)
    fun default(key: String): String = defs.firstOrNull { it.key == key }?.def ?: ""
    fun label(key: String): String { val v = get(key); return opt(key).values.firstOrNull { it.first == v }?.second ?: v }

    fun set(key: String, value: String) {
        if (key == MODEL) return setModel(value)
        if (value == get(key)) return
        prefs.edit().putString(at(key), value).apply()
        Emu.optionsChanged(defs.firstOrNull { it.key == key }?.needs ?: 0)
    }

    fun resetOptions(cat: String) {
        val e = prefs.edit()
        val l = defs.filter { it.cat == cat && it.key != MODEL && prefs.contains(at(it.key)) }
        l.forEach { e.remove(at(it.key)) }
        e.apply()
        Emu.optionsChanged(l.maxOfOrNull { it.needs } ?: 0)
    }

    fun setModel(m: String) {
        if (m == model) return
        prefs.edit().putString("o.$MODEL", m).putString("last.${Machine.of(m).name}", m).apply()
        Emu.optionsChanged(2)
    }
    /** What the chosen model is called where its settings are changed. */
    fun modelTitle(): String = if (model == "auto") "Automatic" else label(MODEL)

    /** Puts back the settings a save state was made with, for the model it was made with. */
    fun restoreSession(o: JSONObject) {
        val m = o.optString(MODEL).ifEmpty { model }
        prefs.edit().apply { for (k in sessionKeys()) if (o.has(k)) putString(at(k, m), o.getString(k)) }.apply()
    }

    /** Takes a file that was deleted out of the settings of every model that uses it. */
    fun forgetEverywhere(key: String, value: String) {
        val used = get(key) == value
        prefs.edit().apply { for (m in Machine.MODELS) if (prefs.getString(at(key, m), null) == value) remove(at(key, m)) }.apply()
        if (used) Emu.optionsChanged(defs.first { it.key == key }.needs)
    }
    fun setMachine(m: Machine) = setModel(prefs.getString("last.${m.name}", null)?.takeIf { it in m.models } ?: m.first)

    /** The preset that "Automatic" leads to with what is in the drives now. */
    fun realModel(): String {
        val m = get("puae_model")
        if (m != "auto") return m
        if (Emu.running) Emu.model.takeIf { it.isNotEmpty() }?.let { return it }
        return when {
            slot("hd") != null && slot("hd")!!.kind != Kind.CONFIG -> get("puae_model_hd")
            slot("cd") != null -> get("puae_model_cd")
            get("puae_use_boot_hd") != "disabled" -> get("puae_model_hd")
            else -> get("puae_model_fd")
        }
    }

    /** Options that decide what machine a save state belongs to. */
    fun sessionKeys() = defs.filter { it.key !in FOLDS && (it.cat == "system" || it.needs > 0) }.map { it.key }

    /** Hands every option to the core. */
    fun pushOptions() {
        val m = model // the same one for all, also when it is changed meanwhile
        for (d in defs) {
            var v = get(d.key, m)
            if (d.key in FOLDS) v = "enabled"
            if (d.key == "puae_kickstart" && v != "auto" && v != "aros" && !File(system, v).exists()) v = "auto"
            if (d.key == "puae_cart_file" && v != "none" && !File(carts, v).exists()) v = "none"
            if (d.key == "puae_use_whdload" && Emu.ownSystem) v = "disabled"
            Native.setOption(d.key, v)
        }
    }

    // ---- Kickstart ROMs ----

    fun kicks() = system.listFiles { f -> f.isFile && (f.name.startsWith("kick") || f.name.startsWith("amiga-os") || f.name.startsWith("KS ROM")) }?.sortedBy { f ->
        Kick.ALL.indexOfFirst { it.file == f.name }.let { if (it < 0) "z${f.name.lowercase()}" else "%02d".format(it) } } ?: emptyList()
    fun kickTitle(f: File) = Kick.ALL.firstOrNull { it.file == f.name }?.title ?: f.name.removePrefix("kick_")
    fun hasKick(k: Kick) = File(system, k.file).exists()

    /** One line about what will start the machine. */
    fun kickLine(): String {
        val v = get("puae_kickstart"); val m = realModel()
        if (v == "aros") return "AROS, the free replacement built into the app"
        if (v != "auto") return File(system, v).let { if (it.exists()) kickTitle(it) else "The chosen file is gone, using Automatic" }
        val need = Kick.needed(m)
        val missing = need.filter { !hasKick(it) && !(it.file == "kick40060.CD32.ext" && File(system, "kick40060.CD32").length() > 524288) }
        if (missing.isEmpty()) return "Automatic: " + need.first().title
        return "${missing.joinToString(" and ") { it.title }} not added yet. " + if (m in NO_AROS) "This Amiga cannot start without it" else "Uses the free AROS until then"
    }

    /** Machines on which AROS does not get as far as starting anything. */
    private val NO_AROS = setOf("A500OG", "CD32FR")

    /** AROS hangs at start on these machines when more than two floppy drives are plugged in. */
    fun fewDrives() = "AROS" in kickLine() && Machine.of(realModel()).name in setOf("A500", "A500+", "A2000")

    fun cartFiles() = carts.listFiles { f -> f.isFile && ext(f.name) == "rom" }?.sortedBy { it.name.lowercase() } ?: emptyList()

    private class Source(val uri: Uri, val name: String, val size: Long)

    /**
     * Imports Kickstart ROMs, also from inside ZIP files. Known ROMs are recognised by their checksum and get the
     * name the core looks for. Returns what was added and what was not a ROM.
     */
    fun importKicks(uris: List<Uri>) = importKicks(uris.map { Source(it, nameOf(it), -1) }, true)

    /** Imports every Kickstart ROM in a folder and the folders inside it. Other files are passed over. */
    fun importKicks(tree: Uri): Pair<List<String>, List<String>> {
        val out = ArrayList<Source>()
        fun walk(id: String, depth: Int) {
            val inner = ArrayList<String>()
            app.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) inner += c.getString(0)
                    else out += Source(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), clean(name), if (c.isNull(3)) -1 else c.getLong(3))
                }
            }
            if (depth < 8) inner.forEach { walk(it, depth + 1) }
        }
        walk(DocumentsContract.getTreeDocumentId(tree), 0)
        return importKicks(out.filter { it.size < 0 || it.name.equals("rom.key", true) || isRomSize(it.size) || ext(it.name) == "zip" && it.size < 16_000_000 }, false)
    }

    private val ROM_SIZES = setOf(262144L, 524288L, 1048576L, 2097152L)
    /** Amiga Forever's ROMs have 11 bytes in front. */
    private fun isRomSize(n: Long) = n in ROM_SIZES || n - 11 in ROM_SIZES

    /** With picked set, files that are not ROMs are reported. */
    private fun importKicks(files: List<Source>, picked: Boolean): Pair<List<String>, List<String>> {
        val ok = LinkedHashSet<String>(); val bad = LinkedHashSet<String>()
        // Amiga Forever's ROMs need its key, which may come together with them
        val keyFile = File(system, "rom.key")
        files.firstOrNull { it.name.equals("rom.key", true) }?.let { k ->
            runCatching { keyFile.writeBytes(app.contentResolver.openInputStream(k.uri)!!.use { readCapped(it, 65536) }); ok += "rom.key" }
        }
        val key = if (keyFile.exists()) keyFile.readBytes() else null
        fun take(name: String, raw: ByteArray) {
            var d = raw
            if (d.size > 11 && String(d, 0, 11, Charsets.ISO_8859_1) == "AMIROMTYPE1") {
                if (key == null || key.isEmpty()) { bad += "$name (needs rom.key, add both together)"; return }
                d = ByteArray(raw.size - 11) { i -> (raw[i + 11].toInt() xor key[i % key.size].toInt()).toByte() }
            }
            val sum = md5(d)
            val k = Kick.ALL.firstOrNull { sum in it.md5 }
            if (k != null) { File(system, k.file).writeBytes(d); ok += k.title; return }
            // every Kickstart starts with a size word and a jump into itself
            val rom = d.size.toLong() in ROM_SIZES && d[0] == 0x11.toByte() && (d[1] == 0x11.toByte() || d[1] == 0x14.toByte() || d[1] == 0x16.toByte())
            if (rom) { val n = "kick_" + clean(name); File(system, n).writeBytes(d); ok += "$name (not a version I know, pick it by hand)" } else if (picked) bad += name
        }
        for (s in files) {
            if (s.name.equals("rom.key", true)) continue
            runCatching {
                app.contentResolver.openInputStream(s.uri)!!.use { i ->
                    if (ext(s.name) != "zip") take(s.name, readCapped(i, 2_500_000))
                    else ZipInputStream(i.buffered()).use { z ->
                        while (true) {
                            val e = z.nextEntry ?: break
                            if (e.isDirectory || e.size >= 0 && !isRomSize(e.size)) continue
                            val d = readCapped(z, 2_500_000)
                            if (isRomSize(d.size.toLong())) take(e.name.substringAfterLast('/'), d)
                        }
                    }
                }
            }.onFailure { if (picked) bad += s.name }
        }
        return ok.toList() to bad.toList()
    }

    private fun md5(d: ByteArray) = MessageDigest.getInstance("MD5").digest(d).joinToString("") { "%02x".format(it) }

    private fun readCapped(i: java.io.InputStream, cap: Int): ByteArray {
        val o = java.io.ByteArrayOutputStream(); val b = ByteArray(16384)
        while (o.size() <= cap) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n) }
        return o.toByteArray()
    }

    // ---- disks and other files ----

    fun ext(n: String) = n.substringAfterLast('.', "").lowercase()
    fun nameOf(u: Uri): String = clean(runCatching {
        app.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: u.lastPathSegment?.substringAfterLast('/') ?: "file")

    /** Characters that files, the core's comma-separated settings or JNI strings cannot hold are replaced. */
    fun clean(n: String) = n.filter { !it.isSurrogate() }.replace(Regex("[\\\\/:*?\"<>|,#\\p{Cntrl}]"), "_").trimStart('.').trim().ifEmpty { "file" }

    /** What a file name says it is, or null. Packed files need a look inside, see kindOf. */
    fun kindOfName(n: String): Kind? = when (ext(n)) {
        in FLOPPY -> Kind.FLOPPY; in HARD -> Kind.HARD; in CD -> Kind.CD
        "lha", "slave" -> Kind.WHDLOAD; "uae" -> Kind.CONFIG; in PACKED -> Kind.FLOPPY
        else -> null
    }

    private val peeked = HashMap<String, Kind>()
    private fun linkKind(ref: String) = (if (Archive.isArchive(ref)) pack(ref)?.minOrNull() else null) ?: kindOfName(ref)
    private fun kindOf(f: File): Kind? {
        if (f.isDirectory) return Kind.HARD
        val k = kindOfName(f.name) ?: return null
        if (ext(f.name) !in PACKED) return k
        return peeked.getOrPut(f.path + f.length() + f.lastModified()) {
            when (ext(f.name)) {
                "m3u" -> listKind("media/${f.name}", f.readLines())
                "7z" -> pack("media/${f.name}")?.minOrNull()
                "zip" -> runCatching {
                    ZipFile(f).use { z ->
                        val names = z.entries().asSequence().map { it.name }.toList()
                        if (names.any { ext(it) == "slave" }) Kind.WHDLOAD else names.mapNotNull { kindOfName(it) }.minOrNull()
                            ?: if (names.any { it.endsWith("s/startup-sequence", true) }) Kind.HARD else null
                    }
                }.getOrNull()
                else -> null
            } ?: k
        }
    }

    /** Everything in the library: copies inside the app and files used where they are. */
    fun items(): List<Item> {
        val out = ArrayList<Item>()
        media.listFiles()?.forEach { f -> if (!f.name.startsWith(".")) kindOf(f)?.let { out += Item("media/${f.name}", f.name, it, f, null) } }
        for (l in links()) {
            if (l.subs.isEmpty()) out += Item(l.ref, l.name, if (l.tree) Kind.HARD else linkKind(l.ref) ?: Kind.FLOPPY, null, l)
            else l.subs.forEach { s -> out += Item("${l.ref}/$s", s.substringAfterLast('/'), l.lists[s] ?: linkKind("${l.ref}/$s") ?: Kind.WHDLOAD, null, l) }
        }
        return out.sortedBy { it.name.lowercase() }
    }
    fun item(ref: String?): Item? {
        if (ref == null) return null
        if (ref.startsWith("media/")) return File(root, ref).takeIf { it.exists() }?.let { f -> Item(ref, f.name, kindOf(f) ?: Kind.FLOPPY, f, null) }
        val l = links().firstOrNull { ref == it.ref || ref.startsWith(it.ref + "/") } ?: return null
        return Item(ref, ref.substringAfterLast('/'), if (ref == l.ref && l.tree) Kind.HARD else l.lists[ref.removePrefix(l.ref + "/")] ?: linkKind(ref) ?: Kind.WHDLOAD, null, l)
    }
    fun path(ref: String) = File(root, ref).path
    fun refOf(path: String) = path.removePrefix(root.path + "/")
    fun title(ref: String?) = ref?.substringAfterLast('/')?.let { if (item(ref)?.folder == true) it else it.substringBeforeLast('.') } ?: "Empty"

    // ---- drives: every model has its own ----
    val SLOTS = listOf("df0", "df1", "df2", "df3", "hd", "cd")
    /** Floppy drives that are plugged in without a disk. */
    private val PLUGS = setOf("con1", "con2", "con3")
    fun slot(k: String) = item(str(k))
    fun setSlot(k: String, ref: String?) {
        put(k, ref)
        if (k.startsWith("df") && ref != null) for (i in 0..3) if ("df$i" != k && str("df$i") == ref) put("df$i", null) // a disk can only be in one drive
    }
    /** Follows a file that was removed or renamed in the drives of every model. */
    private fun changeSlots(f: (String) -> String?) = prefs.edit().apply {
        for (m in Machine.MODELS) for (k in SLOTS) prefs.getString("m.$m.$k", null)?.let { old -> val new = f(old); if (new == null) remove("m.$m.$k") else if (new != old) putString("m.$m.$k", new) }
    }.apply()
    fun slotFor(k: Kind) = when (k) { Kind.FLOPPY -> "df0"; Kind.CD -> "cd"; else -> "hd" }
    fun connected(i: Int) = i == 0 || flag("con$i", false) || str("df$i") != null

    // ---- sets: M3U files that name the disks or hard drives that belong together ----

    fun isSet(i: Item) = !i.folder && ext(i.name) == "m3u"
    private fun isName(line: String) = line.isNotBlank() && line.trim()[0] != '#'
    private fun lines(i: Item): List<String> = if (!isSet(i)) emptyList() else (runCatching { i.file?.readText() ?: Sd.text(i.ref) }.getOrNull() ?: "").removePrefix("\uFEFF").lines()

    private fun there(ref: String) = if (ref.startsWith("media/")) File(root, ref).exists() else Sd.exists(ref)
    /** The same file name somewhere in the library, for lists that were made on another device. */
    private fun named(n: String): String? {
        val leaf = clean(n.replace('\\', '/').substringAfterLast('/'))
        if (File(media, leaf).exists()) return "media/$leaf"
        for (l in links()) {
            if (l.subs.isEmpty()) { if (l.name.equals(leaf, true) && there(l.ref)) return l.ref }
            else l.subs.firstOrNull { clean(it.substringAfterLast('/')).equals(leaf, true) && there("${l.ref}/$it") }?.let { return "${l.ref}/$it" }
        }
        return null
    }

    /** What a line of the set at this ref names, as a ref. Sets made here name files used in place by their ref, others by a path beside the list. */
    private fun member(set: String, line: String): String? {
        val n = line.substringBefore('|').trim().replace('\\', '/')
        if (n.startsWith("links/@")) return n.takeIf { item(it) != null && there(it) } ?: named(n)
        if (!n.startsWith("/") && !n.contains(':')) {
            val out = ArrayList<String>()
            for (x in (set.substringBeforeLast('/') + "/" + n).split('/')) when (x) { "", "." -> {}; ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1); else -> out += x }
            val r = out.joinToString("/")
            val home = if (set.startsWith("media/")) "media/" else set.split('/').take(3).joinToString("/") + "/"
            if (r.startsWith(home) && there(r)) return r
        }
        return named(n)
    }

    private fun listKind(ref: String, l: List<String>): Kind? = l.firstOrNull { isName(it) }?.let { line ->
        kindOfName(line.substringBefore('|').trim()) ?: if (member(ref, line)?.let { item(it)?.folder ?: Sd.isFolder(it) } == true) Kind.HARD else null
    }

    /** The files of a set as refs, without those that are gone. */
    fun setFiles(i: Item): List<String> = lines(i).filter { isName(it) }.mapNotNull { member(i.ref, it) }

    /** Names of files that are in the drives but can't be reached now. Takes a moment, because every link is tried. */
    fun unreachable(): List<String> {
        Sd.refresh() // a card may be back
        val ok = HashMap<Int, Boolean>()
        fun usable(ref: String) = item(ref)?.let { x -> x.link == null || ok.getOrPut(x.link.id) { Sd.usable(x.link) } } ?: false
        return SLOTS.mapNotNull { slot(it) }.flatMap { i ->
            if (!usable(i.ref)) listOf(i.name)
            else lines(i).filter { isName(it) }.mapNotNull { line -> if (member(i.ref, line)?.let { usable(it) } == true) null else line.substringBefore('|').trim().substringAfterLast('/') }
        }.distinct()
    }

    /**
     * The path of an item as the core can open it. A set whose files are not simply beside it is written out again with
     * full paths, without files that can't be reached. Null when nothing of it is left.
     */
    fun corePath(i: Item): String? {
        val l = lines(i)
        if (l.none { isName(it) } || i.link == null && i.kind != Kind.HARD && l.all { !isName(it) || File(media, it.substringBefore('|').trim()).exists() }) return path(i.ref)
        val ok = HashMap<Int, Boolean>()
        var n = 0
        val out = l.mapNotNull { line ->
            if (!isName(line)) return@mapNotNull line
            val m = member(i.ref, line)?.let { item(it) } ?: return@mapNotNull null
            if (n >= 20 || m.link != null && !ok.getOrPut(m.link.id) { Sd.usable(m.link) }) return@mapNotNull null
            n++
            path(m.ref) + if ('|' in line) "|" + line.substringAfter('|') else ""
        }
        if (n == 0) return null
        val f = File(File(root, "run").apply { deleteRecursively(); mkdirs() }, i.name)
        f.writeText(out.joinToString("\n") + "\n")
        return f.path
    }

    /**
     * Keeps a picked M3U file whose files are used in place. The files picked with it come first, so an older file of the
     * same name elsewhere in the library is not taken instead. Returns null when none of them is in the library.
     */
    fun importSet(u: Uri, picked: List<Link>): Item? {
        val n = nameOf(u)
        val l = app.contentResolver.openInputStream(u)!!.use { readCapped(it, 262144) }.toString(Charsets.UTF_8).removePrefix("\uFEFF").lines()
        val refs = l.map { if (!isName(it)) null else it.substringBefore('|').trim().let { x ->
            val leaf = clean(x.replace('\\', '/').substringAfterLast('/'))
            picked.firstOrNull { p -> p.name.equals(leaf, true) }?.ref ?: named(x)
        } }
        if (refs.all { it == null }) return null
        return writeSet(n.substringBeforeLast('.'), l.mapIndexed { k, s -> refs[k]?.let { it.removePrefix("media/") + if ('|' in s) "|" + s.substringAfter('|') else "" } ?: s })
    }

    private fun writeSet(name: String, l: List<String>): Item {
        var n = clean(name); var k = 2
        while (File(media, "$n.m3u").exists()) n = clean(name) + " ${k++}"
        File(media, "$n.m3u").writeText(l.joinToString("\n") + "\n")
        return item("media/$n.m3u")!!
    }
    fun makeSet(name: String, refs: List<String>) = writeSet(name, refs.map { it.removePrefix("media/") })

    /** Files beside a CD description that belong to it. */
    private fun parts(f: File): List<File> {
        val base = f.nameWithoutExtension
        val named = if (ext(f.name) == "cue") Regex("FILE\\s+\"?(.*?)\"?\\s+(BINARY|MOTOROLA|WAVE|MP3|FLAC|OGG)", RegexOption.IGNORE_CASE).findAll(f.readText()).map { it.groupValues[1].substringAfterLast('/').substringAfterLast('\\') }.toSet() else emptySet()
        return media.listFiles { p -> ext(p.name) in PARTS && (p.name in named || ext(f.name) != "cue" && p.nameWithoutExtension == base) }?.toList() ?: emptyList()
    }
    fun size(i: Item): Long = i.file?.let { f -> if (f.isDirectory) f.walk().sumOf { it.length() } else f.length() + (if (i.kind == Kind.CD) parts(f).sumOf { it.length() } else 0) } ?: 0
    /** Names a CD description asks for that are not there. */
    fun missingParts(f: File): List<String> = if (ext(f.name) != "cue") emptyList() else
        Regex("FILE\\s+\"(.*?)\"", RegexOption.IGNORE_CASE).findAll(f.readText()).map { it.groupValues[1] }.filter { !File(media, it).exists() }.toList()

    fun delete(i: Item) {
        changeSlots { if (it == i.ref) null else it }
        if (i.link != null) return unlink(i.link)
        forget(i.name)
        i.file!!.let { f -> if (i.kind == Kind.CD) parts(f).forEach { it.delete() }; f.deleteRecursively() }
    }

    fun rename(i: Item, name: String): Boolean {
        val f = i.file!!
        val to = File(media, clean(name) + if (f.isDirectory || f.extension.isEmpty()) "" else "." + f.extension)
        if (to.exists() || !f.renameTo(to)) return false
        changeSlots { if (it == i.ref) "media/${to.name}" else it }
        origins()[f.name]?.let { put("origins", JSONObject(origins() - f.name + (to.name to it)).toString()) }
        pack(i.ref)?.let { notePack("media/${to.name}", it) }
        // sets name their disks, so they have to follow
        media.listFiles { m -> ext(m.name) == "m3u" }?.forEach { m ->
            val l = m.readLines()
            if (l.any { it == f.name }) m.writeText(l.joinToString("\n") { if (it == f.name) to.name else it } + "\n")
        }
        return true
    }

    fun copyIn(u: Uri, folder: File, name: String = nameOf(u)): File {
        val f = File(folder, clean(name))
        if (folder == media) forget(f.name)
        val tmp = File(folder, ".${f.name}.part")
        try {
            app.contentResolver.openInputStream(u)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            if (!tmp.renameTo(f)) throw java.io.IOException("Could not store ${f.name}")
        } finally { tmp.delete() }
        return f
    }
    fun copyOut(f: File, u: Uri) = app.contentResolver.openOutputStream(u, "w")!!.use { o -> f.inputStream().use { it.copyTo(o) } }

    /** Copies picked files in. Data files of CDs come along without being listed. */
    fun add(uris: List<Uri>): Pair<List<Item>, List<String>> {
        val ok = ArrayList<Item>(); val bad = ArrayList<String>()
        for (u in uris) {
            val n = nameOf(u)
            // a CD description names its files exactly, so those keep their own names
            if (kindOfName(n) != null) copyIn(u, media, n).let { f -> ok += item("media/${f.name}")!! }
            else if (ext(n) in PARTS) copyIn(u, media, n)
            else bad += n
        }
        return ok to bad
    }

    // ---- ZIP and 7Z files with many things in them ----

    /** What an archive was seen to hold, so the library can offer it for the right drives without opening it. */
    private var packs: HashMap<String, Set<Kind>>? = null
    @Synchronized private fun packs() = packs ?: HashMap<String, Set<Kind>>().also { m ->
        val o = JSONObject(str("packs") ?: "{}")
        for (k in o.keys()) m[k] = o.getString(k).split(' ').map { Kind.valueOf(it) }.toSet()
        packs = m
    }
    @Synchronized fun pack(ref: String): Set<Kind>? = packs()[ref]
    @Synchronized fun notePack(ref: String, kinds: Set<Kind>) {
        if (kinds.isEmpty() || packs()[ref] == kinds) return
        packs()[ref] = kinds
        put("packs", JSONObject(packs().mapValues { e -> e.value.joinToString(" ") { it.name } }).toString())
    }

    /** Which copies in the library came out of an archive: file name to Archive.Entry.key. */
    private fun origins(): Map<String, String> = JSONObject(str("origins") ?: "{}").let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
    /** The same the other way round, with refs, for those that are still there. */
    fun unpacked(): Map<String, String> = origins().filter { File(media, it.key).exists() }.entries.associate { it.value to "media/${it.key}" }
    @Synchronized private fun cameFrom(l: Map<String, String>) = put("origins", JSONObject(origins().filter { File(media, it.key).exists() } + l).toString())
    /** A file of this name is going, or another takes its place. */
    @Synchronized private fun forget(name: String) {
        origins().let { if (name in it) put("origins", JSONObject(it - name).toString()) }
        if (packs().remove("media/$name") != null) put("packs", JSONObject(packs().mapValues { e -> e.value.joinToString(" ") { it.name } }).toString())
    }

    private fun freeName(n: String, taken: Set<String> = emptySet()): String {
        val base = clean(n).substringBeforeLast('.'); val x = clean(n).substringAfterLast('.', ""); var k = 2
        var r = clean(n)
        while (File(media, r).exists() || r in taken) r = "$base ${k++}.$x"
        return r
    }
    private fun cueNames(s: String) = Regex("FILE\\s+\"?(.*?)\"?\\s+(BINARY|MOTOROLA|WAVE|MP3|FLAC|OGG)", RegexOption.IGNORE_CASE).findAll(s).map { it.groupValues[1].substringAfterLast('/').substringAfterLast('\\') }.toSet()

    private fun scratch() = File(app.cacheDir, "unpack").apply { deleteRecursively(); mkdirs() }

    /**
     * Copies files out of an archive into the library, each with what belongs to it. One that came out before is used again
     * as it is now, with what the Amiga saved on it. all is everything in the archive.
     */
    fun unpack(a: Archive, all: List<Archive.Entry>, picks: List<Archive.Entry>): List<Item> {
        val had = unpacked()
        val jobs = ArrayList<Pair<Archive.Entry, File>>(); val from = HashMap<String, String>(); val names = HashSet<String>()
        fun beside(e: Archive.Entry, leaf: String) = all.firstOrNull { it.dir == e.dir && it.leaf.equals(leaf, true) }
        val out = picks.map { e -> had[e.key] ?: when (ext(e.path)) {
            "slave" -> "media/" + packGame(a, all, e)
            "m3u" -> {
                val t = File(scratch(), "list")
                a.extract(listOf(e to t))
                val l = t.readText().removePrefix("\uFEFF").lines().filter { isName(it) }.map { it.substringBefore('|').trim().replace('\\', '/').substringAfterLast('/') }
                val disks = l.map { beside(e, it) ?: throw ArchiveError("$it, which the list names, is not beside it.") }
                if (disks.isEmpty() || disks.any { !it.image }) throw ArchiveError("The list names nothing that can be used.")
                makeSet(e.leaf.substringBeforeLast('.'), unpack(a, all, disks).map { it.ref }).ref.also { cameFrom(mapOf(it.removePrefix("media/") to e.key)) }
            }
            in CD -> {
                // a CD description names its files exactly, so all of them keep their names
                val parts = if (ext(e.path) == "cue") {
                    val t = File(scratch(), "cue")
                    a.extract(listOf(e to t))
                    cueNames(t.readText()).map { n -> n to (beside(e, n) ?: throw ArchiveError("$n, which belongs to this CD, is not beside it.")) }
                } else if (ext(e.path) in setOf("ccd", "mds")) all.filter { it.dir == e.dir && ext(it.path) in PARTS && it.leaf.substringBeforeLast('.').equals(e.leaf.substringBeforeLast('.'), true) }.map { it.leaf to it } else emptyList()
                for ((n, p) in listOf(clean(e.leaf) to e) + parts) {
                    if (File(media, n).exists() && had[p.key] != "media/$n" || n in names) throw ArchiveError("Another file called $n is in the library. Delete that one first.")
                    if (!File(media, n).exists()) { jobs += p to File(media, n); names += n; from[n] = p.key }
                }
                "media/" + clean(e.leaf)
            }
            else -> freeName(e.leaf, names).let { n -> jobs += e to File(media, n); names += n; from[n] = e.key; "media/$n" }
        } }
        a.extract(jobs)
        cameFrom(from)
        return out.map { item(it)!! }
    }

    /** A WHDLoad game that lies open in an archive becomes a ZIP of its own, which is how the core takes it. */
    private fun packGame(a: Archive, all: List<Archive.Entry>, e: Archive.Entry): String {
        val top = e.dir.substringAfterLast('/').ifEmpty { e.leaf.substringBeforeLast('.') }
        val l = all.filter { if (e.dir.isEmpty()) true else it.path.startsWith(e.dir + "/") || it.path.equals(e.dir + ".info", true) }
        val tmp = scratch()
        a.extract(l.mapIndexed { k, x -> x to File(tmp, "$k") })
        val n = freeName("$top.zip"); val part = File(media, ".$n.part")
        try {
            java.util.zip.ZipOutputStream(part.outputStream().buffered()).use { z ->
                z.setLevel(1)
                l.forEachIndexed { k, x ->
                    z.putNextEntry(java.util.zip.ZipEntry(if (e.dir.isEmpty()) "$top/${x.path}" else top + x.path.substring(e.dir.length)))
                    File(tmp, "$k").inputStream().use { it.copyTo(z) }; z.closeEntry()
                }
            }
            if (!part.renameTo(File(media, n))) throw java.io.IOException(n)
        } finally { part.delete(); tmp.deleteRecursively() }
        cameFrom(mapOf(n to e.key))
        return n
    }

    /** Keeps an archive that was in another one, such as a WHDLoad game, as it is. */
    fun keepPacked(f: File, e: Archive.Entry): Item {
        val n = freeName(e.leaf); val part = File(media, ".$n.part")
        try { f.copyTo(part, true); if (!part.renameTo(File(media, n))) throw java.io.IOException(n) } finally { part.delete() }
        cameFrom(mapOf(n to e.key))
        return item("media/$n")!!
    }

    /** What a set that starts with this file could be called. */
    fun setName(ref: String) = ref.substringAfterLast('/').substringBeforeLast('.').replace(Regex("(?i)[ _-]*(\\(?dis[ck] ?(1|a).*)$"), "").ifBlank { "Game" }

    // ---- links ----
    fun links(): List<Link> = JSONArray(str("links") ?: "[]").run { (0 until length()).map { getJSONObject(it) } }.map { o ->
        Link(o.getInt("id"), o.getString("name"), Uri.parse(o.getString("uri")), o.getBoolean("tree"), o.optJSONArray("subs")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            o.optJSONObject("lists")?.let { a -> a.keys().asSequence().associateWith { Kind.valueOf(a.getString(it)) } } ?: emptyMap())
    }
    private fun saveLinks(l: List<Link>) = put("links", JSONArray(l.map { JSONObject().put("id", it.id).put("name", it.name).put("uri", it.uri.toString()).put("tree", it.tree).put("subs", JSONArray(it.subs)).put("lists", JSONObject(it.lists.mapValues { e -> e.value.name })) }).toString())

    fun treeName(u: Uri) = clean(DocumentsContract.getTreeDocumentId(u).substringAfterLast('/').substringAfterLast(':').ifEmpty { "Drive" })

    /** Keeps access to a picked file or folder. Returns null when it can only be copied, as with most cloud storage. */
    @Synchronized fun link(u: Uri, tree: Boolean, flags: Int): Link? {
        links().firstOrNull { it.uri == u }?.let { return it }
        val l = Link(num("nextLink", 1), if (tree) treeName(u) else nameOf(u), u, tree)
        val f = flags and RW
        if (runCatching { app.contentResolver.takePersistableUriPermission(u, if (f == 0) RW else f) }.isFailure) return null
        if (!Sd.usable(l)) { release(l); return null }
        put("nextLink", l.id + 1)
        saveLinks(links() + l)
        return l
    }
    /** Reads the M3U files among the images, so not for the UI thread. */
    @Synchronized fun setSubs(l: Link, subs: List<String>) {
        val lists = subs.filter { ext(it) == "m3u" }.associateWith { s -> "${l.ref}/$s".let { r -> runCatching { listKind(r, (Sd.text(r) ?: "").removePrefix("\uFEFF").lines()) }.getOrNull() } ?: Kind.FLOPPY }
        saveLinks(links().map { if (it.id == l.id) Link(l.id, l.name, l.uri, l.tree, subs, lists) else it }); Sd.refresh()
    }

    private const val RW = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private fun release(l: Link) = app.contentResolver.persistedUriPermissions.filter { it.uri == l.uri }.forEach {
        runCatching { app.contentResolver.releasePersistableUriPermission(l.uri, (if (it.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or (if (it.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)) }
    }
    @Synchronized fun unlink(l: Link) {
        changeSlots { if (it == l.ref || it.startsWith(l.ref + "/")) null else it }
        saveLinks(links().filter { it.id != l.id })
        release(l); Sd.refresh()
    }

    /** Copies a whole folder in, as a hard drive. */
    fun importFolder(tree: Uri): Pair<Item, Int> {
        val top = File(media, treeName(tree)).apply { mkdirs() }
        var n = 0
        fun walk(id: String, to: File, depth: Int) {
            if (depth > 24) return
            app.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = clean(c.getString(1) ?: continue)
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) walk(c.getString(0), File(to, name).apply { mkdirs() }, depth + 1)
                    else { copyIn(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), to, name).setLastModified(c.getLong(3)); n++ }
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(tree), top, 0)
        return Item("media/${top.name}", top.name, Kind.HARD, top, null) to n
    }

    /** An empty formatted 880 KB floppy (OFS). */
    fun newBlankDisk(name: String): Item {
        var n = clean(name) + ".adf"; var i = 2
        while (File(media, n).exists()) n = clean(name) + " ${i++}.adf"
        val b = java.nio.ByteBuffer.allocate(1760 * 512)
        fun put(block: Int, long: Int, v: Int) { b.putInt(block * 512 + long * 4, v) }
        fun sum(block: Int): Int { var s = 0; for (k in 0 until 128) s += b.getInt(block * 512 + k * 4); return -s }
        b.put("DOS\u0000".toByteArray(Charsets.ISO_8859_1))
        put(880, 0, 2); put(880, 3, 72); put(880, 78, -1); put(880, 79, 881)
        val label = clean(name).filter { it.code in 32..126 }.take(30).ifEmpty { "Empty" }
        b.put(880 * 512 + 432, label.length.toByte())
        label.forEachIndexed { k, c -> b.put(880 * 512 + 433 + k, c.code.toByte()) }
        val now = System.currentTimeMillis() + java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) - 252460800000L // the Amiga counts from 1978
        for (o in intArrayOf(105, 121)) { put(880, o, (now / 86400000).toInt()); put(880, o + 1, (now % 86400000 / 60000).toInt()); put(880, o + 2, (now % 60000 / 20).toInt()) }
        put(880, 127, 1)
        for (k in 0 until 1758) { val at = 1 + k / 32; if (k + 2 != 880 && k + 2 != 881) put(881, at, b.getInt(881 * 512 + at * 4) or (1 shl (k % 32))) }
        put(880, 5, sum(880)); put(881, 0, sum(881))
        File(media, n).writeBytes(b.array())
        return item("media/$n")!!
    }

    // ---- app settings ----
    /** Shared by all models, except for the drives. */
    private fun place(k: String) = if (k in SLOTS || k in PLUGS) "m.$model.$k" else "a.$k"
    fun flag(k: String, d: Boolean) = prefs.getBoolean(place(k), d)
    fun num(k: String, d: Int) = prefs.getInt(place(k), d)
    fun str(k: String) = prefs.getString(place(k), null)
    fun put(k: String, v: Any?) = place(k).let { p -> prefs.edit().apply {
        when (v) { is Boolean -> putBoolean(p, v); is Int -> putInt(p, v); is String -> putString(p, v); null -> remove(p) }
    }.apply() }
}
