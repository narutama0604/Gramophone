/*
 *     Gramophone mod: shared helpers for album-level batch tools.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.logic.utils.tag

import android.content.ContentUris
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Log
import org.akanework.gramophone.logic.getFile
import org.akanework.gramophone.logic.gramophoneApplication
import org.akanework.gramophone.logic.toMediaStoreId
import org.akanework.gramophone.logic.utils.online.LyricsQuery
import org.akanework.gramophone.logic.utils.online.OnlineLyrics
import java.io.File

/**
 * アルバム単位の一括整備 (魔改造 第3弾) の共通部品。
 * 歌詞の有無判定・MediaStore URI・ライブラリ再スキャンなど。
 * ファイルアクセスを含むので IO スレッドから呼ぶこと。
 */
object AlbumBatch {
    private const val TAG = "AlbumBatch"

    fun songUri(item: MediaItem): Uri? {
        val id = item.mediaId.toMediaStoreId() ?: return null
        return ContentUris.withAppendedId(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id
        )
    }

    fun queryOf(item: MediaItem): LyricsQuery {
        val meta = item.mediaMetadata
        return LyricsQuery(
            title = meta.title?.toString().orEmpty(),
            artist = meta.artist?.toString().orEmpty(),
            album = meta.albumTitle?.toString(),
            durationMs = meta.durationMs ?: 0L,
        )
    }

    fun sidecarLyricsFile(item: MediaItem): File? {
        val musicFile = item.getFile() ?: return null
        return listOf("lrc", "ttml", "srt")
            .map { File(musicFile.parentFile, musicFile.nameWithoutExtension + ".$it") }
            .firstOrNull { it.isFile }
    }

    /**
     * 歌詞が既にあるか: 同名ファイル → アプリ内キャッシュ → 埋め込みタグ。
     * 埋め込み確認は TagLib で読むので少し重い。IO スレッド必須。
     */
    fun hasLyrics(context: Context, item: MediaItem): Boolean {
        if (sidecarLyricsFile(item) != null) return true
        val query = queryOf(item)
        if (OnlineLyrics.loadCached(context, item.getFile(), query) != null) return true
        val uri = songUri(item) ?: return false
        val data = TagEditor.read(context, uri, readPictures = false) ?: return false
        return data.hasLyrics
    }

    /** 書き込み後に MediaStore 再スキャン + ライブラリ更新で一覧へ反映する */
    suspend fun refreshLibrary(context: Context, items: List<MediaItem>) {
        val paths = items.mapNotNull { it.getFile()?.path }.toTypedArray()
        if (paths.isNotEmpty()) {
            MediaScannerConnection.scanFile(context, paths, null, null)
        }
        for (item in items) {
            songUri(item)?.let { context.contentResolver.notifyChange(it, null) }
        }
        try {
            context.gramophoneApplication.reader.refresh()
        } catch (e: Exception) {
            Log.w(TAG, "reader refresh failed", e)
        }
    }
}
