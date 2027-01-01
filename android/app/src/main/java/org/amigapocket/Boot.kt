package org.amigapocket

import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Finds out whether hard drives start by themselves, by looking for S/Startup-Sequence the way AmigaDOS does.
 * The core's WHDLoad helper boots in front of every hard drive. That is right for a drive that only holds a game, but on
 * a drive with a system of its own the startup work is done twice and the helper's WHDLoad settings hide the drive's own.
 */
object Boot {
    private class Image(f: FileInputStream) : Closeable {
        private val s = f
        private val c: FileChannel = f.channel
        val size = c.size()
        fun read(at: Long, n: Int): ByteBuffer? {
            if (at < 0 || at + n > size) return null
            val b = ByteBuffer.allocate(n)
            while (b.hasRemaining()) if (c.read(b, at + b.position()) <= 0) return null
            return b
        }
        override fun close() = s.close()
    }

    /** True if one of these drives, given in DH0, DH1... order, has a system that the Amiga starts. */
    fun hasSystem(refs: List<String>) = refs.withIndex().any { (n, r) -> runCatching { starts(r, n == 0) }.getOrDefault(false) }

    private fun starts(ref: String, first: Boolean): Boolean {
        val i = Store.item(ref) ?: return false
        if (i.folder) return first && folder(ref)
        if (Store.ext(i.name) != "hdf") return false // packed
        return (if (i.file != null) Image(FileInputStream(i.file)) else Image(Sd.stream(ref) ?: return false)).use { image(it, first) }
    }

    private fun folder(ref: String): Boolean {
        val f = File(Store.path(ref))
        if (ref.startsWith("media/")) return f.listFiles()?.firstOrNull { it.name.equals("s", true) }?.list()?.any { it.equals("startup-sequence", true) } ?: false
        val top = ref.removePrefix("links/@")
        val s = Sd.list(top)?.firstOrNull { it.equals("s/", true) } ?: return false
        return Sd.list("$top/$s")?.any { it.equals("startup-sequence", true) } ?: false
    }

    private fun image(f: Image, first: Boolean): Boolean {
        for (k in 0..15) {
            val b = f.read(k * 512L, 512) ?: break
            if (b.getInt(0) == 0x5244534B) return partitions(f, b.getInt(28)) // RDSK
        }
        // without a partition table the core makes it 32 sectors by 1 or 16 heads, and only DH0 counts
        if (!first) return false
        val cyl = if (f.size >= 1L shl 30) 512 else 32
        return fast(f, 0, f.size / 512 / cyl * cyl, 2, 512)
    }

    private fun partitions(f: Image, start: Int): Boolean {
        var at = start
        repeat(32) {
            if (at == -1) return false
            val b = f.read((at.toLong() and 0xFFFFFFFFL) * 512, 512) ?: return false
            if (b.getInt(0) != 0x50415254) return false // PART
            at = b.getInt(16)
            fun env(n: Int) = b.getInt(128 + n * 4).toLong() and 0xFFFFFFFFL
            if (b.getInt(20) and 3 != 1) return@repeat // not one to start from, or not mounted
            // other filesystems than Commodore's are only found on drives that were set up as a system
            if (env(16) shr 8 != 0x444F53L) return true
            val track = env(3) * env(5) * env(1) * 4
            val size = (env(1) * 4 * env(4).coerceAtLeast(1)).toInt()
            if (size !in 512..32768 || track <= 0) return@repeat
            if (fast(f, env(9) * track, (env(10) - env(9) + 1) * track / size, env(6), size, (env(16) and 255) >= 6)) return true
        }
        return false
    }

    /** Commodore's own filesystem, old and fast: the root block is in the middle, and folders are hash tables. */
    private fun fast(f: Image, from: Long, blocks: Long, reserved: Long, size: Int, long: Boolean = false): Boolean {
        fun block(n: Long) = if (n <= 0 || n >= blocks) null else f.read(from + n * size, size)
        fun find(dir: ByteBuffer, name: String): ByteBuffer? {
            val slots = size / 4 - 56
            var h = name.length
            for (c in name) h = (h * 13 + c.uppercaseChar().code) and 0x7FF
            var n = dir.getInt(24 + h % slots * 4).toLong() and 0xFFFFFFFFL
            repeat(2000) {
                val b = block(n) ?: return null
                val p = size - if (long) 184 else 80
                val len = b.get(p).toInt() and 255
                if (len == name.length && String(ByteArray(len) { b.get(p + 1 + it) }, Charsets.ISO_8859_1).equals(name, true)) return b
                n = b.getInt(size - 16).toLong() and 0xFFFFFFFFL
            }
            return null
        }
        val root = block((reserved + blocks - 1) / 2) ?: return false
        if (root.getInt(0) != 2 || root.getInt(size - 4) != 1) return false
        return find(find(root, "S") ?: return false, "Startup-Sequence") != null
    }
}
