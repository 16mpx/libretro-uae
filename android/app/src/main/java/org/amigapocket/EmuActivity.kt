package org.amigapocket

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.amigapocket.Ui.add
import org.amigapocket.Ui.dp
import org.amigapocket.Ui.toast
import java.io.File
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.min

/** The running machine: monitor, drive lights and the four control panels, in either orientation. */
class EmuActivity : BaseActivity(), Emu.Listener {
    private enum class Panel { KEYS, JOY, NUM, MOUSE, NONE }

    private lateinit var stage: Stage
    private var dialog: Dialog? = null
    private var inside = false // opening one of our own screens

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        stage = Stage(this)
        setContentView(stage)
        Emu.listener = this
        if (!Emu.running) {
            if ((s != null || intent.getBooleanExtra("resume", false)) && Emu.hasState(0)) Emu.load(0) { ok -> if (!ok) toast("The last session could not be restored") }
            else Emu.powerOn()
        }
    }

    override fun onResume() {
        super.onResume()
        inside = false
        Emu.listener = this
        stage.refresh()
        stage.gl.onResume()
        rate = 0.0
        if (dialog == null) Emu.pause(false)
        askPending()
    }

    /** Options that the core only reads at a reset or a fresh start do nothing until then, so offer it. */
    private fun askPending() {
        val n = Emu.pending
        if (n == 0 || !Emu.running || dialog != null) return
        Emu.pending = 0
        show(AlertDialog.Builder(this, R.style.Dialog).setTitle(if (n == 1) "Reset the Amiga now?" else "Switch the Amiga off and on now?")
            .setMessage("Something you changed only works after that. What is running in the Amiga now is lost, unless you save it first.")
            .setPositiveButton(if (n == 1) "Reset" else "Off and on") { _, _ -> if (n == 1) Emu.post { Native.reset(true) } else restart() }
            .setNegativeButton("Later", null).create())
    }
    private fun restart() { Emu.powerOff(); Emu.powerOn(); stage.refresh() }
    override fun onPause() { super.onPause(); Emu.pause(true); stage.release(); stage.gl.onPause() }
    override fun onStop() { super.onStop(); if (!inside && !isFinishing && Store.flag("autosave", true)) Emu.autoSave() }
    override fun onDestroy() {
        if (Emu.listener === this) Emu.listener = null
        dialog?.dismiss()
        if (isFinishing) Emu.powerOff()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    // ---- emulator events ----
    private var aspect = 0f
    private var rate = 0.0

    /** Tells the display what the Amiga runs at, so a 50 Hz picture gets an even beat where the device can do that. */
    private fun match(f: Float) {
        if (Build.VERSION.SDK_INT >= 30) runCatching { stage.gl.holder.surface.setFrameRate(if (Store.flag("rate", true)) f else 0f, android.view.Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE) }
    }
    override fun onFrame() {
        stage.gl.requestRender()
        val a = Native.aspect()
        if (a != aspect) { aspect = a; stage.post { stage.requestLayout() } }
        val f = Native.fps()
        if (f != rate) { rate = f; stage.post { match(f.toFloat()) } }
    }
    override fun onModel() = stage.refresh()
    override fun onLeds(bits: Int) { stage.leds.bits = bits; stage.leds.invalidate() }
    override fun onMessage(text: String, error: Boolean) = stage.say(text, error)
    override fun onStopped() { if (!Emu.running && !isFinishing) finish() }

    // ---- physical input ----
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP && !e.isCanceled) menu(); return true }
        if (e.keyCode == KeyEvent.KEYCODE_MENU) { if (e.action == KeyEvent.ACTION_UP) menu(); return true }
        return HardInput.key(e) || super.dispatchKeyEvent(e)
    }
    override fun dispatchGenericMotionEvent(e: MotionEvent) = HardInput.motion(e) || super.dispatchGenericMotionEvent(e)

    // ---- menus ----
    private fun show(d: Dialog) {
        dialog = d
        Emu.pause(true)
        stage.release()
        d.setOnDismissListener { if (dialog === d) { dialog = null; if (!isFinishing && !inside) Emu.pause(false) } }
        d.show()
    }

    private fun menu() {
        if (dialog != null) return
        val d = Dialog(this, R.style.Sheet)
        val grid = GridLayout(this)
        val land = resources.displayMetrics.run { widthPixels > heightPixels }
        val cols = if (land) 6 else 3
        grid.columnCount = cols
        val width = min(resources.displayMetrics.widthPixels - dp(24), dp(if (land) 700 else 420))
        fun tile(icon: Int, name: String, stay: Boolean = false, act: () -> Unit) {
            val t = TextView(this).apply {
                text = name; textSize = 13.5f; maxLines = 2; gravity = Gravity.CENTER_HORIZONTAL; setTextColor(Ui.INK)
                val dr = getDrawable(icon)!!.mutate().apply { setTint(if (name == "Power off") Ui.RED else Ui.INK); setBounds(0, 0, dp(26), dp(26)) }
                setCompoundDrawables(null, dr, null, null); compoundDrawablePadding = dp(6)
                background = Ui.plate(this@EmuActivity); setPadding(dp(4), dp(12), dp(4), dp(4))
                setOnClickListener { if (!stay) d.dismiss(); act() }
            }
            grid.addView(t, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, GridLayout.TOP), GridLayout.spec(GridLayout.UNDEFINED)).apply { this.width = (width - dp(24)) / cols - dp(8); height = dp(86); setMargins(dp(4), dp(4), dp(4), dp(4)) })
        }
        fun fn(f: Int) { Emu.post { Native.function(f) } }
        tile(R.drawable.ic_play, "Resume") {}
        tile(R.drawable.ic_disk, "Disks") { disks() }
        tile(R.drawable.ic_save, "Save state") { slots(true) }
        tile(R.drawable.ic_load, "Load state") { slots(false) }
        tile(R.drawable.ic_reset, "Ctrl-Amiga-\nAmiga") { Emu.post { Native.reset(false) } }
        tile(R.drawable.ic_cold, "Hard reset") { Emu.post { Native.reset(true) } }
        tile(R.drawable.ic_fast, if (Emu.fast) "Normal speed" else "Fast forward") { fast() }
        tile(R.drawable.ic_chip, "Kickstart") { open(Intent(this, KickActivity::class.java)) }
        tile(R.drawable.ic_move, "Move buttons") { stage.arrange() }
        tile(R.drawable.ic_fire, "Turbo fire") { fn(Fn.TURBO) }
        tile(R.drawable.ic_mouse, "Pad: stick\nor mouse") { fn(Fn.JOYMOUSE) }
        tile(R.drawable.ic_disk, "Save disk") { fn(Fn.SAVE_DISK); stage.say("A blank save disk goes in, or comes out again", false) }
        tile(R.drawable.ic_crop, "Crop borders") { fn(Fn.CROP) }
        tile(R.drawable.ic_shape, "PAL or NTSC\nshape") { fn(Fn.ASPECT) }
        tile(R.drawable.ic_keyboard, "Core keyboard") { fn(Fn.VKBD) }
        tile(R.drawable.ic_status, "Status bar") { fn(Fn.STATUSBAR) }
        if (Store.get("puae_cart_file") != "none") tile(R.drawable.ic_freeze, "Freeze") { fn(Fn.FREEZE) }
        tile(R.drawable.ic_sound, if (Store.flag("mute", false)) "Sound on" else "Mute") { Store.put("mute", !Store.flag("mute", false)) }
        tile(R.drawable.ic_camera, "Screenshot") { screenshot() }
        tile(R.drawable.ic_settings, "Settings") { open(Intent(this, OptionsActivity::class.java)) }
        tile(R.drawable.ic_power, "Power off") { powerOff() }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(14), dp(12), dp(14)); background = Ui.plate(this@EmuActivity, Ui.CASE, 14, 0)
            add(Ui.text(this@EmuActivity, "${Store.opt("puae_model").values.firstOrNull { it.first == Store.realModel() }?.second ?: Machine.live.name}. ${Store.kickLine()}", 14f, Ui.SOFT).apply { setPadding(dp(6), 0, 0, dp(6)); maxLines = 2 })
            add(grid)
        }
        d.setContentView(ScrollView(this).apply { addView(col) })
        d.window?.setLayout(width, -2)
        show(d)
    }

    private fun powerOff() {
        Emu.powerOff()
        Emu.deleteState(0)
        finish()
    }

    private fun open(i: Intent) { inside = true; startActivity(i) }

    fun fast() { Emu.setFast(!Emu.fast); stage.sync() }

    fun disks() = Emu.disks { box -> if (!isFinishing) diskDialog(box) }

    private fun diskDialog(box: Emu.DiskBox) {
        val cdOnly = Machine.live.shape.let { it == Shape.CDTV || it == Shape.CD32 }
        val items = mutableListOf<Pair<String, () -> Unit>>()
        for (i in 0..3) {
            val r = box.drives[i]
            if (r != null) items += "DF$i:  ${if (r.isEmpty()) "Empty" else Store.title(r)}" to { driveDialog(i, box) }
        }
        items += "CD:  ${if (box.cd.isEmpty()) "Empty" else Store.title(box.cd)}" to { driveDialog(4, box) }
        if (cdOnly) items.add(0, items.removeAt(items.size - 1))
        box.drives.indexOfFirst { it == null }.takeIf { it > 0 }?.let { i ->
            items += "Plug in drive DF$i" to { Store.put("con$i", true); Emu.post { Native.connect(i, true) }; stage.say("DF$i is plugged in. The Amiga finds it after a reset", false) }
        }
        if (!box.drives[1].isNullOrEmpty()) items += "Swap DF0 and DF1" to { Emu.swap { stage.say("Disks swapped", false) } }
        show(AlertDialog.Builder(this, R.style.Dialog).setTitle("Drives").setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.setNegativeButton("Close", null).create())
    }

    private fun driveDialog(drive: Int, box: Emu.DiskBox) {
        val cd = drive == 4; val name = if (cd) "CD" else "DF$drive"; val slot = if (cd) "cd" else "df$drive"
        val inBox = box.refs.filter { r -> (Store.item(r)?.kind == Kind.CD) == cd }
        fun put(ref: String?) = Emu.insert(drive, ref) { ok -> stage.refresh(); stage.say(if (!ok) "That could not be put in $name" else if (ref == null) "$name is empty" else "$name: ${Store.title(ref)}", !ok) }
        fun where(r: String) = box.drives.indexOf(r).let { if (it >= 0) "  (in DF$it)" else if (r == box.cd) "  (in the drive)" else "" }
        val items = listOf("Add from the library") + inBox.map { Store.title(it) + where(it) } + "Eject"
        show(AlertDialog.Builder(this, R.style.Dialog).setTitle(name).setItems(items.toTypedArray()) { _, i ->
            when {
                i == 0 -> { inside = true; launch(Intent(this, LibraryActivity::class.java).putExtra("pick", slot)) { r -> put(r.getStringExtra("ref")) } }
                i == items.size - 1 -> put(null)
                else -> put(inBox[i - 1])
            }
        }.setNegativeButton("Cancel", null).create())
    }

    private fun slots(save: Boolean) {
        val d = Dialog(this, R.style.Sheet)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(14), dp(12), dp(14)); background = Ui.plate(this@EmuActivity, Ui.CASE, 14, 0)
            add(Ui.text(this@EmuActivity, if (save) "Save state" else "Load state", 19f, bold = true))
        }
        for (i in 1..10) {
            val has = Emu.hasState(i)
            if (!save && !has) continue
            val f = Emu.stateFile(i)
            val row = Ui.row(this, "Slot $i", if (has) (Emu.stateTitle(i) ?: "") + "\n" + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(f.lastModified()) else "Empty") {
                fun go() {
                    d.dismiss()
                    if (save) Emu.save(i) { stage.say(if (it) "Saved in slot $i" else "The state could not be saved", !it) }
                    else Emu.load(i) { stage.refresh(); stage.say(if (it) "Slot $i loaded" else "Slot $i could not be loaded", !it) }
                }
                if (save && has) Ui.confirm(this, "Replace slot $i?", "The state saved there now will be lost.", "Replace") { go() } else go()
            }
            if (has) BitmapFactory.decodeFile(Emu.thumb(i).path)?.let { b -> row.addView(ImageView(this).apply { setImageBitmap(b) }, 0, LinearLayout.LayoutParams(dp(80), dp(60)).apply { marginEnd = dp(12) }) }
            col.add(row, 8)
        }
        if (col.childCount == 1) col.add(Ui.text(this, "Nothing saved yet. Use Save state first.", 15f, Ui.SOFT), 10)
        d.setContentView(ScrollView(this).apply { addView(col) })
        d.window?.setLayout(min(resources.displayMetrics.widthPixels - dp(24), dp(460)), -2)
        show(d)
    }

    private fun screenshot() {
        val b = Emu.screenshot() ?: return
        val name = "amiga-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + ".png"
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/png").putExtra(Intent.EXTRA_TITLE, name)
        inside = true
        launch(i) { r -> runCatching { contentResolver.openOutputStream(r.data!!)!!.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.onSuccess { stage.say("Screenshot saved", false) }.onFailure { stage.say("The screenshot could not be saved", true) } }
    }

    // ---- layout ----

    /** Power, the floppy drives that are plugged in, hard drive and CD. Red power and green, orange and blue drives, as on the machines. */
    private class Leds(ctx: Context) : View(ctx) {
        var bits = 0
        /** Name, bit in the core's LED numbering, colour. */
        var list: List<Triple<String, Int, Int>> = emptyList()
        var stacked = false
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { p.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); p.textAlign = Paint.Align.CENTER; contentDescription = "Power and drive lights" }
        fun setUp() {
            list = listOf(Triple("PWR", 0, 0xFFE8442C.toInt())) + (0..3).filter { Store.connected(it) }.map { Triple("DF$it", 3 + it, 0xFF46D65C.toInt()) } +
                listOfNotNull(if (Store.slot("hd") != null || Store.get("puae_use_boot_hd") != "disabled") Triple("HD", 7, 0xFFF0A02C.toInt()) else null,
                    if (Store.slot("cd") != null || Machine.live.shape.let { it == Shape.CDTV || it == Shape.CD32 }) Triple("CD", 8, 0xFF4AA3F0.toInt()) else null)
            invalidate()
        }
        val rows get() = if (stacked) (list.size + 1) / 2 else 1
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val per = if (stacked) 2 else maxOf(1, list.size)
            val cw = min(width / per.toFloat(), 40 * d); val ch = height / rows.toFloat(); val x0 = width - cw * per
            list.forEachIndexed { i, (n, bit, col) ->
                val on = bits and (1 shl bit) != 0
                val x = x0 + cw * (i % per) + cw / 2; val y = ch * (i / per) + ch / 2
                p.color = if (on) col else KeyArt.mix(col, 0xFF26272A.toInt(), 0.78f)
                c.drawRoundRect(x - 7 * d, y - 8 * d, x + 7 * d, y - 3 * d, d, d, p)
                p.color = if (Machine.live.case and 255 > 128) 0xFF4A4B4F.toInt() else 0xFFD8D4C8.toInt()
                p.textSize = 9.5f * d
                c.drawText(n, x, y + 8.5f * d, p)
            }
        }
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class Stage(ctx: Context) : ViewGroup(ctx) {
        val gl = GLSurfaceView(ctx)
        val leds = Leds(ctx)
        private val badge = TextView(ctx).apply { textSize = 15f; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC); gravity = Gravity.CENTER_VERTICAL; maxLines = 1; letterSpacing = 0.06f }
        private val note = TextView(ctx).apply { textSize = 14f; setTextColor(0xFFF5F0E6.toInt()); background = Ui.plate(ctx, 0xE6211E1B.toInt(), 8, 0); setPadding(dp(12), dp(8), dp(12), dp(8)); visibility = GONE; maxLines = 3 }
        private val keys = KeyboardView(ctx)
        private val num = KeyboardView(ctx).apply { mode = KeyboardView.Mode.SIDE; contentDescription = "Numeric keypad and cursor keys" }
        private val joy = JoystickView(ctx)
        private val mouse = MouseView(ctx)
        private val screenMouse = TouchMouse(gl)
        private val ink get() = if (Machine.live.case and 255 > 128) Ui.INK else 0xFFECEAE4.toInt()
        private val bMenu = Ui.icon(ctx, R.drawable.ic_menu, "Menu", ink) { menu() }
        private val bDisk = Ui.icon(ctx, R.drawable.ic_disk, "Disks", ink) { disks() }
        private val bFast = Ui.icon(ctx, R.drawable.ic_fast, "Fast forward", ink) { fast() }
        private val tabs = listOf(
            Triple(Panel.KEYS, R.drawable.ic_keyboard, "Keyboard"), Triple(Panel.JOY, R.drawable.ic_joystick, "Joystick"),
            Triple(Panel.NUM, R.drawable.ic_keypad, "Keypad"), Triple(Panel.MOUSE, R.drawable.ic_mouse, "Mouse"),
        ).map { (p, i, n) -> p to Ui.icon(ctx, i, n, ink) { choose(p) } }
        private var panel = Panel.values().getOrElse(Store.num("panel", 1)) { Panel.JOY }
        /** Shown while the controls are being moved. */
        private val tools = LinearLayout(ctx).apply {
            background = Ui.plate(ctx, Ui.CASE, 10, Ui.LINE); setPadding(dp(6), dp(6), dp(6), dp(6)); visibility = GONE
            fun b(s: String, main: Boolean = false, f: () -> Unit) = addView(Ui.button(ctx, s, 0, main, f).apply { setPadding(dp(12), dp(10), dp(12), dp(10)) }, LinearLayout.LayoutParams(-2, dp(48)).apply { marginEnd = dp(4); marginStart = dp(4) })
            b("Smaller") { joy.resize(1 / 1.1) }; b("Larger") { joy.resize(1.1) }; b("Reset") { joy.resetPlaces() }; b("Done", true) { arrangeDone() }
        }
        private val bezel = RectF()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var inL = 0; private var inT = 0; private var inR = 0; private var inB = 0

        init {
            setWillNotDraw(false)
            gl.setEGLContextClientVersion(2)
            gl.preserveEGLContextOnPause = true
            gl.setRenderer(object : GLSurfaceView.Renderer {
                private var w = 0; private var h = 0
                override fun onSurfaceCreated(g: GL10?, c: EGLConfig?) = Native.glInit()
                override fun onSurfaceChanged(g: GL10?, nw: Int, nh: Int) { w = nw; h = nh }
                override fun onDrawFrame(g: GL10?) = Native.glDraw(w, h, Store.num("filter", 0), Store.num("scale", 0))
            })
            gl.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
            gl.contentDescription = "Amiga screen, works as a trackpad"
            gl.setOnTouchListener { v, e ->
                if (Build.VERSION.SDK_INT >= 26 && e.isFromSource(InputDevice.SOURCE_MOUSE) && Store.get("puae_physicalmouse") != "disabled") { if (e.action == MotionEvent.ACTION_DOWN) v.requestPointerCapture(); true }
                else if (aims()) aim(e, 0f, 0f) else screenMouse.handle(e)
            }
            if (Build.VERSION.SDK_INT >= 26) gl.setOnCapturedPointerListener { _, e ->
                Native.mouseMove(e.x.toInt(), e.y.toInt())
                val b = e.buttonState
                Native.mouseButtons((if (b and MotionEvent.BUTTON_PRIMARY != 0) 1 else 0) or (if (b and MotionEvent.BUTTON_SECONDARY != 0) 2 else 0) or (if (b and MotionEvent.BUTTON_TERTIARY != 0) 4 else 0))
                true
            }
            gl.isFocusable = true
            joy.mouse = TouchMouse(joy)
            joy.picture = { e -> if (aims()) aim(e, (joy.left - gl.left).toFloat(), (joy.top - gl.top).toFloat()) else false }
            addView(gl)
            listOf(badge, leds, bFast, bDisk, bMenu).forEach { addView(it) }
            tabs.forEach { addView(it.second) }
            listOf(keys, joy, num, mouse).forEach { addView(it) }
            addView(note); addView(tools)
            sync()
        }

        /** True when a finger on the picture is a light gun, a light pen or a tap on the core's keyboard. */
        private fun aims() = Native.vkbd() || (0..1).any { Store.num("dev$it", Dev.AUTO).let { t -> t == Dev.LIGHTGUN || t == Dev.LIGHTPEN } }
        private fun aim(e: MotionEvent, dx: Float, dy: Float): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> Native.touch(e.x + dx, e.y + dy, 0)
                MotionEvent.ACTION_MOVE -> Native.touch(e.x + dx, e.y + dy, 1)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> Native.touch(e.x + dx, e.y + dy, 2)
            }
            return true
        }

        fun arrange() {
            release(); panel = Panel.JOY; Store.put("panel", panel.ordinal)
            joy.editing = true; tools.visibility = VISIBLE
            sync(); requestLayout()
            say("Drag a control to move it. Tap one, then Smaller or Larger", false)
        }
        private fun arrangeDone() { joy.editing = false; tools.visibility = GONE; requestLayout() }

        fun refresh() {
            badge.text = Machine.live.badge
            badge.setTextColor(ink)
            leds.setUp()
            (listOf(bMenu, bDisk, bFast) + tabs.map { it.second }).forEach { it.imageTintList = android.content.res.ColorStateList.valueOf(ink) }
            keys.refresh(); num.refresh(); joy.refresh(); mouse.invalidate()
            sync(); requestLayout(); invalidate(); gl.requestRender()
        }

        fun release() { keys.releaseAll(); num.releaseAll(); joy.release(); mouse.release(); screenMouse.cancel() }

        private fun choose(p: Panel) {
            release()
            if (joy.editing) arrangeDone()
            panel = if (panel == p) Panel.NONE else p
            Store.put("panel", panel.ordinal)
            sync(); requestLayout()
        }

        fun sync() {
            keys.visibility = if (panel == Panel.KEYS) VISIBLE else GONE
            joy.visibility = if (panel == Panel.JOY) VISIBLE else GONE
            num.visibility = if (panel == Panel.NUM) VISIBLE else GONE
            mouse.visibility = if (panel == Panel.MOUSE) VISIBLE else GONE
            tabs.forEach { it.second.isSelected = it.first == panel }
            bFast.isSelected = Emu.fast
        }

        private val hide = Runnable { note.visibility = GONE }
        fun say(s: String, error: Boolean) {
            note.text = s
            note.background = Ui.plate(context, if (error) 0xF0822317.toInt() else 0xE6211E1B.toInt(), 8, 0)
            note.visibility = VISIBLE
            removeCallbacks(hide); postDelayed(hide, if (error) 10000 else 2600)
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onApplyWindowInsets(i: android.view.WindowInsets): android.view.WindowInsets {
            if (Build.VERSION.SDK_INT >= 28) i.displayCutout.let { c -> inL = c?.safeInsetLeft ?: 0; inT = c?.safeInsetTop ?: 0; inR = c?.safeInsetRight ?: 0; inB = c?.safeInsetBottom ?: 0 }
            requestLayout()
            return i
        }

        override fun onMeasure(ws: Int, hs: Int) { setMeasuredDimension(MeasureSpec.getSize(ws), MeasureSpec.getSize(hs)) }

        private fun put(v: View, l: Int, t: Int, r: Int, b: Int) {
            if (v.visibility == GONE) return
            v.measure(MeasureSpec.makeMeasureSpec(maxOf(0, r - l), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(maxOf(0, b - t), MeasureSpec.EXACTLY))
            v.layout(l, t, r, b)
        }

        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l; val h = b - t
            if (h >= w) portrait(w, h) else landscape(w, h)
            if (tools.visibility != GONE) {
                tools.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(dp(70), MeasureSpec.AT_MOST))
                val x = (w - tools.measuredWidth) / 2; val y = maxOf(inT, dp(6)) + if (h >= w) dp(50) else 0
                tools.layout(x, y, x + tools.measuredWidth, y + tools.measuredHeight)
            }
            if (note.visibility != GONE) {
                val g = gl
                note.measure(MeasureSpec.makeMeasureSpec(g.width - dp(24), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(dp(120), MeasureSpec.AT_MOST))
                val x = g.left + (g.width - note.measuredWidth) / 2
                val y = g.top + dp(if (tools.visibility != GONE) 76 else 10)
                note.layout(x, y, x + note.measuredWidth, y + note.measuredHeight)
            }
        }

        private fun shape() = if (Store.num("scale", 0) == 2) 4f / 3 else Native.aspect().takeIf { it > 0.3f } ?: 1.4f

        private fun portrait(w: Int, h: Int) {
            joy.overlay = false
            val lw = min(dp(36) * leds.list.size, w - dp(48 * 3 + 100))
            val bar = dp(46); val top = maxOf(inT, dp(4)); val m = dp(9)
            put(badge, dp(14), top, w - dp(48 * 3 + 8) - lw, top + bar)
            leds.stacked = false
            put(leds, w - dp(48 * 3 + 6) - lw, top, w - dp(48 * 3 + 4), top + bar)
            listOf(bFast, bDisk, bMenu).forEachIndexed { i, v -> put(v, w - dp(48 * (3 - i)) - dp(4), top, w - dp(48 * (2 - i)) - dp(4), top + bar) }
            val tab = dp(48)
            val y0 = top + bar + m
            val room = h - inB - y0 - tab - m
            val open = panel != Panel.NONE
            var sw = w - 2 * m; var sh = (sw / shape()).toInt()
            val cap = if (open) (room * (if (w > dp(600)) 0.58f else 0.52f)).toInt() else room - m
            if (sh > cap) { sh = cap; sw = (sh * shape()).toInt() }
            val x = (w - sw) / 2
            val y = if (open) y0 else y0 + (room - sh) / 2 - m
            put(gl, x, y, x + sw, y + sh)
            bezel.set(x - m * 0.75f, y - m * 0.75f, x + sw + m * 0.75f, y + sh + m * 0.75f)
            val ty = if (open) y + sh + m else h - inB - tab
            val tw = w / tabs.size
            tabs.forEachIndexed { i, (_, v) -> put(v, i * tw + dp(4), ty + dp(1), (i + 1) * tw - dp(4), ty + tab - dp(3)) }
            listOf(keys, joy, num, mouse).forEach { put(it, 0, ty + tab, w, h - inB) }
        }

        private fun landscape(w: Int, h: Int) {
            joy.overlay = true
            leds.stacked = true
            val rail = dp(60); val x0 = inL; val lh = dp(26) * leds.rows
            val n = 3 + tabs.size
            val bh = min(dp(48), (h - lh - dp(20)) / n)
            put(badge, 0, 0, 0, 0)
            put(leds, x0 + dp(2), dp(4), x0 + rail - dp(2), dp(4) + lh)
            var y = lh + dp(8)
            (listOf(bMenu, bDisk, bFast) + tabs.map { it.second }).forEachIndexed { i, v -> if (i == 3) y += dp(8); put(v, x0 + dp(6), y, x0 + rail - dp(6), y + bh); y += bh }
            val sx = x0 + rail; val sr = w - inR
            when (panel) {
                Panel.KEYS -> {
                    val kh = min((h * 0.54f).toInt(), dp(360))
                    put(gl, sx, 0, sr, h - kh)
                    put(keys, sx, h - kh, sr, h)
                }
                Panel.NUM -> {
                    val kw = min(((sr - sx) * 0.42f).toInt(), dp(420))
                    put(gl, sx, 0, sr - kw, h); put(num, sr - kw, 0, sr, h)
                }
                Panel.MOUSE -> {
                    val kw = min(((sr - sx) * 0.34f).toInt(), dp(320))
                    put(gl, sx, 0, sr - kw, h); put(mouse, sr - kw, 0, sr, h)
                }
                else -> { put(gl, sx, 0, w, h); put(joy, sx, 0, sr, h) }
            }
            bezel.setEmpty()
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(Machine.live.case)
            if (!bezel.isEmpty) {
                val d = resources.displayMetrics.density
                paint.color = 0xFF26272A.toInt()
                c.drawRoundRect(bezel, 7 * d, 7 * d, paint)
            }
        }
    }
}
