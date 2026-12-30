package com.emberdeck.emu.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.emberdeck.emu.R
import com.emberdeck.emu.core.Homebrew
import com.emberdeck.emu.core.HomebrewGame
import com.emberdeck.emu.library.RomLibrary
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch

/** The shop with free games. Also opens in place of the DSi Shop, which has closed. */
class HomebrewActivity : AppCompatActivity() {
    private val library by lazy { RomLibrary(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLook.applyTo(this)
        super.onCreate(savedInstanceState)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(20))
            addView(label("Free games by fans of these consoles. All are open source and come straight from their makers' pages on GitHub.", 14f, R.attr.textSecondary))
            for (game in Homebrew.GAMES) addView(card(game), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_home)
            keepClearOfBars()
            addView(header("Homebrew shop", "Done", ::finish))
            addView(NestedScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
    }

    private fun card(game: HomebrewGame) = MaterialCardView(this).apply {
        val main = MaterialButton(context)
        val source = MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Source"
            contentDescription = "Source of ${game.title}"
            setOnClickListener { openPage(game) }
        }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(8))
            addView(label(game.title, 18f, R.attr.textPrimary))
            addView(label("${game.system.shortName} • ${game.maker} • ${game.license}", 13f, R.attr.gold))
            addView(label(game.about, 14f, R.attr.textSecondary), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            addView(LinearLayout(context).apply {
                gravity = Gravity.END
                addView(source)
                addView(main, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        })
        show(game, main)
    }

    private fun show(game: HomebrewGame, button: MaterialButton) {
        val entry = Homebrew.installed(this, library, game)
        button.isEnabled = true
        button.text = if (entry != null) "Play" else "Get • ${sizeOf(game)}"
        button.contentDescription = if (entry != null) "Play ${game.title}" else "Get ${game.title}, ${sizeOf(game)}"
        button.setOnClickListener {
            if (entry == null) get(game, button)
            else {
                playNext = entry.id
                finish()
            }
        }
    }

    private fun get(game: HomebrewGame, button: MaterialButton) {
        button.isEnabled = false
        button.text = "0%"
        lifecycleScope.launch {
            Homebrew.get(this@HomebrewActivity, library, game) { percent -> runOnUiThread { if (!button.isEnabled) button.text = "$percent%" } }
                .onSuccess { toast("${game.title} is in your library") }
                .onFailure {
                    toast(if (it is Homebrew.WrongFile) "${game.title} has changed since it was tried out, so it wasn't added." else "${game.title} couldn't be downloaded. Is your phone online?")
                }
            show(game, button)
        }
    }

    private fun openPage(game: HomebrewGame) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(game.page)))
        } catch (_: ActivityNotFoundException) {
            toast(game.page)
        }
    }

    private fun sizeOf(game: HomebrewGame) = if (game.size < 1_000_000) "${game.size / 1000} KB" else "%.1f MB".format(game.size / 1e6)

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        /** The game in the library that the player wants to play, for [HomeActivity] to start. */
        var playNext: String? = null
    }
}
