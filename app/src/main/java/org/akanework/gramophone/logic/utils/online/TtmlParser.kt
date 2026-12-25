/*
 *     Gramophone mod: online lyrics fetching, ported from LrcFetcher.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.logic.utils.online

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs

/**
 * TTML パーサ (Apple Music / カラオケ系の word-by-word 歌詞用)。
 *
 * - <p> を行、<span> を単語として読む
 * - 時刻は hh:mm:ss.mmm / mm:ss.mmm / ss.mmm / hh:mm:ss:ff(フレーム) に対応
 * - ttm:role="x-translation" / "x-transliteration" の要素は辞書として扱い、本文から除外
 * - 単語の文字範囲 (startChar/endChar) を line.text 基準で持つので、UI 側で部分着色できる
 *
 * 参考仕様: W3C TTML1 (https://www.w3.org/TR/ttml1/)
 */
object TtmlParser {
    private const val DEFAULT_FRAME_RATE = 30.0

    fun parse(raw: String): Lyrics? {
        val xml = raw.removePrefix("\uFEFF").trim()
        if (!xml.startsWith("<")) return null
        val doc = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isExpandEntityReferences = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (_: Exception) {
            return null
        }

        val root = doc.documentElement ?: return null
        val frameRate = attrLocal(root, "frameRate")?.toDoubleOrNull()?.takeIf { it > 0 } ?: DEFAULT_FRAME_RATE
        val nodeList = runCatching { root.getElementsByTagNameNS("*", "p") }.getOrNull()
        val paragraphs = if (nodeList != null && nodeList.length > 0) {
            (0 until nodeList.length).mapNotNull { nodeList.item(it) as? Element }
        } else {
            val fallback = root.getElementsByTagName("p")
            (0 until fallback.length).mapNotNull { fallback.item(it) as? Element }
        }

        // デュエット: 歌い手（ttm:agent）。head に並んだ順（無ければ本文に出てきた順）で、
        // 1 人目を左、2 人目を右にする。「全員」（type="group"）や 3 人目以降は左
        val agentTypes = LinkedHashMap<String, String>()
        runCatching {
            val ag = root.getElementsByTagNameNS("*", "agent")
            for (i in 0 until ag.length) {
                val e = ag.item(i) as? Element ?: continue
                val id = e.getAttribute("xml:id").ifBlank { attrLocal(e, "id").orEmpty() }
                if (id.isNotBlank()) agentTypes[id] = attrLocal(e, "type").orEmpty()
            }
        }
        val personOrder = ArrayList(agentTypes.filterValues { it != "group" }.keys)
        fun voiceOf(p: Element): Int {
            var n: Node? = p
            var agent: String? = null
            while (n is Element && agent == null) {
                agent = attrLocal(n, "agent")?.takeIf { it.isNotBlank() }
                n = n.parentNode
            }
            val a = agent ?: return 0
            if (agentTypes[a] == "group") return 0
            if (a !in personOrder) personOrder.add(a)
            return if (personOrder.indexOf(a) == 1) 1 else 0
        }

        val lines = ArrayList<LyricLine>()
        for (p in paragraphs) {
            if (hasSkippedRole(p)) continue
            val built = readLine(p, frameRate) ?: continue
            val begin = timeAttr(p, "begin", frameRate)
                ?: built.words.firstOrNull()?.startMs
                ?: continue
            val end = timeAttr(p, "end", frameRate)
                ?: timeAttr(p, "dur", frameRate)?.let { begin + it }
                ?: -1L
            lines.add(LyricLine(begin, built.text, end, built.words, voice = voiceOf(p)))
        }
        if (lines.isEmpty()) return null
        lines.sortBy { it.timeMs }

        // end が無い行は次の行の開始 (最後は +5秒) で埋める
        for (i in lines.indices) {
            val end = lines[i].endMs
            if (end <= lines[i].timeMs) {
                lines[i] = lines[i].copy(endMs = lines.getOrNull(i + 1)?.timeMs ?: (lines[i].timeMs + 5000L))
            }
        }
        // 単語の end も同様に補完
        val fixed = lines.map { line ->
            if (line.words.isEmpty()) line
            else line.copy(words = line.words.mapIndexed { i, w ->
                if (w.endMs > w.startMs) w
                else w.copy(endMs = line.words.getOrNull(i + 1)?.startMs ?: line.endMs)
            })
        }
        val wordLevel = fixed.any { it.words.isNotEmpty() }
        return Lyrics(fixed, synced = true, wordLevel = wordLevel, source = "ttml")
    }

    private data class BuiltLine(val text: String, val words: List<LyricWord>)

    private fun readLine(p: Element, frameRate: Double): BuiltLine? {
        val sb = StringBuilder()
        val words = ArrayList<LyricWord>()

        fun walk(n: Node) {
            when (n.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    val v = n.nodeValue ?: return
                    for (ch in v) sb.append(if (ch == '\n' || ch == '\r' || ch == '\t') ' ' else ch)
                }
                Node.ELEMENT_NODE -> {
                    val el = n as Element
                    val name = el.localName ?: el.nodeName.substringAfter(':')
                    when {
                        name == "br" -> sb.append('\n')
                        name == "span" -> {
                            if (hasSkippedRole(el)) return
                            val start = sb.length
                            val begin = timeAttr(el, "begin", frameRate)
                                ?: timeAttr(el, "end", frameRate)?.let { -1L }
                            val end = timeAttr(el, "end", frameRate)
                                ?: timeAttr(el, "dur", frameRate)?.let { d -> begin?.takeIf { it >= 0 }?.plus(d) }
                            val hasNestedSpan = hasSpanDescendant(el)
                            var c = el.firstChild
                            while (c != null) { walk(c); c = c.nextSibling }
                            val stop = sb.length
                            if (!hasNestedSpan && begin != null && begin >= 0 && stop > start) {
                                val t = sb.substring(start, stop)
                                if (t.isNotBlank()) {
                                    words.add(LyricWord(begin, end ?: -1L, t, start, stop))
                                }
                            }
                        }
                        else -> {
                            var c = el.firstChild
                            while (c != null) { walk(c); c = c.nextSibling }
                        }
                    }
                }
            }
        }

        var child = p.firstChild
        while (child != null) { walk(child); child = child.nextSibling }

        val rawText = sb.toString()
        val lead = rawText.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) rawText.length else it }
        val trail = rawText.indexOfLast { !it.isWhitespace() } + 1
        if (trail <= lead) return null
        val text = rawText.substring(lead, trail)
        val shifted = words.mapNotNull { w ->
            val s = (w.startChar - lead).coerceIn(0, text.length)
            val e = (w.endChar - lead).coerceIn(0, text.length)
            if (e <= s) null else w.copy(startChar = s, endChar = e)
        }
        return BuiltLine(text, shifted)
    }

    private fun hasSpanDescendant(el: Element): Boolean {
        val list = el.getElementsByTagNameNS("*", "span")
        if (list.length > 0) return true
        val fallback = el.getElementsByTagName("span")
        return fallback.length > 0
    }

    private fun hasSkippedRole(el: Element): Boolean {
        var n: Node? = el
        while (n is Element) {
            val role = attrLocal(n, "role")
            if (role != null && (role.startsWith("x-translation") || role.startsWith("x-transliteration"))) return true
            n = n.parentNode
        }
        return false
    }

    private fun attrLocal(el: Element, name: String): String? {
        val attrs = el.attributes
        for (i in 0 until attrs.length) {
            val a = attrs.item(i) ?: continue
            if (a.localName == name || a.nodeName == name || a.nodeName.endsWith(":$name")) {
                return a.nodeValue
            }
        }
        return null
    }

    private fun timeAttr(el: Element, name: String, frameRate: Double): Long? =
        parseTime(attrLocal(el, name), frameRate)

    /** TTML の時刻表現をミリ秒へ。不正なら null */
    fun parseTime(raw: String?, frameRate: Double = DEFAULT_FRAME_RATE): Long? {
        val s = raw?.trim()?.replace(',', '.') ?: return null
        if (s.isEmpty()) return null
        // TTML offset-time (10s / 250ms / 2m / 1h)
        if (!s.contains(':')) {
            val v = when {
                s.endsWith("ms") -> s.dropLast(2).toDoubleOrNull()
                s.endsWith("s") -> s.dropLast(1).toDoubleOrNull()?.times(1000.0)
                s.endsWith("m") -> s.dropLast(1).toDoubleOrNull()?.times(60_000.0)
                s.endsWith("h") -> s.dropLast(1).toDoubleOrNull()?.times(3_600_000.0)
                else -> null
            }
            if (v != null) return v.toLong()
        }
        val parts = s.split(':')
        return try {
            when (parts.size) {
                1 -> secondsToMs(parts[0])
                2 -> parts[0].toDouble().toLong() * 60_000L + (secondsToMs(parts[1]) ?: return null)
                3 -> parts[0].toDouble().toLong() * 3_600_000L +
                    parts[1].toDouble().toLong() * 60_000L +
                    (secondsToMs(parts[2]) ?: return null)
                4 -> {
                    val frames = parts[3].toDouble()
                    parts[0].toDouble().toLong() * 3_600_000L +
                        parts[1].toDouble().toLong() * 60_000L +
                        parts[2].toDouble().toLong() * 1000L +
                        (frames / frameRate * 1000.0).toLong()
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun secondsToMs(s: String): Long? {
        val d = s.toDoubleOrNull() ?: return null
        return (d * 1000.0).toLong()
    }
}
