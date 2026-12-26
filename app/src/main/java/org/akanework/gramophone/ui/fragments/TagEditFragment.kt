/*
 *     Gramophone mod: tag editor screen (metadata, cover art, lyrics, online lookup).
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.ui.fragments

import android.app.Activity
import android.content.ContentUris
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Log
import coil3.load
import coil3.request.crossfade
import coil3.request.error
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import org.nift4.mediastorecompat.MediaStoreCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.enableEdgeToEdgePaddingListener
import org.akanework.gramophone.logic.getFile
import org.akanework.gramophone.logic.gramophoneApplication
import org.akanework.gramophone.logic.toMediaStoreId
import org.akanework.gramophone.logic.ui.placeholderScaleToFit
import org.akanework.gramophone.logic.utils.online.LyricsQuery
import org.akanework.gramophone.logic.utils.online.OnlineLyrics
import org.akanework.gramophone.logic.utils.tag.MetadataSearch
import org.akanework.gramophone.logic.utils.tag.TagEditor
import java.io.File

/**
 * タグ編集画面 (魔改造 第2弾)。
 * フォーム編集・ジャケット差し替え・歌詞埋め込み・オンライン検索を1画面に。
 * 保存は一時コピー経由で、MediaStore の書き込み許可が必要なら
 * 既存フロー (MediaStoreCompat.createWriteRequest) で許可を取ってから上書きする。
 */
class TagEditFragment : BaseFragment(false) {

    private lateinit var mediaItem: MediaItem
    private lateinit var songUri: Uri
    private var original: TagEditor.TagData? = null

    private lateinit var coverView: ImageView
    private lateinit var lyricsStatus: TextView
    private lateinit var searchQueryInput: TextInputEditText
    private val fields = mutableMapOf<TagEditor.Field, TextInputEditText>()

    // ジャケットの保留中変更: pictureChanged=false なら触らない
    private var pictureChanged = false
    private var pendingPicture: ByteArray? = null
    // 歌詞埋め込みの保留中テキスト
    private var pendingLyrics: String? = null

    private var preparedCopy: File? = null
    // mediaItem/songUri が確定するまで操作を受け付けない
    private var ready = false
    private var busy = true

    private lateinit var writeRequestLauncher: ActivityResultLauncher<IntentSenderRequest>
    private lateinit var pickCoverLauncher: ActivityResultLauncher<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        writeRequestLauncher = registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val copy = preparedCopy
                if (copy != null) overwriteAndFinish(copy)
            } else {
                preparedCopy?.delete()
                preparedCopy = null
                setBusy(false)
                toast(R.string.tag_write_denied)
            }
        }
        pickCoverLauncher = registerForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri ->
            if (uri == null) return@registerForActivityResult
            val context = requireContext().applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                val bytes = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
                withContext(Dispatchers.Main) {
                    if (bytes == null || bytes.isEmpty()) {
                        toast(R.string.tag_cover_load_failed)
                    } else {
                        pendingPicture = bytes
                        pictureChanged = true
                        showCover(bytes)
                    }
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        val id = requireArguments().getString("Id")?.toMediaStoreId()
        if (id == null) {
            parentFragmentManager.popBackStack()
            return null
        }

        val rootView = inflater.inflate(R.layout.fragment_tag_edit, container, false)
        rootView.findViewById<AppBarLayout>(R.id.appbarlayout)
            .enableEdgeToEdgePaddingListener()
        rootView.findViewById<View>(R.id.scrollView).enableEdgeToEdgePaddingListener()
        rootView.findViewById<MaterialToolbar>(R.id.topAppBar)
            .setNavigationOnClickListener {
                requireActivity().supportFragmentManager.popBackStack()
            }

        coverView = rootView.findViewById(R.id.cover)
        lyricsStatus = rootView.findViewById(R.id.lyrics_status)
        fields[TagEditor.Field.TITLE] = rootView.findViewById(R.id.field_title)
        fields[TagEditor.Field.ARTIST] = rootView.findViewById(R.id.field_artist)
        fields[TagEditor.Field.ALBUM] = rootView.findViewById(R.id.field_album)
        fields[TagEditor.Field.ALBUM_ARTIST] =
            rootView.findViewById(R.id.field_album_artist)
        fields[TagEditor.Field.DATE] = rootView.findViewById(R.id.field_year)
        fields[TagEditor.Field.GENRE] = rootView.findViewById(R.id.field_genre)
        fields[TagEditor.Field.TRACK_NUMBER] = rootView.findViewById(R.id.field_track)
        fields[TagEditor.Field.DISC_NUMBER] = rootView.findViewById(R.id.field_disc)
        fields[TagEditor.Field.COMPOSER] = rootView.findViewById(R.id.field_composer)

        rootView.findViewById<MaterialButton>(R.id.button_pick_cover)
            .setOnClickListener { pickCoverLauncher.launch("image/*") }
        rootView.findViewById<MaterialButton>(R.id.button_remove_cover)
            .setOnClickListener {
                pendingPicture = null
                pictureChanged = true
                showCover(null)
            }
        searchQueryInput = rootView.findViewById(R.id.field_search_query)
        searchQueryInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                searchOnline()
                true
            } else {
                false
            }
        }
        rootView.findViewById<MaterialButton>(R.id.button_search_online)
            .setOnClickListener { searchOnline() }
        rootView.findViewById<MaterialButton>(R.id.button_embed_lyrics)
            .setOnClickListener { embedLyrics() }
        rootView.findViewById<MaterialButton>(R.id.button_save)
            .setOnClickListener { confirmAndSave() }

        // Mod: 以前は runBlocking でメインスレッドを止めて ANR になっていた。
        // idMapFlow を非同期で待ってから確定し、待機中はボタン無効 (busy=true)。
        setBusyOn(rootView, true)
        viewLifecycleOwner.lifecycleScope.launch {
            val item = mainActivity.reader.idMapFlow.map { it[id] }.first()
            if (item == null) {
                parentFragmentManager.popBackStack()
                return@launch
            }
            mediaItem = item
            songUri = ContentUris.withAppendedId(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id
            )
            ready = true
            loadTags()
        }
        return rootView
    }

    private fun loadTags() {
        val context = requireContext().applicationContext
        setBusy(true)
        CoroutineScope(Dispatchers.IO).launch {
            val data = TagEditor.read(context, songUri)
            withContext(Dispatchers.Main) {
                setBusy(false)
                original = data
                if (data == null) {
                    toast(R.string.tag_read_failed)
                    // MediaStore の情報だけでもフォームに出す
                    fillFromMediaItem()
                    prefillSearchQuery()
                    updateLyricsStatus()
                    return@withContext
                }
                for ((field, edit) in fields) {
                    val value = data.value(field)
                    // DATE は "2024-01-01" 形式のことがあるので年だけ表示する
                    edit.setText(if (field == TagEditor.Field.DATE) value.take(4) else value)
                }
                if (fields[TagEditor.Field.TITLE]?.text.isNullOrBlank()) fillFromMediaItem()
                prefillSearchQuery()
                showCover(data.picture)
                updateLyricsStatus()
            }
        }
    }

    private fun fillFromMediaItem() {
        val meta = mediaItem.mediaMetadata
        fun fill(field: TagEditor.Field, value: CharSequence?) {
            val edit = fields[field] ?: return
            if (edit.text.isNullOrBlank() && !value.isNullOrBlank()) edit.setText(value)
        }
        fill(TagEditor.Field.TITLE, meta.title)
        fill(TagEditor.Field.ARTIST, meta.artist)
        fill(TagEditor.Field.ALBUM, meta.albumTitle)
        fill(TagEditor.Field.ALBUM_ARTIST, meta.albumArtist)
        fill(TagEditor.Field.GENRE, meta.genre)
        fill(TagEditor.Field.TRACK_NUMBER, meta.trackNumber?.toString())
        fill(TagEditor.Field.DISC_NUMBER, meta.discNumber?.toString())
        fill(
            TagEditor.Field.DATE,
            (meta.releaseYear ?: meta.recordingYear)?.toString()
        )
    }

    private fun showCover(bytes: ByteArray?) {
        if (bytes == null) {
            coverView.setImageResource(R.drawable.ic_default_cover)
        } else {
            coverView.load(bytes) {
                placeholderScaleToFit(R.drawable.ic_default_cover)
                crossfade(true)
                error(R.drawable.ic_default_cover)
            }
        }
    }

    private fun updateLyricsStatus() {
        if (!ready || view == null) return
        val hasEmbedded = original?.hasLyrics == true
        val pending = pendingLyrics != null
        // Mod: File.isFile はディスクアクセスなので IO スレッドで確認する
        viewLifecycleOwner.lifecycleScope.launch {
            val sidecar = withContext(Dispatchers.IO) { findSidecarLyricsFile() }
            if (view == null) return@launch
            lyricsStatus.text = when {
                pending -> getString(R.string.tag_lyrics_pending)
                hasEmbedded -> getString(R.string.tag_lyrics_embedded)
                sidecar != null -> getString(R.string.tag_lyrics_sidecar, sidecar.name)
                else -> getString(R.string.tag_lyrics_none)
            }
        }
    }

    private fun findSidecarLyricsFile(): File? {
        val musicFile = mediaItem.getFile() ?: return null
        return listOf("lrc", "ttml", "srt")
            .map { File(musicFile.parentFile, musicFile.nameWithoutExtension + ".$it") }
            .firstOrNull { it.isFile }
    }

    private fun lyricsQuery(): LyricsQuery {
        val meta = mediaItem.mediaMetadata
        return LyricsQuery(
            title = fields[TagEditor.Field.TITLE]?.text?.toString()?.trim()
                ?.ifBlank { null } ?: meta.title?.toString().orEmpty(),
            artist = fields[TagEditor.Field.ARTIST]?.text?.toString()?.trim()
                ?.ifBlank { null } ?: meta.artist?.toString().orEmpty(),
            album = fields[TagEditor.Field.ALBUM]?.text?.toString()?.trim()
                ?.ifBlank { null } ?: meta.albumTitle?.toString(),
            durationMs = meta.durationMs ?: 0L,
        )
    }

    /** 同名ファイル → アプリ内キャッシュ → オンライン取得 の順で歌詞を探して埋め込む */
    private fun embedLyrics() {
        if (busy || !ready) return
        val context = requireContext().applicationContext
        val query = lyricsQuery()
        val musicFile = mediaItem.getFile()
        setBusy(true)
        CoroutineScope(Dispatchers.IO).launch {
            val sidecar = findSidecarLyricsFile()
            var text = sidecar?.let {
                runCatching { it.readText(Charsets.UTF_8) }.getOrNull()
            }?.takeIf { it.isNotBlank() }
            if (text == null) {
                text = OnlineLyrics.loadCached(context, musicFile, query)
            }
            withContext(Dispatchers.Main) {
                setBusy(false)
                if (text != null) {
                    pendingLyrics = text
                    updateLyricsStatus()
                    confirmAndSave()
                } else {
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.tag_embed_lyrics)
                        .setMessage(R.string.tag_lyrics_not_found_fetch)
                        .setPositiveButton(R.string.tag_fetch_and_embed) { _, _ ->
                            fetchLyricsAndEmbed(query, musicFile)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
        }
    }

    private fun fetchLyricsAndEmbed(query: LyricsQuery, musicFile: File?) {
        val context = requireContext().applicationContext
        setBusy(true)
        toast(R.string.tag_fetching_lyrics)
        CoroutineScope(Dispatchers.IO).launch {
            val text = runCatching {
                OnlineLyrics.fetchAndSave(context, musicFile, query)
            }.getOrNull()
            withContext(Dispatchers.Main) {
                setBusy(false)
                if (text.isNullOrBlank()) {
                    toast(R.string.tag_lyrics_fetch_failed)
                } else {
                    pendingLyrics = text
                    updateLyricsStatus()
                    confirmAndSave()
                }
            }
        }
    }

    /** 検索ボックスが空なら曲名+アーティストで初期化する */
    private fun prefillSearchQuery() {
        if (!searchQueryInput.text.isNullOrBlank()) return
        val title = fields[TagEditor.Field.TITLE]?.text?.toString()?.trim().orEmpty()
            .ifBlank { mediaItem.getFile()?.nameWithoutExtension.orEmpty() }
        val artist = fields[TagEditor.Field.ARTIST]?.text?.toString()?.trim().orEmpty()
            .takeUnless {
                it == "<unknown>" || it.contains("unknown", ignoreCase = true) ||
                    it.contains("不明")
            }.orEmpty()
        searchQueryInput.setText(
            listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ")
        )
    }

    private fun searchOnline() {
        if (busy || !ready) return
        val title = fields[TagEditor.Field.TITLE]?.text?.toString()?.trim().orEmpty()
            .ifBlank { mediaItem.getFile()?.nameWithoutExtension.orEmpty() }
        val artist = fields[TagEditor.Field.ARTIST]?.text?.toString()?.trim().orEmpty()
        val query = searchQueryInput.text?.toString()?.trim().orEmpty()
        val defaultQuery = listOf(artist, title)
            .filter { it.isNotBlank() }.joinToString(" ")
        setBusy(true)
        toast(R.string.tag_searching)
        CoroutineScope(Dispatchers.IO).launch {
            // ボックスが初期値のままなら曲名/アーティストを分けた精度の高い検索、
            // 書き換えられていたら自由文クエリとして検索する
            val candidates = runCatching {
                if (query.isBlank() || query == defaultQuery) {
                    MetadataSearch.search(title, artist)
                } else {
                    MetadataSearch.searchQuery(query)
                }
            }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                setBusy(false)
                if (candidates.isEmpty()) {
                    toast(R.string.tag_no_candidates)
                } else {
                    showCandidates(candidates)
                }
            }
        }
    }

    private fun showCandidates(candidates: List<MetadataSearch.Candidate>) {
        val adapter = object : BaseAdapter() {
            override fun getCount() = candidates.size
            override fun getItem(position: Int) = candidates[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: layoutInflater.inflate(
                    R.layout.item_tag_candidate, parent, false
                )
                val candidate = candidates[position]
                view.findViewById<TextView>(R.id.candidate_title).text = candidate.title
                view.findViewById<TextView>(R.id.candidate_subtitle).text =
                    listOf(
                        candidate.artist, candidate.album, candidate.year,
                        candidate.source,
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                val cover = view.findViewById<ImageView>(R.id.candidate_cover)
                if (candidate.coverThumbUrl != null) {
                    cover.load(candidate.coverThumbUrl) {
                        placeholderScaleToFit(R.drawable.ic_default_cover)
                        crossfade(true)
                        error(R.drawable.ic_default_cover)
                    }
                } else {
                    cover.setImageResource(R.drawable.ic_default_cover)
                }
                return view
            }
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.tag_search_online)
            .setAdapter(adapter) { _, which -> applyCandidate(candidates[which]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 候補をフォームへ反映する (保存はユーザーが保存ボタンで確定) */
    private fun applyCandidate(candidate: MetadataSearch.Candidate) {
        fun set(field: TagEditor.Field, value: String) {
            if (value.isNotBlank()) fields[field]?.setText(value)
        }
        set(TagEditor.Field.TITLE, candidate.title)
        set(TagEditor.Field.ARTIST, candidate.artist)
        set(TagEditor.Field.ALBUM, candidate.album)
        set(TagEditor.Field.ALBUM_ARTIST, candidate.albumArtist)
        set(TagEditor.Field.DATE, candidate.year)
        set(TagEditor.Field.GENRE, candidate.genre)
        set(TagEditor.Field.TRACK_NUMBER, candidate.trackNumber)
        set(TagEditor.Field.DISC_NUMBER, candidate.discNumber)
        toast(R.string.tag_candidate_applied)
        val coverUrl = candidate.coverFullUrl ?: candidate.coverThumbUrl ?: return
        CoroutineScope(Dispatchers.IO).launch {
            val bytes = MetadataSearch.downloadCover(coverUrl)
                ?: candidate.coverThumbUrl?.let { MetadataSearch.downloadCover(it) }
            withContext(Dispatchers.Main) {
                if (bytes != null) {
                    pendingPicture = bytes
                    pictureChanged = true
                    showCover(bytes)
                } else {
                    toast(R.string.tag_cover_load_failed)
                }
            }
        }
    }

    private fun confirmAndSave() {
        if (busy || !ready) return
        val isPlayingThis = mainActivity.getPlayer()?.currentMediaItem?.mediaId ==
            mediaItem.mediaId
        if (isPlayingThis) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.edit_tags)
                .setMessage(R.string.tag_playing_warning)
                .setPositiveButton(R.string.tag_save) { _, _ -> save() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            save()
        }
    }

    private fun collectChanges(): Map<TagEditor.Field, String?> {
        val changes = mutableMapOf<TagEditor.Field, String?>()
        for ((field, edit) in fields) {
            val newValue = edit.text?.toString()?.trim().orEmpty()
            val oldValue = original?.value(field).orEmpty()
            if (field == TagEditor.Field.DATE) {
                // 年が変わっていない場合は元の日付文字列 (2024-01-01 等) を保持
                if (newValue != oldValue.take(4)) {
                    changes[field] = newValue.ifBlank { null }
                }
            } else if (newValue != oldValue) {
                changes[field] = newValue.ifBlank { null }
            }
        }
        pendingLyrics?.let { changes[TagEditor.Field.LYRICS] = it }
        return changes
    }

    private fun save() {
        val changes = collectChanges()
        if (changes.isEmpty() && !pictureChanged) {
            toast(R.string.tag_no_changes)
            return
        }
        val context = requireContext().applicationContext
        val fileName = mediaItem.getFile()?.name ?: "song"
        setBusy(true)
        CoroutineScope(Dispatchers.IO).launch {
            val result = runCatching {
                TagEditor.prepareEditedCopy(
                    context, songUri, fileName, changes, pictureChanged, pendingPicture
                )
            }
            withContext(Dispatchers.Main) {
                val copy = result.getOrNull()
                if (copy == null) {
                    setBusy(false)
                    Log.e("TagEditFragment", "prepare failed", result.exceptionOrNull())
                    toast(
                        getString(
                            R.string.tag_save_failed,
                            result.exceptionOrNull()?.message ?: "unknown error"
                        )
                    )
                    return@withContext
                }
                preparedCopy = copy
                requestWriteOrOverwrite(copy)
            }
        }
    }

    private fun requestWriteOrOverwrite(copy: File) {
        val context = requireContext().applicationContext
        CoroutineScope(Dispatchers.Default).launch {
            val token = runCatching {
                MediaStoreCompat.needRequestBytesWrite(context, songUri)
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (token != null) {
                    val pendingIntent =
                        MediaStoreCompat.createWriteRequest(context, listOf(token))
                    writeRequestLauncher.launch(
                        IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                    )
                } else {
                    overwriteAndFinish(copy)
                }
            }
        }
    }

    private fun overwriteAndFinish(copy: File) {
        val context = requireContext().applicationContext
        val path = mediaItem.getFile()?.path
        CoroutineScope(Dispatchers.IO).launch {
            val result = runCatching { TagEditor.overwrite(context, songUri, copy) }
            copy.delete()
            if (result.isSuccess) {
                // MediaStore へ再スキャンさせて一覧・ジャケット表示に反映する
                if (path != null) {
                    MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
                }
                context.contentResolver.notifyChange(songUri, null)
                try {
                    context.gramophoneApplication.reader.refresh()
                } catch (e: Exception) {
                    Log.w("TagEditFragment", "reader refresh failed", e)
                }
            }
            withContext(Dispatchers.Main) {
                preparedCopy = null
                setBusy(false)
                if (result.isSuccess) {
                    toast(R.string.tag_saved)
                    requireActivity().supportFragmentManager.popBackStack()
                } else {
                    Log.e("TagEditFragment", "overwrite failed", result.exceptionOrNull())
                    toast(
                        getString(
                            R.string.tag_save_failed,
                            result.exceptionOrNull()?.message ?: "unknown error"
                        )
                    )
                }
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        view?.let { setBusyOn(it, value) }
    }

    private fun setBusyOn(root: View, value: Boolean) {
        root.findViewById<MaterialButton>(R.id.button_save)?.isEnabled = !value
        root.findViewById<MaterialButton>(R.id.button_search_online)?.isEnabled = !value
        root.findViewById<MaterialButton>(R.id.button_embed_lyrics)?.isEnabled = !value
    }

    private fun toast(resId: Int) {
        if (isAdded) Toast.makeText(requireContext(), resId, Toast.LENGTH_SHORT).show()
    }

    private fun toast(text: String) {
        if (isAdded) Toast.makeText(requireContext(), text, Toast.LENGTH_LONG).show()
    }
}
