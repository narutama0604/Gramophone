/*
 *     Gramophone mod: online metadata lookup for the tag editor.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.logic.utils.tag

import androidx.media3.common.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * オンラインでメタデータ候補を探す (魔改造 第2弾)。
 * 無料・APIキー不要の3ソース: iTunes Search API (日本の曲に強いので
 * country=JP 優先、少なければ無指定でも検索)、Deezer、MusicBrainz
 * (User-Agent 必須・1req/秒制限があるので検索1回につき1リクエスト)。
 * ネットワークを使うので IO スレッドから呼ぶこと。
 */
object MetadataSearch {
    private const val TAG = "MetadataSearch"
    private const val USER_AGENT = "GramophoneMod/0.1 (metadata editor)"
    private const val TIMEOUT_MS = 10_000

    data class Candidate(
        val source: String,
        val title: String,
        val artist: String,
        val album: String,
        val albumArtist: String,
        val year: String,
        val genre: String,
        val trackNumber: String,
        val discNumber: String,
        val coverThumbUrl: String?,
        val coverFullUrl: String?,
    )

    fun search(title: String, artist: String): List<Candidate> {
        val query = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return emptyList()
        val out = mutableListOf<Candidate>()
        out += runCatching { searchItunes(query, "JP") }
            .onFailure { Log.w(TAG, "iTunes JP failed", it) }.getOrDefault(emptyList())
        if (out.size < 5) {
            out += runCatching { searchItunes(query, null) }
                .onFailure { Log.w(TAG, "iTunes failed", it) }.getOrDefault(emptyList())
        }
        out += runCatching { searchDeezer(query) }
            .onFailure { Log.w(TAG, "Deezer failed", it) }.getOrDefault(emptyList())
        out += runCatching { searchMusicBrainz(title, artist) }
            .onFailure { Log.w(TAG, "MusicBrainz failed", it) }.getOrDefault(emptyList())
        // 曲名+アーティスト+アルバムで重複を落とす (先に来たソースを優先)
        val seen = mutableSetOf<String>()
        return out.filter {
            seen.add(
                listOf(it.title, it.artist, it.album)
                    .joinToString("|") { s -> s.lowercase().replace(Regex("\\s+"), "") }
            )
        }.take(30)
    }

    /** ジャケット画像をダウンロードする。失敗したら null */
    fun downloadCover(url: String): ByteArray? = runCatching {
        val conn = open(url)
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            conn.inputStream.use { it.readBytes() }.takeIf { it.isNotEmpty() }
        } finally {
            conn.disconnect()
        }
    }.onFailure { Log.w(TAG, "cover download failed: $url", it) }.getOrNull()

    private fun searchItunes(query: String, country: String?): List<Candidate> {
        val url = buildString {
            append("https://itunes.apple.com/search?media=music&entity=song&limit=15")
            if (country != null) append("&country=").append(country)
            append("&term=").append(enc(query))
        }
        val results = JSONObject(get(url)).optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val o = results.optJSONObject(i) ?: return@mapNotNull null
            val track = o.optString("trackName")
            if (track.isBlank()) return@mapNotNull null
            val artwork = o.optString("artworkUrl100").ifBlank { null }
            Candidate(
                source = "iTunes",
                title = track,
                artist = o.optString("artistName"),
                album = o.optString("collectionName"),
                albumArtist = o.optString("collectionArtistName"),
                year = o.optString("releaseDate").take(4),
                genre = o.optString("primaryGenreName"),
                trackNumber = o.optInt("trackNumber", 0).takeIf { it > 0 }?.toString().orEmpty(),
                discNumber = o.optInt("discNumber", 0).takeIf { it > 0 }?.toString().orEmpty(),
                coverThumbUrl = artwork,
                // artworkUrl100 のサイズ指定を差し替えると高解像度が取れる
                coverFullUrl = artwork?.replace("100x100bb", "600x600bb"),
            )
        }
    }

    private fun searchDeezer(query: String): List<Candidate> {
        val data = JSONObject(get("https://api.deezer.com/search?limit=15&q=" + enc(query)))
            .optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { i ->
            val o = data.optJSONObject(i) ?: return@mapNotNull null
            val track = o.optString("title")
            if (track.isBlank()) return@mapNotNull null
            val album = o.optJSONObject("album")
            Candidate(
                source = "Deezer",
                title = track,
                artist = o.optJSONObject("artist")?.optString("name").orEmpty(),
                album = album?.optString("title").orEmpty(),
                albumArtist = "",
                year = "",
                genre = "",
                trackNumber = "",
                discNumber = "",
                coverThumbUrl = album?.optString("cover_medium")?.ifBlank { null },
                coverFullUrl = album?.optString("cover_xl")?.ifBlank { null }
                    ?: album?.optString("cover_big")?.ifBlank { null },
            )
        }
    }

    private fun searchMusicBrainz(title: String, artist: String): List<Candidate> {
        if (title.isBlank()) return emptyList()
        val lucene = buildString {
            append("recording:\"").append(title.replace("\"", "")).append('"')
            if (artist.isNotBlank()) {
                append(" AND artist:\"").append(artist.replace("\"", "")).append('"')
            }
        }
        val url = "https://musicbrainz.org/ws/2/recording/?fmt=json&limit=10&query=" + enc(lucene)
        val recordings = JSONObject(get(url)).optJSONArray("recordings") ?: return emptyList()
        return (0 until recordings.length()).mapNotNull { i ->
            val o = recordings.optJSONObject(i) ?: return@mapNotNull null
            val track = o.optString("title")
            if (track.isBlank()) return@mapNotNull null
            val credit = o.optJSONArray("artist-credit")?.optJSONObject(0)
            val release = o.optJSONArray("releases")?.optJSONObject(0)
            val releaseId = release?.optString("id")?.ifBlank { null }
            val media = release?.optJSONArray("media")?.optJSONObject(0)
            val trackInfo = media?.optJSONArray("track")?.optJSONObject(0)
            Candidate(
                source = "MusicBrainz",
                title = track,
                artist = credit?.optString("name").orEmpty(),
                album = release?.optString("title").orEmpty(),
                albumArtist = "",
                year = (release?.optString("date") ?: o.optString("first-release-date")).take(4),
                genre = "",
                trackNumber = trackInfo?.optString("number").orEmpty(),
                discNumber = media?.optInt("position", 0)?.takeIf { it > 0 }?.toString().orEmpty(),
                coverThumbUrl = releaseId?.let {
                    "https://coverartarchive.org/release/$it/front-250"
                },
                coverFullUrl = releaseId?.let {
                    "https://coverartarchive.org/release/$it/front-1200"
                },
            )
        }
    }

    private fun get(url: String): String {
        val conn = open(url)
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("HTTP ${conn.responseCode} for $url")
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
