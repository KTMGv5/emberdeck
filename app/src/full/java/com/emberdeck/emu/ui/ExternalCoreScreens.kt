package com.emberdeck.emu.ui

import android.net.Uri
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.emberdeck.emu.R
import com.emberdeck.emu.core.CoreManager
import com.emberdeck.emu.core.ExternalCores
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.CoreSpec
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/** Downloading and importing cores. Make it together with the activity. The Play version has a stand-in. */
class ExternalCoreScreens(
    private val activity: AppCompatActivity,
    private val cores: () -> CoreManager,
    private val fileName: (Uri) -> String?
) {
    private var importing: CoreSpec? = null
    private val picker = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val core = importing ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        activity.lifecycleScope.launch {
            ExternalCores.import(activity, cores(), uri, core, fileName(uri) ?: "${core.id}.so")
                .onSuccess { toast("Imported ${core.displayName}!") }
                .onFailure { toast(it.message ?: "The core couldn't be imported") }
        }
    }

    /** What can be done about a core in the core manager. */
    fun actions(core: CoreSpec): List<Pair<String, () -> Unit>> = listOfNotNull(
        when {
            cores().isImported(core) -> "Remove the imported core" to {
                ExternalCores.importedFile(cores().coresDir, core).delete()
                toast("Imported ${core.displayName} removed")
            }
            cores().isBundled(core) -> null
            cores().isCoreInstalled(core) -> "Download it again from Libretro" to { download(core) {} }
            else -> "Download from Libretro" to { download(core) {} }
        },
        "Import a .so or .zip core file" to {
            importing = core
            picker.launch(arrayOf("*/*"))
        }
    )

    /** For a game whose console has no core. */
    fun offerMissing(system: ConsoleSystem, onManage: () -> Unit, onReady: () -> Unit) {
        MaterialAlertDialogBuilder(activity)
            .setTitle("${system.shortName} core not installed")
            .setMessage("To play ${system.displayName} games, download or import the ${system.defaultCore.displayName} core first.")
            .setPositiveButton("Download") { _, _ -> download(system.defaultCore, onReady) }
            .setNeutralButton("Core manager") { _, _ -> onManage() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun download(core: CoreSpec, onReady: () -> Unit) {
        val view = activity.layoutInflater.inflate(R.layout.dialog_download_progress, null)
        val status = view.findViewById<TextView>(R.id.tvDownloadStatus)
        val bar = view.findViewById<ProgressBar>(R.id.progressBar)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Downloading ${core.displayName}")
            .setView(view)
            .setCancelable(false)
            .show()
        activity.lifecycleScope.launch {
            val result = ExternalCores.download(activity, cores(), core) { percent, text ->
                activity.runOnUiThread {
                    bar.progress = percent
                    status.text = text
                }
            }
            dialog.dismiss()
            result.onSuccess {
                toast("${core.displayName} ready!")
                onReady()
            }.onFailure {
                MaterialAlertDialogBuilder(activity)
                    .setTitle("Download failed")
                    .setMessage("${it.message}\n\nYou can also import the core as a file, in the core manager.")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
}
