package org.amigapocket

import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.CharBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** A problem with an archive that can be told to the player as it is. */
class ArchiveError(msg: String) : IOException(msg)

/**
 * A ZIP or 7Z file, opened where it is: only its list of contents and the files asked for are read, so its size does not
 * matter. ZIP is read here, because Android's own reader wants a path, which files used in place do not have.
 */
class Archive(private val name: String, private val open: () -> ParcelFileDescriptor?) {
    /** at: where it starts in a ZIP, or its number in a 7Z. */
    class Entry(val path: String, val size: Long, val crc: Long, val at: Long, val packed: Long = 0, val method: Int = 0, val locked: Boolean = false) {
        val leaf get() = path.substringAfterLast('/')
        val dir get() = path.substringBeforeLast('/', "")
        val kind = Store.kindOfName(path)
        /** An archive in the archive. */
        val nested = isArchive(path)
        /** Something for a drive, apart from archives and lists. */
        val image = kind != null && !nested && Store.ext(path) != "m3u"
        /** Tells the same file again, also in another archive. */
        val key get() = "$size:$crc:$leaf"
    }

    companion object {
        /** The list of the archive that was looked into last, by ref, so it isn't read twice on the way to its screen. */
        @Volatile var seen: Pair<String, List<Entry>>? = null

        fun isArchive(n: String) = Store.ext(n).let { it == "zip" || it == "7z" }
        fun of(f: File) = Archive(f.name) { ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) }
        fun of(i: Item) = if (i.file != null) of(i.file) else Archive(i.name) { Sd.descriptor(i.ref) }

        /** Progress of the one that is unpacking now: bytes so far, and whether to go on. */
        @Volatile var done = 0L; private set
        @Volatile var total = 0L; private set
        @Volatile var stop = false
        fun start() { done = 0; total = 0; stop = false }
        fun step(n: Long): Boolean { done += n; return !stop }

        /** True when it is one thing that goes into a drive as it is, such as a zipped disk or a WHDLoad game. */
        fun whole(l: List<Entry>): Boolean {
            val im = l.filter { it.image }
            return l.none { it.nested } && (im.size < 2 || im.all { Store.ext(it.path) == "slave" } && im.distinctBy { it.dir }.size == 1)
        }
        /** What could come out of it. Archives in it may hold anything. */
        fun kinds(l: List<Entry>): Set<Kind> = if (l.any { it.nested }) Kind.values().toSet() else l.mapNotNull { it.kind }.toSet().ifEmpty {
            if (l.any { it.path.endsWith("s/startup-sequence", true) }) setOf(Kind.HARD) else emptySet() }

        private fun fail(code: Int): Nothing = throw ArchiveError(when (code) {
            2 -> "It needs more memory than this device gives to an app."
            4 -> "It is packed in a way the app can't read, or it has a password."
            100 -> "There is not enough free space."
            101 -> "Stopped"
            102 -> "The file is in a block that is too large to unpack on this device."
            else -> "It is damaged or not complete."
        })
    }

    private fun <T> use(f: (ParcelFileDescriptor) -> T): T = (open() ?: throw ArchiveError("It can't be reached.")).use(f)

    /** All files in it, without folders and empty files. */
    fun list(): List<Entry> = use { d ->
        val head = ByteBuffer.allocate(4)
        FileInputStream(d.fileDescriptor).channel.let { it.read(head, 0) }
        if (head.getInt(0) == 0x377ABCAF) sevenList(d) else zipList(FileInputStream(d.fileDescriptor).channel)
    }.filter { it.leaf.isNotEmpty() && !it.leaf.startsWith(".") && !it.path.startsWith("__MACOSX/") }

    /** Unpacks files in one go, which is much quicker for a 7Z than one after the other. */
    fun extract(files: List<Pair<Entry, File>>) {
        if (files.isEmpty()) return
        val need = files.sumOf { it.first.size }
        done = 0; total = need
        if (files[0].second.parentFile!!.usableSpace < need + (32 shl 20)) fail(100)
        if (files.any { it.first.locked }) throw ArchiveError("It has a password.")
        val parts = files.map { (_, f) -> File(f.parentFile, ".${f.name}.part") }
        try {
            use { d ->
                val head = ByteBuffer.allocate(4)
                val ch = FileInputStream(d.fileDescriptor).channel
                ch.read(head, 0)
                if (head.getInt(0) == 0x377ABCAF) {
                    val out = ArrayList<ParcelFileDescriptor>()
                    try {
                        parts.forEach { out += ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE) }
                        val r = Native.sevenExtract(d.fd, IntArray(files.size) { files[it].first.at.toInt() }, IntArray(files.size) { out[it].fd })
                        if (r != 0) fail(r)
                    } finally { out.forEach { it.close() } }
                } else files.forEachIndexed { k, (e, _) -> FileOutputStream(parts[k]).use { zipOut(ch, e, it) } }
            }
            files.forEachIndexed { k, (_, f) -> if (!parts[k].renameTo(f)) fail(100) }
        } catch (e: IOException) {
            throw if (e is ArchiveError) e else ArchiveError(if (files[0].second.parentFile!!.usableSpace < (8 shl 20)) "There is not enough free space." else "It could not be read.")
        } finally { parts.forEach { it.delete() } }
    }

    // ---- 7Z: seven.c ----

    private fun sevenList(d: ParcelFileDescriptor): List<Entry> {
        val s = Native.sevenList(d.fd) ?: fail(2)
        if (s.isNotEmpty() && !s.endsWith("\n")) fail(s.toInt())
        return s.lineSequence().filter { it.isNotEmpty() }.map { l ->
            val (i, size, crc, path) = l.split(' ', limit = 4)
            Entry(path.replace('\\', '/').trim('/'), size.toLong(), crc.toLong(), i.toLong())
        }.toList()
    }

    // ---- ZIP, also larger than 4 GB ----

    private fun read(ch: FileChannel, at: Long, n: Int): ByteBuffer {
        val b = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
        while (b.hasRemaining()) if (ch.read(b, at + b.position()) <= 0) fail(-1)
        b.flip(); return b
    }
    private fun u32(b: ByteBuffer, i: Int) = b.getInt(i).toLong() and 0xFFFFFFFFL
    private fun u16(b: ByteBuffer, i: Int) = b.getShort(i).toInt() and 0xFFFF

    private fun zipList(ch: FileChannel): List<Entry> {
        val total = ch.size()
        val n = minOf(total, 65557L).toInt()
        if (n < 22) fail(-1)
        val tail = read(ch, total - n, n)
        // the end record has a comment of any length after it
        var e = n - 22
        while (e >= 0 && !(tail.getInt(e) == 0x06054b50 && e + 22 + u16(tail, e + 20) <= n)) e--
        if (e < 0) throw ArchiveError(if (tail.getInt(0) == 0x04034b50) "It is not complete." else "It is not a ZIP or 7Z file, or it is damaged.")
        var size = u32(tail, e + 12); var at = u32(tail, e + 16)
        var end = total - n + e
        if (size == 0xFFFFFFFFL || at == 0xFFFFFFFFL || u16(tail, e + 10) == 0xFFFF) {
            val loc = if (end >= 20) read(ch, end - 20, 20) else null
            if (loc != null && loc.getInt(0) == 0x07064b50) {
                end = loc.getLong(8)
                if (end < 0 || end > total - 56) fail(-1)
                val big = read(ch, end, 56)
                if (big.getInt(0) != 0x06064b50) fail(-1)
                size = big.getLong(40); at = big.getLong(48)
            }
        }
        if (size < 0 || size > end || size > 256 shl 20) fail(-1)
        // something may have been put in front of the ZIP, which shifts everything
        val shift = end - size - at
        val b = read(ch, end - size, size.toInt())
        val out = ArrayList<Entry>()
        var p = 0
        while (p + 46 <= b.limit() && b.getInt(p) == 0x02014b50) {
            val flags = u16(b, p + 8); val nl = u16(b, p + 28); val xl = u16(b, p + 30)
            val next = p + 46 + nl + xl + u16(b, p + 32)
            if (next > b.limit()) fail(-1)
            var packed = u32(b, p + 20); var full = u32(b, p + 24); var where = u32(b, p + 42)
            val raw = ByteArray(nl); b.position(p + 46); b.get(raw)
            var name = text(raw, flags and 0x800 != 0)
            var x = p + 46 + nl
            while (x + 4 <= p + 46 + nl + xl) {
                val id = u16(b, x); val len = u16(b, x + 2); var q = x + 4; val stop = minOf(q + len, p + 46 + nl + xl)
                if (id == 1) {
                    if (full == 0xFFFFFFFFL && q + 8 <= stop) { full = b.getLong(q); q += 8 }
                    if (packed == 0xFFFFFFFFL && q + 8 <= stop) { packed = b.getLong(q); q += 8 }
                    if (where == 0xFFFFFFFFL && q + 8 <= stop) where = b.getLong(q)
                } else if (id == 0x7075 && len > 5) { val u = ByteArray(stop - q - 5); b.position(q + 5); b.get(u); name = text(u, true) }
                x += 4 + len
            }
            name = name.replace('\\', '/')
            if (!name.endsWith("/") && full > 0) out += Entry(name.trim('/'), full, u32(b, p + 16), where + shift, packed, u16(b, p + 10), flags and 1 != 0)
            p = next
        }
        return out
    }

    private fun text(b: ByteArray, utf: Boolean): String {
        if (!utf && b.all { it >= 0 }) return String(b, Charsets.ISO_8859_1)
        runCatching { return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).let(CharBuffer::toString) }
        return String(b, runCatching { Charset.forName("IBM437") }.getOrDefault(Charsets.ISO_8859_1))
    }

    private fun zipOut(ch: FileChannel, e: Entry, out: FileOutputStream) {
        if (e.method != 0 && e.method != 8) fail(4)
        val h = read(ch, e.at, 30)
        if (h.getInt(0) != 0x04034b50) fail(-1)
        var at = e.at + 30 + u16(h, 26) + u16(h, 28)
        var left = e.packed
        var got = 0L
        val crc = CRC32(); val inf = Inflater(true)
        val src = ByteArray(65536); val dst = ByteArray(65536)
        fun put(b: ByteArray, n: Int) {
            got += n
            if (got > e.size) fail(-1)
            crc.update(b, 0, n); out.write(b, 0, n)
            if (!step(n.toLong())) fail(101)
        }
        try {
            while (left > 0) {
                val n = ch.read(ByteBuffer.wrap(src, 0, minOf(left, src.size.toLong()).toInt()), at)
                if (n <= 0) fail(-1)
                at += n; left -= n
                if (e.method == 0) { put(src, n); continue }
                inf.setInput(src, 0, n)
                while (!inf.finished()) { val k = inf.inflate(dst); if (k > 0) put(dst, k) else if (inf.needsInput() || inf.needsDictionary()) break }
                if (inf.finished()) break
            }
        } catch (x: DataFormatException) { fail(-1) } finally { inf.end() }
        if (got != e.size || crc.value != e.crc) fail(-1)
    }
}
