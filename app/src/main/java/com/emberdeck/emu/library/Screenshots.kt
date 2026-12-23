package com.emberdeck.emu.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.emberdeck.emu.core.NativeEmulator
import java.io.File

object Screenshots {
    private const val MAX_WIDTH = 640
    private val cache = LruCache<String, Bitmap>(40)

    /** Must run on the GL thread. */
    fun capture(dest: File): Boolean {
        val data = NativeEmulator.nativeCaptureFrame() ?: return false
        val w = data[0]
        val h = data[1]
        var bmp = Bitmap.createBitmap(data, 2, w, w, h, Bitmap.Config.ARGB_8888)
        if (w > MAX_WIDTH) bmp = Bitmap.createScaledBitmap(bmp, MAX_WIDTH, h * MAX_WIDTH / w, true)
        return try {
            dest.parentFile?.mkdirs()
            val tmp = File(dest.path + ".tmp")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            tmp.renameTo(dest)
        } catch (_: Exception) {
            false
        }
    }

    fun load(file: File): Bitmap? {
        if (!file.exists()) return null
        val key = "${file.path}@${file.lastModified()}"
        return cache.get(key) ?: BitmapFactory.decodeFile(file.path)?.also { cache.put(key, it) }
    }
}
