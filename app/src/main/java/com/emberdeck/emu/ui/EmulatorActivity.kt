package com.emberdeck.emu.ui

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.format.DateUtils
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.children
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.google.android.material.chip.Chip
import com.emberdeck.emu.R
import com.emberdeck.emu.achievements.Achievement
import com.emberdeck.emu.achievements.RetroAchievements
import com.emberdeck.emu.cheats.CheatCodes
import com.emberdeck.emu.cheats.GameCheats
import com.emberdeck.emu.core.CoreManager
import com.emberdeck.emu.core.EmuSettings
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.core.ThreeDsSaves
import com.emberdeck.emu.databinding.ActivityEmulatorBinding
import com.emberdeck.emu.databinding.ItemFilterBinding
import com.emberdeck.emu.databinding.ItemStateSlotBinding
import com.emberdeck.emu.databinding.ItemTileBinding
import com.emberdeck.emu.library.LinkedFiles
import com.emberdeck.emu.library.RomLibrary
import com.emberdeck.emu.library.Screenshots
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.ScreenLayout
import com.emberdeck.emu.model.Skin
import com.emberdeck.emu.model.WiiController
import com.emberdeck.emu.netplay.LinkTransportManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

class EmulatorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEmulatorBinding
    private lateinit var coreManager: CoreManager
    private lateinit var linkManager: LinkTransportManager

    private lateinit var system: ConsoleSystem
    private lateinit var romPath: String
    private lateinit var romTitle: String
    private var matchName = ""
    private lateinit var corePath: String
    private lateinit var sramPath: String

    private var touchControlsVisible = true
    private var fastForward = false
    private var muted = false
    private lateinit var settings: EmuSettings
    private lateinit var library: RomLibrary
    private var romId = ""
    private var coreId = ""
    private var detectedWiiController = WiiController.NUNCHUK
    private var wiiController = WiiController.NUNCHUK
    private var gameStarted = false
    private var resumedAt = 0L
    private var cutout = Insets.NONE
    private var pictureAspect = 0f
    private var pictureScale = 1
    private val menuOpen get() = binding.pauseMenu.root.visibility == View.VISIBLE
    private var autoSaveJob: Job? = null
    private var followJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLook.applyTo(this)
        super.onCreate(savedInstanceState)
        binding = ActivityEmulatorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        enableImmersiveMode()

        coreManager = CoreManager(this)
        settings = EmuSettings(this)
        library = RomLibrary(this)
        romId = intent.getStringExtra(EXTRA_ROM_ID).orEmpty()
        system = ConsoleSystem.fromId(intent.getStringExtra(EXTRA_SYSTEM_ID)) ?: ConsoleSystem.GBA
        romPath = intent.getStringExtra(EXTRA_ROM_PATH).orEmpty()
        romTitle = intent.getStringExtra(EXTRA_ROM_TITLE).orEmpty()
        matchName = intent.getStringExtra(EXTRA_MATCH_NAME) ?: romTitle
        corePath = intent.getStringExtra(EXTRA_CORE_PATH).orEmpty()
        coreId = intent.getStringExtra(EXTRA_CORE_ID).orEmpty()

        val saveBaseName = File(romPath).nameWithoutExtension
        sramPath = File(coreManager.savesDir, "${system.id}_$saveBaseName.srm").absolutePath

        library.find(romId)?.address?.let { LinkedFiles.register(this, romPath, Uri.parse(it)) }

        if (romPath.isEmpty() || corePath.isEmpty()) {
            Toast.makeText(this, "Missing ROM or core path", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        linkManager = LinkTransportManager(this) { _, status ->
            runOnUiThread {
                binding.tvLinkBadge.visibility = View.VISIBLE
                binding.tvLinkBadge.text = status
            }
        }

        binding.glSurfaceView.touchPointerEnabled = system.hasTouchPointer
        if (system == ConsoleSystem.WII) {
            detectedWiiController = WiiController.detect(File(romPath).extension) { LinkedFiles.openStream(romPath) }
            // A saved choice only makes sense between Wii remotes, not for a GameCube disc
            wiiController = settings.getWiiController(romId)
                ?.takeIf { detectedWiiController != WiiController.GAMECUBE } ?: detectedWiiController
        }
        system.detailOption?.let { (key, _) ->
            NativeEmulator.nativeSetCoreOption(key, settings.getDetail(system).toString(), false)
        }
        // Frames around the picture would make it smaller
        if (system == ConsoleSystem.GBC) NativeEmulator.nativeSetCoreOption("mgba_sgb_borders", "OFF", false)
        if (system == ConsoleSystem.NDS) {
            // Original detail uses the software renderer, which is the most accurate
            val mode = if (settings.getDetail(system) == 1) "software" else "opengl"
            NativeEmulator.nativeSetCoreOption("melonds_render_mode", mode, false)
        }
        if (system == ConsoleSystem.N3DS) {
            ThreeDsSaves.sync(coreManager.savesDir, coreId)
            applyScreenLayout()
        }
        applyColors(live = false)
        NativeEmulator.rumbleListener = ::rumble
        applySkin()
        binding.virtualController.configureForSystem(system, wiiController)

        binding.glSurfaceView.onGameLoaded = { ok, err ->
            binding.loadingOverlay.visibility = View.GONE
            if (!ok) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Failed to Start ${system.shortName}")
                    .setMessage(err)
                    .setPositiveButton("Close") { _, _ -> finish() }
                    .setCancelable(false)
                    .show()
            } else {
                val coreName = NativeEmulator.nativeGetCoreName()
                gameStarted = true
                if (system == ConsoleSystem.WII) plugInWiiController()
                applyCheats()
                startAchievements()
                binding.pauseMenu.tvMenuMeta.text = "${system.displayName} • $coreName"
                if (!resumeAutoState()) {
                    Toast.makeText(this, "Running $romTitle ($coreName)", Toast.LENGTH_SHORT).show()
                }
                binding.glSurfaceView.withGame({ NativeEmulator.nativeCanRewind() }) { can ->
                    binding.btnRewind.visibility = if (can == true) View.VISIBLE else View.GONE
                }
            }
        }

        NativeEmulator.nativeSetShaderMode(settings.getShader(system))
        pictureScale = if (system.detailOption == null) 1 else settings.getDetail(system)
        NativeEmulator.nativeSetPictureScale(pictureScale)
        NativeEmulator.nativeSetAmbient(settings.ambientGlow)
        NativeEmulator.nativeSetMuted(false)
        binding.virtualController.hapticsEnabled = settings.haptics
        binding.virtualController.onScreenTouch = binding.glSurfaceView::stylus
        binding.root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) binding.root.post { placePicture() }
        }
        binding.quickBar.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ ->
            if (r - l != or - ol) binding.root.post { placePicture() } // the rewind button came or went
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            placePicture()
            insets
        }
        binding.tvLoading.text = "Starting $romTitle"
        setupQuickBar()
        setupPauseMenu()
        onBackPressedDispatcher.addCallback(this) {
            if (menuOpen) closeMenu() else openMenu()
        }

        binding.glSurfaceView.startEmulation(
            corePath = corePath,
            romPath = romPath,
            systemDir = coreManager.systemDir.absolutePath,
            saveDir = coreManager.savesDir.absolutePath,
            sramPath = sramPath,
            preferHwGl = system.defaultHwGl
        )
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
        resumedAt = SystemClock.elapsedRealtime()
        binding.glSurfaceView.onResume()
        autoSaveJob?.cancel()
        autoSaveJob = lifecycleScope.launch {
            while (isActive) {
                delay(15_000L)
                binding.glSurfaceView.saveSramAsync(sramPath)
            }
        }
        followJob?.cancel()
        followJob = lifecycleScope.launch {
            while (isActive) {
                delay(250L)
                followPicture()
            }
        }
    }

    override fun onPause() {
        followJob?.cancel()
        autoSaveJob?.cancel()
        autoSaveJob = null
        // Flush SRAM / unload BEFORE pausing the GLThread so saves actually hit disk
        if (isFinishing) {
            binding.glSurfaceView.stopEmulationSync(sramPath) { saveAutoState() }
        } else {
            binding.glSurfaceView.saveSramSync(sramPath) { saveAutoState() }
        }
        if (gameStarted && romId.isNotEmpty()) {
            library.recordSession(romId, (SystemClock.elapsedRealtime() - resumedAt) / 1000)
        }
        binding.glSurfaceView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        autoSaveJob?.cancel()
        if (::linkManager.isInitialized) linkManager.release()
        NativeEmulator.rumbleListener = null
        NativeEmulator.achievementRequestListener = null
        NativeEmulator.achievementEventListener = null
        binding.glSurfaceView.stopEmulationSync(sramPath)
        super.onDestroy()
    }

    private fun enableImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val ctrl = WindowCompat.getInsetsController(window, window.decorView)
        ctrl.hide(WindowInsetsCompat.Type.systemBars())
        ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    /* ---- Portrait / landscape ---- */

    /** Portrait: quick bar, then picture, then controls. Landscape: picture fills the height. */
    private fun placePicture() {
        val w = binding.root.width
        val h = binding.root.height
        if (w == 0 || h == 0) return
        val dp = resources.displayMetrics.density
        val portrait = h > w
        val barTop = (4 * dp).toInt() + if (portrait) cutout.top else 0

        val top = if (portrait) barTop + (48 * dp).toInt() else 0
        // With touch controls hidden the picture can use the whole screen
        if (pictureAspect == 0f) pictureAspect = system.pictureAspect
        val ctrl = binding.virtualController
        ctrl.setPicture(pictureAspect, top, cutout.left, cutout.right)
        placeQuickBar(barTop)
        val bottom = if (portrait && touchControlsVisible && ctrl.width == w) ctrl.frame.bottomInset else 0
        NativeEmulator.nativeSetPictureInsets(top, bottom)

        val side = ((if (portrait) 16 else 44) * dp).toInt()
        fitTiles(w - 2 * side)
        val edge = (14 * dp).toInt()
        binding.pauseMenu.menuContent.setPadding(side, edge + if (portrait) cutout.top else 0, side, edge)
        if (menuOpen) refreshSlots()
    }

    /** Over the picture, or beside it if the console body has room there. */
    private fun placeQuickBar(barTop: Int) {
        val bar = binding.quickBar
        val spot = if (touchControlsVisible) binding.virtualController.freeSpot(bar.width, bar.height) else null
        bar.translationX = if (spot == null) 0f else spot.x - binding.root.width / 2f
        val margin = spot?.y?.toInt() ?: barTop
        if ((bar.layoutParams as ViewGroup.MarginLayoutParams).topMargin != margin) {
            bar.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = margin }
        }
    }

    /** Games and screen layouts can change the picture's shape at any time, and the console body follows it. */
    private fun followPicture() {
        if (!gameStarted) return
        val (_, _, w, h) = NativeEmulator.nativeGetViewport()
        if (w <= 0 || h <= 0) return
        val now = w.toFloat() / h
        if (abs(now / pictureAspect - 1) < 0.01f) return
        pictureAspect = now
        placePicture()
    }

    private fun applySkin() {
        binding.virtualController.skin = settings.skin
        binding.virtualController.customColors = settings.skinColors
        binding.virtualController.showGrips = settings.grips
        if (gameStarted) placePicture()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Buttons move under the player's fingers, so let go of whatever was held
        binding.virtualController.releaseAll()
        if (system == ConsoleSystem.N3DS) applyScreenLayout()
    }

    private val isPortrait get() = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    /** Portrait and landscape each remember their own arrangement. */
    private fun applyScreenLayout() {
        val layout = settings.getScreenLayout(isPortrait)
        NativeEmulator.nativeSetCoreOption(ScreenLayout.OPTION, layout.optionValue(coreId), true)
        val chips = binding.pauseMenu.chipLayout
        for (i in 0 until chips.childCount) (chips.getChildAt(i) as Chip).let { it.isChecked = it.tag == layout }
    }

    private fun applyColors(live: Boolean) {
        for ((key, value) in system.colorOptions(settings.getRealColors(system))) {
            NativeEmulator.nativeSetCoreOption(key, value, live)
        }
    }

    private val vibrator by lazy { getSystemService(Vibrator::class.java) }

    /** Ends by itself unless the game keeps asking, so a paused game never leaves the phone buzzing. */
    private fun rumble(strength: Int) {
        if (strength == 0 || !settings.haptics) vibrator?.cancel()
        else vibrator?.vibrate(VibrationEffect.createOneShot(RUMBLE_MS, strength))
    }

    /* ---- Auto-resume ---- */

    private val autoStateFile get() = coreManager.autoStateFile(system, romPath, corePath)

    /** GL thread. 3D consoles are skipped: their states are too big to write while closing. */
    private fun saveAutoState() {
        if (!system.defaultHwGl) NativeEmulator.nativeSaveState(autoStateFile.path)
        if (romId.isNotEmpty()) Screenshots.capture(library.screenshotFile(romId))
    }

    private fun resumeAutoState(): Boolean {
        val state = autoStateFile
        if (!intent.getBooleanExtra(EXTRA_RESUME, false) || !state.exists()) return false
        // After a crash the battery save can be newer than the state. Never roll it back.
        if (File(sramPath).lastModified() > state.lastModified()) return false
        binding.glSurfaceView.withGame({ NativeEmulator.nativeLoadState(state.path) }) { ok ->
            if (ok == true) Toast.makeText(this, "Picked up where you left off", Toast.LENGTH_SHORT).show()
        }
        return true
    }

    /* ---- Quick bar & pause menu ---- */

    @SuppressLint("ClickableViewAccessibility")
    private fun setupQuickBar() {
        binding.btnMenu.setOnClickListener { openMenu() }
        binding.btnRewind.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    NativeEmulator.nativeSetRewinding(true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    NativeEmulator.nativeSetRewinding(false)
                }
            }
            true
        }
        binding.btnFastForward.setOnClickListener {
            fastForward = !fastForward
            NativeEmulator.nativeSetFastForward(fastForward)
            binding.btnFastForward.isChecked = fastForward
        }
    }

    private fun plugInWiiController() {
        val device = wiiController.device
        binding.glSurfaceView.withGame({ NativeEmulator.nativeSetControllerDevice(device) })
    }

    private fun setupWiiControllerChips() {
        val menu = binding.pauseMenu
        val choose = system == ConsoleSystem.WII && detectedWiiController != WiiController.GAMECUBE
        menu.tvWiiController.visibility = if (choose) View.VISIBLE else View.GONE
        menu.tvWiiControllerHint.visibility = menu.tvWiiController.visibility
        menu.chipWiiController.visibility = menu.tvWiiController.visibility
        if (!choose) return
        for (option in WiiController.forWii) {
            menu.chipWiiController.addView(Chip(this).apply {
                id = View.generateViewId()
                text = option.label
                isCheckable = true
                isChecked = option == wiiController
                setOnClickListener {
                    wiiController = option
                    settings.setWiiController(romId, option)
                    binding.virtualController.configureForSystem(system, option)
                    plugInWiiController()
                }
            })
        }
    }

    private fun setupThreeDsChips() {
        if (system != ConsoleSystem.N3DS) return
        val menu = binding.pauseMenu
        menu.tvLayout.visibility = View.VISIBLE
        menu.chipLayout.visibility = View.VISIBLE
        for (layout in ScreenLayout.entries) {
            menu.chipLayout.addView(Chip(this).apply {
                id = View.generateViewId()
                tag = layout
                text = layout.label
                isCheckable = true
                isChecked = layout == settings.getScreenLayout(isPortrait)
                setOnClickListener {
                    settings.setScreenLayout(isPortrait, layout)
                    applyScreenLayout()
                }
            })
        }
    }

    private fun setupCoreChips() {
        val menu = binding.pauseMenu
        val installed = system.cores.filter(coreManager::isCoreInstalled)
        if (installed.size < 2) return
        menu.tvCore.visibility = View.VISIBLE
        menu.tvCoreHint.visibility = View.VISIBLE
        menu.chipCore.visibility = View.VISIBLE
        for (core in installed) {
            menu.chipCore.addView(Chip(this).apply {
                id = View.generateViewId()
                text = core.displayName
                isCheckable = true
                isChecked = core.id == (settings.getCore(romId) ?: coreId)
                setOnClickListener { settings.setCore(romId, core.id) }
            })
        }
    }

    private fun setupDetailChips() {
        val menu = binding.pauseMenu
        if (system.detailOption == null) return
        menu.tvDetail.visibility = View.VISIBLE
        menu.tvDetailHint.visibility = View.VISIBLE
        menu.chipDetail.visibility = View.VISIBLE
        // 6× is too slow for DS games even on a Snapdragon 8 Elite
        val details = if (system == ConsoleSystem.N3DS) listOf(1, 2, 3, 4, 6) else listOf(1, 2, 3, 4)
        for (detail in details) {
            menu.chipDetail.addView(Chip(this).apply {
                id = View.generateViewId()
                text = if (detail == 1) "Original" else "${detail}×"
                isCheckable = true
                isChecked = detail == settings.getDetail(system)
                setOnClickListener { settings.setDetail(system, detail) }
            })
        }
    }

    private val account by lazy { RetroAchievements(this) }
    private val popups by lazy { AchievementPopups(this, binding.root as ViewGroup, binding.pauseMenu.root) }

    private fun startAchievements() {
        val console = RetroAchievements.consoleId(system, romPath) ?: return
        val user = account.user ?: return
        val token = account.token ?: return
        val view = binding.glSurfaceView
        NativeEmulator.achievementRequestListener = { request, url, post ->
            RetroAchievements.send(url, post) { status, body ->
                view.queueEvent { NativeEmulator.nativeAnswerAchievementRequest(request, status, body) }
            }
        }
        NativeEmulator.achievementEventListener = { event, title, text, picture ->
            runOnUiThread { showAchievementEvent(event, title, text, picture) }
        }
        val server = account.server
        view.withGame({ NativeEmulator.nativeStartAchievements(user, token, romPath, console, server) })
        binding.pauseMenu.btnAchievements.visibility = View.VISIBLE
        binding.pauseMenu.btnAchievements.setOnClickListener {
            view.withGame({ NativeEmulator.nativeListAchievements() }) { lines ->
                val all = Achievement.parse(lines?.decodeToString().orEmpty())
                if (all.isEmpty()) Toast.makeText(this, achievementTrouble ?: "Still loading the achievements", Toast.LENGTH_LONG).show()
                else AchievementList.show(this, all)
            }
        }
    }

    private var achievementTrouble: String? = null

    private fun showAchievementEvent(event: Int, title: String, text: String, picture: String) {
        if (isFinishing) return
        when (event) {
            1 -> popups.show("Achievement: $title", text, picture)
            15 -> popups.show("You earned them all!", title, picture)
            16 -> popups.show("RetroAchievements", text, "")
            17 -> popups.show("RetroAchievements", "You're offline. What you earn is sent when you're back, if this game stays open.", "")
            18 -> popups.show("RetroAchievements", "Back online. Everything you earned was sent.", "")
            100 -> popups.show(title, text, picture)
            101 -> achievementTrouble = "RetroAchievements has none for this version of the game"
            102, 103 -> {
                achievementTrouble = when {
                    text.isEmpty() -> "RetroAchievements can't be reached"
                    event == 103 -> "$text Sign out and in again under Menu, RetroAchievements."
                    else -> text
                }
                popups.show("No achievements this time", achievementTrouble!!, "")
            }
        }
    }

    private val cheats by lazy { GameCheats(coreManager.cheatFile(system, romPath), system) }

    private fun applyCheats(always: Boolean = false) {
        if (system !in CheatCodes.supported) return
        val codes = cheats.active
        if (codes.isNotEmpty() || always) binding.glSurfaceView.withGame({ NativeEmulator.nativeSetCheats(codes) })
        val n = cheats.on.size
        binding.pauseMenu.btnCheats.text = if (n == 0) "Cheats" else "Cheats ($n on)"
    }

    private fun setupPauseMenu() {
        binding.pauseMenu.btnCheats.visibility = if (system in CheatCodes.supported) View.VISIBLE else View.GONE
        binding.pauseMenu.btnCheats.setOnClickListener {
            CheatDialog(this, system, matchName, cheats) { applyCheats(always = true) }.show()
        }
        setupWiiControllerChips()
        setupDetailChips()
        setupThreeDsChips()
        setupCoreChips()
        val menu = binding.pauseMenu
        menu.tvMenuTitle.text = romTitle
        menu.btnResume.setOnClickListener { closeMenu() }
        menu.btnExit.setOnClickListener { finish() }
        menu.btnLink.setOnClickListener { showLinkTradeDialog() }
        menu.btnReset.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Reset console?")
                .setMessage("Progress since your last save will be lost.")
                .setPositiveButton("Reset") { _, _ ->
                    binding.glSurfaceView.withGame({ NativeEmulator.nativeReset() })
                    closeMenu()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        menu.btnBattery.setOnClickListener {
            binding.glSurfaceView.saveSramAsync(sramPath) { ok ->
                Toast.makeText(
                    this,
                    if (ok) "Battery save written" else "This game has no battery save",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        for ((mode, label) in SHADERS) {
            val b = ItemFilterBinding.inflate(layoutInflater, menu.filterRow, true)
            b.name.text = label
            b.card.contentDescription = label
            b.card.tag = mode
            b.card.setOnClickListener {
                settings.setShader(system, mode)
                NativeEmulator.nativeSetShaderMode(mode)
                markFilter()
            }
        }
        markFilter()

        for (skin in Skin.entries) {
            val b = ItemFilterBinding.inflate(layoutInflater, menu.skinRow, true)
            b.name.text = skin.label
            b.card.contentDescription = skin.label
            b.card.tag = skin
            b.card.setOnClickListener {
                settings.skin = skin
                applySkin()
                markSkin()
            }
        }
        markSkin()

        addOption(R.drawable.ic_sound, "Sound", !muted) {
            muted = !it
            NativeEmulator.nativeSetMuted(muted)
        }
        addOption(R.drawable.ic_vibration, "Vibration", settings.haptics) {
            settings.haptics = it
            if (!it) vibrator?.cancel()
            binding.virtualController.hapticsEnabled = it
        }
        addOption(R.drawable.ic_gamepad, "Touch controls", touchControlsVisible) {
            touchControlsVisible = it
            binding.virtualController.visibility = if (it) View.VISIBLE else View.GONE
            placePicture()
        }
        addOption(R.drawable.ic_glow, "Ambient glow", settings.ambientGlow) {
            settings.ambientGlow = it
            NativeEmulator.nativeSetAmbient(it)
        }
        if (system.colorOptions(true).isNotEmpty()) {
            addOption(R.drawable.ic_palette, "Original colors", settings.getRealColors(system)) {
                settings.setRealColors(system, it)
                applyColors(live = true)
            }
        }
    }

    private fun addOption(icon: Int, label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val group = binding.pauseMenu.tileOptions
        val tile = ItemTileBinding.inflate(layoutInflater, group, true).root
        fun name(on: Boolean) {
            tile.text = "$label\n${if (on) "On" else "Off"}"
        }
        tile.setIconResource(icon)
        tile.isCheckable = true
        tile.isChecked = checked
        name(checked)
        tile.addOnCheckedChangeListener { _, on ->
            name(on)
            onChange(on)
        }
    }

    private fun markFilter() = mark(binding.pauseMenu.filterRow, settings.getShader(system))

    private fun markSkin() = mark(binding.pauseMenu.skinRow, settings.skin)

    private fun mark(row: ViewGroup, now: Any) {
        val dp = resources.displayMetrics.density
        for (item in row.children) {
            val b = ItemFilterBinding.bind(item)
            val chosen = b.card.tag == now
            b.card.isSelected = chosen
            b.card.strokeColor = lookColor(if (chosen) R.attr.ember else R.attr.outlineLine)
            b.card.strokeWidth = ((if (chosen) 3 else 1) * dp).toInt()
            b.name.setTextColor(lookColor(if (chosen) R.attr.ember else R.attr.textSecondary))
        }
    }

    /** Shows the filters on what is on screen right now. */
    private fun refreshFilters() {
        for (item in binding.pauseMenu.skinRow.children) {
            val b = ItemFilterBinding.bind(item)
            if (b.picture.drawable == null) b.picture.setImageBitmap(SkinPreview.render(this, b.card.tag as Skin, settings.skinColors, system))
        }
        val scale = pictureScale
        val twoScreens = system == ConsoleSystem.NDS || system == ConsoleSystem.N3DS
        binding.glSurfaceView.withGame({ FilterPreview.sample(scale, twoScreens) }) { sample ->
            val picture = FilterPreview.orFlame(this, sample)
            for (item in binding.pauseMenu.filterRow.children) {
                val b = ItemFilterBinding.bind(item)
                b.picture.setImageBitmap(FilterPreview.render(picture, b.card.tag as Int))
                if (b.card.isSelected) {
                    val scroller = binding.pauseMenu.filterRow.parent as View
                    scroller.scrollTo(item.left - (scroller.width - item.width) / 2, 0)
                }
            }
        }
    }

    /** As many tiles in a row as fit, over the full width. */
    private fun fitTiles(width: Int) {
        val dp = resources.displayMetrics.density
        val gap = (8 * dp).toInt()
        val perRow = ((width + gap) / (112 * dp + gap)).toInt().coerceAtLeast(3)
        for (group in listOf(binding.pauseMenu.tileActions, binding.pauseMenu.tileOptions)) {
            for (tile in group.children) tile.updateLayoutParams { this.width = (width - gap * (perRow - 1)) / perRow }
        }
    }

    private fun openMenu() {
        if (!gameStarted) {
            finish()
            return
        }
        // A linked partner keeps running, so pausing would desync or drop the connection
        binding.glSurfaceView.paused = !NativeEmulator.nativeIsLinkActive()
        NativeEmulator.nativeSetRewinding(false)
        binding.virtualController.releaseAll()
        for (id in NativeEmulator.BTN_B..NativeEmulator.BTN_R3) {
            NativeEmulator.nativeSetButtonState(0, id, false)
        }
        binding.quickBar.visibility = View.GONE
        refreshSlots()
        refreshFilters()
        binding.pauseMenu.root.scrollTo(0, 0)
        binding.pauseMenu.root.apply {
            alpha = 0f
            visibility = View.VISIBLE
            animate().alpha(1f).setDuration(140).start()
        }
        binding.pauseMenu.btnResume.requestFocus()
    }

    private fun closeMenu() {
        binding.pauseMenu.root.visibility = View.GONE
        binding.quickBar.visibility = View.VISIBLE
        binding.glSurfaceView.paused = false
    }

    private fun refreshSlots() {
        val rows = binding.pauseMenu.slotRows
        rows.removeAllViews()
        val perRow = if (binding.root.height > binding.root.width) 2 else 4
        lateinit var row: LinearLayout
        for (slot in 1..4) {
            if ((slot - 1) % perRow == 0) {
                row = LinearLayout(this)
                rows.addView(row, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val file = coreManager.stateFile(system, romPath, coreId, slot)
            val thumb = File(file.path + ".png")
            val b = ItemStateSlotBinding.inflate(layoutInflater, row, true)
            val used = file.exists()
            b.tvSlot.text = if (used) {
                "$slot • ${DateUtils.getRelativeTimeSpanString(file.lastModified())}"
            } else {
                "$slot • Empty"
            }
            if (used) b.ivThumb.setImageBitmap(Screenshots.load(thumb))
            b.ivEmpty.visibility = if (used) View.GONE else View.VISIBLE
            b.btnLoad.isEnabled = used
            b.btnSave.setOnClickListener {
                binding.glSurfaceView.withGame({
                    NativeEmulator.nativeSaveState(file.path).also { ok ->
                        // Without a new picture, don't leave the old one describing this save
                        if (ok && !Screenshots.capture(thumb)) thumb.delete()
                    }
                }) { ok ->
                    if (ok == true) refreshSlots()
                    else Toast.makeText(this, "This core couldn't save a state", Toast.LENGTH_SHORT).show()
                }
            }
            if (!used) b.cardThumb.setOnClickListener { b.btnSave.performClick() }
            b.btnLoad.setOnClickListener {
                binding.glSurfaceView.withGame({ NativeEmulator.nativeLoadState(file.path) }) { ok ->
                    if (ok == true) closeMenu()
                    else Toast.makeText(this, "Couldn't load slot $slot", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun showLinkTradeDialog() {
        val hasNetpacket = NativeEmulator.nativeHasNetpacket()
        val note = when {
            hasNetpacket -> "Play or trade with someone near you. Both phones need Emberdeck and the same game or its partner."
            system == ConsoleSystem.GBA -> "The core you are using can't link. Pick gpSP under \"Core for this game\" and start the game again."
            else -> "The core you are using can't link."
        }
        ActionSheet.show(this, "Link & trade", listOf(
            SheetRow.heading("Wi-Fi"),
            SheetRow(R.drawable.ic_wifi, "Wait for another phone", "This phone's address: ${linkManager.wifiTransport.getLocalIpAddress()}") {
                linkManager.startWifiHost(android.os.Build.MODEL, system.id)
            },
            SheetRow(R.drawable.ic_search, "Find a waiting phone") { discoverWifiHosts() },
            SheetRow(R.drawable.ic_edit, "Join by address") { promptJoinWifiIp() },
            SheetRow.heading("Bluetooth"),
            SheetRow(R.drawable.ic_bluetooth, "Wait for a paired phone") { linkManager.startBluetoothHost() },
            SheetRow(R.drawable.ic_link, "Join a paired phone") { pickPairedBluetoothDevice() },
            SheetRow.heading("Connection"),
            SheetRow(R.drawable.ic_exit, "Disconnect") { linkManager.stop() }
        ), note)
    }

    private fun discoverWifiHosts() {
        Toast.makeText(this, "Scanning LAN for hosts...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val hosts = linkManager.wifiTransport.discoverHosts()
            if (hosts.isEmpty()) {
                Toast.makeText(this@EmulatorActivity, "No Wi-Fi hosts found on LAN", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val labels = hosts.map { "${it.hostName} [${it.systemId.uppercase()}] (${it.ipAddress})" }.toTypedArray()
            MaterialAlertDialogBuilder(this@EmulatorActivity)
                .setTitle("Select Wi-Fi Host")
                .setItems(labels) { _, idx ->
                    val h = hosts[idx]
                    linkManager.joinWifiHost(h.ipAddress, h.port)
                }
                .show()
        }
    }

    private fun promptJoinWifiIp() {
        val input = EditText(this).apply {
            hint = "192.168.1.42"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Enter Host Wi-Fi IP")
            .setView(input)
            .setPositiveButton("Connect") { _, _ ->
                val ip = input.text.toString().trim()
                if (ip.isNotEmpty()) linkManager.joinWifiHost(ip)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun pickPairedBluetoothDevice() {
        val devices = linkManager.btTransport.getPairedDevices()
        if (devices.isEmpty()) {
            Toast.makeText(
                this,
                "No paired Bluetooth devices found. Enable Bluetooth & pair devices in Android Settings first.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val names = devices.map { "${it.name ?: "Device"} (${it.address})" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Select Paired Bluetooth Device")
            .setItems(names) { _, idx ->
                linkManager.joinBluetoothDevice(devices[idx])
            }
            .show()
    }

    /* ---- Physical Gamepad & Keyboard Input ---- */

    /** In the pause menu, A presses the focused control (Resume if none) and B goes back. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (menuOpen && event.keyCode == KeyEvent.KEYCODE_BUTTON_A) {
            val focused = binding.pauseMenu.root.findFocus()
            if (focused != null && focused.isClickable && focused !== binding.pauseMenu.root) {
                focused.dispatchKeyEvent(KeyEvent(event.action, KeyEvent.KEYCODE_DPAD_CENTER))
            } else if (event.action == KeyEvent.ACTION_UP) {
                closeMenu()
            }
            return true
        }
        if (menuOpen && event.keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            if (event.action == KeyEvent.ACTION_UP) closeMenu()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (menuOpen) closeMenu() else openMenu()
            return true
        }
        // With the menu open the pad navigates it instead of playing the game
        val btn = if (menuOpen) null else mapKeyCodeToButton(keyCode)
        if (btn != null && event.repeatCount == 0) {
            NativeEmulator.nativeSetButtonState(0, btn, true)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val btn = if (menuOpen) null else mapKeyCodeToButton(keyCode)
        if (btn != null) {
            NativeEmulator.nativeSetButtonState(0, btn, false)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val isJoystick = (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        if (!menuOpen && isJoystick && event.action == MotionEvent.ACTION_MOVE) {
            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
            NativeEmulator.nativeSetButtonState(0, NativeEmulator.BTN_LEFT, hatX < -0.5f)
            NativeEmulator.nativeSetButtonState(0, NativeEmulator.BTN_RIGHT, hatX > 0.5f)
            NativeEmulator.nativeSetButtonState(0, NativeEmulator.BTN_UP, hatY < -0.5f)
            NativeEmulator.nativeSetButtonState(0, NativeEmulator.BTN_DOWN, hatY > 0.5f)

            val lx = (event.getAxisValue(MotionEvent.AXIS_X) * 32767f).toInt().toShort()
            val ly = (event.getAxisValue(MotionEvent.AXIS_Y) * 32767f).toInt().toShort()
            val rx = (event.getAxisValue(MotionEvent.AXIS_Z) * 32767f).toInt().toShort()
            val ry = (event.getAxisValue(MotionEvent.AXIS_RZ) * 32767f).toInt().toShort()
            NativeEmulator.nativeSetAnalogState(0, NativeEmulator.ANALOG_LEFT, NativeEmulator.AXIS_X, lx)
            NativeEmulator.nativeSetAnalogState(0, NativeEmulator.ANALOG_LEFT, NativeEmulator.AXIS_Y, ly)
            NativeEmulator.nativeSetAnalogState(0, NativeEmulator.ANALOG_RIGHT, NativeEmulator.AXIS_X, rx)
            NativeEmulator.nativeSetAnalogState(0, NativeEmulator.ANALOG_RIGHT, NativeEmulator.AXIS_Y, ry)

            val lt = event.getAxisValue(MotionEvent.AXIS_LTRIGGER)
            val rt = event.getAxisValue(MotionEvent.AXIS_RTRIGGER)
            NativeEmulator.nativeSetButtonState(0, NativeEmulator.BTN_L2, lt > 0.5f)
            NativeEmulator.nativeSetButtonState(0, NativeEmulator.BTN_R2, rt > 0.5f)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun mapKeyCodeToButton(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_Z -> NativeEmulator.BTN_B
        KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_X -> NativeEmulator.BTN_A
        KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_A -> NativeEmulator.BTN_Y
        KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_S -> NativeEmulator.BTN_X
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_Q -> NativeEmulator.BTN_L
        KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_W -> NativeEmulator.BTN_R
        KeyEvent.KEYCODE_BUTTON_L2 -> NativeEmulator.BTN_L2
        KeyEvent.KEYCODE_BUTTON_R2 -> NativeEmulator.BTN_R2
        KeyEvent.KEYCODE_BUTTON_THUMBL -> NativeEmulator.BTN_L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> NativeEmulator.BTN_R3
        KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_SHIFT_RIGHT -> NativeEmulator.BTN_SELECT
        KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_ENTER -> NativeEmulator.BTN_START
        KeyEvent.KEYCODE_DPAD_UP -> NativeEmulator.BTN_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> NativeEmulator.BTN_DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> NativeEmulator.BTN_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> NativeEmulator.BTN_RIGHT
        else -> null
    }

    companion object {
        private const val RUMBLE_MS = 700L
        const val EXTRA_SYSTEM_ID = "extra_system_id"
        const val EXTRA_ROM_PATH = "extra_rom_path"
        const val EXTRA_ROM_TITLE = "extra_rom_title"
        const val EXTRA_MATCH_NAME = "extra_match_name"
        const val EXTRA_CORE_PATH = "extra_core_path"
        const val EXTRA_CORE_ID = "core_id"
        const val EXTRA_ROM_ID = "extra_rom_id"
        const val EXTRA_RESUME = "extra_resume"

        private val SHADERS = listOf(
            NativeEmulator.SHADER_NEAREST to "Sharp",
            NativeEmulator.SHADER_LINEAR to "Smooth",
            NativeEmulator.SHADER_SCANLINES to "Scanlines",
            NativeEmulator.SHADER_CRT to "CRT TV",
            NativeEmulator.SHADER_LCD to "Handheld LCD",
            NativeEmulator.SHADER_GAMEBOY to "Classic green"
        )
    }
}
