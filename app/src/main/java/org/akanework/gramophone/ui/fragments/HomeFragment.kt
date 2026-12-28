/*
 *     Gramophone is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 *
 *     Gramophone is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.akanework.gramophone.ui.fragments

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import coil3.request.crossfade
import coil3.request.error
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.setMediaItemsWithTitle
import org.akanework.gramophone.logic.ui.placeholderScaleToFit
import org.akanework.gramophone.logic.utils.PlayStats
import org.akanework.gramophone.ui.MediaControllerViewModel
import org.akanework.gramophone.ui.components.NowPlayingDrawable
import org.akanework.gramophone.ui.fragments.settings.MainSettingsActivity
import uk.akane.libphonograph.items.Album
import uk.akane.libphonograph.items.Artist
import uk.akane.libphonograph.items.Genre
import uk.akane.libphonograph.items.addDate
import java.util.Calendar
import kotlin.random.Random

/**
 * HomeFragment (mod):
 *   Shelf-style home screen: "Gramophone" title and a settings button at
 *   the top, then vertically stacked shelves of horizontally scrolling
 *   cards: recently played, today's picks (date-seeded, stable within a
 *   day), most played, recently added, recent albums, genres, artists.
 *   Empty shelves are omitted. Tapping a card queues that shelf's list
 *   (or the genre/artist/album's songs) starting at the tapped card.
 */
class HomeFragment : BaseFragment(true) {

    private val mediaControllerViewModel: MediaControllerViewModel by activityViewModels()

    private lateinit var shelfAdapter: ShelfAdapter
    private var emptyView: TextView? = null
    private var lastData: LibraryData? = null
    private var rebuildGeneration = 0

    private data class LibraryData(
        val songs: List<MediaItem>,
        val albums: List<Album>,
        val artists: List<Artist>,
        val genres: List<Genre>,
    )

    private data class ShelfStrings(
        val recentlyPlayed: String,
        val today: String,
        val mostPlayed: String,
        val recentlyAdded: String,
        val recentAlbums: String,
        val genres: String,
        val artists: String,
        val unknownArtist: String,
        val unknownAlbum: String,
        val unknownGenre: String,
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val rootView = inflater.inflate(R.layout.fragment_home, container, false)

        // Edge-to-edge: only the top inset is ours; bottom space for the
        // dock is the RecyclerView's paddingBottom in the layout.
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, insets ->
            val top = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            ).top
            view.setPadding(view.paddingLeft, top, view.paddingRight, view.paddingBottom)
            insets
        }

        rootView.findViewById<ImageButton>(R.id.home_settings_button)
            .setOnClickListener {
                startActivity(Intent(requireActivity(), MainSettingsActivity::class.java))
            }

        emptyView = rootView.findViewById(R.id.home_empty)
        shelfAdapter = ShelfAdapter { card -> playCard(card) }
        val shelvesView = rootView.findViewById<RecyclerView>(R.id.home_shelves)
        shelvesView.layoutManager = LinearLayoutManager(requireContext())
        shelvesView.adapter = shelfAdapter

        // Track the current song for accent color + indicator, and refresh
        // the history shelves after a transition (delayed a little so the
        // playback service has recorded the play first).
        mediaControllerViewModel.addRecreationalPlayerListener(
            viewLifecycleOwner.lifecycle,
            object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    if (!isAdded) return
                    shelfAdapter.setCurrent(mediaItem?.mediaId, isPlayingNow())
                    if (!isHidden) {
                        viewLifecycleOwner.lifecycleScope.launch {
                            delay(600)
                            rebuildShelves()
                        }
                    }
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!isAdded) return
                    shelfAdapter.setCurrent(
                        mainActivity.getPlayer()?.currentMediaItem?.mediaId,
                        isPlayingNow()
                    )
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (!isAdded) return
                    shelfAdapter.setCurrent(
                        mainActivity.getPlayer()?.currentMediaItem?.mediaId,
                        isPlayingNow()
                    )
                }
            }
        ) { controller ->
            shelfAdapter.setCurrent(
                controller.currentMediaItem?.mediaId,
                controller.playWhenReady &&
                    controller.playbackState != Player.STATE_ENDED &&
                    controller.playbackState != Player.STATE_IDLE
            )
        }

        val reader = mainActivity.reader
        viewLifecycleOwner.lifecycleScope.launch {
            combine(
                reader.songListFlow,
                reader.albumListFlow,
                reader.artistListFlow,
                reader.genreListFlow,
            ) { songs, albums, artists, genres ->
                LibraryData(songs, albums, artists, genres)
            }.collect { data ->
                lastData = data
                rebuildShelves()
            }
        }

        return rootView
    }

    override fun onResume() {
        super.onResume()
        // Play stats may have changed while we were away.
        if (lastData != null && !isHidden && view != null) {
            viewLifecycleOwner.lifecycleScope.launch { rebuildShelves() }
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && lastData != null && view != null) {
            viewLifecycleOwner.lifecycleScope.launch { rebuildShelves() }
        }
    }

    override fun onDestroyView() {
        emptyView = null
        super.onDestroyView()
    }

    private fun isPlayingNow(): Boolean {
        val player = mainActivity.getPlayer() ?: return false
        return player.playWhenReady &&
            player.playbackState != Player.STATE_ENDED &&
            player.playbackState != Player.STATE_IDLE
    }

    private fun playCard(card: HomeCard) {
        if (!isAdded || card.queue.isEmpty()) return
        val player = mainActivity.getPlayer() ?: return
        player.setMediaItemsWithTitle(card.queue, card.queuePosition, card.queueTitle)
        player.prepare()
        player.play()
    }

    private suspend fun rebuildShelves() {
        val data = lastData ?: return
        if (!isAdded) return
        val generation = ++rebuildGeneration
        val appContext = requireContext().applicationContext
        val strings = ShelfStrings(
            recentlyPlayed = getString(R.string.home_shelf_recently_played),
            today = getString(R.string.home_shelf_today),
            mostPlayed = getString(R.string.home_shelf_most_played),
            recentlyAdded = getString(R.string.recently_added),
            recentAlbums = getString(R.string.home_shelf_recent_albums),
            genres = getString(R.string.category_genres),
            artists = getString(R.string.category_artists),
            unknownArtist = getString(R.string.unknown_artist),
            unknownAlbum = getString(R.string.unknown_album),
            unknownGenre = getString(R.string.unknown_genre),
        )
        val shelves = withContext(Dispatchers.Default) {
            buildShelves(
                data = data,
                strings = strings,
                recentIds = PlayStats.recentIds(appContext),
                playCounts = PlayStats.playCounts(appContext),
                trackCountText = { count ->
                    appContext.resources.getQuantityString(R.plurals.songs, count, count)
                },
            )
        }
        // A newer rebuild (or a destroyed view) supersedes this one.
        if (generation != rebuildGeneration || view == null) return
        shelfAdapter.updateShelves(shelves)
        emptyView?.visibility = if (shelves.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun buildShelves(
        data: LibraryData,
        strings: ShelfStrings,
        recentIds: List<String>,
        playCounts: Map<String, Int>,
        trackCountText: (Int) -> String,
    ): List<Shelf> {
        val shelves = mutableListOf<Shelf>()
        val songs = data.songs
        if (songs.isEmpty()) return shelves
        val byId = songs.associateBy { it.mediaId }
        val recentIndex = recentIds.withIndex().associate { it.value to it.index }

        fun songShelf(title: String, items: List<MediaItem>) {
            if (items.isEmpty()) return
            shelves += Shelf(
                title,
                items.mapIndexed { index, item ->
                    HomeCard(
                        title = item.mediaMetadata.title?.toString() ?: "",
                        subtitle = item.mediaMetadata.artist?.toString()
                            ?: strings.unknownArtist,
                        coverUri = item.mediaMetadata.artworkUri,
                        highlightIds = setOf(item.mediaId),
                        queue = items,
                        queuePosition = index,
                        queueTitle = title,
                    )
                }
            )
        }

        // 1. Recently played, newest first (hidden without history).
        songShelf(
            strings.recentlyPlayed,
            recentIds.mapNotNull { byId[it] }.take(SHELF_SONG_LIMIT)
        )

        // 2. Today's picks: date-seeded shuffle, stable within the day.
        val calendar = Calendar.getInstance()
        val seed = calendar.get(Calendar.YEAR) * 10000L +
            (calendar.get(Calendar.MONTH) + 1) * 100L +
            calendar.get(Calendar.DAY_OF_MONTH)
        songShelf(
            strings.today,
            songs.shuffled(Random(seed)).take(TODAY_LIMIT)
        )

        // 3. Most played, count descending; ties go to the more recent one.
        songShelf(
            strings.mostPlayed,
            playCounts.entries
                .mapNotNull { (id, count) -> byId[id]?.let { it to count } }
                .sortedWith(
                    compareByDescending<Pair<MediaItem, Int>> { it.second }
                        .thenBy { recentIndex[it.first.mediaId] ?: Int.MAX_VALUE }
                )
                .map { it.first }
                .take(SHELF_SONG_LIMIT)
        )

        // 4. Recently added songs.
        songShelf(
            strings.recentlyAdded,
            songs.filter { it.mediaMetadata.addDate != null }
                .sortedByDescending { it.mediaMetadata.addDate ?: Long.MIN_VALUE }
                .take(SHELF_SONG_LIMIT)
        )

        // 5. Recently added albums; tapping plays the whole album.
        val albumCards = data.albums
            .filter { it.songList.isNotEmpty() }
            .sortedByDescending { it.albumAddDate ?: Long.MIN_VALUE }
            .take(SHELF_GROUP_LIMIT)
            .map { album ->
                val title = album.title ?: strings.unknownAlbum
                HomeCard(
                    title = title,
                    subtitle = album.albumArtist ?: strings.unknownArtist,
                    coverUri = album.cover
                        ?: album.songList.firstOrNull()?.mediaMetadata?.artworkUri,
                    highlightIds = album.songList.mapTo(HashSet()) { it.mediaId },
                    queue = album.songList,
                    queuePosition = 0,
                    queueTitle = title,
                )
            }
        if (albumCards.isNotEmpty()) shelves += Shelf(strings.recentAlbums, albumCards)

        // 6. Genres by size; tapping plays that genre's songs.
        val genreCards = data.genres
            .filter { it.songList.isNotEmpty() }
            .sortedByDescending { it.songList.size }
            .take(SHELF_GROUP_LIMIT)
            .map { genre ->
                val title = genre.title?.takeIf { it.isNotBlank() } ?: strings.unknownGenre
                HomeCard(
                    title = title,
                    subtitle = trackCountText(genre.songList.size),
                    coverUri = genre.songList.firstOrNull()?.mediaMetadata?.artworkUri,
                    highlightIds = genre.songList.mapTo(HashSet()) { it.mediaId },
                    queue = genre.songList,
                    queuePosition = 0,
                    queueTitle = title,
                )
            }
        if (genreCards.isNotEmpty()) shelves += Shelf(strings.genres, genreCards)

        // 7. Artists by size; tapping plays that artist's songs.
        val artistCards = data.artists
            .filter { it.songList.isNotEmpty() }
            .sortedByDescending { it.songList.size }
            .take(SHELF_GROUP_LIMIT)
            .map { artist ->
                val title = artist.title?.takeIf { it.isNotBlank() } ?: strings.unknownArtist
                HomeCard(
                    title = title,
                    subtitle = trackCountText(artist.songList.size),
                    coverUri = artist.songList.firstOrNull()?.mediaMetadata?.artworkUri,
                    highlightIds = artist.songList.mapTo(HashSet()) { it.mediaId },
                    queue = artist.songList,
                    queuePosition = 0,
                    queueTitle = title,
                )
            }
        if (artistCards.isNotEmpty()) shelves += Shelf(strings.artists, artistCards)

        return shelves
    }

    private data class HomeCard(
        val title: String,
        val subtitle: String,
        val coverUri: Uri?,
        val highlightIds: Set<String>,
        val queue: List<MediaItem>,
        val queuePosition: Int,
        val queueTitle: String,
    )

    private data class Shelf(
        val title: String,
        val cards: List<HomeCard>,
    )

    private class ShelfAdapter(
        private val onCardClick: (HomeCard) -> Unit,
    ) : RecyclerView.Adapter<ShelfAdapter.ShelfViewHolder>() {

        private var shelves: List<Shelf> = emptyList()
        private var currentMediaId: String? = null
        private var isPlaying: Boolean = false
        private val activeCardAdapters = mutableSetOf<CardAdapter>()
        private val cardPool = RecyclerView.RecycledViewPool().apply {
            setMaxRecycledViews(0, 16)
        }

        @SuppressLint("NotifyDataSetChanged")
        fun updateShelves(newShelves: List<Shelf>) {
            shelves = newShelves
            notifyDataSetChanged()
        }

        @SuppressLint("NotifyDataSetChanged")
        fun setCurrent(mediaId: String?, playing: Boolean) {
            if (currentMediaId == mediaId && isPlaying == playing) return
            currentMediaId = mediaId
            isPlaying = playing
            // Only the visible shelves' card adapters need a redraw.
            activeCardAdapters.forEach { adapter ->
                adapter.currentMediaId = mediaId
                adapter.isPlaying = playing
                adapter.notifyDataSetChanged()
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ShelfViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_home_shelf, parent, false)
            return ShelfViewHolder(view, cardPool, onCardClick)
        }

        override fun onBindViewHolder(holder: ShelfViewHolder, position: Int) {
            val shelf = shelves[position]
            holder.title.text = shelf.title
            holder.cardAdapter.currentMediaId = currentMediaId
            holder.cardAdapter.isPlaying = isPlaying
            holder.cardAdapter.updateCards(shelf.cards)
            activeCardAdapters += holder.cardAdapter
        }

        override fun onViewRecycled(holder: ShelfViewHolder) {
            activeCardAdapters -= holder.cardAdapter
            super.onViewRecycled(holder)
        }

        override fun getItemCount(): Int = shelves.size

        class ShelfViewHolder(
            view: View,
            cardPool: RecyclerView.RecycledViewPool,
            onCardClick: (HomeCard) -> Unit,
        ) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.shelf_title)
            val cardAdapter = CardAdapter(onCardClick)

            init {
                val cardsView = view.findViewById<RecyclerView>(R.id.shelf_cards)
                cardsView.layoutManager = LinearLayoutManager(
                    view.context, LinearLayoutManager.HORIZONTAL, false
                )
                cardsView.setRecycledViewPool(cardPool)
                cardsView.adapter = cardAdapter
            }
        }
    }

    private class CardAdapter(
        private val onCardClick: (HomeCard) -> Unit,
    ) : RecyclerView.Adapter<CardAdapter.CardViewHolder>() {

        private var cards: List<HomeCard> = emptyList()
        var currentMediaId: String? = null
        var isPlaying: Boolean = false

        @SuppressLint("NotifyDataSetChanged")
        fun updateCards(newCards: List<HomeCard>) {
            cards = newCards
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_home_card, parent, false)
            return CardViewHolder(view)
        }

        override fun onBindViewHolder(holder: CardViewHolder, position: Int) {
            val card = cards[position]
            holder.title.text = card.title
            holder.subtitle.text = card.subtitle
            holder.cover.load(card.coverUri) {
                placeholderScaleToFit(R.drawable.ic_default_cover)
                crossfade(true)
                error(R.drawable.ic_default_cover)
            }
            val isCurrent = currentMediaId != null && currentMediaId in card.highlightIds
            holder.title.setTextColor(
                if (isCurrent) {
                    MaterialColors.getColor(
                        holder.itemView,
                        androidx.appcompat.R.attr.colorPrimary
                    )
                } else {
                    MaterialColors.getColor(
                        holder.itemView,
                        com.google.android.material.R.attr.colorOnSurface
                    )
                }
            )
            if (isCurrent) {
                holder.nowPlaying.setImageDrawable(
                    NowPlayingDrawable(holder.itemView.context)
                        .also { it.level = if (isPlaying) 1 else 0 }
                )
                holder.nowPlaying.visibility = View.VISIBLE
            } else {
                clearNowPlaying(holder)
            }
            holder.itemView.setOnClickListener { onCardClick(card) }
        }

        override fun onViewRecycled(holder: CardViewHolder) {
            holder.itemView.setOnClickListener(null)
            clearNowPlaying(holder)
            holder.cover.dispose()
            super.onViewRecycled(holder)
        }

        override fun getItemCount(): Int = cards.size

        private fun clearNowPlaying(holder: CardViewHolder) {
            (holder.nowPlaying.drawable as? NowPlayingDrawable?)?.level2Done = null
            holder.nowPlaying.setImageDrawable(null)
            holder.nowPlaying.visibility = View.GONE
        }

        class CardViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val cover: ImageView = view.findViewById(R.id.card_cover)
            val title: TextView = view.findViewById(R.id.card_title)
            val subtitle: TextView = view.findViewById(R.id.card_subtitle)
            val nowPlaying: ImageView = view.findViewById(R.id.card_now_playing)
        }
    }

    private companion object {
        const val SHELF_SONG_LIMIT = 30
        const val SHELF_GROUP_LIMIT = 20
        const val TODAY_LIMIT = 20
    }
}
