package org.amigapocket

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Switch
import org.amigapocket.Ui.add
import org.amigapocket.Ui.dp
import org.amigapocket.Ui.toast

/** Every option the core reports, by its own categories, plus the app's settings. */
class OptionsActivity : BaseActivity() {
    private var cat: String? = null

    override fun onCreate(s: Bundle?) { super.onCreate(s); cat = s?.getString("cat"); build() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("cat", cat) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (cat != null) { cat = null; build() } else @Suppress("DEPRECATION") super.onBackPressed() }

    private fun build() {
        when (val c = cat) {
            null -> top()
            "app" -> appPage()
            "ports" -> portPage()
            "files" -> filePage()
            "about" -> about()
            else -> corePage(c)
        }
    }

    private fun top() {
        val col = Ui.page(this, "Settings")
        fun go(k: String, t: String, s: String, i: Int) = col.add(Ui.row(this, t, s, i) { cat = k; build() }, 8)
        go("app", "Picture, sound and touch", "Filters, scaling, joystick and buttons, keyboard legends, saving", R.drawable.ic_settings)
        go("ports", "Controllers and ports", "What is plugged into the joystick ports and the parallel adapter", R.drawable.ic_joystick)
        go("files", "Files for the Amiga", "Cartridges, IPF support, WHDLoad key and preferences", R.drawable.ic_folder)
        val icons = mapOf("system" to R.drawable.ic_chip, "input" to R.drawable.ic_mouse, "video" to R.drawable.ic_monitor, "audio" to R.drawable.ic_sound, "media" to R.drawable.ic_disk, "hotkey" to R.drawable.ic_keyboard, "osd" to R.drawable.ic_status)
        Store.categories.forEach { go(it.key, if (Store.isOwnPage(it.key)) "${title(it)}, for ${Store.modelTitle()}" else title(it), ABOUT[it.key] ?: it.info, icons[it.key] ?: R.drawable.ic_joystick) }
        go("about", "About and licences", "PUAE, AROS, GPL", R.drawable.ic_help)
    }

    private fun title(c: OptCat) = c.title.replace("RetroPad", "Pad").replace("On-Screen Display", "Core keyboard and status bar")

    private fun corePage(c: String) {
        val col = Ui.page(this, title(Store.categories.first { it.key == c }))
        val own = Store.isOwnPage(c)
        col.add(Ui.text(this, if (own) "These settings belong to ${Store.modelTitle()}. Every other Amiga, and every version of it on the first screen, keeps its own." else "These settings are the same for every Amiga.", 14f, Ui.SOFT))
        for (o in Store.options(c)) {
            val now = Store.get(o.key)
            val note = (o.info + if (o.key == "puae_use_whdload") "\nThe app leaves the helper out when a hard drive has its own system." else "").lines().filter { "restart required" !in it && "reset required" !in it }.joinToString("\n").replace(Regex("\\s*Core (re)?start required\\.|\\s*Core reset required\\."), "")
                .replace("'system/uae/' or 'system/uae_data/'", "Settings, Files for the Amiga").replace("are searched from 'system'", "are added on the first screen").replace("RetroPad", "pad").replace("frontend", "app").trim() +
                if (o.key in setOf("puae_model_fd", "puae_model_hd", "puae_model_cd")) "\nOnly used by Automatic." else ""
            val label = (o.values.firstOrNull { it.first == now }?.second ?: now)
            val sub = listOf(arrayOf("", "Needs a reset.", "Needs the Amiga switched off and on.")[o.needs], note).filter { it.isNotEmpty() }.joinToString(if (note.startsWith("-")) "\n" else " ")
            // "System > Chip RAM": the page says the first part already
            val title = o.title.substringAfter(" > ").let { if (o.title.startsWith("Model > ")) "Model for $it" else if (o.title.startsWith("CD32 Pad > ")) "CD32 pad: $it" else it }.replace("RetroPad", "Pad")
            if (o.values.map { it.first } == listOf("disabled", "enabled")) toggle(col, title, sub, now == "enabled") { Store.set(o.key, if (it) "enabled" else "disabled") }
            else col.add(Ui.row(this, "$title: $label", sub) {
                Ui.pick(this, title, o.values.map { it.second }, o.values.indexOfFirst { it.first == now }) { i -> Store.set(o.key, o.values[i].first); keep { build() } }
            }, 8)
        }
        col.add(Ui.button(this, "Reset this page") { Ui.confirm(this, "Reset this page?", "All options on this page go back to their defaults" + (if (own) " for ${Store.modelTitle()}. The others keep theirs." else "."), "Reset") { Store.resetOptions(c); build() } }, 16)
    }

    /** Rebuilds without losing the scroll position. */
    private fun keep(f: () -> Unit) {
        fun sv() = ((findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as? LinearLayout)?.getChildAt(1))
        val y = sv()?.scrollY ?: 0
        f()
        sv()?.let { v -> v.post { v.scrollTo(0, y) } }
    }

    private fun toggle(col: LinearLayout, title: String, sub: String?, on: Boolean, set: (Boolean) -> Unit) {
        val sw = Switch(this).apply { isChecked = on; isClickable = false; isFocusable = false }
        val r = Ui.row(this, title, sub) { sw.isChecked = !sw.isChecked; set(sw.isChecked) }
        r.addView(sw)
        r.contentDescription = title
        col.add(r, 8)
    }

    private fun appPage() {
        val col = Ui.page(this, "Picture, sound and touch")
        fun list(title: String, key: String, def: Int, items: List<Pair<Int, String>>, sub: String? = null) {
            val now = Store.num(key, def)
            col.add(Ui.row(this, "$title: ${items.firstOrNull { it.first == now }?.second ?: now}", sub) {
                Ui.pick(this, title, items.map { it.second }, items.indexOfFirst { it.first == now }) { Store.put(key, items[it].first); if (key == "orientation") recreate() else keep { build() } }
            }, 8)
        }
        fun flag(title: String, key: String, def: Boolean, sub: String?) = toggle(col, title, sub, Store.flag(key, def)) { Store.put(key, it) }
        fun head(s: String) = col.add(Ui.text(this, s, 15f, Ui.SOFT, true), 18)

        head("Picture")
        list("Filter", "filter", 0, listOf(0 to "Sharp", 1 to "Smooth", 2 to "Pixels", 3 to "Monitor scanlines", 4 to "Curved monitor"))
        list("Scaling", "scale", 0, listOf(0 to "Fit", 1 to "Whole multiples", 2 to "4:3", 3 to "Stretch"), "Fit uses the pixel shape chosen under Video, Pixel Aspect Ratio.")
        flag("Match the screen refresh rate", "rate", true, "Asks the display for a rate that suits 50 or 60 Hz, on devices that offer one.")
        list("Orientation", "orientation", 0, listOf(0 to "Follow the device", 1 to "Portrait", 2 to "Landscape"))
        head("Sound")
        flag("Mute", "mute", false, null)
        list("Volume", "volume", 100, (10 downTo 1).map { it * 10 to "${it * 10}%" })
        list("Sound buffer", "latency", 80, listOf(40, 60, 80, 120, 160, 240).map { it to "$it ms" }, "Raise it if the sound crackles. Applies at the next power on.")
        head("Touch controls")
        list("Direction control", "dpad", 0, listOf(0 to "Joystick", 1 to "Four-direction pad"), "You can also switch with STICK and ARROWS next to the joystick.")
        flag("Four directions only", "fourway", false, "Turns off diagonals on the four-direction pad. When this is off, press between two arrows for a diagonal.")
        col.add(Ui.row(this, "Move and resize the controls", "Start the Amiga, open the joystick, then choose Move buttons in the menu. Upright, landscape and the CD32 pad each keep their own places.", R.drawable.ic_move) {
            Ui.confirm(this, "Put every control back?", "All places and sizes you chose are forgotten.", "Put back") { for (k in listOf("tall", "wide", "tall.cd32", "wide.cd32")) Store.put("place.$k", null); toast("The controls are back in their usual places") }
        }, 8)
        list("Joystick size", "joysize", 100, listOf(70, 85, 100, 115, 130, 150).map { it to "$it%" })
        list("Overlay strength", "overlay", 55, listOf(25, 40, 55, 70, 85, 100).map { it to "$it%" }, "How solid the joystick or pad looks over the picture in landscape.")
        list("Joystick port", "touchpad", 0, listOf(0 to "Port 2, for most games", 1 to "Port 1"), "You can also tap the PORT label on the joystick.")
        flag("Left-handed controls", "lefty", false, "Puts the stick or pad on the right and the fire button on the left.")
        flag("Show all pad buttons", "padbuttons", false, "Adds Y, X, L to R3, Select and Start above the joystick, labelled with what they are mapped to.")
        list("Touch mouse speed", "touchspeed", 100, listOf(50, 75, 100, 125, 150, 200).map { it to "$it%" })
        flag("Vibrate on touch", "haptic", true, null)
        flag("Key click", "click", false, "Plays the Android key sound.")
        list("Keyboard legends", "legends", 1, KeyLegends.NAMES.mapIndexed { i, n -> i to n }, "Only what is printed on the keys. The Amiga itself sets its keymap in Workbench.")
        head("Running")
        list("Fast forward", "ffspeed", 4, listOf(2 to "2x", 4 to "4x", 8 to "8x", 0 to "As fast as possible"))
        flag("Keep my session", "autosave", true, "Saves the machine when you leave the app, so Continue brings it back. Skipped above 64 MB of state, for an Amiga with a lot of memory; Save state still works then.")
    }

    private fun portPage() {
        val col = Ui.page(this, "Controllers and ports")
        col.add(Ui.text(this, "The first controller and the on-screen joystick use port 2, the second controller port 1. Controllers 3 and 4 use a parallel port adapter. For a light gun or pen, choose it here and touch the picture.", 14f, Ui.SOFT))
        val names = listOf("Joystick port 2", "Joystick port 1", "Parallel adapter, controller 3", "Parallel adapter, controller 4", "Controller 5, keys only", "Controller 6, keys only")
        Store.controllers.forEachIndexed { p, types ->
            val now = Store.num("dev$p", if (p < 2) Dev.AUTO else -1)
            val label = types.firstOrNull { it.first == now }?.second ?: "Automatic"
            col.add(Ui.row(this, names.getOrElse(p) { "Controller ${p + 1}" }, nice(label), R.drawable.ic_joystick) {
                val l = (if (types.none { it.second == "Automatic" }) listOf(-1 to "Automatic") else emptyList()) + types
                Ui.pick(this, names.getOrElse(p) { "Controller ${p + 1}" }, l.map { nice(it.second) }, l.indexOfFirst { it.first == now }) { Store.put("dev$p", l[it].first); Emu.deviceChanged(); keep { build() } }
            }, 8)
        }
    }
    private fun nice(s: String) = s.replace("RetroPad", "Two-button joystick or pad").replace("Trojan Phazer Lightgun", "Light gun (Trojan Phazer)").replace("Lightpen", "Light pen")

    private fun filePage() {
        val col = Ui.page(this, "Files for the Amiga")
        fun file(name: String, title: String, sub: String, check: (ByteArray) -> String?) {
            val f = java.io.File(Store.system, name)
            val r = Ui.row(this, "$title: ${if (f.exists()) "added" else "not added"}", sub, if (f.exists()) R.drawable.ic_check else R.drawable.ic_plus) {
                pickFiles { u ->
                    val d = u.firstOrNull()?.let { x -> runCatching { contentResolver.openInputStream(x)!!.use { it.readBytes() } }.getOrNull() } ?: return@pickFiles
                    val no = check(d)
                    if (no != null) toast(no) else { f.writeBytes(d); toast("$name added. It is used from the next power on."); keep { build() } }
                }
            }
            if (f.exists()) r.addView(Ui.icon(this, R.drawable.ic_trash, "Remove $name", Ui.SOFT) { Ui.confirm(this, "Remove $name?", "The copy inside this app is deleted.", "Remove") { f.delete(); keep { build() } } }, LinearLayout.LayoutParams(dp(48), dp(48)))
            col.add(r, 8)
        }
        file("capsimg.so", "IPF disks", "IPF needs the library capsimg.so for 64-bit ARM Android from the Software Preservation Society. Its licence does not let this app include it. Once added, IPF disks work like the others.") { d ->
            val arm = android.os.Build.SUPPORTED_ABIS[0] == "arm64-v8a"
            if (d.size < 64 || d[0] != 0x7F.toByte() || d[1] != 'E'.code.toByte() || d[4].toInt() != 2 || arm && d[18].toInt() and 255 != 183) "That file is not a 64-bit Android library" else null
        }
        file("rom.key", "Amiga Forever key", "rom.key unlocks the Kickstart ROMs of Amiga Forever. You can also pick it together with the ROMs.") { if (it.isEmpty() || it.size > 65536) "That file is not a key" else null }
        file("WHDLoad.key", "WHDLoad key", "Only for people who registered WHDLoad.") { if (it.isEmpty() || it.size > 65536) "That file is not a key" else null }
        file("WHDLoad.prefs", "WHDLoad preferences", "Your own WHDLoad.prefs instead of the one the emulator makes.") { if (it.isEmpty() || it.size > 262144) "That file is not a preferences file" else null }
        file("../saves/puae_libretro_global.uae", "Own configuration for every start", "Lines in the .uae format that are added to every configuration, for settings that are not in the menus.") { if (it.isEmpty() || it.size > 262144) "That file is not a configuration" else null }
        col.add(Ui.text(this, "Cartridges", 15f, Ui.SOFT, true), 18)
        for (f in Store.cartFiles()) {
            val r = Ui.row(this, f.nameWithoutExtension, "${f.length() / 1024} KB", R.drawable.ic_chip, null)
            r.addView(Ui.icon(this, R.drawable.ic_trash, "Remove ${f.name}", Ui.SOFT) { Ui.confirm(this, "Remove ${f.name}?", "The copy inside this app is deleted.", "Remove") { f.delete(); Store.forgetEverywhere("puae_cart_file", f.name); keep { build() } } }, LinearLayout.LayoutParams(dp(48), dp(48)))
            col.add(r, 8)
        }
        col.add(Ui.button(this, "Add cartridge ROMs", R.drawable.ic_plus) { pickFiles { us ->
            var n = 0
            for (u in us) runCatching { val name = Store.nameOf(u); Store.copyIn(u, Store.carts, name.substringBeforeLast('.') + ".rom"); n++ }
            toast(if (n > 0) "Added. Choose the cartridge on the first screen." else "The files could not be read"); keep { build() }
        } }, 8)
    }

    private fun about() {
        val col = Ui.page(this, "About and licences")
        fun para(s: String) = col.add(Ui.text(this, s, 15f), 10)
        para("Amiga Pocket is an Android front end for the PUAE libretro core, which is built on UAE by Bernd Schmidt, WinUAE by Toni Wilen, PUAE by Mustafa Tufan and the work of the libretro team and many others.")
        para("The app and the emulator are free software under the GNU General Public License, version 2. The full source, with the changes made to the core, is at github.com/16mpx/libretro-uae.")
        para("The built-in Kickstart replacement is made by the AROS Development Team under the AROS Public License. The WHDLoad helper uses WHDLoad by the WHDLoad team.")
        para("This app is not connected with Commodore, Amiga Corporation or Cloanto. Machine names are only used to say what is emulated.")
        col.add(Ui.text(this, runCatching { assets.open("LICENSE.txt").bufferedReader().readText() }.getOrDefault(""), 11f, Ui.SOFT).apply { typeface = android.graphics.Typeface.MONOSPACE }, 20)
    }

    private companion object {
        val ABOUT = mapOf("system" to "Model, Kickstart, memory, processor and speed", "audio" to "Stereo, filter, drive sounds and CD volume", "video" to "PAL or NTSC, resolution, cropping, position and colours",
            "media" to "Floppy and CD speed, write protection, WHDLoad and cartridges", "input" to "Mouse speed, analog sticks, turbo fire and port order", "osd" to "The core's own keyboard and status bar",
            "hotkey" to "Keys on a connected keyboard that work the emulator", "retropad" to "What each button of a connected gamepad does")
    }
}
