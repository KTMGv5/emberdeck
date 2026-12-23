package com.emberdeck.emu.core

import java.io.File

/**
 * Citra and Azahar keep the same save files in folders of their own. Before a game starts, each
 * game's most recent save is copied to the core about to run, so switching cores loses nothing.
 */
object ThreeDsSaves {
    private val cores = mapOf("azahar" to "Azahar", "citra" to "Citra")

    fun sync(savesDir: File, coreId: String) {
        val target = File(savesDir, cores[coreId] ?: return)
        for (other in cores.values) {
            val source = File(savesDir, other)
            if (source != target) copyNewer(source, target, File(savesDir, "3ds-replaced"))
        }
    }

    private fun copyNewer(source: File, target: File, replaced: File) {
        // sdmc/Nintendo 3DS/<id>/<id>/{title,extdata}/<high id>/<low id>
        val sd = File(source, "sdmc/Nintendo 3DS")
        val saves = sd.walkTopDown().maxDepth(5).filter { dir ->
            dir.isDirectory && dir.parentFile?.parentFile?.name.let { it == "title" || it == "extdata" }
        }
        for (save in saves) {
            val path = save.relativeTo(source).path
            val dest = File(target, path)
            if (newest(save) <= newest(dest)) continue
            val copy = File(dest.path + ".tmp")
            copy.deleteRecursively()
            if (!save.copyRecursively(copy)) continue
            // Equal times mean equal saves the next time round
            copy.walkBottomUp().forEach { it.setLastModified(File(save, it.relativeTo(copy).path).lastModified()) }
            if (dest.exists()) {
                val old = File(replaced, "${target.name}/$path")
                old.deleteRecursively()
                old.parentFile?.mkdirs()
                if (!dest.renameTo(old)) {
                    copy.deleteRecursively()
                    continue
                }
            }
            copy.renameTo(dest)
        }
    }

    private fun newest(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.maxOfOrNull { it.lastModified() } ?: 0L
}
