package com.emberdeck.emu.ui

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.emberdeck.emu.databinding.ItemHeroBinding
import com.emberdeck.emu.databinding.ItemRomBinding
import com.emberdeck.emu.library.RomEntry
import com.emberdeck.emu.library.Screenshots
import com.emberdeck.emu.library.formatPlayTime
import java.io.File

/** Cover grid with an optional full-width "continue playing" card on top. */
class LibraryAdapter(
    private val screenshotOf: (RomEntry) -> File,
    private val boxArtOf: (RomEntry) -> File?,
    private val onPlay: (RomEntry) -> Unit,
    private val onFavorite: (RomEntry) -> Unit,
    private val onOptions: (RomEntry) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var hero: RomEntry? = null
    private var games: List<RomEntry> = emptyList()
    private val offset get() = if (hero != null) 1 else 0

    fun submit(hero: RomEntry?, games: List<RomEntry>) {
        this.hero = hero
        this.games = games
        notifyDataSetChanged()
    }

    fun spanLookup(columns: Int) = object : GridLayoutManager.SpanSizeLookup() {
        override fun getSpanSize(position: Int) = if (getItemViewType(position) == TYPE_HERO) columns else 1
    }

    override fun getItemCount() = games.size + offset
    override fun getItemViewType(position: Int) = if (position < offset) TYPE_HERO else TYPE_GAME

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HERO) HeroVH(ItemHeroBinding.inflate(inflater, parent, false))
        else GameVH(ItemRomBinding.inflate(inflater, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is HeroVH -> hero?.let { rom ->
                bindCover(holder.b.ivCover, rom)
                holder.b.tvTitle.text = rom.label
                holder.b.tvMeta.text = "${rom.system.displayName} • ${formatPlayTime(rom.playSeconds)} played"
                bindActions(holder.b.root, rom)
            }
            is GameVH -> {
                val rom = games[position - offset]
                val box = boxArtOf(rom)?.let(Screenshots::load)
                if (box != null) holder.b.ivCover.setImageDrawable(BoxArtDrawable(box)) else bindCover(holder.b.ivCover, rom)
                holder.b.tvTitle.text = rom.label
                holder.b.tvMeta.text =
                    if (rom.lastPlayedAt > 0) "${formatPlayTime(rom.playSeconds)} played" else "Not played yet"
                holder.b.tvBadge.text = rom.system.shortName
                holder.b.tvBadge.background = GradientDrawable().apply {
                    cornerRadius = 100f
                    setColor(rom.system.accentColorHex.toInt())
                }
                holder.b.btnFavorite.text = if (rom.favorite) "♥" else "♡"
                holder.b.btnFavorite.contentDescription =
                    if (rom.favorite) "Remove ${rom.label} from favorites" else "Add ${rom.label} to favorites"
                holder.b.btnFavorite.setOnClickListener { onFavorite(rom) }
                bindActions(holder.b.root, rom)
            }
        }
    }

    private fun bindActions(root: View, rom: RomEntry) {
        root.setOnClickListener { onPlay(rom) }
        root.setOnLongClickListener { onOptions(rom); true }
    }

    private fun bindCover(view: ImageView, rom: RomEntry) {
        val shot = Screenshots.loadForCard(screenshotOf(rom))
        if (shot != null) view.setImageBitmap(shot) else view.setImageDrawable(CoverDrawable(rom))
    }

    private class HeroVH(val b: ItemHeroBinding) : RecyclerView.ViewHolder(b.root)
    private class GameVH(val b: ItemRomBinding) : RecyclerView.ViewHolder(b.root)

    private companion object {
        const val TYPE_HERO = 0
        const val TYPE_GAME = 1
    }
}
