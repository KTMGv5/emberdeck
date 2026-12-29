package com.emberdeck.emu.core

import android.content.Context
import android.util.Log
import com.emberdeck.emu.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** Looks for new versions on GitHub, if the player wants that. Google Play has its own way. */
class Updates(context: Context) {
    class Release(val version: String, val page: String, val news: String)

    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    /** Null until the player has been asked. Any answer also brings back a version that was skipped. */
    var wanted: Boolean?
        get() = if (prefs.contains("wanted")) prefs.getBoolean("wanted", false) else null
        set(v) = prefs.edit().remove("hidden").apply { if (v == null) remove("wanted") else putBoolean("wanted", v) }.apply()

    /** The newer version that was found, unless the player put it away. */
    val found: Release?
        get() {
            val version = prefs.getString("version", null) ?: return null
            if (wanted != true || !isNewer(version, BuildConfig.VERSION_NAME) || version == prefs.getString("hidden", null)) return null
            return Release(version, prefs.getString("page", null) ?: return null, prefs.getString("news", null).orEmpty())
        }

    fun hide(release: Release) = prefs.edit().putString("hidden", release.version).apply()

    val isDue: Boolean
        get() = ALLOWED && wanted == true && System.currentTimeMillis() - prefs.getLong("next", 0) >= 0

    /** Asks GitHub. True if there is a newer version. */
    suspend fun look(): Result<Boolean> = withContext(Dispatchers.IO) {
        // Without an answer, not again right away
        pause(TimeUnit.HOURS.toMillis(1))
        runCatching {
            val releases = JSONArray(download())
            val newest = (0 until releases.length()).map(releases::getJSONObject)
                .filter { !it.optBoolean("draft") && it.getString("html_url").startsWith(PAGES) && numbers(it.getString("tag_name")) != null }
                .maxWithOrNull { a, b -> compare(a.getString("tag_name"), b.getString("tag_name")) }
            pause(TimeUnit.DAYS.toMillis(1))
            if (newest == null) return@runCatching false
            val version = newest.getString("tag_name").removePrefix("v")
            prefs.edit().putString("version", version).putString("page", newest.getString("html_url"))
                .putString("news", news(newest.optString("body"))).apply()
            isNewer(version, BuildConfig.VERSION_NAME)
        }.onFailure { Log.w("Emberdeck-Updates", "GitHub didn't answer: $it") }
    }

    private fun pause(time: Long) = prefs.edit().putLong("next", System.currentTimeMillis() + time).apply()

    private fun download(): String {
        val connection = (URL(ADDRESS).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "Emberdeck")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            return connection.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val ALLOWED = BuildConfig.LOOKS_FOR_UPDATES
        private const val PAGES = "https://github.com/KTMGv5/emberdeck/releases/"
        private const val ADDRESS = "https://api.github.com/repos/KTMGv5/emberdeck/releases?per_page=10"
        private val VERSION = Regex("""v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})(?:-beta\.(\d{1,6}))?""")

        /** A version without "beta" comes after all its betas. */
        private fun numbers(version: String): List<Int>? = VERSION.matchEntire(version)?.groupValues?.drop(1)?.map { it.toIntOrNull() ?: Int.MAX_VALUE }

        private fun compare(a: String, b: String): Int {
            val (x, y) = (numbers(a) ?: return -1) to (numbers(b) ?: return 1)
            return x.zip(y).map { (i, j) -> i.compareTo(j) }.firstOrNull { it != 0 } ?: 0
        }

        fun isNewer(version: String, than: String): Boolean = numbers(version) != null && numbers(than) != null && compare(version, than) > 0

        /** "Beta 9" is what people call 1.0.0-beta.9. */
        fun name(version: String): String = version.substringAfter("-beta.", "").let { if (it.isEmpty()) version else "beta $it" }

        /** The first part of "What's new", without the signs that make text bold. */
        fun news(notes: String): String = notes.replace("\r", "").substringAfter("## What's new\n", "").split(Regex("(?m)^##")).first()
            .replace("**", "").replace(Regex("(?m)^- "), "• ").trim().let { if (it.length > 900) it.take(900).substringBeforeLast(' ') + "…" else it }
    }
}
