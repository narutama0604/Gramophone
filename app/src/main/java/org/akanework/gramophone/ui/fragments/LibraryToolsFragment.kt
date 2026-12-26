/*
 *     Gramophone mod: library maintenance hub (album-level batch tools).
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.ui.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import coil3.request.crossfade
import coil3.request.error
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.enableEdgeToEdgePaddingListener
import org.akanework.gramophone.logic.ui.placeholderScaleToFit
import org.akanework.gramophone.logic.utils.tag.AlbumBatch
import uk.akane.libphonograph.items.Album

/**
 * ライブラリ整備ハブ (魔改造 第3弾)。
 * アルバム一覧に不足バッジ (歌詞不足数 / ジャケット無し / 不明なアーティスト)
 * を表示し、タップで歌詞一括取得かメタデータ一括補完へ進む。
 * 不足判定は IO スレッドで段階的に行う。
 */
class LibraryToolsFragment : BaseFragment(false) {

    private class Row(val album: Album) {
        var lyricsMissing: Int? = null
    }

    private val rows = mutableListOf<Row>()
    private lateinit var adapter: RecyclerView.Adapter<*>
    private lateinit var summary: TextView
    private lateinit var progress: LinearProgressIndicator

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val root = inflater.inflate(R.layout.fragment_album_batch, container, false)
        root.findViewById<AppBarLayout>(R.id.appbarlayout)
            .enableEdgeToEdgePaddingListener()
        val toolbar = root.findViewById<MaterialToolbar>(R.id.topAppBar)
        toolbar.title = getString(R.string.library_tools)
        toolbar.setNavigationOnClickListener {
            requireActivity().supportFragmentManager.popBackStack()
        }
        root.findViewById<TextView>(R.id.batch_subtitle).text =
            getString(R.string.library_tools_subtitle)
        summary = root.findViewById(R.id.batch_summary)
        progress = root.findViewById(R.id.batch_progress)
        root.findViewById<MaterialButton>(R.id.button_batch_start).visibility = View.GONE
        root.findViewById<MaterialButton>(R.id.button_batch_cancel).visibility = View.GONE

        adapter = RowAdapter()
        val list = root.findViewById<RecyclerView>(R.id.batch_list)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter

        val context = requireContext().applicationContext
        progress.visibility = View.VISIBLE
        summary.text = getString(R.string.batch_checking_albums)
        viewLifecycleOwner.lifecycleScope.launch {
            val albums = mainActivity.reader.albumListFlow.first()
                .sortedBy { it.title?.lowercase().orEmpty() }
            rows.clear()
            rows.addAll(albums.map { Row(it) })
            adapter.notifyDataSetChanged()
            progress.max = rows.size.coerceAtLeast(1)
            // 不足判定は重いので IO で1アルバムずつ、終わった行から更新する
            withContext(Dispatchers.IO) {
                for ((index, row) in rows.withIndex()) {
                    row.lyricsMissing = row.album.songList.count { item ->
                        !AlbumBatch.hasLyrics(context, item)
                    }
                    withContext(Dispatchers.Main) {
                        if (view != null) {
                            progress.progress = index + 1
                            adapter.notifyItemChanged(index)
                        }
                    }
                }
            }
            if (view == null) return@launch
            progress.visibility = View.GONE
            val needLyrics = rows.count { (it.lyricsMissing ?: 0) > 0 }
            summary.text = getString(
                R.string.library_tools_summary, rows.size, needLyrics
            )
        }
        return root
    }

    private fun badgesOf(row: Row): List<String> {
        val badges = mutableListOf<String>()
        val missing = row.lyricsMissing
        if (missing == null) {
            badges += getString(R.string.batch_status_checking)
        } else if (missing > 0) {
            badges += getString(R.string.batch_badge_lyrics_missing, missing)
        }
        val album = row.album
        val hasCover = album.cover != null ||
            album.songList.firstOrNull()?.mediaMetadata?.artworkUri != null
        if (!hasCover) badges += getString(R.string.batch_badge_no_cover)
        val artist = album.albumArtist
        val unknownArtist = artist.isNullOrBlank() ||
            album.songList.all { it.mediaMetadata.artist.isNullOrBlank() }
        if (unknownArtist) badges += getString(R.string.batch_badge_unknown_artist)
        return badges
    }

    private fun openAlbumTools(album: Album) {
        val options = arrayOf(
            getString(R.string.batch_lyrics_title),
            getString(R.string.batch_metadata_title),
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(album.title ?: getString(R.string.unknown_album))
            .setItems(options) { _, which ->
                val fragment = if (which == 0) {
                    AlbumLyricsBatchFragment()
                } else {
                    AlbumMetadataBatchFragment()
                }
                mainActivity.startFragment(fragment) {
                    putStringArrayList(
                        "SongIds",
                        ArrayList(album.songList.map { it.mediaId })
                    )
                    putString("AlbumTitle", album.title.orEmpty())
                    putString("AlbumArtist", album.albumArtist.orEmpty())
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private inner class RowAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_batch_row, parent, false)
            return object : RecyclerView.ViewHolder(view) {}
        }

        override fun getItemCount() = rows.size

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val row = rows[position]
            val album = row.album
            holder.itemView.findViewById<TextView>(R.id.row_title).text =
                album.title ?: getString(R.string.unknown_album)
            val artist = album.albumArtist?.takeIf { it.isNotBlank() }
                ?: getString(R.string.unknown_artist)
            val count = resources.getQuantityString(
                R.plurals.songs, album.songList.size, album.songList.size
            )
            holder.itemView.findViewById<TextView>(R.id.row_subtitle).text =
                listOf(artist, count).plus(badgesOf(row)).joinToString(" · ")
            val cover = holder.itemView.findViewById<ImageView>(R.id.row_cover)
            val artwork = album.cover
                ?: album.songList.firstOrNull()?.mediaMetadata?.artworkUri
            if (artwork != null) {
                cover.load(artwork) {
                    placeholderScaleToFit(R.drawable.ic_default_cover)
                    crossfade(true)
                    error(R.drawable.ic_default_cover)
                }
            } else {
                cover.setImageResource(R.drawable.ic_default_cover)
            }
            holder.itemView.setOnClickListener { openAlbumTools(album) }
        }
    }
}
