package com.emberdeck.emu.core

import android.content.Context
import android.net.Uri
import com.emberdeck.emu.model.CoreSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Cores that don't come with the app. Google Play doesn't allow apps to fetch code from elsewhere,
 * so the Play version has an empty stand-in for this file, in src/play.
 */
object ExternalCores {
    const val ALLOWED = true

    private const val BUILDBOT = "https://buildbot.libretro.com"

    fun downloadUrl(abi: String, coreId: String) = "$BUILDBOT/nightly/android/latest/$abi/${coreId}_libretro_android.so.zip"

    fun importedFile(coresDir: File, core: CoreSpec) = File(File(coresDir, "imported").apply { mkdirs() }, core.fileName)

    fun downloadedFile(coresDir: File, core: CoreSpec) = File(coresDir, core.fileName)

    suspend fun download(
        context: Context, manager: CoreManager, core: CoreSpec, onProgress: (percent: Int, status: String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val zip = File(context.cacheDir, "${core.id}_core.zip")
        val target = downloadedFile(manager.coresDir, core)
        runCatching {
            fetch(downloadUrl(manager.activeAbi, core.id), zip, core.displayName, onProgress)
            onProgress(90, "Unpacking ${core.displayName}...")
            check(extractSo(zip, target)) { "The download has no core in it" }
            finish(target)
        }.onFailure { target.delete() }.also { zip.delete() }
    }

    suspend fun import(context: Context, manager: CoreManager, uri: Uri, core: CoreSpec, name: String): Result<File> = withContext(Dispatchers.IO) {
        val target = importedFile(manager.coresDir, core)
        val tmp = File(context.cacheDir, "import_core.tmp")
        runCatching {
            checkNotNull(context.contentResolver.openInputStream(uri)) { "The file couldn't be opened" }.use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            }
            if (name.endsWith(".zip", ignoreCase = true)) {
                check(extractSo(tmp, target)) { "The ZIP has no .so core in it" }
            } else {
                target.setWritable(true, false)
                tmp.copyTo(target, overwrite = true)
            }
            finish(target)
        }.also { tmp.delete() }
    }

    /** Only for builds without Dolphin's files inside. */
    suspend fun downloadDolphinSys(
        context: Context, systemDir: File, onProgress: (percent: Int, status: String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val zip = File(context.cacheDir, "Dolphin.zip")
        runCatching {
            fetch("$BUILDBOT/assets/system/Dolphin.zip", zip, "Dolphin's system files", onProgress)
            onProgress(90, "Unpacking...")
            val root = systemDir.canonicalFile
            ZipInputStream(zip.inputStream().buffered()).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val out = File(root, entry.name).canonicalFile
                    if (entry.isDirectory || !out.path.startsWith(root.path + File.separator)) continue
                    out.parentFile?.mkdirs()
                    out.outputStream().use { input.copyTo(it) }
                }
            }
            File(systemDir, "dolphin-emu/Sys")
        }.also { zip.delete() }
    }

    private fun fetch(url: String, target: File, what: String, onProgress: (percent: Int, status: String) -> Unit) {
        onProgress(0, "Connecting...")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "Emberdeck-Android/1.0")
        }
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK) { "The server answered ${connection.responseCode} ($url)" }
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (total > 0) onProgress((done * 85 / total).toInt(), "Downloading $what (${done / 1024} KB)...")
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun extractSo(zip: File, target: File): Boolean {
        if (target.exists()) target.setWritable(true, false)
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: return false
                if (entry.isDirectory || !entry.name.endsWith(".so")) continue
                FileOutputStream(target).use { input.copyTo(it) }
                return true
            }
        }
    }

    private fun finish(core: File): File {
        val start = ByteArray(4)
        core.inputStream().use { it.read(start) }
        if (!start.contentEquals(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))) {
            core.delete()
            error("This isn't an Android .so core")
        }
        // Android 14 only loads libraries that can't be written to
        core.setWritable(false, false)
        core.setReadable(true, false)
        return core
    }
}
