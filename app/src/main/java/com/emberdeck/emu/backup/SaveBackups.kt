package com.emberdeck.emu.backup

import android.content.Context
import com.emberdeck.emu.core.EmuSettings
import com.emberdeck.emu.library.GameFolder
import com.emberdeck.emu.library.RomLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Copies of all progress in the "Saves" folder of the games folder, where they outlive the app. */
class SaveBackups(context: Context, private val folder: GameFolder) {
    private val context = context.applicationContext
    private val filesDir = context.filesDir
    private val prefs = context.getSharedPreferences("backups", Context.MODE_PRIVATE)

    data class Backup(val name: String, val time: Long, val id: String)

    val isPossible get() = folder.isSet && folder.isReadable
    val hasProgress get() = SaveArchive.bigStates(filesDir).isNotEmpty() || SaveArchive.collect(filesDir).any { it.startsWith("states/") || it.endsWith(".srm") || "/title/" in it && "/data/" in it }

    /** Set once the player has said what to do with the backups found in a new games folder. */
    var askedAbout: String?
        get() = prefs.getString("asked", null)
        set(v) = prefs.edit().putString("asked", v).apply()

    /** Returns false if nothing changed since the last backup. Goes on when the screen is left. */
    suspend fun save(always: Boolean = false): Result<Boolean> = inBackground { save(always, keepAll = false) }

    private suspend fun save(always: Boolean, keepAll: Boolean): Boolean {
        val paths = SaveArchive.collect(filesDir)
        val print = SaveArchive.fingerprint(filesDir, paths)
        val state = "${folder.label} $print"
        if (paths.none { !it.startsWith("screenshots/") }) return false
        val changed = always || prefs.getString("last", null) != state
        if (changed) {
            val zip = File(context.cacheDir, "backup.zip")
            try {
                val extras = mapOf(LIBRARY to RomLibrary(context).export(), SETTINGS to EmuSettings(context).export())
                SaveArchive.write(filesDir, paths, extras, zip.outputStream())
                check(SaveArchive.fingerprint(filesDir, SaveArchive.collect(filesDir)) == print) { "A game was saving at the same time" }
                val name = PREFIX + DATE.format(Date()) + ".zip"
                folder.write(FOLDER, name, zip)
                val mine = prefs.getStringSet("mine", null).orEmpty() + name
                prefs.edit().putStringSet("mine", mine).putString("last", state).apply()
                if (!keepAll) prune(mine)
            } finally {
                zip.delete()
            }
        }
        return saveBigStates() > 0 || changed
    }

    /** Only the latest version of each is kept, as they can take over 100 MB. */
    private suspend fun saveBigStates(): Int {
        val big = SaveArchive.bigStates(filesDir)
        val done = prefs.getStringSet("big", null).orEmpty()
        fun mark(file: File) = "${folder.label} ${file.name} ${file.length()} ${file.lastModified()}"
        val todo = big.filter { mark(it) !in done }
        for (file in todo) {
            val before = mark(file)
            folder.write(BIG_FOLDER, file.name, file)
            check(mark(file) == before) { "A game was saving at the same time" }
        }
        // A state the player has deleted shouldn't come back with the next restore
        val here = big.map { it.name }.toSet()
        val deleted = done.filter { it.startsWith("${folder.label} ") }
            .map { it.removePrefix("${folder.label} ").substringBeforeLast(' ').substringBeforeLast(' ') }.filter { it !in here }.toSet()
        if (deleted.isNotEmpty()) for ((name, id) in folder.files(BIG_FOLDER)) if (name in deleted) folder.delete(id)
        if (todo.isNotEmpty() || deleted.isNotEmpty()) prefs.edit().putStringSet("big", big.map(::mark).toSet()).apply()
        return todo.size
    }

    /** Never touches backups of another phone, or from before the app was installed again. */
    private suspend fun prune(mine: Set<String>) {
        val here = list().filter { it.name in mine }
        val keep = SaveArchive.toKeep(here.map { it.name }) { it.removePrefix(PREFIX).take(10) }
        for (old in here) if (old.name !in keep) folder.delete(old.id)
        prefs.edit().putStringSet("mine", keep).apply()
    }

    /** Named after the game's id, which may be another one on this phone. */
    private fun isPicture(path: String) = path.startsWith("screenshots/") || path.startsWith("covers/")

    /** Newest first. */
    suspend fun list(): List<Backup> = folder.files(FOLDER).mapNotNull { (name, id) ->
        if (!name.startsWith(PREFIX) || !name.endsWith(".zip")) return@mapNotNull null
        val time = runCatching { DATE.parse(name.removePrefix(PREFIX).take(DATE_LENGTH)) }.getOrNull() ?: return@mapNotNull null
        Backup(name, time.time, id)
    }.sortedByDescending { it.time }

    /** Today's progress is backed up first, so that a restore can be undone the same way. */
    suspend fun restore(backup: Backup): Result<Unit> = inBackground {
        val zip = File(context.cacheDir, "restore.zip")
        val unpacked = File(filesDir, "restore.tmp")
        try {
            folder.read(backup.id, zip)
            val paths = SaveArchive.unpack(zip, unpacked)
            check(paths.isNotEmpty()) { "This backup is empty" }
            if (hasProgress) save(always = true, keepAll = true)

            // First, as it decides which saves belong to which game
            val ids = SaveArchive.readExtra(zip, LIBRARY)?.let { RomLibrary(context).restore(it) }.orEmpty()
            SaveArchive.install(unpacked, paths.filterNot(::isPicture), filesDir)
            SaveArchive.readExtra(zip, SETTINGS)?.let { EmuSettings(context).restore(it, ids) }
            for (path in paths.filter(::isPicture)) {
                val picture = File(unpacked, path)
                val id = ids[picture.nameWithoutExtension] ?: continue
                val library = RomLibrary(context)
                picture.copyTo((if (path.startsWith("covers/")) library.coverFile(id) else library.screenshotFile(id)).apply { parentFile!!.mkdirs() }, overwrite = true)
            }
            val big = folder.files(BIG_FOLDER)
            val missing = big.keys.filter { it.endsWith(".state") && !File(filesDir, "states/${File(it).name}").exists() }.toSet()
            for ((name, id) in big) {
                val state = File(filesDir, "states/${File(name).name}")
                if (name.removeSuffix(".png") !in missing || name.contains(".auto.state")) continue
                state.parentFile!!.mkdirs()
                val next = File(state.path + ".tmp")
                folder.read(id, next)
                check(next.renameTo(state)) { "Couldn't write $name" }
            }
        } finally {
            zip.delete()
            unpacked.deleteRecursively()
        }
    }

    private suspend fun <T> inBackground(work: suspend () -> T): Result<T> =
        scope.async { lock.withLock { runCatching { work() } } }.await()

    companion object {
        const val FOLDER = "Saves"
        private const val BIG_FOLDER = "Saves/Big save states"
        private const val PREFIX = "Emberdeck saves "
        private const val LIBRARY = "library.json"
        private const val SETTINGS = "settings.json"
        private const val DATE_LENGTH = 19
        private val DATE get() = SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val lock = Mutex()
    }
}
