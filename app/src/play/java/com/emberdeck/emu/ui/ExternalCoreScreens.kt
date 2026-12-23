package com.emberdeck.emu.ui

import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.emberdeck.emu.core.CoreManager
import com.emberdeck.emu.model.ConsoleSystem
import com.emberdeck.emu.model.CoreSpec

/** Stand-in for the one in src/full: the Play version has only built-in cores. */
@Suppress("UNUSED_PARAMETER")
class ExternalCoreScreens(private val activity: AppCompatActivity, cores: () -> CoreManager, fileName: (Uri) -> String?) {
    fun actions(core: CoreSpec): List<Pair<String, () -> Unit>> = emptyList()

    fun offerMissing(system: ConsoleSystem, onManage: () -> Unit, onReady: () -> Unit) =
        Toast.makeText(activity, "${system.displayName} games can't be played on this device", Toast.LENGTH_LONG).show()
}
