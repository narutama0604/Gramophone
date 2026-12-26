/*
 *     Gramophone mod: fetch lyrics for a whole album at once.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.ui.fragments

import android.app.Activity
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Log
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import coil3.request.crossfade
import coil3.request.error
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.enableEdgeToEdgePaddingListener
import org.akanework.gramophone.logic.getFile
import org.akanework.gramophone.logic.toMediaStoreId
import org.akanework.gramophone.logic.ui.placeholderScaleToFit
import org.akanework.gramophone.logic.utils.online.OnlineLyrics
import org.akanework.gramophone.logic.utils.tag.AlbumBatch
import org.akanework.gramophone.logic.utils.tag.TagEditor
import org.nift4.mediastorecompat.MediaStoreCompat

/**
 * アルバム歌詞一括取得画面 (魔改造 第3弾)。
 * 不足している曲だけ順次オンライン取得し、同名 .lrc 保存 (+任意でタグ埋め込み)。
 * メインスレッドではファイル/ネットワークに触らない。
 */
class AlbumLyricsBatchFragment : BaseFragment(false) {

    private enum class Status { CHECKING, HAS, MISSING, FETCHING, FETCHED, NOT_FOUND, FAILED }

    private class Row(val item: MediaItem) {
        var status: Status = Status.CHECKING
        var note: String? = null
    }

    private val rows = mutableListOf<Row>()
    private lateinit var adapter: RecyclerView.Adapter<*>
    private lateinit var subtitle: TextView
    private lateinit var summary: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var startButton: MaterialButton
    private lateinit var cancelButton: MaterialButton
    private lateinit var embedCheckbox: MaterialCheckBox

    private var job: Job? = null
    private var embedAllowed = false
    private var embedRequested = false

    private lateinit var writeRequestLauncher: ActivityResultLauncher<IntentSenderRequest>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        writeRequestLauncher = registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            embedAllowed = result.resultCode == Activity.RESULT_OK
            if (!embedAllowed) {
                toast(R.string.batch_embed_denied)
            }
            runFetch()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val root = inflater.inflate(R.layout.fragment_album_batch, container, false)
        root.findViewById<AppBarLayout>(R.id.appbarlayout)
            .enableEdgeToEdgePaddingListener()
        val toolbar = root.findViewById<MaterialToolbar>(R.id.topAppBar)
        toolbar.title = getString(R.string.batch_lyrics_title)
        toolbar.setNavigationOnClickListener {
            requireActivity().supportFragmentManager.popBackStack()
        }
        subtitle = root.findViewById(R.id.batch_subtitle)
        summary = root.findViewById(R.id.batch_summary)
        progress = root.findViewById(R.id.batch_progress)
        startButton = root.findViewById(R.id.button_batch_start)
        cancelButton = root.findViewById(R.id.button_batch_cancel)
        embedCheckbox = root.findViewById(R.id.batch_checkbox)
        embedCheckbox.visibility = View.VISIBLE
        embedCheckbox.text = getString(R.string.batch_embed_lyrics)

        val albumTitle = requireArguments().getString("AlbumTitle").orEmpty()
        val albumArtist = requireArguments().getString("AlbumArtist").orEmpty()
        subtitle.text = listOf(albumTitle, albumArtist)
            .filter { it.isNotBlank() }.joinToString(" · ")

        adapter = RowAdapter()
        val list = root.findViewById<RecyclerView>(R.id.batch_list)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter

        startButton.isEnabled = false
        startButton.setOnClickListener { startFetch() }
        cancelButton.setOnClickListener { job?.cancel() }

        // 曲一覧と歌詞有無を非同期で確定する
        val songIds = requireArguments().getStringArrayList("SongIds").orEmpty()
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val idMap = mainActivity.reader.idMapFlow.first()
            val items = songIds.mapNotNull { it.toMediaStoreId()?.let(idMap::get) }
            rows.clear()
            rows.addAll(items.map { Row(it) })
            adapter.notifyDataSetChanged()
            withContext(Dispatchers.IO) {
                for ((index, row) in rows.withIndex()) {
                    row.status = if (AlbumBatch.hasLyrics(context, row.item)) {
                        Status.HAS
                    } else {
                        Status.MISSING
                    }
                    withContext(Dispatchers.Main) { adapter.notifyItemChanged(index) }
                }
            }
            if (view == null) return@launch
            updateSummary()
            startButton.isEnabled = rows.any { it.status == Status.MISSING }
        }
        return root
    }

    private fun startFetch() {
        if (job?.isActive == true) return
        val missing = rows.filter { it.status == Status.MISSING || it.status == Status.NOT_FOUND }
        if (missing.isEmpty()) {
            toast(R.string.batch_lyrics_none_missing)
            return
        }
        embedRequested = embedCheckbox.isChecked
        embedAllowed = false
        if (!embedRequested) {
            runFetch()
            return
        }
        // タグ埋め込み用に、対象曲分の書き込み許可を1回で取る
        val context = requireContext().applicationContext
        val uris = missing.mapNotNull { AlbumBatch.songUri(it.item) }
        setRunning(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val tokens = withContext(Dispatchers.Default) {
                uris.mapNotNull { uri ->
                    runCatching {
                        MediaStoreCompat.needRequestBytesWrite(context, uri)
                    }.getOrNull()
                }
            }
            if (view == null) return@launch
            if (tokens.isEmpty()) {
                embedAllowed = true
                runFetch()
            } else {
                val pendingIntent = MediaStoreCompat.createWriteRequest(context, tokens)
                writeRequestLauncher.launch(
                    IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                )
            }
        }
    }

    private fun runFetch() {
        val context = requireContext().applicationContext
        setRunning(true)
        job = viewLifecycleOwner.lifecycleScope.launch {
            var done = 0
            val targets = rows.withIndex().filter {
                it.value.status == Status.MISSING || it.value.status == Status.NOT_FOUND
            }
            progress.max = targets.size.coerceAtLeast(1)
            progress.progress = 0
            for ((index, row) in targets) {
                if (!isActive) break
                row.status = Status.FETCHING
                adapter.notifyItemChanged(index)
                val result = withContext(Dispatchers.IO) {
                    fetchOne(context, row)
                }
                row.status = result.first
                row.note = result.second
                done++
                progress.progress = done
                adapter.notifyItemChanged(index)
                updateSummary()
                delay(300)
            }
            setRunning(false)
            updateSummary(finished = true)
            startButton.isEnabled = rows.any {
                it.status == Status.MISSING || it.status == Status.NOT_FOUND
            }
        }
    }

    /** IO スレッドで1曲取得する。戻り値は (状態, 補足) */
    private fun fetchOne(
        context: android.content.Context,
        row: Row,
    ): Pair<Status, String?> {
        val item = row.item
        val text = runCatching {
            OnlineLyrics.fetchAndSave(
                context, item.getFile(), AlbumBatch.queryOf(item), force = true
            )
        }.onFailure { Log.e(TAG, "fetch failed", it) }.getOrNull()
            ?: return Status.NOT_FOUND to null
        if (embedRequested && embedAllowed) {
            val uri = AlbumBatch.songUri(item)
            val embedded = uri != null && runCatching {
                val copy = TagEditor.prepareEditedCopy(
                    context, uri, item.getFile()?.name ?: "song",
                    mapOf(TagEditor.Field.LYRICS to text),
                    pictureChanged = false, newPicture = null,
                )
                try {
                    TagEditor.overwrite(context, uri, copy)
                } finally {
                    copy.delete()
                }
            }.onFailure { Log.e(TAG, "embed failed", it) }.isSuccess
            if (!embedded) {
                return Status.FETCHED to context.getString(R.string.batch_embed_failed_note)
            }
        } else if (embedRequested && !embedAllowed) {
            return Status.FETCHED to context.getString(R.string.batch_embed_skipped_note)
        }
        return Status.FETCHED to null
    }

    private fun setRunning(running: Boolean) {
        startButton.isEnabled = !running
        cancelButton.isEnabled = running
        embedCheckbox.isEnabled = !running
        progress.visibility = if (running) View.VISIBLE else View.GONE
    }

    private fun updateSummary(finished: Boolean = false) {
        if (view == null) return
        val has = rows.count { it.status == Status.HAS }
        val fetched = rows.count { it.status == Status.FETCHED }
        val notFound = rows.count { it.status == Status.NOT_FOUND }
        val missing = rows.count { it.status == Status.MISSING }
        summary.text = if (finished) {
            getString(R.string.batch_lyrics_summary, fetched, notFound, has)
        } else {
            getString(R.string.batch_lyrics_status, rows.size, has, missing)
        }
    }

    private fun statusText(row: Row): String {
        val base = getString(
            when (row.status) {
                Status.CHECKING -> R.string.batch_status_checking
                Status.HAS -> R.string.batch_status_has_lyrics
                Status.MISSING -> R.string.batch_status_missing_lyrics
                Status.FETCHING -> R.string.batch_status_fetching
                Status.FETCHED -> R.string.batch_status_fetched
                Status.NOT_FOUND -> R.string.batch_status_not_found
                Status.FAILED -> R.string.batch_status_failed
            }
        )
        return if (row.note != null) "$base · ${row.note}" else base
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
            val meta = row.item.mediaMetadata
            holder.itemView.findViewById<TextView>(R.id.row_title).text =
                meta.title ?: row.item.getFile()?.nameWithoutExtension.orEmpty()
            holder.itemView.findViewById<TextView>(R.id.row_subtitle).text =
                listOfNotNull(meta.artist?.toString(), statusText(row))
                    .joinToString(" · ")
            val cover = holder.itemView.findViewById<ImageView>(R.id.row_cover)
            val artwork = meta.artworkUri
            if (artwork != null) {
                cover.load(artwork) {
                    placeholderScaleToFit(R.drawable.ic_default_cover)
                    crossfade(true)
                    error(R.drawable.ic_default_cover)
                }
            } else {
                cover.setImageResource(R.drawable.ic_default_cover)
            }
        }
    }

    private fun toast(resId: Int) {
        if (isAdded) Toast.makeText(requireContext(), resId, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAG = "AlbumLyricsBatch"
    }
}
