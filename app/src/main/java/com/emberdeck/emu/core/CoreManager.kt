package com.emberdeck.emu.core

import android.content.Context
import android.net.Uri
import android.os.Build
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.CoreSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipInputStream

class CoreManager(private val context: Context) {

    val activeAbi: String by lazy {
        val supported = Build.SUPPORTED_ABIS.toList()
        // Listed in order of preference; x86_64 devices may also list arm64 via translation,
        // but a translated core can't be loaded into our native x86_64 process.
        supported.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
            ?: supported.firstOrNull() ?: "arm64-v8a"
    }

    val coresDir: File
        get() = File(context.filesDir, "cores/$activeAbi").apply { mkdirs() }

    val systemDir: File
        get() = File(context.filesDir, "system").apply { mkdirs() }

    val savesDir: File
        get() = File(context.filesDir, "saves").apply { mkdirs() }

    val statesDir: File
        get() = File(context.filesDir, "states").apply { mkdirs() }

    fun cheatFile(system: ConsoleSystem, romPath: String) =
        File(context.filesDir, "cheats/${system.id}_${File(romPath).nameWithoutExtension}.json")

    private fun bundledFile(coreSpec: CoreSpec) =
        File(context.applicationInfo.nativeLibraryDir, "lib${coreSpec.fileName}")

    /** Built into the app, so there is nothing to download. */
    fun isBundled(coreSpec: CoreSpec): Boolean = bundledFile(coreSpec).exists()

    /** A core the player imported comes first, then the built-in one, then a download. */
    fun getCoreFile(coreSpec: CoreSpec): File =
        if (!ExternalCores.ALLOWED) bundledFile(coreSpec)
        else listOf(ExternalCores.importedFile(coresDir, coreSpec), bundledFile(coreSpec)).firstOrNull { it.exists() }
            ?: ExternalCores.downloadedFile(coresDir, coreSpec)

    fun isImported(coreSpec: CoreSpec): Boolean =
        ExternalCores.ALLOWED && ExternalCores.importedFile(coresDir, coreSpec).exists()

    fun isCoreInstalled(coreSpec: CoreSpec): Boolean {
        val f = getCoreFile(coreSpec)
        return f.exists() && f.length() > 1024L
    }

    fun getInstalledCoreForSystem(system: ConsoleSystem): File? {
        for (core in system.cores) {
            val f = getCoreFile(core)
            if (f.exists() && f.length() > 1024L) return f
        }
        return null
    }

    /**
     * The core for one game: the player's pick, or the system's first. Games with save states from
     * the core a system started out with stay with it, as only that core can read them.
     */
    fun getCoreForGame(system: ConsoleSystem, romPath: String, picked: String?): CoreSpec? {
        val installed = system.cores.filter { isCoreInstalled(it) }
        val preferred = picked ?: system.originalCoreId.takeIf { hasStates(system, romPath, it) }
        return installed.firstOrNull { it.id == preferred } ?: installed.firstOrNull()
    }

    private fun hasStates(system: ConsoleSystem, romPath: String, coreId: String): Boolean {
        val spec = system.cores.first { it.id == coreId }
        return (1..4).any { stateFile(system, romPath, coreId, it).exists() } ||
            listOf(spec.fileName, "lib${spec.fileName}").any { autoStateFile(system, romPath, it).exists() }
    }

    /** Where the game is picked up again. */
    fun autoStateFile(system: ConsoleSystem, romPath: String, coreFileName: String) = File(
        statesDir,
        "${system.id}_${File(romPath).nameWithoutExtension}.${File(coreFileName).nameWithoutExtension}.auto.state"
    )

    /** One core can't read another's states. The first core each system had keeps the plain name. */
    fun stateFile(system: ConsoleSystem, romPath: String, coreId: String, slot: Int): File {
        val core = if (coreId == system.originalCoreId) "" else ".$coreId"
        return File(statesDir, "${system.id}_${File(romPath).nameWithoutExtension}$core.slot$slot.state")
    }

    fun getInstalledCoreSpecForSystem(system: ConsoleSystem): CoreSpec? {
        return system.cores.firstOrNull { isCoreInstalled(it) }
    }

    suspend fun importBiosFile(uri: Uri, fileName: String): Result<File> = withContext(Dispatchers.IO) {
        try {
            val safeName = File(fileName).name
            val dest = File(systemDir, safeName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read BIOS file"))
            Result.success(dest)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun isDolphinSysInstalled(): Boolean = File(systemDir, "dolphin-emu/Sys/Shaders").exists() &&
        // The files have to fit the built-in core, so those of an older version are replaced
        (bundledSysVersion == null || sysVersionFile.takeIf { it.exists() }?.readText() == bundledSysVersion)

    private val sysVersionFile get() = File(systemDir, "dolphin-emu/Sys/emberdeck-version")

    /** Null if this build of the app comes without Dolphin's system files. */
    private val bundledSysVersion: String? by lazy {
        runCatching {
            val crc = CRC32()
            context.assets.open(DOLPHIN_SYS_ASSET).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    crc.update(buf, 0, n)
                }
            }
            crc.value.toString(16)
        }.getOrNull()
    }

    private fun unpackBundledSys(version: String): File {
        val sys = File(systemDir, "dolphin-emu/Sys")
        val fresh = File(systemDir, "dolphin-emu/Sys.new")
        fresh.deleteRecursively()
        ZipInputStream(context.assets.open(DOLPHIN_SYS_ASSET).buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val out = File(fresh, entry.name.removePrefix("Sys/"))
                out.parentFile?.mkdirs()
                out.outputStream().use { zip.copyTo(it) }
            }
        }
        File(fresh, sysVersionFile.name).writeText(version)
        sys.deleteRecursively()
        check(fresh.renameTo(sys)) { "Couldn't set up Dolphin's system files" }
        return sys
    }

    /** Unpacks the built-in files, or fetches them if this build comes without. */
    suspend fun setUpDolphinSys(onProgress: (percent: Int, status: String) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        val version = bundledSysVersion ?: return@withContext ExternalCores.downloadDolphinSys(context, systemDir, onProgress)
        onProgress(50, "Setting up Wii and GameCube support...")
        runCatching { unpackBundledSys(version) }
    }

    companion object {
        private const val DOLPHIN_SYS_ASSET = "dolphin-sys.zip"
    }
}
