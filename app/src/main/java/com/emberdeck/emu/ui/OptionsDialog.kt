package com.emberdeck.emu.ui

import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.emberdeck.emu.R
import com.emberdeck.emu.core.EmuSettings
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.databinding.DialogCheatsBinding
import com.emberdeck.emu.databinding.ItemOptionBinding
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.CoreOption
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Everything that can be changed about the core of the running game. [onDone] hears whether anything was. */
class OptionsDialog(
    private val activity: AppCompatActivity,
    private val system: ConsoleSystem,
    private val settings: EmuSettings,
    private val withWii: Boolean,
    private val onDone: (changed: Boolean) -> Unit
) {
    private val b = DialogCheatsBinding.inflate(activity.layoutInflater)
    private var all: List<CoreOption> = emptyList()
    /** Options, and the names of the categories above them. */
    private var shown: List<Any> = emptyList()
    private var changed = false

    fun show() {
        read()
        b.etSearch.hint = "Search ${all.size} options"
        b.etSearch.visibility = if (all.size > 8) View.VISIBLE else View.GONE
        b.etSearch.doAfterTextChanged { refresh() }
        b.list.adapter = rows
        b.list.setOnItemClickListener { _, _, at, _ -> (shown[at] as? CoreOption)?.let(::choose) }
        b.list.layoutParams.height = (activity.resources.displayMetrics.heightPixels * 0.5).toInt()
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("All options")
            .setView(b.root)
            .setPositiveButton("Done", null)
            .setNeutralButton("Reset all", null)
            .setOnDismissListener { onDone(changed) }
            .show()
        // Set here, as buttons given to the builder always close the dialog
        dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener { confirmReset() }
        refresh()
    }

    private fun read() {
        all = CoreOption.forPlayer(CoreOption.parse(NativeEmulator.nativeDescribeOptions().decodeToString()), system, withWii)
            .groupBy { it.category }.values.flatten()
    }

    private fun refresh() {
        val whose = if (settings.onlyThisGame) "Only for this game." else "For all ${system.shortName} games."
        b.tvInfo.text = if (all.isEmpty()) "This core has no options." else "$whose Many count from the next start. The usual choices suit most games."
        val query = b.etSearch.text.toString().trim()
        shown = all.filter { o -> listOf(o.name, o.category, o.info).any { it.contains(query, ignoreCase = true) } }
            .groupBy { it.category }.flatMap { (category, options) -> listOf(category) + options }
        rows.notifyDataSetChanged()
    }

    private fun choose(option: CoreOption) {
        val list = ListView(activity).apply {
            divider = null
            choiceMode = ListView.CHOICE_MODE_SINGLE
        }
        if (option.info.isNotEmpty()) list.addHeaderView(TextView(activity).apply {
            val pad = (22 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 3, pad, pad / 2)
            text = option.info
            setTextColor(activity.lookColor(R.attr.textSecondary))
        }, null, false)
        list.adapter = ArrayAdapter(
            activity, android.R.layout.simple_list_item_single_choice,
            option.values.map { (value, label) -> if (value == option.usual) "$label  (usual)" else label }
        )
        val now = option.values.indexOfFirst { it.first == option.now }
        if (now >= 0) {
            list.setItemChecked(now + list.headerViewsCount, true)
            if (now > 5) list.setSelection(now + list.headerViewsCount)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(option.name)
            .setView(list)
            .setNegativeButton("Cancel", null)
            .show()
        list.setOnItemClickListener { _, _, at, _ ->
            val value = option.values.getOrNull(at - list.headerViewsCount)?.first ?: return@setOnItemClickListener
            dialog.dismiss()
            if (value == option.now) return@setOnItemClickListener
            settings.setCoreOption(system, option.key, value, option.usual)
            NativeEmulator.nativeChooseOption(option.key, value)
            changed = true
            read()
            refresh()
        }
    }

    private fun confirmReset() {
        MaterialAlertDialogBuilder(activity)
            .setTitle("Reset all options?")
            .setMessage(if (settings.onlyThisGame) "This game gets the same options as the other ${system.shortName} games." else "All ${system.shortName} games go back to the usual options.")
            .setPositiveButton("Reset") { _, _ ->
                settings.resetCoreOptions(system)
                applyChosen(settings, system)
                changed = true
                read()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private val rows = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(at: Int) = shown[at]
        override fun getItemId(at: Int) = at.toLong()
        override fun areAllItemsEnabled() = false
        override fun isEnabled(at: Int) = shown[at] is CoreOption
        override fun getView(at: Int, old: View?, parent: ViewGroup): View {
            val row = old?.let(ItemOptionBinding::bind) ?: ItemOptionBinding.inflate(activity.layoutInflater, parent, false)
            val option = shown[at] as? CoreOption
            row.name.text = option?.name ?: shown[at] as String
            row.name.textSize = if (option == null) 13f else 15f
            row.name.setTextColor(activity.lookColor(if (option == null) R.attr.ember else R.attr.textPrimary))
            row.value.visibility = if (option == null) View.GONE else View.VISIBLE
            if (option != null) {
                val own = option.now != option.usual
                row.value.text = if (own) "${option.label(option.now)}  •  changed" else option.label(option.now)
                row.value.setTextColor(activity.lookColor(if (own) R.attr.ember else R.attr.textSecondary))
            }
            return row.root
        }
    }

    companion object {
        /** Tells the running core what the player has chosen, and its usual for everything else. */
        fun applyChosen(settings: EmuSettings, system: ConsoleSystem) {
            val chosen = settings.getCoreOptions(system)
            // The app sets the others itself, so they aren't to go back
            for (option in CoreOption.forPlayer(CoreOption.parse(NativeEmulator.nativeDescribeOptions().decodeToString()), system, withWii = true)) {
                val value = chosen[option.key].orEmpty()
                if (option.now != value.ifEmpty { option.usual }) NativeEmulator.nativeChooseOption(option.key, value)
            }
        }
    }
}
