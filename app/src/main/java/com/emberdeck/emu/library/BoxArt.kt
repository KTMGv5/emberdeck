package com.emberdeck.emu.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.emberdeck.emu.BuildConfig
import com.emberdeck.emu.model.ConsoleSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Not in the Google Play version, as the pictures belong to the games' makers.
 *
 * Pictures of game boxes from the libretro thumbnails project on GitHub. The list of a console's
 * pictures is matched on the phone, so only the names of pictures that exist are asked for.
 */
class BoxArt(private val context: Context) {
    private val dir = File(context.filesDir, "boxart").apply { if (ALLOWED) mkdirs() else deleteRecursively() }
    private val prefs = context.getSharedPreferences("box_art", Context.MODE_PRIVATE)

    /** Null until the player was asked. */
    var wanted: Boolean?
        get() = if (!ALLOWED) false else if (prefs.contains("wanted")) prefs.getBoolean("wanted", false) else null
        set(v) = prefs.edit().putBoolean("wanted", v == true).apply()

    fun file(game: RomEntry) = File(dir, "${game.id}.jpg")
    private fun noneFile(game: RomEntry) = File(dir, "${game.id}.none")

    /** Gets what is missing, calling [onNew] after each picture. Returns how many games have none. */
    suspend fun fetch(games: List<RomEntry>, retry: Boolean, onNew: suspend () -> Unit): Result<Int> = lock.withLock {
        runCatching {
            var without = 0
            for (game in games) {
                if (file(game).exists()) continue
                if (!retry && isFresh(noneFile(game))) {
                    without++
                    continue
                }
                if (fetch(game)) {
                    noneFile(game).delete()
                    onNew()
                } else {
                    noneFile(game).writeText("")
                    noneFile(game).setLastModified(System.currentTimeMillis())
                    without++
                }
            }
            without
        }
    }

    /** After a game has got another name, so that it is looked for again. */
    fun forget(game: RomEntry) {
        noneFile(game).delete()
        if (!GameNames.isSame(game.title, game.matchName)) file(game).delete()
    }

    private suspend fun fetch(game: RomEntry): Boolean = withContext(Dispatchers.IO) {
        for (folder in FOLDERS[game.system].orEmpty()) {
            // A picture can be missing though it is on the list, so there is a second try
            for (name in GameNames.match(game.matchName, names(folder)).take(2)) {
                val picture = picture(folder, name) ?: continue
                val next = File(dir, "next.tmp")
                next.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                if (next.renameTo(file(game))) return@withContext true
            }
        }
        false
    }

    private fun names(folder: String): List<String> {
        val list = File(dir, "$folder.txt")
        if (!isFresh(list)) {
            val tree = JSONObject(download("https://api.github.com/repos/libretro-thumbnails/$folder/git/trees/master:Named_Boxarts").decodeToString()).getJSONArray("tree")
            val names = List(tree.length()) { tree.getJSONObject(it).getString("path") }.filter { it.endsWith(".png") }.map { it.removeSuffix(".png") }
            val next = File(dir, "$folder.tmp")
            next.writeText(names.joinToString("\n"))
            next.renameTo(list)
        }
        return list.readLines()
    }

    private fun picture(folder: String, name: String): Bitmap? {
        var file = "$name.png"
        repeat(3) {
            val data = try {
                download("https://raw.githubusercontent.com/libretro-thumbnails/$folder/master/Named_Boxarts/${Uri.encode(file)}")
            } catch (_: FileNotFoundException) {
                return null
            }
            // Pictures shared by several versions are links: a text file with another's name
            if (data.size < 300 && data.decodeToString().endsWith(".png")) file = data.decodeToString().substringAfterLast('/')
            else return shrink(data)
        }
        return null
    }

    private fun shrink(data: ByteArray): Bitmap? {
        val full = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        val scale = MAX_SIDE / maxOf(full.width, full.height).toFloat()
        return if (scale >= 1) full else Bitmap.createScaledBitmap(full, (full.width * scale).toInt(), (full.height * scale).toInt(), true)
    }

    private fun download(address: String): ByteArray {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "Emberdeck")
        }
        try {
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    private fun isFresh(file: File) = System.currentTimeMillis() - file.lastModified() < TimeUnit.DAYS.toMillis(30)

    companion object {
        const val ALLOWED = BuildConfig.DOWNLOADS_BOX_ART
        private const val MAX_SIDE = 480f
        private val lock = Mutex()
        private val FOLDERS = mapOf(
            ConsoleSystem.NES to listOf("Nintendo_-_Nintendo_Entertainment_System", "Nintendo_-_Family_Computer_Disk_System"),
            ConsoleSystem.SNES to listOf("Nintendo_-_Super_Nintendo_Entertainment_System"),
            ConsoleSystem.GBC to listOf("Nintendo_-_Game_Boy_Color", "Nintendo_-_Game_Boy"),
            ConsoleSystem.GBA to listOf("Nintendo_-_Game_Boy_Advance"),
            ConsoleSystem.NDS to listOf("Nintendo_-_Nintendo_DS"),
            ConsoleSystem.N3DS to listOf("Nintendo_-_Nintendo_3DS"),
            ConsoleSystem.WII to listOf("Nintendo_-_Wii", "Nintendo_-_GameCube"),
            ConsoleSystem.N64 to listOf("Nintendo_-_Nintendo_64"),
            ConsoleSystem.VB to listOf("Nintendo_-_Virtual_Boy"),
            ConsoleSystem.MINI to listOf("Nintendo_-_Pokemon_Mini"),
            ConsoleSystem.GW to listOf("Handheld_Electronic_Game")
        )
    }
}
