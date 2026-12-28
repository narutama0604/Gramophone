/*
 *     Gramophone mod: online lyrics fetching, ported from LrcFetcher.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.logic.utils.online

/** Lyrics を .lrc テキストにする。単語単位は enhanced LRC の <mm:ss.xx> タグで残す */
object LrcWriter {
    private fun stamp(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        val m = t / 60_000
        val s = (t % 60_000) / 1000
        val cs = (t % 1000) / 10
        return "%02d:%02d.%02d".format(m, s, cs)
    }

    fun write(lyrics: Lyrics, title: String, artist: String, album: String?, sourceLabel: String?): String {
        val sb = StringBuilder()
        if (title.isNotBlank()) sb.append("[ti:").append(title).append("]\n")
        if (artist.isNotBlank()) sb.append("[ar:").append(artist).append("]\n")
        if (!album.isNullOrBlank()) sb.append("[al:").append(album).append("]\n")
        if (!sourceLabel.isNullOrBlank()) sb.append("[re:").append(sourceLabel).append(" via Gramophone mod]\n")
        for (line in lyrics.lines) {
            if (!lyrics.synced || line.timeMs < 0) {
                sb.append(line.text).append('\n')
                continue
            }
            sb.append('[').append(stamp(line.timeMs)).append(']')
            if (line.words.isNotEmpty()) {
                for (w in line.words) {
                    sb.append('<').append(stamp(w.startMs)).append('>').append(w.text)
                }
            } else {
                sb.append(line.text)
            }
            sb.append('\n')
        }
        return sb.toString()
    }
}
