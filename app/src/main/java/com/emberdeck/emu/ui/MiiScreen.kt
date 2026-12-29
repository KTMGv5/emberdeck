package com.emberdeck.emu.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.emberdeck.emu.R
import com.emberdeck.emu.core.CoreManager
import com.emberdeck.emu.model.Mii
import com.emberdeck.emu.model.MiiList
import com.emberdeck.emu.model.MiiRequest
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.IOException

/** The player's Miis, opened from the settings. */
class MiiActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        AppLook.applyTo(this)
        super.onCreate(savedInstanceState)
        setContentView(MiiScreen(this, this, MiiList(CoreManager(this).savesDir), null, onLeave = ::finish, onChosen = {}).view)
    }
}

/**
 * All Miis, to look after them or, with a [request] of a game, to pick one for it. [context] is what
 * the views are made with, for the colors of the app.
 */
class MiiScreen(
    private val activity: AppCompatActivity,
    private val context: Context,
    private val list: MiiList,
    private val request: MiiRequest?,
    private val onLeave: () -> Unit,
    private val onChosen: (Mii) -> Unit
) {
    private var miis: List<Pair<Int, Mii>> = emptyList()
    private val note = context.label("", 14f, R.attr.textSecondary)
    private val grid = RecyclerView(context)

    val view: View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_home)
        keepClearOfBars()
        isFocusableInTouchMode = true
        val title = when {
            request == null -> "Miis"
            request.title.isEmpty() -> "Choose a Mii"
            else -> request.title
        }
        val leave = when {
            request == null -> "Done"
            request.canCancel -> "Cancel"
            else -> "Menu"
        }
        addView(context.header(title, leave, onLeave))
        addView(note, LinearLayout.LayoutParams(-1, -2).apply { setMargins(context.dp(20), 0, context.dp(20), context.dp(8)) })
        addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun refresh() {
        val all = list.all().toList()
        miis = if (request == null) all else all.filter { (slot, mii) -> request.takes(slot) && mii.isValid }
        note.text = when {
            request == null && miis.isEmpty() -> "Make a Mii of yourself, your family or anyone else. 3DS games that use Miis can then have them."
            request == null -> "Tap one to change it. They're in your save backups too."
            miis.isEmpty() -> "The game wants a Mii. Make one, or play with a ready-made one."
            else -> "The game wants a Mii. Hold one to change it."
        }
        @Suppress("NotifyDataSetChanged")
        tiles.notifyDataSetChanged()
    }

    private fun make() {
        if (list.all().size >= MiiList.PLACES) return toast("There's room for ${MiiList.PLACES} Miis. Delete one first.")
        MiiEditor(activity, Mii.plain().apply { name = "" }, new = true) { made -> save(made, null) }.show()
    }

    private fun save(mii: Mii, slot: Int?): Boolean {
        val saved = try {
            list.put(mii, slot) != null
        } catch (e: IOException) {
            false
        }
        if (!saved) toast("Couldn't save the Mii")
        refresh()
        return saved
    }

    private fun change(slot: Int, mii: Mii) = ActionSheet.show(activity, mii.name, listOf(
        SheetRow(R.drawable.ic_edit, "Change") { MiiEditor(activity, mii, new = false) { save(it, slot) }.show() },
        SheetRow(R.drawable.ic_plus, "Make a copy") { save(mii, null) },
        SheetRow(R.drawable.ic_delete, "Delete") {
            MaterialAlertDialogBuilder(activity)
                .setTitle("Delete ${mii.name}?")
                .setMessage("Games that already use this Mii may keep their own copy.")
                .setPositiveButton("Delete") { _, _ ->
                    try {
                        list.remove(slot)
                    } catch (e: IOException) {
                        toast("Couldn't delete the Mii")
                    }
                    refresh()
                }
                .setNegativeButton("Keep", null)
                .show()
        }
    ))

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private class Tile(val box: FrameLayout, val face: MiiView, val plus: ImageView, val name: TextView, root: View) : RecyclerView.ViewHolder(root)

    private val tiles = object : RecyclerView.Adapter<Tile>() {
        /** Without a Mii of their own, a player can still go on. */
        private val spare get() = request != null && miis.isEmpty()
        override fun getItemCount() = 1 + if (spare) 1 else miis.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Tile {
            val face = MiiView(context, body = true)
            val plus = ImageView(context).apply {
                setImageResource(R.drawable.ic_plus)
                setColorFilter(context.lookColor(R.attr.ember))
            }
            val box = FrameLayout(context).apply {
                addView(face, FrameLayout.LayoutParams(-1, -1))
                addView(plus, FrameLayout.LayoutParams(context.dp(34), context.dp(34), Gravity.CENTER))
                setPadding(context.dp(6), context.dp(8), context.dp(6), context.dp(8))
            }
            val name = context.label("", 14f, R.attr.textPrimary).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            }
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                context.makeTappable(this)
                addView(box, LinearLayout.LayoutParams(-1, context.dp(136)))
                addView(name, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(context.dp(5), context.dp(5), context.dp(5), context.dp(5)) }
            }
            return Tile(box, face, plus, name, root)
        }

        override fun onBindViewHolder(tile: Tile, position: Int) {
            tile.plus.visibility = if (position == 0) View.VISIBLE else View.GONE
            tile.face.visibility = if (position == 0) View.INVISIBLE else View.VISIBLE
            tile.itemView.setOnLongClickListener(null)
            tile.itemView.isLongClickable = false
            if (position == 0) {
                tile.name.text = "New Mii"
                tile.itemView.setOnClickListener { make() }
                return
            }
            if (spare) {
                val guest = Mii.plain().apply { name = "Guest"; id = GUEST_ID }
                tile.face.show(guest)
                tile.name.text = guest.name
                tile.itemView.setOnClickListener { onChosen(guest) }
                return
            }
            val (slot, mii) = miis[position - 1]
            tile.face.show(mii)
            tile.name.text = mii.name
            tile.itemView.setOnClickListener { if (request == null) change(slot, mii) else onChosen(mii) }
            if (request != null) tile.itemView.setOnLongClickListener { change(slot, mii); true }
        }
    }

    init {
        grid.layoutManager = fittingColumns(grid, 112)
        grid.clipToPadding = false
        grid.setPadding(context.dp(14), 0, context.dp(14), context.dp(20))
        grid.adapter = tiles
        refresh()
        request?.let { game -> miis.indexOfFirst { it.first == game.start }.takeIf { it > 0 }?.let { grid.scrollToPosition(it + 1) } }
    }

    companion object {
        /** Any will do, but games take 0 for nobody. */
        private const val GUEST_ID = 0x98391EE4.toInt()

        /** Shows a screen over the running game. Back does what the button at the top does. */
        fun dialog(activity: AppCompatActivity, screen: (Context) -> MiiScreen): Dialog = fullScreen(activity).apply {
            val content = screen(context)
            setContentView(content.view)
            onBack { content.onLeave() }
            show()
        }

        fun fullScreen(activity: AppCompatActivity) = Dialog(activity, R.style.Theme_Emberdeck).apply {
            context.theme.applyStyle(AppLook.current(activity).style, true)
            setCanceledOnTouchOutside(false)
            window?.let {
                it.setLayout(-1, -1)
                WindowCompat.setDecorFitsSystemWindows(it, false)
            }
        }
    }
}

/** Instead of closing the dialog. */
internal fun Dialog.onBack(action: () -> Unit) {
    setCancelable(false)
    setOnKeyListener { _, key, event ->
        val back = key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_BUTTON_B || key == KeyEvent.KEYCODE_ESCAPE
        if (back && event.action == KeyEvent.ACTION_UP && !event.isCanceled) action()
        back
    }
}

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

internal fun Context.label(content: String, size: Float, color: Int) = TextView(this).apply {
    text = content
    textSize = size
    setTextColor(lookColor(color))
}

internal fun Context.header(title: String, button: String, onButton: () -> Unit) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    setPadding(dp(20), dp(10), dp(20), dp(6))
    addView(label(title, 24f, R.attr.textPrimary).apply {
        setTypeface(typeface, Typeface.BOLD)
        maxLines = 2
    }, LinearLayout.LayoutParams(0, -2, 1f))
    addView(MaterialButton(context).apply {
        text = button
        setOnClickListener { onButton() }
    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
}

internal fun Context.makeTappable(view: View) {
    view.background = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setColor(lookColor(R.attr.surfaceDark))
        setStroke(dp(1), lookColor(R.attr.outlineLine))
    }
    view.clipToOutline = true
    val ripple = TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }
    view.foreground = getDrawable(ripple.resourceId)
    view.isClickable = true
    view.isFocusable = true
}

/** As many columns of at least [width] dp as there is room for, also after turning the phone. */
internal fun fittingColumns(grid: RecyclerView, width: Int, wide: (Int) -> Boolean = { false }) = GridLayoutManager(grid.context, 3).also { manager ->
    manager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
        override fun getSpanSize(position: Int) = if (wide(position)) manager.spanCount else 1
    }
    grid.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
        val columns = ((right - left - grid.paddingLeft - grid.paddingRight) / grid.context.dp(width)).coerceAtLeast(2)
        if (columns != manager.spanCount) grid.post { manager.spanCount = columns }
    }
}
