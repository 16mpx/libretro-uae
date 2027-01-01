package org.amigapocket

import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import org.amigapocket.Ui.add
import org.amigapocket.Ui.dp
import org.amigapocket.Ui.toast

/** Kickstart ROMs: Automatic, the built-in AROS, and any number of the player's own. */
class KickActivity : BaseActivity() {
    override fun onCreate(s: Bundle?) { super.onCreate(s); build() }

    private fun build() {
        val col = Ui.page(this, "Kickstart")
        col.addView(LinearLayout(this).apply {
            addView(Ui.button(this@KickActivity, "Add ROM files", R.drawable.ic_plus, true) { add() }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(8) })
            addView(Ui.button(this@KickActivity, "Find in a folder", R.drawable.ic_folder) { find() }, LinearLayout.LayoutParams(0, -1, 1f))
        })
        col.add(Ui.text(this, "Pick your ROM files one by one, or a folder to have every Kickstart in it and in its subfolders found. Files are recognised by their contents, so names do not matter, and ZIP files are looked into. Amiga Forever ROMs need their rom.key from the same place. Android does not allow the Download folder itself, but it does allow a folder inside it.", 14f, Ui.SOFT), 8)
        val now = Store.get("puae_kickstart")
        fun entry(value: String, title: String, detail: String, file: java.io.File?) {
            val row = Ui.row(this, title, detail, if (value == now) R.drawable.ic_check else R.drawable.ic_chip, if (value.isEmpty()) null else ({ Store.set("puae_kickstart", value); build() }))
            if (value == now) row.background = Ui.plate(this, 0xFFFAF8F1.toInt(), 8, Ui.BLUE)
            if (file != null) row.addView(Ui.icon(this, R.drawable.ic_trash, "Remove $title", Ui.SOFT) {
                Ui.confirm(this, "Remove $title?", "The copy inside this app is deleted. Your original file stays where it is.", "Remove") {
                    file.delete()
                    if (value == now) Store.set("puae_kickstart", "auto")
                    build()
                }
            }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { gravity = Gravity.CENTER_VERTICAL })
            col.add(row, 8)
        }
        val m = Store.realModel()
        entry("auto", "Automatic", "The ROM that belongs to the chosen Amiga. For the ${Machine.of(m).name}: " +
            Kick.needed(m).joinToString(" and ") { it.title + if (Store.hasKick(it)) "" else " (not added yet)" }, null)
        entry("aros", "AROS", "Free replacement built into the app. Starts disks without any ROM, but not every game likes it", null)
        for (f in Store.kicks()) {
            val k = Kick.ALL.firstOrNull { it.file == f.name }
            val fits = k == null || m in k.models || k.models.isEmpty()
            val ext = f.name in Kick.EXTENDED
            entry(if (ext) "" else f.name, Store.kickTitle(f), "${f.length() / 1024} KB" + if (ext) ". Used together with the Kickstart" else if (fits) "" else "\nMade for another Amiga than the ${Machine.of(m).name}", f)
        }
    }

    private fun add() = pickFiles { u ->
        Ui.busy(this, "Reading\u2026", { Store.importKicks(u) }) { r ->
            val (ok, bad) = r.getOrDefault(emptyList<String>() to listOf("The file"))
            toast(listOfNotNull(if (ok.isNotEmpty()) "Added ${ok.joinToString()}" else null, if (bad.isNotEmpty()) "Not a Kickstart ROM: ${bad.joinToString()}" else null).joinToString("\n").ifEmpty { "No ROM found" })
            if (ok.isNotEmpty()) Emu.optionsChanged(1)
            build()
        }
    }

    private fun find() = launch(android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE)) { r ->
        val u = r.data ?: return@launch
        val n = Store.treeName(u)
        Ui.busy(this, "Looking in $n\u2026", { Store.importKicks(u) }) { x ->
            val (ok, bad) = x.getOrNull() ?: return@busy Ui.tell(this, "$n can't be read", "Try another folder, or add the files one by one.")
            val roms = ok.filter { it != "rom.key" }
            if (roms.isNotEmpty()) Emu.optionsChanged(1)
            build()
            Ui.tell(this, if (roms.isEmpty()) "No Kickstart ROM found in $n" else if (roms.size == 1) "1 Kickstart ROM added" else "${roms.size} Kickstart ROMs added",
                (roms + if (bad.isEmpty()) emptyList() else listOf("\nNot added:") + bad).joinToString("\n").trim().ifEmpty { "Kickstart ROMs are 256 KB or 512 KB files, often named like kick34005.A500." })
        }
    }
}
