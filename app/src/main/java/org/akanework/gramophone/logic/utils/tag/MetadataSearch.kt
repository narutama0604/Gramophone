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
        // アルバム検索の候補だけ入る (曲検索では空)
        val trackCount: String = "",
    )

    /**
     * アルバム名からディスク表記を落とす。
     * 「海のYeah!! Disc 2」「海のYeah!! [Disc 1]」→「海のYeah!!」
     */
    fun normalizeAlbumName(name: String): String {
        var out = name.trim()
        // 括弧内のディスク表記 ([Disc 1] / (CD2) など) は場所を問わず落とす
        out = out.replace(
            Regex("""[\[(（【]\s*(?:disc|disk|cd)\s*\.?\s*\d+\s*[\])）】]""", RegexOption.IGNORE_CASE),
            " "
        )
        // 末尾のディスク表記 (Disc 2 / - CD2 など) を落とす
        out = out.replace(
            Regex("""[\s\-–—_]*\b(?:disc|disk|cd)\s*\.?\s*\d+\s*$""", RegexOption.IGNORE_CASE),
            ""
        )
        out = out.replace(Regex("""\s+"""), " ").trim()
            .trim('-', '–', '—', '_', ' ')
        return out.ifBlank { name.trim() }
    }

    /** 「不明なアーティスト」系のプレースホルダは検索条件に入れない */
    private fun usableArtist(artist: String): String {
        val a = artist.trim()
        return if (a.isBlank() || a == "<unknown>" ||
            a.contains("unknown", ignoreCase = true) || a.contains("不明")
        ) "" else a
    }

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

    /**
     * 自由文クエリで曲を検索する (手動検索ボックス用)。
     * MusicBrainz は曲名/アーティストを分けられないので全体検索に投げる。
     */
    fun searchQuery(query: String): List<Candidate> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val out = mutableListOf<Candidate>()
        out += runCatching { searchItunes(q, "JP") }
            .onFailure { Log.w(TAG, "iTunes JP failed", it) }.getOrDefault(emptyList())
        if (out.size < 5) {
            out += runCatching { searchItunes(q, null) }
                .onFailure { Log.w(TAG, "iTunes failed", it) }.getOrDefault(emptyList())
        }
        out += runCatching { searchDeezer(q) }
            .onFailure { Log.w(TAG, "Deezer failed", it) }.getOrDefault(emptyList())
        out += runCatching { searchMusicBrainzQuery(q) }
            .onFailure { Log.w(TAG, "MusicBrainz failed", it) }.getOrDefault(emptyList())
        val seen = mutableSetOf<String>()
        return out.filter {
            seen.add(
                listOf(it.title, it.artist, it.album)
                    .joinToString("|") { s -> s.lowercase().replace(Regex("\\s+"), "") }
            )
        }.take(30)
    }

    /**
     * アルバム専用検索 (魔改造 第3弾の改良)。
     * 曲検索にアルバム名を投げても当たらないので、iTunes entity=album /
     * Deezer /search/album / MusicBrainz release 検索を使う。
     * ディスク表記を落とした名前と元の名前の両方で検索してマージする。
     * 候補が少なければ代表曲の曲名から逆引きしてアルバム候補を足す。
     */
    fun searchAlbum(
        album: String,
        artist: String,
        representativeTitle: String = "",
        representativeArtist: String = "",
    ): List<Candidate> {
        val usable = usableArtist(artist)
        val normalized = normalizeAlbumName(album)
        val queries = listOf(normalized, album.trim())
            .filter { it.isNotBlank() }.distinct()
            .map { listOf(usable, it).filter { s -> s.isNotBlank() }.joinToString(" ") }
        val out = mutableListOf<Candidate>()
        for (query in queries) {
            out += collectAlbumCandidates(query)
            // 十分当たったら元の名前での再検索はしない
            if (out.size >= 5) break
        }
        out += runCatching { searchMusicBrainzRelease(normalized, usable) }
            .onFailure { Log.w(TAG, "MusicBrainz release failed", it) }
            .getOrDefault(emptyList())
        var result = dedupeAlbums(out)
        if (result.size < 3 && representativeTitle.isNotBlank()) {
            // 曲名からの逆引き: 代表曲が属するアルバムを候補にする
            val byTrack = runCatching {
                search(representativeTitle, usableArtist(representativeArtist))
            }.onFailure { Log.w(TAG, "reverse lookup failed", it) }
                .getOrDefault(emptyList())
                .filter { it.album.isNotBlank() }
                .map { it.copy(title = it.album) }
            result = dedupeAlbums(result + byTrack)
        }
        return result.take(30)
    }

    /** 自由文クエリでアルバムを検索する (手動検索ボックス用) */
    fun searchAlbumQuery(query: String): List<Candidate> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val out = mutableListOf<Candidate>()
        out += collectAlbumCandidates(q)
        out += runCatching { searchMusicBrainzRelease(q, "") }
            .onFailure { Log.w(TAG, "MusicBrainz release failed", it) }
            .getOrDefault(emptyList())
        return dedupeAlbums(out).take(30)
    }

    private fun collectAlbumCandidates(query: String): List<Candidate> {
        val out = mutableListOf<Candidate>()
        out += runCatching { searchItunesAlbum(query, "JP") }
            .onFailure { Log.w(TAG, "iTunes album JP failed", it) }
            .getOrDefault(emptyList())
        if (out.size < 5) {
            out += runCatching { searchItunesAlbum(query, null) }
                .onFailure { Log.w(TAG, "iTunes album failed", it) }
                .getOrDefault(emptyList())
        }
        out += runCatching { searchDeezerAlbum(query) }
            .onFailure { Log.w(TAG, "Deezer album failed", it) }
            .getOrDefault(emptyList())
        return out
    }

    private fun dedupeAlbums(candidates: List<Candidate>): List<Candidate> {
        val seen = mutableSetOf<String>()
        return candidates.filter { it.album.isNotBlank() }.filter {
            seen.add(
                listOf(it.album, it.albumArtist.ifBlank { it.artist })
                    .joinToString("|") { s -> s.lowercase().replace(Regex("\\s+"), "") }
            )
        }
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

    private fun searchItunesAlbum(query: String, country: String?): List<Candidate> {
        val url = buildString {
            append("https://itunes.apple.com/search?media=music&entity=album&limit=15")
            if (country != null) append("&country=").append(country)
            append("&term=").append(enc(query))
        }
        val results = JSONObject(get(url)).optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val o = results.optJSONObject(i) ?: return@mapNotNull null
            val album = o.optString("collectionName")
            if (album.isBlank()) return@mapNotNull null
            val artwork = o.optString("artworkUrl100").ifBlank { null }
            Candidate(
                source = "iTunes",
                title = album,
                artist = o.optString("artistName"),
                album = album,
                albumArtist = o.optString("collectionArtistName"),
                year = o.optString("releaseDate").take(4),
                genre = o.optString("primaryGenreName"),
                trackNumber = "",
                discNumber = "",
                coverThumbUrl = artwork,
                coverFullUrl = artwork?.replace("100x100bb", "600x600bb"),
                trackCount = o.optInt("trackCount", 0).takeIf { it > 0 }
                    ?.toString().orEmpty(),
            )
        }
    }

    private fun searchDeezerAlbum(query: String): List<Candidate> {
        val data = JSONObject(
            get("https://api.deezer.com/search/album?limit=15&q=" + enc(query))
        ).optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { i ->
            val o = data.optJSONObject(i) ?: return@mapNotNull null
            val album = o.optString("title")
            if (album.isBlank()) return@mapNotNull null
            Candidate(
                source = "Deezer",
                title = album,
                artist = o.optJSONObject("artist")?.optString("name").orEmpty(),
                album = album,
                albumArtist = "",
                year = o.optString("release_date").take(4),
                genre = "",
                trackNumber = "",
                discNumber = "",
                coverThumbUrl = o.optString("cover_medium").ifBlank { null },
                coverFullUrl = o.optString("cover_xl").ifBlank { null }
                    ?: o.optString("cover_big").ifBlank { null },
                trackCount = o.optInt("nb_tracks", 0).takeIf { it > 0 }
                    ?.toString().orEmpty(),
            )
        }
    }

    private fun searchMusicBrainzRelease(album: String, artist: String): List<Candidate> {
        if (album.isBlank()) return emptyList()
        val lucene = buildString {
            append("release:\"").append(album.replace("\"", "")).append('"')
            if (artist.isNotBlank()) {
                append(" AND artist:\"").append(artist.replace("\"", "")).append('"')
            }
        }
        val url = "https://musicbrainz.org/ws/2/release/?fmt=json&limit=10&query=" +
            enc(lucene)
        val releases = JSONObject(get(url)).optJSONArray("releases") ?: return emptyList()
        return (0 until releases.length()).mapNotNull { i ->
            val o = releases.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title")
            if (title.isBlank()) return@mapNotNull null
            val credit = o.optJSONArray("artist-credit")?.optJSONObject(0)
            val releaseId = o.optString("id").ifBlank { null }
            val media = o.optJSONArray("media")
            var tracks = 0
            if (media != null) {
                for (m in 0 until media.length()) {
                    tracks += media.optJSONObject(m)?.optInt("track-count", 0) ?: 0
                }
            }
            Candidate(
                source = "MusicBrainz",
                title = title,
                artist = credit?.optString("name").orEmpty(),
                album = title,
                albumArtist = "",
                year = o.optString("date").take(4),
                genre = "",
                trackNumber = "",
                discNumber = "",
                coverThumbUrl = releaseId?.let {
                    "https://coverartarchive.org/release/$it/front-250"
                },
                coverFullUrl = releaseId?.let {
                    "https://coverartarchive.org/release/$it/front-1200"
                },
                trackCount = tracks.takeIf { it > 0 }?.toString().orEmpty(),
            )
        }
    }

    private fun searchMusicBrainzQuery(query: String): List<Candidate> {
        val url = "https://musicbrainz.org/ws/2/recording/?fmt=json&limit=10&query=" +
            enc(query)
        val recordings = JSONObject(get(url)).optJSONArray("recordings")
            ?: return emptyList()
        return (0 until recordings.length()).mapNotNull { i ->
            val o = recordings.optJSONObject(i) ?: return@mapNotNull null
            val track = o.optString("title")
            if (track.isBlank()) return@mapNotNull null
            val credit = o.optJSONArray("artist-credit")?.optJSONObject(0)
            val release = o.optJSONArray("releases")?.optJSONObject(0)
            val releaseId = release?.optString("id")?.ifBlank { null }
            Candidate(
                source = "MusicBrainz",
                title = track,
                artist = credit?.optString("name").orEmpty(),
                album = release?.optString("title").orEmpty(),
                albumArtist = "",
                year = (release?.optString("date")
                    ?: o.optString("first-release-date")).take(4),
                genre = "",
                trackNumber = "",
                discNumber = "",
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
