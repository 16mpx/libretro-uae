package org.amigapocket

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Turns finger movement into Amiga mouse movement: drag moves, tap clicks, two-finger tap right-clicks, tap then drag holds the button. */
class TouchMouse(private val view: View) {
    private val ui = Handler(Looper.getMainLooper())
    private var x = 0f; private var y = 0f; private var fx = 0f; private var fy = 0f
    private var travel = 0f; private var downAt = 0L; private var lastTap = 0L
    private var fingers = 0; private var drag = false
    private var id = -1
    var buttons = 0; private set

    fun set(bit: Int, on: Boolean) { buttons = if (on) buttons or bit else buttons and bit.inv(); Native.mouseButtons(buttons) }

    private fun click(bit: Int) { set(bit, true); ui.postDelayed({ set(bit, false) }, 90) }

    fun begin(pid: Int, px: Float, py: Float, t: Long) {
        if (id >= 0) { fingers++; return }
        id = pid; x = px; y = py; fx = 0f; fy = 0f; travel = 0f; downAt = t; fingers = 1
        if (t - lastTap < 280) { drag = true; set(1, true) }
    }

    fun move(e: MotionEvent) {
        val i = e.findPointerIndex(id)
        if (i < 0) return
        val s = Native.frameSize().let { (it shr 16).coerceAtLeast(320) }.toFloat() / 1.6f / view.resources.displayMetrics.widthPixels.coerceAtMost(view.resources.displayMetrics.heightPixels) *
            Store.num("touchspeed", 100) / 100f
        val dx = e.getX(i) - x; val dy = e.getY(i) - y
        x = e.getX(i); y = e.getY(i)
        travel += abs(dx) + abs(dy)
        fx += dx * s; fy += dy * s
        val ix = fx.toInt(); val iy = fy.toInt()
        if (ix != 0 || iy != 0) { Native.mouseMove(ix, iy); fx -= ix; fy -= iy }
    }

    fun end(pid: Int, t: Long) {
        if (pid != id) return
        id = -1
        val slop = 10 * view.resources.displayMetrics.density
        if (drag) { drag = false; set(1, false) }
        else if (travel < slop && t - downAt < 260) { if (fingers >= 2) click(2) else { click(1); lastTap = t } }
    }

    fun cancel() { id = -1; drag = false; set(3, false) }

    fun handle(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> begin(e.getPointerId(i), e.getX(i), e.getY(i), e.eventTime)
            MotionEvent.ACTION_MOVE -> move(e)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> end(e.getPointerId(i), e.eventTime)
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }
}

/** A two-button digital stick, or the CD32 pad, plus automatic fire and the other pad buttons the core can map. */
@SuppressLint("ViewConstructor")
class JoystickView(ctx: Context) : View(ctx) {
    /** Drawn over the picture, see-through, with the base in the corners. */
    var overlay = false
        set(v) { field = v; layoutParts() }
    var mouse: TouchMouse? = null
    /** Takes a finger that is not on any control, for light guns. Returns false to use it as the mouse. */
    var picture: (MotionEvent) -> Boolean = { false }
    private var aiming = false

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD) }
    private class Btn(val bit: Int, val r: RectF, val label: String, val kind: Int) { val id get() = "b$bit" }

    // ---- moving the controls: every part has an id, and its own place and size once it has been moved ----

    /** While on, dragging moves the parts instead of playing. */
    var editing = false
        set(v) { field = v; chosen = null; layoutParts() }
    private var chosen: String? = null
    private var grabX = 0f; private var grabY = 0f
    /** Upright and overlay layouts, and the CD32 pad, are kept apart. */
    private fun placeKey() = "place." + (if (overlay) "wide" else "tall") + if (cd32()) ".cd32" else ""
    private fun places() = JSONObject(Store.str(placeKey()) ?: "{}")

    /** Puts a part where the player moved it: middle as a share of the view, and size. */
    private fun placed(id: String, r: RectF, o: JSONObject): RectF {
        val a = o.optJSONArray(id) ?: return r
        val hw = r.width() / 2 * a.getDouble(2).toFloat(); val hh = r.height() / 2 * a.getDouble(2).toFloat()
        // keeps parts on the screen when the view has another shape than when they were moved
        val x = if (width > 2 * hw) (a.getDouble(0).toFloat() * width).coerceIn(hw, width - hw) else width / 2f
        val y = if (height > 2 * hh) (a.getDouble(1).toFloat() * height).coerceIn(hh, height - hh) else height / 2f
        return RectF(x - hw, y - hh, x + hw, y + hh)
    }
    private fun rectOf(id: String) = if (id == "stick") base else btns.first { it.id == id }.r
    private fun place(id: String, x: Float, y: Float, scale: Double) {
        Store.put(placeKey(), places().put(id, JSONArray().put((x / width).toDouble()).put((y / height).toDouble()).put(scale)).toString())
        layoutParts()
    }
    /** Makes the chosen part, or all parts when none is chosen, larger or smaller. */
    fun resize(f: Double) {
        for (id in chosen?.let { listOf(it) } ?: (listOf("stick") + btns.map { it.id })) {
            val r = rectOf(id); val now = places().optJSONArray(id)?.getDouble(2) ?: 1.0
            place(id, r.centerX(), r.centerY(), (now * f).coerceIn(0.5, 2.0))
        }
    }
    fun resetPlaces() { Store.put(placeKey(), null); chosen = null; layoutParts() }

    private fun edit(e: MotionEvent) {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                chosen = btns.lastOrNull { it.r.contains(x, y) }?.id ?: if (base.contains(x, y)) "stick" else null
                chosen?.let { rectOf(it) }?.let { grabX = it.centerX() - x; grabY = it.centerY() - y }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> chosen?.let { place(it, x + grabX, y + grabY, places().optJSONArray(it)?.getDouble(2) ?: 1.0) }
        }
    }
    private fun drawEdit(c: Canvas) {
        p.style = Paint.Style.STROKE
        for (id in listOf("stick") + btns.map { it.id }) {
            val r = RectF(rectOf(id)).apply { inset(-3 * d, -3 * d) }
            p.color = if (id == chosen) 0xFFF08A24.toInt() else 0xFF3D8BDA.toInt(); p.strokeWidth = (if (id == chosen) 3f else 1.5f) * d
            c.drawRoundRect(r, 8 * d, 8 * d, p)
        }
        p.style = Paint.Style.FILL
    }

    private var btns: List<Btn> = emptyList()
    private var base = RectF()
    private var port = RectF()
    private var stickId = -1
    private var sx = 0f; private var sy = 0f
    private var dirs = 0
    private val held = HashMap<Int, Btn>()
    private var autoLock = false
    private var autoAt = 0L
    private val d = resources.displayMetrics.density

    init { contentDescription = "Joystick" }

    /** Which of the two the player chose: the round stick or the pad with four arrows. */
    private fun arrows() = Store.num("dpad", 0) == 1
    private var swap = RectF()

    private fun pad() = Store.num("touchpad", 0)
    private fun off() = Store.flag("lefty", false)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = layoutParts()

    fun refresh() = layoutParts()

    private fun actionName(btn: String): String {
        val key = "puae_mapper_$btn"
        return Store.opt(key).values.firstOrNull { it.first == Store.get(key) }?.second?.replace("Keyboard ", "") ?: ""
    }

    /** The CD32's own pad has seven buttons, which the core maps to these. */
    private fun cd32(): Boolean = when (Store.num("dev${pad()}", Dev.AUTO)) { Dev.CD32 -> true; Dev.AUTO -> Machine.live.shape == Shape.CD32; else -> false }

    private fun layoutParts() {
        release()
        val w = width.toFloat(); val h = height.toFloat()
        if (w < 10 || h < 10) return
        val size = Store.num("joysize", 100) / 100f
        val out = mutableListOf<Btn>()
        val extra = Store.flag("padbuttons", false)
        val rowH = 40 * d
        val extraH = if (!extra) 0f else if (overlay) rowH + 6 * d else 2 * rowH + 14 * d
        val stick: Float; val cy: Float; val fire: Float; var fx: Float
        if (overlay) {
            stick = min(min(w * 0.26f, h * 0.55f), 190 * d) * size
            cy = h - stick / 2 - 14 * d
            base = RectF(14 * d, cy - stick / 2, 14 * d + stick, cy + stick / 2)
            fire = stick * 0.27f
            fx = w - 20 * d - fire
        } else {
            stick = min(min(w * 0.56f, h - extraH - 88 * d), 300 * d) * min(size, 1.15f)
            cy = extraH + (h - extraH) / 2
            base = RectF(w * 0.31f - stick / 2, cy - stick / 2, w * 0.31f + stick / 2, cy + stick / 2)
            if (base.left < 10 * d) base.offset(10 * d - base.left, 0f)
            fire = min(stick * 0.25f, (w - base.right) * 0.36f)
            fx = base.right + (w - base.right) / 2
        }
        fun circle(bit: Int, x: Float, y: Float, r: Float, l: String, k: Int) { out += Btn(bit, RectF(x - r, y - r, x + r, y + r), l, k) }
        if (cd32()) {
            // red, blue, green and yellow around a middle, play above them and the shoulder buttons on top
            val r = fire * (if (overlay) 0.66f else 0.60f); val k = r * 1.25f
            if (overlay) fx -= k * 0.9f
            val my = cy + (if (overlay) stick / 2 - k - r else fire * 0.35f)
            circle(Pad.B, fx, my + k, r, "RED", 1); circle(Pad.A, fx + k, my, r, "BLUE", 4)
            circle(Pad.Y, fx - k, my, r, "GREEN", 5); circle(Pad.X, fx, my - k, r, "YEL", 6)
            val bw = r * 1.1f; val by = my - k - r - 44 * d
            fun flat(bit: Int, x: Float, l: String) { out += Btn(bit, RectF(x - bw / 2, by, x + bw / 2, by + 34 * d), l, 7) }
            flat(Pad.L1, fx - bw * 1.12f, "\u25C0\u25C0"); flat(Pad.START, fx, "PLAY"); flat(Pad.R1, fx + bw * 1.12f, "\u25B6\u25B6")
        } else {
            circle(Pad.B, fx, cy + (if (overlay) stick / 2 - fire else fire * 0.75f), fire, "FIRE", 1)
            val s2 = fire * 0.66f
            if (overlay) { circle(Pad.A, fx - fire * 1.95f, cy + stick / 2 - s2, s2, "2", 1); circle(-1, fx, cy + stick / 2 - fire * 2.95f, s2 * 0.9f, "AUTO", 2) }
            else { circle(Pad.A, fx - fire * 0.62f, cy - fire * 1.25f, s2 * 0.88f, "2", 1); circle(-1, fx + fire * 0.72f, cy - fire * 1.25f, s2 * 0.82f, "AUTO", 2) }
        }
        if (extra) {
            val list = listOf("y" to Pad.Y, "x" to Pad.X, "l" to Pad.L1, "r" to Pad.R1, "select" to Pad.SELECT, "start" to Pad.START,
                "l2" to Pad.L2, "r2" to Pad.R2, "l3" to Pad.L3, "r3" to Pad.R3)
            val per = if (overlay) 10 else 5
            val left = if (overlay) w * 0.14f else 8 * d
            val cw = (w - left - (if (overlay) w * 0.02f else 8 * d)) / per
            list.forEachIndexed { i, (n, b) ->
                val x = left + (i % per) * cw; val y = 8 * d + (i / per) * (rowH + 6 * d)
                out += Btn(b, RectF(x + 2 * d, y, x + cw - 2 * d, y + rowH), n.uppercase().replace("SELECT", "SEL") + "\n" + actionName(n), 3)
            }
        }
        if (off()) {
            fun flip(r: RectF) = RectF(w - r.right, r.top, w - r.left, r.bottom)
            base = flip(base)
            btns = out.map { if (it.kind == 3) it else Btn(it.bit, flip(it.r), it.label, it.kind) }
        } else btns = out
        val moved = places()
        base = placed("stick", base, moved)
        btns = btns.map { Btn(it.bit, placed(it.id, it.r, moved), it.label, it.kind) }
        port = if (overlay) RectF(0f, 0f, 0f, 0f) else base.width().let { RectF(base.left + it * 0.05f, base.bottom - it * 0.15f, base.left + it * 0.32f, base.bottom - it * 0.045f) }
        // the stick/arrows switch sits next to the base, so it is not hit while playing
        val sw = 128 * d; val sh = 30 * d
        val sl = (if (overlay && off()) base.right - sw else if (overlay) base.left else base.centerX() - sw / 2).coerceIn(4 * d, maxOf(4 * d, w - sw - 4 * d))
        val st = if (overlay) maxOf(base.top - sh - 10 * d, extraH + 4 * d) else min(base.bottom + 12 * d, h - sh - 4 * d)
        swap = RectF(sl, st, sl + sw, st + sh)
        contentDescription = if (arrows()) "Direction pad" else "Joystick"
        sx = 0f; sy = 0f
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val m = Machine.live
        if (!overlay) c.drawColor(m.case)
        alphaLayer(c) {
            drawBase(c)
            drawSwap(c)
            btns.forEach { drawBtn(c, it, m) }
        }
        if (editing) drawEdit(c)
    }

    private inline fun alphaLayer(c: Canvas, draw: () -> Unit) {
        if (!overlay) return draw()
        val n = c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), Store.num("overlay", 55) * 255 / 100)
        draw()
        c.restoreToCount(n)
    }

    private fun drawBase(c: Canvas) {
        val s = base.width(); val r = s * 0.09f
        p.shader = null
        p.color = 0x55000000; c.drawRoundRect(base.left, base.top + s * 0.025f, base.right, base.bottom + s * 0.025f, r, r, p)
        p.color = 0xFF000000.toInt()
        p.shader = LinearGradient(0f, base.top, 0f, base.bottom, 0xFF3A3937.toInt(), 0xFF1D1C1B.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(base, r, r, p)
        p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.008f; p.color = 0xFF55534F.toInt()
        val i = s * 0.025f
        c.drawRoundRect(base.left + i, base.top + i, base.right - i, base.bottom - i, r * 0.8f, r * 0.8f, p)
        p.style = Paint.Style.FILL
        val cx = base.centerX(); val cy = base.centerY()
        if (arrows()) drawArrows(c, cx, cy, s) else drawStick(c, cx, cy, s)
        if (!port.isEmpty) {
            p.color = 0xFF111010.toInt(); c.drawRoundRect(port, 4 * d, 4 * d, p)
            t.color = 0xFFD9D4C8.toInt(); t.textSize = port.height() * 0.62f
            c.drawText(if (pad() == 0) "PORT 2" else "PORT 1", port.centerX(), port.centerY() - (t.ascent() + t.descent()) / 2, t)
        }
    }

    private fun drawSwap(c: Canvas) {
        val r = 6 * d
        p.color = 0xFF1B1A19.toInt(); c.drawRoundRect(swap, r, r, p)
        val mid = swap.centerX(); val g = 3 * d
        val on = if (arrows()) RectF(mid, swap.top + g, swap.right - g, swap.bottom - g) else RectF(swap.left + g, swap.top + g, mid, swap.bottom - g)
        p.color = 0xFF5A5751.toInt(); c.drawRoundRect(on, r * 0.7f, r * 0.7f, p)
        t.textSize = 12.5f * d
        val y = swap.centerY() - (t.ascent() + t.descent()) / 2
        t.color = if (arrows()) 0xFFB5B0A5.toInt() else 0xFFF6EFE4.toInt(); c.drawText("STICK", (swap.left + g + mid) / 2, y, t)
        t.color = if (arrows()) 0xFFF6EFE4.toInt() else 0xFFB5B0A5.toInt(); c.drawText("ARROWS", (swap.right - g + mid) / 2, y, t)
    }

    /** Four separate keys around the middle; the ones being pressed sink and light up. */
    private fun drawArrows(c: Canvas, cx: Float, cy: Float, s: Float) {
        val far = s * 0.285f; val half = s * 0.135f; val rr = s * 0.035f
        for (k in 0 until 4) {
            val on = dirs and (1 shl intArrayOf(Pad.UP, Pad.RIGHT, Pad.DOWN, Pad.LEFT)[k]) != 0
            val x = cx + intArrayOf(0, 1, 0, -1)[k] * far; val y = cy + intArrayOf(-1, 0, 1, 0)[k] * far
            p.color = 0xFF0C0B0B.toInt()
            c.drawRoundRect(x - half - s * 0.012f, y - half - s * 0.012f, x + half + s * 0.012f, y + half + s * 0.03f, rr, rr, p)
            val o = if (on) s * 0.014f else 0f
            p.color = 0xFFFFFFFF.toInt()
            p.shader = LinearGradient(0f, y - half, 0f, y + half, if (on) 0xFF45423E.toInt() else 0xFF6B6863.toInt(), if (on) 0xFF34322F.toInt() else 0xFF45423E.toInt(), Shader.TileMode.CLAMP)
            c.drawRoundRect(x - half, y - half + o, x + half, y + half + o, rr, rr, p)
            p.shader = null
            p.color = if (on) 0xFFF08A24.toInt() else 0xFFE9E4D8.toInt()
            c.save(); c.translate(x, y + o); c.rotate(90f * k)
            val a = half * 0.5f
            c.drawPath(Path().apply { moveTo(0f, -a); lineTo(a, a * 0.7f); lineTo(-a, a * 0.7f); close() }, p)
            c.restore()
        }
    }

    private fun drawStick(c: Canvas, cx: Float, cy: Float, s: Float) {
        // direction marks light up with the switch they close
        for (k in 0 until 4) {
            val a = k * PI / 2 - PI / 2
            val bit = 1 shl intArrayOf(Pad.UP, Pad.RIGHT, Pad.DOWN, Pad.LEFT)[k]
            p.color = if (dirs and bit != 0) 0xFFF08A24.toInt() else 0xFF6A6761.toInt()
            c.drawCircle(cx + cos(a).toFloat() * s * 0.41f, cy + sin(a).toFloat() * s * 0.41f, s * 0.016f, p)
        }
        // rubber boot
        val steps = 5
        for (k in 0 until steps) {
            val f = 1f - k / steps.toFloat()
            val rr = s * (0.17f + 0.15f * f)
            val ox = sx * s * 0.10f * (1 - f); val oy = sy * s * 0.10f * (1 - f)
            p.color = KeyArt.mix(0xFF111010.toInt(), 0xFF44423F.toInt(), if (k % 2 == 0) 0.25f else 0.75f)
            c.drawCircle(cx + ox, cy + oy, rr, p)
        }
        // stick, seen from above
        val kx = cx + sx * s * 0.17f; val ky = cy + sy * s * 0.17f; val kr = s * 0.125f
        p.color = 0xFF0C0B0B.toInt(); p.strokeWidth = kr * 1.5f; p.strokeCap = Paint.Cap.ROUND
        c.drawLine(cx + sx * s * 0.08f, cy + sy * s * 0.08f, kx, ky, p)
        p.shader = RadialGradient(kx - kr * 0.35f, ky - kr * 0.4f, kr * 1.5f, 0xFF6B6863.toInt(), 0xFF161514.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(kx, ky, kr, p)
        p.shader = null
    }

    private fun drawBtn(c: Canvas, b: Btn, m: Machine) {
        val down = held.values.any { it === b } || (b.kind == 2 && autoLock)
        val r = b.r
        if (b.kind == 3) {
            p.color = KeyArt.shade(m.mod, if (down) -0.5f else -0.3f); c.drawRoundRect(r, 5 * d, 5 * d, p)
            p.color = if (down) KeyArt.shade(m.mod, -0.1f) else m.mod
            c.drawRoundRect(r.left + 1.5f * d, r.top + 1 * d, r.right - 1.5f * d, r.bottom - 4 * d, 4 * d, 4 * d, p)
            t.color = m.ink
            val (a, act) = b.label.split('\n')
            t.textSize = 13 * d; c.drawText(a, r.centerX(), r.top + 15 * d, t)
            t.textSize = 9.5f * d
            val w = t.measureText(act); if (w > r.width() - 6 * d) t.textSize = maxOf(6.5f * d, t.textSize * (r.width() - 6 * d) / w)
            c.save(); c.clipRect(r); c.drawText(act, r.centerX(), r.top + 28 * d, t); c.restore()
            return
        }
        if (b.kind == 7) {
            p.color = 0xFF1B1A19.toInt(); c.drawRoundRect(r, 8 * d, 8 * d, p)
            p.color = if (down) 0xFF45423E.toInt() else 0xFF66635E.toInt(); c.drawRoundRect(r.left + 2 * d, r.top + 2 * d, r.right - 2 * d, r.bottom - (if (down) 2 else 4) * d, 7 * d, 7 * d, p)
            t.color = 0xFFF6EFE4.toInt(); t.textSize = 12 * d
            c.drawText(b.label, r.centerX(), r.centerY() - (t.ascent() + t.descent()) / 2 - d, t)
            return
        }
        val rad = r.width() / 2
        val col = when (b.kind) { 1 -> 0xFFC2371F; 4 -> 0xFF2C5FA8; 5 -> 0xFF3C8E48; 6 -> 0xFFC9A227; else -> 0xFFE07B1A }.toInt()
        p.color = 0xFF1B1A19.toInt(); c.drawCircle(r.centerX(), r.centerY() + rad * 0.05f, rad * 1.08f, p)
        val o = if (down) rad * 0.04f else -rad * 0.05f
        p.color = KeyArt.shade(col, -0.45f); c.drawCircle(r.centerX(), r.centerY() + rad * 0.05f, rad * 0.92f, p)
        p.shader = RadialGradient(r.centerX() - rad * 0.2f, r.centerY() - rad * 0.3f, rad * 1.3f, KeyArt.shade(col, if (down) 0f else 0.22f), KeyArt.shade(col, -0.18f), Shader.TileMode.CLAMP)
        c.drawCircle(r.centerX(), r.centerY() + o, rad * 0.86f, p)
        p.shader = null
        t.color = 0xFFF6EFE4.toInt(); t.textSize = rad * (if (b.label.length == 1) 0.8f else if (b.kind == 1 && b.label.length == 4) 0.44f else 0.38f)
        c.drawText(b.label, r.centerX(), r.centerY() + o - (t.ascent() + t.descent()) / 2, t)
    }

    private fun send() {
        var bits = dirs
        held.values.forEach { if (it.bit >= 0) bits = bits or (1 shl it.bit) }
        Emu.auto(pad(), autoLock || held.values.any { it.bit < 0 })
        Emu.touchPad(pad(), bits)
        invalidate()
    }

    private fun aim(x: Float, y: Float) {
        val s = base.width()
        var dx = (x - base.centerX()) / (s * 0.36f); var dy = (y - base.centerY()) / (s * 0.36f)
        val n = hypot(dx, dy)
        if (n > 1) { dx /= n; dy /= n }
        var now = 0
        if (n > 0.30f) {
            val four = arrows() && Store.flag("fourway", false)
            val sector = if (four) ((atan2(dy, dx) * 4 / (2 * PI)).roundToInt() + 4) % 4 * 2 else ((atan2(dy, dx) * 8 / (2 * PI)).roundToInt() + 8) % 8
            now = when (sector) {
                0 -> 1 shl Pad.RIGHT; 1 -> (1 shl Pad.RIGHT) or (1 shl Pad.DOWN); 2 -> 1 shl Pad.DOWN; 3 -> (1 shl Pad.DOWN) or (1 shl Pad.LEFT)
                4 -> 1 shl Pad.LEFT; 5 -> (1 shl Pad.LEFT) or (1 shl Pad.UP); 6 -> 1 shl Pad.UP; else -> (1 shl Pad.UP) or (1 shl Pad.RIGHT)
            }
        }
        sx = dx; sy = dy
        if (now != dirs) { dirs = now; buzz() }
        send()
    }

    private fun buzz() { if (Store.flag("haptic", true)) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }

    fun release() {
        stickId = -1; dirs = 0; sx = 0f; sy = 0f; held.clear(); autoLock = false
        for (i in 0..1) { Emu.touchPad(i, 0); Emu.auto(i, false) }
        invalidate()
    }

    private fun button(x: Float, y: Float): Btn? {
        btns.firstOrNull { (it.kind == 3 || it.kind == 7) && it.r.contains(x, y) }?.let { return it }
        return btns.filter { it.kind != 3 && it.kind != 7 }.minByOrNull { hypot(x - it.r.centerX(), y - it.r.centerY()) / it.r.width() }
            ?.takeIf { hypot(x - it.r.centerX(), y - it.r.centerY()) < it.r.width() * 0.78f }
    }

    private var mouseId = -1
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (editing) { edit(e); return true }
        val i = e.actionIndex; val id = e.getPointerId(i); val x = e.getX(i); val y = e.getY(i)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val b = button(x, y)
                val m = 0.2f * base.width()
                when {
                    b != null -> { held[id] = b; autoAt = e.eventTime; buzz(); send() }
                    swap.contains(x, y) -> { release(); Store.put("dpad", if (arrows()) 0 else 1); buzz(); layoutParts() }
                    port.contains(x, y) -> { release(); Store.put("touchpad", 1 - pad()); buzz(); layoutParts() }
                    stickId < 0 && RectF(base.left - m, base.top - m, base.right + m, base.bottom + m).contains(x, y) -> { stickId = id; aim(x, y) }
                    e.pointerCount == 1 && picture(e) -> aiming = true
                    mouse != null -> { mouseId = id; mouse?.begin(id, x, y, e.eventTime) }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (aiming) picture(e)
                val k = if (stickId >= 0) e.findPointerIndex(stickId) else -1
                if (k >= 0) aim(e.getX(k), e.getY(k))
                if (mouseId >= 0) mouse?.move(e)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (aiming && e.actionMasked == MotionEvent.ACTION_UP) { aiming = false; picture(e) }
                if (id == stickId) { stickId = -1; dirs = 0; sx = 0f; sy = 0f; send() }
                else if (id == mouseId) { mouseId = -1; mouse?.end(id, e.eventTime) }
                else held.remove(id)?.let { b ->
                    // a quick tap on AUTO switches auto-fire on or off, holding it fires while held
                    if (b.kind == 2) autoLock = !autoLock && e.eventTime - autoAt < 300
                    send()
                }
            }
            MotionEvent.ACTION_CANCEL -> { if (aiming) { aiming = false; picture(e) }; release(); mouse?.cancel(); mouseId = -1 }
        }
        return true
    }
}

/** The two-button Amiga mouse. Its body is a trackpad; the buttons can be held with another finger. */
@SuppressLint("ViewConstructor")
class MouseView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL) }
    private val mouse = TouchMouse(this)
    private val btn = HashMap<Int, Int>()
    private val d = resources.displayMetrics.density
    init { contentDescription = "Mouse" }

    private fun body(): RectF { val w = min(width - 28 * d, 420 * d); return RectF((width - w) / 2, 14 * d, (width + w) / 2, height - 14 * d) }
    private fun split() = body().let { it.top + min(it.height() * 0.40f, 130 * d) }

    override fun onDraw(c: Canvas) {
        val m = Machine.live
        c.drawColor(m.case)
        val b = body(); val y = split(); val r = 26 * d
        val shell = KeyArt.shade(m.key, if (m.key and 255 < 160) 0.55f else -0.04f)
        p.color = 0x40000000; c.drawRoundRect(b.left, b.top + 5 * d, b.right, b.bottom + 5 * d, r, r, p)
        p.color = 0xFF000000.toInt()
        p.shader = LinearGradient(b.left, 0f, b.right, 0f, intArrayOf(KeyArt.shade(shell, -0.14f), shell, KeyArt.shade(shell, -0.14f)), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(b, r, r, p); p.shader = null
        val g = 2.5f * d
        for (k in 0..1) {
            val on = mouse.buttons and (k + 1) != 0
            val q = if (k == 0) RectF(b.left + 9 * d, b.top + 9 * d, b.centerX() - g, y - g) else RectF(b.centerX() + g, b.top + 9 * d, b.right - 9 * d, y - g)
            p.color = KeyArt.shade(shell, -0.45f); c.drawRoundRect(q, 13 * d, 13 * d, p)
            q.inset(1.5f * d, 1.5f * d); if (!on) q.bottom -= 4 * d else q.top += 2 * d
            p.color = KeyArt.shade(shell, if (on) -0.16f else -0.03f); c.drawRoundRect(q, 12 * d, 12 * d, p)
            t.color = 0xFF4A3B30.toInt(); t.textSize = 14 * d
            c.drawText(if (k == 0) "Left" else "Right", q.centerX(), q.centerY() + 5 * d, t)
        }
        p.color = KeyArt.shade(shell, -0.3f); p.strokeWidth = 2 * d
        for (k in 0 until 5) { val yy = b.bottom - 20 * d - k * 7 * d; c.drawLine(b.centerX() - 34 * d, yy, b.centerX() + 34 * d, yy, p) }
        t.color = 0xAA4A3B30.toInt(); t.textSize = 13 * d
        if (b.bottom - y > 110 * d) {
            val cy = (y + b.bottom - 50 * d) / 2
            c.drawText("Drag here to move, tap to click", b.centerX(), cy, t)
            c.drawText("Two-finger tap for the right button", b.centerX(), cy + 18 * d, t)
        }
    }

    fun release() { btn.clear(); mouse.cancel(); invalidate() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex; val id = e.getPointerId(i)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                if (e.getY(i) < split()) { val bit = if (e.getX(i) < width / 2) 1 else 2; btn[id] = bit; mouse.set(bit, true) }
                else mouse.begin(id, e.getX(i), e.getY(i), e.eventTime)
            MotionEvent.ACTION_MOVE -> mouse.move(e)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> btn.remove(id)?.let { mouse.set(it, false) } ?: mouse.end(id, e.eventTime)
            MotionEvent.ACTION_CANCEL -> release()
        }
        invalidate()
        return true
    }
}
