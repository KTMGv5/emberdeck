package com.emberdeck.emu.library

import android.graphics.Bitmap
import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import com.emberdeck.emu.core.NativeEmulator
import com.emberdeck.emu.model.Fold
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

    /** Copies a picture the player chose, no larger than it is shown. Throws if it isn't one. */
    fun adopt(resolver: ContentResolver, picture: Uri, dest: File) {
        val full = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, picture)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = maxOf(info.size.width, info.size.height)
                if (side > MAX_WIDTH) decoder.setTargetSize(
                    (info.size.width * MAX_WIDTH / side).coerceAtLeast(1), (info.size.height * MAX_WIDTH / side).coerceAtLeast(1)
                )
            }
        } else {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(picture).use { BitmapFactory.decodeStream(it, null, size) }
            val options = BitmapFactory.Options().apply { inSampleSize = maxOf(size.outWidth, size.outHeight) / MAX_WIDTH }
            checkNotNull(resolver.openInputStream(picture).use { BitmapFactory.decodeStream(it, null, options) }) { "Not a picture" }
        }
        dest.parentFile?.mkdirs()
        val next = File(dest.path + ".tmp")
        next.outputStream().use { full.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        check(next.renameTo(dest)) { "Couldn't save the picture" }
    }

    /** For small cards: only the top one of two screens that lie above each other. Other pictures stay whole. */
    fun loadForCard(file: File): Bitmap? {
        val whole = load(file) ?: return null
        if (whole.height <= whole.width) return whole
        val key = "top:${file.path}@${file.lastModified()}"
        return cache.get(key) ?: Bitmap.createBitmap(whole, 0, 0, whole.width, (whole.height * (Fold.of(whole.width.toFloat() / whole.height)?.topShare ?: 0.5f)).toInt()).also { cache.put(key, it) }
    }

    fun load(file: File): Bitmap? {
        if (!file.exists()) return null
        val key = "${file.path}@${file.lastModified()}"
        return cache.get(key) ?: BitmapFactory.decodeFile(file.path)?.also { cache.put(key, it) }
    }
}
