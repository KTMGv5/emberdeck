package com.emberdeck.emu.ui

import android.app.Dialog
import android.animation.ValueAnimator
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.text.format.DateUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.children
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.emberdeck.emu.BuildConfig
import com.emberdeck.emu.R
import com.emberdeck.emu.achievements.Achievement
import com.emberdeck.emu.achievements.RetroAchievements
import com.emberdeck.emu.cheats.CheatCodes
import com.emberdeck.emu.cheats.GameCheats
import com.emberdeck.emu.core.CoreManager
import com.emberdeck.emu.core.DsHome
import com.emberdeck.emu.core.Homebrew
import com.emberdeck.emu.core.EmuSettings
import com.emberdeck.emu.core.GraphicsChoice
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.core.ThreeDsSaves
import com.emberdeck.emu.databinding.ActivityEmulatorBinding
import com.emberdeck.emu.databinding.ItemFilterBinding
import com.emberdeck.emu.databinding.ItemStateSlotBinding
import com.emberdeck.emu.databinding.ItemTileBinding
import com.emberdeck.emu.library.LinkedFiles
import com.emberdeck.emu.library.RomLibrary
import com.emberdeck.emu.library.Screenshots
import com.emberdeck.emu.model.ConsoleLights
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.Mii
import com.emberdeck.emu.model.MiiList
import com.emberdeck.emu.model.MiiRequest
import com.emberdeck.emu.model.CoreSpec
import com.emberdeck.emu.model.DsLayout
import com.emberdeck.emu.model.DsServer
import com.emberdeck.emu.model.OnlineWatch
import com.emberdeck.emu.model.PublicRoom
import com.emberdeck.emu.model.PublicRooms
import com.emberdeck.emu.model.ScreenRate
import com.emberdeck.emu.model.WirelessRoom
import com.emberdeck.emu.model.PadMapping
import com.emberdeck.emu.model.ScreenLayout
import com.emberdeck.emu.model.Skin
import com.emberdeck.emu.model.WiiController
import com.emberdeck.emu.netplay.LinkFinder
import com.emberdeck.emu.netplay.LinkGame
import com.emberdeck.emu.netplay.LinkManager
import com.emberdeck.emu.netplay.WifiPhone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs

class EmulatorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEmulatorBinding
    private lateinit var coreManager: CoreManager
    private lateinit var linkManager: LinkManager

    private lateinit var system: ConsoleSystem
    private lateinit var romPath: String
    private lateinit var romTitle: String
    private var matchName = ""
    private var saveName = ""
    private lateinit var corePath: String
    private lateinit var sramPath: String

    private var touchControlsVisible = true
    private var touchTile: MaterialButton? = null
    private var padName: String? = null
    private val pads = PadInput(::padTarget)
    private var fastForward = false
    /** For this session only. */
    private var gameSpeed = 1f
    private var paceSince = 0L
    private var muted = false
    private lateinit var settings: EmuSettings
    private lateinit var library: RomLibrary
    private lateinit var graphics: GraphicsChoice
    private var vulkan = false
    private var romId = ""
    private var coreId = ""
    private var detectedWiiController = WiiController.NUNCHUK
    private var wiiController = WiiController.NUNCHUK
    private var gameStarted = false
    private var resumedAt = 0L
    private var cutout = Insets.NONE
    private lateinit var gameView: GameView
    private val game get() = gameView.runner
    private var pictureAspect = 0f
    private var pictureScale = 1
    private val menuOpen get() = binding.pauseMenu.root.visibility == View.VISIBLE
    private var autoSaveJob: Job? = null
    private var followJob: Job? = null
    private var lightsJob: Job? = null
    private var miiJob: Job? = null
    private var miiPicker: Dialog? = null
    private var onlineJob: Job? = null
    private val online = OnlineWatch()
    /** Set if this is the DS's or DSi's own menu, and not a game. */
    private val homeOptions by lazy { DsHome.of(romPath)?.options(coreManager.systemDir, DsHome.address(File(noBackupFilesDir, "ds-address"))) }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLook.applyTo(this)
        super.onCreate(savedInstanceState)
        binding = ActivityEmulatorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        enableImmersiveMode()

        coreManager = CoreManager(this)
        library = RomLibrary(this)
        romId = intent.getStringExtra(EXTRA_ROM_ID).orEmpty()
        settings = EmuSettings(this, romId)
        system = ConsoleSystem.fromId(intent.getStringExtra(EXTRA_SYSTEM_ID)) ?: ConsoleSystem.GBA
        romPath = intent.getStringExtra(EXTRA_ROM_PATH).orEmpty()
        romTitle = intent.getStringExtra(EXTRA_ROM_TITLE).orEmpty()
        matchName = intent.getStringExtra(EXTRA_MATCH_NAME) ?: romTitle
        corePath = intent.getStringExtra(EXTRA_CORE_PATH).orEmpty()
        coreId = intent.getStringExtra(EXTRA_CORE_ID).orEmpty()
        graphics = GraphicsChoice(this)
        graphics.checkLastTime()
        vulkan = graphics.hasVulkan(system, coreId) && (NativeEmulator.nativeWantsVulkan() || graphics.usesVulkan(system, romId))
        gameView = if (vulkan) EmulatorVulkanView(this) else EmulatorGLSurfaceView(this)
        binding.root.addView(gameView as View, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val entry = library.find(romId)
        saveName = entry?.saves ?: File(romPath).nameWithoutExtension
        sramPath = coreManager.saveFile(system, saveName).absolutePath
        entry?.address?.let { LinkedFiles.register(this, romPath, Uri.parse(it)) }

        if (romPath.isEmpty() || corePath.isEmpty()) {
            Toast.makeText(this, "Missing ROM or core path", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        linkManager = LinkManager(
            this,
            inGame = { action -> game.withGame(action) },
            findGame = { library.findCopy(system, it.size, it.sum) },
            onChanged = ::linkChanged
        )

        game.touchPointerEnabled = system.hasTouchPointer
        if (system == ConsoleSystem.WII) {
            detectedWiiController = WiiController.detect(File(romPath).extension) { LinkedFiles.openStream(romPath) }
            // A saved choice only makes sense between Wii remotes, not for a GameCube disc
            wiiController = settings.getWiiController(romId)
                ?.takeIf { detectedWiiController != WiiController.GAMECUBE } ?: detectedWiiController
        }
        system.detailOption?.let { (key, _) ->
            NativeEmulator.nativeSetCoreOption(key, system.detailValue(settings.getDetail(system)), false)
        }
        // Frames around the picture would make it smaller
        if (system == ConsoleSystem.GBC) NativeEmulator.nativeSetCoreOption("mgba_sgb_borders", "OFF", false)
        if (system == ConsoleSystem.NDS) {
            // Original detail uses the software renderer, which is the most accurate
            val mode = if (settings.getDetail(system) == 1) "software" else "opengl"
            NativeEmulator.nativeSetCoreOption("melonds_render_mode", mode, false)
            applyScreenLayout()
            applyTouchMode()
            NativeEmulator.nativeSetCoreOption(DsServer.OPTION, settings.dsServer, false)
            NativeEmulator.nativeOfferShop(Homebrew.ALLOWED)
            for ((key, value) in homeOptions ?: DsHome.usual(coreManager.systemDir)) NativeEmulator.nativeSetCoreOption(key, value, false)
            applyMicMode(live = false)
        }
        motion = MotionInput(this, system)
        allowMotion()
        if (system == ConsoleSystem.N3DS) {
            ThreeDsSaves.sync(coreManager.savesDir, coreId)
            applyScreenLayout()
        }
        applyColors(live = false)
        NativeEmulator.nativeSetChosenOptions(settings.getCoreOptions(system).filterKeys { it !in homeOptions.orEmpty() }.flatMap { listOf(it.key, it.value) }.toTypedArray())
        NativeEmulator.nativeSetSpeeds(gameSpeed, settings.getFastSpeed(system))
        NativeEmulator.rumbleListener = ::rumble
        applySkin()
        applyControls()

        game.onGameLoaded = { ok, err ->
            binding.loadingOverlay.visibility = View.GONE
            if (!ok) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Failed to Start ${system.shortName}")
                    .setMessage(
                        if (BuildConfig.HAS_3DS_AND_WII && system == ConsoleSystem.WII && detectedWiiController != WiiController.GAMECUBE)
                            "This game can't be read. The file may be damaged, or your Wii key is missing or doesn't fit it. You can add the key in Settings, under Cores, BIOS & keys."
                        else err
                    )
                    .setPositiveButton("Close") { _, _ -> finish() }
                    .apply {
                        if (vulkan) setNeutralButton("Try with OpenGL") { _, _ -> restartWithOpenGl() }
                        if (settings.getCoreOptions(system).isNotEmpty()) setNegativeButton("Reset its options") { _, _ ->
                            settings.resetCoreOptions(system)
                            restart()
                        }
                    }
                    .setCancelable(false)
                    .show()
            } else {
                val coreName = NativeEmulator.nativeGetCoreName()
                game.withGame({ NativeEmulator.nativePictureScale() }) { scale -> if (scale != null) pictureScale = scale }
                gameStarted = true
                wakeQuickBar()
                if (system == ConsoleSystem.WII) plugInWiiController()
                applyCheats()
                startAchievements()
                binding.pauseMenu.tvMenuMeta.text = "${system.displayName} • $coreName"
                val resumes = resumeAutoState()
                if (graphics.takeNews(romId)) {
                    Toast.makeText(this, "Vulkan crashed last time. This game uses OpenGL now.", Toast.LENGTH_LONG).show()
                } else if (!resumes) {
                    Toast.makeText(this, "Running $romTitle ($coreName)", Toast.LENGTH_SHORT).show()
                }
                game.withGame({ NativeEmulator.nativeCanRewind() }) { can ->
                    binding.btnRewind.visibility = if (can == true) View.VISIBLE else View.GONE
                }
            }
        }

        game.onGraphicsLost = {
            if (!isFinishing) MaterialAlertDialogBuilder(this)
                .setTitle("Vulkan stopped working")
                .setMessage(
                    if (system.defaultHwGl) "The game has to start again, with OpenGL. What you haven't saved is lost."
                    else "The game goes on with OpenGL."
                )
                .setPositiveButton("Continue") { _, _ -> restartWithOpenGl() }
                .setCancelable(false)
                .show()
        }

        game.onEnded = { why ->
            if (!isFinishing) MaterialAlertDialogBuilder(this)
                .setTitle("The game has ended")
                .setMessage(why.ifBlank { "It switched the console off, or crashed." })
                .setPositiveButton("Start again") { _, _ ->
                    intent.putExtra(EXTRA_RESUME, false)
                    game.stopEmulationSync(sramPath)
                    recreate()
                }
                .setNegativeButton("Close") { _, _ -> finish() }
                .setCancelable(false)
                .show()
        }

        applyFilter(settings.getShader(system))
        pictureScale = if (system.detailOption == null) 1 else settings.getDetail(system)
        NativeEmulator.nativeSetPictureScale(pictureScale)
        NativeEmulator.nativeSetMuted(false)
        binding.virtualController.hapticsEnabled = settings.haptics
        binding.virtualController.onMenu = { if (!menuOpen) openMenu() }
        binding.virtualController.onScreenTouch = game::stylus
        binding.virtualController.onMic = ::pressMic
        binding.virtualController.touchesGame = { x, y -> system.hasTouchPointer && game.isOnPicture(x, y) }
        binding.root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) binding.root.post { placePicture() }
        }
        // They can get their size later than the rest, if they were hidden while the phone turned
        binding.virtualController.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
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
        setupLayoutEditor()
        onBackPressedDispatcher.addCallback(this) {
            if (editing) stopEditing() else if (menuOpen) closeMenu() else openMenu()
        }

        game.startEmulation(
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
        gameView.onResume()
        if (HomebrewActivity.playNext != null) { // the library starts it
            if (isTaskRoot) startActivity(Intent(this, HomeActivity::class.java))
            finish()
        }
        if (vulkan) graphics.setPlaying(romId)
        inputManager.registerInputDeviceListener(padListener, null)
        checkPads()
        tv.start()
        linkManager.setAway(false)
        if (badgeTime > 0) binding.tvLinkBadge.postDelayed(hideBadge, badgeTime)
        autoSaveJob?.cancel()
        autoSaveJob = lifecycleScope.launch {
            while (isActive) {
                delay(15_000L)
                game.saveSramAsync(sramPath)
            }
        }
        followJob?.cancel()
        followJob = lifecycleScope.launch {
            while (isActive) {
                delay(250L)
                followPicture()
                followMotion()
                if (system == ConsoleSystem.NDS) {
                    camera.follow()
                    if (NativeEmulator.nativeTakeShopWanted()) startActivity(Intent(this@EmulatorActivity, HomebrewActivity::class.java))
                }
                showPace()
                fitScreenRate()
            }
        }
        onlineJob?.cancel()
        if (system == ConsoleSystem.NDS) onlineJob = lifecycleScope.launch {
            while (isActive) {
                delay(300L)
                if (!gameStarted) continue
                val server = DsServer.of(settings.dsServer)?.label ?: "your server"
                online.update(NativeEmulator.nativeLights()[1], SystemClock.elapsedRealtime(), server)?.let { text ->
                    if (online.isOnline && fastForward) binding.btnFastForward.performClick() // servers expect the usual speed
                    showBadge(text, passing = true)
                }
            }
        }
        miiJob?.cancel()
        if (system == ConsoleSystem.N3DS) miiJob = lifecycleScope.launch {
            while (isActive) {
                delay(400L)
                if (gameStarted && !menuOpen && !editing && miiPicker == null) game.withGame({ NativeEmulator.nativeMiiRequest() }) { bytes ->
                    if (isActive && !menuOpen && !editing && miiPicker == null) bytes?.let(MiiRequest::read)?.let(::pickMii)
                }
            }
        }
        // Not for players who have switched off animations
        lightsJob?.cancel()
        if (system.fold != null && ValueAnimator.areAnimatorsEnabled()) lightsJob = lifecycleScope.launch {
            val lights = ConsoleLights(system)
            var charging = false
            var round = 0
            while (isActive) {
                delay(80L)
                if (round++ % 25 == 0) charging = getSystemService(BatteryManager::class.java)?.isCharging == true
                if (gameStarted && !menuOpen && binding.virtualController.hasLamps) {
                    binding.virtualController.lights = lights.colors(NativeEmulator.nativeLights(), SystemClock.elapsedRealtime(), charging)
                }
            }
        }
    }

    override fun onPause() {
        inputManager.unregisterInputDeviceListener(padListener)
        tv.stop()
        pads.releaseAll() // their release would go to another app
        followJob?.cancel()
        lightsJob?.cancel()
        miiJob?.cancel()
        onlineJob?.cancel()
        motion.stop()
        stopMic()
        camera.stop()
        autoSaveJob?.cancel()
        autoSaveJob = null
        // Before anything waits for the game, which may be waiting for the other phone
        if (isFinishing) linkManager.stop() else linkManager.setAway(true)
        // Flush SRAM / unload BEFORE pausing the GLThread so saves actually hit disk
        if (isFinishing) {
            game.stopEmulationSync(sramPath) { saveAutoState() }
        } else {
            game.saveSramSync(sramPath) { saveAutoState() }
        }
        if (gameStarted && romId.isNotEmpty()) {
            library.recordSession(romId, (SystemClock.elapsedRealtime() - resumedAt) / 1000)
        }
        gameView.onPause()
        if (vulkan) graphics.setPlaying(null)
        super.onPause()
    }

    /** Goes on where the game is now if its core can save that quickly. */
    private fun restartWithOpenGl() {
        graphics.setFailed(romId, told = true)
        restart()
    }

    private fun restart() {
        intent.putExtra(EXTRA_RESUME, gameStarted)
        game.stopEmulationSync(sramPath) { saveAutoState() }
        recreate()
    }

    override fun onDestroy() {
        autoSaveJob?.cancel()
        miiPicker?.dismiss()
        camera.release()
        if (::linkManager.isInitialized) linkManager.stop()
        NativeEmulator.rumbleListener = null
        NativeEmulator.achievementRequestListener = null
        NativeEmulator.achievementEventListener = null
        game.stopEmulationSync(sramPath)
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
        // Two screens need the height, so there the quick buttons go between the controls
        ctrl.setPicture(pictureAspect, if (portrait && system.fold != null) cutout.top + (6 * dp).toInt() else top, cutout.left, cutout.right)
        placeQuickBar(barTop)
        // The picture goes exactly into the hole of the console body
        val body = touchControlsVisible && ctrl.width == w && ctrl.height == h
        NativeEmulator.nativeSetPictureInsets(if (body) ctrl.frame.topInset else top, if (body) ctrl.frame.bottomInset else 0)

        applyGlow()

        val side = ((if (portrait) 16 else 44) * dp).toInt()
        fitTiles(w - 2 * side)
        val edge = (14 * dp).toInt()
        binding.layoutEditor.root.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = barTop }
        binding.pauseMenu.menuContent.setPadding(side, edge + if (portrait) cutout.top else 0, side, edge)
        if (menuOpen) refreshSlots()
    }

    /** The console body covers everything around the picture, but a TV doesn't show the body. */
    private fun applyGlow() {
        val canBeSeen = !touchControlsVisible || binding.virtualController.isFloating || tv.name != null
        NativeEmulator.nativeSetAmbient(settings.ambientGlow && canBeSeen)
        glowTile?.visibility = if (canBeSeen) View.VISIBLE else View.GONE
    }

    /** Over the picture, or on the console body if it has room. */
    private fun placeQuickBar(barTop: Int) {
        val bar = binding.quickBar
        val spot = if (touchControlsVisible) binding.virtualController.freeSpot(bar.width, bar.height) else null
        bar.translationX = if (spot == null) 0f else spot.x - binding.root.width / 2f
        val margin = spot?.y?.toInt() ?: barTop
        if ((bar.layoutParams as ViewGroup.MarginLayoutParams).topMargin != margin) {
            bar.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = margin }
        }
        val below = margin + bar.height + (6 * resources.displayMetrics.density).toInt()
        val badge = binding.tvLinkBadge
        badge.translationX = bar.translationX
        if ((badge.layoutParams as ViewGroup.MarginLayoutParams).topMargin != below) {
            badge.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = below }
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
        binding.virtualController.gameTitle = romTitle
        if (gameStarted) placePicture()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Buttons move under the player's fingers, so let go of whatever was held
        binding.virtualController.releaseAll()
        applyTouchLayout()
        if (editing) refreshEditor()
        if (system in TWO_SCREENS) applyScreenLayout()
    }

    private val isPortrait get() = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    /** Portrait and landscape each remember their own arrangement. */
    private fun applyScreenLayout() {
        val stacked = if (system == ConsoleSystem.NDS) settings.getDsLayout(isPortrait) == DsLayout.STACKED else settings.getScreenLayout(isPortrait) == ScreenLayout.STACKED
        // Room for the hinge, if there is a console body to have one
        val hinge = stacked && touchControlsVisible && (isPortrait || settings.grips)
        system.fold?.let { NativeEmulator.nativeSetCoreOption(it.gapOption, (if (hinge) it.gap else 0).toString(), true) }
        val layout: Any = if (system == ConsoleSystem.NDS) settings.getDsLayout(isPortrait).also {
            NativeEmulator.nativeSetCoreOption(DsLayout.OPTION, it.optionValue, true)
        } else settings.getScreenLayout(isPortrait).also {
            NativeEmulator.nativeSetCoreOption(ScreenLayout.OPTION, it.optionValue(coreId), true)
        }
        val chips = binding.pauseMenu.chipLayout
        for (i in 0 until chips.childCount) (chips.getChildAt(i) as Chip).let { it.isChecked = it.tag == layout }
    }

    /** With a controller the right stick moves a pointer over the DS's touch screen, and R2 touches there. */
    private fun applyTouchMode() {
        if (system != ConsoleSystem.NDS) return
        val pad = PadInput.connected(inputManager) != null
        NativeEmulator.nativeSetCoreOption("melonds_touch_mode", if (pad) "auto" else "touch", true)
        NativeEmulator.nativeSetCoreOption("melonds_show_cursor", if (pad) "timeout" else "disabled", true)
    }

    private fun nextDsLayout() {
        val all = DsLayout.entries
        val next = all[(settings.getDsLayout(isPortrait).ordinal + 1) % all.size]
        settings.setDsLayout(isPortrait, next)
        applyScreenLayout()
        Toast.makeText(this, next.label, Toast.LENGTH_SHORT).show()
    }

    /** The core has a combination of buttons for it, which the game doesn't notice. */
    private fun moveLid() {
        fun press(on: Boolean) {
            val keys = listOf(NativeEmulator.BTN_L2, NativeEmulator.BTN_Y)
            // Y on its own would be for the game
            for (key in if (on) keys else keys.asReversed()) NativeEmulator.nativeSetButtonState(0, key, on)
        }
        press(true)
        binding.root.postDelayed({ press(false) }, 100)
    }

    private fun applyFilter(mode: Int) {
        NativeEmulator.nativeSetShaderMode(mode)
        game.curved = mode == NativeEmulator.SHADER_CRT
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

    private val autoStateFile get() = coreManager.autoStateFile(system, saveName, corePath)

    /** GL thread. 3DS and Wii are skipped: their states are too big to write while closing. */
    private fun saveAutoState() {
        if (game.ended) return
        if (system.resumes) NativeEmulator.nativeSaveState(autoStateFile.path)
        if (romId.isNotEmpty()) Screenshots.capture(library.screenshotFile(romId))
    }

    private fun resumeAutoState(): Boolean {
        val state = autoStateFile
        if (homeOptions != null) return false // a console always starts there anew
        if (!intent.getBooleanExtra(EXTRA_RESUME, false) || !state.exists()) return false
        // After a crash the battery save can be newer than the state. Never roll it back.
        if (File(sramPath).lastModified() > state.lastModified()) return false
        game.withGame({ NativeEmulator.nativeLoadState(state.path) }) { ok ->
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
            if (!fastForward && online.isOnline) {
                binding.btnFastForward.isChecked = false
                Toast.makeText(this, "Not while the game is online", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            fastForward = !fastForward
            NativeEmulator.nativeSetFastForward(fastForward)
            binding.btnFastForward.isChecked = fastForward
            wakeQuickBar()
        }
        placeMenuButton()
    }

    /** The console body has a Menu button of its own, but a screen reader can't find that one. */
    private fun placeMenuButton() {
        val needed = !touchControlsVisible || readsAloud
        binding.btnMenu.visibility = if (needed) View.VISIBLE else View.GONE
    }

    private val readsAloud get() = getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled

    private val fadeQuickBar = Runnable {
        if (readsAloud) return@Runnable
        val bar = binding.quickBar
        // While fast forward is on, a hint of it stays
        val rest = if (fastForward) 0.35f else 0f
        bar.animate().alpha(rest).setDuration(400).withEndAction {
            // So that touches go through to the game
            if (rest == 0f && bar.visibility == View.VISIBLE) bar.visibility = View.INVISIBLE
        }.start()
    }

    /** Shows the quick bar for a few seconds. */
    private fun wakeQuickBar() {
        if (menuOpen || editing) return
        val bar = binding.quickBar
        bar.removeCallbacks(fadeQuickBar)
        bar.animate().cancel()
        bar.alpha = 1f
        bar.visibility = View.VISIBLE
        bar.postDelayed(fadeQuickBar, BAR_SHOWN_MS)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (gameStarted && wakesQuickBar(event.x, event.y)) {
                wakeQuickBar()
                binding.quickBar.removeCallbacks(fadeQuickBar) // not while a finger holds rewind
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (gameStarted && binding.quickBar.alpha == 1f && binding.quickBar.visibility == View.VISIBLE) wakeQuickBar()
        }
        return super.dispatchTouchEvent(event)
    }

    /** A tap where the bar is, or on the picture if the game itself has no use for that. */
    private fun wakesQuickBar(x: Float, y: Float): Boolean {
        val bar = binding.quickBar
        val near = 12 * resources.displayMetrics.density
        if (x in bar.x - near..bar.x + bar.width + near && y in bar.y - near..bar.y + bar.height + near) return true
        return !system.hasTouchPointer && (!touchControlsVisible || binding.virtualController.isOnPicture(x, y))
    }

    private fun plugInWiiController() {
        val device = if (motion.turns && settings.getMotion(system)) wiiController.deviceWithMotionPlus else wiiController.device
        motion.sideways = wiiController == WiiController.SIDEWAYS
        game.withGame({ NativeEmulator.nativeSetControllerDevice(device) })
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
                    applyControls()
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
        for (layout in ScreenLayout.entries) addLayoutChip(layout, layout.label, layout == settings.getScreenLayout(isPortrait)) {
            settings.setScreenLayout(isPortrait, layout)
        }
    }

    private fun setupDsMenu() {
        if (system != ConsoleSystem.NDS) return
        val menu = binding.pauseMenu
        menu.tvLayout.visibility = View.VISIBLE
        menu.chipLayout.visibility = View.VISIBLE
        for (layout in DsLayout.entries) addLayoutChip(layout, layout.label, layout == settings.getDsLayout(isPortrait)) {
            settings.setDsLayout(isPortrait, layout)
        }
        ItemTileBinding.inflate(layoutInflater, menu.tileActions, true).root.apply {
            text = "Online server"
            setIconResource(R.drawable.ic_wifi)
            updateLayoutParams { height = menu.btnExit.layoutParams.height }
            setOnClickListener { showServerDialog() }
        }
        ItemTileBinding.inflate(layoutInflater, menu.tileActions, true).root.apply {
            text = "Close or open lid"
            setIconResource(R.drawable.ic_reset)
            updateLayoutParams { height = menu.btnExit.layoutParams.height }
            setOnClickListener {
                closeMenu()
                moveLid()
            }
        }
    }

    private fun addLayoutChip(layout: Any, label: String, chosen: Boolean, choose: () -> Unit) {
        binding.pauseMenu.chipLayout.addView(Chip(this).apply {
            id = View.generateViewId()
            tag = layout
            text = label
            isCheckable = true
            isChecked = chosen
            setOnClickListener {
                choose()
                applyScreenLayout()
            }
        })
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
        for (detail in system.details) {
            menu.chipDetail.addView(Chip(this).apply {
                id = View.generateViewId()
                text = ConsoleSystem.detailName(detail)
                tag = detail
                isCheckable = true
                isChecked = detail == settings.getDetail(system)
                setOnClickListener { settings.setDetail(system, detail) }
            })
        }
    }

    private fun setupGraphicsChips() {
        if (!graphics.hasVulkan(system, coreId)) return
        val menu = binding.pauseMenu
        menu.tvGraphics.visibility = View.VISIBLE
        menu.tvGraphicsHint.visibility = View.VISIBLE
        menu.tvGraphicsHint.text = "For ${system.shortName} games, from the next start. Vulkan can be faster, but is still being tested. If it crashes, the game goes back to OpenGL."
        menu.chipGraphics.visibility = View.VISIBLE
        for (choice in listOf(false, true)) {
            menu.chipGraphics.addView(Chip(this).apply {
                id = View.generateViewId()
                text = if (choice) "Vulkan" else "OpenGL"
                isCheckable = true
                isChecked = choice == graphics.usesVulkan(system, romId)
                setOnClickListener { graphics.choose(system, romId, choice) }
            })
        }
    }

    private val account by lazy { RetroAchievements(this) }
    private val popups by lazy { AchievementPopups(this, binding.root as ViewGroup, binding.pauseMenu.root) }

    private fun startAchievements() {
        if (homeOptions != null) return
        val console = RetroAchievements.consoleId(system, romPath) ?: return
        val user = account.user ?: return
        val token = account.token ?: return
        NativeEmulator.achievementRequestListener = { request, url, post ->
            RetroAchievements.send(url, post) { status, body ->
                game.post { NativeEmulator.nativeAnswerAchievementRequest(request, status, body) }
            }
        }
        NativeEmulator.achievementEventListener = { event, title, text, picture ->
            runOnUiThread { showAchievementEvent(event, title, text, picture) }
        }
        val server = account.server
        game.withGame({ NativeEmulator.nativeStartAchievements(user, token, romPath, console, server) })
        binding.pauseMenu.btnAchievements.visibility = View.VISIBLE
        binding.pauseMenu.btnAchievements.setOnClickListener {
            game.withGame({ NativeEmulator.nativeListAchievements() }) { lines ->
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

    private val cheats by lazy { GameCheats(coreManager.cheatFile(system, saveName), system) }

    private fun applyCheats(always: Boolean = false) {
        if (system !in CheatCodes.supported) return
        val codes = cheats.active
        if (codes.isNotEmpty() || always) game.withGame({ NativeEmulator.nativeSetCheats(codes) })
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
        setupGraphicsChips()
        setupThreeDsChips()
        setupDsMenu()
        setupCoreChips()
        setupOwnSettings()
        setupSpeedChips()
        setupDiscs()
        val menu = binding.pauseMenu
        menu.tvMenuTitle.text = romTitle
        menu.btnResume.setOnClickListener { closeMenu() }
        menu.btnExit.setOnClickListener { finish() }
        menu.btnEditLayout.setOnClickListener { startEditing() }
        menu.btnAllOptions.setOnClickListener {
            OptionsDialog(this, system, settings, BuildConfig.HAS_3DS_AND_WII) { changed -> if (changed) offerRestart() }.show()
        }
        menu.btnPadButtons.setOnClickListener { PadRemap(this, system, wiiController) { pads.mapping = it }.show() }
        menu.btnTv.setOnClickListener { showTvDialog() }
        if (system == ConsoleSystem.N3DS) menu.btnLink.apply {
            text = "Network"
            setIconResource(R.drawable.ic_wifi)
            setOnClickListener { showNetworkDialog() }
        } else menu.btnLink.setOnClickListener { showLinkDialog() }
        menu.btnReset.setOnClickListener {
            if (refusedWhileLinked()) return@setOnClickListener
            MaterialAlertDialogBuilder(this)
                .setTitle("Reset console?")
                .setMessage("Progress since your last save will be lost.")
                .setPositiveButton("Reset") { _, _ ->
                    game.withGame({ NativeEmulator.nativeReset() })
                    closeMenu()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        menu.btnBattery.setOnClickListener {
            game.saveSramAsync(sramPath) { ok ->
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
                applyFilter(mode)
                markFilter()
            }
        }
        markFilter()

        for (skin in Skin.available) {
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
        if (system == ConsoleSystem.NDS) micTile = addOption(R.drawable.ic_mic, "Real microphone", settings.realMic) {
            settings.realMic = it
            applyMicMode(live = true)
        }
        if (motion.available && (system == ConsoleSystem.N3DS || system == ConsoleSystem.WII && wiiController != WiiController.GAMECUBE)) {
            motionTile = addOption(R.drawable.ic_motion, "Motion", settings.getMotion(system)) {
                settings.setMotion(system, it)
                allowMotion()
                if (system == ConsoleSystem.WII) plugInWiiController() else Toast.makeText(this, "Counts from the next start of the game", Toast.LENGTH_SHORT).show()
            }
        }
        touchTile = addOption(R.drawable.ic_gamepad, "Touch controls", touchControlsVisible) {
            if (it != touchControlsVisible) showTouchControls(it)
        }
        addOption(R.drawable.ic_eye, "Hide with pad", settings.hideWithPad) {
            settings.hideWithPad = it
            if (padName != null) showTouchControls(!it)
        }
        if (system.hasAb) abTile = addOption(R.drawable.ic_gamepad, "AB button", settings.getAb(system)) {
            settings.setAb(system, it)
            applyControls()
            placePicture()
        }
        addOption(R.drawable.ic_gamepad, "Diagonals", settings.getDiagonals(romId, matchName)) {
            settings.setDiagonals(romId, it)
            binding.virtualController.diagonals = it
        }
        addOption(R.drawable.ic_speed, "Show speed", settings.showPace) { settings.showPace = it }
        glowTile = addOption(R.drawable.ic_glow, "Ambient glow", settings.ambientGlow) {
            settings.ambientGlow = it
            applyGlow()
        }
        if (system.colorOptions(true).isNotEmpty()) {
            colorsTile = addOption(R.drawable.ic_palette, "Original colors", settings.getRealColors(system)) {
                settings.setRealColors(system, it)
                applyColors(live = true)
            }
        }
    }

    private fun offerRestart() {
        if (isFinishing) return
        MaterialAlertDialogBuilder(this)
            .setTitle("Restart the game?")
            .setMessage(
                "Some options only count from the next start. " +
                    if (system.resumes) "The game goes on where you are now." else "Save in the game first, or you lose what you did since."
            )
            .setPositiveButton("Restart") { _, _ -> if (!refusedWhileLinked()) restart() }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun setupSpeedChips() {
        fun chips(group: ViewGroup, choices: List<Pair<Float, String>>, now: Float, choose: (Float) -> Unit) {
            for ((speed, label) in choices) group.addView(Chip(this).apply {
                id = View.generateViewId()
                text = label
                tag = speed
                isCheckable = true
                isChecked = speed == now
                setOnClickListener {
                    choose(speed)
                    NativeEmulator.nativeSetSpeeds(gameSpeed, settings.getFastSpeed(system))
                }
            })
        }
        chips(binding.pauseMenu.chipSpeed, listOf(0.25f to "¼", 0.5f to "½", 0.75f to "¾", 1f to "Normal", 1.25f to "1¼×"), gameSpeed) { gameSpeed = it }
        chips(binding.pauseMenu.chipFast, listOf(1.5f to "1½×", 2f to "2×", 3f to "3×", 4f to "4×", 0f to "Fastest"), settings.getFastSpeed(system)) {
            settings.setFastSpeed(system, it)
        }
    }

    /** On a 90 Hz screen, a game with 60 frames a second shows every other one twice as long, which looks uneven and is so for linked phones too. */
    private fun fitScreenRate() {
        @Suppress("DEPRECATION") // the new one is null in some contexts, and only from Android 11
        val screen = windowManager.defaultDisplay
        val now = screen.mode
        val modes = screen.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
        val rate = ScreenRate.pick(modes.map { it.refreshRate }, NativeEmulator.nativeFpsToShow())
        val wanted = modes.firstOrNull { it.refreshRate == rate }?.modeId ?: 0 // 0 leaves it to the system
        if (window.attributes.preferredDisplayModeId != wanted) window.attributes = window.attributes.apply { preferredDisplayModeId = wanted }
    }

    /** Once a second, how fast the game really runs and how long the core takes for a frame. */
    private fun showPace() {
        val view = binding.tvPace
        val on = settings.showPace && gameStarted && !menuOpen
        view.visibility = if (on) View.VISIBLE else View.GONE
        // In the corner of the picture, but not under the camera
        val (left, top) = NativeEmulator.nativeGetViewport()
        view.translationX = maxOf(left, cutout.left).toFloat()
        view.translationY = maxOf(top, cutout.top).toFloat()
        val now = SystemClock.elapsedRealtime()
        if (now - paceSince < 1000) return
        val (frames, spent, worst, late) = NativeEmulator.nativeTakePace()
        val seconds = (now - paceSince) / 1000f
        paceSince = now
        if (!on || frames == 0L) return
        view.text = String.format(Locale.US, "%.0f fps  •  %.1f ms, slowest %.0f  •  %d slow", frames / seconds, spent / 1000f / frames, worst / 1000f, late)
    }

    /** Games on more than one disc, and Famicom disks, which have two sides. */
    private fun setupDiscs() {
        val button = binding.pauseMenu.btnDisc
        if (romPath.endsWith(".fds", ignoreCase = true)) {
            button.visibility = View.VISIBLE
            button.text = "Turn the disk"
            button.setOnClickListener {
                closeMenu()
                turnDisk()
            }
            return
        }
        if (system != ConsoleSystem.WII) return
        val title = discTitle(romTitle)
        val others = library.getRomsForSystem(system).filter { it.id != romId }
            .sortedBy { discTitle(it.label) != title }
        if (others.isEmpty()) return
        button.visibility = View.VISIBLE
        button.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Change to which disc?")
                .setItems(others.map { it.label }.toTypedArray()) { _, at ->
                    val disc = others[at]
                    disc.address?.let { LinkedFiles.register(this, disc.path, Uri.parse(it)) }
                    closeMenu()
                    game.withGame({ NativeEmulator.nativeChangeDisc(disc.path) }) { ok ->
                        Toast.makeText(this, if (ok == true) "${disc.label} is in" else "The disc can't be changed now", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    /** The cores do this with buttons that a NES doesn't have. FCEUmm wants the disk out first. */
    private fun turnDisk() {
        val left = NativeEmulator.BTN_L
        val right = NativeEmulator.BTN_R
        val presses = if (coreId == "fceumm") listOf(right, left, right) else listOf(left)
        lifecycleScope.launch {
            for (button in presses) {
                NativeEmulator.nativeSetButtonState(0, button, true)
                delay(150)
                NativeEmulator.nativeSetButtonState(0, button, false)
                delay(600)
            }
        }
    }

    private var motionTile: MaterialButton? = null
    private var abTile: MaterialButton? = null
    private var glowTile: MaterialButton? = null
    private var colorsTile: MaterialButton? = null

    /** The switch that keeps changes to this game. */
    private fun setupOwnSettings() {
        val menu = binding.pauseMenu
        if (romId.isEmpty()) {
            menu.switchOwn.visibility = View.GONE
            menu.tvOwnHint.visibility = View.GONE
            return
        }
        val which = listOfNotNull(
            "Screen filter",
            "screen layout".takeIf { system.fold != null },
            "3D detail".takeIf { system.detailOption != null },
            "Motion".takeIf { motion.available && (system == ConsoleSystem.N3DS || system == ConsoleSystem.WII && wiiController != WiiController.GAMECUBE) },
            "AB button".takeIf { system.hasAb },
            "Original colors".takeIf { system.colorOptions(true).isNotEmpty() },
            "fast forward",
            "all options"
        )
        val names = if (which.size == 1) which[0] else which.dropLast(1).joinToString(", ") + " and " + which.last()
        fun hint() {
            menu.tvOwnHint.text = if (settings.onlyThisGame) "$names: what you change here is only for this game."
            else "$names: what you change here is for all ${system.shortName} games."
        }
        menu.switchOwn.isChecked = settings.onlyThisGame
        hint()
        menu.switchOwn.setOnCheckedChangeListener { _, on ->
            settings.onlyThisGame = on
            hint()
            if (!on) showUsualSettings()
        }
    }

    /** This game follows the others again. */
    private fun showUsualSettings() {
        OptionsDialog.applyChosen(settings, system)
        NativeEmulator.nativeSetSpeeds(gameSpeed, settings.getFastSpeed(system))
        for (chip in binding.pauseMenu.chipFast.children) (chip as Chip).isChecked = chip.tag == settings.getFastSpeed(system)
        applyFilter(settings.getShader(system))
        markFilter()
        if (system.fold != null) applyScreenLayout()
        for (chip in binding.pauseMenu.chipDetail.children) (chip as Chip).isChecked = chip.tag == settings.getDetail(system)
        motionTile?.isChecked = settings.getMotion(system)
        abTile?.isChecked = settings.getAb(system)
        colorsTile?.isChecked = settings.getRealColors(system)
    }

    private fun addOption(icon: Int, label: String, checked: Boolean, onChange: (Boolean) -> Unit): MaterialButton {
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
        return tile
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
        val twoScreens = system in TWO_SCREENS
        game.withGame({ FilterPreview.sample(scale, twoScreens) }) { sample ->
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

    /** The game waits for a Mii, and goes on once it has one. */
    private fun pickMii(request: MiiRequest) {
        game.paused = !NativeEmulator.nativeIsLinkActive()
        pads.releaseAll()
        setSticks(0f, 0f, 0f, 0f)
        binding.virtualController.releaseAll()
        fun done() {
            miiPicker?.dismiss()
            miiPicker = null
        }
        fun answer(mii: Mii?) {
            done()
            game.withGame({ NativeEmulator.nativeAnswerMii(mii?.bytes) })
            game.paused = false
        }
        miiPicker = MiiScreen.dialog(this) { context ->
            MiiScreen(this, context, MiiList(coreManager.savesDir), request, onLeave = {
                if (request.canCancel) answer(null) else {
                    // The only way out is the game's end. Resuming brings this back.
                    done()
                    openMenu()
                }
            }, onChosen = ::answer)
        }
    }

    private fun openMenu() {
        if (!gameStarted) {
            finish()
            return
        }
        // A linked partner keeps running, so pausing would desync or drop the connection
        game.paused = !NativeEmulator.nativeIsLinkActive()
        pads.releaseAll()
        setSticks(0f, 0f, 0f, 0f)
        NativeEmulator.nativeSetRewinding(false)
        binding.virtualController.releaseAll()
        stopMic()
        for (id in NativeEmulator.BTN_B..NativeEmulator.BTN_R3) {
            NativeEmulator.nativeSetButtonState(0, id, false)
        }
        binding.quickBar.removeCallbacks(fadeQuickBar)
        binding.quickBar.animate().cancel()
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
        wakeQuickBar()
        game.paused = false
    }

    private fun refreshSlots() {
        val rows = binding.pauseMenu.slotRows
        rows.removeAllViews()
        if (!system.hasStates) {
            binding.pauseMenu.tvStates.visibility = View.GONE
            return
        }
        val perRow = if (binding.root.height > binding.root.width) 2 else 4
        lateinit var row: LinearLayout
        for (slot in 1..4) {
            if ((slot - 1) % perRow == 0) {
                row = LinearLayout(this)
                rows.addView(row, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val file = coreManager.stateFile(system, saveName, coreId, slot)
            val thumb = File(file.path + ".png")
            val b = ItemStateSlotBinding.inflate(layoutInflater, row, true)
            val used = file.exists()
            b.tvSlot.text = if (used) {
                "$slot • ${DateUtils.getRelativeTimeSpanString(file.lastModified())}"
            } else {
                "$slot • Empty"
            }
            if (used) b.ivThumb.setImageBitmap(Screenshots.loadForCard(thumb))
            b.ivEmpty.visibility = if (used) View.GONE else View.VISIBLE
            b.btnLoad.isEnabled = used
            b.btnDelete.visibility = if (used) View.VISIBLE else View.GONE
            b.btnDelete.contentDescription = "Delete slot $slot"
            b.btnDelete.setOnClickListener { confirmDeleteState(slot, file, thumb) }
            b.btnSave.setOnClickListener {
                game.withGame({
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
                if (refusedWhileLinked()) return@setOnClickListener
                game.withGame({ NativeEmulator.nativeLoadState(file.path) }) { ok ->
                    if (ok == true) closeMenu()
                    else Toast.makeText(this, "Couldn't load slot $slot", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun confirmDeleteState(slot: Int, file: File, thumb: File) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete save state $slot?")
            .setMessage("This can't be undone. What you saved inside the game stays.")
            .setPositiveButton("Delete") { _, _ ->
                // After a save that may still be going on
                game.withGame({ file.delete().also { thumb.delete() } }) { ok ->
                    if (ok != true) Toast.makeText(this, "Couldn't delete slot $slot", Toast.LENGTH_SHORT).show()
                    refreshSlots()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /* ---- On a big screen ---- */

    private val tv by lazy {
        TvOutput(this, gameView) { name ->
            binding.root.post { applyGlow() }
            if (name != null) Toast.makeText(this, "The game is on $name. Your phone is the controller.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showTvDialog() {
        val name = tv.name
        ActionSheet.show(this, "Play on a TV", listOf(
            SheetRow(R.drawable.ic_tv, "Choose a TV", "Mirrors your phone to a Chromecast or another TV") {
                if (!TvOutput.chooseMirror(this)) Toast.makeText(this, "This phone can't mirror its screen. A USB-C cable may work.", Toast.LENGTH_LONG).show()
            },
            SheetRow(R.drawable.ic_eye, "Hide the touch controls", "For playing with a controller, so the TV shows only the game", on = !touchControlsVisible) { showTouchControls(!it) }
        ), if (name != null) "The game is on $name now." else
            "Turn the phone sideways to fill the TV. Over the air there is a short delay, so quick games are easier with a cable. A TV or monitor on a USB-C cable shows only the game, if your phone can do that.")
    }

    /* ---- Microphone ---- */

    private var micTile: MaterialButton? = null
    private var micOn = false
    private var micPressedAt = 0L
    private var micWasOn = false
    private val micThread = Dispatchers.IO.limitedParallelism(1) // on and off in the order they were asked for
    private val micAllowed get() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private val askForMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        if (yes) {
            applyMicMode(live = true)
            Toast.makeText(this, "Tap MIC to turn it on or off, or hold it while you talk.", Toast.LENGTH_LONG).show()
        } else if (system == ConsoleSystem.NDS) {
            // Its button still has a use, so it doesn't ask again each time
            micTile?.isChecked = false
            Toast.makeText(this, "Hold MIC to blow. To talk, turn on Real microphone in the menu.", Toast.LENGTH_LONG).show()
        } else Toast.makeText(this, "To talk, allow the microphone in Android's settings for Emberdeck.", Toast.LENGTH_LONG).show()
    }

    private fun applyMicMode(live: Boolean) {
        if (system != ConsoleSystem.NDS) return
        stopMic()
        NativeEmulator.nativeSetCoreOption("melonds_mic_input", if (settings.realMic && micAllowed) "microphone" else "blow", live)
    }

    /** A tap turns the microphone on or off. Holding the button keeps it on for just as long. */
    private fun pressMic(pressed: Boolean) {
        if (system == ConsoleSystem.NDS && !settings.realMic) return NativeEmulator.nativeSetButtonState(0, NativeEmulator.BTN_L3, pressed)
        if (!pressed) {
            if (micWasOn || SystemClock.elapsedRealtime() - micPressedAt > MIC_TAP_MS) stopMic()
            return
        }
        micWasOn = micOn
        micPressedAt = SystemClock.elapsedRealtime()
        if (!micAllowed) askForMic.launch(Manifest.permission.RECORD_AUDIO) else if (!micOn) startMic()
    }

    private fun startMic() {
        showMic(true)
        lifecycleScope.launch {
            if (withContext(micThread) { NativeEmulator.nativeSetMicrophone(true) } || !micOn) return@launch
            stopMic()
            Toast.makeText(this@EmulatorActivity, "The microphone is busy. Another app may be using it.", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopMic() {
        if (!micOn) return
        showMic(false)
        micThread.dispatch(EmptyCoroutineContext, Runnable { NativeEmulator.nativeSetMicrophone(false) })
    }

    private fun showMic(on: Boolean) {
        micOn = on
        binding.virtualController.micOn = on
        if (system == ConsoleSystem.NDS) NativeEmulator.nativeSetButtonState(0, NativeEmulator.BTN_L3, on)
    }

    /* ---- Cameras of the DSi ---- */

    private val askForCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        if (!yes) Toast.makeText(this, "The picture stays black. To use the camera, allow it in Android's settings for Emberdeck.", Toast.LENGTH_LONG).show()
    }
    private val camera by lazy {
        CameraInput(
            this,
            allowed = { checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED },
            ask = { askForCamera.launch(Manifest.permission.CAMERA) },
            failed = { Toast.makeText(this, "The camera is busy. Another app may be using it.", Toast.LENGTH_LONG).show() }
        )
    }

    /* ---- Motion ---- */

    private lateinit var motion: MotionInput

    private fun allowMotion() = motion.allow(settings.getMotion(system))

    private fun followMotion() {
        motion.follow()
        val swings = system == ConsoleSystem.WII && NativeEmulator.nativeWantsMotion()
        // Swinging the phone would turn the picture, so that waits until it is held still
        val turn = if (swings && !menuOpen && !motion.wantsTurn) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        if (requestedOrientation != turn) requestedOrientation = turn
        if (swings && settings.firstMotion()) {
            Toast.makeText(this, "Swing your phone like a Wii Remote, and hold on tight! To turn the screen, turn the phone and hold it still.", Toast.LENGTH_LONG).show()
        }
    }

    /* ---- DS games online ---- */

    private fun showServerDialog() {
        val now = settings.dsServer
        val own = DsServer.of(now) == null
        fun row(label: String, detail: String, chosen: Boolean, action: () -> Unit) =
            SheetRow(R.drawable.ic_wifi, if (chosen) "$label (in use)" else label, detail) { action() }
        ActionSheet.show(this, "Online server",
            DsServer.entries.map { row(it.label, "${it.detail}. ${it.dns}", it.dns == now) { useServer(it.dns) } } +
                row("Another server", if (own) now else "Enter its DNS address", own) { askForServer() },
            "Nintendo closed its own servers in 2014. Fans run these, and they can go down at any time. They see your internet address and what the game sends. Friend codes are different on each one. In the game, use its Nintendo WFC menu.")
    }

    private fun askForServer() {
        val input = EditText(this).apply {
            setTextColor(lookColor(R.attr.textPrimary))
            hint = DsServer.WIILINK.dns
            if (DsServer.of(settings.dsServer) == null) setText(settings.dsServer)
            inputType = android.text.InputType.TYPE_CLASS_PHONE
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("The server's DNS address")
            .setMessage("Four numbers with dots between them. The server's website has it.")
            .setView(input)
            .setPositiveButton("Use it") { _, _ ->
                val address = DsServer.address(input.text.toString())
                if (address != null) useServer(address) else Toast.makeText(this, "That isn't a DNS address", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** The core only reads it when a game starts. */
    private fun useServer(dns: String) {
        if (dns == settings.dsServer) return
        settings.dsServer = dns
        NativeEmulator.nativeSetCoreOption(DsServer.OPTION, dns, false)
        MaterialAlertDialogBuilder(this)
            .setTitle("Start the game again?")
            .setMessage("The new server counts from the next start. What you haven't saved inside the game is lost if you start it again now.")
            .setPositiveButton("Start again") { _, _ ->
                val again = Intent(intent).putExtra(EXTRA_RESUME, false)
                finish()
                startActivity(again)
            }
            .setNegativeButton("Later", null)
            .show()
    }

    /* ---- Linking two phones ---- */

    private val askForBluetooth = registerForActivityResult(ActivityResultContracts.RequestPermission()) { afterBluetooth?.invoke() }
    private val turnBluetoothOn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { afterBluetooth?.invoke() }
    private var afterBluetooth: (() -> Unit)? = null

    private fun showLinkDialog() {
        val title = if (system in TWO_SCREENS) "Local wireless" else "Link cable"
        if (linkManager.isActive) {
            ActionSheet.show(this, title, listOf(
                SheetRow(R.drawable.ic_exit, if (linkManager.state == LinkManager.State.LINKED) "End the link" else "Cancel") { linkManager.stop() }
            ), listOf(linkManager.message, linkManager.quality()).filter { it.isNotEmpty() }.joinToString("\n\n"))
            return
        }
        // The core with the link cable, if this game runs on another one
        val better = if (coreId in LinkManager.RUNS_BOTH) null else system.cores.firstOrNull { it.id in LinkManager.RUNS_BOTH && coreManager.isCoreInstalled(it) }
        val change = better?.let { core ->
            SheetRow(R.drawable.ic_chip, "Change to ${core.displayName}", "It has the link cable. The game starts again from your last save.") { restartOn(core) }
        }
        game.withGame({ NativeEmulator.nativeHasNetpacket() }) { possible ->
            if (possible != true) {
                ActionSheet.show(this, title, listOfNotNull(change),
                    if (change == null) "Emberdeck can't link two phones in ${system.shortName} games yet."
                    else "The core this game is running on can't link. Both phones need the same core, so change it on both.")
                return@withGame
            }
            val many = system in TWO_SCREENS
            val note = when {
                homeOptions != null -> "Open the home screen on all phones and link them here. One waits, the others join. Then open PictoChat on all of them, and enter the same chat room. Use Wi-Fi or one phone's hotspot, as Bluetooth is too slow."
                system == ConsoleSystem.NDS -> "All phones run the same game. One waits, the others join, then use the game's local wireless menu. The phone that waited should start the group. Use Wi-Fi or one phone's hotspot, as Bluetooth is too slow for DS games."
                system == ConsoleSystem.N3DS -> "All phones run the same game. One waits, the others join, then use the game's local wireless menu. The phone that waited should start the group. Use Wi-Fi or one phone's hotspot, as Bluetooth is too slow for most 3DS games."
                coreId in LinkManager.RUNS_BOTH -> "Start the game on both phones. One waits, the other joins, then use the game's own multiplayer menu. For two different games, like two versions that trade, both phones need both games."
                else -> "This core only stands in for the wireless adapter, which few games use. For all the others, change the core on both phones."
            }
            ActionSheet.show(this, title, listOfNotNull(
                change,
                SheetRow(R.drawable.ic_wifi, if (many) "Wait for other phones" else "Wait for the other phone",
                    if (many) "Up to 8 phones can play. They can join one after another." else "Over Wi-Fi or Bluetooth, whichever the other one uses") {
                    withBluetooth(ask = linkManager.finder.wifiAddress() == null) {
                        closeMenu()
                        linkManager.wait(::ownGame, romTitle, many)
                    }
                },
                SheetRow(R.drawable.ic_link, if (many) "Join a waiting phone" else "Join the other phone", "It has to be waiting already") { withBluetooth(ask = false, ::searchForPhones) }
            ), note)
        }
    }

    /** How 3DS games find other players. */
    private fun showNetworkDialog() {
        if (linkManager.isActive) return showLinkDialog()
        game.withGame({ NativeEmulator.nativeRoomStatus() }) { status ->
            if (status == 1 || status == 2) {
                ActionSheet.show(this, "Network", listOf(SheetRow(R.drawable.ic_exit, if (status == 2) "Leave the room" else "Cancel") {
                    game.withGame({ NativeEmulator.nativeLeaveRoom() })
                    roomWatch?.cancel()
                    roomWatch = null
                    showBadge("You've left the room.", passing = true)
                    game.paused = menuOpen
                }), if (status == 2) "You're in the room at ${settings.roomAddress}. Use the game's local wireless menu." else "Joining the room at ${settings.roomAddress}…")
                return@withGame
            }
            ActionSheet.show(this, "Network", listOf(
                SheetRow(R.drawable.ic_link, "Phones nearby", "Up to 8 on the same Wi-Fi or hotspot") { showLinkDialog() },
                SheetRow(R.drawable.ic_search, "Find a public room", "Play with strangers over the internet. The list comes from a fan's server, which sees your internet address.") { findRooms() },
                SheetRow(R.drawable.ic_wifi, "Join by address", "A friend's room, on your Wi-Fi or over the internet") { askForRoom() }
            ), "They all work with the game's local wireless menu. The game's own internet menu doesn't work, as Emberdeck can't use online servers for the 3DS.")
        }
    }

    private var roomPassword = ""

    private fun findRooms() {
        showBadge("Looking for rooms…")
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching { PublicRooms.load() }.onFailure { android.util.Log.w("Emberdeck", "no list of rooms: $it") }
            }
            hideBadge.run()
            if (isFinishing || isDestroyed) return@launch
            val rooms = found.getOrNull()
            if (rooms.isNullOrEmpty()) {
                return@launch ActionSheet.show(this@EmulatorActivity, "Public rooms", listOf(
                    SheetRow(R.drawable.ic_reset, "Try again") { findRooms() },
                    SheetRow(R.drawable.ic_wifi, "Join by address") { askForRoom() }
                ), if (rooms == null) "The list can't be reached right now." else "There are no public rooms right now.").let {}
            }
            val (fitting, others) = rooms.partition { it.fits(romTitle) }
            fun row(room: PublicRoom) = SheetRow(
                if (room.locked) R.drawable.ic_key else R.drawable.ic_wifi, room.name,
                listOf(room.game, room.playing, "${room.players} of ${room.places} players", if (room.full) "full" else "", if (room.locked) "password" else "")
                    .filter { it.isNotEmpty() }.joinToString(" • ")
            ) {
                roomPassword = ""
                if (room.locked) askForRoom(room.room.toString()) else {
                    settings.roomAddress = room.room.toString()
                    closeMenu()
                    joinRoom(room.room, settings.roomName)
                }
            }
            ActionSheet.show(this@EmulatorActivity, "Public rooms",
                (if (fitting.isEmpty()) emptyList() else listOf(SheetRow.heading("For this game")) + fitting.map(::row)) +
                    (if (others.isEmpty()) emptyList() else listOf(SheetRow.heading("Other rooms")) + others.map(::row)),
                (if (fitting.isEmpty()) "No room names this game, but any room works if everybody in it plays the same one. " else "") +
                    "Strangers run these rooms and give them their names. Whoever runs a room sees your internet address. You join as ${settings.roomName}, and the list shows that name and your game to everyone.")
        }
    }

    private fun askForRoom(at: String = settings.roomAddress) {
        fun field(label: String, value: String, type: Int) = EditText(this).apply {
            setTextColor(lookColor(R.attr.textPrimary))
            hint = label
            setText(value)
            inputType = type
            isSingleLine = true
        }
        val plain = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val address = field("Address", at, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val name = field("Your name there", settings.roomName, plain)
        val password = field("Password, if it has one", roomPassword, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val edge = (24 * resources.displayMetrics.density).toInt()
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(edge, 0, edge, 0)
            for (view in listOf(address, name, password)) addView(view)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Join a room")
            .setMessage("Somebody opens it in Azahar on a computer, under Multiplayer. Everyone in it needs the same address. Whoever runs the room sees your internet address.")
            .setView(fields)
            .setPositiveButton("Join") { _, _ ->
                val room = WirelessRoom.of(address.text.toString())
                val nick = name.text.toString().trim()
                if (room == null) return@setPositiveButton Toast.makeText(this, "That isn't an address", Toast.LENGTH_SHORT).show()
                if (!WirelessRoom.isName(nick)) return@setPositiveButton Toast.makeText(this, "The name needs 4 to 20 plain letters or numbers", Toast.LENGTH_LONG).show()
                settings.roomAddress = room.toString()
                settings.roomName = nick
                roomPassword = password.text.toString()
                closeMenu()
                joinRoom(room, nick)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun joinRoom(room: WirelessRoom, name: String) {
        val password = roomPassword
        showBadge("Joining the room…")
        game.withGame({ NativeEmulator.nativeJoinRoom(name, room.host, room.port, password) })
        roomWatch?.cancel()
        roomWatch = lifecycleScope.launch {
            var inside = false
            while (isActive) {
                delay(400L)
                game.withGame({ NativeEmulator.nativeRoomStatus() }) { status ->
                    if (roomWatch == null) return@withGame
                    if (status == 2 && !inside) {
                        inside = true
                        showBadge("You're in the room. Use the game's local wireless menu.", passing = true)
                    } else if (status == 0 || status != null && status >= 10) {
                        roomWatch?.cancel()
                        roomWatch = null
                        showBadge(WirelessRoom.problem(status), passing = true)
                        // The menu can stop the game again
                        if (menuOpen) game.paused = true
                    }
                }
            }
        }
    }

    private var roomWatch: Job? = null

    private fun restartOn(core: CoreSpec) {
        settings.setCore(romId, core.id)
        val again = Intent(intent)
            .putExtra(EXTRA_CORE_ID, core.id)
            .putExtra(EXTRA_CORE_PATH, coreManager.getCoreFile(core).absolutePath)
            .putExtra(EXTRA_RESUME, false)
        finish()
        startActivity(again)
    }

    /** Gets the permission, and with [ask] also Bluetooth itself turned on. Goes on either way, as there is Wi-Fi too. */
    @SuppressLint("MissingPermission")
    private fun withBluetooth(ask: Boolean, next: () -> Unit) {
        val finder = linkManager.finder
        if (!finder.hasBluetooth) return next()
        if (!finder.bluetoothAllowed) {
            afterBluetooth = { afterBluetooth = null; if (finder.bluetoothAllowed) withBluetooth(ask, next) else next() }
            askForBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else if (ask && !finder.bluetoothOn) {
            afterBluetooth = { afterBluetooth = null; next() }
            runCatching { turnBluetoothOn.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }.onFailure { next() }
        } else next()
    }

    @SuppressLint("MissingPermission")
    private fun searchForPhones() {
        showBadge("Looking for waiting phones…")
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) { linkManager.finder.search(4000) }
            if (!linkManager.isActive) binding.tvLinkBadge.visibility = View.GONE
            val rows = mutableListOf<SheetRow>()
            if (found.isNotEmpty()) rows += SheetRow.heading("Waiting on this Wi-Fi")
            for (phone in found) rows += SheetRow(R.drawable.ic_wifi, phone.name, if (phone.direct) "${phone.game}\nDirect, without a router" else phone.game) {
                closeMenu()
                linkManager.join(phone, ::ownGame)
            }
            val paired = linkManager.finder.pairedPhones()
            if (paired.isNotEmpty()) rows += SheetRow.heading("Paired over Bluetooth")
            for (device in paired) {
                val name = device.name ?: "Phone"
                rows += SheetRow(R.drawable.ic_bluetooth, name) {
                    closeMenu()
                    linkManager.join(device, name, ::ownGame)
                }
            }
            rows += SheetRow.heading("Not in the list?")
            rows += SheetRow(R.drawable.ic_search, "Look again") { searchForPhones() }
            rows += SheetRow(R.drawable.ic_edit, "Type the other phone's Wi-Fi address") { askForAddress() }
            if (!linkManager.finder.bluetoothOn && linkManager.finder.hasBluetooth) {
                rows += SheetRow(R.drawable.ic_bluetooth, "Use Bluetooth") { withBluetooth(ask = true, ::searchForPhones) }
            } else if (paired.isEmpty()) {
                rows += SheetRow(R.drawable.ic_bluetooth, "Pair the phones over Bluetooth", "Once, in Android's settings") {
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }
                }
            }
            ActionSheet.show(this@EmulatorActivity, "Join a waiting phone", rows,
                if (found.isEmpty()) "No phone is waiting on this Wi-Fi. On the phone to join, choose \"Link phones\" and let it wait first." else "")
        }
    }

    private fun askForAddress() {
        val input = EditText(this).apply {
            setTextColor(lookColor(R.attr.textPrimary))
            hint = "192.168.1.42"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("The other phone's address")
            .setMessage("It's shown there while it waits.")
            .setView(input)
            .setPositiveButton("Join") { _, _ ->
                val address = input.text.toString().trim()
                if (address.isEmpty()) return@setPositiveButton
                closeMenu()
                linkManager.join(WifiPhone(address, address, LinkFinder.WIFI_PORT, ""), ::ownGame)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun ownGame(): LinkGame {
        val runsBoth = coreId in LinkManager.RUNS_BOTH
        val size = LinkedFiles.openStream(romPath).use { it.channel.size() }
        return LinkGame(system.id, coreId, romTitle, size, if (runsBoth) LinkManager.sumOf(LinkedFiles.openStream(romPath)) else 0L)
    }

    private fun linkChanged(link: LinkManager) {
        val address = if (link.state == LinkManager.State.WAITING) link.finder.wifiAddress()?.let { "\nThis phone's address: $it" }.orEmpty() else ""
        if (link.message.isEmpty()) binding.tvLinkBadge.visibility = View.GONE
        else showBadge(link.message + address, passing = link.state == LinkManager.State.IDLE || link.message.startsWith("Linked"))
        if (link.state != LinkManager.State.LINKED) {
            // The menu can stop the game again
            if (linkWatch != null && menuOpen) game.paused = true
            linkWatch?.cancel()
            linkWatch = null
        } else if (linkWatch == null) {
            // A linked game can't stand still, or the other phone would have to wait
            if (!menuOpen) game.paused = false
            linkWatch = lifecycleScope.launch {
                while (isActive) {
                    delay(400L)
                    game.withGame({ NativeEmulator.nativeLinkStatus() }) { status -> status?.let(link::report) }
                }
            }
        }
    }

    private var linkWatch: Job? = null
    private var badgeTime = 0L
    private val hideBadge = Runnable { binding.tvLinkBadge.visibility = View.GONE }

    private fun showBadge(text: String, passing: Boolean = false) {
        binding.tvLinkBadge.removeCallbacks(hideBadge)
        binding.tvLinkBadge.text = text
        binding.tvLinkBadge.visibility = View.VISIBLE
        badgeTime = if (passing) 2000L + 60L * text.length else 0
        // In another app the player wouldn't see it
        if (passing && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) binding.tvLinkBadge.postDelayed(hideBadge, badgeTime)
    }

    /** True, with a word to the player, if a linked game forbids what they are about to do. */
    private fun refusedWhileLinked(): Boolean {
        if (!NativeEmulator.nativeIsLinkActive()) return false
        Toast.makeText(this, "Not while the game is linked", Toast.LENGTH_SHORT).show()
        return true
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
        // The phone's own Back always goes back, even if a controller has one that does something else
        if (event.keyCode == KeyEvent.KEYCODE_BACK && !PadInput.isFromPad(event)) return super.dispatchKeyEvent(event)
        val pressed = event.action == KeyEvent.ACTION_DOWN
        if (menuOpen || editing) {
            // Here a controller moves between the choices, and only the menu button keeps its meaning
            val menuKey = pads.mapping[event.keyCode] == PadMapping.MENU && !PadMapping.isDirection(event.keyCode)
            if (!menuKey) return super.dispatchKeyEvent(event)
            if (pressed && event.repeatCount == 0) if (editing) stopEditing() else closeMenu()
            return true
        }
        // Before the views, or Enter would press a button of the quick bar
        if (pads.key(event.keyCode, pressed)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (menuOpen || editing || !PadInput.isJoystickMove(event)) return super.onGenericMotionEvent(event)
        val (lx, ly) = PadInput.withoutDrift(event.getAxisValue(MotionEvent.AXIS_X), event.getAxisValue(MotionEvent.AXIS_Y))
        val (rx, ry) = PadInput.withoutDrift(event.getAxisValue(MotionEvent.AXIS_Z), event.getAxisValue(MotionEvent.AXIS_RZ))
        // On consoles without a stick, the left one is a second D-pad
        pads.axes(PadInput.keysOf(event), if (binding.virtualController.hasLeftStick) emptySet() else PadInput.directions(lx, ly))
        setSticks(lx, ly, rx, ry)
        return true
    }

    private fun setSticks(lx: Float, ly: Float, rx: Float, ry: Float) {
        fun set(stick: Int, axis: Int, value: Float) = NativeEmulator.nativeSetAnalogState(0, stick, axis, (value * 32767f).toInt().toShort())
        set(NativeEmulator.ANALOG_LEFT, NativeEmulator.AXIS_X, lx)
        set(NativeEmulator.ANALOG_LEFT, NativeEmulator.AXIS_Y, ly)
        set(NativeEmulator.ANALOG_RIGHT, NativeEmulator.AXIS_X, rx)
        set(NativeEmulator.ANALOG_RIGHT, NativeEmulator.AXIS_Y, ry)
    }

    private fun padTarget(target: Int, pressed: Boolean) {
        when (target) {
            PadMapping.MENU -> if (pressed) openMenu()
            PadMapping.REWIND -> NativeEmulator.nativeSetRewinding(pressed)
            PadMapping.AB -> {
                NativeEmulator.nativeSetButtonState(0, NativeEmulator.BTN_A, pressed)
                NativeEmulator.nativeSetButtonState(0, NativeEmulator.BTN_B, pressed)
            }
            PadMapping.FAST_FORWARD -> if (pressed) binding.btnFastForward.performClick()
            PadMapping.MIC -> pressMic(pressed)
            PadMapping.LID -> if (pressed && system == ConsoleSystem.NDS) moveLid()
            NativeEmulator.BTN_L3 -> if (system == ConsoleSystem.NDS) pressMic(pressed) else NativeEmulator.nativeSetButtonState(0, target, pressed)
            NativeEmulator.BTN_R3 -> if (system != ConsoleSystem.NDS) NativeEmulator.nativeSetButtonState(0, target, pressed) else if (pressed) nextDsLayout()
            // A DS has none, and the core would take it as half of what closes the lid
            NativeEmulator.BTN_L2 -> if (system != ConsoleSystem.NDS) NativeEmulator.nativeSetButtonState(0, target, pressed)
            else -> NativeEmulator.nativeSetButtonState(0, target, pressed)
        }
    }

    /* ---- Controllers coming and going ---- */

    private val inputManager by lazy { getSystemService(InputManager::class.java) }
    private val padListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = checkPads()
        override fun onInputDeviceRemoved(id: Int) = checkPads()
        override fun onInputDeviceChanged(id: Int) = checkPads()
    }

    private fun checkPads() {
        val before = padName
        val now = PadInput.connected(inputManager)
        padName = now
        if ((before == null) == (now == null)) return
        applyTouchMode()
        if (now != null) {
            if (!settings.hideWithPad) return
            showTouchControls(false)
            if (gameStarted) Toast.makeText(this, "$now connected, touch controls hidden", Toast.LENGTH_SHORT).show()
        } else {
            pads.releaseAll()
            setSticks(0f, 0f, 0f, 0f)
            showTouchControls(true)
            if (!gameStarted) return
            // Its battery may have run out in the middle of a jump
            if (!menuOpen && !editing) openMenu()
            Toast.makeText(this, "Controller disconnected", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showTouchControls(on: Boolean) {
        if (editing) {
            touchAfterEditing = on
            return
        }
        touchControlsVisible = on
        touchTile?.isChecked = on
        binding.virtualController.releaseAll()
        binding.virtualController.visibility = if (on) View.VISIBLE else View.GONE
        placeMenuButton()
        wakeQuickBar()
        if (system in TWO_SCREENS) applyScreenLayout()
        placePicture()
    }

    /* ---- Moving and resizing the touch controls ---- */

    private val editing get() = binding.virtualController.editing
    private var touchAfterEditing = true

    /** What is on the controls, where, and what a controller's buttons do. */
    private fun applyControls() {
        binding.virtualController.configureForSystem(system, wiiController, settings.getAb(system))
        binding.virtualController.opacity = settings.touchOpacity?.let { it / 100f }
        binding.virtualController.diagonals = settings.getDiagonals(romId, matchName)
        pads.mapping = settings.getPadMapping(system, wiiController)
        applyTouchLayout()
    }

    private fun applyTouchLayout() {
        binding.virtualController.touchLayout = settings.getTouchLayout(system, wiiController, isPortrait)
    }

    private fun setupLayoutEditor() {
        val editor = binding.layoutEditor
        val controls = binding.virtualController
        fun save() = settings.setTouchLayout(system, wiiController, isPortrait, controls.touchLayout)
        controls.onEdit = {
            save()
            refreshEditor()
        }
        editor.sizeSlider.setLabelFormatter { "${(it * 100).toInt()}%" }
        editor.opacitySlider.setLabelFormatter { "${it.toInt()}%" }
        editor.sizeSlider.addOnChangeListener { _, value, byPlayer ->
            if (byPlayer) {
                controls.editScale = value
                save()
            }
        }
        editor.opacitySlider.addOnChangeListener { _, value, byPlayer ->
            if (byPlayer) {
                settings.touchOpacity = value.toInt()
                controls.opacity = value / 100f
            }
        }
        editor.cbSnap.isChecked = settings.snapToGrid
        controls.snap = settings.snapToGrid
        editor.cbSnap.setOnCheckedChangeListener { _, on ->
            settings.snapToGrid = on
            controls.snap = on
        }
        editor.btnEditorReset.setOnClickListener {
            if (!controls.hasSelection) {
                settings.touchOpacity = null
                controls.opacity = null
            }
            controls.resetEdit()
        }
        editor.btnEditorDone.setOnClickListener { stopEditing() }
    }

    private fun refreshEditor() {
        val editor = binding.layoutEditor
        val one = binding.virtualController.hasSelection
        editor.tvEditorHint.text = if (one) "Drag to move, pinch or slide to resize. Tap an empty place to let go."
        else "Tap a control to change it. With none chosen, the size is for all of them."
        editor.btnEditorReset.text = if (one) "Reset this one" else "Reset all"
        editor.opacitySlider.value = (settings.touchOpacity ?: if (binding.virtualController.isFloating) 80 else 100).toFloat().coerceIn(15f, 100f)
        editor.sizeSlider.value = binding.virtualController.editScale.coerceIn(editor.sizeSlider.valueFrom, editor.sizeSlider.valueTo)
    }

    /** From the pause menu, so the game stands still already. */
    private fun startEditing() {
        touchAfterEditing = touchControlsVisible
        showTouchControls(true)
        binding.virtualController.editing = true
        binding.pauseMenu.root.visibility = View.GONE
        refreshEditor()
        binding.layoutEditor.root.visibility = View.VISIBLE
    }

    private fun stopEditing() {
        binding.virtualController.editing = false
        binding.layoutEditor.root.visibility = View.GONE
        showTouchControls(touchAfterEditing)
        closeMenu()
    }

    companion object {
        private const val MIC_TAP_MS = 350L
        private const val RUMBLE_MS = 700L
        private const val BAR_SHOWN_MS = 3000L
        private val TWO_SCREENS = setOf(ConsoleSystem.NDS, ConsoleSystem.N3DS)
        const val EXTRA_SYSTEM_ID = "extra_system_id"
        const val EXTRA_ROM_PATH = "extra_rom_path"
        const val EXTRA_ROM_TITLE = "extra_rom_title"
        const val EXTRA_MATCH_NAME = "extra_match_name"
        const val EXTRA_CORE_PATH = "extra_core_path"
        const val EXTRA_CORE_ID = "core_id"
        const val EXTRA_ROM_ID = "extra_rom_id"
        const val EXTRA_RESUME = "extra_resume"

        /** The same for all discs of a game: "Baten Kaitos (USA) (Disc 2)" is "baten kaitos". */
        fun discTitle(name: String) = name.lowercase().replace(Regex("""\(.*?\)|\[.*?]|\b(disc|disk|cd)\s*\d\b"""), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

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
