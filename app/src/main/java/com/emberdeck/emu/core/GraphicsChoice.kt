package com.emberdeck.emu.core

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.util.Log
import com.emberdeck.emu.model.ConsoleSystem
import java.io.File
import java.util.Date
import kotlin.concurrent.thread

/**
 * Whether games are drawn with OpenGL or Vulkan. The player chooses for each console, but a game that
 * Vulkan has failed goes back to OpenGL. All of this is about this phone, so it isn't in backups.
 */
class GraphicsChoice(private val context: Context) {
    private val prefs = context.getSharedPreferences("graphics", Context.MODE_PRIVATE)

    /** Whether there is a choice at all. 3DS games need a newer Vulkan than ours does, and other 3D cores have none. */
    fun hasVulkan(system: ConsoleSystem, coreId: String): Boolean =
        coreId !in WITHOUT_VULKAN && context.packageManager.hasSystemFeature(
            PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, if (system == ConsoleSystem.N3DS) VULKAN_1_1 else VULKAN_1_0
        )

    fun usesVulkan(system: ConsoleSystem, romId: String): Boolean =
        prefs.getBoolean("vulkan_${system.id}", false) && !prefs.contains("failed_$romId")

    /** Choosing Vulkan also gives it another chance in this game. */
    fun choose(system: ConsoleSystem, romId: String, vulkan: Boolean) = prefs.edit().apply {
        putBoolean("vulkan_${system.id}", vulkan)
        if (vulkan) remove("failed_$romId")
    }.apply()

    /** [told]: the player already knows. */
    fun setFailed(romId: String, told: Boolean) = prefs.edit().putBoolean("failed_$romId", told).apply()

    /** True once if this game fell back to OpenGL and the player hasn't been told. */
    fun takeNews(romId: String): Boolean {
        if (prefs.getBoolean("failed_$romId", true)) return false
        setFailed(romId, told = true)
        return true
    }

    /** Notes on disk that this game is being drawn with Vulkan right now, or with null that none is. */
    fun setPlaying(romId: String?) = prefs.edit().apply {
        if (romId == null) remove(PLAYING) else putString(PLAYING, "${Process.myPid()} $romId")
    }.commit()

    /** If the app crashed while it drew with Vulkan, that game uses OpenGL from now on. */
    fun checkLastTime() {
        val (pid, romId) = prefs.getString(PLAYING, null)?.split(' ', limit = 2) ?: return
        if (pid.toInt() == Process.myPid()) return
        setPlaying(null)
        val exit = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(null, pid.toInt(), 1).firstOrNull()?.let { it.reason to "$it" }
                ?: return // Android notes every crash, so the phone went off, for example with an empty battery
        } else null
        if (!wasCrash(exit?.first)) return
        Log.w("Emberdeck-Vulkan", "The app crashed while it drew with Vulkan, so this game uses OpenGL now")
        setFailed(romId, told = false)
        thread(name = "Crash report") { report(pid, exit?.second) }
    }

    /** For finding out why. Apps can read what they have logged themselves, and it stays on the phone. */
    private fun report(pid: String, exit: String?) = runCatching {
        val log = ProcessBuilder("logcat", "-d", "-t", "400", "--pid=$pid").redirectErrorStream(true).start()
            .inputStream.bufferedReader().use { it.readText() }
        File(context.filesDir, REPORT).writeText(
            "${Date()}\n${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n$exit\n\n$log"
        )
    }

    companion object {
        private const val PLAYING = "playing"
        const val REPORT = "vulkan_crash.txt"
        private const val VULKAN_1_0 = 0x400003
        private const val VULKAN_1_1 = 0x401000
        private val WITHOUT_VULKAN = listOf("citra", "melondsds", "parallel_n64")

        /** [reason]: one of [ApplicationExitInfo], or null if Android is too old to say, when a crash is the likeliest. */
        fun wasCrash(reason: Int?): Boolean = reason == null || reason in listOf(
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR
        )
    }
}
