package com.emberdeck.emu.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.emberdeck.emu.backup.SaveBackups
import com.emberdeck.emu.model.ConsoleSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** One file found in the games folder. [folders] lead to it, outermost first. */
data class FoundFile(val folders: List<String>, val name: String, val sizeBytes: Long, val address: String)

/** [games] counts all games in the folder, also those that were copied into the app before. */
data class ScanResult(val added: Int, val games: Int, val archives: Int)

/** The folder the player picked for games, with one subfolder for each console. */
class GameFolder(private val context: Context) {
    private val prefs = context.getSharedPreferences("game_folder", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver

    private val tree: Uri? get() = prefs.getString("tree", null)?.let(Uri::parse)
    private val rootId: String? get() = prefs.getString("root", null)

    val isSet get() = tree != null

    /** Like "Emberdeck" or "Documents/Emberdeck". */
    val label: String get() = rootId?.substringAfter(':')?.ifEmpty { null } ?: "Games folder"

    /** False once the player has revoked access, or removed the memory card for good. */
    val isReadable: Boolean
        get() = tree?.let { t -> resolver.persistedUriPermissions.any { it.uri == t && it.isReadPermission } } ?: false

    /** Remembers the picked folder and makes the console folders that aren't there yet. */
    suspend fun use(picked: Uri) = withContext(Dispatchers.IO) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(picked, flags)
        var root = DocumentsContract.getTreeDocumentId(picked)
        // Don't litter a folder that is shared with everything else
        if (GameSorter.isSharedFolder(root)) root = findOrCreate(picked, root, "Emberdeck")
        // Someone's "Roms/3DS" only holds games for one console
        if (!GameSorter.isConsoleFolder(root)) {
            val present = children(picked, root).filter { it.isFolder }
            for (system in ConsoleSystem.available) {
                if (present.none { GameSorter.systemOfFolder(it.name) == system }) create(picked, root, system.shortName)
            }
        }
        val old = tree
        prefs.edit().putString("tree", picked.toString()).putString("root", root).apply()
        if (old != null && old != picked) {
            runCatching { resolver.releasePersistableUriPermission(old, flags) }
        }
    }

    /** Every file in the folder and all folders below it. Throws if the folder can't be read. */
    suspend fun list(): List<FoundFile> = withContext(Dispatchers.IO) {
        val tree = checkNotNull(tree)
        val found = mutableListOf<FoundFile>()
        val todo = ArrayDeque(listOf(checkNotNull(rootId) to emptyList<String>()))
        while (todo.isNotEmpty()) {
            val (id, folders) = todo.removeFirst()
            for (child in children(tree, id)) {
                if (child.name.startsWith(".")) continue
                if (folders.isEmpty() && child.isFolder && child.name == SaveBackups.FOLDER) continue
                if (!child.isFolder) {
                    val address = DocumentsContract.buildDocumentUriUsingTree(tree, child.id).toString()
                    found += FoundFile(folders, child.name, child.size, address)
                } else if (folders.size < MAX_DEPTH) {
                    todo += child.id to folders + child.name
                }
            }
        }
        found
    }

    /** Names and addresses of the files in [path], like "Saves/Old". Empty if it isn't there. */
    suspend fun files(path: String): Map<String, String> = withContext(Dispatchers.IO) {
        val tree = checkNotNull(tree)
        val id = path.split('/').fold(rootId) { parent, name ->
            parent?.let { p -> children(tree, p).firstOrNull { it.isFolder && it.name == name }?.id }
        }
        id?.let { children(tree, it) }.orEmpty().filterNot { it.isFolder }.associate { it.name to it.id }
    }

    /** Copies [source] here, taking the place of an older [name] only once all of it has arrived. */
    suspend fun write(path: String, name: String, source: File) = withContext(Dispatchers.IO) {
        val tree = checkNotNull(tree)
        val parent = path.split('/').fold(checkNotNull(rootId)) { id, folder ->
            children(tree, id).firstOrNull { it.isFolder && it.name == folder }?.id ?: create(tree, id, folder)
        }
        val partName = "$name.part"
        children(tree, parent).filter { it.name == partName }.forEach { delete(it.id) }
        val part = create(tree, parent, partName, "application/octet-stream")
        val address = DocumentsContract.buildDocumentUriUsingTree(tree, part)
        checkNotNull(resolver.openOutputStream(address, "w")).use { out -> source.inputStream().use { it.copyTo(out) } }
        val arrived = children(tree, parent).firstOrNull { it.id == part }?.size
        check(arrived == source.length()) { "The backup couldn't be written completely" }
        children(tree, parent).filter { it.name == name }.forEach { delete(it.id) }
        checkNotNull(DocumentsContract.renameDocument(resolver, address, name)) { "The backup couldn't be named" }
    }

    suspend fun read(id: String, to: File): Unit = withContext(Dispatchers.IO) {
        val input = resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(checkNotNull(tree), id))
        checkNotNull(input) { "The backup can't be read" }.use { from -> to.outputStream().use { from.copyTo(it) } }
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(checkNotNull(tree), id))
    }

    private class Child(val id: String, val name: String, val isFolder: Boolean, val size: Long)

    private fun children(tree: Uri, id: String): List<Child> {
        val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE
        )
        val cursor = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null)
        return checkNotNull(cursor) { "The games folder can't be read" }.use {
            buildList {
                while (it.moveToNext()) {
                    add(Child(it.getString(0), it.getString(1) ?: continue, it.getString(2) == Document.MIME_TYPE_DIR, it.getLong(3)))
                }
            }
        }
    }

    private fun create(tree: Uri, parent: String, name: String, type: String = Document.MIME_TYPE_DIR): String {
        val made = DocumentsContract.createDocument(
            resolver, DocumentsContract.buildDocumentUriUsingTree(tree, parent), type, name
        )
        return DocumentsContract.getDocumentId(checkNotNull(made) { "Couldn't create $name" })
    }

    private fun findOrCreate(tree: Uri, parent: String, name: String): String =
        children(tree, parent).firstOrNull { it.isFolder && it.name.equals(name, ignoreCase = true) }?.id
            ?: create(tree, parent, name)

    private companion object {
        const val MAX_DEPTH = 8
    }
}
