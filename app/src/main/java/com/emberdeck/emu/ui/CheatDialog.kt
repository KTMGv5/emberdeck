package com.emberdeck.emu.ui

import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.emberdeck.emu.R
import com.emberdeck.emu.cheats.Cheat
import com.emberdeck.emu.cheats.CheatCodes
import com.emberdeck.emu.cheats.CheatCollection
import com.emberdeck.emu.cheats.GameCheats
import com.emberdeck.emu.databinding.DialogCheatsBinding
import com.emberdeck.emu.databinding.ItemCheatBinding
import com.emberdeck.emu.model.ConsoleSystem
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/** Known codes for the running game and the player's own. Changes go to the game when it closes. */
class CheatDialog(
    private val activity: AppCompatActivity,
    private val system: ConsoleSystem,
    private val title: String,
    private val cheats: GameCheats,
    private val onDone: () -> Unit
) {
    private val b = DialogCheatsBinding.inflate(activity.layoutInflater)
    private var known: List<Cheat> = emptyList()
    private var shown: List<Cheat> = emptyList()
    private var version: String? = null
    private var lists: List<String> = emptyList()
    private var searching = true

    fun show() {
        b.list.adapter = rows
        b.list.setOnItemClickListener { _, _, at, _ ->
            val cheat = shown[at]
            cheats.set(cheat.code, cheat.code !in cheats.on)
            refresh(sort = false)
        }
        b.list.setOnItemLongClickListener { _, _, at, _ ->
            val cheat = shown[at]
            if (cheat in cheats.mine) confirmRemove(cheat) else showCode(cheat)
            true
        }
        b.etSearch.doAfterTextChanged { refresh(sort = true) }
        b.list.layoutParams.height = (activity.resources.displayMetrics.heightPixels * 0.45).toInt()
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Cheats")
            .setView(b.root)
            .setPositiveButton("Done", null)
            .setNeutralButton("Add a code", null)
            .setNegativeButton("All off", null)
            .setOnDismissListener { onDone() }
            .show()
        // Set here, as buttons given to the builder always close the dialog
        dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener { addCode() }
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            cheats.allOff()
            refresh(sort = false)
        }
        refresh(sort = true)
        b.btnVersion.setOnClickListener { chooseVersion() }
        look(cheats.list)
    }

    /** [change]: the player has just chosen this list. */
    private fun look(list: String?, change: Boolean = false) {
        searching = true
        activity.lifecycleScope.launch {
            runCatching { CheatCollection(activity).find(system, title, list) }.onSuccess {
                known = it.cheats
                version = it.otherVersion
                lists = it.lists
                if (change) cheats.use(list, known)
            }
            searching = false
            refresh(sort = true)
        }
    }

    /** "(USA) (Rev 1)", as the title is the same for all. */
    private fun tags(name: String) = name.indexOf(" (").let { if (it < 0) name else name.substring(it + 1) }

    private fun chooseVersion() {
        val names = listOf("Best match") + lists.map(::tags)
        MaterialAlertDialogBuilder(activity)
            .setTitle("Which version is your game?")
            .setSingleChoiceItems(names.toTypedArray(), lists.indexOf(cheats.list) + 1) { dialog, at ->
                dialog.dismiss()
                look(if (at == 0) null else lists[at - 1], change = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refresh(sort: Boolean) {
        if (sort) {
            val query = b.etSearch.text.toString().trim()
            val all = cheats.mine + known.filter { k -> cheats.mine.none { it.code == k.code } }
            shown = all.filter { it.name.contains(query, ignoreCase = true) }.sortedByDescending { it.code in cheats.on }
        }
        b.tvInfo.text = when {
            searching -> "Looking for codes…"
            known.isEmpty() -> "No known codes for this game. You can add your own."
            version != null -> "Your game: $title\n\nThese codes were made for \"$version\", so some may not work. Save before you try them."
            else -> "Save before you try a code, as some can break a game. Hold one to see it."
        }
        b.btnVersion.visibility = if (lists.size > 1) View.VISIBLE else View.GONE
        b.btnVersion.text = "Codes for: ${cheats.list?.takeIf { it in lists }?.let(::tags) ?: "best match"}"
        b.etSearch.visibility = if (known.size > 8) View.VISIBLE else View.GONE
        rows.notifyDataSetChanged()
    }

    private val rows = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(at: Int) = shown[at]
        override fun getItemId(at: Int) = at.toLong()
        override fun getView(at: Int, old: View?, parent: ViewGroup): View {
            val row = old?.let(ItemCheatBinding::bind) ?: ItemCheatBinding.inflate(activity.layoutInflater, parent, false)
            row.root.text = shown[at].name
            row.root.isChecked = shown[at].code in cheats.on
            return row.root
        }
    }

    private fun showCode(cheat: Cheat) {
        MaterialAlertDialogBuilder(activity).setTitle(cheat.name).setMessage(cheat.code.replace("+", " ")).setPositiveButton("OK", null).show()
    }

    private fun confirmRemove(cheat: Cheat) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(cheat.name)
            .setMessage(cheat.code)
            .setPositiveButton("Close", null)
            .setNegativeButton("Remove") { _, _ ->
                cheats.remove(cheat)
                refresh(sort = true)
            }
            .show()
    }

    private fun addCode() {
        val pad = (22 * activity.resources.displayMetrics.density).toInt()
        val name = EditText(activity).apply { setTextColor(activity.lookColor(R.attr.textPrimary)); hint = "Name, like \"Infinite lives\"" }
        val code = EditText(activity).apply {
            setTextColor(activity.lookColor(R.attr.textPrimary))
            hint = EXAMPLES[system]
            minLines = 2
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 3, pad, 0)
            addView(name)
            addView(code)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Add a code")
            .setView(form)
            .setPositiveButton("Add", null)
            .setNegativeButton("Cancel", null)
            .show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = code.text.toString().trim()
            if (CheatCodes.parse(system, text) == null) {
                code.error = "That isn't a code for ${system.shortName} games. It should look like ${EXAMPLES[system]}"
                return@setOnClickListener
            }
            cheats.add(Cheat(name.text.toString().trim().ifEmpty { "My code" }, text))
            refresh(sort = true)
            dialog.dismiss()
        }
    }

    private companion object {
        val EXAMPLES = mapOf(
            ConsoleSystem.NES to "SXIOPO or 075A:09",
            ConsoleSystem.SNES to "7E0DBE63 or DD62-6DAF",
            ConsoleSystem.GBC to "010238CD or 00A-17B-C49",
            ConsoleSystem.GBA to "82025840 0044",
            ConsoleSystem.NDS to "94000130 FCFF0000",
            ConsoleSystem.N64 to "8033B21E 0064"
        )
    }
}
