package org.amigapocket

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.amigapocket.Ui.add
import org.amigapocket.Ui.dp
import kotlin.math.abs
import kotlin.math.min

/** First screen: choose an Amiga, its Kickstart and what is in its drives, and switch it on. */
class HomeActivity : BaseActivity() {
    override fun onResume() { super.onResume(); build() }
    private var at = 0

    private fun build() {
        findViewById<View>(R.id.home_list)?.let { at = it.scrollY }
        val m = Machine.current
        val wide = resources.displayMetrics.widthPixels; val land = wide > resources.displayMetrics.heightPixels
        val root = LinearLayout(this).apply { orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; setBackgroundColor(Ui.CASE) }

        fun chips(names: List<String>, now: Int, pick: (Int) -> Unit) = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            val l = LinearLayout(context).apply { setPadding(dp(10), 0, dp(10), 0) }
            names.forEachIndexed { i, n ->
                val on = i == now
                l.addView(TextView(context).apply {
                    text = n; textSize = 14f; setTextColor(if (on) 0xFFFFFFFF.toInt() else Ui.INK); gravity = Gravity.CENTER
                    background = Ui.plate(context, if (on) Ui.BLUE else Ui.PLATE, 6, if (on) 0 else Ui.LINE)
                    setPadding(dp(13), 0, dp(13), 0); isSelected = on
                    setOnClickListener { pick(i) }
                }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginEnd = dp(6) })
            }
            addView(l)
            post { l.getChildAt(now)?.let { c -> scrollTo(c.left + c.width / 2 - width / 2, 0) } }
        }

        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        fun step(k: Int) { Store.setMachine(Machine.ALL[(Machine.ALL.indexOf(m) + k + Machine.ALL.size) % Machine.ALL.size]); build() }
        val picH = if (land) 0 else min((wide * 0.55f).toInt(), dp(360))
        left.addView(MachineView(this) { step(it) }, LinearLayout.LayoutParams(-1, picH, if (land) 1f else 0f))
        left.add(Ui.text(this, m.name, 27f, bold = true).apply { gravity = Gravity.CENTER })
        left.add(Ui.text(this, m.spec, 14f, Ui.SOFT).apply { gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), dp(10)) })
        left.addView(chips(Machine.ALL.map { it.name }, Machine.ALL.indexOf(m)) { Store.setMachine(Machine.ALL[it]); build() }, LinearLayout.LayoutParams(-2, dp(50)))
        val names = Store.opt("puae_model").values.toMap()
        // "A500 (v1.3, 0.5M Chip)" says the name already in the row above
        if (m.models.size > 1) left.addView(chips(m.models.map { (names[it] ?: it).let { n -> if ('(' in n) n.substringAfter('(').removeSuffix(")") + n.substringBefore('(').trim().substringAfter('/', "").let { c -> if (c.isEmpty()) "" else ", 68$c" } else n } },
            m.models.indexOf(Store.get("puae_model"))) { Store.setModel(m.models[it]); build() }, LinearLayout.LayoutParams(-2, dp(50)))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(16)) }
        if (Emu.hasState(0)) {
            val r = Ui.row(this, "Continue", Emu.stateTitle(0)) { start(true) }
            BitmapFactory.decodeFile(Emu.thumb(0).path)?.let { b -> r.addView(ImageView(this).apply { setImageBitmap(b) }, 0, LinearLayout.LayoutParams(dp(68), dp(51)).apply { marginEnd = dp(12) }) }
            col.add(r)
        }
        col.add(Ui.row(this, "Kickstart", Store.kickLine(), R.drawable.ic_chip) { startActivity(Intent(this, KickActivity::class.java)) }, 8)
        fun drive(k: String, icon: Int, sub: String?, note: String?): View {
            val n = LibraryActivity.slotName(k); val i = Store.slot(k)
            val row = Ui.row(this, n, (i?.let { Store.title(it.ref) } ?: sub) + (note?.let { "\n$it" } ?: ""), icon) {
                launch(Intent(this, LibraryActivity::class.java).putExtra("pick", k)) { r -> Store.setSlot(k, r.getStringExtra("ref")); build() }
            }
            val plug = k.startsWith("df") && k != "df0" && i == null
            if (i != null) row.addView(Ui.icon(this, R.drawable.ic_eject, "Eject $n", Ui.SOFT) { Store.setSlot(k, null); build() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            else if (plug) {
                val num = k.last() - '0'; val on = Store.connected(num)
                row.addView(Ui.icon(this, if (on) R.drawable.ic_trash else R.drawable.ic_plus, if (on) "Unplug $n" else "Plug in $n without a disk", Ui.SOFT) { Store.put("con$num", !on); build() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            }
            return row
        }
        fun two(a: View, b: View) = col.add(LinearLayout(this).apply { addView(a, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(8) }); addView(b, LinearLayout.LayoutParams(0, -1, 1f)) }, 8)
        fun df(i: Int) = drive("df$i", R.drawable.ic_disk, if (Store.connected(i)) "Empty" else "Not plugged in",
            if (Store.connected(i) && (1..3).count { Store.connected(it) } > 1 && i == (1..3).last { Store.connected(it) } && Store.fewDrives()) "AROS hangs on this Amiga with more than two drives" else null)
        // a phone held upright is too narrow for two drives side by side
        val room = (if (land) wide / 2 else min(wide, dp(720))) > dp(480)
        if (room) { two(df(0), df(1)); two(df(2), df(3)) } else for (i in 0..3) if (i < 2 || Store.connected(i) || Store.connected(i - 1)) col.add(df(i), 8)
        val hd = drive("hd", R.drawable.ic_hard, "None", if (Store.slot("hd") == null) "Hard drive, WHDLoad or .uae" else Store.slot("hd")!!.kind.let { if (it == Kind.HARD) Store.slot("hd")!!.let { i -> if (Store.isSet(i)) Store.setFiles(i).mapIndexed { n, r -> "DH$n ${Store.title(r)}" }.joinToString() else null } else it.title.removeSuffix("s") })
        val cd = drive("cd", R.drawable.ic_cd, "Empty", if (Store.slot("cd") != null && Machine.live.shape.let { it != Shape.CDTV && it != Shape.CD32 }) "The ${Machine.live.name} has no CD drive of its own" else null)
        if (room) two(hd, cd) else { col.add(hd, 8); col.add(cd, 8) }
        fun value(k: String, t: String) = Ui.row(this, t, Store.label(k).let { if (it == "disabled") "None" else it }) { choose(k, t) }
        two(value("puae_chipmem_size", "Chip RAM"), value("puae_bogomem_size", "Slow RAM"))
        two(value("puae_fastmem_size", "Fast RAM"), value("puae_video_standard", "PAL or NTSC"))
        col.add(value("puae_cart_file", "Cartridge"), 8)
        two(Ui.button(this, "Library", R.drawable.ic_folder) { startActivity(Intent(this, LibraryActivity::class.java)) },
            Ui.button(this, "Settings", R.drawable.ic_settings) { startActivity(Intent(this, OptionsActivity::class.java)) })

        val power = Ui.button(this, "Power on", R.drawable.ic_power, true) { start(false) }
        fun foot(c: LinearLayout) = c.addView(FrameLayout(this).apply { setPadding(dp(14), dp(8), dp(14), dp(12)); addView(power, FrameLayout.LayoutParams(min(wide - dp(28), dp(520)), dp(54), Gravity.CENTER)) }, LinearLayout.LayoutParams(-1, -2))
        val scroll = ScrollView(this).apply { id = R.id.home_list; post { scrollTo(0, at) } }
        if (land) {
            foot(left)
            root.addView(left, LinearLayout.LayoutParams(0, -1, 1f))
            root.addView(scroll.apply { addView(col) }, LinearLayout.LayoutParams(0, -1, 1f))
        } else {
            val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; add(left); addView(col, LinearLayout.LayoutParams(min(wide, dp(720)), -2)) }
            root.addView(scroll.apply { addView(inner) }, LinearLayout.LayoutParams(-1, 0, 1f))
            foot(root)
        }
        setContentView(root)
        Ui.insets(root)
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); build() }

    private fun start(resume: Boolean) {
        fun go() = startActivity(Intent(this, EmuActivity::class.java).putExtra("resume", resume))
        val l = listOf("df0", "df1", "df2", "df3", "hd", "cd").mapNotNull { Store.slot(it) }
        if (resume || l.none { it.link != null || Store.isSet(it) }) return go()
        Ui.busy(this, "Opening\u2026", { Store.unreachable() }) { r ->
            val x = r.getOrNull() ?: emptyList()
            if (x.isEmpty()) return@busy go()
            Ui.confirm(this, "${x.take(3).joinToString()} can't be reached", "${if (x.size == 1) "It is" else "They are"} no longer where ${if (x.size == 1) "it was" else "they were"}, or the memory card is out. Put ${if (x.size == 1) "it" else "them"} back and try again.", "Start without ${if (x.size == 1) "it" else "them"}") { go() }
        }
    }

    private fun choose(key: String, title: String) {
        val o = Store.opt(key)
        if (o.values.size < 2) return Ui.tell(this, "No cartridges yet", "Add cartridge ROMs, such as Action Replay or HRTMon, under Settings, Files for the Amiga.")
        Ui.pick(this, title, o.values.map { it.second }, o.values.indexOfFirst { it.first == Store.get(key) }) { Store.set(key, o.values[it].first); build() }
    }
}

/** Picture of the selected computer, drawn from the same keycaps as the live keyboard. Swipe to change machine. */
@SuppressLint("ViewConstructor")
class MachineView(ctx: Context, private val swipe: (Int) -> Unit) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val m = Machine.current
    private val art = KeyArt(m)
    private var x0 = 0f
    init { contentDescription = "${m.name}. Swipe to change machine" }

    private fun plastic(c: Canvas, r: RectF, rad: Float, top: Float = 0.10f, bottom: Float = -0.08f) {
        p.color = 0xFF000000.toInt()
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, KeyArt.shade(m.case, top), KeyArt.shade(m.case, bottom), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, p); p.shader = null
    }

    private fun shadow(c: Canvas, r: RectF, u: Float) {
        for (i in 3 downTo 1) { p.color = 0x14000000; c.drawRoundRect(r.left - i * u * 0.05f, r.top + u * 0.3f, r.right + i * u * 0.05f, r.bottom + i * u * 0.14f, u * 0.5f, u * 0.5f, p) }
    }

    private fun box(c: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float, col: Int) { p.shader = null; p.color = col; c.drawRoundRect(l, t, r, b, rad, rad, p) }

    private fun keyboard(c: Canvas, x: Float, y: Float, u: Float) {
        val map = KeyLegends.current
        val sx = x + (KeyLayout.MAIN_W + 0.35f) * u
        val g = 0.12f * u
        art.well(c, RectF(x - g, y - g, x + KeyLayout.MAIN_W * u + g, y + 6 * u + g), u)
        art.well(c, RectF(sx - g, y + u - g, sx + 3 * u + g, y + 2 * u + g), u)
        art.well(c, RectF(sx - g, y + 3 * u - g, sx + 3 * u + g, y + 5 * u + g), u)
        if (m.keypad) art.well(c, RectF(sx + 3.35f * u - g, y + u - g, sx + 7.35f * u + g, y + 6 * u + g), u)
        fun put(ks: List<Key>, ox: Float, oy: Float) = ks.forEach { art.key(c, it, RectF(ox + it.x * u, oy + it.y * u, ox + (it.x + it.w) * u, oy + (it.y + it.h) * u), u, u, map, false) }
        put(KeyLayout.main(map.containsKey(KeyLayout.ISO)), x, y)
        put(KeyLayout.side(m.keypad), sx, y + u)
    }

    private fun badge(c: Canvas, s: String, x: Float, y: Float, size: Float, col: Int = 0xFF3A3B3F.toInt()) {
        p.shader = null; p.typeface = Typeface.create("sans-serif", Typeface.BOLD); p.textSize = size; p.color = col; p.letterSpacing = 0.06f
        c.drawText(s, x, y, p); p.letterSpacing = 0f
    }

    private fun lights(c: Canvas, x: Float, y: Float, u: Float) {
        box(c, x, y, x + 1.0f * u, y + 0.24f * u, u * 0.06f, 0xFFD8432B.toInt())
        box(c, x + 1.25f * u, y, x + 2.25f * u, y + 0.24f * u, u * 0.06f, 0xFF46C65A.toInt())
    }

    override fun onDraw(c: Canvas) = when (m.shape) { Shape.WEDGE -> wedge(c); Shape.DESK -> desk(c); Shape.CDTV -> cdtv(c); Shape.CD32 -> cd32(c) }

    /** One-piece case: grooved rear deck, keyboard, floppy slot in the right side. */
    private fun wedge(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val kw = KeyLayout.MAIN_W + 0.35f + KeyLayout.sideW(m.keypad)
        val high = if (m.keypad) 10.2f else 9.0f; val deck = high - 7.2f
        val u = min((w * 0.92f) / (kw + 1.3f), h * 0.90f / high)
        val r = RectF((w - (kw + 1.3f) * u) / 2, (h - high * u) / 2, (w + (kw + 1.3f) * u) / 2, (h + high * u) / 2)
        shadow(c, r, u); plastic(c, r, u * 0.4f)
        // cooling grooves
        p.color = KeyArt.shade(m.case, -0.26f); p.strokeWidth = u * 0.11f
        val from = r.left + (if (m.keypad) 8.5f else 9.5f) * u
        var x = from
        while (x < r.right - 0.8f * u) { c.drawLine(x, r.top + 0.45f * u, x, r.top + (deck - 0.75f) * u, p); x += u * 0.44f }
        p.color = KeyArt.shade(m.case, -0.16f); p.strokeWidth = u * 0.05f
        c.drawLine(r.left, r.top + (deck - 0.3f) * u, r.right, r.top + (deck - 0.3f) * u, p)
        badge(c, m.badge, r.left + 0.75f * u, r.top + (deck - 0.95f) * u, 0.72f * u)
        lights(c, r.right - 3.1f * u, r.top + (deck - 0.12f) * u, u)
        keyboard(c, r.left + 0.65f * u, r.top + (deck + 0.35f) * u, u)
        // the floppy slot shows in the right edge
        box(c, r.right - 0.16f * u, r.top + (deck + 1.2f) * u, r.right + 0.05f * u, r.top + (deck + 4.2f) * u, u * 0.05f, 0xFF2A2B2E.toInt())
    }

    /** Desktop box with drives, and the detached keyboard in front. */
    private fun desk(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val kw = KeyLayout.MAIN_W + 0.35f + KeyLayout.sideW(true)
        val u = min((w * 0.90f) / (kw + 1.2f), h * 0.94f / 13.6f)
        val top = (h - 13.4f * u) / 2; val bw = 21f
        val r = RectF((w - bw * u) / 2, top, (w + bw * u) / 2, top + 5.2f * u)
        shadow(c, r, u); plastic(c, r, u * 0.22f, 0.08f, -0.08f)
        val new = m.name == "A4000"
        p.color = KeyArt.shade(m.case, -0.20f); p.strokeWidth = u * 0.07f
        c.drawLine(r.left, r.top + 0.8f * u, r.right, r.top + 0.8f * u, p)
        // two 3.5 inch bays and the wide one
        for (k in 0..1) {
            val f = RectF(r.right - 6.2f * u, r.top + (1.15f + k * 1.85f) * u, r.right - 0.8f * u, r.top + (2.75f + k * 1.85f) * u)
            box(c, f.left, f.top, f.right, f.bottom, u * 0.1f, KeyArt.shade(m.case, -0.10f))
            if (k == 0) {
                box(c, f.left + 0.4f * u, f.top + 0.45f * u, f.right - 0.4f * u, f.top + 0.68f * u, u * 0.06f, 0xFF26272A.toInt())
                box(c, f.right - 1.3f * u, f.bottom - 0.55f * u, f.right - 0.5f * u, f.bottom - 0.25f * u, u * 0.05f, KeyArt.shade(m.case, -0.28f))
                box(c, f.left + 0.5f * u, f.bottom - 0.46f * u, f.left + 0.9f * u, f.bottom - 0.3f * u, u * 0.04f, 0xFFE0A02C.toInt())
            }
        }
        box(c, r.right - 13.2f * u, r.top + 1.15f * u, r.right - 6.7f * u, r.top + (if (new) 2.75f else 3.2f) * u, u * 0.1f, KeyArt.shade(m.case, -0.10f))
        badge(c, m.badge, r.left + 0.8f * u, r.top + (if (new) 4.4f else 2.4f) * u, 0.82f * u)
        lights(c, r.left + 0.85f * u, r.top + (if (new) 1.5f else 3.3f) * u, u)
        val k = RectF((w - (kw + 1.1f) * u) / 2, top + 6.0f * u, (w + (kw + 1.1f) * u) / 2, top + 13.1f * u)
        shadow(c, k, u); plastic(c, k, u * 0.4f)
        keyboard(c, k.left + 0.55f * u, k.top + 0.5f * u, u)
    }

    /** Black hi-fi box with a caddy slot, display and remote control. */
    private fun cdtv(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val u = min(w * 0.88f / 22f, h * 0.88f / 13f)
        val r = RectF((w - 21.5f * u) / 2, (h - 12f * u) / 2, (w + 21.5f * u) / 2, (h - 12f * u) / 2 + 5.6f * u)
        for (k in 0..1) box(c, r.left + (1.2f + k * 16f) * u, r.bottom - 0.1f * u, r.left + (4f + k * 16f) * u, r.bottom + 0.35f * u, u * 0.1f, 0xFF1C1D1F.toInt())
        shadow(c, r, u); plastic(c, r, u * 0.15f, 0.12f, -0.30f)
        box(c, r.left, r.top + 2.5f * u, r.right, r.top + 2.58f * u, 0f, 0xFF1A1B1D.toInt())
        box(c, r.left + 1f * u, r.top + 0.9f * u, r.left + 8.6f * u, r.top + 1.75f * u, u * 0.1f, 0xFF141517.toInt())
        badge(c, "CDTV", r.left + 1f * u, r.top + 4.6f * u, 1.25f * u, 0xFFECEAE4.toInt())
        box(c, r.left + 9.8f * u, r.top + 3.1f * u, r.left + 15.2f * u, r.top + 4.7f * u, u * 0.1f, 0xFF0E1A1C.toInt())
        badge(c, "01  00:00", r.left + 10.3f * u, r.top + 4.25f * u, 0.82f * u, 0xFF52E0D0.toInt())
        for (k in 0..4) box(c, r.left + (15.9f + k * 1.02f) * u, r.top + 3.5f * u, r.left + (16.7f + k * 1.02f) * u, r.top + 4.2f * u, u * 0.08f, 0xFF66686C.toInt())
        box(c, r.right - 1.3f * u, r.top + 1.1f * u, r.right - 0.7f * u, r.top + 1.35f * u, u * 0.06f, 0xFF46C65A.toInt())
        // remote control with the round pad
        val q = RectF(w / 2 - 6.6f * u, r.bottom + 1.7f * u, w / 2 + 6.6f * u, r.bottom + 6.2f * u)
        shadow(c, q, u); plastic(c, q, u * 0.4f, 0.10f, -0.20f)
        p.color = 0xFF1D1E20.toInt(); c.drawCircle(q.left + 2.4f * u, q.centerY(), 1.55f * u, p)
        p.color = 0xFF6A6C70.toInt(); c.drawCircle(q.left + 2.4f * u, q.centerY(), 0.8f * u, p)
        for (y in 0..2) for (x in 0..3) box(c, q.left + (5f + x * 1.2f) * u, q.top + (0.8f + y * 1.05f) * u, q.left + (5.95f + x * 1.2f) * u, q.top + (1.5f + y * 1.05f) * u, u * 0.1f, 0xFF6E7074.toInt())
        for (k in 0..1) { p.color = 0xFF8A8C90.toInt(); c.drawCircle(q.right - 1.3f * u, q.centerY() + (k * 2 - 1) * 0.85f * u, 0.6f * u, p) }
    }

    /** Dark grey console with the round CD lid, and its pad in front. */
    private fun cd32(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val u = min(w * 0.88f / 20f, h * 0.90f / 15f)
        val r = RectF((w - 17f * u) / 2, (h - 14f * u) / 2, (w + 17f * u) / 2, (h - 14f * u) / 2 + 9f * u)
        shadow(c, r, u); plastic(c, r, u * 1.1f, 0.12f, -0.14f)
        p.color = KeyArt.shade(m.case, -0.30f); p.strokeWidth = u * 0.12f
        for (k in 0..5) for (s in 0..1) { val x = if (s == 0) r.left + (0.9f + k * 0.4f) * u else r.right - (0.9f + k * 0.4f) * u; c.drawLine(x, r.top + 1.2f * u, x, r.top + 5.8f * u, p) }
        val cx = r.centerX(); val cy = r.top + 4.3f * u
        p.color = KeyArt.shade(m.case, -0.35f); c.drawCircle(cx, cy, 3.75f * u, p)
        p.color = 0xFF000000.toInt(); p.shader = LinearGradient(0f, cy - 3.5f * u, 0f, cy + 3.5f * u, KeyArt.shade(m.case, 0.16f), KeyArt.shade(m.case, -0.12f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, 3.55f * u, p); p.shader = null
        p.color = KeyArt.shade(m.case, -0.16f); c.drawCircle(cx, cy, 1.0f * u, p)
        badge(c, "AMIGA", r.left + 1.0f * u, r.bottom - 0.7f * u, 0.75f * u, 0xFFF2F0EA.toInt())
        badge(c, "CD32", r.right - 3.1f * u, r.bottom - 0.7f * u, 0.75f * u, 0xFFF08A24.toInt())
        lights(c, cx - 1.1f * u, r.bottom - 0.95f * u, u)
        // the pad
        val q = RectF(w / 2 - 5.2f * u, r.bottom + 1.0f * u, w / 2 + 5.2f * u, r.bottom + 4.7f * u)
        shadow(c, q, u); plastic(c, q, u * 1.6f, 0.05f, -0.20f)
        val y = q.centerY(); val a = q.left + 2.3f * u; val b = q.right - 2.3f * u
        box(c, a - 1.1f * u, y - 0.36f * u, a + 1.1f * u, y + 0.36f * u, u * 0.12f, 0xFF232427.toInt()); box(c, a - 0.36f * u, y - 1.1f * u, a + 0.36f * u, y + 1.1f * u, u * 0.12f, 0xFF232427.toInt())
        listOf(Triple(0f, 0.85f, 0xFFC2371F), Triple(0.85f, 0f, 0xFF2C5FA8), Triple(-0.85f, 0f, 0xFF3C8E48), Triple(0f, -0.85f, 0xFFC9A227)).forEach { (dx, dy, col) -> p.color = col.toInt(); c.drawCircle(b + dx * u, y + dy * u, 0.46f * u, p) }
        box(c, q.centerX() - 0.7f * u, y - 0.2f * u, q.centerX() + 0.7f * u, y + 0.2f * u, u * 0.18f, 0xFF232427.toInt())
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; return true }
            MotionEvent.ACTION_MOVE -> if (abs(e.x - x0) > dp()) parent.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_UP -> if (abs(e.x - x0) > 3 * dp()) swipe(if (e.x < x0) 1 else -1)
        }
        return true
    }
    private fun dp() = 16 * resources.displayMetrics.density
}
