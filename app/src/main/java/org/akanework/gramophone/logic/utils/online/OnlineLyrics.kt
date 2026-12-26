/*
 *     Gramophone mod: online lyrics fetching, ported from LrcFetcher.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.logic.utils.online

import android.content.Context
import androidx.media3.common.util.Log
import java.io.File
import java.security.MessageDigest

/**
 * オンライン歌詞取得の入口 (魔改造)。
 * 同名ファイルにも埋め込みタグにも歌詞が無い曲でだけ呼ばれる想定。
 * 取得結果は enhanced LRC テキストにして返し、音声ファイルの隣への
 * 同名 .lrc 保存を試みる。書けない場合 (と、MediaStore にまだ索引されて
 * いない間の再取得を避けるため) アプリ内キャッシュにも保存する。
 * 見つからなかった曲は 7 日間再試行しない。
 */
object OnlineLyrics {
    private const val TAG = "OnlineLyrics"
    private const val MISS_RETRY_MS = 7L * 24 * 60 * 60 * 1000

    private fun cacheDir(context: Context): File =
        File(context.filesDir, "online-lyrics").apply { mkdirs() }

    private fun cacheKey(musicFile: File?, query: LyricsQuery): String {
        val seed = musicFile?.absolutePath
            ?: "${query.artist}\n${query.title}\n${query.album}\n${query.durationMs}"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(seed.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** キャッシュ済みの enhanced LRC テキスト。無ければ null */
    fun loadCached(context: Context, musicFile: File?, query: LyricsQuery): String? {
        val f = File(cacheDir(context), cacheKey(musicFile, query) + ".lrc")
        return try {
            if (f.isFile) f.readText(Charsets.UTF_8).takeIf { it.isNotBlank() } else null
        } catch (e: Exception) {
            Log.e(TAG, "cache read failed", e)
            null
        }
    }

    /**
     * オンラインで取得して保存し、enhanced LRC テキストを返す。
     * 見つからない・失敗した場合は null (呼び出し側は無言で諦める)。
     * ネットワークを使うので IO スレッドから呼ぶこと。
     */
    fun fetchAndSave(
        context: Context,
        musicFile: File?,
        query: LyricsQuery,
        force: Boolean = false,
    ): String? {
        if (query.title.isBlank()) return null
        val key = cacheKey(musicFile, query)
        val dir = cacheDir(context)
        val missFile = File(dir, key + ".miss")
        try {
            // force は手動一括取得用: 7 日間の再試行抑制を無視する
            if (!force && missFile.isFile) {
                val at = missFile.readText().trim().toLongOrNull() ?: 0L
                if (System.currentTimeMillis() - at < MISS_RETRY_MS) return null
            }
        } catch (_: Exception) {
        }

        val candidate = try {
            LyricsOnline.fetchBest(query)
        } catch (e: Exception) {
            Log.e(TAG, "fetch failed", e)
            null
        }
        if (candidate == null) {
            try {
                missFile.writeText(System.currentTimeMillis().toString())
            } catch (_: Exception) {
            }
            return null
        }

        val text = LrcWriter.write(
            candidate.lyrics, query.title, query.artist, query.album,
            candidate.source.label
        )

        // 音声ファイルの隣に同名 .lrc で保存を試みる (次回からは通常経路で読まれる)
        if (musicFile != null) {
            try {
                val sidecar = File(
                    musicFile.parentFile,
                    musicFile.nameWithoutExtension + ".lrc"
                )
                if (!sidecar.exists()) sidecar.writeText(text, Charsets.UTF_8)
            } catch (e: Exception) {
                Log.w(TAG, "sidecar write failed, cache only", e)
            }
        }
        try {
            File(dir, key + ".lrc").writeText(text, Charsets.UTF_8)
            missFile.delete()
        } catch (e: Exception) {
            Log.e(TAG, "cache write failed", e)
        }
        return text
    }
}
