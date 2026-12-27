/*
 *     Copyright (C) 2024 Akane Foundation
 *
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

import android.graphics.drawable.BitmapDrawable
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.preference.PreferenceManager
import coil3.asDrawable
import coil3.dispose
import coil3.imageLoader
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowConversionToBitmap
import coil3.request.allowHardware
import coil3.size.Scale
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted.Companion.WhileSubscribed
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.enableEdgeToEdgePaddingListener
import org.akanework.gramophone.logic.getBooleanStrict
import org.akanework.gramophone.logic.ui.MyRecyclerView
import org.akanework.gramophone.logic.utils.TonalGradient
import org.akanework.gramophone.logic.utils.flows.PauseManagingSharedFlow.Companion.sharePauseableIn
import org.akanework.gramophone.logic.utils.flows.provideReplayCacheInvalidationManager
import org.akanework.gramophone.ui.adapters.SongAdapter
import org.akanework.gramophone.ui.adapters.Sorter
import uk.akane.libphonograph.dynamicitem.Favorite
import uk.akane.libphonograph.dynamicitem.RecentlyAdded
import uk.akane.libphonograph.items.Playlist

/**
 * GeneralSubFragment:
 *   Inherited from [BaseFragment]. Sub fragment of all
 * possible item types. TODO: Artist / AlbumArtist
 *
 * @see BaseFragment
 * @author AkaneTan, nift4
 */
class GeneralSubFragment : BaseFragment(true) {
    companion object {
        private const val TAG = "GeneralSubFragment"
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {

        lateinit var itemList: Flow<List<MediaItem>?>

        val rootView = inflater.inflate(R.layout.fragment_general_sub, container, false)
        val topAppBar = rootView.findViewById<MaterialToolbar>(R.id.topAppBar)
        val collapsingToolbarLayout =
            rootView.findViewById<CollapsingToolbarLayout>(R.id.collapsingtoolbar)
        val recyclerView = rootView.findViewById<MyRecyclerView>(R.id.recyclerview)
        val appBarLayout = rootView.findViewById<AppBarLayout>(R.id.appbarlayout)
        appBarLayout.enableEdgeToEdgePaddingListener()

        val bundle = requireArguments()
        val itemType = bundle.getInt("Item")
        val id = bundle.getString("Id")?.toLong()

        val title: Flow<String>
        var rawOrderExposed: Sorter.Type? = null

        when (itemType) {
            R.id.album -> {
                val item = mainActivity.reader.albumListFlow.map { it.find { it.id == id } }
                title = item.map { it?.title ?: requireContext().getString(R.string.unknown_album) }
                itemList = item.map { it?.songList }
                rawOrderExposed = Sorter.Type.ByAlbumTitleAscending
                // Mod (Expressive batch 3): tonal header background derived
                // from the album cover, like the player background.
                applyAlbumTonalBackground(
                    rootView,
                    appBarLayout,
                    collapsingToolbarLayout,
                    item.map { it?.cover }
                )
            }

            /*R.id.artist -> {
                val item = libraryViewModel.artistItemList.value!![position]
                title = item.title ?: requireContext().getString(R.string.unknown_artist)
                itemList = item.songList
            } TODO */

            R.id.genre -> {
                // Genres
                val item = mainActivity.reader.genreListFlow.map { it.find { it.id == id } }
                title = item.map { it?.title ?: requireContext().getString(R.string.unknown_genre) }
                itemList = item.map { it?.songList }
            }

            R.id.date -> {
                // Dates
                val item = mainActivity.reader.dateListFlow.map { it.find { it.id == id } }
                title = item.map { it?.title ?: requireContext().getString(R.string.unknown_year) }
                itemList = item.map { it?.songList }
            }

            /*R.id.album_artist -> {
                // Album artists
                val item = libraryViewModel.albumArtistItemList.value!![position]
                title = item.title ?: requireContext().getString(R.string.unknown_artist)
                itemList = item.songList
            } TODO */

            R.id.playlist -> {
                // Playlists
                val clazz = arguments?.getString("Class") ?: "null"
                val item = mainActivity.reader.playlistListFlow.map {
                    it.find { if (id != null) it.id == id else it.javaClass.name == clazz }
                }
                    .provideReplayCacheInvalidationManager()
                    .sharePauseableIn(
                        CoroutineScope(Dispatchers.Default),
                        WhileSubscribed(),
                        replay = 1
                    )
                title = item.map {
                    if (it is RecentlyAdded) {
                        requireContext().getString(R.string.recently_added)
                    } else if (it is Favorite) {
                        requireContext().getString(R.string.playlist_favourite)
                    } else {
                        it?.title ?: (requireContext().getString(R.string.unknown_playlist)
                                + if (it != null) " (${it.id} - ${it.path})" else "")
                    }
                }
                itemList = item.map { it?.songList }
                rawOrderExposed = Sorter.Type.NaturalOrder
                if (clazz == Playlist::class.java.name) {
                    topAppBar.inflateMenu(R.menu.playlist_subfragment_menu)
                    topAppBar.setOnMenuItemClickListener {
                        when (it.itemId) {
                            R.id.edit -> {
                                mainActivity.startFragment(PlaylistEditFragment()) {
                                    putString("Id", id?.toString())
                                }
                                true
                            }

                            else -> false
                        }
                    }
                }
            }

            else -> throw IllegalArgumentException()
        }

        val sharedTitle = title.sharePauseableIn(lifecycleScope + Dispatchers.Default,
            WhileSubscribed(), replay = 1)
        lifecycleScope.launch(Dispatchers.Default) {
            sharedTitle.collect {
                withContext(Dispatchers.Main) {
                    // Show title text.
                    collapsingToolbarLayout.title = it
                }
            }
        }

        val songAdapter =
            SongAdapter(
                this,
                sharedTitle,
                itemList,
                rawOrderExposed = rawOrderExposed,
                isSubFragment = itemType
            )

        recyclerView.enableEdgeToEdgePaddingListener()
        recyclerView.setAppBar(appBarLayout)
        recyclerView.adapter = songAdapter.concatAdapter

        // Build FastScroller.
        recyclerView.fastScroll(songAdapter, songAdapter.itemHeightHelper)

        topAppBar.setNavigationOnClickListener {
            requireActivity().supportFragmentManager.popBackStack()
        }

        return rootView
    }

    /**
     * Mod (Expressive batch 3): paint the album detail header with the same
     * tonal gradient as the player, derived from the album cover via
     * content-based dynamic colours (mirrors FullBottomSheet.addColorScheme).
     * No cover / load failure / content-based colour disabled keeps the
     * current background. Image loading and colour extraction run off the
     * main thread; only applying the drawable happens on it.
     */
    private fun applyAlbumTonalBackground(
        rootView: View,
        appBarLayout: AppBarLayout,
        collapsingToolbarLayout: CollapsingToolbarLayout,
        coverFlow: Flow<Uri?>,
    ) {
        val context = requireContext()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        if (!DynamicColors.isDynamicColorAvailable() ||
            !prefs.getBooleanStrict("content_based_color", true)
        ) {
            return
        }
        var disposable: Disposable? = null
        var job: Job? = null
        var latestCover: Uri? = null
        lifecycleScope.launch {
            coverFlow.distinctUntilChanged().collect { cover ->
                latestCover = cover
                disposable?.dispose()
                disposable = null
                job?.cancel()
                job = null
                if (cover == null) return@collect
                disposable = context.imageLoader.enqueue(
                    ImageRequest.Builder(context).apply {
                        data(cover)
                        if (prefs.getBoolean("color_accuracy", false)) {
                            size(256, 256)
                        } else {
                            size(16, 16)
                        }
                        allowConversionToBitmap(true)
                        scale(Scale.FILL)
                        allowHardware(false)
                        target(onSuccess = { image ->
                            job = lifecycleScope.launch(Dispatchers.Default) {
                                val bitmap = (image.asDrawable(context.resources)
                                        as? BitmapDrawable)?.bitmap ?: return@launch
                                // <-- computationally expensive, keep off main
                                val options = DynamicColorsOptions.Builder()
                                    .setContentBasedSource(bitmap)
                                    .build()
                                val wrappedContext =
                                    DynamicColors.wrapContextIfAvailable(context, options)
                                        .apply {
                                            resources.configuration.uiMode =
                                                context.resources.configuration.uiMode
                                        }
                                val colors = TonalGradient.colors(
                                    wrappedContext,
                                    prefs.getBoolean("pureDark", false) &&
                                            TonalGradient.isDark(context)
                                )
                                withContext(Dispatchers.Main) {
                                    if (latestCover != cover) return@withContext
                                    // Mod: gradient covers the whole screen
                                    // (header through the song list) so the
                                    // screen is not split into a tinted header
                                    // over a black list. The app bar itself is
                                    // transparent and lets the root gradient
                                    // show through; the bottom stop is dark
                                    // enough to keep list text readable.
                                    rootView.background = TonalGradient.drawable(colors)
                                    appBarLayout.setBackgroundColor(Color.TRANSPARENT)
                                    collapsingToolbarLayout.setBackgroundColor(
                                        Color.TRANSPARENT
                                    )
                                    // Collapsed bar fades to the gradient's
                                    // bottom tone instead of the theme scrim.
                                    collapsingToolbarLayout.contentScrim =
                                        ColorDrawable(colors.last())
                                }
                            }
                        }, onError = {
                            // Keep the current background.
                        })
                    }.build()
                )
            }
        }
    }
}
