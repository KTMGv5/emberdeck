package com.emberdeck.emu.ui

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.RecyclerView
import com.emberdeck.emu.R
import com.emberdeck.emu.model.Mii
import com.emberdeck.emu.model.MiiArt
import com.emberdeck.emu.model.MiiPart
import com.emberdeck.emu.model.MiiPart.*
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider

/** Makes or changes a Mii. [onSave] says whether it could be saved, as the editor stays open otherwise. */
class MiiEditor(private val activity: AppCompatActivity, start: Mii, private val new: Boolean, private val onSave: (Mii) -> Boolean) {
    /** A page of the editor: a part with its colors, what else can be set, and the kinds to choose from. */
    private enum class Page(val title: String, val kinds: MiiPart?, val color: MiiPart? = null, val colors: List<Int> = emptyList(), val sliders: Map<String, MiiPart> = emptyMap()) {
        PERSON("Person", null),
        FACE("Face", MiiPart.FACE, SKIN, MiiArt.SKINS),
        HAIR("Hair", MiiPart.HAIR, HAIR_COLOR, MiiArt.HAIRS),
        BROWS("Brows", BROW, BROW_COLOR, MiiArt.HAIRS, mapOf("Up and down" to BROW_Y, "Apart" to BROW_X, "Size" to BROW_SIZE, "Turn" to BROW_TURN, "Stretch" to BROW_STRETCH)),
        EYES("Eyes", EYE, EYE_COLOR, MiiArt.EYES, mapOf("Up and down" to EYE_Y, "Apart" to EYE_X, "Size" to EYE_SIZE, "Turn" to EYE_TURN, "Stretch" to EYE_STRETCH)),
        NOSE("Nose", MiiPart.NOSE, sliders = mapOf("Up and down" to NOSE_Y, "Size" to NOSE_SIZE)),
        MOUTH("Mouth", MiiPart.MOUTH, MOUTH_COLOR, MiiArt.MOUTHS, mapOf("Up and down" to MOUTH_Y, "Size" to MOUTH_SIZE, "Stretch" to MOUTH_STRETCH)),
        MUSTACHE("Mustache", MiiPart.MUSTACHE, BEARD_COLOR, MiiArt.HAIRS, mapOf("Up and down" to MUSTACHE_Y, "Size" to MUSTACHE_SIZE)),
        BEARD("Beard", MiiPart.BEARD, BEARD_COLOR, MiiArt.HAIRS),
        GLASSES("Glasses", MiiPart.GLASSES, GLASSES_COLOR, MiiArt.GLASSES_COLORS, mapOf("Up and down" to GLASSES_Y, "Size" to GLASSES_SIZE)),
        LINES("Wrinkles", WRINKLES),
        MAKEUP("Makeup", MiiPart.MAKEUP),
        MOLE("Mole", MiiPart.MOLE, sliders = mapOf("Up and down" to MOLE_Y, "Left and right" to MOLE_X, "Size" to MOLE_SIZE)),
        BODY("Body", null, COLOR, MiiArt.SHIRTS, mapOf("Height" to HEIGHT, "Width" to WIDTH))
    }

    private val dialog = MiiScreen.fullScreen(activity)
    private val context = dialog.context
    private var mii = start.copy()
    private val before = start.bytes
    private var page = Page.PERSON

    private val picture = MiiView(context, body = true)
    private val header = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val grid = RecyclerView(context)
    private val root = LinearLayout(context)
    private val stage = LinearLayout(context)
    private val choices = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun show() {
        stage.gravity = Gravity.CENTER
        stage.addView(picture)
        stage.addView(tool(R.drawable.ic_dice, "Somebody random") { surprise() })

        val chips = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            isSingleLine = true
        }
        for (each in Page.entries) chips.addView(Chip(context).apply {
            id = View.generateViewId()
            text = each.title
            isCheckable = true
            isCheckedIconVisible = false
            isChecked = each == page
            setOnClickListener {
                page = each
                showPage()
            }
        })
        choices.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(context.dp(16), 0, context.dp(16), 0)
            addView(chips)
        })
        grid.layoutManager = fittingColumns(grid, 76) { it == 0 }
        grid.adapter = kinds
        grid.itemAnimator = null // or the pictures blink
        grid.clipToPadding = false
        grid.setPadding(context.dp(14), 0, context.dp(14), context.dp(20))
        choices.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))

        val columns = LinearLayout(context).apply {
            addView(stage)
            addView(choices)
        }
        fun arrange() {
            val upright = context.resources.displayMetrics.run { heightPixels > widthPixels }
            columns.orientation = if (upright) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            stage.orientation = if (upright) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            stage.layoutParams = if (upright) LinearLayout.LayoutParams(-1, context.dp(220)) else LinearLayout.LayoutParams(0, -1, 2f)
            choices.layoutParams = if (upright) LinearLayout.LayoutParams(-1, 0, 1f) else LinearLayout.LayoutParams(0, -1, 3f)
            picture.layoutParams = if (upright) LinearLayout.LayoutParams(context.dp(150), -1) else LinearLayout.LayoutParams(-1, 0, 1f)
        }
        arrange()
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundResource(R.drawable.bg_home)
        root.isFocusableInTouchMode = true // or the name has the keyboard open from the start
        root.keepClearOfBars()
        root.addView(context.header(if (new) "New Mii" else "Change Mii", "Save", ::save))
        root.addView(columns, LinearLayout.LayoutParams(-1, 0, 1f))
        // Neither of the screens this is shown on starts over when the phone is turned
        root.addView(object : View(context) {
            override fun onConfigurationChanged(newConfig: Configuration) = arrange()
        }, 0, 0)

        dialog.setContentView(root)
        dialog.onBack(::leave)
        refresh()
        showPage()
        dialog.show()
        root.requestFocus()
    }

    private fun tool(icon: Int, name: String, action: () -> Unit) =
        MaterialButton(context, null, com.google.android.material.R.attr.materialIconButtonFilledTonalStyle).apply {
            setIconResource(icon)
            contentDescription = name
            tooltipText = name
            setOnClickListener { action() }
        }

    private fun refresh() = picture.show(mii)

    /** Everything but the name and birthday. */
    private fun surprise() {
        val other = Mii.random()
        for (part in MiiPart.entries) if (part != MONTH && part != DAY) mii[part] = other[part]
        refresh()
        showPage()
    }

    private fun save() {
        if (mii.name.isBlank()) {
            page = Page.PERSON
            ((choices.getChildAt(0) as ViewGroup).getChildAt(0) as ChipGroup).run { check(getChildAt(0).id) }
            showPage()
            MaterialAlertDialogBuilder(activity).setTitle("Who is it?").setMessage("Give your Mii a name first.").setPositiveButton("OK", null).show()
            return
        }
        if (onSave(mii)) dialog.dismiss()
    }

    private fun leave() {
        if (mii.bytes.contentEquals(before)) return dialog.dismiss()
        MaterialAlertDialogBuilder(activity)
            .setTitle(if (new) "Leave without saving?" else "Leave without saving the changes?")
            .setPositiveButton("Leave") { _, _ -> dialog.dismiss() }
            .setNegativeButton("Stay", null)
            .show()
    }

    private fun showPage() {
        header.removeAllViews()
        page.color?.let { header.addView(swatches(it, page.colors)) }
        when (page) {
            Page.PERSON -> person()
            Page.HAIR -> header.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Mirror the hair"
                setOnClickListener { change(HAIR_FLIP, 1 - mii[HAIR_FLIP]); kinds.notifyDataSetChanged() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(6) })
            else -> {}
        }
        for ((name, part) in page.sliders) header.addView(slider(name, part))
        // The shapes are our own, see MiiArt
        if (page.kinds != null) header.addView(context.label("Games have their own shapes, so these can look different there.", 13f, R.attr.textSecondary).apply {
            setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
        })
        kinds.notifyDataSetChanged()
        grid.scrollToPosition(0)
    }

    private fun change(part: MiiPart, value: Int) {
        mii[part] = value
        refresh()
    }

    private fun person() {
        header.addView(field("Name", mii.name, "Up to ${Mii.NAME_LENGTH} letters") { mii.name = it })
        header.addView(field("Made by", mii.author, "Your name, if you like") { mii.author = it })
        header.addView(ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            for ((value, name) in listOf("Boy", "Girl").withIndex()) addView(Chip(context).apply {
                id = View.generateViewId()
                text = name
                isCheckable = true
                isChecked = mii[GIRL] == value
                setOnClickListener {
                    if (mii[GIRL] == value) return@setOnClickListener
                    // An untouched face changes to the other plain one
                    val plain = Mii.plain(girl = value == 0)
                    val untouched = MiiPart.entries.all { mii[it] == plain[it] }
                    if (untouched) Mii.plain(girl = value == 1).let { other -> for (part in MiiPart.entries) mii[part] = other[part] }
                    change(GIRL, value)
                }
            })
            setPadding(context.dp(6), context.dp(4), 0, 0)
        })
        header.addView(slider("Birthday: month", MONTH) { if (it == 0) "–" else "$it" })
        header.addView(slider("Birthday: day", DAY) { if (it == 0) "–" else "$it" })
    }

    private fun field(name: String, value: String, hint: String, onChange: (String) -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(6), 0, context.dp(6), 0)
        addView(context.label(name, 14f, R.attr.textSecondary), LinearLayout.LayoutParams(context.dp(LABEL), -2))
        addView(EditText(context).apply {
            setText(value)
            this.hint = hint
            contentDescription = name
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf(android.text.InputFilter { text, from, to, _, _, _ ->
                val typed = text.subSequence(from, to).toString()
                if (typed.any { it.isSurrogate() }) typed.filterNot { it.isSurrogate() } else null
            }, android.text.InputFilter.LengthFilter(Mii.NAME_LENGTH))
            doAfterTextChanged { onChange(it.toString().trim()) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun slider(name: String, part: MiiPart, show: ((Int) -> String)? = null) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(6), 0, context.dp(6), 0)
        val label = context.label("", 14f, R.attr.textSecondary)
        fun describe(value: Int) { label.text = if (show == null) name else "$name ${show(value)}" }
        describe(mii[part])
        addView(label, LinearLayout.LayoutParams(context.dp(LABEL), -2))
        addView(Slider(context).apply {
            valueFrom = part.min.toFloat()
            valueTo = part.max.toFloat()
            stepSize = 1f
            isTickVisible = false
            value = mii[part].coerceIn(part.min, part.max).toFloat()
            contentDescription = name
            if (show != null) setLabelFormatter { show(it.toInt()) } else labelBehavior = com.google.android.material.slider.LabelFormatter.LABEL_GONE
            addOnChangeListener { _, value, byHand ->
                if (byHand) change(part, value.toInt())
                describe(value.toInt())
            }
        }, LinearLayout.LayoutParams(0, context.dp(44), 1f))
    }

    private fun swatches(part: MiiPart, colors: List<Int>) = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        val row = LinearLayout(context)
        fun mark() = colors.indices.forEach { i ->
            (row.getChildAt(i).background as GradientDrawable).setStroke(context.dp(if (mii[part] == i) 3 else 1), context.lookColor(if (mii[part] == i) R.attr.ember else R.attr.outlineLine))
            row.getChildAt(i).isSelected = mii[part] == i
        }
        for ((i, color) in colors.withIndex()) row.addView(View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
            foreground = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, background)
            contentDescription = "Color ${i + 1} of ${colors.size}"
            isFocusable = true
            setOnClickListener {
                change(part, i)
                mark()
                kinds.notifyItemRangeChanged(1, kinds.itemCount - 1)
            }
        }, LinearLayout.LayoutParams(context.dp(40), context.dp(40)).apply { setMargins(context.dp(6), context.dp(8), context.dp(4), context.dp(8)) })
        mark()
        addView(row)
    }

    private class Cell(root: View, val face: MiiView?) : RecyclerView.ViewHolder(root)

    /** The page's settings, and below them the Mii with each kind of the part. */
    private val kinds = object : RecyclerView.Adapter<Cell>() {
        override fun getItemCount() = 1 + (page.kinds?.run { max - min + 1 } ?: 0)
        override fun getItemViewType(position: Int) = if (position == 0) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Cell {
            if (viewType == 0) {
                (header.parent as? ViewGroup)?.removeView(header)
                header.layoutParams = RecyclerView.LayoutParams(-1, -2)
                return Cell(header, null)
            }
            val face = MiiView(context, body = false)
            val root = FrameLayout(context).apply {
                context.makeTappable(this)
                setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
                addView(face, FrameLayout.LayoutParams(-1, -1))
                layoutParams = RecyclerView.LayoutParams(-1, context.dp(76)).apply { setMargins(context.dp(4), context.dp(4), context.dp(4), context.dp(4)) }
            }
            return Cell(root, face)
        }

        override fun onBindViewHolder(cell: Cell, position: Int) {
            val part = page.kinds ?: return
            val face = cell.face ?: return
            val kind = part.min + position - 1
            face.show(mii.copy().also { it[part] = kind })
            cell.itemView.isSelected = mii[part] == kind
            cell.itemView.background = GradientDrawable().apply {
                cornerRadius = context.dp(12).toFloat()
                setColor(context.lookColor(R.attr.surfaceDark))
                setStroke(context.dp(if (mii[part] == kind) 3 else 1), context.lookColor(if (mii[part] == kind) R.attr.ember else R.attr.outlineLine))
            }
            cell.itemView.contentDescription = "${page.title} ${position} of ${itemCount - 1}"
            cell.itemView.setOnClickListener {
                val old = mii[part] - part.min + 1
                change(part, kind)
                notifyItemChanged(old)
                notifyItemChanged(position)
            }
        }
    }

    private companion object {
        const val LABEL = 116
    }
}
