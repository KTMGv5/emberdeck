package com.emberdeck.emu.cheats

import android.content.Context
import com.emberdeck.emu.library.GameNames
import com.emberdeck.emu.model.ConsoleSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

data class Cheat(val name: String, val code: String)

/** Rewrites codes, as players find them on the web, the way the cores want them. */
object CheatCodes {
    private val separators = Regex("[\\s+,;]+")
    private val hex = Regex("[0-9A-F]+")
    private val nes = Regex("[0-9A-F]{4}(\\?[0-9A-F]{2})?:[0-9A-F]{2}|[APZLGITYEOXUKSVN]{6}|[APZLGITYEOXUKSVN]{8}|[0-9A-F]{8}")
    private val snes = Regex("[0-9A-F]{8}|[0-9A-F]{4}-[0-9A-F]{4}")
    private val gameBoy = Regex("[0-9A-F]{8}|[0-9A-F]{3}-[0-9A-F]{3}(-[0-9A-F]{3})?")

    val supported = setOf(ConsoleSystem.NES, ConsoleSystem.SNES, ConsoleSystem.GBC, ConsoleSystem.GBA, ConsoleSystem.NDS, ConsoleSystem.N64)

    /** What to hand to the core one by one, or null if this isn't a code for [system]. */
    fun parse(system: ConsoleSystem, text: String): List<String>? {
        val parts = text.trim().uppercase().split(separators).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        return when (system) {
            ConsoleSystem.NES -> parts.takeIf { all -> all.all(nes::matches) }
            ConsoleSystem.SNES -> parts.map { it.replace(Regex("^([0-9A-F]{6}):"), "$1") }.takeIf { all -> all.all(snes::matches) }
            ConsoleSystem.GBC -> parts.takeIf { all -> all.all(gameBoy::matches) }
            // Lines of an address and a value, which form one program
            ConsoleSystem.GBA, ConsoleSystem.NDS, ConsoleSystem.N64 -> {
                val words = parts.flatMap { if (it.length == 12 || it.length == 16) listOf(it.take(8), it.drop(8)) else listOf(it) }
                val valueLengths = when (system) {
                    ConsoleSystem.GBA -> listOf(4, 8)
                    ConsoleSystem.N64 -> listOf(4)
                    else -> listOf(8)
                }
                val fits = words.size % 2 == 0 && words.withIndex().all { (i, word) ->
                    hex.matches(word) && if (i % 2 == 0) word.length == 8 else word.length in valueLengths
                }
                if (fits) listOf(words.joinToString("+")) else null
            }
            else -> null
        }
    }
}

/** The collection of known codes that comes with the app. */
class CheatCollection(private val context: Context) {
    /** [lists]: all there are for the game, best first. [otherVersion]: what the codes were made for, if not for this one. */
    class Found(val cheats: List<Cheat>, val otherVersion: String?, val lists: List<String>)

    /** [chosen]: the list to use, or null for those that fit best. */
    suspend fun find(system: ConsoleSystem, title: String, chosen: String? = null): Found = withContext(Dispatchers.IO) {
        var all = emptyList<String>()
        var wanted = emptyMap<String, String>()
        val lists = HashMap<String, List<Cheat>>()
        ZipInputStream(context.assets.open("cheats/${system.id}.zip").buffered(1 shl 16)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "names.txt") {
                    val names = zip.readBytes().decodeToString().split('\n')
                    val numbers = names.withIndex().associate { (i, name) -> name to i.toString() }
                    all = GameNames.match(title, names)
                    val use = if (chosen in all) listOf(chosen!!) else GameNames.matchCheats(title, names)
                    wanted = use.associateBy { numbers.getValue(it) }
                    if (wanted.isEmpty()) break
                } else wanted[entry.name]?.let { name ->
                    lists[name] = zip.readBytes().decodeToString().split('\n').map { Cheat(it.substringBefore('\t'), it.substringAfter('\t')) }
                }
                if (lists.size == wanted.size) break
            }
        }
        val cheats = wanted.values.flatMap { lists[it].orEmpty() }.distinctBy { it.code }
            .filter { CheatCodes.parse(system, it.code) != null }
        val best = wanted.values.firstOrNull()
        Found(cheats, best?.takeIf { GameNames.isOtherVersion(title, it) }, all)
    }
}

/** Codes the player added to one game, and which ones are on. */
class GameCheats(private val file: File, private val system: ConsoleSystem) {
    var mine: List<Cheat> = emptyList()
        private set
    var on: Set<String> = emptySet()
        private set
    /** The version of the game whose codes the player wants, or null for the one that fits best. */
    var list: String? = null
        private set

    init {
        runCatching {
            val saved = JSONObject(file.readText())
            list = saved.optString("list").ifEmpty { null }
            val list = saved.getJSONArray("mine")
            mine = List(list.length()) { i -> list.getJSONObject(i).let { Cheat(it.getString("name"), it.getString("code")) } }
            val active = saved.getJSONArray("on")
            on = LinkedHashSet<String>().apply { for (i in 0 until active.length()) add(active.getString(i)) }
        }
    }

    /** Everything that is on, ready for the core. */
    val active: Array<String> get() = on.flatMap { CheatCodes.parse(system, it).orEmpty() }.toTypedArray()

    fun add(cheat: Cheat) {
        mine = mine.filterNot { it.code == cheat.code } + cheat
        set(cheat.code, true)
    }

    fun remove(cheat: Cheat) {
        mine = mine - cheat
        set(cheat.code, false)
    }

    fun set(code: String, enabled: Boolean) {
        on = if (enabled) on + code else on - code
        save()
    }

    /** Codes of another version would do something else in this one, so only [known] and the player's own stay on. */
    fun use(newList: String?, known: List<Cheat>) {
        list = newList
        val fine = (known + mine).map { it.code }.toSet()
        on = on.filterTo(LinkedHashSet()) { it in fine }
        save()
    }

    fun allOff() {
        on = emptySet()
        save()
    }

    private fun save() {
        if (mine.isEmpty() && on.isEmpty() && list == null) {
            file.delete()
            return
        }
        val list = JSONArray()
        for (cheat in mine) list.put(JSONObject().put("name", cheat.name).put("code", cheat.code))
        file.parentFile?.mkdirs()
        val next = File(file.path + ".tmp")
        next.writeText(JSONObject().put("mine", list).put("on", JSONArray(on)).put("list", list).toString(2))
        next.renameTo(file)
    }
}
