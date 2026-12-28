package com.emberdeck.emu.achievements

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import com.emberdeck.emu.BuildConfig
import com.emberdeck.emu.model.ConsoleSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Achievement(val earned: Boolean, val points: Int, val title: String, val text: String, val progress: String, val picture: String) {
    companion object {
        /** Lines as made by nativeListAchievements. */
        fun parse(lines: String): List<Achievement> = lines.split('\n').mapNotNull { line ->
            val f = line.split('\t')
            if (f.size == 6) Achievement(f[0] == "1", f[1].toIntOrNull() ?: 0, f[2], f[3], f[4], f[5]) else null
        }
    }
}

/** The player's account at retroachievements.org, and the way there. */
class RetroAchievements(context: Context) {
    private val prefs = context.getSharedPreferences("achievements", Context.MODE_PRIVATE)

    val user: String? get() = prefs.getString("user", null)
    val token: String? get() = prefs.getString("token", null)
    val isSignedIn get() = user != null && token != null

    /** Another server than the real one, for tests. Debug builds only. */
    val server: String
        get() = if (!BuildConfig.DEBUG) "" else runCatching {
            Runtime.getRuntime().exec(arrayOf("getprop", "debug.emberdeck.ra")).inputStream.reader().readText().trim()
        }.getOrDefault("")

    /** The password is sent once and not kept, only the key the site returns for it. */
    suspend fun signIn(name: String, password: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val host = server.ifEmpty { "https://retroachievements.org" }
            val (_, body) = request("$host/dorequest.php", "r=login2&u=${encode(name)}&p=${encode(password)}")
            val answer = runCatching { JSONObject(body.decodeToString()) }.getOrNull() ?: error("RetroAchievements gave no proper answer. Try again later.")
            check(answer.optBoolean("Success")) { answer.optString("Error").ifEmpty { "Wrong name or password" } }
            val user = answer.getString("User")
            prefs.edit().putString("user", user).putString("token", answer.getString("Token")).apply()
            user
        }
    }

    fun signOut() = prefs.edit().clear().apply()

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val pictures = LruCache<String, Bitmap>(80)

        /** RetroAchievements' number for a console, or null if it isn't supported here. */
        fun consoleId(system: ConsoleSystem, fileName: String): Int? = when (system) {
            ConsoleSystem.NES -> 7
            ConsoleSystem.SNES -> 3
            ConsoleSystem.GBC -> if (fileName.endsWith(".gbc", ignoreCase = true)) 6 else 4
            ConsoleSystem.GBA -> 5
            ConsoleSystem.NDS -> 18
            ConsoleSystem.N64 -> 2
            ConsoleSystem.VB -> 28
            ConsoleSystem.MINI -> 24
            else -> null
        }

        /** Goes on when the game is closed, so that something just earned still arrives. */
        fun send(url: String, post: String, onAnswer: (status: Int, body: ByteArray) -> Unit) {
            scope.launch {
                val (status, body) = runCatching { request(url, post) }.getOrDefault(-2 to ByteArray(0))
                onAnswer(status, body)
            }
        }

        suspend fun picture(url: String): Bitmap? {
            if (url.isEmpty()) return null
            pictures.get(url)?.let { return it }
            return withContext(Dispatchers.IO) {
                runCatching {
                    val (_, data) = request(url, "")
                    BitmapFactory.decodeByteArray(data, 0, data.size)
                }.getOrNull()?.also { pictures.put(url, it) }
            }
        }

        private fun request(url: String, post: String): Pair<Int, ByteArray> {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Emberdeck/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE}) rcheevos/12.5")
            }
            try {
                if (post.isNotEmpty()) {
                    connection.doOutput = true
                    connection.outputStream.use { it.write(post.toByteArray()) }
                }
                val status = connection.responseCode
                val stream = if (status < 400) connection.inputStream else connection.errorStream
                return status to (stream?.use { it.readBytes() } ?: ByteArray(0))
            } finally {
                connection.disconnect()
            }
        }

        private fun encode(text: String) = URLEncoder.encode(text, "UTF-8")
    }
}
