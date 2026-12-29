package com.emberdeck.emu.library

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.netplay.LinkManager
import com.emberdeck.emu.patch.PatchProblem
import com.emberdeck.emu.patch.Patcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class RomEntry(
    val id: String,
    val title: String,
    val fileName: String,
    val path: String,
    val system: ConsoleSystem,
    val sizeBytes: Long,
    val addedAt: Long,
    val favorite: Boolean = false,
    val lastPlayedAt: Long = 0L,
    val playSeconds: Long = 0L,
    /** Where a game in the player's own folder really is. Null for games imported into the app. */
    val address: String? = null,
    /** Not in the games folder at the moment. Kept, so that its playtime is there when it returns. */
    val missing: Boolean = false,
    /** Taken out of the library by the player, though the file is still in the folder. */
    val hidden: Boolean = false,
    /** What the game is by its content, like "Super Mario Bros. 3 (USA) (Rev 1)". */
    val official: String? = null,
    /** The list of games it was last looked up in, so that it's only done once. */
    val checked: String? = null,
    /** The player's own name for it. */
    val customName: String? = null,
    /** What its saves are called. Once it has one it stays, and no other game of the console gets the same. */
    val saveName: String? = null,
    /** What to show. Not saved, see [RomLibrary.getAllRoms]. */
    val label: String = title
) {
    /** For finding box art and cheats. The file's own name can be anything. */
    val matchName get() = official ?: customName ?: title

    /** [saveName], or what saves were called before games had one. */
    val saves get() = saveName ?: fileName.substringBeforeLast('.')
}

fun formatPlayTime(seconds: Long): String = when {
    seconds < 60 -> "<1m"
    seconds < 3600 -> "${seconds / 60}m"
    else -> "${seconds / 3600}h ${seconds % 3600 / 60}m"
}

class RomLibrary(private val context: Context) {

    private val libraryFile: File get() = File(context.filesDir, "library.json")
    private val romsRoot: File get() = File(context.filesDir, "roms").apply { mkdirs() }

    fun screenshotFile(id: String): File = File(context.filesDir, "screenshots/$id.png")

    /** A picture the player has chosen. */
    fun coverFile(id: String): File = File(context.filesDir, "covers/$id.jpg")

    fun setFavorite(id: String, favorite: Boolean) = update(id) { it.copy(favorite = favorite) }

    fun recordSession(id: String, seconds: Long) = update(id) {
        it.copy(lastPlayedAt = System.currentTimeMillis(), playSeconds = it.playSeconds + seconds)
    }

    private fun update(id: String, change: (RomEntry) -> RomEntry) = synchronized(LOCK) {
        val all = readAll()
        if (all.any { it.id == id }) saveAll(all.map { if (it.id == id) change(it) else it })
    }

    fun getAllRoms(): List<RomEntry> {
        val games = readAll().filter { !it.missing && !it.hidden && it.system in ConsoleSystem.available }
            .map { it.copy(label = it.customName ?: it.official?.let(GameNames::spoken) ?: it.title) }
        val names = games.groupingBy { it.system to it.label }.eachCount()
        // Several versions of one game need their full names
        return games.map { if (it.customName == null && it.official != null && names[it.system to it.label]!! > 1) it.copy(label = it.official) else it }
    }

    /** Null or nothing goes back to the automatic name. */
    fun rename(id: String, name: String?) = update(id) { it.copy(customName = name?.trim()?.ifEmpty { null }) }

    /**
     * Looks at the content of games that are new, to find out what they are. Files keep their names,
     * as saves are named after them. Returns the games that have got a name.
     */
    suspend fun identify(): List<RomEntry> = withContext(Dispatchers.IO) {
        val version = runCatching { context.assets.open("games/version.txt").use { it.readBytes().decodeToString() } }.getOrNull() ?: return@withContext emptyList()
        val found = mutableListOf<RomEntry>()
        for (game in readAll().filter { !it.missing && it.checked != version }) {
            val result = runCatching {
                open(game).use { file ->
                    context.assets.open("games/${game.system.id}.txt").bufferedReader().useLines { GameId.identify(game.system, game.fileName, file.channel, it) }
                }
            }
            if (result.isFailure) continue // the file can't be read right now
            val name = result.getOrNull()
            update(game.id) { if (it.path == game.path && it.sizeBytes == game.sizeBytes) it.copy(official = name, checked = version) else it }
            if (name != null && name != game.official) found += game.copy(official = name)
        }
        found
    }

    private fun open(game: RomEntry) = game.address?.let { open(Uri.parse(it)) } ?: FileInputStream(File(game.path))

    private fun open(uri: Uri): FileInputStream = ParcelFileDescriptor.AutoCloseInputStream(
        context.contentResolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException(uri.toString())
    )

    /** Files like "game.bin" get the type their content has, others stay as they are. */
    private fun withType(file: FoundFile): FoundFile {
        if (GameSorter.systemOf(file) != null || !GameSorter.saysNothing(file.name) || file.sizeBytes < 1024) return file
        val type = types.getOrPut(file.address + file.sizeBytes) {
            runCatching { open(Uri.parse(file.address)).use { GameId.systemOf(it.channel) } }.getOrNull()?.second.orEmpty()
        }
        return if (type.isEmpty()) file else file.copy(name = GameSorter.typed(file.name, type))
    }

    /** Puts the consoles' home screens among the games. */
    fun addHomeScreens(files: List<File>) = synchronized(LOCK) {
        val all = readAll()
        val fresh = files.filter { file -> all.none { it.path == file.path } }.map { file ->
            RomEntry(
                id = UUID.randomUUID().toString(), title = file.nameWithoutExtension, fileName = file.name, path = file.path,
                system = ConsoleSystem.NDS, sizeBytes = file.length(), addedAt = System.currentTimeMillis()
            )
        }
        if (fresh.isNotEmpty()) saveAll(all + fresh)
    }

    fun find(id: String): RomEntry? = readAll().firstOrNull { it.id == id }

    /** The path of a game with exactly this content, ready to be opened, or null. */
    fun findCopy(system: ConsoleSystem, size: Long, sum: Long): String? =
        readAll().filter { it.system == system && !it.missing && it.sizeBytes == size }
            .firstOrNull { runCatching { LinkManager.sumOf(open(it)) }.getOrNull() == sum }
            ?.also { game -> game.address?.let { LinkedFiles.register(context, game.path, Uri.parse(it)) } }?.path

    fun hide(id: String) = update(id) { it.copy(hidden = true) }

    /** Returns how many came back. */
    fun unhideAll(): Int = synchronized(LOCK) {
        val all = readAll()
        saveAll(all.map { it.copy(hidden = false) })
        all.count { it.hidden && !it.missing }
    }

    suspend fun scan(folder: GameFolder): Result<ScanResult> = withContext(Dispatchers.IO) {
        runCatching {
            val files = folder.list().map(::withType)
            synchronized(LOCK) {
                val before = readAll()
                val after = GameSorter.merge(before, files, System.currentTimeMillis()) { UUID.randomUUID().toString() }
                if (after != before) saveAll(after)
                val had = before.filterNot { it.missing }.map { it.id }.toSet()
                val linked = after.filter { it.address != null && !it.missing }
                ScanResult(linked.count { it.id !in had }, files.count { GameSorter.systemOf(it) != null }, files.count { GameSorter.isArchive(it.name) })
            }
        }
    }

    private fun readAll(): List<RomEntry> {
        val games = readFile()
        if (games.all { it.saveName != null }) return games
        // From before saves had names of their own. Two games may have shared a save, so both go on with it.
        return synchronized(LOCK) {
            val before = readFile()
            val named = GameSorter.nameSaves(before)
            SaveFiles.copy(context.filesDir, SaveFiles.changes(before, named))
            if (named != before) runCatching { saveAll(named) }
            named
        }
    }

    private fun readFile(): List<RomEntry> {
        if (!libraryFile.exists()) return emptyList()
        return try {
            parse(libraryFile.readText()).filter { it.address != null || File(it.path).exists() }
                .sortedByDescending { maxOf(it.addedAt, it.lastPlayedAt) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun export(): String = synchronized(LOCK) { format(readAll()) }

    /** Takes over playtime and favorites. Returns which id each game of the backup has now. */
    fun restore(backup: String): Map<String, String> = synchronized(LOCK) {
        val before = readAll()
        val (games, ids) = GameSorter.restore(before, parse(backup))
        // A game may get back the name it had in the backup, and its present saves come along
        SaveFiles.move(context.filesDir, SaveFiles.changes(before, games))
        saveAll(games)
        ids
    }

    private fun parse(text: String): List<RomEntry> {
        val arr = JSONArray(text)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val sys = ConsoleSystem.fromId(o.optString("system")) ?: continue
                val path = o.optString("path")
                val address = o.optString("address").ifEmpty { null }
                add(
                    RomEntry(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        fileName = o.optString("fileName"),
                        path = path,
                        system = sys,
                        sizeBytes = o.optLong("sizeBytes"),
                        addedAt = o.optLong("addedAt"),
                        favorite = o.optBoolean("favorite"),
                        lastPlayedAt = o.optLong("lastPlayedAt"),
                        playSeconds = o.optLong("playSeconds"),
                        address = address,
                        missing = o.optBoolean("missing"),
                        hidden = o.optBoolean("hidden"),
                        official = o.optString("official").ifEmpty { null },
                        checked = o.optString("checked").ifEmpty { null },
                        customName = o.optString("customName").ifEmpty { null },
                        saveName = o.optString("saveName").ifEmpty { null }
                    )
                )
            }
        }
    }

    fun getRomsForSystem(system: ConsoleSystem?): List<RomEntry> {
        val all = getAllRoms()
        return if (system == null) all else all.filter { it.system == system }
    }

    suspend fun importRom(
        uri: Uri,
        forcedSystem: ConsoleSystem? = null
    ): Result<RomEntry> = withContext(Dispatchers.IO) {
        var incoming: File? = null
        try {
            val givenName = queryFileName(uri) ?: "game_${System.currentTimeMillis()}.bin"
            val content = if (ConsoleSystem.detectFromFileName(givenName) != null) null
                else runCatching { open(uri).use { GameId.systemOf(it.channel) } }.getOrNull()?.takeIf { it.first in ConsoleSystem.available }
            val fileName = if (content == null) givenName else GameSorter.typed(givenName, content.second)
            val system = content?.first ?: forcedSystem ?: ConsoleSystem.detectFromFileName(fileName)
                ?: return@withContext Result.failure(
                    IllegalArgumentException(if (GameSorter.isArchive(fileName)) "'$fileName' needs to be unpacked first." else "'$fileName' doesn't look like a game Emberdeck can play.")
                )

            val sysDir = File(romsRoot, system.id).apply { mkdirs() }
            val title = fileName.substringBeforeLast('.')
            incoming = File.createTempFile("importing", ".tmp", sysDir)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(incoming).use { out -> input.copyTo(out) }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read selected ROM"))

            val dest = GameSorter.numbered(GameSorter.safeName(fileName)).map { File(sysDir, it) }
                .first { !it.exists() || isSameGame(system, title, incoming, it) }
            check(incoming.renameTo(dest)) { "Could not save the game" }
            val safeName = dest.name

            val fresh = RomEntry(
                id = UUID.randomUUID().toString(),
                title = title,
                fileName = safeName,
                path = dest.absolutePath,
                system = system,
                sizeBytes = dest.length(),
                addedAt = System.currentTimeMillis()
            )

            val entry = synchronized(LOCK) {
                val all = readAll()
                // Re-importing a game keeps its favorite flag, playtime and screenshot
                val known = all.firstOrNull { it.path == fresh.path }
                    ?: all.firstOrNull { it.missing && it.system == system && it.fileName == safeName && GameSorter.maybeSameFile(it, title) }
                val merged = known?.copy(
                    path = fresh.path, address = null, missing = false, sizeBytes = fresh.sizeBytes, addedAt = fresh.addedAt,
                    official = null, checked = null
                ) ?: fresh
                saveAll(all.filterNot { it.path == fresh.path || it.id == merged.id } + merged)
                merged
            }
            Result.success(entry)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            incoming?.delete()
        }
    }

    /**
     * Whether [incoming] may take the place of [present], a file of the same name: it is the same, or
     * another version of the game. Hacks have no name we know, so one counts as a new version of another.
     */
    private fun isSameGame(system: ConsoleSystem, title: String, incoming: File, present: File): Boolean {
        val known = readAll().firstOrNull { it.path == present.path } ?: return true
        if (!GameSorter.maybeSameFile(known, title)) return false
        if (incoming.length() == present.length() &&
            LinkManager.sumOf(FileInputStream(incoming)) == LinkManager.sumOf(FileInputStream(present))) return true
        fun official(file: File) = runCatching {
            context.assets.open("games/${system.id}.txt").bufferedReader().useLines { list ->
                FileInputStream(file).use { GameId.identify(system, present.name, it.channel, list) }
            }
        }.getOrNull()
        val new = official(incoming)
        val old = official(present)
        return if (new == null || old == null) new == old else GameNames.isSame(new, old)
    }

    /** Adds a changed copy of [game], which itself stays as it is. */
    suspend fun addPatched(game: RomEntry, patch: ByteArray, name: String): Result<Pair<RomEntry, Patcher.Outcome>> = withContext(Dispatchers.IO) {
        val folder = File(romsRoot, game.system.id).apply { mkdirs() }
        val unfinished = File(folder, "patching.tmp")
        try {
            // Running out while writing would end the app, not just this
            if (folder.usableSpace < game.sizeBytes * 2 + (64L shl 20)) throw PatchProblem("There isn't enough space on the phone.")
            val outcome = open(game).use { Patcher.apply(patch, it.channel, unfinished, mayHaveHeader = game.system == ConsoleSystem.SNES) }
            val type = game.fileName.substringAfterLast('.')
            val base = GameSorter.safeName(name).take(100)
            // Not the name of any other game either, or this one would take its place
            val taken = readAll().filter { it.system == game.system }.map { it.fileName.substringBeforeLast('.').lowercase() }.toSet()
            val dest = GameSorter.numbered("$base.$type").map { File(folder, it) }
                .first { !it.exists() && it.nameWithoutExtension.lowercase() !in taken }
            check(unfinished.renameTo(dest)) { "Could not save the game" }
            val entry = RomEntry(
                id = UUID.randomUUID().toString(), title = dest.nameWithoutExtension, fileName = dest.name, path = dest.absolutePath,
                system = game.system, sizeBytes = dest.length(), addedAt = System.currentTimeMillis(), customName = name, label = name
            )
            synchronized(LOCK) { saveAll(readAll() + entry) }
            Result.success(entry to outcome)
        } catch (_: OutOfMemoryError) {
            Result.failure(PatchProblem("This patch needs more memory than this phone gives an app."))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            unfinished.delete()
        }
    }

    /** For imported games only. Files in the player's own folder are never touched, see [hide]. */
    fun deleteRom(entry: RomEntry) {
        require(entry.address == null)
        try {
            File(entry.path).delete()
        } catch (_: Exception) {
        }
        screenshotFile(entry.id).delete()
        coverFile(entry.id).delete()
        synchronized(LOCK) {
            saveAll(readAll().filterNot { it.id == entry.id })
        }
    }

    private fun format(entries: List<RomEntry>): String {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("title", e.title)
                    put("fileName", e.fileName)
                    put("path", e.path)
                    put("system", e.system.id)
                    put("sizeBytes", e.sizeBytes)
                    put("addedAt", e.addedAt)
                    put("favorite", e.favorite)
                    put("lastPlayedAt", e.lastPlayedAt)
                    put("playSeconds", e.playSeconds)
                    e.address?.let { put("address", it) }
                    if (e.missing) put("missing", true)
                    if (e.hidden) put("hidden", true)
                    e.official?.let { put("official", it) }
                    e.checked?.let { put("checked", it) }
                    e.customName?.let { put("customName", it) }
                    e.saveName?.let { put("saveName", it) }
                }
            )
        }
        return arr.toString(2)
    }

    private fun saveAll(entries: List<RomEntry>) {
        // Replace atomically: a half-written file would read back as an empty library
        val tmp = File(libraryFile.path + ".tmp")
        tmp.writeText(format(GameSorter.nameSaves(entries)))
        check(tmp.renameTo(libraryFile)) { "Could not save library" }
    }

    companion object {
        /** Their files are the game as it was on the cartridge, which is what patches are made for. */
        val PATCHABLE = setOf(ConsoleSystem.NES, ConsoleSystem.SNES, ConsoleSystem.GBC, ConsoleSystem.GBA, ConsoleSystem.NDS, ConsoleSystem.N64, ConsoleSystem.VB, ConsoleSystem.MINI)

        private val LOCK = Any()
        private val types = ConcurrentHashMap<String, String>()
    }

    fun queryFileName(uri: Uri): String? {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
