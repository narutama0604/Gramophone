/*
 *     Gramophone mod: complete album metadata for all tracks at once.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.ui.fragments

import android.app.Activity
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.enableEdgeToEdgePaddingListener
import org.akanework.gramophone.logic.getFile
import org.akanework.gramophone.logic.toMediaStoreId
import org.akanework.gramophone.logic.ui.placeholderScaleToFit
import org.akanework.gramophone.logic.utils.tag.AlbumBatch
import org.akanework.gramophone.logic.utils.tag.MetadataSearch
import org.akanework.gramophone.logic.utils.tag.TagEditor
import org.nift4.mediastorecompat.MediaStoreCompat

/**
 * アルバムメタデータ一括補完画面 (魔改造 第3弾)。
 * オンライン候補を選ぶとプレビューを出し、確定で全曲へ
 * ジャケット・アルバム名・アルバムアーティスト・年・ジャンルを適用する。
 * 曲名・トラック番号・曲単位のアーティストは触らない。
 * 書き込みは一時コピー経由、許可は全曲分を1回で取る。
 */
class AlbumMetadataBatchFragment : BaseFragment(false) {

    private enum class Status { PENDING, WRITING, DONE, FAILED }

    private class Row(val item: MediaItem) {
        var status: Status = Status.PENDING
        var note: String? = null
    }

    private val rows = mutableListOf<Row>()
    private var candidates: List<MetadataSearch.Candidate> = emptyList()
    private var showingCandidates = true
    // Mod (Expressive batch 2): selected candidate card state
    private var selectedCandidate = -1

    private lateinit var adapter: RecyclerView.Adapter<*>
    private lateinit var subtitle: TextView
    private lateinit var summary: TextView
    private lateinit var progress: org.akanework.gramophone.ui.components.WavyProgressView
    private lateinit var startButton: MaterialButton
    private lateinit var cancelButton: MaterialButton
    private lateinit var queryInput: TextInputEditText

    private var albumTitle: String = ""
    private var albumArtist: String = ""
    private var job: Job? = null
    private var pendingApply: (() -> Unit)? = null

    private lateinit var writeRequestLauncher: ActivityResultLauncher<IntentSenderRequest>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        writeRequestLauncher = registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            val apply = pendingApply
            pendingApply = null
            if (result.resultCode == Activity.RESULT_OK) {
                apply?.invoke()
            } else {
                setRunning(false)
                toast(R.string.tag_write_denied)
            }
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
        toolbar.title = getString(R.string.batch_metadata_title)
        toolbar.setNavigationOnClickListener {
            requireActivity().supportFragmentManager.popBackStack()
        }
        subtitle = root.findViewById(R.id.batch_subtitle)
        summary = root.findViewById(R.id.batch_summary)
        progress = root.findViewById(R.id.batch_progress)
        startButton = root.findViewById(R.id.button_batch_start)
        cancelButton = root.findViewById(R.id.button_batch_cancel)
        startButton.text = getString(R.string.batch_search_again)
        startButton.isEnabled = false
        startButton.setOnClickListener { search(manual = true) }
        cancelButton.setOnClickListener { job?.cancel() }
        // 手動検索ボックス (歌詞一括と共通レイアウトなのでここでだけ表示)
        root.findViewById<View>(R.id.batch_search_query_layout).visibility = View.VISIBLE
        queryInput = root.findViewById(R.id.batch_search_query)
        queryInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                search(manual = true)
                true
            } else {
                false
            }
        }

        albumTitle = requireArguments().getString("AlbumTitle").orEmpty()
        albumArtist = requireArguments().getString("AlbumArtist").orEmpty()
        subtitle.text = listOf(albumTitle, albumArtist)
            .filter { it.isNotBlank() }.joinToString(" · ")
        summary.text = getString(R.string.tag_searching)

        adapter = RowAdapter()
        val list = root.findViewById<RecyclerView>(R.id.batch_list)
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter

        val songIds = requireArguments().getStringArrayList("SongIds").orEmpty()
        viewLifecycleOwner.lifecycleScope.launch {
            val idMap = mainActivity.reader.idMapFlow.first()
            rows.clear()
            rows.addAll(songIds.mapNotNull { it.toMediaStoreId()?.let(idMap::get) }.map { Row(it) })
            if (albumTitle.isBlank()) {
                albumTitle = rows.firstOrNull()?.item?.mediaMetadata?.albumTitle
                    ?.toString().orEmpty()
            }
            if (albumArtist.isBlank()) {
                albumArtist = rows.firstOrNull()?.item?.mediaMetadata?.albumArtist
                    ?.toString().orEmpty()
            }
            if (queryInput.text.isNullOrBlank()) {
                val artistPart = albumArtist.takeUnless {
                    it.isBlank() || it == "<unknown>" ||
                        it.contains("unknown", ignoreCase = true) || it.contains("不明")
                }
                queryInput.setText(
                    listOfNotNull(
                        artistPart,
                        MetadataSearch.normalizeAlbumName(albumTitle)
                            .takeIf { it.isNotBlank() },
                    ).joinToString(" ")
                )
            }
            search()
        }
        return root
    }

    private fun search(manual: Boolean = false) {
        if (job?.isActive == true) return
        showingCandidates = true
        candidates = emptyList()
        selectedCandidate = -1
        adapter.notifyDataSetChanged()
        summary.text = getString(R.string.tag_searching)
        setRunning(true)
        progress.isIndeterminate = true
        val manualQuery = if (manual) {
            queryInput.text?.toString()?.trim().orEmpty()
        } else {
            ""
        }
        // 逆引き用の代表曲 (曲名が取れる最初の曲。先頭のトラック番号は落とす)
        val representative = rows.firstOrNull {
            !it.item.mediaMetadata.title.isNullOrBlank()
        }?.item
        val representativeTitle = representative?.mediaMetadata?.title?.toString()
            ?.replace(Regex("""^\d{1,3}[\s.\-_]+"""), "")?.trim().orEmpty()
        val representativeArtist = representative?.mediaMetadata?.artist
            ?.toString().orEmpty()
        job = viewLifecycleOwner.lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    if (manualQuery.isNotBlank()) {
                        MetadataSearch.searchAlbumQuery(manualQuery)
                    } else {
                        MetadataSearch.searchAlbum(
                            albumTitle, albumArtist,
                            representativeTitle, representativeArtist,
                        )
                    }
                }.onFailure { Log.e(TAG, "search failed", it) }
                    .getOrDefault(emptyList())
            }
            if (view == null) return@launch
            // アルバム名が一致する候補を前に寄せ、アルバム単位で重複を落とす
            val normalized = MetadataSearch.normalizeAlbumName(albumTitle)
            val seen = mutableSetOf<String>()
            candidates = found
                .filter { it.album.isNotBlank() }
                .sortedByDescending {
                    it.album.equals(albumTitle, ignoreCase = true) ||
                        it.album.equals(normalized, ignoreCase = true)
                }
                .filter {
                    seen.add(
                        listOf(it.album, it.albumArtist.ifBlank { it.artist }, it.year)
                            .joinToString("|") { s -> s.lowercase() }
                    )
                }
            adapter.notifyDataSetChanged()
            setRunning(false)
            startButton.isEnabled = true
            summary.text = if (candidates.isEmpty()) {
                getString(R.string.tag_no_candidates)
            } else {
                getString(R.string.batch_pick_candidate, rows.size)
            }
        }
    }

    private fun onCandidatePicked(candidate: MetadataSearch.Candidate) {
        if (job?.isActive == true || rows.isEmpty()) return
        val context = requireContext().applicationContext
        setRunning(true)
        summary.text = getString(R.string.batch_loading_preview)
        job = viewLifecycleOwner.lifecycleScope.launch {
            val preview = withContext(Dispatchers.IO) {
                val first = rows.first().item
                val uri = AlbumBatch.songUri(first)
                val current = uri?.let {
                    TagEditor.read(context, it, readPictures = true)
                }
                val coverUrl = candidate.coverFullUrl ?: candidate.coverThumbUrl
                val coverBytes = coverUrl?.let { MetadataSearch.downloadCover(it) }
                    ?: candidate.coverThumbUrl?.let { MetadataSearch.downloadCover(it) }
                current to coverBytes
            }
            if (view == null) return@launch
            setRunning(false)
            startButton.isEnabled = true
            showPreview(candidate, preview.first, preview.second)
        }
    }

    private fun changesOf(candidate: MetadataSearch.Candidate): Map<TagEditor.Field, String?> {
        val changes = mutableMapOf<TagEditor.Field, String?>()
        fun put(field: TagEditor.Field, value: String) {
            if (value.isNotBlank()) changes[field] = value
        }
        put(TagEditor.Field.ALBUM, candidate.album)
        put(
            TagEditor.Field.ALBUM_ARTIST,
            candidate.albumArtist.ifBlank { candidate.artist }
        )
        put(TagEditor.Field.DATE, candidate.year)
        put(TagEditor.Field.GENRE, candidate.genre)
        return changes
    }

    private fun showPreview(
        candidate: MetadataSearch.Candidate,
        current: TagEditor.TagData?,
        coverBytes: ByteArray?,
    ) {
        val changes = changesOf(candidate)
        if (changes.isEmpty() && coverBytes == null) {
            toast(R.string.tag_no_changes)
            return
        }
        fun line(labelRes: Int, field: TagEditor.Field): String? {
            val after = changes[field] ?: return null
            val before = current?.value(field).orEmpty()
                .ifBlank { getString(R.string.batch_empty_value) }
            val shownAfter = if (field == TagEditor.Field.DATE) after.take(4) else after
            val shownBefore = if (field == TagEditor.Field.DATE) before.take(4) else before
            return getString(labelRes) + ": " + shownBefore + " → " + shownAfter
        }
        val lines = listOfNotNull(
            line(R.string.batch_field_album, TagEditor.Field.ALBUM),
            line(R.string.batch_field_album_artist, TagEditor.Field.ALBUM_ARTIST),
            line(R.string.batch_field_year, TagEditor.Field.DATE),
            line(R.string.batch_field_genre, TagEditor.Field.GENRE),
            if (coverBytes != null) {
                getString(R.string.batch_field_cover) + ": " +
                    if (current?.picture != null) {
                        getString(R.string.batch_cover_replace)
                    } else {
                        getString(R.string.batch_cover_add)
                    }
            } else {
                null
            },
        )
        val message = getString(R.string.batch_preview_message, rows.size) +
            "\n\n" + lines.joinToString("\n")
        val playingId = mainActivity.getPlayer()?.currentMediaItem?.mediaId
        val includesPlaying = rows.any { it.item.mediaId == playingId }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.batch_preview_title)
            .setMessage(
                if (includesPlaying) {
                    message + "\n\n" + getString(R.string.batch_playing_warning)
                } else {
                    message
                }
            )
            .setPositiveButton(R.string.batch_apply) { _, _ ->
                requestPermissionAndApply(changes, coverBytes)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun requestPermissionAndApply(
        changes: Map<TagEditor.Field, String?>,
        coverBytes: ByteArray?,
    ) {
        val context = requireContext().applicationContext
        val uris = rows.mapNotNull { AlbumBatch.songUri(it.item) }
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
                applyToAll(changes, coverBytes)
            } else {
                pendingApply = { applyToAll(changes, coverBytes) }
                val pendingIntent = MediaStoreCompat.createWriteRequest(context, tokens)
                writeRequestLauncher.launch(
                    IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                )
            }
        }
    }

    private fun applyToAll(
        changes: Map<TagEditor.Field, String?>,
        coverBytes: ByteArray?,
    ) {
        val context = requireContext().applicationContext
        showingCandidates = false
        rows.forEach {
            it.status = Status.PENDING
            it.note = null
        }
        adapter.notifyDataSetChanged()
        setRunning(true)
        job = viewLifecycleOwner.lifecycleScope.launch {
            progress.max = rows.size.coerceAtLeast(1)
            progress.progress = 0
            var done = 0
            for ((index, row) in rows.withIndex()) {
                if (!isActive) break
                row.status = Status.WRITING
                adapter.notifyItemChanged(index)
                val error = withContext(Dispatchers.IO) {
                    runCatching {
                        val uri = AlbumBatch.songUri(row.item)
                            ?: error("no MediaStore uri")
                        val copy = TagEditor.prepareEditedCopy(
                            context, uri, row.item.getFile()?.name ?: "song",
                            changes,
                            pictureChanged = coverBytes != null,
                            newPicture = coverBytes,
                        )
                        try {
                            TagEditor.overwrite(context, uri, copy)
                        } finally {
                            copy.delete()
                        }
                    }.exceptionOrNull()
                }
                row.status = if (error == null) Status.DONE else Status.FAILED
                row.note = error?.message
                if (error != null) Log.e(TAG, "batch write failed", error)
                done++
                progress.progress = done
                adapter.notifyItemChanged(index)
                updateSummary()
            }
            withContext(Dispatchers.IO) {
                AlbumBatch.refreshLibrary(context, rows.map { it.item })
            }
            setRunning(false)
            startButton.isEnabled = true
            updateSummary(finished = true)
        }
    }

    private fun setRunning(running: Boolean) {
        startButton.isEnabled = !running
        cancelButton.isEnabled = running
        progress.visibility = if (running) View.VISIBLE else View.GONE
    }

    private fun updateSummary(finished: Boolean = false) {
        if (view == null) return
        val done = rows.count { it.status == Status.DONE }
        val failed = rows.count { it.status == Status.FAILED }
        summary.text = if (finished) {
            getString(R.string.batch_metadata_summary, done, failed)
        } else {
            getString(R.string.batch_writing_status, done + failed, rows.size)
        }
    }

    private fun statusText(row: Row): String {
        val base = getString(
            when (row.status) {
                Status.PENDING -> R.string.batch_status_pending
                Status.WRITING -> R.string.batch_status_writing
                Status.DONE -> R.string.batch_status_done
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

        override fun getItemCount() =
            if (showingCandidates) candidates.size else rows.size

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val titleView = holder.itemView.findViewById<TextView>(R.id.row_title)
            val subtitleView = holder.itemView.findViewById<TextView>(R.id.row_subtitle)
            val cover = holder.itemView.findViewById<ImageView>(R.id.row_cover)
            if (showingCandidates) {
                val candidate = candidates[position]
                titleView.text = candidate.album
                subtitleView.text = listOf(
                    candidate.albumArtist.ifBlank { candidate.artist },
                    candidate.year, candidate.genre,
                    candidate.trackCount.takeIf { it.isNotBlank() }
                        ?.let { getString(R.string.batch_track_count, it) }
                        .orEmpty(),
                    candidate.source,
                ).filter { it.isNotBlank() }.joinToString(" · ")
                val thumb = candidate.coverThumbUrl
                if (thumb != null) {
                    cover.load(thumb) {
                        placeholderScaleToFit(R.drawable.ic_default_cover)
                        crossfade(true)
                        error(R.drawable.ic_default_cover)
                    }
                } else {
                    cover.setImageResource(R.drawable.ic_default_cover)
                }
                applyCandidateCardState(holder.itemView, position == selectedCandidate)
                holder.itemView.setOnClickListener {
                    val previous = selectedCandidate
                    selectedCandidate = position
                    if (previous >= 0 && previous != position) {
                        adapter.notifyItemChanged(previous)
                    }
                    adapter.notifyItemChanged(position)
                    onCandidatePicked(candidate)
                }
            } else {
                val row = rows[position]
                val meta = row.item.mediaMetadata
                titleView.text =
                    meta.title ?: row.item.getFile()?.nameWithoutExtension.orEmpty()
                subtitleView.text = listOfNotNull(
                    meta.artist?.toString(), statusText(row)
                ).joinToString(" · ")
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
                applyCandidateCardState(holder.itemView, false)
                holder.itemView.setOnClickListener(null)
            }
        }
    }

    /**
     * Mod (Expressive batch 2): selected candidate gets a larger
     * corner radius and the secondary container color; unselected
     * cards return to the default radius/container. Radius animates
     * so the shape change is visible.
     */
    private fun applyCandidateCardState(itemView: View, selected: Boolean) {
        val card = itemView as? com.google.android.material.card.MaterialCardView
            ?: return
        val density = resources.displayMetrics.density
        val targetRadius = (if (selected) 28f else 16f) * density
        if (card.radius != targetRadius) {
            android.animation.ValueAnimator.ofFloat(card.radius, targetRadius)
                .apply {
                    duration = 200
                    addUpdateListener { card.radius = it.animatedValue as Float }
                    start()
                }
        }
        card.setCardBackgroundColor(
            com.google.android.material.color.MaterialColors.getColor(
                card,
                if (selected) {
                    com.google.android.material.R.attr.colorSecondaryContainer
                } else {
                    com.google.android.material.R.attr.colorSurfaceContainerLow
                },
            )
        )
        card.strokeWidth = if (selected) (1.5f * density).toInt() else 0
        if (selected) {
            card.strokeColor =
                com.google.android.material.color.MaterialColors.getColor(
                    card,
                    com.google.android.material.R.attr.colorPrimary,
                )
        }
    }

    private fun toast(resId: Int) {
        if (isAdded) Toast.makeText(requireContext(), resId, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAG = "AlbumMetadataBatch"
    }
}
