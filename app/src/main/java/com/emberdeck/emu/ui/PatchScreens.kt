package com.emberdeck.emu.ui

import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import android.widget.FrameLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.emberdeck.emu.R
import com.emberdeck.emu.library.RomEntry
import com.emberdeck.emu.library.RomLibrary
import com.emberdeck.emu.patch.PatchProblem
import com.emberdeck.emu.patch.Patcher
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Makes a changed copy of a game with a patch file the player has. Create it with the activity. */
class PatchScreens(
    private val activity: AppCompatActivity,
    private val library: () -> RomLibrary,
    private val onAdded: () -> Unit,
    private val play: (RomEntry) -> Unit
) {
    /** Set while the player is away choosing. */
    private var gameId: String? = null
    private val pick = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val game = gameId?.let { id -> library().getAllRoms().firstOrNull { it.id == id } }
        if (uri != null && game != null) open(game, uri)
    }

    fun save(state: Bundle) = state.putString(KEY, gameId)
    fun restore(state: Bundle?) { gameId = state?.getString(KEY) }

    fun chooseGame() {
        val games = library().getAllRoms().filter { it.system in RomLibrary.PATCHABLE }.sortedBy { it.label.lowercase() }
        ActionSheet.show(activity, "Patch a game", games.map { game ->
            SheetRow(R.drawable.ic_patch, game.label, game.system.shortName, tint = game.system.accentColorHex.toInt()) { choosePatch(game) }
        }, if (games.isEmpty()) "Add the original game first." else "Which game is the patch for? The game itself stays as it is, and you get a changed copy.")
    }

    fun choosePatch(game: RomEntry) {
        gameId = game.id
        pick.launch(arrayOf("*/*"))
    }

    private fun open(game: RomEntry, uri: Uri) {
        activity.lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    // On disk first: a buffer that grows would need three times the memory
                    val copy = File.createTempFile("patch", null, activity.cacheDir)
                    try {
                        activity.contentResolver.openInputStream(uri)?.use { input ->
                            copy.outputStream().use { out ->
                                val buffer = ByteArray(1 shl 16)
                                var size = 0L
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    size += n
                                    if (size > MAX_PATCH) throw PatchProblem("This file is too big for a patch.")
                                    out.write(buffer, 0, n)
                                }
                            }
                        } ?: throw PatchProblem("The file can't be read.")
                        Patcher.unpack(library().queryFileName(uri) ?: "Patched game", copy.readBytes())
                    } catch (_: OutOfMemoryError) {
                        throw PatchProblem("This patch needs more memory than this phone gives an app.")
                    } finally {
                        copy.delete()
                    }
                }
            }
            result.onSuccess { (name, patch) -> askName(game, name, patch) }.onFailure(::explain)
        }
    }

    private fun askName(game: RomEntry, file: String, patch: ByteArray) {
        val pad = (22 * activity.resources.displayMetrics.density).toInt()
        val name = EditText(activity).apply {
            setTextColor(activity.lookColor(R.attr.textPrimary))
            setText(file.substringBeforeLast('.').replace('_', ' ').trim())
            isSingleLine = true
            selectAll()
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("Name of the new game")
            .setMessage("${Patcher.kindOf(patch)?.label} patch for ${game.label}. The original stays in your library, and the new one gets saves of its own.")
            .setView(FrameLayout(activity).apply {
                setPadding(pad, 0, pad, 0)
                addView(name)
            })
            .setPositiveButton("Patch") { _, _ -> apply(game, patch, name.text.toString().trim().ifEmpty { "${game.label} (patched)" }) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun apply(game: RomEntry, patch: ByteArray, name: String) {
        val wait = MaterialAlertDialogBuilder(activity).setTitle("Patching").setMessage("This takes a moment for big games.").setCancelable(false).show()
        activity.lifecycleScope.launch {
            val result = library().addPatched(game, patch, name)
            wait.dismiss()
            result.onSuccess { (added, outcome) ->
                onAdded()
                MaterialAlertDialogBuilder(activity)
                    .setTitle("$name is ready")
                    .setMessage(
                        if (outcome == Patcher.Outcome.CHECKED) "It's in your library."
                        else "It's in your library. This kind of patch can't tell whether it was made for your version of the game, so if it doesn't start, try it on another one."
                    )
                    .setPositiveButton("Play") { _, _ -> play(added) }
                    .setNegativeButton("Later", null)
                    .show()
            }.onFailure(::explain)
        }
    }

    private fun explain(problem: Throwable) {
        MaterialAlertDialogBuilder(activity)
            .setTitle("That didn't work")
            .setMessage((problem as? PatchProblem)?.message ?: "The file can't be read, or there isn't enough space on the phone.")
            .setPositiveButton("OK", null)
            .show()
    }

    private companion object {
        const val KEY = "patchFor"
        const val MAX_PATCH = 256 shl 20
    }
}
