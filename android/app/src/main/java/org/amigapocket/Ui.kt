package org.amigapocket

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Shared look: the off-white plastic of the Amiga, dark grey ink, the blue and orange of Workbench. */
object Ui {
    const val CASE = 0xFFDAD4C5.toInt()
    const val PLATE = 0xFFEFEBDF.toInt()
    const val INK = 0xFF2B2C30.toInt()
    const val SOFT = 0xFF5F5F62.toInt()
    const val BLUE = 0xFF0A57A8.toInt()
    const val ORANGE = 0xFFF08A24.toInt()
    const val RED = 0xFFB3341C.toInt()
    const val DARK = 0xFF1E2024.toInt()
    const val LINE = 0xFFBAB4A5.toInt()

    fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()
    fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    fun plate(c: Context, color: Int = PLATE, radius: Int = 8, stroke: Int = LINE): RippleDrawable {
        val g = GradientDrawable().apply { setColor(color); cornerRadius = c.dp(radius).toFloat(); if (stroke != 0) setStroke(c.dp(1), stroke) }
        return RippleDrawable(ColorStateList.valueOf(0x33000000), g, null)
    }

    fun text(c: Context, s: String, size: Float = 16f, color: Int = INK, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color)
        typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
    }

    fun button(c: Context, s: String, icon: Int = 0, primary: Boolean = false, onClick: () -> Unit) = TextView(c).apply {
        text = s; textSize = 16f; gravity = Gravity.CENTER
        setTextColor(if (primary) 0xFFFFFFFF.toInt() else INK)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = plate(c, if (primary) BLUE else PLATE, 8, if (primary) 0 else LINE)
        setPadding(c.dp(16), c.dp(13), c.dp(16), c.dp(13)); minHeight = c.dp(48)
        if (icon != 0) { val d = c.getDrawable(icon)!!.mutate(); d.setTint(currentTextColor); d.setBounds(0, 0, c.dp(20), c.dp(20)); setCompoundDrawables(d, null, null, null); compoundDrawablePadding = c.dp(8) }
        setOnClickListener { onClick() }
    }

    fun icon(c: Context, res: Int, label: String, tint: Int, onClick: () -> Unit) = ImageButton(c).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(tint); contentDescription = label
        scaleType = ImageView.ScaleType.CENTER
        background = RippleDrawable(ColorStateList.valueOf(0x330A57A8), StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected), GradientDrawable().apply { setColor(0x55F08A24); cornerRadius = c.dp(8).toFloat() })
        }, GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = c.dp(8).toFloat() })
        setOnClickListener { onClick() }
    }

    /** Title and value on a plate, the row used by every list in the app. */
    fun row(c: Context, title: String, sub: String?, icon: Int = 0, onClick: (() -> Unit)?) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(c.dp(14), c.dp(11), c.dp(14), c.dp(11)); minimumHeight = c.dp(56)
        background = plate(c)
        if (icon != 0) addView(ImageView(c).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(SOFT) }, LinearLayout.LayoutParams(c.dp(24), c.dp(24)).apply { marginEnd = c.dp(14) })
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(c, title, 16f, bold = true))
            if (!sub.isNullOrEmpty()) addView(text(c, sub, 14f, SOFT))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (onClick != null) setOnClickListener { onClick() }
    }

    fun LinearLayout.add(v: View, top: Int = 0, w: Int = -1, h: Int = -2) = apply { addView(v, LinearLayout.LayoutParams(w, h).apply { topMargin = context.dp(top) }) }

    /** Screen with a title bar and a scrolling column that is never wider than is comfortable to read. */
    fun page(a: Activity, title: String, vararg actions: View): LinearLayout {
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(14), a.dp(4), a.dp(14), a.dp(28)) }
        val bar = LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(4), 0, a.dp(8), 0)
            addView(icon(a, R.drawable.ic_back, "Back", INK) { @Suppress("DEPRECATION") a.onBackPressed() }, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))
            addView(text(a, title, 21f, bold = true).apply { setPadding(a.dp(6), 0, 0, 0); maxLines = 1 }, LinearLayout.LayoutParams(0, -2, 1f))
            actions.forEach { addView(it) }
        }
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(CASE); addView(bar, -1, a.dp(56)) }
        val hold = FrameLayout(a)
        val wide = minOf(a.resources.displayMetrics.widthPixels, a.dp(640))
        hold.addView(col, FrameLayout.LayoutParams(wide, -2, Gravity.CENTER_HORIZONTAL))
        root.addView(ScrollView(a).apply { addView(hold); clipToPadding = false }, LinearLayout.LayoutParams(-1, 0, 1f))
        a.setContentView(root)
        insets(root)
        return col
    }

    @Suppress("DEPRECATION")
    fun insets(v: View) {
        v.setOnApplyWindowInsetsListener { w, i: WindowInsets -> w.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); i }
        v.requestApplyInsets()
    }

    fun pick(c: Context, title: String, items: List<String>, checked: Int, done: (Int) -> Unit) {
        AlertDialog.Builder(c, R.style.Dialog).setTitle(title)
            .setSingleChoiceItems(items.toTypedArray(), checked) { d, i -> d.dismiss(); done(i) }
            .setNegativeButton("Cancel", null).show()
    }
    fun menu(c: Context, title: String, items: List<Pair<String, () -> Unit>>) {
        AlertDialog.Builder(c, R.style.Dialog).setTitle(title).setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }
    fun confirm(c: Context, title: String, msg: String, yes: String, done: () -> Unit) {
        AlertDialog.Builder(c, R.style.Dialog).setTitle(title).setMessage(msg).setPositiveButton(yes) { _, _ -> done() }.setNegativeButton("Cancel", null).show()
    }
    fun tell(c: Context, title: String, msg: String) {
        AlertDialog.Builder(c, R.style.Dialog).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show()
    }
    /** A choice whose options need a line of explanation each. */
    fun choose(c: Context, title: String, options: List<Triple<String, String, () -> Unit>>) {
        lateinit var d: AlertDialog
        val l = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(c.dp(16), c.dp(10), c.dp(16), 0)
            options.forEach { (t, s, go) -> add(row(c, t, s) { d.dismiss(); go() }, 8) }
        }
        d = AlertDialog.Builder(c, R.style.Dialog).setTitle(title).setView(ScrollView(c).apply { addView(l) }).setNegativeButton("Cancel", null).show()
    }
    fun ask(c: Context, title: String, start: String, yes: String, done: (String) -> Unit) {
        val e = EditText(c).apply { setText(start); selectAll(); setSingleLine() }
        val f = FrameLayout(c).apply { setPadding(c.dp(20), c.dp(8), c.dp(20), 0); addView(e) }
        AlertDialog.Builder(c, R.style.Dialog).setTitle(title).setView(f).setPositiveButton(yes) { _, _ -> e.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done) }
            .setNegativeButton("Cancel", null).show()
    }

    /** The same for unpacking, with a bar and a way out. */
    fun <T> unpacking(a: Activity, what: String, work: () -> T, done: (Result<T>) -> Unit) {
        Archive.start()
        val bar = android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; isIndeterminate = true }
        val note = text(a, " ", 14f, SOFT)
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(24), a.dp(8), a.dp(24), 0); add(bar); add(note, 4) }
        val d = AlertDialog.Builder(a, R.style.Dialog).setTitle(what).setView(col).setNegativeButton("Cancel") { _, _ -> Archive.stop = true }.setCancelable(false).show()
        val tick = object : Runnable { override fun run() {
            val t = Archive.total; val n = Archive.done
            bar.isIndeterminate = n == 0L || t == 0L
            // a 7Z has to be unpacked from the start of a block, so it can pass more than what was asked for
            if (n > t) { bar.isIndeterminate = true; note.text = "Looking for it in the file: ${n / 1048576} MB" }
            else if (t > 0) { bar.progress = (n * 1000 / t).toInt(); note.text = if (t > 2_000_000) "${n / 1048576} of ${t / 1048576} MB" else " " }
            note.postDelayed(this, 200)
        } }
        note.post(tick)
        Thread { val r = runCatching(work); a.runOnUiThread { if (!a.isDestroyed) { note.removeCallbacks(tick); d.dismiss(); done(r) } } }.start()
    }

    /** Runs slow file work off the UI thread with a small "please wait" dialog. */
    fun <T> busy(a: Activity, what: String, work: () -> T, done: (Result<T>) -> Unit) {
        val d = Dialog(a, R.style.Dialog).apply { setContentView(text(a, what).apply { setPadding(a.dp(28), a.dp(24), a.dp(28), a.dp(24)) }); setCancelable(false); show() }
        Thread { val r = runCatching(work); a.runOnUiThread { if (!a.isDestroyed) { d.dismiss(); done(r) } } }.start()
    }
}

/** Every screen starts here so the store is ready even after Android restarts the process. */
abstract class BaseActivity : Activity() {
    private val waiting = HashMap<Int, (android.content.Intent) -> Unit>()
    private var next = 100

    override fun onCreate(s: android.os.Bundle?) {
        super.onCreate(s)
        Store.init(this)
        requestedOrientation = when (Store.num("orientation", 0)) {
            1 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }
    }

    fun launch(i: android.content.Intent, done: (android.content.Intent) -> Unit) {
        val n = next++
        waiting[n] = done
        try { @Suppress("DEPRECATION") startActivityForResult(i, n) }
        catch (e: android.content.ActivityNotFoundException) { waiting.remove(n); Toast.makeText(this, "This device has no file picker", Toast.LENGTH_LONG).show() }
    }

    fun pickFiles(done: (List<android.net.Uri>) -> Unit) {
        val i = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, true)
        launch(i) { r ->
            val c = r.clipData
            done(if (c != null) (0 until c.itemCount).map { c.getItemAt(it).uri } else listOfNotNull(r.data))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: android.content.Intent?) {
        val f = waiting.remove(req)
        if (res == RESULT_OK && data != null) f?.invoke(data)
    }
}

fun ViewGroup.kids() = (0 until childCount).map { getChildAt(it) }
