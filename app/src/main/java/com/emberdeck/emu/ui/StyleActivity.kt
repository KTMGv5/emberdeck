package com.emberdeck.emu.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.ViewCompat
import androidx.core.view.updateLayoutParams
import com.emberdeck.emu.R
import com.emberdeck.emu.core.EmuSettings
import com.emberdeck.emu.databinding.ActivityStyleBinding
import com.emberdeck.emu.databinding.ItemFilterBinding
import com.emberdeck.emu.databinding.ItemSheetRowBinding
import com.emberdeck.emu.library.RomLibrary
import com.emberdeck.emu.library.Screenshots
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.Skin
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Themes, button skins and app icons, with the touch controls shown both ways up. */
class StyleActivity : AppCompatActivity() {
    private lateinit var binding: ActivityStyleBinding
    private lateinit var settings: EmuSettings
    private lateinit var devices: List<VirtualControllerView>
    private lateinit var mineCard: ImageView
    private lateinit var mineRows: View
    private var console = ConsoleSystem.GBC

    override fun onCreate(savedInstanceState: Bundle?) {
        val look = AppLook.applyTo(this)
        super.onCreate(savedInstanceState)
        binding = ActivityStyleBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.keepClearOfBars()
        settings = EmuSettings(this)
        binding.btnDone.setOnClickListener { finish() }
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) placeSideways()

        devices = listOf(binding.upright, binding.sideways).map { frame ->
            VirtualControllerView(this).also {
                it.clipToOutline = true
                it.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, dp(12).toFloat())
                }
                frame.addView(it, FrameLayout.LayoutParams(-1, -1))
            }
        }
        val played = RomLibrary(this).getAllRoms().maxByOrNull { it.lastPlayedAt }?.system
        console = ConsoleSystem.fromId(savedInstanceState?.getString(CONSOLE)) ?: played ?: ConsoleSystem.GBC
        for (system in ConsoleSystem.available) binding.consoles.addView(Chip(this).apply {
            id = View.generateViewId()
            text = system.shortName
            isCheckable = true
            isCheckedIconVisible = false
            chipMinHeight = dp(30).toFloat()
            isChecked = system == console
            setOnClickListener {
                console = system
                showConsole()
            }
        })
        showSkin()
        showConsole()

        heading("App theme")
        choices(AppLook.entries, look, { it.label }, { themePicture(it) }) {
            settings.look = it.id
            if (it != look) recreate()
        }
        heading("Button skin")
        val skins = choices(Skin.available, settings.skin, { it.label }, { SkinPreview.render(this, it, settings.skinColors) }) {
            settings.skin = it
            showSkin()
        }
        mineCard = ItemFilterBinding.bind(skins.getChildAt(Skin.available.indexOf(Skin.CUSTOM))).picture
        mineRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(colors("Body") { settings.skinColors = it to settings.skinColors.second })
            addView(colors("Buttons") { settings.skinColors = settings.skinColors.first to it })
        }
        binding.list.addView(mineRows)
        markColors()
        mineRows.visibility = if (settings.skin == Skin.CUSTOM) View.VISIBLE else View.GONE
        ItemSheetRowBinding.inflate(layoutInflater, binding.list, true).apply {
            icon.setImageResource(R.drawable.ic_gamepad)
            icon.setColorFilter(lookColor(R.attr.gold))
            title.text = "Console body sideways"
            detail.text = "Goes all around the picture if the buttons fit beside it. Without it the picture is a little bigger."
            toggle.visibility = View.VISIBLE
            toggle.isChecked = settings.grips
            root.setOnClickListener {
                toggle.toggle()
                settings.grips = toggle.isChecked
                showSkin()
            }
        }
        heading("App icon")
        choices(AppIcon.entries, AppIcon.current(this), { it.label }, { iconPicture(it) }, square = true) { icon ->
            if (icon != AppIcon.current(this)) confirmIcon(icon)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(CONSOLE, console.id)
    }

    /** Preview on the left and choices on the right, as there is little height. */
    private fun placeSideways() {
        binding.columns.orientation = LinearLayout.HORIZONTAL
        binding.stage.updateLayoutParams<LinearLayout.LayoutParams> {
            width = LinearLayout.LayoutParams.WRAP_CONTENT
            height = LinearLayout.LayoutParams.MATCH_PARENT
        }
        binding.choices.updateLayoutParams<LinearLayout.LayoutParams> {
            width = 0
            height = LinearLayout.LayoutParams.MATCH_PARENT
        }
        binding.upright.visibility = View.GONE
        binding.beside.updateLayoutParams<LinearLayout.LayoutParams> { marginStart = 0 }
    }

    private fun showSkin() {
        for (view in devices) {
            view.skin = settings.skin
            view.customColors = settings.skinColors
            view.showGrips = settings.grips
        }
        if (::mineRows.isInitialized) mineRows.visibility = if (settings.skin == Skin.CUSTOM) View.VISIBLE else View.GONE
    }

    private fun showConsole() {
        val library = RomLibrary(this)
        val shot = library.getAllRoms().filter { it.system == console }.sortedByDescending { it.lastPlayedAt }
            .firstNotNullOfOrNull { Screenshots.load(library.screenshotFile(it.id)) }
        val twoScreens = console == ConsoleSystem.NDS || console == ConsoleSystem.N3DS
        for ((i, view) in devices.withIndex()) {
            view.configureForSystem(console)
            view.setPicture(console.pictureAspect, if (i == 0) dp(if (twoScreens) 10 else 14) else 0, 0, 0)
            view.demoPicture = shot ?: scene()
        }
    }

    /** A campfire at night, for consoles without a game that was played. */
    private fun scene(): Bitmap {
        val art = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        Canvas(art).apply {
            drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, 240f, intArrayOf(0xFF1B1140.toInt(), 0xFF7A2A5C.toInt(), 0xFFFF8A2B.toInt()), null, Shader.TileMode.CLAMP) })
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = 0xFF2A1238.toInt()
            drawCircle(60f, 300f, 130f, p)
            drawCircle(270f, 320f, 150f, p)
            p.color = 0xFF150C15.toInt()
            drawRect(0f, 200f, 320f, 240f, p)
        }
        AppCompatResources.getDrawable(this, R.drawable.ic_flame)?.apply {
            setBounds(116, 88, 204, 204)
            draw(Canvas(art))
        }
        return art
    }

    private fun heading(title: String) = binding.list.addView(TextView(this).apply {
        text = title
        textSize = 16f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(lookColor(R.attr.textPrimary))
        setPadding(dp(20), dp(16), dp(20), dp(8))
        ViewCompat.setAccessibilityHeading(this, true)
    })

    /** A row of pictures to pick one from. */
    private fun <T> choices(all: List<T>, now: T, name: (T) -> String, picture: (T) -> Bitmap, square: Boolean = false, pick: (T) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply { setPadding(dp(20), 0, dp(10), 0) }
        fun mark(chosen: T) = all.forEachIndexed { i, item ->
            val b = ItemFilterBinding.bind(row.getChildAt(i))
            val on = item == chosen
            b.card.isSelected = on
            b.card.strokeColor = lookColor(if (on) R.attr.ember else R.attr.outlineLine)
            b.card.strokeWidth = dp(if (on) 3 else 1)
            b.name.setTextColor(lookColor(if (on) R.attr.ember else R.attr.textSecondary))
        }
        for (item in all) ItemFilterBinding.inflate(layoutInflater, row, true).apply {
            this.name.text = name(item)
            card.contentDescription = name(item)
            if (square) {
                card.updateLayoutParams { width = dp(76); height = dp(76) }
                card.radius = dp(22).toFloat()
            }
            this.picture.setImageBitmap(picture(item))
            card.setOnClickListener {
                mark(item)
                pick(item)
            }
        }
        mark(now)
        val scroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        binding.list.addView(scroller)
        val chosen = row.getChildAt(all.indexOf(now))
        scroller.post { scroller.scrollTo(chosen.left - (scroller.width - chosen.width) / 2, 0) }
        return row
    }

    private fun colors(title: String, pick: (Int) -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(10), 0, 0)
        addView(TextView(context).apply {
            text = title
            textSize = 13f
            setTextColor(lookColor(R.attr.textSecondary))
        }, LinearLayout.LayoutParams(dp(58), -2))
        val dots = LinearLayout(context)
        for ((i, color) in Skin.COLORS.withIndex()) dots.addView(View(context).apply {
            tag = color
            contentDescription = "$title color ${COLOR_NAMES[i]}"
            setOnClickListener {
                pick(color)
                showSkin()
                markColors()
                mineCard.setImageBitmap(SkinPreview.render(this@StyleActivity, Skin.CUSTOM, settings.skinColors))
            }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(dots)
        })
    }

    private fun markColors() {
        val (body, buttons) = settings.skinColors
        for ((i, chosen) in listOf(body, buttons).withIndex()) {
            val dots = (((mineRows as ViewGroup).getChildAt(i) as ViewGroup).getChildAt(1) as ViewGroup).getChildAt(0) as ViewGroup
            for (n in 0 until dots.childCount) dots.getChildAt(n).let { dot ->
                val on = dot.tag == chosen
                dot.isSelected = on
                dot.background = InsetDrawable(GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dot.tag as Int)
                    setStroke(dp(if (on) 3 else 1), lookColor(if (on) R.attr.textPrimary else R.attr.outlineLine))
                }, dp(if (on) 4 else 7))
            }
        }
    }

    /** The home screen in small, in the theme's own colors. */
    private fun themePicture(look: AppLook): Bitmap {
        val themed = ContextThemeWrapper(this, look.style)
        fun color(attr: Int) = TypedValue().also { themed.theme.resolveAttribute(attr, it, true) }.data
        val art = Bitmap.createBitmap(dp(104), dp(78), Bitmap.Config.ARGB_8888)
        val u = art.width / 104f
        Canvas(art).apply {
            scale(u, u)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            fun box(x: Float, y: Float, w: Float, h: Float, r: Float, attr: Int) {
                p.color = color(attr)
                drawRoundRect(x, y, x + w, y + h, r, r, p)
            }
            drawColor(color(R.attr.bgDark))
            drawPaint(Paint().apply { shader = RadialGradient(8f, 0f, 90f, color(R.attr.emberGlow), 0, Shader.TileMode.CLAMP) })
            box(9f, 9f, 34f, 6f, 3f, R.attr.textPrimary)
            box(83f, 7f, 12f, 10f, 5f, R.attr.emberDim)
            box(9f, 22f, 40f, 47f, 7f, R.attr.surfaceDark)
            box(55f, 22f, 40f, 47f, 7f, R.attr.surfaceDark)
            box(9f, 22f, 40f, 30f, 7f, R.attr.surfaceHigh)
            box(55f, 22f, 40f, 30f, 7f, R.attr.surfaceHigh)
            box(14f, 57f, 24f, 4f, 2f, R.attr.textSecondary)
            box(60f, 57f, 20f, 4f, 2f, R.attr.gold)
            box(62f, 60f, 36f, 13f, 6.5f, R.attr.ember)
            box(70f, 65f, 20f, 3f, 1.5f, R.attr.onEmber)
        }
        return art
    }

    /** What a launcher shows is the middle two thirds of the icon. */
    private fun iconPicture(icon: AppIcon): Bitmap {
        val size = dp(76)
        val art = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val drawable = getDrawable(icon.picture) as? AdaptiveIconDrawable ?: return art
        for (layer in listOf(drawable.background, drawable.foreground)) {
            layer.setBounds(-size / 4, -size / 4, size + size / 4, size + size / 4)
            layer.draw(Canvas(art))
        }
        return art
    }

    private fun confirmIcon(icon: AppIcon) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Use the ${icon.label} icon?")
            .setMessage("Emberdeck closes when the icon changes. If it is gone from your home screen after that, add it again from the list of all apps.")
            .setPositiveButton("Change it") { _, _ -> icon.use(this) }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { recreate() }
            .show()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val CONSOLE = "console"
        val COLOR_NAMES = listOf("cream", "silver", "grey", "black", "red", "orange", "yellow", "green", "teal", "sky blue", "blue", "purple", "magenta", "pink", "brown")
    }
}
