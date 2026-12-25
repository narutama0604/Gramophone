/*
 *     Gramophone mod: online lyrics fetching, ported from LrcFetcher.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.logic.utils.online

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Base64
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/*
 * 歌詞のネット取得。Sonata の LyricsOnline.kt から取得先・優先順・parse を移植し、
 * coroutines / キャッシュ / Song 依存を外してスレッド実装にしたもの。
 * 取得先の URL・パラメータ・返事の形は BitChord（GPL-3.0）の実装を参考にした Sonata のコード由来。
 */

enum class LyricsSource(val id: String, val label: String, val detail: String, val wordSynced: Boolean, val url: String) {
    LRC_RED("lrcred", "lrc.red", "行 / 単語。曲名はローマ字の英語表記でも探す", true, "https://lrc.red"),
    BINI("bini", "lrc.red v1", "旧 BiniLyrics（lrc.red に統合）。曲名＋アーティストで引く別の入口", true, "https://lrc.red"),
    LYRICS_PLUS("lyricsplus", "LyricsPlus", "単語単位。コミュニティのミラー", true, "https://github.com/ibratabian17/lyricsplus"),
    UNISON("unison", "Unison", "利用者が投稿した歌詞", true, "https://unison.boidu.dev"),
    BETTER_LYRICS("better", "BetterLyrics", "Apple Music の歌詞。誰かが一度聴いてキャッシュ済みの曲だけ（API キーは現在発行停止中）", true, "https://docs.betterlyrics.org"),
    LRCLIB("lrclib", "LRCLIB", "行単位。オープンなデータベース。日本語の曲名でも見つかる", false, "https://lrclib.net"),
    KUGOU("kugou", "KuGou", "単語単位（無ければ行単位）。日本語・中国語・韓国語に強い", true, "https://www.kugou.com"),
    QQ("qq", "QQ Music", "単語単位。日本語・中国語の曲に強い", true, "https://y.qq.com"),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
    }
}

/** 問い合わせに使う曲の情報 */
data class LyricsQuery(val title: String, val artist: String, val album: String?, val durationMs: Long) {
    val seconds: Long get() = durationMs / 1000

    /** 検索用に整えた曲名（feat. や「Official Video」を外す。Remix / Live などの版の違いは残す） */
    val cleanTitle: String get() = LyricsText.cleanTitle(title)
    val cleanArtist: String get() = LyricsText.cleanArtist(artist)

    /** アーティスト名の空白揺れ（「藤井 風」と「藤井風」）。日本語などで空白を詰めた形も試す */
    val artistVariants: List<String>
        get() = listOf(cleanArtist, cleanArtist.replace(" ", "")).filter { it.isNotBlank() }.distinct()
}

/** 文字列の整形（純関数、テストあり） */
object LyricsText {
    private val credits = listOf(
        Regex("""\s*[(\[（]\s*(feat|ft|featuring|with)\b[^)\]）]*[)\]）]""", RegexOption.IGNORE_CASE),
        Regex("""\s+(feat|ft|featuring)\.?\s+.*$""", RegexOption.IGNORE_CASE),
        Regex(
            """\s*[(\[]\s*(official\s*)?(music\s*)?(video|audio|visuali[sz]er|lyrics?\s*video|lyrics?|m/?v|hd|hq|4k|full\s*song)\s*[)\]]""",
            RegexOption.IGNORE_CASE,
        ),
        Regex("""\s*[(\[]\s*official\s*[)\]]""", RegexOption.IGNORE_CASE),
    )
    private val ws = Regex("""\s+""")

    /** ファイル名から取った曲名の頭の曲番号（「01-何なんw」「03. Title」「12_Title」）。「7 rings」のような曲名は消さない */
    private val trackNo = Regex("""^\s*\d{1,3}\s*[-._]\s*(?=\S)""")

    fun cleanTitle(s: String): String {
        // 全角英数（何なんｗ）→ 半角、半角カナ → 全角。取得先は半角で持っていることが多い
        var n = Normalizer.normalize(s, Normalizer.Form.NFKC).replace(trackNo, "")
        credits.forEach { n = it.replace(n, " ") }
        return n.replace(ws, " ").trim().trimEnd(',', '-', '–', '—').trim().ifBlank { Normalizer.normalize(s, Normalizer.Form.NFKC).trim() }
    }

    fun cleanArtist(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC).removeSuffix(" - Topic").replace(ws, " ").trim()
            

    private val versionWords = Regex(
        """\b(live|remix|acoustic|instrumental|inst|karaoke|demo|sped|slowed|cover)\b|ライブ|リミックス|インスト""",
        RegexOption.IGNORE_CASE,
    )

    /** ライブ版・リミックスなど、別の録音を示す印があるか */
    fun isVersioned(s: String): Boolean = versionWords.containsMatchIn(s)

    /** ASCII 以外の文字（日本語など）が曲名かアーティスト名にあれば、英語表記の別名も探す */
    fun needsAlias(q: LyricsQuery): Boolean = (q.title + q.artist).any { it.code > 0x2FF }

    /** 比較用: NFKC + 小文字 + 記号と空白を除く */
    fun key(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() }
}

enum class LyricsOutcome { FOUND, NOT_FOUND, OFFLINE }

/** 取得先ごとに見つかった歌詞（「歌詞のバージョン」の 1 行） */
data class LyricsVersion(val source: LyricsSource, val raw: String, val lyrics: Lyrics) {
    /** 中身が同じかどうかの目印（lrc.red と lrc.red v1 のように同じ歌詞が別の入口から来ることがある） */
    val signature: String = (if (lyrics.wordLevel) "w" else "l") + lyrics.lines.size + ":" +
        lyrics.lines.take(6).joinToString("|") { LyricsText.key(it.text) } + ":" + (lyrics.lines.getOrNull(1)?.timeMs?.div(200) ?: 0)

    val summary: String get() = (if (lyrics.wordLevel) "単語" else if (lyrics.synced) "行" else "時間なし") + " · ${lyrics.lines.count { it.text.isNotBlank() }}行"

    companion object {
        /** 単語単位 → 行単位 → 時間なし、同じなら取得先の優先順（純関数） */
        fun sorted(list: List<LyricsVersion>): List<LyricsVersion> =
            list.sortedWith(compareBy({ if (it.lyrics.wordLevel) 0 else if (it.lyrics.synced) 1 else 2 }, { it.source.ordinal }))
    }
}

/** @param stale 保存済みの歌詞が行単位のまま古くなっている（取得先が単語単位に更新しているかもしれない） */
data class LyricsFind(val lyrics: Lyrics?, val outcome: LyricsOutcome, val stale: Boolean = false)

object LyricsOnline {
    // lrc.red の利用条件: アプリ名を名乗る
    private const val AGENT = "GramophoneMod/0.1 (lyrics fetcher)"
    private const val TIMEOUT_MS = 6_000
    private const val MIN_LINES = 3
    private const val GRACE_MS = 1_500L
    private const val CAP_MS = 7_000L

    data class Candidate(val source: LyricsSource, val raw: String, val lyrics: Lyrics) {
        val version get() = LyricsVersion(source, raw, lyrics)
    }

    private fun attempt(s: LyricsSource, q: LyricsQuery): Candidate? {
        val raw = runCatching { fetch(s, q) }.getOrNull() ?: return null
        val l = parse(raw, s)?.copy(source = s.label) ?: return null
        return if (l.lines.count { it.text.isNotBlank() } < MIN_LINES) null else Candidate(s, raw, l)
    }

    /**
     * 全取得先へ同時に問い合わせ、集まった候補を優先順（単語単位→行単位→取得先順）で返す。
     * 日本語曲名は英語表記（別名）でも同時に探す。timeoutMs を超えた取得先は置いていく。
     */
    fun fetchAll(q: LyricsQuery, timeoutMs: Long = 12_000, onCandidate: ((Candidate) -> Unit)? = null): List<Candidate> {
        val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        try {
            val aliasFuture = pool.submit(Callable { if (LyricsText.needsAlias(q)) runCatching { appleAlias(q) }.getOrNull() else null })
            val futures = LyricsSource.entries.map { s ->
                pool.submit(Callable {
                    val direct = attempt(s, q)
                    val found = direct ?: runCatching { aliasFuture.get(4, TimeUnit.SECONDS) }.getOrNull()?.let { attempt(s, it) }
                    found?.also { c -> runCatching { onCandidate?.invoke(c) } }
                })
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            val out = ArrayList<Candidate>()
            for (f in futures) {
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0) break
                runCatching { f.get(remain, TimeUnit.MILLISECONDS) }.getOrNull()?.let { out.add(it) }
            }
            // 同じ中身の重複（lrc.red と v1 等）は署名で除く
            val seen = HashSet<String>()
            return out.filter { seen.add(it.version.signature) }
                .sortedWith(compareBy({ if (it.lyrics.wordLevel) 0 else if (it.lyrics.synced) 1 else 2 }, { it.source.ordinal }))
        } finally {
            pool.shutdownNow()
        }
    }

    /** 自動採用用。単語単位が来たら早めに切り上げ、それ以外は短めに待って一番いいものを返す */
    fun fetchBest(q: LyricsQuery): Candidate? {
        val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        try {
            val aliasFuture = pool.submit(Callable { if (LyricsText.needsAlias(q)) runCatching { appleAlias(q) }.getOrNull() else null })
            val futures = LyricsSource.entries.map { s ->
                pool.submit(Callable {
                    attempt(s, q) ?: runCatching { aliasFuture.get(4, TimeUnit.SECONDS) }.getOrNull()?.let { attempt(s, it) }
                })
            }
            val got = ArrayList<Candidate>()
            val start = System.currentTimeMillis()
            var firstAt = -1L
            val pending = futures.toMutableList()
            while (pending.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val deadline = minOf(start + CAP_MS, if (firstAt >= 0) firstAt + GRACE_MS else Long.MAX_VALUE)
                if (now >= deadline) break
                var progressed = false
                val it = pending.iterator()
                while (it.hasNext()) {
                    val f = it.next()
                    if (f.isDone) {
                        it.remove(); progressed = true
                        runCatching { f.get() }.getOrNull()?.let { c ->
                            got.add(c)
                            if (firstAt < 0) firstAt = System.currentTimeMillis()
                        }
                    }
                }
                if (got.any { c -> c.lyrics.wordLevel }) break
                if (!progressed) Thread.sleep(50)
            }
            return got.minWithOrNull(compareBy({ c: Candidate -> if (c.lyrics.wordLevel) 0 else if (c.lyrics.synced) 1 else 2 }, { c: Candidate -> c.source.ordinal }))
        } finally {
            pool.shutdownNow()
        }
    }

    /** 取得先の生の返事（TTML / LRC / LyricsPlus の JSON）を歌詞にする */
    fun parse(raw: String, s: LyricsSource?): Lyrics? {
        val body = raw.trim().removePrefix("\uFEFF")
        if (body.isEmpty()) return null
        if (s == LyricsSource.LYRICS_PLUS || body.startsWith("{\"lplus\"")) {
            return LyricsPlusJson.parse(body.removePrefix("{\"lplus\":").removeSuffix("}"))
        }
        return parseAny(body)?.takeIf { it.lines.any { l -> l.text.isNotBlank() } }
    }

    fun parseAny(raw: String): Lyrics? {
        val text = raw.removePrefix("\uFEFF")
        val trimmed = text.trimStart()
        if (trimmed.startsWith("<") && trimmed.contains("<tt", ignoreCase = true)) {
            TtmlParser.parse(text)?.let { return it }
        }
        return LrcParser.parse(text)
    }

    internal fun fetch(s: LyricsSource, q: LyricsQuery): String? = when (s) {
        LyricsSource.LRC_RED -> lrcRed(q)
        LyricsSource.BINI -> bini(q)
        LyricsSource.LYRICS_PLUS -> lyricsPlus(q)
        LyricsSource.UNISON -> unison(q)
        LyricsSource.BETTER_LYRICS -> better(q)
        LyricsSource.LRCLIB -> lrclib(q)
        LyricsSource.KUGOU -> kugou(q)
        LyricsSource.QQ -> qq(q)
    }

    /**
     * lrc.red: 検索で ISRC を引き、その TTML を取る。曲名・版・アーティスト・長さ（±3 秒）が合うものだけ。
     * 同じ曲でも ISRC（シングル / アルバム収録など）ごとに行単位と単語単位が分かれていることがあるので、
     * 合う候補の上から 3 つまで曲の情報（sync）を見て、単語単位のものを優先する
     */
    private fun lrcRed(q: LyricsQuery): String? {
        val body = get("https://lrc.red/search.json?q=" + enc("${q.cleanTitle} ${q.cleanArtist}".trim())) ?: return null
        val hits = JSONObject(body).optJSONArray("hits") ?: return null
        val isrcs = candidatesByTitle(hits, q, titleKey = "title", artistKey = "artist", durationKey = "duration", tolerance = 3.0)
            .mapNotNull { it.optString("isrc").uppercase(Locale.ROOT).takeIf { i -> i.matches(Regex("[A-Z]{2}[A-Z0-9]{3}\\d{7}")) } }
            .distinct()
        if (isrcs.isEmpty()) return null
        if (isrcs.size == 1) return get("https://lrc.red/s/${isrcs[0]}.ttml")
        for (isrc in isrcs.take(3)) {
            val sync = get("https://lrc.red/s/$isrc.json")?.let { runCatching { JSONObject(it).optString("sync") }.getOrNull() }
            if (sync == "word" || sync == "syllable") return get("https://lrc.red/s/$isrc.ttml")
        }
        return get("https://lrc.red/s/${isrcs[0]}.ttml")
    }

    private fun bini(q: LyricsQuery): String? {
        // アルバム名を付けると、同名の別アーティストのシングルだけに絞られることがある（きらり → Nordex）。
        // アルバム付きで合うものがなければ、アルバムなしでもう一度探す
        val hit = sequenceOf(q.album, null).distinct().firstNotNullOfOrNull { album ->
            val url = "https://lrc.red/api/v1?track=" + enc(q.cleanTitle) + "&artist=" + enc(q.cleanArtist) +
                (album?.let { "&album=" + enc(it) } ?: "") + (if (q.seconds > 0) "&duration=${q.seconds}" else "")
            val arr = get(url)?.let { JSONObject(it).optJSONArray("results") }
            // 1 件目をそのまま使うと、リミックスやライブ版（別の録音）の歌詞を拾うことがある（きらり → Knopha Remix）。
            // 曲名・版・長さが合うものに絞り、単語単位 > 行単位 > 時間なし の順で選ぶ
            arr?.let { LyricsPick.bini(it, q) }?.takeIf { it.optString("timing_type") != "none" }
        } ?: return null
        val doc = hit.optString("lyricsUrl").takeIf { it.startsWith("https://") } ?: return null
        return get(doc)
    }

    /**
     * 2026-11-14 時点で応答したミラーは binimum だけ（prjktla.my.id = 502、atomix.one = 応答なし、
     * workers.dev = 1042、vercel の 2 つ = 停止）。死んだミラーを待つと全体が遅くなるので入れない。
     */
    private val lyricsPlusMirrors = listOf("https://lyricsplus.binimum.org")

    private fun lyricsPlus(q: LyricsQuery): String? {
        // アルバム名を付けると見つからないことがある（bad guy + アルバム名 → 404）。付けて → 外して、の順
        for (host in lyricsPlusMirrors) for (album in albumVariants(q)) {
            val url = "$host/v2/lyrics/get?title=" + enc(q.cleanTitle) + "&artist=" + enc(q.cleanArtist) +
                (if (q.seconds > 0) "&duration=${q.seconds}" else "") + (album?.let { "&album=" + enc(it) } ?: "")
            val body = get(url) ?: continue
            if (body.contains("\"lyrics\"")) return "{\"lplus\":$body}"
        }
        return null
    }

    private fun unison(q: LyricsQuery): String? {
        for (artist in q.artistVariants) for (album in albumVariants(q)) {
            val url = "https://unison.boidu.dev/lyrics?song=" + enc(q.cleanTitle) + "&artist=" + enc(artist) +
                (album?.let { "&album=" + enc(it) } ?: "") + (if (q.seconds > 0) "&duration=${q.seconds}" else "")
            val body = get(url) ?: continue
            val o = JSONObject(body)
            if (!o.optBoolean("success")) continue
            val d = o.optJSONObject("data") ?: continue
            val text = d.optString("lyrics").takeIf { it.isNotBlank() } ?: continue
            return text
        }
        return null
    }

    private fun better(q: LyricsQuery): String? {
        val url = "https://api.betterlyrics.org/getLyrics?s=" + enc(q.cleanTitle) + "&a=" + enc(q.cleanArtist) +
            (if (q.seconds > 0) "&d=${q.seconds}" else "") + (q.album?.let { "&al=" + enc(it) } ?: "")
        val body = get(url) ?: return null
        return unwrapJson(body)
    }

    /** LRCLIB: 完全一致 → 曲名 + アーティストの検索 → 自由検索（日本語の曲名はこれで見つかることが多い） */
    private fun lrclib(q: LyricsQuery): String? {
        for (artist in q.artistVariants) {
            val exact = get(
                "https://lrclib.net/api/get?track_name=" + enc(q.cleanTitle) + "&artist_name=" + enc(artist) +
                    (if (q.seconds > 0) "&duration=${q.seconds}" else ""),
            )
            exact?.let { JSONObject(it).optString("syncedLyrics").takeIf { s -> s.isNotBlank() && s != "null" } }?.let { return it }
        }
        val searches = buildList {
            q.artistVariants.forEach { add("track_name=" + enc(q.cleanTitle) + "&artist_name=" + enc(it)) }
            q.artistVariants.forEach { add("q=" + enc("${q.cleanTitle} $it")) }
        }
        for (s in searches) {
            val body = get("https://lrclib.net/api/search?$s") ?: continue
            val arr = runCatching { JSONArray(body) }.getOrNull() ?: continue
            val hit = pickByTitle(arr, q, "trackName", "artistName", "duration", tolerance = 8.0, requireKey = "syncedLyrics")
            hit?.optString("syncedLyrics")?.takeIf { it.isNotBlank() && it != "null" }?.let { return it }
        }
        return null
    }

    /** KuGou: 曲を検索して hash → 歌詞の候補 → ダウンロード（base64 の LRC）。クレジット行は落とす */
    private fun kugou(q: LyricsQuery): String? {
        val keyword = "${stripParen(q.cleanTitle)} - ${stripParen(q.cleanArtist)}"
        val hashes = get(
            "https://mobileservice.kugou.com/api/v3/search/song?version=9108&plat=0&pagesize=8&showtype=0&keyword=" + enc(keyword),
        )?.let { body ->
            val info = JSONObject(body).optJSONObject("data")?.optJSONArray("info") ?: return@let emptyList()
            (0 until info.length()).mapNotNull { info.optJSONObject(it) }
                .filter { q.seconds <= 0 || abs(it.optInt("duration", -1) - q.seconds) <= 8 }
                .sortedBy { abs(it.optInt("duration", -1) - q.seconds) }
                .mapNotNull { it.optString("hash").takeIf { h -> h.isNotBlank() } }
        }.orEmpty()
        val candidate = hashes.firstNotNullOfOrNull { h ->
            kugouCandidates("hash=" + enc(h))?.firstOrNull()
        } ?: kugouCandidates("keyword=" + enc(keyword) + (if (q.seconds > 0) "&duration=${q.seconds * 1000}" else ""))?.firstOrNull()
        ?: return null
        // 3.1: まず単語単位（KRC）。無い / 戻せないときは今までどおり行単位（LRC）
        get(
            "https://lyrics.kugou.com/download?fmt=krc&charset=utf8&client=pc&ver=1&id=" + enc(candidate.first) +
                "&accesskey=" + enc(candidate.second),
        )?.let { krcBody ->
            val content = runCatching { JSONObject(krcBody).optString("content") }.getOrNull().orEmpty()
            WordLyricsCodec.decryptKrc(content)
                ?.let { WordLyricsCodec.clean(WordLyricsCodec.parseKrc(it)) }
                ?.let { WordLyricsCodec.toTtml(it) }
                ?.let { return it }
        }
        val body = get(
            "https://lyrics.kugou.com/download?fmt=lrc&charset=utf8&client=pc&ver=1&id=" + enc(candidate.first) +
                "&accesskey=" + enc(candidate.second),
        ) ?: return null
        val content = JSONObject(body).optString("content").takeIf { it.isNotBlank() } ?: return null
        val lrc = runCatching { String(Base64.getDecoder().decode(content), Charsets.UTF_8) }.getOrNull() ?: return null
        return KuGouText.stripCredits(lrc).takeUnless { KuGouText.isInstrumentalNotice(it) || it.isBlank() }
    }

    /**
     * QQ Music（3.1）: 曲を検索 → 曲名・アーティスト・長さ（±3 秒）が合う曲の QRC（単語単位）を取る。
     * QRC は QQ 独自の 3DES で暗号化されているので [WordLyricsCodec.decryptQrc] で戻して TTML にする。
     * 曲名やアーティスト名に「(Yesterday)」「(OFFICIAL HIGE DANDISM)」のような括弧が付くので、括弧を外しても比べる
     */
    private fun qq(q: LyricsQuery): String? {
        val referer = mapOf("Referer" to "https://y.qq.com/")
        val keyword = "${stripParen(q.cleanTitle)} ${stripParen(q.cleanArtist)}".trim()
        val body = get(
            "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?format=json&p=1&n=10&w=" + enc(keyword), referer,
        ) ?: return null
        val list = runCatching { JSONObject(body).getJSONObject("data").getJSONObject("song").getJSONArray("list") }.getOrNull()
            ?: return null
        val wantLive = LyricsText.isVersioned(q.title)
        val ids = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .filter { o ->
                val title = o.optString("songname")
                val artist = o.optJSONArray("singer")?.optJSONObject(0)?.optString("name").orEmpty()
                val sec = o.optInt("interval", -1).takeIf { it > 0 }?.toDouble()
                LyricsText.isVersioned(title) == wantLive &&
                    (LyricsPick.matches(title, artist, sec, q, 3.0) || LyricsPick.matches(stripParen(title), stripParen(artist), sec, q, 3.0))
            }
            .sortedBy { abs(it.optInt("interval", 0) - q.seconds) }
            .mapNotNull { it.optLong("songid", 0L).takeIf { id -> id > 0 } }
            .take(2)
        for (id in ids) {
            val res = get(
                "https://c.y.qq.com/qqmusic/fcgi-bin/lyric_download.fcg?version=15&miniversion=82&lrctype=4&musicid=$id", referer,
            ) ?: continue
            val hex = Regex("""<content[^>]*>\s*(?:<!\[CDATA\[)?\s*([0-9A-Fa-f]{16,})""").find(res)?.groupValues?.get(1) ?: continue
            val xml = WordLyricsCodec.decryptQrc(hex) ?: continue
            WordLyricsCodec.toTtml(WordLyricsCodec.clean(WordLyricsCodec.parseQrc(xml)))?.let { return it }
        }
        return null
    }

    private fun kugouCandidates(query: String): List<Pair<String, String>>? {
        val body = get("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&$query") ?: return null
        val arr = JSONObject(body).optJSONArray("candidates") ?: return null
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .mapNotNull { o -> o.optString("id").takeIf { it.isNotBlank() }?.let { it to o.optString("accesskey") } }
    }

    /**
     * iTunes Search API（Apple 公式・キー不要）で、米国カタログでの曲名とアーティスト名を引く。
     * 長さが ±3 秒以内で、ライブ版などの印が元の曲名と食い違わないものだけ採用する。
     */
    internal fun appleAlias(q: LyricsQuery): LyricsQuery? {
        val body = get(
            "https://itunes.apple.com/search?entity=song&limit=10&country=us&term=" + enc("${q.cleanTitle} ${q.cleanArtist}".trim()),
        ) ?: return null
        val arr = JSONObject(body).optJSONArray("results") ?: return null
        val wantLive = LyricsText.isVersioned(q.title)
        val hit = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { o ->
                val ms = o.optLong("trackTimeMillis", -1L)
                (q.durationMs <= 0 || (ms > 0 && abs(ms - q.durationMs) <= 3_000)) &&
                    LyricsText.isVersioned(o.optString("trackName")) == wantLive
            }
            .minByOrNull { abs(it.optLong("trackTimeMillis") - q.durationMs) } ?: return null
        val title = hit.optString("trackName").takeIf { it.isNotBlank() } ?: return null
        val artist = hit.optString("artistName").ifBlank { q.artist }
        if (LyricsText.key(title) == LyricsText.key(q.cleanTitle) && LyricsText.key(artist) == LyricsText.key(q.cleanArtist)) return null
        return LyricsQuery(title, artist, hit.optString("collectionName").ifBlank { null }, q.durationMs)
    }

    // ------------------------------------------------------------ 共通

    /** 検索結果から、曲名が一致し（版の違いも一致）、アーティストが重なり、長さが近いものを選ぶ */
    private fun pickByTitle(
        arr: JSONArray, q: LyricsQuery, titleKey: String, artistKey: String, durationKey: String,
        tolerance: Double, requireKey: String? = null,
    ): JSONObject? {
        val hits = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { o ->
            (requireKey == null || o.optString(requireKey).let { it.isNotBlank() && it != "null" }) &&
                LyricsPick.matches(
                    o.optString(titleKey), o.optString(artistKey),
                    if (o.has(durationKey)) o.optDouble(durationKey) else null, q, tolerance,
                )
        }
        return hits.minByOrNull { abs(it.optDouble(durationKey, q.seconds.toDouble()) - q.seconds) }
    }

    /** [pickByTitle] と同じ条件で合うものを、長さが近い順に全部 */
    private fun candidatesByTitle(arr: JSONArray, q: LyricsQuery, titleKey: String, artistKey: String, durationKey: String, tolerance: Double): List<JSONObject> =
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { o ->
                LyricsPick.matches(o.optString(titleKey), o.optString(artistKey), if (o.has(durationKey)) o.optDouble(durationKey) else null, q, tolerance)
            }
            .sortedBy { abs(it.optDouble(durationKey, q.seconds.toDouble()) - q.seconds) }

    private fun stripParen(s: String) = s.replace(Regex("""[(（].*?[)）]"""), "").trim().ifBlank { s }

    /** JSON で包まれて返ってくる取得先の中身を取り出す（ttml / lyrics / lrc などのキー） */
    private fun unwrapJson(body: String): String? {
        val t = body.trim()
        if (!t.startsWith("{")) return t
        val o = runCatching { JSONObject(t) }.getOrNull() ?: return null
        for (k in listOf("ttml", "ttmlContent", "lyrics", "lrc", "syncedLyrics", "content")) {
            o.optString(k).takeIf { it.isNotBlank() && it != "null" }?.let { return it }
        }
        return null
    }

    /** アルバム名あり → なし（アルバム名が無ければ「なし」の 1 回だけ） */
    private fun albumVariants(q: LyricsQuery): List<String?> = listOfNotNull(q.album?.takeIf { it.isNotBlank() }) + listOf(null)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** GET。2xx の本文だけ返し、それ以外は null（失敗は全部 null にして次の取得先へ） */
    internal fun get(url: String, headers: Map<String, String> = emptyMap()): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 2_500
            c.readTimeout = TIMEOUT_MS
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", AGENT)
            c.setRequestProperty("Accept", "application/json, text/plain, application/ttml+xml, */*")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val code = c.responseCode
            if (code in 200..299) c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } else null
        } finally {
            c.disconnect()
        }
    } catch (_: Exception) {
        null
    }

    // ------------------------------------------------------------ キャッシュ

}

/** KuGou の歌詞の後処理（純関数） */
object KuGouText {
    private val stamped = Regex("""\[\d{2}:\d{2}\.\d{2,3}].*""")
    private val stamp = Regex("""\[\d{2}:\d{2}\.\d{2,3}]""")
    private val credit = Regex(""".+][^\[]+[:：].+""")
    private val instrumental = Regex("""纯音乐.*欣赏""")

    /** 先頭と末尾の「作詞：…」「作曲：…」のようなクレジット行を落とす */
    fun stripCredits(lrc: String): String {
        val lines = lrc.lineSequence().filter { stamped.matches(it.trim()) }.map { it.trim() }.toList()
        if (lines.isEmpty()) return ""
        val headLimit = minOf(30, lines.lastIndex)
        val headCut = (headLimit downTo 0).firstOrNull { credit.matches(lines[it]) }?.let { it + 1 } ?: 0
        val body = lines.drop(headCut)
        if (body.isEmpty()) return ""
        val tailLimit = minOf(30, body.lastIndex)
        val tailCut = (0..tailLimit).firstOrNull { credit.matches(body[body.lastIndex - it]) }?.let { it + 1 } ?: 0
        return body.dropLast(tailCut).joinToString("\n")
    }

    fun isInstrumentalNotice(lrc: String): Boolean {
        val lines = lrc.lineSequence().map { it.replace(stamp, "").trim() }.filter { it.isNotEmpty() }.toList()
        return lines.isNotEmpty() && lines.all { instrumental.containsMatchIn(it) }
    }
}

/** LyricsPlus の JSON（行ごとの time / duration / text と、音節ごとの syllabus）を Sonata の歌詞にする */
object LyricsPlusJson {
    fun parse(json: String): Lyrics? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val arr = o.optJSONArray("lyrics") ?: return null
        var anyWords = false
        val lines = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { l ->
            val start = l.optLong("time", -1L).takeIf { it >= 0 } ?: return@mapNotNull null
            val dur = l.optLong("duration", 0L)
            val syl = l.optJSONArray("syllabus")
            if (syl != null && syl.length() > 0) {
                val sb = StringBuilder()
                val words = ArrayList<LyricWord>()
                for (i in 0 until syl.length()) {
                    val s = syl.optJSONObject(i) ?: continue
                    val text = s.optString("text")
                    if (text.isEmpty()) continue
                    val t = s.optLong("time", start)
                    val d = s.optLong("duration", 0L)
                    val from = sb.length
                    sb.append(text)
                    words.add(LyricWord(t, t + d, text, from, sb.length))
                }
                if (words.isEmpty()) return@mapNotNull null
                anyWords = true
                // 空白だけの音節が末尾に付くことがあるので、行の文字列は右端だけ詰める
                val text = sb.toString().trimEnd()
                LyricLine(minOf(start, words.first().startMs), text, if (dur > 0) start + dur else words.last().endMs, words)
            } else {
                val text = l.optString("text").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                LyricLine(start, text, if (dur > 0) start + dur else -1L)
            }
        }.sortedBy { it.timeMs }
        if (lines.isEmpty()) return null
        return Lyrics(lines, synced = true, wordLevel = anyWords, source = "LyricsPlus")
    }
}

/** 検索結果の選び方（テストあり） */
object LyricsPick {
    private fun timingRank(t: String): Int = when (t.lowercase(Locale.ROOT)) {
        "word", "syllable" -> 0
        "line" -> 1
        else -> 2
    }

    fun titleMatches(hitTitle: String, q: LyricsQuery): Boolean =
        LyricsText.key(LyricsText.cleanTitle(hitTitle)) == LyricsText.key(q.cleanTitle) &&
            LyricsText.isVersioned(hitTitle) == LyricsText.isVersioned(q.title)

    fun artistMatches(hitArtist: String, q: LyricsQuery): Boolean {
        val wantArtist = LyricsText.key(q.cleanArtist)
        val a = LyricsText.key(hitArtist)
        return wantArtist.isEmpty() || a.isEmpty() || a.contains(wantArtist) || wantArtist.contains(a)
    }

    fun durationWithin(hitSeconds: Double?, q: LyricsQuery, tolerance: Double): Boolean =
        q.durationMs <= 0 || hitSeconds == null || abs(hitSeconds - q.durationMs / 1000.0) <= tolerance

    fun matches(hitTitle: String, hitArtist: String, hitSeconds: Double?, q: LyricsQuery, tolerance: Double): Boolean =
        titleMatches(hitTitle, q) && artistMatches(hitArtist, q) && durationWithin(hitSeconds, q, tolerance)

    /**
     * BiniLyrics（lrc.red）は、アーティスト名が中国語表記のことがある（藤井 風 → 藤井风）。
     * アーティスト名が一致しなくても、曲名・版が一致して長さが ±1 秒なら候補に入れる（一致するほうを優先）
     */
    fun bini(arr: JSONArray, q: LyricsQuery): JSONObject? =
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { o ->
                val sec = if (o.has("duration")) o.optDouble("duration") else null
                titleMatches(o.optString("track_name"), q) &&
                    (
                        (artistMatches(o.optString("artist_name"), q) && durationWithin(sec, q, 3.0)) ||
                            (q.durationMs > 0 && sec != null && durationWithin(sec, q, 1.0))
                        )
            }
            .sortedWith(
                compareBy(
                    { timingRank(it.optString("timing_type")) },
                    { if (artistMatches(it.optString("artist_name"), q)) 0 else 1 },
                    { abs(it.optDouble("duration", 0.0) - q.durationMs / 1000.0) },
                ),
            )
            .firstOrNull()
}
