package com.emberdeck.emu.backup

import java.io.File
import java.io.OutputStream
import java.nio.file.attribute.FileTime
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Which of the app's files are the player's progress, and how they go into a backup and back. */
object SaveArchive {
    /** Save states above this size (3DS, Wii) are copied one by one, rather than into every backup. */
    const val BIG_STATE = 4L shl 20

    private val threeDs = setOf("Azahar", "Citra")
    private val folders = threeDs.associateWith { setOf("sdmc", "nand", "sysdata") } + ("User" to setOf("Wii", "GC"))

    /** Paths relative to [filesDir] of all progress, but for [bigStates]. */
    fun collect(filesDir: File): List<String> =
        (File(filesDir, "saves").walkTopDown() + File(filesDir, "states").walkTopDown() + File(filesDir, "screenshots").walkTopDown() + File(filesDir, "cheats").walkTopDown() + File(filesDir, "covers").walkTopDown())
            .filter { it.isFile }
            .map { it.relativeTo(filesDir).invariantSeparatorsPath }
            .filter { isProgress(it) && !(it.startsWith("states/") && File(filesDir, it).length() > BIG_STATE) }
            .sorted().toList()

    fun bigStates(filesDir: File): List<File> =
        File(filesDir, "states").listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".state") && it.length() > BIG_STATE }

    /** Leaves out shader caches, installed updates, the Wii's SD card and copies of other saves. */
    fun isProgress(path: String): Boolean {
        val parts = path.split('/')
        if (parts.any { it == ".." || it.isEmpty() } || parts.last().endsWith(".tmp")) return false
        if (parts[0] in setOf("states", "screenshots", "cheats", "covers")) return parts.size == 2
        if (parts[0] != "saves" || parts.size < 2) return false
        if (parts.size == 2) return true
        if (parts.last() in setOf("keys.txt", "aes_keys.txt", "keys.bin")) return false // see ConsoleKeys
        if (parts[1] == "3ds-replaced" || parts.last().startsWith("dldi_sd_card")) return false
        val wanted = folders[parts[1]] ?: return true
        // title/<high id>/<low id>/content holds the program, data next to it the save
        val title = parts.indexOf("title")
        return parts[2] in wanted && !(title >= 0 && parts.getOrNull(title + 3) == "content")
    }

    /** Changes whenever a save does. */
    fun fingerprint(filesDir: File, paths: List<String>): String =
        paths.filterNot { it.startsWith("screenshots/") }
            .joinToString("\n") { File(filesDir, it).run { "$it ${length()} ${lastModified()}" } }
            .let { text -> java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) } }

    /** [extras] are further files, by name and contents. */
    fun write(filesDir: File, paths: List<String>, extras: Map<String, String>, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            for ((name, text) in extras) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
            for (path in paths) {
                val file = File(filesDir, path)
                zip.putNextEntry(ZipEntry(path).setLastModifiedTime(FileTime.fromMillis(file.lastModified())))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    fun readExtra(zip: File, name: String): String? = ZipFile(zip).use { z ->
        z.getEntry(name)?.let { z.getInputStream(it).reader().readText() }
    }

    /** Reads everything once, so that a damaged backup is noticed before anything is replaced. */
    fun unpack(zip: File, to: File): List<String> {
        to.deleteRecursively()
        return ZipFile(zip).use { z ->
            z.entries().asSequence().filter { !it.isDirectory && isProgress(it.name) }.map { entry ->
                val file = File(to, entry.name)
                file.parentFile!!.mkdirs()
                z.getInputStream(entry).use { input -> file.outputStream().use { input.copyTo(it) } }
                check(file.length() == entry.size) { "The backup is damaged" }
                file.setLastModified(entry.time)
                entry.name
            }.toList()
        }
    }

    /**
     * Puts [unpacked] files in place. Games that aren't in the backup keep their progress. What
     * would win over a restored save is removed: newer places to resume from, the same 3DS game's
     * save for the other core, and files a save did not have back then.
     */
    fun install(unpacked: File, paths: List<String>, filesDir: File) {
        val restored = paths.toSet()
        for (stale in overruling(filesDir, restored)) File(filesDir, stale).delete()
        for (path in paths) {
            val source = File(unpacked, path)
            val dest = File(filesDir, path)
            val time = source.lastModified()
            dest.parentFile!!.mkdirs()
            val next = File(dest.path + ".tmp")
            source.copyTo(next, overwrite = true)
            next.setLastModified(time)
            check(next.renameTo(dest)) { "Couldn't write ${dest.name}" }
        }
    }

    private fun overruling(filesDir: File, restored: Set<String>): List<String> {
        val games = restored.filter { it.startsWith("saves/") && it.endsWith(".srm") && it.count { c -> c == '/' } == 1 }
            .map { "states/" + it.removePrefix("saves/").removeSuffix(".srm") + "." }
        val saveFolders = restored.mapNotNull(::saveFolder).toSet()
        val otherCores = saveFolders.mapNotNull { folder ->
            val core = folder.split('/')[1]
            (threeDs - core).firstOrNull()?.takeIf { core in threeDs }?.let { folder.replaceFirst("saves/$core/", "saves/$it/") }
        }
        return collect(filesDir).filter { path ->
            path !in restored && (
                path.endsWith(".auto.state") && games.any { path.startsWith(it) && !path.removePrefix(it).removeSuffix(".auto.state").contains('.') } ||
                    saveFolder(path)?.let { it in saveFolders || it in otherCores } == true
                )
        }
    }

    /** The folder one game's save lies in: .../title/<high id>/<low id>, or extdata instead of title. */
    private fun saveFolder(path: String): String? {
        val parts = path.split('/')
        val at = parts.indexOfFirst { it == "title" || it == "extdata" }
        return if (parts[0] != "saves" || at < 0 || parts.size <= at + 3) null else parts.take(at + 3).joinToString("/")
    }

    /** Of backups named by date, newest first: the last five, and the last of each of seven days. */
    fun toKeep(newestFirst: List<String>, dayOf: (String) -> String): Set<String> =
        newestFirst.take(5).toSet() + newestFirst.distinctBy(dayOf).take(7)
}
