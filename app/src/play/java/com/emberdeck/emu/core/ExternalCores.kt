package com.emberdeck.emu.core

import android.content.Context
import com.emberdeck.emu.model.CoreSpec
import java.io.File

/** The Play version runs only the cores inside the app. The real thing is in src/full. */
object ExternalCores {
    const val ALLOWED = false

    fun importedFile(coresDir: File, core: CoreSpec): File = unavailable()

    fun downloadedFile(coresDir: File, core: CoreSpec): File = unavailable()

    @Suppress("RedundantSuspendModifier")
    suspend fun downloadDolphinSys(
        context: Context, systemDir: File, onProgress: (percent: Int, status: String) -> Unit
    ): Result<File> = Result.failure(IllegalStateException("This build of the app came without Dolphin's files"))

    private fun unavailable(): Nothing = error("Not in the Play version")
}
