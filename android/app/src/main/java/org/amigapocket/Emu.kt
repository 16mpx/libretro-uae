package org.amigapocket

import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

/** Owns the emulation thread. The core is only ever touched from there. */
object Emu {
    /** Disks the core knows, and what is in DF0-DF3 (null: no such drive) and the CD drive. */
    class DiskBox(val refs: List<String>, val drives: List<String?>, val cd: String)

    interface Listener {
        fun onFrame() {}
        fun onLeds(bits: Int) {}
        fun onMessage(text: String, error: Boolean) {}
        fun onStopped() {}
        fun onModel() {}
    }

    private val main = Handler(Looper.getMainLooper())
    private val jobs = ConcurrentLinkedQueue<() -> Unit>()
    private val lock = Object()
    private var thread: Thread? = null
    @Volatile private var quit = false
    @Volatile private var optionsDirty = false
    @Volatile var listener: Listener? = null
    @Volatile var paused = false; private set
    @Volatile var fast = false; private set
    @Volatile var model = ""; private set
    /** What changed options are waiting for: 1 a reset, 2 switching off and on. */
    @Volatile var pending = 0
    /** The hard drives start by themselves, so the core's WHDLoad helper stays out. */
    @Volatile var ownSystem = false; private set
    val running get() = thread != null

    /** The drives as they were when the machine was switched on. */
    private var session = JSONObject()

    // ---- control, from the UI thread ----

    /** With a state to restore, system says if its machine ran without the WHDLoad helper, which has to stay so. */
    fun powerOn(restore: File? = null, system: Boolean? = null) {
        if (thread != null) return
        quit = false; paused = false; fast = false; pending = 0; model = ""
        jobs.clear()
        session = slots()
        ownSystem = system ?: Store.slot("hd")?.let { i -> i.kind == Kind.HARD && Boot.hasSystem(if (Store.isSet(i)) Store.setFiles(i) else listOf(i.ref)) } ?: false
        if (ownSystem) session.put("system", true)
        thread = Thread(null, { loop(restore) }, "emulation", 16L shl 20).apply { start() }
    }

    private val SLOTS = listOf("df0", "df1", "df2", "df3", "hd", "cd")
    private fun slots() = JSONObject().apply { SLOTS.forEach { k -> Store.str(k)?.let { put(k, it) } }; for (i in 1..3) if (Store.connected(i)) put("con$i", true) }

    /** Stops the machine; the core writes changed floppies on the way out. */
    fun powerOff() {
        val t = thread ?: return
        quit = true
        wake()
        t.join(8000)
    }

    fun pause(on: Boolean) { paused = on; if (on) releaseInput(); wake() }
    fun setFast(on: Boolean) { fast = on; post { Native.setFastForward(on) } }
    fun optionsChanged(needs: Int = 0) { if (running) pending = maxOf(pending, needs); optionsDirty = true; wake() }
    private fun wake() = synchronized(lock) { lock.notifyAll() }

    /** Runs a job on the emulation thread and the result on the UI thread. */
    fun <T> post(job: () -> T, done: (T) -> Unit) { jobs.add { val r = job(); main.post { done(r) } }; wake() }
    fun post(job: () -> Unit) { jobs.add(job); wake() }

    /** Puts one Amiga in the core's hands. Everything in the drives that is not the content itself is inserted afterwards. */
    private fun begin(): Boolean {
        fun path(k: String) = Store.slot(k)?.let { i ->
            if (i.link != null && !Sd.usable(i.link)) { say("${i.name} can't be reached, so that drive is empty", true); null } else Store.path(i.ref)
        }
        /** The same for what the machine starts with, which the core opens itself. */
        fun whole(k: String): String? {
            if (path(k) == null) return null
            return Store.corePath(Store.slot(k)!!) ?: run { say("Nothing of ${Store.slot(k)!!.name} can be reached", true); null }
        }
        Sd.refresh()
        val hd = if (Store.slot("hd") != null) whole("hd") else null
        val cd = path("cd"); val df = (0..3).map { path("df$it") }
        val first = if (hd != null) null else if (cd != null) "cd" else if (df[0] != null) "df0" else null
        if (!Native.start(hd ?: first?.let { whole(it) })) return false
        for ((p, t) in ports()) Native.device(p, t)
        if (hd != null && cd != null) Native.insert(4, cd)
        for (i in 1..3) if (Store.connected(i)) Native.connect(i, true)
        for (i in 3 downTo 0) df[i]?.let { if (i > 0 || first != "df0") insertPath(i, it) }
        return true
    }

    /** Puts a disk in a drive; the disks of a set go into the disk list and as many drives as there are. */
    private fun insertPath(drive: Int, path: String): Boolean {
        val set = Store.item(Store.refOf(path))?.let { Store.setFiles(it) } ?: emptyList()
        if (set.isEmpty()) return Native.insert(drive, path)
        for (r in set.take(20)) Native.insert(drive, Store.path(r))
        if (drive == 0 && Store.get("puae_floppy_multidrive") != "disabled") for (i in minOf(3, set.size - 1) downTo 1) Native.insert(i, Store.path(set[i]))
        return Native.insert(drive, Store.path(set[0]))
    }

    /** Controller types chosen in the settings, by libretro port. */
    private fun ports() = (0..5).mapNotNull { p -> val t = Store.num("dev$p", -1); if (t >= 0) p to t else if (p < 2) p to Dev.AUTO else null }
    fun deviceChanged() { if (running) post { for ((p, t) in ports()) Native.device(p, t) } }

    private fun say(s: String, error: Boolean = false) = main.post { listener?.onMessage(s, error) }

    // ---- input ----

    private val touch = IntArray(4)
    private val hard = IntArray(4)
    fun auto(port: Int, on: Boolean) = Native.autofire(port, if (on) 1 shl Pad.B else 0, Store.get("puae_turbo_pulse").toIntOrNull() ?: 6)
    fun touchPad(port: Int, bits: Int) { touch[port] = bits; Native.pad(port, bits or hard[port]) }
    fun hardPad(port: Int, bits: Int) { hard[port] = bits; Native.pad(port, bits or touch[port]) }
    private fun releaseInput() { touch.fill(0); hard.fill(0); Native.releaseAll() }

    // ---- emulation thread ----

    private fun loop(restore: File?) {
        var audio: Audio? = null
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY)
        try {
            Store.pushOptions()
            optionsDirty = false
            if (!begin()) { say("The emulator core could not start", true); return }
            if (restore != null) {
                repeat(3) { Native.runFrame(ShortArray(16384)) }
                if (!Native.loadState(restore.path)) say("That state could not be restored", true)
            }
            audio = Audio()
            val buf = ShortArray(32768)
            var led = -1
            var skip = 0
            while (!quit) {
                while (true) (jobs.poll() ?: break).invoke()
                if (optionsDirty) { optionsDirty = false; Store.pushOptions() }
                if (paused) {
                    audio.idle()
                    synchronized(lock) { if (paused && !quit && jobs.isEmpty() && !optionsDirty) lock.wait(500) }
                    continue
                }
                val n = Native.runFrame(buf)
                if (Native.wantsQuit()) break
                val l = Native.leds()
                if (l != led) { led = l; main.post { listener?.onLeds(l) } }
                if (model.isEmpty()) { model = Native.model(); main.post { listener?.onModel() } }
                Native.takeMessage()?.let { m -> say(m.substring(1), m[0] >= '3') }
                val auto = Native.coreFast()
                if (fast || auto) {
                    val speed = if (auto) 0 else Store.num("ffspeed", 4)
                    if (++skip >= speed || speed == 0 && skip >= 8) { skip = 0; listener?.onFrame() }
                    audio.fast(speed)
                } else {
                    listener?.onFrame()
                    audio.play(buf, n)
                }
            }
        } catch (t: Throwable) {
            android.util.Log.e("amigapocket", "emulation thread", t)
            say("Emulation stopped: ${t.message}", true)
        } finally {
            while (true) (jobs.poll() ?: break).runCatching { invoke() }
            audio?.close()
            Native.stop()
            thread = null
            main.post { listener?.onStopped() }
        }
    }

    /** Plays each frame with blocking writes, so the sound card clock sets the speed. */
    private class Audio {
        private var rate = 0
        private var track: AudioTrack? = null
        private var next = 0L

        private fun open(r: Int) {
            close()
            rate = r
            track = runCatching {
                val min = AudioTrack.getMinBufferSize(r, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                val want = maxOf(min, r * 4 * Store.num("latency", 80) / 1000)
                val b = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(r).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(want)
                if (Build.VERSION.SDK_INT >= 26) b.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                b.build().apply { check(state == AudioTrack.STATE_INITIALIZED) }
            }.getOrNull()
        }

        fun play(buf: ShortArray, n: Int) {
            val r = Native.sampleRate().toInt()
            if (r != rate) open(r)
            val t = track
            if (t == null || n == 0) return pace(1.0)
            t.setVolume(if (Store.flag("mute", false)) 0f else Store.num("volume", 100) / 100f)
            if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
            if (t.write(buf, 0, n) < 0) { rate = 0; pace(1.0) } else next = System.nanoTime()
        }

        fun fast(speed: Int) { if (speed > 0) pace(1.0 / speed) }

        private fun pace(f: Double) {
            val step = (1e9 / Native.fps().coerceAtLeast(1.0) * f).toLong()
            val now = System.nanoTime()
            next = maxOf(next + step, now - 5 * step)
            val d = next - now
            if (d > 0) Thread.sleep(d / 1_000_000, (d % 1_000_000).toInt())
        }

        fun idle() { track?.let { if (it.playState == AudioTrack.PLAYSTATE_PLAYING) it.pause() } }
        fun close() { track?.runCatching { release() }; track = null; rate = 0 }
    }

    // ---- disks ----

    private fun box() = DiskBox((0 until Native.diskCount()).map { Store.refOf(Native.diskPath(it)) }.filter { it.isNotEmpty() },
        (0..3).map { i -> Native.inserted(i)?.let { Store.refOf(it) } }, Store.refOf(Native.inserted(4) ?: ""))
    fun disks(done: (DiskBox) -> Unit) = post({ box() }, done)
    /** Drive 0 to 3, or 4 for the CD. */
    fun insert(drive: Int, ref: String?, done: (Boolean) -> Unit) = post({
        val ok = if (ref == null) Native.insert(drive, null) else if (drive == 4) Native.insert(4, Store.path(ref)) else insertPath(drive, Store.path(ref))
        model = Native.model(); ok
    }, done)
    fun swap(done: (Unit) -> Unit) = post({
        val a = Native.inserted(0); val b = Native.inserted(1)
        Native.insert(0, null); Native.insert(1, null)
        if (!b.isNullOrEmpty()) Native.insert(0, b)
        if (!a.isNullOrEmpty()) Native.insert(1, a)
    }, done)

    // ---- save states ----

    fun stateFile(slot: Int) = File(Store.states, if (slot == 0) "auto.state" else "slot$slot.state")
    private fun side(f: File, e: String) = File(f.path.removeSuffix(".state") + e)
    fun thumb(slot: Int) = side(stateFile(slot), ".png")
    fun stateTitle(slot: Int): String? = runCatching { JSONObject(side(stateFile(slot), ".json").readText()).getString("title") }.getOrNull()

    /** Emulation thread only. */
    private fun writeState(slot: Int): Boolean {
        val f = stateFile(slot)
        val tmp = File(f.path + ".part")
        if (!Native.saveState(tmp.path)) { tmp.delete(); return false }
        val b = box()
        val what = Store.str("hd") ?: b.cd.ifEmpty { b.drives[0] }?.ifEmpty { null }
        val title = Machine.of(Native.model()).name + ", " + (what?.let { Store.title(it) } ?: "no disk")
        val meta = JSONObject().put("title", title).put("slots", session).put("options", JSONObject().apply { Store.sessionKeys().forEach { put(it, Store.get(it)) } })
        screenshot()?.let { s ->
            Bitmap.createScaledBitmap(s, 240, 180, true).run { thumb(slot).outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        side(f, ".json").writeText(meta.toString())
        return tmp.renameTo(f)
    }

    fun save(slot: Int, done: (Boolean) -> Unit) = post({ runCatching { writeState(slot) }.getOrDefault(false) }, done)

    /**
     * Restores a slot. If it was made with another machine or other disks, the settings are put back and
     * the machine restarts first. Returns through done whether a restart is needed by the caller.
     */
    fun load(slot: Int, done: (Boolean) -> Unit) {
        val f = stateFile(slot)
        val m = runCatching { JSONObject(side(f, ".json").readText()) }.getOrNull() ?: return done(false)
        val o = m.getJSONObject("options"); val s = m.getJSONObject("slots")
        val gone = SLOTS.mapNotNull { k -> s.optString(k).takeIf { it.isNotEmpty() && Store.item(it) == null } }
        if (gone.isNotEmpty()) { say("${gone.joinToString { it.substringAfterLast('/') }} is no longer in the library", true); if (!running) powerOn(); return done(false) }
        val same = running && pending < 2 && Store.sessionKeys().all { !o.has(it) || o.optString(it) == Store.get(it) } && s.toString() == session.toString()
        if (same) return post({ Native.loadState(f.path) }, done)
        powerOff()
        Store.prefs.edit().apply { Store.sessionKeys().forEach { if (o.has(it)) putString("o.$it", o.getString(it)) } }.apply()
        SLOTS.forEach { k -> Store.put(k, s.optString(k).ifEmpty { null }) }
        for (i in 1..3) Store.put("con$i", s.optBoolean("con$i"))
        powerOn(f, s.optBoolean("system"))
        done(true)
    }

    fun hasState(slot: Int) = stateFile(slot).exists()
    fun deleteState(slot: Int) { stateFile(slot).delete(); thumb(slot).delete(); side(stateFile(slot), ".json").delete() }

    /** Keeps the session safe when the app leaves the screen; waits briefly so Android cannot kill it half-way. */
    fun autoSave() {
        if (!running) return
        val done = java.util.concurrent.CountDownLatch(1)
        // A state of an Amiga with a lot of memory takes too long for the moment Android gives a closing app
        post { runCatching { if (Native.stateSize() <= 64L shl 20) writeState(0) else deleteState(0) }; done.countDown() }
        done.await(4, java.util.concurrent.TimeUnit.SECONDS)
    }

    fun screenshot(): Bitmap? {
        val s = Native.frameSize(); val w = s shr 16; val h = s and 0xFFFF
        if (w <= 0 || h <= 0) return null
        val px = IntArray(maxOf(w * h, 1536 * 1152))
        val r = Native.copyFrame(px)
        if (r == 0) return null
        return Bitmap.createBitmap(px, r shr 16, r and 0xFFFF, Bitmap.Config.ARGB_8888)
    }
}
