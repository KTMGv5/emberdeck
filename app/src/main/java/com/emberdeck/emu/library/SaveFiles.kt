package com.emberdeck.emu.library

import com.emberdeck.emu.model.ConsoleSystem
import java.io.File

/** The files that belong to one game by their name: battery saves, save states with pictures, cheats. */
object SaveFiles {
    class Change(val system: ConsoleSystem, val from: String, val to: String)

    /** The games whose saves are called something else in [after] than in [before]. */
    fun changes(before: List<RomEntry>, after: List<RomEntry>): List<Change> {
        val now = after.associateBy { it.id }
        return before.mapNotNull { old ->
            val new = now[old.id] ?: return@mapNotNull null
            if (new.saves == old.saves) null else Change(old.system, old.saves, new.saves)
        }
    }

    /** Paths below [filesDir], each with what comes after the name. */
    fun of(filesDir: File, system: ConsoleSystem, name: String): List<Pair<File, String>> {
        val start = "${system.id}_$name"
        val cores = system.cores.flatMap { listOf(it.id, it.fileName.substringBeforeLast('.'), "lib" + it.fileName.substringBeforeLast('.')) }
            .joinToString("|") { Regex.escape(it) }
        // Another game's name can go on after a dot, so only what we write ourselves counts
        val endings = mapOf(
            "saves" to Regex("""\.srm(\.[^/]+\.rtc)?"""),
            "states" to Regex("""(\.($cores))?\.(slot\d|auto)\.state(\.png)?"""),
            "cheats" to Regex("""\.json""")
        )
        return endings.flatMap { (folder, ending) ->
            File(filesDir, folder).listFiles().orEmpty()
                .filter { it.isFile && it.name.startsWith(start) && ending.matches(it.name.removePrefix(start)) }
                .map { it to it.name.removePrefix(start) }
        }
    }

    private fun target(file: File, change: Change, ending: String) = File(file.parentFile, "${change.system.id}_${change.to}$ending")

    /** Never replaces anything. */
    fun copy(filesDir: File, changes: List<Change>) {
        for (change in changes) for ((file, ending) in of(filesDir, change.system, change.from)) {
            val copy = target(file, change, ending)
            if (copy.exists()) continue
            val next = File(copy.path + ".tmp")
            file.copyTo(next, overwrite = true)
            next.setLastModified(file.lastModified())
            check(next.renameTo(copy)) { "Couldn't copy ${file.name}" }
        }
    }

    /** All at once, as two games may trade names. */
    fun move(filesDir: File, changes: List<Change>) {
        val waiting = changes.flatMap { change ->
            of(filesDir, change.system, change.from).map { (file, ending) -> Triple(file, File(file.path + ".moving"), target(file, change, ending)) }
        }
        for ((file, between, _) in waiting) check(file.renameTo(between)) { "Couldn't move ${file.name}" }
        for ((_, between, to) in waiting) check(between.renameTo(to)) { "Couldn't move ${to.name}" }
    }
}
