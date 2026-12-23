package com.emberdeck.emu.library

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Games in the player's own folder. Android lets us open those by content address only, so each
 * gets a made-up path below [ROOT] that cores can open like any other (see linked_files.cpp).
 */
object LinkedFiles {
    const val ROOT = "/emberdeck-games/"

    private val addresses = ConcurrentHashMap<String, Uri>()
    @Volatile
    private var resolver: ContentResolver? = null

    init {
        System.loadLibrary("emberfiles")
    }

    fun isLinked(path: String) = path.startsWith(ROOT)

    /** Makes [path] work from now on. Loads the native part, so call this before any core is. */
    fun register(context: Context, path: String, address: Uri) {
        resolver = context.applicationContext.contentResolver
        addresses[path] = address
    }

    private fun open(path: String): ParcelFileDescriptor? =
        addresses[path]?.let { resolver?.openFileDescriptor(it, "r") }

    /** For native code, which owns the result. Any thread. */
    @JvmStatic
    fun openFd(path: String): Int = try {
        open(path)?.detachFd() ?: -1
    } catch (_: Exception) {
        -1 // the file or the permission is gone
    }

    fun openStream(path: String): FileInputStream =
        if (!isLinked(path)) FileInputStream(File(path))
        else ParcelFileDescriptor.AutoCloseInputStream(open(path) ?: throw java.io.FileNotFoundException(path))
}
