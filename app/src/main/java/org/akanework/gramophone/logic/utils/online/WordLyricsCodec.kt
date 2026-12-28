/*
 *     Gramophone mod: online lyrics fetching, ported from LrcFetcher.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.logic.utils.online

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Inflater

/**
 * KuGou（KRC）と QQ Music（QRC）の単語単位の歌詞を、Gramophone が読める TTML に直す（3.1）。
 *
 * - KRC: base64 → 先頭 4 バイト（"krc1"）を飛ばし、16 バイトの鍵で XOR → zlib を戻す。
 *   行は `[行の開始,長さ]<行頭からのずれ,長さ,0>文字…`
 * - QRC: 16 進 → QQ 独自の 3DES（標準の DES と S-box が一部違う）で戻す → zlib を戻す → XML の LyricContent。
 *   行は `[行の開始,長さ]文字(開始,長さ)文字(開始,長さ)…`（単語の時刻は曲の頭から）
 *
 * どちらも結果は `<tt><body><div><p><span>` の TTML 文字列にして、既存の [TtmlParser] に読ませる。
 */
object WordLyricsCodec {
    private val KRC_KEY = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)
    private val QRC_KEY = "!@#)(*$%123ZXC!@!@#)(NHL".toByteArray(Charsets.US_ASCII)

    /** KuGou の download?fmt=krc の content（base64）を KRC の文字列に */
    fun decryptKrc(base64: String): String? = runCatching {
        val raw = Base64.getDecoder().decode(base64.trim())
        if (raw.size <= 4) return null
        val body = ByteArray(raw.size - 4) { i -> (raw[i + 4].toInt() xor KRC_KEY[i % 16]).toByte() }
        String(inflate(body), Charsets.UTF_8)
    }.getOrNull()

    /** QQ Music の lyric_download の content（16 進）を QRC の XML に */
    fun decryptQrc(hex: String): String? = runCatching {
        val s = hex.trim()
        if (s.length < 16 || s.length % 2 != 0) return null
        val data = ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        val schedule = QqDes.tripleKeySetup(QRC_KEY, QqDes.DECRYPT)
        val out = ByteArray(data.size)
        val block = ByteArray(8)
        var i = 0
        while (i + 8 <= data.size) {
            System.arraycopy(data, i, block, 0, 8)
            val r = QqDes.tripleCrypt(block, schedule)
            System.arraycopy(r, 0, out, i, 8)
            i += 8
        }
        String(inflate(out), Charsets.UTF_8)
    }.getOrNull()

    private fun inflate(b: ByteArray): ByteArray {
        val inf = Inflater()
        inf.setInput(b)
        val bos = ByteArrayOutputStream(b.size * 3)
        val buf = ByteArray(8192)
        while (!inf.finished()) {
            val n = inf.inflate(buf)
            if (n == 0) {
                if (inf.needsInput() || inf.needsDictionary()) break
            }
            bos.write(buf, 0, n)
        }
        inf.end()
        return bos.toByteArray()
    }

    /** 1 単語（時刻は曲の頭からのミリ秒） */
    data class Word(val startMs: Long, val durMs: Long, val text: String)
    data class Line(val startMs: Long, val durMs: Long, val words: List<Word>) {
        val plain: String get() = words.joinToString("") { it.text }
    }

    private val lineHead = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val krcWord = Regex("""<(\d+),(\d+),\d+>([^<]*)""")
    private val qrcWord = Regex("""([^()]*?)\((\d+),(\d+)\)""")

    /** KRC → 行と単語 */
    fun parseKrc(krc: String): List<Line> = krc.lineSequence().mapNotNull { raw ->
        val m = lineHead.find(raw.trim()) ?: return@mapNotNull null
        val start = m.groupValues[1].toLong()
        val dur = m.groupValues[2].toLong()
        val words = krcWord.findAll(m.groupValues[3]).map { w ->
            Word(start + w.groupValues[1].toLong(), w.groupValues[2].toLong(), w.groupValues[3])
        }.filter { it.text.isNotEmpty() }.toList()
        if (words.isEmpty()) null else Line(start, dur, words)
    }.toList()

    /** QRC の XML から LyricContent を取り出して → 行と単語 */
    fun parseQrc(xml: String): List<Line> {
        val content = Regex("""LyricContent="([^"]*)"""").find(xml)?.groupValues?.get(1)?.let(::unescapeXml)
            ?: xml.takeIf { it.trimStart().startsWith("[") }
            ?: return emptyList()
        return content.lineSequence().mapNotNull { raw ->
            val m = lineHead.find(raw.trim()) ?: return@mapNotNull null
            val words = qrcWord.findAll(m.groupValues[3]).map { w ->
                Word(w.groupValues[2].toLong(), w.groupValues[3].toLong(), w.groupValues[1])
            }.filter { it.text.isNotEmpty() }.toList()
            if (words.isEmpty()) null else Line(m.groupValues[1].toLong(), m.groupValues[2].toLong(), words)
        }.toList()
    }

    private val credit = Regex("""^[^:：]{1,16}[:：].+""")
    private val instrumental = Regex("""纯音乐.*欣赏|此歌曲为没有填词的纯音乐""")

    /**
     * 頭の「曲名 - アーティスト」と、頭・お尻の「作词：…」のようなクレジット行を落とす。
     * 全部が「纯音乐，请欣赏」（インスト）なら空にする
     */
    fun clean(lines: List<Line>): List<Line> {
        if (lines.isEmpty()) return lines
        if (lines.all { instrumental.containsMatchIn(it.plain) }) return emptyList()
        var body = lines
        // 先頭の「曲名 - アーティスト」（KuGou / QQ とも 0 秒あたりに入れてくる）
        if (body.first().plain.contains(" - ") && body.first().startMs < 15_000) body = body.drop(1)
        val headLimit = minOf(30, body.lastIndex)
        val headCut = (headLimit downTo 0).firstOrNull { credit.matches(body[it].plain.trim()) }?.let { it + 1 } ?: 0
        body = body.drop(headCut)
        if (body.isEmpty()) return body
        val tailLimit = minOf(30, body.lastIndex)
        val tailCut = (0..tailLimit).firstOrNull { credit.matches(body[body.lastIndex - it].plain.trim()) }?.let { it + 1 } ?: 0
        return body.dropLast(tailCut)
    }

    /** 行と単語 → TTML（時刻はミリ秒）。単語の前後の空白は span の外に出す */
    fun toTtml(lines: List<Line>): String? {
        if (lines.isEmpty()) return null
        val sb = StringBuilder("<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>")
        for (l in lines) {
            val end = maxOf(l.startMs + l.durMs, l.words.maxOf { it.startMs + it.durMs })
            sb.append("<p begin=\"").append(l.startMs).append("ms\" end=\"").append(end).append("ms\">")
            for (w in l.words) {
                val lead = w.text.length - w.text.trimStart().length
                val core = w.text.trim()
                if (lead > 0) sb.append(' ')
                if (core.isNotEmpty()) {
                    sb.append("<span begin=\"").append(w.startMs).append("ms\" end=\"").append(w.startMs + w.durMs).append("ms\">")
                        .append(escapeXml(core)).append("</span>")
                }
                if (w.text.length > lead && w.text.last().isWhitespace()) sb.append(' ')
            }
            sb.append("</p>")
        }
        return sb.append("</div></body></tt>").toString()
    }

    private fun escapeXml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun unescapeXml(s: String) = s.replace("&#10;", "\n").replace("&#13;", "")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}

/**
 * QQ Music の QRC 用の DES（3 重）。標準の DES と S-box の一部が違う（QQ の実装のまま）ので、
 * javax.crypto の DES では戻せない。
 *
 * WXRIW/QQMusicDecoder（MIT License, Copyright (c) WXRIW）の DESHelper.cs を Kotlin に移したもの。
 * https://github.com/WXRIW/QQMusicDecoder
 */
internal object QqDes {
    const val ENCRYPT = 1
    const val DECRYPT = 0

    private fun bitnum(a: ByteArray, b: Int, c: Int): Int =
        (((a[b / 32 * 4 + 3 - b % 32 / 8].toInt() and 0xff) ushr (7 - (b % 8))) and 0x01) shl c

    private fun bitnumIntr(a: Int, b: Int, c: Int): Int = ((a ushr (31 - b)) and 0x01) shl c

    private fun bitnumIntl(a: Int, b: Int, c: Int): Int = ((a shl b) and 0x80000000.toInt()) ushr c

    private fun sboxBit(a: Int): Int = (a and 0x20) or ((a and 0x1f) shr 1) or ((a and 0x01) shl 4)

    private val sbox1 = intArrayOf(
        14, 4, 13, 1, 2, 15, 11, 8, 3, 10, 6, 12, 5, 9, 0, 7,
        0, 15, 7, 4, 14, 2, 13, 1, 10, 6, 12, 11, 9, 5, 3, 8,
        4, 1, 14, 8, 13, 6, 2, 11, 15, 12, 9, 7, 3, 10, 5, 0,
        15, 12, 8, 2, 4, 9, 1, 7, 5, 11, 3, 14, 10, 0, 6, 13,
    )
    private val sbox2 = intArrayOf(
        15, 1, 8, 14, 6, 11, 3, 4, 9, 7, 2, 13, 12, 0, 5, 10,
        3, 13, 4, 7, 15, 2, 8, 15, 12, 0, 1, 10, 6, 9, 11, 5,
        0, 14, 7, 11, 10, 4, 13, 1, 5, 8, 12, 6, 9, 3, 2, 15,
        13, 8, 10, 1, 3, 15, 4, 2, 11, 6, 7, 12, 0, 5, 14, 9,
    )
    private val sbox3 = intArrayOf(
        10, 0, 9, 14, 6, 3, 15, 5, 1, 13, 12, 7, 11, 4, 2, 8,
        13, 7, 0, 9, 3, 4, 6, 10, 2, 8, 5, 14, 12, 11, 15, 1,
        13, 6, 4, 9, 8, 15, 3, 0, 11, 1, 2, 12, 5, 10, 14, 7,
        1, 10, 13, 0, 6, 9, 8, 7, 4, 15, 14, 3, 11, 5, 2, 12,
    )
    private val sbox4 = intArrayOf(
        7, 13, 14, 3, 0, 6, 9, 10, 1, 2, 8, 5, 11, 12, 4, 15,
        13, 8, 11, 5, 6, 15, 0, 3, 4, 7, 2, 12, 1, 10, 14, 9,
        10, 6, 9, 0, 12, 11, 7, 13, 15, 1, 3, 14, 5, 2, 8, 4,
        3, 15, 0, 6, 10, 10, 13, 8, 9, 4, 5, 11, 12, 7, 2, 14,
    )
    private val sbox5 = intArrayOf(
        2, 12, 4, 1, 7, 10, 11, 6, 8, 5, 3, 15, 13, 0, 14, 9,
        14, 11, 2, 12, 4, 7, 13, 1, 5, 0, 15, 10, 3, 9, 8, 6,
        4, 2, 1, 11, 10, 13, 7, 8, 15, 9, 12, 5, 6, 3, 0, 14,
        11, 8, 12, 7, 1, 14, 2, 13, 6, 15, 0, 9, 10, 4, 5, 3,
    )
    private val sbox6 = intArrayOf(
        12, 1, 10, 15, 9, 2, 6, 8, 0, 13, 3, 4, 14, 7, 5, 11,
        10, 15, 4, 2, 7, 12, 9, 5, 6, 1, 13, 14, 0, 11, 3, 8,
        9, 14, 15, 5, 2, 8, 12, 3, 7, 0, 4, 10, 1, 13, 11, 6,
        4, 3, 2, 12, 9, 5, 15, 10, 11, 14, 1, 7, 6, 0, 8, 13,
    )
    private val sbox7 = intArrayOf(
        4, 11, 2, 14, 15, 0, 8, 13, 3, 12, 9, 7, 5, 10, 6, 1,
        13, 0, 11, 7, 4, 9, 1, 10, 14, 3, 5, 12, 2, 15, 8, 6,
        1, 4, 11, 13, 12, 3, 7, 14, 10, 15, 6, 8, 0, 5, 9, 2,
        6, 11, 13, 8, 1, 4, 10, 7, 9, 5, 0, 15, 14, 2, 3, 12,
    )
    private val sbox8 = intArrayOf(
        13, 2, 8, 4, 6, 15, 11, 1, 10, 9, 3, 14, 5, 0, 12, 7,
        1, 15, 13, 8, 10, 3, 7, 4, 12, 5, 6, 11, 0, 14, 9, 2,
        7, 11, 4, 1, 9, 12, 14, 2, 0, 6, 10, 13, 15, 3, 5, 8,
        2, 1, 14, 7, 4, 10, 8, 13, 15, 12, 9, 0, 3, 5, 6, 11,
    )

    private val keyRndShift = intArrayOf(1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1)
    private val keyPermC = intArrayOf(
        56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17,
        9, 1, 58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35,
    )
    private val keyPermD = intArrayOf(
        62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21,
        13, 5, 60, 52, 44, 36, 28, 20, 12, 4, 27, 19, 11, 3,
    )
    private val keyCompression = intArrayOf(
        13, 16, 10, 23, 0, 4, 2, 27, 14, 5, 20, 9,
        22, 18, 11, 3, 25, 7, 15, 6, 26, 19, 12, 1,
        40, 51, 30, 36, 46, 54, 29, 39, 50, 44, 32, 47,
        43, 48, 38, 55, 33, 52, 45, 41, 49, 35, 28, 31,
    )

    /** 鍵（key の offset から 8 バイト）→ 16 段ぶんの 6 バイトの副鍵 */
    private fun keySchedule(key: ByteArray, offset: Int, mode: Int): Array<ByteArray> {
        val k = key.copyOfRange(offset, offset + 8)
        val schedule = Array(16) { ByteArray(6) }
        var c = 0
        var d = 0
        run {
            var j = 31
            for (i in 0 until 28) { c = c or bitnum(k, keyPermC[i], j); j-- }
        }
        run {
            var j = 31
            for (i in 0 until 28) { d = d or bitnum(k, keyPermD[i], j); j-- }
        }
        for (i in 0 until 16) {
            val sh = keyRndShift[i]
            c = ((c shl sh) or (c ushr (28 - sh))) and 0xfffffff0.toInt()
            d = ((d shl sh) or (d ushr (28 - sh))) and 0xfffffff0.toInt()
            val toGen = if (mode == DECRYPT) 15 - i else i
            val s = schedule[toGen]
            for (j in 0 until 6) s[j] = 0
            for (j in 0 until 24) s[j / 8] = (s[j / 8].toInt() or bitnumIntr(c, keyCompression[j], 7 - (j % 8))).toByte()
            for (j in 24 until 48) s[j / 8] = (s[j / 8].toInt() or bitnumIntr(d, keyCompression[j] - 27, 7 - (j % 8))).toByte()
        }
        return schedule
    }

    private fun ip(input: ByteArray): IntArray {
        val s0 = bitnum(input, 57, 31) or bitnum(input, 49, 30) or bitnum(input, 41, 29) or bitnum(input, 33, 28) or
            bitnum(input, 25, 27) or bitnum(input, 17, 26) or bitnum(input, 9, 25) or bitnum(input, 1, 24) or
            bitnum(input, 59, 23) or bitnum(input, 51, 22) or bitnum(input, 43, 21) or bitnum(input, 35, 20) or
            bitnum(input, 27, 19) or bitnum(input, 19, 18) or bitnum(input, 11, 17) or bitnum(input, 3, 16) or
            bitnum(input, 61, 15) or bitnum(input, 53, 14) or bitnum(input, 45, 13) or bitnum(input, 37, 12) or
            bitnum(input, 29, 11) or bitnum(input, 21, 10) or bitnum(input, 13, 9) or bitnum(input, 5, 8) or
            bitnum(input, 63, 7) or bitnum(input, 55, 6) or bitnum(input, 47, 5) or bitnum(input, 39, 4) or
            bitnum(input, 31, 3) or bitnum(input, 23, 2) or bitnum(input, 15, 1) or bitnum(input, 7, 0)
        val s1 = bitnum(input, 56, 31) or bitnum(input, 48, 30) or bitnum(input, 40, 29) or bitnum(input, 32, 28) or
            bitnum(input, 24, 27) or bitnum(input, 16, 26) or bitnum(input, 8, 25) or bitnum(input, 0, 24) or
            bitnum(input, 58, 23) or bitnum(input, 50, 22) or bitnum(input, 42, 21) or bitnum(input, 34, 20) or
            bitnum(input, 26, 19) or bitnum(input, 18, 18) or bitnum(input, 10, 17) or bitnum(input, 2, 16) or
            bitnum(input, 60, 15) or bitnum(input, 52, 14) or bitnum(input, 44, 13) or bitnum(input, 36, 12) or
            bitnum(input, 28, 11) or bitnum(input, 20, 10) or bitnum(input, 12, 9) or bitnum(input, 4, 8) or
            bitnum(input, 62, 7) or bitnum(input, 54, 6) or bitnum(input, 46, 5) or bitnum(input, 38, 4) or
            bitnum(input, 30, 3) or bitnum(input, 22, 2) or bitnum(input, 14, 1) or bitnum(input, 6, 0)
        return intArrayOf(s0, s1)
    }

    private fun invIp(s: IntArray): ByteArray {
        val out = ByteArray(8)
        // 出力の各バイトは、state[1] と state[0] の同じ位置のビットを交互に並べる（元の InvIP と同じ並び）
        for (col in 0 until 8) {
            var v = 0
            for (k in 0 until 4) {
                val bit = col + 8 * k
                v = v or bitnumIntr(s[1], bit, 7 - 2 * k) or bitnumIntr(s[0], bit, 6 - 2 * k)
            }
            out[idxFor(col)] = v.toByte()
        }
        return out
    }

    /** InvIP の列（ビット位置 col, col+8, col+16, col+24）→ 出力バイトの位置。元コード: 列7→[3] … 列4→[0]、列3→[7] … 列0→[4] */
    private fun idxFor(col: Int): Int = if (col >= 4) col - 4 else col + 4

    private fun f(stateIn: Int, key: ByteArray): Int {
        val state = stateIn
        val t1 = bitnumIntl(state, 31, 0) or ((state and 0xf0000000.toInt()) ushr 1) or bitnumIntl(state, 4, 5) or
            bitnumIntl(state, 3, 6) or ((state and 0x0f000000) ushr 3) or bitnumIntl(state, 8, 11) or
            bitnumIntl(state, 7, 12) or ((state and 0x00f00000) ushr 5) or bitnumIntl(state, 12, 17) or
            bitnumIntl(state, 11, 18) or ((state and 0x000f0000) ushr 7) or bitnumIntl(state, 16, 23)
        val t2 = bitnumIntl(state, 15, 0) or ((state and 0x0000f000) shl 15) or bitnumIntl(state, 20, 5) or
            bitnumIntl(state, 19, 6) or ((state and 0x00000f00) shl 13) or bitnumIntl(state, 24, 11) or
            bitnumIntl(state, 23, 12) or ((state and 0x000000f0) shl 11) or bitnumIntl(state, 28, 17) or
            bitnumIntl(state, 27, 18) or ((state and 0x0000000f) shl 9) or bitnumIntl(state, 0, 23)
        val l = IntArray(6)
        l[0] = ((t1 ushr 24) and 0xff) xor (key[0].toInt() and 0xff)
        l[1] = ((t1 ushr 16) and 0xff) xor (key[1].toInt() and 0xff)
        l[2] = ((t1 ushr 8) and 0xff) xor (key[2].toInt() and 0xff)
        l[3] = ((t2 ushr 24) and 0xff) xor (key[3].toInt() and 0xff)
        l[4] = ((t2 ushr 16) and 0xff) xor (key[4].toInt() and 0xff)
        l[5] = ((t2 ushr 8) and 0xff) xor (key[5].toInt() and 0xff)
        var s = (sbox1[sboxBit(l[0] ushr 2)] shl 28) or
            (sbox2[sboxBit(((l[0] and 0x03) shl 4) or (l[1] ushr 4))] shl 24) or
            (sbox3[sboxBit(((l[1] and 0x0f) shl 2) or (l[2] ushr 6))] shl 20) or
            (sbox4[sboxBit(l[2] and 0x3f)] shl 16) or
            (sbox5[sboxBit(l[3] ushr 2)] shl 12) or
            (sbox6[sboxBit(((l[3] and 0x03) shl 4) or (l[4] ushr 4))] shl 8) or
            (sbox7[sboxBit(((l[4] and 0x0f) shl 2) or (l[5] ushr 6))] shl 4) or
            sbox8[sboxBit(l[5] and 0x3f)]
        s = bitnumIntl(s, 15, 0) or bitnumIntl(s, 6, 1) or bitnumIntl(s, 19, 2) or
            bitnumIntl(s, 20, 3) or bitnumIntl(s, 28, 4) or bitnumIntl(s, 11, 5) or
            bitnumIntl(s, 27, 6) or bitnumIntl(s, 16, 7) or bitnumIntl(s, 0, 8) or
            bitnumIntl(s, 14, 9) or bitnumIntl(s, 22, 10) or bitnumIntl(s, 25, 11) or
            bitnumIntl(s, 4, 12) or bitnumIntl(s, 17, 13) or bitnumIntl(s, 30, 14) or
            bitnumIntl(s, 9, 15) or bitnumIntl(s, 1, 16) or bitnumIntl(s, 7, 17) or
            bitnumIntl(s, 23, 18) or bitnumIntl(s, 13, 19) or bitnumIntl(s, 31, 20) or
            bitnumIntl(s, 26, 21) or bitnumIntl(s, 2, 22) or bitnumIntl(s, 8, 23) or
            bitnumIntl(s, 18, 24) or bitnumIntl(s, 12, 25) or bitnumIntl(s, 29, 26) or
            bitnumIntl(s, 5, 27) or bitnumIntl(s, 21, 28) or bitnumIntl(s, 10, 29) or
            bitnumIntl(s, 3, 30) or bitnumIntl(s, 24, 31)
        return s
    }

    private fun crypt(input: ByteArray, key: Array<ByteArray>): ByteArray {
        val st = ip(input)
        for (idx in 0 until 15) {
            val t = st[1]
            st[1] = f(st[1], key[idx]) xor st[0]
            st[0] = t
        }
        st[0] = f(st[1], key[15]) xor st[0]
        return invIp(st)
    }

    fun tripleKeySetup(key: ByteArray, mode: Int): Array<Array<ByteArray>> =
        if (mode == ENCRYPT) {
            arrayOf(keySchedule(key, 0, mode), keySchedule(key, 8, DECRYPT), keySchedule(key, 16, mode))
        } else {
            arrayOf(keySchedule(key, 16, mode), keySchedule(key, 8, ENCRYPT), keySchedule(key, 0, mode))
        }

    fun tripleCrypt(input: ByteArray, schedule: Array<Array<ByteArray>>): ByteArray =
        crypt(crypt(crypt(input, schedule[0]), schedule[1]), schedule[2])
}
