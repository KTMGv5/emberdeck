package com.emberdeck.emu.ui

import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.emberdeck.emu.R
import com.emberdeck.emu.databinding.ItemSheetRowBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/** One line of an [ActionSheet]. With [on] it is a switch and the sheet stays open. */
class SheetRow(
    val icon: Int,
    val title: String,
    val detail: String = "",
    val on: Boolean? = null,
    val tint: Int = 0,
    val action: (Boolean) -> Unit
) {
    companion object {
        fun heading(title: String) = SheetRow(0, title) {}
    }
}

/** A list of choices that slides up from the bottom. */
object ActionSheet {
    fun show(activity: AppCompatActivity, title: String, rows: List<SheetRow>, note: String = "") {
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
            setTextColor(ContextCompat.getColor(activity, color))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(pad, (top * dp).toInt(), pad, (6 * dp).toInt())
        })
        text(title, 21f, R.color.text_primary, 0, true)
        if (note.isNotEmpty()) text(note, 13f, R.color.text_secondary, 0, false)
        for (row in rows) {
            if (row.icon == 0) {
                text(row.title, 13f, R.color.ember, 12, true)
                continue
            }
            val b = ItemSheetRowBinding.inflate(activity.layoutInflater, list, true)
            b.icon.setImageResource(row.icon)
            b.icon.imageTintList = ColorStateList.valueOf(if (row.tint != 0) row.tint else ContextCompat.getColor(activity, R.color.gold))
            b.title.text = row.title
            b.detail.text = row.detail
            b.detail.visibility = if (row.detail.isEmpty()) View.GONE else View.VISIBLE
            if (row.on != null) {
                b.toggle.visibility = View.VISIBLE
                b.toggle.isChecked = row.on
            }
            b.root.setOnClickListener {
                if (row.on != null) {
                    b.toggle.toggle()
                    row.action(b.toggle.isChecked)
                } else {
                    dialog.dismiss()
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
    }
}
