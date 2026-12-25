/*
 *     Gramophone mod: online lyrics fetching, ported from LrcFetcher.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.logic.utils.online

/** 1行の歌詞。wordLevel のときは words に単語ごとのタイミングが入る */
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val endMs: Long = -1L,
    val words: List<LyricWord> = emptyList(),
    /** 歌い手。0 = 1 人目（左）、1 = 2 人目（デュエットで右に寄せる）。TTML の ttm:agent から */
    val voice: Int = 0,
)

/** TTML の word-by-word。startChar/endChar は line.text 内の範囲 */
data class LyricWord(
    val startMs: Long,
    val endMs: Long = -1L,
    val text: String,
    val startChar: Int = 0,
    val endChar: Int = 0,
)

data class Lyrics(
    val lines: List<LyricLine>,
    val synced: Boolean,
    val wordLevel: Boolean = false,
    val source: String? = null,
)

/** 行の終わり（行の end が無ければ次の行の始まり）。時間の無い歌詞は -1 */
fun Lyrics.endOf(line: LyricLine): Long {
    if (!synced) return -1L
    if (line.endMs > line.timeMs) return line.endMs
    val i = lines.indexOf(line)
    return lines.getOrNull(i + 1)?.timeMs?.takeIf { it > line.timeMs } ?: (line.timeMs + 5_000L)
}

object LrcParser {
    private val tag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]""")
    private val offsetRe = Regex("""^\[offset:\s*(-?\d+)\s*\]""", RegexOption.IGNORE_CASE)

    fun parse(raw: String): Lyrics? {
        var offset = 0L
        val timed = ArrayList<LyricLine>()
        val plain = ArrayList<LyricLine>()
        for (lineRaw in raw.removePrefix("\uFEFF").lineSequence()) {
            val line = lineRaw.trim()
            if (line.isEmpty()) continue
            val off = offsetRe.find(line)
            if (off != null) {
                offset = off.groupValues[1].toLong()
                continue
            }
            val matches = tag.findAll(line).toList()
            if (matches.isNotEmpty() && matches.first().range.first == 0) {
                val body = tag.replace(line, "").trim()
                for (m in matches) {
                    val min = m.groupValues[1].toLong()
                    val sec = m.groupValues[2].toLong()
                    val f = m.groupValues[3]
                    val frac = when (f.length) {
                        0 -> 0L
                        1 -> f.toLong() * 100
                        2 -> f.toLong() * 10
                        else -> f.take(3).toLong()
                    }
                    timed.add(LyricLine(min * 60_000 + sec * 1000 + frac, body))
                }
            } else if (!line.startsWith("[")) {
                plain.add(LyricLine(-1, line))
            }
        }
        return when {
            timed.isNotEmpty() -> Lyrics(
                timed.map { it.copy(timeMs = (it.timeMs - offset).coerceAtLeast(0)) }.sortedBy { it.timeMs },
                synced = true,
                source = "lrc",
            )
            plain.isNotEmpty() -> Lyrics(plain, synced = false, source = "txt")
            else -> null
        }
    }

    /** positionMs 以下で最後の行のindex。まだ最初の行より前なら -1 */
    fun currentIndex(lines: List<LyricLine>, positionMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else hi = mid - 1
        }
        return ans
    }
}
