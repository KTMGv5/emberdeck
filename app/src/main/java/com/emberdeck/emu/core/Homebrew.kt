package com.emberdeck.emu.core

import android.content.Context
import android.net.Uri
import com.emberdeck.emu.BuildConfig
import com.emberdeck.emu.library.RomEntry
import com.emberdeck.emu.library.RomLibrary
import com.emberdeck.emu.model.ConsoleSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * A game that its maker gives away along with its source. [license] is for the code and the art, as the maker
 * states it. [page] is its repository on GitHub, and [file] what is downloaded from there. It has to be exactly
 * the file that was tried out, so it is checked against [sha256].
 */
class HomebrewGame(
    val title: String, val maker: String, val system: ConsoleSystem, val about: String, val license: String,
    private val repository: String, private val file: String, val size: Int, val sha256: String
) {
    val page get() = "https://github.com/$repository"
    val address get() = "$page/releases/download/$file"
    val fileName get() = "$title.${file.substringAfterLast('.')}"
}

/**
 * The games in the homebrew shop. Not in the Google Play version.
 *
 * Only games whose code and art are both under a free license, that aren't built on someone else's game,
 * and whose makers don't object to it. Look for all three before adding one, and play it.
 */
object Homebrew {
    const val ALLOWED = BuildConfig.HAS_HOMEBREW

    val GAMES = listOf(
        HomebrewGame("Delve", "pandymic", ConsoleSystem.NDS, "An endless descent into a crypt, room by room, with upgrades to buy between runs.",
            "MIT", "pandymic/delve-nds", "v2.5.1/delve-v2.5.1.nds", 2520064, "4957cf1c4094c66fbf898c1da2fe15a016a7ce2fa84840545340c185ba386815"),
        HomebrewGame("Remote Access", "DangerBlack", ConsoleSystem.NDS, "Draw shapes, choose what they're made of, and let physics carry you through 30 puzzle levels.",
            "MIT", "DangerBlack/remote-access", "v0.11.0/remote-access.nds", 193984, "650eea2f1923741349cb7ec7ba0c807fb2a5c177a6bb899778db506397c0fb03"),
        HomebrewGame("Blimp Chicken DS", "My-name-is-TJ", ConsoleSystem.NDS, "Fly an airship none too soberly between skyscrapers and fighter jets. For grown-ups: it has drinking and smoking.",
            "CC0", "My-name-is-TJ/blimp-chicken-ds", "NdsFile/BlimpChicken.nds", 1145856, "aab097308bcdb018a2e2516ec5d668aa5aeb7ff69d12ddb6bdf57e2506a1814e"),
        HomebrewGame("Pistol Pong DS", "Jonatan6", ConsoleSystem.NDS, "Table tennis where the paddles shoot. Against the console, or two players on one.",
            "GPL 3", "Jonatan6/Pistol-Pong-DS", "v1.0/Pistol-Pong-DS.nds", 190976, "7074568e93813b29fc89e6efdfb7b0e3964df867e790c95919fb6c917aca9a12"),
        HomebrewGame("Cellular Automata DS", "Asier Iturralde Sarasola", ConsoleSystem.NDS, "Not a game but a toy: simple rules that grow into patterns, like Conway's Game of Life.",
            "GPL 3", "aldatsa/cellular-automata-ds", "v0.11.0/cellular-automata-ds.nds", 247808, "1c3e3665f084cedb832801719130d8430ce18e7ae6f5baab7ed9c37a8a745a77"),
        HomebrewGame("µCity", "Antonio Niño Díaz", ConsoleSystem.GBC, "Build a city and keep it running, with power, traffic, taxes and the odd disaster.",
            "GPL 3, art CC BY-SA 4.0", "AntonioND/ucity", "v1.3/ucity.gbc", 131072, "9422ee2ca7b7ea1d46b58b2a429fff3f354dfd3e732dee1e7ae6220f148ce6e0"),
        HomebrewGame("Libbet and the Magic Floor", "Damian Yerrick", ConsoleSystem.GBC, "A puzzle game about rolling across every tile of a floor.",
            "zlib", "pinobatch/libbet", "v0.08/libbet.gb", 32768, "3607412031c8287cf878299ce96e581e85b852dde703806343b95576fa3ff1a9"),
        HomebrewGame("Thwaite", "Damian Yerrick", ConsoleSystem.NES, "Defend a small town from missiles with fireworks, night after night.",
            "GPL 3", "pinobatch/thwaite-nes", "v0.04/thwaite.nes", 24592, "a2df24d9c9f72e56c2fdc4c703becc47a5700ad0158da8208247635ebeb3779c"),
        HomebrewGame("Concentration Room", "Damian Yerrick", ConsoleSystem.NES, "Find the pairs of cards, alone or against someone.",
            "GPL 3", "pinobatch/croom-nes", "v0.02a/croom.nes", 24592, "2ce17df1ad66a8a0533c0a8739f5b5ebe275c264924bbe350c42c5ac0394f20e")
    )

    private fun prefs(context: Context) = context.getSharedPreferences("homebrew", Context.MODE_PRIVATE)

    /** The game in the library, if it was got here and is still there. */
    fun installed(context: Context, library: RomLibrary, game: HomebrewGame): RomEntry? =
        prefs(context).getString(game.sha256, null)?.let(library::find)?.takeUnless { it.missing || it.hidden }

    /** Downloads [game] and puts it in the library. [onProgress] gets percent, on another thread. */
    suspend fun get(context: Context, library: RomLibrary, game: HomebrewGame, onProgress: (Int) -> Unit): Result<RomEntry> = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "homebrew").apply { mkdirs() }
        val file = File(folder, game.fileName)
        try {
            runCatching {
                download(game, file, onProgress)
                library.importRom(Uri.fromFile(file), game.system).getOrThrow().also { entry ->
                    prefs(context).edit().putString(game.sha256, entry.id).apply()
                }
            }
        } finally {
            file.delete()
        }
    }

    private fun download(game: HomebrewGame, to: File, onProgress: (Int) -> Unit) {
        val connection = (URL(game.address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "Emberdeck")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("GitHub answered ${connection.responseCode}")
            connection.inputStream.use { input -> to.outputStream().use { copyChecked(input, it, game, onProgress) } }
        } finally {
            connection.disconnect()
        }
    }

    /** Fails if it isn't the file on the list, and as soon as it's longer. */
    fun copyChecked(from: java.io.InputStream, to: java.io.OutputStream, game: HomebrewGame, onProgress: (Int) -> Unit) {
        val sum = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var done = 0
        while (true) {
            val n = from.read(buffer)
            if (n < 0) break
            done += n
            if (done > game.size) throw WrongFile()
            sum.update(buffer, 0, n)
            to.write(buffer, 0, n)
            onProgress((done * 100L / game.size).toInt())
        }
        if (sum.digest().joinToString("") { "%02x".format(it) } != game.sha256) throw WrongFile()
    }

    class WrongFile : IOException("This isn't the file that was tried out")
}
