package com.emberdeck.emu.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Html
import android.text.method.LinkMovementMethod
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.chip.Chip
import com.emberdeck.emu.BuildConfig
import com.emberdeck.emu.R
import com.emberdeck.emu.achievements.RetroAchievements
import com.emberdeck.emu.backup.SaveBackups
import com.emberdeck.emu.core.ConsoleKeys
import com.emberdeck.emu.core.CoreManager
import com.emberdeck.emu.core.DsHome
import com.emberdeck.emu.core.Homebrew
import com.emberdeck.emu.core.GraphicsChoice
import com.emberdeck.emu.core.EmuSettings
import com.emberdeck.emu.core.ExternalCores
import com.emberdeck.emu.core.Updates
import com.emberdeck.emu.databinding.ActivityMainBinding
import com.emberdeck.emu.library.BoxArt
import com.emberdeck.emu.library.GameFolder
import com.emberdeck.emu.library.GameSorter
import com.emberdeck.emu.library.LinkedFiles
import com.emberdeck.emu.library.RomEntry
import com.emberdeck.emu.library.RomLibrary
import com.emberdeck.emu.library.Screenshots
import com.emberdeck.emu.library.formatPlayTime
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.CoreSpec
import com.emberdeck.emu.model.WiiController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var coreManager: CoreManager
    private lateinit var romLibrary: RomLibrary
    private lateinit var adapter: LibraryAdapter
    private var visibleGames: List<RomEntry> = emptyList()
    private var favoritesOnly = false
    private lateinit var gameFolder: GameFolder
    private var scanning = false
    private lateinit var backups: SaveBackups
    private var backupFailed = false
    private lateinit var boxArt: BoxArt
    private val naming = Mutex()
    private var askingAboutArt = false
    private lateinit var updates: Updates

    private var selectedFilter: ConsoleSystem? = null
    private lateinit var look: AppLook

    private val pickRomLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val res = romLibrary.importRom(uri, selectedFilter)
            res.onSuccess {
                Toast.makeText(this@HomeActivity, "Added ${it.title} (${it.system.shortName})", Toast.LENGTH_SHORT).show()
                refreshLibrary()
                nameGames()
            }.onFailure { err ->
                Toast.makeText(this@HomeActivity, err.message ?: "Failed to add ROM", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val pickFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) WelcomeActivity.useFolder(this, gameFolder, uri) {
            scanFolder(quiet = false)
            backUpQuietly()
        }
    }

    private val patches = PatchScreens(this, { romLibrary }, ::refreshLibrary) { launchRom(it) }
    private val externalCores = ExternalCoreScreens(this, { coreManager }, { romLibrary.queryFileName(it) })

    private val pickBiosLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch {
            val before = DsHome.entries.filter { it.isReady(coreManager.systemDir) }
            if (uris.size > 1) toast("Adding ${uris.size} files…")
            val told = uris.map { uri ->
                val name = romLibrary.queryFileName(uri) ?: "bios.bin"
                coreManager.importBiosFile(uri, name).getOrElse { "$name: ${it.message ?: "couldn't be added"}" }
            }
            val ready = DsHome.entries.filter { it.isReady(coreManager.systemDir) }
            withContext(Dispatchers.IO) { romLibrary.addHomeScreens(coreManager.homeScreens()) }
            refreshLibrary()
            val parts = DsHome.DSI.incomplete(coreManager.systemDir)
            val news = (ready - before.toSet()).filter { it != DsHome.DSI || parts.isEmpty() }.map { "The ${it.title} is in your library now." } +
                (if (parts.isNotEmpty() && told.any { "DSi" in it }) listOf(aboutIncomplete(parts)) else emptyList())
            if (told.size + news.size == 1) toast(told.single())
            else MaterialAlertDialogBuilder(this@HomeActivity).setTitle("Your files").setMessage((told + news).joinToString("\n\n")).setPositiveButton("OK", null).show()
        }
    }

    /** Set while the player is away choosing. */
    private var pictureFor: String? = null
    private val pickPictureLauncher = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val id = pictureFor ?: return@registerForActivityResult
        if (uri != null) lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { Screenshots.adopt(contentResolver, uri, romLibrary.coverFile(id)) } }
                .onSuccess { refreshLibrary() }
                .onFailure { toast("That picture can't be used. Try another one.") }
        }
    }

    private val pickWiiKeyLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addKeys(uri, keys::addWii, "Your Wii key is ready", "There is no Wii key in this file. Choose the keys.bin that BootMii made on your Wii.")
    }
    private val pick3dsKeysLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addKeys(uri, keys::add3ds, "Your 3DS keys are ready", "There are no 3DS keys in this file. It has to be a text file with lines like name=key.")
    }
    private val keys by lazy { ConsoleKeys(coreManager.savesDir) }

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.all { it }
        Toast.makeText(
            this,
            if (granted) "Bluetooth is allowed. Link phones from the menu inside a game."
            else "Bluetooth stays off. Linking still works over Wi-Fi.",
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        look = AppLook.applyTo(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.keepClearOfBars()

        GraphicsChoice(this).checkLastTime()
        coreManager = CoreManager(this)
        romLibrary = RomLibrary(this)
        gameFolder = GameFolder(this)
        backups = SaveBackups(this, gameFolder)
        boxArt = BoxArt(this)
        updates = Updates(this)
        pictureFor = savedInstanceState?.getString("pictureFor")
        patches.restore(savedInstanceState)
        if (savedInstanceState == null && !WelcomeActivity.wasSeen(this)) {
            startActivity(Intent(this, WelcomeActivity::class.java))
        }

        adapter = LibraryAdapter(
            screenshotOf = { romLibrary.screenshotFile(it.id) },
            boxArtOf = { game -> romLibrary.coverFile(game.id).takeIf(File::exists) ?: if (boxArt.wanted == true) boxArt.file(game) else null },
            onPlay = { launchRom(it) },
            onFavorite = {
                romLibrary.setFavorite(it.id, !it.favorite)
                refreshLibrary()
            },
            onOptions = { showGameOptions(it) }
        )
        val columns = (resources.configuration.screenWidthDp / 180).coerceAtLeast(2)
        binding.rvRoms.layoutManager = GridLayoutManager(this, columns).apply {
            spanSizeLookup = adapter.spanLookup(columns)
        }
        binding.rvRoms.adapter = adapter
        binding.etSearch.doAfterTextChanged { refreshLibrary() }
        binding.btnRandom.setOnClickListener {
            visibleGames.randomOrNull()?.let { launchRom(it) }
                ?: Toast.makeText(this, "No games here to pick from", Toast.LENGTH_SHORT).show()
        }

        setupConsoleChips()

        binding.fabAddRom.setOnClickListener { showAddGames() }
        binding.btnMainMenu.setOnClickListener { showSettings() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pictureFor", pictureFor)
        patches.save(outState)
    }

    override fun onResume() {
        super.onResume()
        if (AppLook.current(this) != look) {
            recreate()
            return
        }
        refreshLibrary() // playtime and screenshots change while a game is open
        HomebrewActivity.playNext?.let { id ->
            HomebrewActivity.playNext = null
            romLibrary.find(id)?.let(::launchRom)
        }
        showUpdate()
        if (gameFolder.isSet) scanFolder(quiet = true) else nameGames()
        backUpQuietly()
    }

    /** After every game, and once for a games folder that already holds backups. */
    private fun backUpQuietly() {
        if (!backups.isPossible) {
            getBoxArt()
            lookForUpdate()
            return
        }
        lifecycleScope.launch {
            // A fresh install in front of older backups: ask before adding to them
            if (backups.askedAbout != gameFolder.label) {
                val latest = runCatching { backups.list() }.getOrNull()?.firstOrNull()
                val offer = latest != null && !backups.hasProgress
                backups.askedAbout = gameFolder.label
                if (offer) {
                    offerRestore(latest!!)
                    return@launch
                }
            }
            getBoxArt()
            lookForUpdate()
            backups.save().onSuccess { backupFailed = false }.onFailure {
                if (!backupFailed) toast("Your saves couldn't be backed up: ${it.message}")
                backupFailed = true
            }
        }
    }

    private fun offerRestore(latest: SaveBackups.Backup) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Bring your saves back?")
            .setMessage("There is a backup from ${describeTime(latest)} in ${gameFolder.label}.")
            .setPositiveButton("Restore") { _, _ -> restore(latest) }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun describeTime(backup: SaveBackups.Backup) = DateUtils.formatDateTime(
        this, backup.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
    )

    /** For games that are new, or for all that have none if the player [asked]. */
    private fun getBoxArt(asked: Boolean = false) {
        if (!BoxArt.ALLOWED) return
        val games = romLibrary.getAllRoms()
        when (boxArt.wanted) {
            null -> if (games.isNotEmpty() && WelcomeActivity.wasSeen(this)) offerBoxArt()
            false -> return
            true -> lifecycleScope.launch {
                if (asked) toast("Looking for box art…")
                boxArt.fetch(games, retry = asked) { refreshLibrary() }.onSuccess { without ->
                    if (asked) toast(if (without == 0) "All your games have box art" else "No box art found for $without of ${games.size} games")
                }.onFailure { if (asked) toast("The box art couldn't be downloaded. Is your phone online?") }
            }
        }
    }

    private fun offerBoxArt() {
        if (!BoxArt.ALLOWED) return
        if (askingAboutArt) return
        askingAboutArt = true
        MaterialAlertDialogBuilder(this)
            .setTitle("Show box art?")
            .setMessage("Emberdeck can download pictures of your games' boxes from the libretro collection on GitHub. That uses about 0.4 MB for each game.")
            .setPositiveButton("Yes") { _, _ ->
                boxArt.wanted = true
                getBoxArt(asked = true)
            }
            .setNegativeButton("No") { _, _ ->
                boxArt.wanted = false
                refreshLibrary()
            }
            .setOnDismissListener { askingAboutArt = false }
            .show()
    }

    /** Once a day at most. The question comes after the one about box art, so there is only one at a time. */
    private fun lookForUpdate() {
        if (!Updates.ALLOWED) return
        if (updates.wanted == null) {
            if (WelcomeActivity.wasSeen(this) && boxArt.wanted != null && !askingAboutArt && !askingAboutUpdates) offerUpdates()
        } else if (updates.isDue) lifecycleScope.launch {
            updates.look()
            showUpdate()
        }
    }

    private var askingAboutUpdates = false

    private fun offerUpdates() {
        askingAboutUpdates = true
        MaterialAlertDialogBuilder(this)
            .setTitle("Tell you about new versions?")
            .setMessage("Emberdeck can look on GitHub once a day. GitHub then sees your internet address, as if you visited its website. You can change this in Settings.")
            .setPositiveButton("Yes") { _, _ -> setUpdates(true) }
            .setNegativeButton("No") { _, _ -> setUpdates(false) }
            .setOnDismissListener { askingAboutUpdates = false }
            .show()
    }

    private fun setUpdates(on: Boolean) {
        updates.wanted = on
        showUpdate()
        if (on) lifecycleScope.launch {
            updates.look().onSuccess { if (!it) toast("You have the newest version") }
                .onFailure { toast("GitHub can't be reached. Emberdeck will try again later.") }
            showUpdate()
        }
    }

    private fun showUpdate() {
        val release = updates.found
        binding.updateBar.visibility = if (release == null) View.GONE else View.VISIBLE
        if (release == null) return
        binding.tvUpdate.text = "Emberdeck ${Updates.name(release.version)} is out"
        binding.btnUpdate.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Emberdeck ${Updates.name(release.version)}")
                .setMessage(listOf(release.news, "Download it from GitHub and install it over this version. Your games and saves stay.").filter { it.isNotEmpty() }.joinToString("\n\n"))
                .setPositiveButton("Open GitHub") { _, _ ->
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.page))) }.onFailure { toast("There is no browser on this phone") }
                }
                .setNegativeButton("Later", null)
                .setNeutralButton("Skip this one") { _, _ ->
                    updates.hide(release)
                    showUpdate()
                }
                .show()
        }
    }

    private fun showSettings() {
        val settings = EmuSettings(this)
        val account = RetroAchievements(this)
        ActionSheet.show(this, "Settings", listOfNotNull(
            SheetRow(R.drawable.ic_palette, "Style", "Themes, button skins and app icons") { startActivity(Intent(this, StyleActivity::class.java)) },
            SheetRow.heading("Games"),
            SheetRow(R.drawable.ic_folder, "Games folder", if (gameFolder.isSet) gameFolder.label else "Not chosen yet") { showAddGames() },
            if (!BoxArt.ALLOWED) null else SheetRow(R.drawable.ic_image, "Box art", if (boxArt.wanted == true) "On" else "Off") { offerBoxArt() },
            SheetRow(R.drawable.ic_backup, "Save backups", if (backups.isPossible) "After every game" else "Needs a games folder") { showBackups() },
            SheetRow.heading("Playing"),
            SheetRow(R.drawable.ic_vibration, "Vibration", on = settings.haptics) { settings.haptics = it },
            SheetRow(R.drawable.ic_gamepad, "Controller buttons", "Choose what each one does") { PadRemap.choose(this) },
            if (!BuildConfig.HAS_3DS_AND_WII) null else SheetRow(R.drawable.ic_mii, "Miis", "Make them here, and pick one when a 3DS game asks") { startActivity(Intent(this, MiiActivity::class.java)) },
            SheetRow(R.drawable.ic_eye, "Hide touch controls", "While a controller is connected", on = settings.hideWithPad) { settings.hideWithPad = it },
            SheetRow(R.drawable.ic_glow, "Ambient glow", "Around the picture when no console body is shown", on = settings.ambientGlow) { settings.ambientGlow = it },
            SheetRow(R.drawable.ic_trophy, "RetroAchievements", if (account.isSignedIn) "Signed in as ${account.user}" else "Not signed in") { showAchievementAccount() },
            SheetRow(R.drawable.ic_bluetooth, "Bluetooth link play", "Allow it for trading between phones") { requestMultiplayerPermissions() },
            SheetRow.heading("App"),
            SheetRow(R.drawable.ic_chip, CORES_TITLE, "What runs the games") { showCoreManager() },
            SheetRow(R.drawable.ic_help, "Tutorial") { startActivity(Intent(this, WelcomeActivity::class.java)) },
            if (!Updates.ALLOWED) null else SheetRow(R.drawable.ic_backup, "Look for new versions", "Once a day, on GitHub. This is ${BuildConfig.VERSION_NAME}.", on = updates.wanted == true) { setUpdates(it) },
            SheetRow(R.drawable.ic_info, "About & legal") { showAbout() }
        ))
    }

    private fun showBackups() {
        if (!backups.isPossible) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Save backups")
                .setMessage("Choose a games folder first. Backups go into a \"${SaveBackups.FOLDER}\" folder there, and stay on your phone if you remove Emberdeck.")
                .setPositiveButton("Choose folder") { _, _ -> pickFolderLauncher.launch(WelcomeActivity.START_FOLDER) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        lifecycleScope.launch {
            val found = runCatching { backups.list() }.getOrElse {
                toast("${gameFolder.label} can't be read. If you moved or renamed it, choose it again.")
                return@launch
            }
            val last = found.firstOrNull()?.let { "Last backup: ${describeTime(it)}" } ?: "No backup yet"
            MaterialAlertDialogBuilder(this@HomeActivity)
                .setTitle("Save backups")
                .setMessage(
                    "$last\n\nYour saves are copied to ${gameFolder.label}/${SaveBackups.FOLDER} each time you leave a game. " +
                        "Games and BIOS files aren't included."
                )
                .setPositiveButton("Back up now") { _, _ -> backUpNow() }
                .setNegativeButton("Close", null)
                .apply { if (found.isNotEmpty()) setNeutralButton("Restore…") { _, _ -> pickBackup(found) } }
                .show()
        }
    }

    private fun backUpNow() {
        lifecycleScope.launch {
            val busy = showBusy("Backing up", "Copying your saves…")
            val result = backups.save(always = true)
            busy.dismiss()
            result.onSuccess { toast(if (it) "Your saves are backed up" else "There are no saves yet") }
                .onFailure { toast("Your saves couldn't be backed up: ${it.message}") }
        }
    }

    private fun pickBackup(found: List<SaveBackups.Backup>) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Restore which backup?")
            .setItems(found.map(::describeTime).toTypedArray()) { _, which -> confirmRestore(found[which]) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmRestore(backup: SaveBackups.Backup) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Go back to ${describeTime(backup)}?")
            .setMessage("Games in this backup return to how they were then. Your saves of today are backed up first, so you can undo this.\n\nSave states of DS, 3DS and Wii games are only kept as they are now, so those on this phone stay.")
            .setPositiveButton("Restore") { _, _ -> restore(backup) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun restore(backup: SaveBackups.Backup) {
        lifecycleScope.launch {
            val busy = showBusy("Restoring", "Putting your saves back…")
            val result = backups.restore(backup)
            busy.dismiss()
            refreshLibrary()
            result.onSuccess {
                toast("Your saves are back")
                if (AppLook.current(this@HomeActivity) != look) recreate()
                scanFolder(quiet = true)
            }.onFailure {
                MaterialAlertDialogBuilder(this@HomeActivity)
                    .setTitle("The backup couldn't be restored")
                    .setMessage(it.message)
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun showBusy(title: String, text: String): AlertDialog {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_download_progress, null)
        view.findViewById<TextView>(R.id.tvDownloadStatus).text = text
        view.findViewById<ProgressBar>(R.id.progressBar).isIndeterminate = true
        return MaterialAlertDialogBuilder(this).setTitle(title).setView(view).setCancelable(false).show()
    }

    private fun showAchievementAccount() {
        val account = RetroAchievements(this)
        if (account.isSignedIn) {
            MaterialAlertDialogBuilder(this)
                .setTitle("RetroAchievements")
                .setMessage("Signed in as ${account.user}. You earn achievements in games of most consoles, but not 3DS, GameCube, Wii and Game & Watch, while you're online.")
                .setPositiveButton("OK", null)
                .setNegativeButton("Sign out") { _, _ -> account.signOut() }
                .show()
            return
        }
        val pad = (22 * resources.displayMetrics.density).toInt()
        val name = EditText(this).apply {
            setTextColor(lookColor(R.attr.textPrimary))
            hint = "User name"
            isSingleLine = true
        }
        val password = EditText(this).apply {
            setTextColor(lookColor(R.attr.textPrimary))
            hint = "Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, 0)
            addView(TextView(context).apply { text = "Earn achievements in classic games, with your free account from retroachievements.org. Your password isn't kept on this phone." })
            addView(name)
            addView(password)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("RetroAchievements")
            .setView(form)
            .setPositiveButton("Sign in", null)
            .setNegativeButton("Cancel", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { button ->
            if (name.text.isBlank() || password.text.isEmpty()) return@setOnClickListener
            button.isEnabled = false
            lifecycleScope.launch {
                account.signIn(name.text.toString().trim(), password.text.toString()).onSuccess {
                    dialog.dismiss()
                    toast("Welcome, $it! Achievements are on from the next game you open.")
                }.onFailure {
                    button.isEnabled = true
                    toast(if (it is java.io.IOException) "RetroAchievements can't be reached. Is your phone online?" else it.message.orEmpty())
                }
            }
        }
    }

    private fun showAbout() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.app_name)
            .setMessage(getString(R.string.about_text) + getString(R.string.about_external_cores))
            .setPositiveButton("Close", null)
            .setNeutralButton("Privacy policy") { _, _ -> showPrivacyPolicy() }
            .show()
    }

    /** The same page that is on the web. */
    private fun showPrivacyPolicy() {
        val page = assets.open("privacy.html").use { it.readBytes().decodeToString() }
        val dialog = MaterialAlertDialogBuilder(this)
            .setMessage(Html.fromHtml(page.substringAfter("<body>").substringBefore("</body>"), Html.FROM_HTML_MODE_LEGACY))
            .setPositiveButton("Close", null)
            .show()
        dialog.findViewById<TextView>(android.R.id.message)?.movementMethod = LinkMovementMethod.getInstance()
    }

    private fun showAddGames() {
        val rows = buildList {
            if (gameFolder.isSet) {
                add(SheetRow(R.drawable.ic_search, "Look for new games now") { scanFolder(quiet = false) })
            }
            add(SheetRow(R.drawable.ic_folder, if (gameFolder.isSet) "Change the games folder" else "Choose a games folder",
                if (gameFolder.isSet) "" else "Best for many games. New ones show up by themselves.") {
                pickFolderLauncher.launch(WelcomeActivity.START_FOLDER)
            })
            add(SheetRow(R.drawable.ic_plus, "Copy one game into the app") { pickRomLauncher.launch(arrayOf("*/*")) })
            if (Homebrew.ALLOWED) add(SheetRow(R.drawable.ic_gamepad, "Get homebrew games", "Free and open source, made by fans of these consoles") {
                startActivity(Intent(this@HomeActivity, HomebrewActivity::class.java))
            })
            add(SheetRow(R.drawable.ic_patch, "Patch a game", "For fan translations and changed games") { patches.chooseGame() })
            add(SheetRow(R.drawable.ic_eye, "Show the games I hid") {
                val n = romLibrary.unhideAll()
                toast(if (n == 0) "No hidden games" else "$n ${if (n == 1) "game is" else "games are"} back")
                refreshLibrary()
            })
        }
        ActionSheet.show(this, "Add games", rows, if (gameFolder.isSet) "Games folder: ${gameFolder.label}" else "")
    }

    /** [quiet] speaks up only if there is something new. */
    private fun scanFolder(quiet: Boolean) {
        if (!gameFolder.isSet || scanning) return
        if (!gameFolder.isReadable) {
            if (!quiet) toast("Access to the games folder is gone. Please choose it again.")
            return
        }
        scanning = true
        binding.scanProgress.visibility = if (quiet) View.INVISIBLE else View.VISIBLE
        lifecycleScope.launch {
            val result = romLibrary.scan(gameFolder)
            scanning = false
            binding.scanProgress.visibility = View.INVISIBLE
            result.onSuccess { scan ->
                refreshLibrary()
                nameGames()
                if (scan.added > 0 || !quiet) toast(GameSorter.describe(scan, gameFolder.label))
            }.onFailure {
                if (!quiet) toast("${gameFolder.label} can't be read. If you moved or renamed it, choose it again.")
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun showGameOptions(entry: RomEntry) {
        val hasPicture = romLibrary.coverFile(entry.id).exists()
        val own = EmuSettings(this, entry.id)
        ActionSheet.show(this, entry.label, listOfNotNull(
            SheetRow(R.drawable.ic_play, "Start from the title screen") { launchRom(entry, resume = false) },
            SheetRow(R.drawable.ic_heart, if (entry.favorite) "Remove from favorites" else "Add to favorites") {
                romLibrary.setFavorite(entry.id, !entry.favorite)
                refreshLibrary()
            },
            SheetRow(R.drawable.ic_edit, "Rename") { showRename(entry) },
            if (entry.system.detailOption == null) null
            else SheetRow(R.drawable.ic_image, "3D detail", own.getOwnDetail(entry.system).let { if (it == null) usualDetail(entry.system) else "${ConsoleSystem.detailName(it)}, only for this game" }) { chooseDetail(entry) },
            if (!own.onlyThisGame) null else SheetRow(R.drawable.ic_reset, "Forget its own settings", "It follows the other ${entry.system.shortName} games again") {
                own.onlyThisGame = false
                toast("${entry.label} follows the other ${entry.system.shortName} games again")
            },
            if (own.getCoreOptions(entry.system).isEmpty()) null
            else SheetRow(R.drawable.ic_reset, "Reset its options", "If it no longer starts with what you changed under All options") {
                own.resetCoreOptions(entry.system)
                toast("Back to the usual options")
            },
            if (entry.system !in RomLibrary.PATCHABLE || DsHome.of(entry.path) != null) null
            else SheetRow(R.drawable.ic_patch, "Apply a patch", "Makes a changed copy from an IPS, UPS, BPS or xdelta file") { patches.choosePatch(entry) },
            SheetRow(R.drawable.ic_image, if (hasPicture) "Change the picture" else "Choose a picture", if (hasPicture) "" else "From your photos") {
                pictureFor = entry.id
                pickPictureLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            if (!hasPicture) null else SheetRow(R.drawable.ic_reset, "Go back to the automatic picture") {
                romLibrary.coverFile(entry.id).delete()
                refreshLibrary()
            },
            if (entry.address == null) SheetRow(R.drawable.ic_delete, "Delete game") { confirmDelete(entry) }
            else SheetRow(R.drawable.ic_eye, "Hide from the library", "The file stays in your games folder") {
                romLibrary.hide(entry.id)
                refreshLibrary()
                toast("Hidden. The file is still in your games folder.")
            }
        ), entry.system.displayName)
    }

    private fun usualDetail(system: ConsoleSystem) = "${ConsoleSystem.detailName(EmuSettings(this).getDetail(system))}, like all ${system.shortName} games"

    /** From here too, as a game may be too slow or crash with what it has. */
    private fun chooseDetail(entry: RomEntry) {
        val own = EmuSettings(this, entry.id)
        val choices = listOf(null) + entry.system.details
        val names = choices.map { if (it == null) usualDetail(entry.system) else ConsoleSystem.detailName(it) }
        MaterialAlertDialogBuilder(this)
            .setTitle("3D detail for ${entry.label}")
            .setSingleChoiceItems(names.toTypedArray(), choices.indexOf(own.getOwnDetail(entry.system))) { dialog, i ->
                own.setOwnDetail(entry.system, choices[i])
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRename(entry: RomEntry) {
        val pad = (22 * resources.displayMetrics.density).toInt()
        val name = EditText(this).apply {
            setTextColor(lookColor(R.attr.textPrimary))
            setText(entry.label)
            isSingleLine = true
            selectAll()
        }
        fun use(text: String?) {
            romLibrary.rename(entry.id, text)
            refreshLibrary()
            romLibrary.getAllRoms().firstOrNull { it.id == entry.id }?.takeIf { it.official == null }?.let(boxArt::forget)
            getBoxArt()
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Rename")
            .setMessage("Only the name in Emberdeck changes, not the file.")
            .setView(FrameLayout(this).apply {
                setPadding(pad, 0, pad, 0)
                addView(name)
            })
            .setPositiveButton("Save") { _, _ -> use(name.text.toString()) }
            .setNeutralButton("Automatic") { _, _ -> use(null) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Recognises new games by their content, then gets the box art that goes with them. */
    private fun nameGames() {
        lifecycleScope.launch {
            if (!naming.tryLock()) return@launch
            val named = try {
                romLibrary.identify()
            } finally {
                naming.unlock()
            }
            named.forEach(boxArt::forget)
            if (named.isNotEmpty()) refreshLibrary()
            getBoxArt()
        }
    }

    private fun confirmDelete(entry: RomEntry) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete game?")
            .setMessage("'${entry.label}' will be removed from your library. Your saves are kept.")
            .setPositiveButton("Delete") { _, _ ->
                romLibrary.deleteRom(entry)
                refreshLibrary()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setupConsoleChips() {
        val group = binding.chipGroupSystems
        group.removeAllViews()

        val allChip = Chip(this).apply {
            text = "All"
            isCheckable = true
            isChecked = true
            setOnClickListener {
                selectedFilter = null
                favoritesOnly = false
                refreshLibrary()
            }
        }
        group.addView(allChip)

        val favoritesChip = Chip(this).apply {
            text = "Favorites"
            setChipIconResource(R.drawable.ic_heart)
            chipIconTint = android.content.res.ColorStateList.valueOf(lookColor(R.attr.ember))
            isCheckedIconVisible = false
            isCheckable = true
            setOnClickListener {
                selectedFilter = null
                favoritesOnly = true
                refreshLibrary()
            }
        }
        group.addView(favoritesChip)

        for (sys in ConsoleSystem.available) {
            val chip = Chip(this).apply {
                text = sys.shortName
                isCheckable = true
                setOnClickListener {
                    selectedFilter = sys
                    favoritesOnly = false
                    refreshLibrary()
                }
            }
            group.addView(chip)
        }
    }

    private fun refreshLibrary() {
        val all = romLibrary.getAllRoms()
        val query = binding.etSearch.text.toString().trim()
        visibleGames = all.filter {
            (selectedFilter == null || it.system == selectedFilter) &&
                (!favoritesOnly || it.favorite) &&
                (it.label.contains(query, ignoreCase = true) || it.title.contains(query, ignoreCase = true))
        }
        val filtered = selectedFilter != null || favoritesOnly || query.isNotEmpty()
        val hero = if (filtered) null else all.filter { it.lastPlayedAt > 0 }.maxByOrNull { it.lastPlayedAt }
        adapter.submit(hero, visibleGames)

        binding.tvSubtitle.text = if (all.isEmpty()) "Your games, one place" else
            "${all.size} ${if (all.size == 1) "game" else "games"} • ${formatPlayTime(all.sumOf { it.playSeconds })} played"
        val empty = visibleGames.isEmpty()
        binding.emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        binding.rvRoms.visibility = if (empty) View.GONE else View.VISIBLE
        binding.tvEmptyTitle.text = if (all.isEmpty()) "No games in your library" else "No matching games"
        binding.tvEmptyHint.text = if (all.isEmpty()) getString(R.string.empty_library_hint)
        else "Try another console or search."
    }

    private fun launchRom(entry: RomEntry, resume: Boolean = true, tryAnyway: Boolean = false) {
        val parts = if (tryAnyway) emptyList() else DsHome.of(entry.path)?.incomplete(coreManager.systemDir).orEmpty()
        if (parts.isNotEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(DsHome.DSI.title)
                .setMessage(aboutIncomplete(parts))
                .setPositiveButton("Import files") { _, _ -> pickBiosLauncher.launch(arrayOf("*/*")) }
                .setNegativeButton("Close", null)
                .setNeutralButton("Try anyway") { _, _ -> launchRom(entry, resume, tryAnyway = true) }
                .show()
            return
        }
        if (entry.system == ConsoleSystem.WII) {
            entry.address?.let { LinkedFiles.register(this, entry.path, Uri.parse(it)) }
            val type = File(entry.path).extension
            val open = { LinkedFiles.openStream(entry.path) }
            if (!BuildConfig.HAS_3DS_AND_WII && WiiController.isWiiDisc(type, open) == true) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("This is a Wii game")
                    .setMessage("This version of Emberdeck plays GameCube games, but not Wii games.")
                    .setPositiveButton("OK", null)
                    .show()
                return
            }
            if (!keys.hasWii && WiiController.needsKey(type, open)) {
                showWiiKey("${entry.label} is encrypted, so it needs your Wii key.\n\n")
                return
            }
        }
        val core = coreManager.getCoreForGame(entry.system, entry.saves, EmuSettings(this).getCore(entry.id))
        val coreFile = core?.let(coreManager::getCoreFile)
        if (coreFile == null) {
            externalCores.offerMissing(entry.system, ::showCoreManager) { launchRom(entry, resume) }
            return
        }

        if (entry.system == ConsoleSystem.WII && !coreManager.isDolphinSysInstalled()) {
            downloadDolphinSysWithDialog {
                launchRom(entry, resume)
            }
            return
        }

        val intent = Intent(this, EmulatorActivity::class.java).apply {
            putExtra(EmulatorActivity.EXTRA_SYSTEM_ID, entry.system.id)
            putExtra(EmulatorActivity.EXTRA_ROM_PATH, entry.path)
            putExtra(EmulatorActivity.EXTRA_ROM_TITLE, entry.label)
            putExtra(EmulatorActivity.EXTRA_MATCH_NAME, entry.matchName)
            putExtra(EmulatorActivity.EXTRA_CORE_PATH, coreFile.absolutePath)
            putExtra(EmulatorActivity.EXTRA_CORE_ID, core.id)
            putExtra(EmulatorActivity.EXTRA_ROM_ID, entry.id)
            putExtra(EmulatorActivity.EXTRA_RESUME, resume)
        }
        startActivity(intent)
    }

    private fun showCoreManager() {
        val rows = mutableListOf<SheetRow>()
        for (system in ConsoleSystem.available) {
            for (core in system.cores) {
                if (!ExternalCores.ALLOWED && !coreManager.isBundled(core)) continue
                val status = when {
                    coreManager.isImported(core) -> "Imported"
                    coreManager.isBundled(core) -> "Built in"
                    coreManager.isCoreInstalled(core) -> "Downloaded"
                    else -> "Not installed"
                }
                val link = if (core.supportsLink) " • link play" else ""
                rows += SheetRow(R.drawable.ic_chip, "${system.shortName}: ${core.displayName}", status + link, tint = system.accentColorHex.toInt()) {
                    showCoreActions(system, core)
                }
            }
        }
        rows += SheetRow.heading("Files")
        if (ExternalCores.ALLOWED) {
            val ready = coreManager.isDolphinSysInstalled()
            rows += SheetRow(R.drawable.ic_save, "Wii system files", if (ready) "Installed" else "Needed for Wii games") {
                downloadDolphinSysWithDialog {}
            }
        }
        if (BuildConfig.HAS_3DS_AND_WII) {
            rows += SheetRow(R.drawable.ic_key, "Wii key", if (keys.hasWii) "Added" else "Needed for most Wii games") { showWiiKey() }
            rows += SheetRow(R.drawable.ic_key, "3DS keys", if (keys.has3ds) "Added" else "Optional") { show3dsKeys() }
        }
        rows += SheetRow(R.drawable.ic_folder, "Import BIOS files", "Optional, for GB, GBA, DS and DSi. You can pick several at once") { pickBiosLauncher.launch(arrayOf("*/*")) }
        for (home in DsHome.entries) {
            val status = when {
                !home.isReady(coreManager.systemDir) -> "Needs files from your own console"
                home.incomplete(coreManager.systemDir).isNotEmpty() -> "Your BIOS files are incomplete"
                else -> "Ready to start"
            }
            rows += SheetRow(R.drawable.ic_chip, home.title, "With PictoChat. $status") { showHomeScreen(home) }
        }
        ActionSheet.show(this, CORES_TITLE, rows)
    }

    private fun aboutIncomplete(parts: List<String>) =
        "The DSi home screen probably can't start yet. " +
            (if (parts.size == 1) "This file is" else "These files are") + " only partly there, as in most copies:\n\n" +
            parts.joinToString("\n") { "• $it" } +
            "\n\nThe part that starts the menu is missing. You need complete copies from your DSi, or its boot2 key as a file of 16 bytes." +
            (if (DsHome.DS.isReady(coreManager.systemDir)) " The DS home screen works without this." else "")

    private fun showHomeScreen(home: DsHome) {
        val missing = home.missing(coreManager.systemDir)
        if (missing.isEmpty()) {
            romLibrary.addHomeScreens(coreManager.homeScreens())
            refreshLibrary()
            romLibrary.getAllRoms().firstOrNull { DsHome.of(it.path) == home }?.let(::launchRom)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(home.title)
            .setMessage(
                "This is the console's own software, so it needs copies of the files in your own console. Still missing:\n\n" +
                    missing.joinToString("\n") { "• $it" } + "\n\nThe files stay on this phone and aren't in your save backups."
            )
            .setPositiveButton("Import files") { _, _ -> pickBiosLauncher.launch(arrayOf("*/*")) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showWiiKey(reason: String = "") = showKeys(
        "Your Wii key",
        reason + "Emberdeck comes without keys, so you add the one from your own Wii. It's in the keys.bin file that BootMii " +
            "saves when you back up your console.\n\nGames in RVZ files and GameCube games don't need a key.",
        keys.hasWii, pickWiiKeyLauncher, keys::removeWii
    )

    private fun show3dsKeys() = showKeys(
        "Your 3DS keys",
        "Decrypted 3DS games play without keys. A few extras, like Amiibo, need the keys of your own 3DS, in a keys.txt file.\n\n" +
            "Encrypted 3DS games don't work, even with keys.",
        keys.has3ds, pick3dsKeysLauncher, keys::remove3ds
    )

    private fun showKeys(title: String, text: String, added: Boolean, picker: ActivityResultLauncher<Array<String>>, remove: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage("$text\n\nKeys stay on this phone and aren't in your save backups.")
            .setPositiveButton(if (added) "Replace" else "Add your keys") { _, _ -> picker.launch(arrayOf("*/*")) }
            .setNegativeButton("Close", null)
            .apply { if (added) setNeutralButton("Remove") { _, _ -> remove(); toast("Removed") } }
            .show()
    }

    private fun addKeys(uri: Uri, add: (ByteArray) -> Boolean, done: String, wrong: String) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val buffer = ByteArrayOutputStream()
                    contentResolver.openInputStream(uri)!!.use { input ->
                        val part = ByteArray(8192)
                        while (buffer.size() <= ConsoleKeys.MAX_SIZE) {
                            val n = input.read(part)
                            if (n < 0) break
                            buffer.write(part, 0, n)
                        }
                    }
                    buffer.size() <= ConsoleKeys.MAX_SIZE && add(buffer.toByteArray()) // not a whole game by mistake
                }.getOrDefault(false)
            }
            toast(if (ok) done else wrong)
        }
    }

    private fun showCoreActions(system: ConsoleSystem, core: CoreSpec) {
        val rows = externalCores.actions(core).map { (label, action) -> SheetRow(R.drawable.ic_save, label) { action() } }
        ActionSheet.show(this, "${system.shortName}: ${core.displayName}", rows, core.note)
    }

    private fun downloadDolphinSysWithDialog(onComplete: () -> Unit) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_download_progress, null)
        val tvStatus = view.findViewById<TextView>(R.id.tvDownloadStatus)
        val progressBar = view.findViewById<ProgressBar>(R.id.progressBar)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Getting ${ConsoleSystem.WII.shortName} games ready")
            .setView(view)
            .setCancelable(false)
            .show()

        lifecycleScope.launch {
            val res = coreManager.setUpDolphinSys { pct, msg ->
                runOnUiThread {
                    progressBar.progress = pct
                    tvStatus.text = msg
                }
            }
            dialog.dismiss()
            res.onSuccess {
                onComplete()
            }.onFailure { err ->
                MaterialAlertDialogBuilder(this@HomeActivity)
                    .setTitle("${ConsoleSystem.WII.shortName} support couldn't be set up")
                    .setMessage(err.message ?: "Network error")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun requestMultiplayerPermissions() {
        // Only paired phones are used, so nothing has to be searched for. Older versions don't ask.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) btPermissionLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
        else toast("Bluetooth is already allowed.")
    }

    private companion object {
        val CORES_TITLE = if (BuildConfig.HAS_3DS_AND_WII) "Cores, BIOS & keys" else "Cores & BIOS files"
    }
}
