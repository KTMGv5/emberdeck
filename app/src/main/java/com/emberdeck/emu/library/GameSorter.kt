package com.emberdeck.emu.library

import com.emberdeck.emu.model.ConsoleSystem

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
        ConsoleSystem.WII to listOf("wii", "gamecube", "gc", "ngc")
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

    /** Saves are named after the game, so this has to stay as it is. */
    fun safeName(name: String) = name.replace(Regex("[^a-zA-Z0-9._()\\- ]"), "_")

    /**
     * Brings the library up to date with the folder. Games keep their playtime and favorites when
     * they are moved between folders, or are gone for a while. A game that was also imported into
     * the app is listed once.
     */
    fun merge(library: List<RomEntry>, files: List<FoundFile>, now: Long, newId: () -> String): List<RomEntry> {
        val imported = library.filterNot { isLinked(it.path) }
        val known = library.filter { isLinked(it.path) }
        val copies = imported.map { it.system to it.fileName }.toSet()

        val found = LinkedHashMap<String, Pair<FoundFile, ConsoleSystem>>()
        for (file in files.sortedBy { (it.folders + it.name).joinToString("/") }) {
            val system = systemOf(file) ?: continue
            if (system to safeName(file.name) in copies) continue
            val folder = LinkedFiles.ROOT + file.folders.joinToString("") { safeName(it) + "/" }
            var path = folder + safeName(file.name)
            var n = 2
            while (path in found) path = "$folder${n++}/${safeName(file.name)}"
            found[path] = file to system
        }

        val byPath = known.associateBy { it.path }
        val homeless = known.filter { it.path !in found }.toMutableList()
        val current = found.map { (path, value) ->
            val (file, system) = value
            val old = byPath[path]?.takeIf { it.system == system }
                ?: homeless.firstOrNull { it.system == system && it.fileName == safeName(file.name) }?.also { homeless -= it }
            old?.copy(
                path = path, address = file.address, sizeBytes = file.sizeBytes, missing = false,
                checked = old.checked.takeIf { old.sizeBytes == file.sizeBytes } // another file by now
            )
                ?: RomEntry(
                    id = newId(), title = file.name.substringBeforeLast('.'), fileName = safeName(file.name), path = path,
                    system = system, sizeBytes = file.sizeBytes, addedAt = now, address = file.address
                )
        }
        return imported + current + homeless.map { it.copy(missing = true) }
    }

    /**
     * Adds what a backup knew about games: playtime, favorites. Those not here are kept as missing,
     * for when their files return. Also returns which id each game of the backup has now.
     */
    fun restore(library: List<RomEntry>, backup: List<RomEntry>): Pair<List<RomEntry>, Map<String, String>> {
        val now = library.toMutableList()
        val ids = backup.associate { old ->
            val at = now.indexOfFirst { it.system == old.system && it.fileName == old.fileName }
            if (at < 0) {
                now += old.copy(path = "${LinkedFiles.ROOT}restored/${old.id}/${old.fileName}", address = "missing:", missing = true)
                return@associate old.id to old.id
            }
            val game = now[at]
            now[at] = game.copy(
                favorite = game.favorite || old.favorite,
                customName = game.customName ?: old.customName,
                playSeconds = maxOf(game.playSeconds, old.playSeconds),
                lastPlayedAt = maxOf(game.lastPlayedAt, old.lastPlayedAt)
            )
            old.id to game.id
        }
        return now to ids
    }

    // A constant, so this does not load the native part of LinkedFiles
    private fun isLinked(path: String) = path.startsWith(LinkedFiles.ROOT)
}
