package com.emberdeck.emu.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ListView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.emberdeck.emu.achievements.Achievement
import com.emberdeck.emu.achievements.RetroAchievements
import com.emberdeck.emu.databinding.ItemAchievementBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Cards that slide in at the top of a game, one after the other. */
class AchievementPopups(private val activity: AppCompatActivity, private val parent: ViewGroup, private val menu: View) {
    private val oneAtATime = Mutex()

    fun show(title: String, text: String, picture: String) {
        activity.lifecycleScope.launch {
            val image = RetroAchievements.picture(picture)
            oneAtATime.withLock {
                while (menu.isShown) delay(200) // it would cover the menu's buttons
                val dp = activity.resources.displayMetrics.density
                val card = ItemAchievementBinding.inflate(activity.layoutInflater, parent, false)
                card.root.setBackgroundResource(com.emberdeck.emu.R.drawable.bg_achievement)
                card.root.elevation = 8 * dp
                card.tvTitle.text = title
                card.tvText.text = text
                card.ivPicture.setImageBitmap(image)
                card.ivPicture.visibility = if (image == null) View.GONE else View.VISIBLE
                val width = minOf(parent.width - (24 * dp).toInt(), (420 * dp).toInt())
                parent.addView(card.root, FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                    topMargin = (52 * dp).toInt()
                })
                try {
                    card.root.translationY = -160 * dp
                    card.root.animate().translationY(0f).setDuration(260).start()
                    delay(4200)
                    card.root.animate().translationY(-160 * dp).setDuration(220).start()
                    delay(240)
                } finally {
                    parent.removeView(card.root)
                }
            }
        }
    }
}

object AchievementList {
    fun show(activity: AppCompatActivity, all: List<Achievement>) {
        val list = ListView(activity).apply {
            divider = null
            adapter = Rows(activity, all)
        }
        val earned = all.filter { it.earned }
        MaterialAlertDialogBuilder(activity)
            .setTitle("${earned.size} of ${all.size} earned • ${earned.sumOf { it.points }} of ${all.sumOf { it.points }} points")
            .setView(list)
            .setPositiveButton("Close", null)
            .show()
    }

    private class Rows(private val activity: AppCompatActivity, private val all: List<Achievement>) : BaseAdapter() {
        override fun getCount() = all.size
        override fun getItem(at: Int) = all[at]
        override fun getItemId(at: Int) = at.toLong()
        override fun isEnabled(at: Int) = false
        override fun getView(at: Int, old: View?, parent: ViewGroup): View {
            val row = old?.let(ItemAchievementBinding::bind) ?: ItemAchievementBinding.inflate(activity.layoutInflater, parent, false)
            val a = all[at]
            row.tvTitle.text = "${a.title} (${a.points})"
            row.tvText.text = if (a.progress.isEmpty() || a.earned) a.text else "${a.text}\n${a.progress}"
            row.root.alpha = if (a.earned) 1f else 0.6f
            row.ivPicture.setImageDrawable(null)
            row.ivPicture.tag = a.picture
            activity.lifecycleScope.launch {
                val image = RetroAchievements.picture(a.picture)
                if (row.ivPicture.tag == a.picture) row.ivPicture.setImageBitmap(image) // the row may show another by now
            }
            return row.root
        }
    }
}
