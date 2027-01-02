package org.amigapocket

import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import android.system.OsConstants

/**
 * Disks used where they are: one document (an image file) or a document tree (a folder).
 * front.c calls this for every path below "links/@"; paths start with the link's number and its name.
 */
object Sd {
    private class Node(val id: String, val dir: Boolean, var size: Long, var time: Long)
    private class Open(val link: Link) {
        val dirs = HashMap<String, LinkedHashMap<String, Node>>()
        val written = HashSet<String>()
    }
    private val cr get() = Store.app.contentResolver
    private val open = HashMap<Int, Open>()

    private val COLS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)

    /** True if it is there now and can be used in place: a real file that allows seeking, or a folder that can be listed. */
    fun usable(l: Link): Boolean = runCatching {
        if (l.tree) cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(l.uri, DocumentsContract.getTreeDocumentId(l.uri)), COLS, null, null, null)?.use { true } ?: false
        else cr.openFileDescriptor(l.uri, "r")!!.use { it.statSize > 0 && Os.lseek(it.fileDescriptor, 0, OsConstants.SEEK_END) > 0 }
    }.getOrDefault(false)

    /** Forgets what was known about folders, so changes made outside the app are seen. */
    @Synchronized fun refresh() = open.clear()

    private class At(val o: Open, val p: String) { val link get() = o.link }

    /** Splits "3/Name/sub/file" into the link and the path inside it, or null when there is no such link. */
    private fun at(path: String): At? {
        val id = path.substringBefore('/').toIntOrNull() ?: return null
        val o = open[id] ?: Open(Store.links().firstOrNull { it.id == id } ?: return null).also { open[id] = it }
        val out = ArrayList<String>()
        for (x in path.substringAfter('/', "").split('/')) when (x) { "", "." -> {}; ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1); else -> out += x }
        if (out.firstOrNull() != o.link.name) return null
        return At(o, out.drop(1).joinToString("/"))
    }
    private fun parent(p: String) = p.substringBeforeLast('/', "")
    private fun leaf(p: String) = p.substringAfterLast('/')
    private fun doc(a: At, id: String) = DocumentsContract.buildDocumentUriUsingTree(a.link.uri, id)

    private fun node(a: At, p: String = a.p): Node? =
        if (p.isEmpty()) Node(DocumentsContract.getTreeDocumentId(a.link.uri), true, 0, 0)
        else kids(a, parent(p))?.let { m -> m[leaf(p)] ?: m.entries.firstOrNull { it.key.equals(leaf(p), true) }?.value } // like the Amiga, capitals do not matter

    private fun kids(a: At, p: String): LinkedHashMap<String, Node>? {
        a.o.dirs[p]?.let { return it }
        val n = node(a, p) ?: return null
        if (!n.dir) return null
        val m = LinkedHashMap<String, Node>()
        cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(a.link.uri, n.id), COLS, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (name.none { it.isSurrogate() || it == '/' }) m[name] = Node(c.getString(0), c.getString(2) == Document.MIME_TYPE_DIR, c.getLong(3), c.getLong(4))
            }
        } ?: return null
        a.o.dirs[p] = m
        return m
    }

    private fun create(a: At, mime: String): Node? {
        val p = a.p
        val home = kids(a, parent(p)) ?: return null
        var u = DocumentsContract.createDocument(cr, doc(a, node(a, parent(p))!!.id), mime, leaf(p)) ?: return null
        // some providers add an extension of their own
        val got = cr.query(u, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        if (got != null && got != leaf(p)) u = DocumentsContract.renameDocument(cr, u, leaf(p)) ?: u
        return Node(DocumentsContract.getDocumentId(u), mime == Document.MIME_TYPE_DIR, 0, System.currentTimeMillis()).also { home[leaf(p)] = it }
    }

    /** Returns a file descriptor, or -1. Mode 0 reads, 1 updates, 2 creates or empties. */
    @JvmStatic @Synchronized fun open(path: String, mode: Int): Int {
        val a = at(path) ?: return -1
        val how = arrayOf("r", "rw", "rwt")[mode]
        if (!a.link.tree) return if (a.p.isEmpty() && mode < 2) cr.openFileDescriptor(a.link.uri, how)?.detachFd() ?: -1 else -1
        val n = (if (a.p.isEmpty()) null else node(a) ?: if (mode == 2) create(a, "application/octet-stream") else null) ?: return -1
        if (n.dir) return -1
        val fd = cr.openFileDescriptor(doc(a, n.id), how)?.detachFd() ?: return -1
        if (mode != 0) a.o.written += a.p
        return fd
    }

    /** Size, -1 when missing, -2 for a folder. */
    @JvmStatic @Synchronized fun stat(path: String): Long {
        val a = at(path) ?: return -1
        if (!a.link.tree) return if (a.p.isEmpty()) cr.openFileDescriptor(a.link.uri, "r")!!.use { it.statSize } else -1
        val n = node(a) ?: return -1
        if (n.dir) return -2
        // files that may have been written since the folder was listed are looked up again
        if (a.p in a.o.written) cr.query(doc(a, n.id), arrayOf(Document.COLUMN_SIZE), null, null, null)?.use { if (it.moveToFirst()) n.size = it.getLong(0) }
        return n.size
    }

    // the same for the library, by ref
    private fun inner(ref: String) = ref.removePrefix("links/@")
    fun exists(ref: String) = runCatching { stat(inner(ref)) != -1L }.getOrDefault(false)
    fun isFolder(ref: String) = runCatching { stat(inner(ref)) == -2L }.getOrDefault(false)
    fun stream(ref: String): java.io.FileInputStream? = open(inner(ref), 0).let { fd -> if (fd < 0) null else android.os.ParcelFileDescriptor.AutoCloseInputStream(android.os.ParcelFileDescriptor.adoptFd(fd)) }
    fun descriptor(ref: String): android.os.ParcelFileDescriptor? = runCatching { open(inner(ref), 0) }.getOrDefault(-1).let { fd -> if (fd < 0) null else android.os.ParcelFileDescriptor.adoptFd(fd) }
    /** A small text file, such as an M3U list. */
    fun text(ref: String): String? {
        return (stream(ref) ?: return null).use { i ->
            val b = ByteArray(262144); var n = 0
            while (n < b.size) { val k = i.read(b, n, b.size - n); if (k < 0) break; n += k }
            String(b, 0, n, Charsets.UTF_8)
        }
    }

    /** Names in a folder, with a slash after those that are folders themselves. */
    @JvmStatic @Synchronized fun list(path: String): Array<String>? {
        val a = at(path) ?: return null
        val m = (if (a.link.tree) kids(a, a.p) else null) ?: return null
        return (listOf("./", "../") + m.map { (k, v) -> if (v.dir) "$k/" else k }).toTypedArray()
    }

    /** 0 deletes, 1 renames or moves, 2 makes a folder. */
    @JvmStatic @Synchronized fun op(what: Int, path: String, to: String?): Int {
        val a = at(path) ?: return -1
        val p = a.p
        if (!a.link.tree || p.isEmpty()) return -1
        val home = kids(a, parent(p)) ?: return -1
        when (what) {
            0 -> {
                val n = home[leaf(p)] ?: return -1
                if (n.dir && kids(a, p)?.isEmpty() != true) return -1 // Android would delete everything in it
                if (!DocumentsContract.deleteDocument(cr, doc(a, n.id))) return -1
                home.remove(leaf(p)); a.o.dirs.remove(p); a.o.written -= p
            }
            1 -> {
                val b = at(to!!) ?: return -1
                if (b.link.id != a.link.id) return -1
                val q = b.p
                val n = home[leaf(p)] ?: return -1
                val dest = node(a, parent(q)) ?: return -1
                if (node(a, q).let { it != null && it !== n }) return -1
                var u = doc(a, n.id)
                try {
                    if (parent(p) != parent(q)) u = DocumentsContract.moveDocument(cr, u, doc(a, node(a, parent(p))!!.id), doc(a, dest.id)) ?: return -1
                    if (leaf(p) != leaf(q)) DocumentsContract.renameDocument(cr, u, leaf(q))
                } finally { a.o.dirs.clear() }
                if (a.o.written.remove(p)) a.o.written += q
            }
            2 -> { if (leaf(p) in home) return -2; create(a, Document.MIME_TYPE_DIR) ?: return -1 }
        }
        return 0
    }

    /** Disk images in a folder and the folders directly in it, as paths inside the link. */
    fun images(l: Link): List<String> {
        val a = At(Open(l), "")
        val out = ArrayList<String>()
        fun walk(p: String, depth: Int) {
            for ((k, n) in kids(a, p) ?: return) {
                val q = if (p.isEmpty()) k else "$p/$k"
                if (n.dir) { if (depth < 2) walk(q, depth + 1) } else if (Store.kindOfName(k) != null || Store.ext(k) == "slave") out += q
                if (out.size >= 2000) return
            }
        }
        walk("", 0)
        return out.sortedBy { it.lowercase() }
    }
}
