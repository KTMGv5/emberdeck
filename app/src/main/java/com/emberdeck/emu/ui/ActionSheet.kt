package com.emberdeck.emu.ui

import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.NestedScrollView
import com.emberdeck.emu.R
import com.emberdeck.emu.databinding.ItemSheetRowBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/** One line of an [ActionSheet]. With [on] it is a switch and the sheet stays open, as it does with [live], a detail that can change. */
class SheetRow(
    val icon: Int,
    val title: String,
    val detail: String = "",
    val on: Boolean? = null,
    val tint: Int = 0,
    val live: (() -> String)? = null,
    val action: (Boolean) -> Unit
) {
    companion object {
        fun heading(title: String) = SheetRow(0, title) {}
    }
}

/** A list of choices that slides up from the bottom. */
object ActionSheet {
    /** Returns what brings the [SheetRow.live] details up to date. */
    fun show(activity: AppCompatActivity, title: String, rows: List<SheetRow>, note: String = ""): () -> Unit {
        val live = mutableListOf<() -> Unit>()
        val dialog = BottomSheetDialog(activity)
        val dp = activity.resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, pad, 0, pad / 2)
        }
        fun text(content: String, size: Float, color: Int, top: Int, bold: Boolean) = list.addView(TextView(activity).apply {
            text = content
            textSize = size
            setTextColor(activity.lookColor(color))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(pad, (top * dp).toInt(), pad, (6 * dp).toInt())
        })
        text(title, 21f, R.attr.textPrimary, 0, true)
        if (note.isNotEmpty()) text(note, 13f, R.attr.textSecondary, 0, false)
        for (row in rows) {
            if (row.icon == 0) {
                text(row.title, 13f, R.attr.ember, 12, true)
                continue
            }
            val b = ItemSheetRowBinding.inflate(activity.layoutInflater, list, true)
            b.icon.setImageResource(row.icon)
            b.icon.imageTintList = ColorStateList.valueOf(if (row.tint != 0) row.tint else activity.lookColor(R.attr.gold))
            b.title.text = row.title
            fun detail(text: String) {
                b.detail.text = text
                b.detail.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            }
            detail(row.live?.invoke() ?: row.detail)
            if (row.live != null) live += { detail(row.live.invoke()) }
            if (row.on != null) {
                b.toggle.visibility = View.VISIBLE
                b.toggle.isChecked = row.on
            }
            b.root.setOnClickListener {
                if (row.on != null) {
                    b.toggle.toggle()
                    row.action(b.toggle.isChecked)
                } else {
                    if (row.live == null) dialog.dismiss()
                    row.action(true)
                }
            }
        }
        dialog.setContentView(NestedScrollView(activity).apply {
            addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
        return { live.forEach { it() } }
    }
}
