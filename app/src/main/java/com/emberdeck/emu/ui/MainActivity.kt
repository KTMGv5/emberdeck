package com.emberdeck.emu.ui

import android.Manifest
import android.content.Intent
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.chip.Chip
import com.emberdeck.emu.R
import com.emberdeck.emu.achievements.RetroAchievements
import com.emberdeck.emu.backup.SaveBackups
import com.emberdeck.emu.core.CoreManager
import com.emberdeck.emu.core.EmuSettings
import com.emberdeck.emu.core.ExternalCores
import com.emberdeck.emu.databinding.ActivityMainBinding
import com.emberdeck.emu.library.BoxArt
import com.emberdeck.emu.library.GameFolder
import com.emberdeck.emu.library.GameSorter
import com.emberdeck.emu.library.RomEntry
import com.emberdeck.emu.library.RomLibrary
import com.emberdeck.emu.library.formatPlayTime
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.CoreSpec
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

class MainActivity : AppCompatActivity() {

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

    private var selectedFilter: ConsoleSystem? = null

    private val pickRomLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val res = romLibrary.importRom(uri, selectedFilter)
            res.onSuccess {
                Toast.makeText(this@MainActivity, "Added ${it.title} (${it.system.shortName})", Toast.LENGTH_SHORT).show()
                refreshLibrary()
                nameGames()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, err.message ?: "Failed to add ROM", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val pickFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) WelcomeActivity.useFolder(this, gameFolder, uri) {
            scanFolder(quiet = false)
            backUpQuietly()
        }
    }

    private val externalCores = ExternalCoreScreens(this, { coreManager }, { romLibrary.queryFileName(it) })

    private val pickBiosLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val name = romLibrary.queryFileName(uri) ?: "bios.bin"
        lifecycleScope.launch {
            val res = coreManager.importBiosFile(uri, name)
            res.onSuccess {
                Toast.makeText(this@MainActivity, "BIOS imported: ${it.name}", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, err.message ?: "BIOS import failed", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.all { it }
        Toast.makeText(
            this,
            if (granted) "Bluetooth permissions granted for DS/GBA local trading!"
            else "Some Bluetooth permissions were denied.",
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.keepClearOfBars()

        coreManager = CoreManager(this)
        romLibrary = RomLibrary(this)
        gameFolder = GameFolder(this)
        backups = SaveBackups(this, gameFolder)
        boxArt = BoxArt(this)
        if (savedInstanceState == null && !WelcomeActivity.wasSeen(this)) {
            startActivity(Intent(this, WelcomeActivity::class.java))
        }

        adapter = LibraryAdapter(
            screenshotOf = { romLibrary.screenshotFile(it.id) },
            boxArtOf = { if (boxArt.wanted == true) boxArt.file(it) else null },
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
        binding.btnMainMenu.setOnClickListener { showMainMenu() }
    }

    override fun onResume() {
        super.onResume()
        refreshLibrary() // playtime and screenshots change while a game is open
        if (gameFolder.isSet) scanFolder(quiet = true) else nameGames()
        backUpQuietly()
    }

    /** After every game, and once for a games folder that already holds backups. */
    private fun backUpQuietly() {
        if (!backups.isPossible) {
            getBoxArt()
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

    private fun showMainMenu() {
        val actions = listOf<Pair<String, () -> Unit>>(
            "Save backups" to ::showBackups,
            "Box art" to ::offerBoxArt,
            "RetroAchievements" to ::showAchievementAccount,
            "Cores & BIOS files" to ::showCoreManagerDialog,
            "Allow Bluetooth for link play" to ::requestMultiplayerPermissions,
            "Tutorial" to { startActivity(Intent(this, WelcomeActivity::class.java)) },
            "About & legal" to ::showAbout
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.app_name)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton("Close", null)
            .show()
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
            MaterialAlertDialogBuilder(this@MainActivity)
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
            .setMessage("Games in this backup return to how they were then. Your saves of today are backed up first, so you can undo this.")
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
                scanFolder(quiet = true)
            }.onFailure {
                MaterialAlertDialogBuilder(this@MainActivity)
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
                .setMessage("Signed in as ${account.user}. You earn achievements in NES, SNES, Game Boy, GBA and DS games while you're online.")
                .setPositiveButton("OK", null)
                .setNegativeButton("Sign out") { _, _ -> account.signOut() }
                .show()
            return
        }
        val pad = (22 * resources.displayMetrics.density).toInt()
        val name = EditText(this).apply {
            hint = "User name"
            isSingleLine = true
        }
        val password = EditText(this).apply {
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
        val pick = { pickFolderLauncher.launch(WelcomeActivity.START_FOLDER) }
        val actions = buildList<Pair<String, () -> Unit>> {
            if (gameFolder.isSet) {
                add("Look for new games now" to { scanFolder(quiet = false) })
                add("Change the games folder" to pick)
            } else {
                add("Choose a games folder" to pick)
            }
            add("Copy one game into the app" to { pickRomLauncher.launch(arrayOf("*/*")) })
            add("Show the games I hid" to {
                val n = romLibrary.unhideAll()
                toast(if (n == 0) "No hidden games" else "$n ${if (n == 1) "game is" else "games are"} back")
                refreshLibrary()
            })
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (gameFolder.isSet) "Games folder: ${gameFolder.label}" else "Add games")
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton("Close", null)
            .show()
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
        val actions = arrayOf(
            "Start from the title screen",
            if (entry.favorite) "Remove from favorites" else "Add to favorites",
            if (entry.address == null) "Delete game" else "Hide from the library",
            "Rename"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(entry.label)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> launchRom(entry, resume = false)
                    1 -> {
                        romLibrary.setFavorite(entry.id, !entry.favorite)
                        refreshLibrary()
                    }
                    2 -> if (entry.address == null) confirmDelete(entry) else {
                        romLibrary.hide(entry.id)
                        refreshLibrary()
                        toast("Hidden. The file is still in your games folder.")
                    }
                    3 -> showRename(entry)
                }
            }
            .show()
    }

    private fun showRename(entry: RomEntry) {
        val pad = (22 * resources.displayMetrics.density).toInt()
        val name = EditText(this).apply {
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
            text = "♥ Favorites"
            isCheckable = true
            setOnClickListener {
                selectedFilter = null
                favoritesOnly = true
                refreshLibrary()
            }
        }
        group.addView(favoritesChip)

        for (sys in ConsoleSystem.entries) {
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
                it.label.contains(query, ignoreCase = true) || it.title.contains(query, ignoreCase = true)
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

    private fun launchRom(entry: RomEntry, resume: Boolean = true) {
        val core = coreManager.getCoreForGame(entry.system, entry.path, EmuSettings(this).getCore(entry.id))
        val coreFile = core?.let(coreManager::getCoreFile)
        if (coreFile == null) {
            externalCores.offerMissing(entry.system, ::showCoreManagerDialog) { launchRom(entry, resume) }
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

    private fun showCoreManagerDialog() {
        val items = mutableListOf<Pair<ConsoleSystem, CoreSpec>>()
        val labels = mutableListOf<String>()

        for (sys in ConsoleSystem.entries) {
            for (core in sys.cores) {
                if (!ExternalCores.ALLOWED && !coreManager.isBundled(core)) continue
                items.add(sys to core)
                val status = when {
                    coreManager.isImported(core) -> "✓ Imported"
                    coreManager.isBundled(core) -> "✓ Built in"
                    coreManager.isCoreInstalled(core) -> "✓ Installed"
                    else -> "⬇ Missing"
                }
                val badges = buildList {
                    if (core.supportsHwGl) add("GL3")
                    if (core.supportsLink) add("Link")
                }.joinToString(",")
                val badgeText = if (badges.isNotEmpty()) " [$badges]" else ""
                labels.add("${sys.shortName} — ${core.displayName}$badgeText  ($status)")
            }
        }
        if (ExternalCores.ALLOWED) {
            val dolphinSysStatus = if (coreManager.isDolphinSysInstalled()) "✓ Installed" else "⬇ Required for Wii"
            labels.add("⬇ Dolphin system files (Wii/GC)  ($dolphinSysStatus)")
        }
        labels.add("📁 Import BIOS / System File (NDS/GBA/GBC...)")

        MaterialAlertDialogBuilder(this)
            .setTitle("Cores & BIOS (${coreManager.activeAbi})")
            .setItems(labels.toTypedArray()) { _, idx ->
                when (idx) {
                    labels.lastIndex -> pickBiosLauncher.launch(arrayOf("*/*"))
                    items.size -> downloadDolphinSysWithDialog {}
                    else -> {
                        val (sys, core) = items[idx]
                        showCoreActionDialog(sys, core)
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showCoreActionDialog(system: ConsoleSystem, core: CoreSpec) {
        val actions = externalCores.actions(core)
        val noteView = TextView(this).apply {
            text = "${core.note}\nMultiplayer: ${system.linkModeLabel}"
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 3, pad, 0)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("${system.shortName}: ${core.displayName}")
            .setView(noteView) // setMessage() would hide the list
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun downloadDolphinSysWithDialog(onComplete: () -> Unit) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_download_progress, null)
        val tvStatus = view.findViewById<TextView>(R.id.tvDownloadStatus)
        val progressBar = view.findViewById<ProgressBar>(R.id.progressBar)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Getting Wii games ready")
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
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle("Wii support couldn't be set up")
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
}
