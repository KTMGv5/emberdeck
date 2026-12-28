package com.emberdeck.emu.library

import java.text.Normalizer

/**
 * Finds a game in a list of names like "Mortal Kombat II (USA) (Rev 1)". File names may differ in
 * their punctuation, as some of it isn't allowed in them, and in what is in brackets.
 */
object GameNames {
    private val brackets = Regex("""[(\[](.*?)[)\]]""")
    private val regions = setOf(
        "usa", "europe", "japan", "world", "australia", "germany", "france", "spain", "italy", "korea", "china",
        "netherlands", "sweden", "brazil", "canada", "asia", "taiwan", "uk", "scandinavia", "russia"
    )
    private val and = Regex("(?<![a-z0-9])and(?![a-z0-9])")
    private val devices = setOf("game genie", "gameshark", "action replay", "pro action replay", "codebreaker", "code breaker", "xploder", "goldfinger")
    private val unfinished = Regex("beta|proto|demo|sample|kiosk|pirate|unl|hack|^b\\d*$|^h\\d*$|^t\\d*$|^p\\d*$")

    private class Name(text: String) {
        val key = key(text.substringBefore(" (").substringBefore(" ["))
        val tags = brackets.findAll(text).flatMap { it.groupValues[1].split(',', '_', '+') }.map { it.trim().lowercase() }.toSet()
        val regions = tags intersect GameNames.regions
        val revision = tags.firstOrNull { it.startsWith("rev ") || it.matches(Regex("v\\d.*")) }?.removePrefix("rev ")?.takeIf { it != "0" }
        val isUnfinished = tags.any { unfinished.containsMatchIn(it) }
        val device = tags.firstOrNull { it in devices }
    }

    /**
     * Letters and digits only, with a leading article where it is spoken. "&" is written as "and", as "_",
     * or not at all, so none of these count.
     */
    private fun key(title: String): String {
        val article = Regex("^(.*?), (The|A|An|Le|La|Les|Die|Der|Das|El)\\b(.*)$").find(title.replace('_', ','))
        val spoken = article?.let { (_, main, word, rest) -> "$word $main$rest" } ?: title
        return Normalizer.normalize(spoken, Normalizer.Form.NFD).lowercase().replace(and, " ").filter { it in 'a'..'z' || it in '0'..'9' }
    }

    private operator fun MatchResult.component1() = value
    private operator fun MatchResult.component2() = groupValues[1]
    private operator fun MatchResult.component3() = groupValues[2]
    private operator fun MatchResult.component4() = groupValues[3]

    private fun score(wanted: Name, other: Name): Int {
        var score = 0
        // Without a region in the file name, most players have the American version
        val home = wanted.regions.ifEmpty { setOf("usa") }
        if ((home intersect other.regions).isNotEmpty()) score += 20 else if ("world" in other.regions || "world" in home) score += 15
        else if ("europe" in other.regions || "usa" in other.regions) score += 5
        if (wanted.revision == other.revision) score += 8
        if (wanted.isUnfinished != other.isUnfinished) score -= 30
        return score + (wanted.tags intersect other.tags).size
    }

    /** "Legend of Zelda, The - A Link to the Past (USA)" as people say it. */
    fun spoken(name: String): String {
        val title = name.substringBefore(" (").substringBefore(" [")
        return title.replace(Regex("^(.*?), (The|A|An|Le|La|Les|Die|Der|Das|El)(?= - |$)"), "$2 $1")
    }

    /** Whether two names are of the same game, in any version. */
    fun isSame(a: String, b: String) = Name(a).key == Name(b).key

    /** The names closest to [title], best first. Empty if none is the same game. */
    fun match(title: String, names: Collection<String>): List<String> {
        val wanted = Name(title)
        if (wanted.key.isEmpty()) return emptyList()
        return names.filter { it.isNotEmpty() && sameStart(it, wanted.key) }.map { it to Name(it) }
            .filter { it.second.key == wanted.key }
            .sortedWith(compareByDescending<Pair<String, Name>> { score(wanted, it.second) }.thenBy { it.first.length })
            .map { it.first }
    }

    // Saves taking thousands of names apart
    private fun sameStart(name: String, key: String) = name.length >= key.length / 2

    /** Everything that fits this version of a game: the best match, and lists that are kept by cheat device. */
    fun matchCheats(title: String, names: Collection<String>): List<String> {
        val all = match(title, names)
        val best = all.firstOrNull() ?: return emptyList()
        val regions = Name(title).regions.ifEmpty { Name(best).regions }
        return listOf(best) + all.drop(1).filter {
            val name = Name(it)
            name.device != null && (name.regions intersect (regions + "world")).isNotEmpty() &&
                (name.revision == null || name.revision == Name(title).revision)
        }
    }

    /** Whether [name] is another revision or region than [title], so that its cheats may not work. */
    fun isOtherVersion(title: String, name: String): Boolean {
        val a = Name(title)
        val b = Name(name)
        return a.revision != b.revision || (a.regions.isNotEmpty() && "world" !in b.regions && (a.regions intersect b.regions).isEmpty())
    }
}
