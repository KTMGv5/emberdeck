package com.emberdeck.emu.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.emberdeck.emu.BuildConfig
import com.emberdeck.emu.R
import com.emberdeck.emu.core.EmuSettings
import com.emberdeck.emu.databinding.ActivityWelcomeBinding
import com.emberdeck.emu.databinding.PageWelcomeBinding
import com.emberdeck.emu.library.GameFolder
import com.emberdeck.emu.model.ConsoleSystem
import kotlinx.coroutines.launch

/** The tutorial shown on the first start, and from the Add games menu after that. */
class WelcomeActivity : AppCompatActivity() {
    private lateinit var binding: ActivityWelcomeBinding
    private lateinit var folder: GameFolder

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) useFolder(this, folder, uri) { binding.pager.adapter?.notifyItemChanged(FOLDER_PAGE) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLook.applyTo(this)
        super.onCreate(savedInstanceState)
        binding = ActivityWelcomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.keepClearOfBars()
        folder = GameFolder(this)

        binding.pager.adapter = Pages()
        binding.pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                // The first call comes in the middle of a layout, when new views are not measured
                binding.dots.post { showProgress(position) }
            }
        })
        binding.btnSkip.setOnClickListener { finishTutorial() }
        binding.btnNext.setOnClickListener {
            if (binding.pager.currentItem == PAGES - 1) finishTutorial() else binding.pager.currentItem++
        }
        onBackPressedDispatcher.addCallback(this) {
            if (binding.pager.currentItem > 0) binding.pager.currentItem-- else finishTutorial()
        }
    }

    private fun finishTutorial() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(SEEN, true).apply()
        finish()
    }

    private fun showProgress(page: Int) {
        val last = page == PAGES - 1
        binding.btnNext.text = if (last) "Play" else "Next"
        binding.btnSkip.visibility = if (last) View.INVISIBLE else View.VISIBLE
        binding.dots.removeAllViews()
        repeat(PAGES) { i ->
            binding.dots.addView(View(this).apply {
                background = pill(if (i == page) R.attr.ember else R.attr.surfaceDark)
            }, LinearLayout.LayoutParams(dp(if (i == page) 22 else 8), dp(8)).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
    }

    private inner class Pages : RecyclerView.Adapter<PageHolder>() {
        override fun getItemCount() = PAGES
        override fun getItemViewType(position: Int) = position
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            PageHolder(PageWelcomeBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: PageHolder, position: Int) = bind(holder.b, position)
    }

    private class PageHolder(val b: PageWelcomeBinding) : RecyclerView.ViewHolder(b.root)

    private fun bind(b: PageWelcomeBinding, page: Int) {
        b.art.removeAllViews()
        b.btnPage.visibility = View.GONE
        when (page) {
            0 -> {
                b.tvPageTitle.text = "Welcome to ${getString(R.string.app_name)}"
                b.tvPageBody.text = "Your handheld and console games in one place.\n\n" +
                    "No games are included, so bring your own. Setting up takes about a minute."
                b.art.addView(ImageView(this).apply {
                    setImageResource(R.drawable.ic_launcher_foreground)
                }, centered(dp(300), dp(300)))
            }
            FOLDER_PAGE -> {
                b.tvPageTitle.text = "Pick a games folder"
                b.tvPageBody.text = if (folder.isSet) {
                    "Using ${folder.label}. The console folders are ready.\n\nCopy your games into them. " +
                        "They show up when you come back to the app, from folders inside those folders too."
                } else {
                    "Make a new folder, like “Emberdeck”, and allow access to it. A folder for each console is " +
                        "made inside.\n\nCopy your games into those folders and they show up here by themselves."
                }
                b.btnPage.visibility = View.VISIBLE
                b.btnPage.text = if (folder.isSet) "Change folder" else "Choose folder"
                b.btnPage.setOnClickListener { pickFolder.launch(START_FOLDER) }
                b.art.addView(folderPicture(), centered(dp(270), FrameLayout.LayoutParams.WRAP_CONTENT))
            }
            2 -> {
                b.tvPageTitle.text = "Controls for each console"
                b.tvPageBody.text = "The buttons on screen change to match the game. Hold the phone upright or " +
                    "sideways, or connect a Bluetooth controller.\n\nOn ${if (BuildConfig.HAS_3DS_AND_WII) "DS, 3DS and Wii" else "DS"} you can also touch the picture."
                b.art.addView(controllerPicture(), FrameLayout.LayoutParams(-1, -1))
            }
            else -> {
                b.tvPageTitle.text = "Good to know"
                b.tvPageBody.text = "Save inside the game too, as you would on the real console. " +
                    "Those saves work with every core.\n\nYou can see this again in the settings."
                b.art.addView(tips(), centered(dp(320), FrameLayout.LayoutParams.WRAP_CONTENT))
            }
        }
    }

    private fun folderPicture() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = card()
        setPadding(dp(18), dp(12), dp(18), dp(12))
        addView(row(R.drawable.ic_folder, if (folder.isSet) folder.label else "Emberdeck", R.attr.ember, 0))
        for (system in ConsoleSystem.available) {
            val row = row(R.drawable.ic_folder, system.shortName, 0, dp(24))
            (row.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(system.accentColorHex.toInt())
            if (folder.isSet) (row.getChildAt(1) as TextView).append("  ✓")
            addView(row)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun controllerPicture() = object : FrameLayout(this) {
        // Only a picture: swipes have to reach the pager
        override fun onInterceptTouchEvent(ev: MotionEvent) = true
    }.apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(VirtualControllerView(context).apply { 
            val settings = EmuSettings(context)
            skin = settings.skin
            customColors = settings.skinColors
            configureForSystem(ConsoleSystem.GBA)
        }, FrameLayout.LayoutParams(-1, -1))
    }

    private fun tips() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = card()
        setPadding(dp(18), dp(12), dp(18), dp(12))
        addView(row(R.drawable.ic_menu, "Save states, screen filters and options", R.attr.ember, 0))
        addView(row(R.drawable.ic_fast_forward, "Fast forward", R.attr.ember, 0))
        addView(row(R.drawable.ic_rewind, "Hold to rewind, on the smaller consoles", R.attr.ember, 0))
        addView(row(0, "Hold a game's cover for more choices", R.attr.ember, 0))
    }

    private fun row(icon: Int, label: String, tint: Int, indent: Int) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(indent, dp(5), 0, dp(5))
        addView(ImageView(context).apply {
            if (icon != 0) setImageResource(icon) else setImageDrawable(card().apply { cornerRadius = dp(5).toFloat(); setColor(-1) })
            if (tint != 0) imageTintList = ColorStateList.valueOf(context.lookColor(tint))
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        addView(TextView(context).apply {
            text = label
            textSize = 15f
            setTextColor(context.lookColor(R.attr.textPrimary))
            setPadding(dp(12), 0, 0, 0)
        })
    }

    private fun card() = GradientDrawable().apply {
        cornerRadius = dp(18).toFloat()
        setColor(lookColor(R.attr.surfaceDark))
    }

    private fun pill(color: Int) = card().apply { setColor(lookColor(color)) }
    private fun centered(w: Int, h: Int) = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS = "welcome"
        private const val SEEN = "seen"
        private const val PAGES = 4
        private const val FOLDER_PAGE = 1

        /** Where Android's folder picker opens. */
        val START_FOLDER: Uri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3A")

        fun wasSeen(context: Context) = context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(SEEN, false)

        fun useFolder(activity: AppCompatActivity, folder: GameFolder, picked: Uri, done: () -> Unit) {
            activity.lifecycleScope.launch {
                runCatching { folder.use(picked) }.onSuccess { done() }.onFailure {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("That folder can't be used")
                        .setMessage("${it.message ?: "Android didn't allow it."}\n\nTry a new folder in your phone's own storage.")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }
}
