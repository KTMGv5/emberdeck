package com.emberdeck.emu.library

import com.emberdeck.emu.model.ConsoleSystem
import java.util.zip.CRC32

/** Decides which files are games, and for which console. */
object GameSorter {
    private val archives = setOf("zip", "7z", "rar")

    private val folderNames = mapOf(
        ConsoleSystem.NES to listOf("nes", "famicom", "fc", "nintendo entertainment system"),
        ConsoleSystem.SNES to listOf("snes", "super nintendo", "super famicom", "sfc"),
        ConsoleSystem.GBC to listOf("gbc", "gb", "game boy", "gameboy", "game boy color", "gameboy color"),
        ConsoleSystem.GBA to listOf("gba", "game boy advance", "gameboy advance"),
        ConsoleSystem.NDS to listOf("nds", "ds", "nintendo ds"),
        ConsoleSystem.N3DS to listOf("3ds", "n3ds", "nintendo 3ds"),
        ConsoleSystem.WII to listOf("wii", "gamecube", "gc", "ngc"),
        ConsoleSystem.N64 to listOf("n64", "nintendo 64"),
        ConsoleSystem.VB to listOf("vb", "virtual boy", "virtualboy"),
        ConsoleSystem.MINI to listOf("pokemon mini", "pokémon mini", "pokemini"),
        ConsoleSystem.GW to listOf("game & watch", "game and watch", "gw", "g&w")
    )

    // Folders of Android's own, and the top of a memory card
    private val shared = setOf(
        "", "documents", "download", "downloads", "dcim", "pictures", "music", "movies", "podcasts", "ringtones",
        "alarms", "notifications", "audiobooks", "recordings"
    )

    fun isSharedFolder(documentId: String) = documentId.substringAfter(':').lowercase() in shared

    /** [documentId] is like "primary:Roms/3DS". */
    fun isConsoleFolder(documentId: String) =
        systemOfFolder(documentId.substringAfter(':').substringAfterLast('/')) != null

    fun systemOfFolder(name: String): ConsoleSystem? =
        folderNames.entries.firstOrNull { name.trim().lowercase() in it.value && it.key in ConsoleSystem.available }?.key

    /** The nearest console folder above decides if the type fits it, otherwise the type alone. */
    fun systemOf(file: FoundFile): ConsoleSystem? {
        val type = file.name.substringAfterLast('.', "").lowercase()
        return file.folders.asReversed().firstNotNullOfOrNull(::systemOfFolder)?.takeIf { type in it.extensions }
            ?: ConsoleSystem.detectFromFileName(file.name)
    }

    /** What to tell a player who asked for new games. */
    fun describe(scan: ScanResult, folder: String): String {
        val news = when {
            scan.added > 0 -> "Found ${scan.added} new ${if (scan.added == 1) "game" else "games"}"
            scan.games == 0 -> "No games in $folder yet."
            scan.games == 1 -> "No new games. The 1 game in $folder is already in your library."
            else -> "No new games. All ${scan.games} games in $folder are already in your library."
        }
        return news + when (scan.archives) {
            0 -> ""
            1 -> "\n1 zipped file needs to be unpacked first."
            else -> "\n${scan.archives} zipped files need to be unpacked first."
        }
    }

    /** File types that games of any console, and other things, may have. */
    fun saysNothing(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("", "bin", "rom", "img", "dat", "agb", "cgb", "dmg", "ntr") ||
        ConsoleSystem.detectFromFileName(name) == null && name.substringAfterLast('.').any { it == ' ' || it == ')' } // "Mr. Do (USA)"

    fun typed(name: String, type: String) =
        (if (name.substringAfterLast('.', " ").any { it == ' ' || it == ')' }) name else name.substringBeforeLast('.')) + ".$type"

    fun isArchive(name: String) = name.substringAfterLast('.', "").lowercase() in archives

    /** Files in the app and saves are named with this, so it has to stay as it is. */
    fun safeName(name: String) = name.replace(Regex("[^a-zA-Z0-9._()\\- ]"), "_")

    /**
     * Brings the library up to date with the folder. Games keep their playtime and favorites when
     * they are moved between folders, or are gone for a while. A game that was also imported into
     * the app is listed once.
     */
    fun merge(library: List<RomEntry>, files: List<FoundFile>, now: Long, newId: () -> String): List<RomEntry> {
        val imported = library.filterNot { isLinked(it.path) }
        val known = library.filter { isLinked(it.path) }
        val copies = imported.groupBy { it.system to it.fileName }

        val found = LinkedHashMap<String, Pair<FoundFile, ConsoleSystem>>()
        for (file in files.sortedBy { (it.folders + it.name).joinToString("/") }) {
            val system = systemOf(file) ?: continue
            // One of another size only has the same name, like a patched game named after the original
            if (copies[system to safeName(file.name)].orEmpty().any { file.sizeBytes <= 0 || it.sizeBytes == file.sizeBytes }) continue
            val folder = LinkedFiles.ROOT + file.folders.joinToString("") { safeName(it) + "/" }
            var path = folder + safeName(file.name)
            var n = 2
            while (path in found) path = "$folder${n++}/${safeName(file.name)}"
            found[path] = file to system
        }

        // The surest signs first: the very same file, then its place, then its name
        val before = HashMap<String, RomEntry>()
        val homeless = known.toMutableList()
        fun match(fits: (String, FoundFile, RomEntry) -> Boolean) {
            for ((path, value) in found) {
                val (file, system) = value
                if (path in before) continue
                val old = homeless.firstOrNull { it.system == system && fits(path, file, it) } ?: continue
                before[path] = old
                homeless -= old
            }
        }
        fun title(file: FoundFile) = file.name.substringBeforeLast('.')
        match { _, file, old -> old.address == file.address && old.fileName == safeName(file.name) }
        match { path, file, old -> old.path == path && maybeSameFile(old, title(file)) }
        match { _, file, old -> old.fileName == safeName(file.name) && maybeSameFile(old, title(file)) }

        val current = found.map { (path, value) ->
            val (file, system) = value
            val old = before[path]
            old?.copy(
                path = path, address = file.address, sizeBytes = file.sizeBytes, missing = false,
                checked = old.checked.takeIf { old.sizeBytes == file.sizeBytes } // another file by now
            )
                ?: RomEntry(
                    id = newId(), title = title(file), fileName = safeName(file.name), path = path,
                    system = system, sizeBytes = file.sizeBytes, addedAt = now, address = file.address
                )
        }
        return imported + current + homeless.map { it.copy(missing = true) }
    }

    /**
     * Whether a file called [title] can be [game], whose own name in the app is the same: "a&" and "a+"
     * both become "a_", but aren't one game. Games from before we kept the real name may be either.
     */
    fun maybeSameFile(game: RomEntry, title: String) = game.title == title || game.title == safeName(game.title)

    /** "a.gba", "a (2).gba", "a (3).gba" and so on. */
    fun numbered(name: String): Sequence<String> {
        val base = name.substringBeforeLast('.')
        val type = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        return sequenceOf(name) + generateSequence(2) { it + 1 }.map { "$base ($it)$type" }
    }

    /**
     * Gives every game a name for its saves that no other game of its console has. That is the file's
     * name, as it always was. If several want it, it goes to the one played last, whose save it is.
     */
    fun nameSaves(games: List<RomEntry>): List<RomEntry> {
        if (games.all { it.saveName != null }) return games
        val taken = games.mapNotNull { game -> game.saveName?.let { game.system to it } }.toMutableSet()
        val names = HashMap<String, String>()
        for (game in games.filter { it.saveName == null }.sortedWith(compareByDescending<RomEntry> { it.lastPlayedAt }.thenBy { it.addedAt }.thenBy { it.path.count { c -> c == '/' } }.thenBy { it.path })) {
            var name = game.saves
            var salt = 0
            while (!taken.add(game.system to name)) name = "${game.saves}-${mark("${game.path}\n${game.title}\n${salt++}")}"
            names[game.id] = name
        }
        return games.map { if (it.saveName == null) it.copy(saveName = names[it.id]) else it }
    }

    private fun mark(text: String) = "%08x".format(CRC32().apply { update(text.toByteArray()) }.value)

    /**
     * Adds what a backup knew about games: playtime, favorites, what their saves are called. Those not
     * here are kept as missing, for when their files return. Also returns which id each game of the
     * backup has now.
     */
    fun restore(library: List<RomEntry>, backup: List<RomEntry>): Pair<List<RomEntry>, Map<String, String>> {
        val now = library.toMutableList()
        val free = library.indices.toMutableSet()
        val named = mutableSetOf<Int>()
        val old = nameSaves(backup)
        val ids = HashMap<String, String>()
        fun match(fits: (RomEntry, RomEntry) -> Boolean) {
            for (then in old) {
                if (then.id in ids) continue
                val at = free.firstOrNull { now[it].system == then.system && now[it].fileName == then.fileName && fits(now[it], then) } ?: continue
                free -= at
                named += at
                val game = now[at]
                now[at] = game.copy(
                    favorite = game.favorite || then.favorite,
                    customName = game.customName ?: then.customName,
                    playSeconds = maxOf(game.playSeconds, then.playSeconds),
                    lastPlayedAt = maxOf(game.lastPlayedAt, then.lastPlayedAt),
                    saveName = then.saveName
                )
                ids[then.id] = game.id
            }
        }
        match { game, then -> game.path == then.path && maybeSameFile(then, game.title) }
        match { game, then -> game.title == then.title }
        match { game, then -> maybeSameFile(then, game.title) || maybeSameFile(game, then.title) }
        for (then in old) {
            if (then.id in ids) continue
            named += now.size
            now += then.copy(path = "${LinkedFiles.ROOT}restored/${then.id}/${then.fileName}", address = "missing:", missing = true)
            ids[then.id] = then.id
        }
        // A game the backup doesn't know makes way for one that had its name then
        val wanted = named.map { now[it].system to now[it].saveName }.toSet()
        return nameSaves(now.mapIndexed { i, game ->
            if (i !in named && game.system to game.saveName in wanted) game.copy(saveName = null) else game
        }) to ids
    }

    // A constant, so this does not load the native part of LinkedFiles
    private fun isLinked(path: String) = path.startsWith(LinkedFiles.ROOT)
}
