/*
 *     Gramophone mod: write metadata (tags, cover art, lyrics) into audio files.
 *     Gramophone is free software under the GNU General Public License v3.0
 *     or (at your option) any later version.
 */

package org.akanework.gramophone.logic.utils.tag

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.media3.common.util.Log
import com.kyant.taglib.Picture
import com.kyant.taglib.TagLib
import java.io.File
import java.io.IOException

/**
 * タグ書き込みエンジン (魔改造 第2弾)。
 *
 * Kyant0/taglib (TagLib の Android バインディング) で MP3 / FLAC / M4A /
 * OGG / Opus / WAV 等のメタデータを読み書きする。キーは TagLib の正規化
 * キー (TITLE, ARTIST, ...) で、形式ごとの対応 (MP3 の USLT、M4A の ©lyr、
 * FLAC の LYRICS 等) は TagLib 側が吸収する。
 *
 * 安全策: 書き換えは必ず一時コピーに対して行い、検証を通ったものだけを
 * 呼び出し側が元 URI へ上書きする。失敗時は元ファイル無傷。
 */
object TagEditor {
    private const val TAG = "TagEditor"

    /** 編集対象フィールドと TagLib 正規化キーの対応 */
    enum class Field(val key: String) {
        TITLE("TITLE"),
        ARTIST("ARTIST"),
        ALBUM("ALBUM"),
        ALBUM_ARTIST("ALBUMARTIST"),
        DATE("DATE"),
        GENRE("GENRE"),
        TRACK_NUMBER("TRACKNUMBER"),
        DISC_NUMBER("DISCNUMBER"),
        COMPOSER("COMPOSER"),
        LYRICS("LYRICS"),
    }

    data class TagData(
        val values: Map<Field, String>,
        val picture: ByteArray?,
        val pictureMimeType: String?,
    ) {
        fun value(field: Field): String = values[field].orEmpty()
        val hasLyrics: Boolean get() = value(Field.LYRICS).isNotBlank()
    }

    /** 現在のタグと埋め込みジャケットを読む。読めなければ null */
    fun read(context: Context, uri: Uri, readPictures: Boolean = true): TagData? {
        val pfd = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (e: Exception) {
            Log.e(TAG, "open for read failed", e)
            null
        } ?: return null
        return pfd.use {
            val metadata = TagLib.getMetadata(it.dup().detachFd(), readPictures = readPictures)
                ?: return null
            val values = Field.entries.associateWith { field ->
                metadata.propertyMap[field.key]?.firstOrNull().orEmpty()
            }
            val picture = metadata.pictures.firstOrNull()
            TagData(values, picture?.data, picture?.mimeType)
        }
    }

    /**
     * 元ファイルを一時コピーし、[changes] (null 値 = そのタグを削除) と
     * ジャケット変更 ([pictureChanged] が true のとき [newPicture] へ差し替え、
     * null なら削除) を適用して検証した一時ファイルを返す。
     * 失敗時は例外を投げ、一時ファイルは掃除する。元ファイルには触らない。
     */
    fun prepareEditedCopy(
        context: Context,
        uri: Uri,
        fileName: String,
        changes: Map<Field, String?>,
        pictureChanged: Boolean,
        newPicture: ByteArray?,
    ): File {
        val dir = File(context.cacheDir, "tag-edit").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val temp = File(dir, "edited" + if (ext.isNotEmpty()) ".$ext" else "")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("cannot open source file")
            input.use { ins -> temp.outputStream().use { ins.copyTo(it) } }
            if (temp.length() == 0L) throw IOException("source file is empty")

            if (changes.isNotEmpty()) {
                val metadata = openTemp(temp) { fd -> TagLib.getMetadata(fd) }
                    ?: throw IOException("TagLib cannot read this file")
                val map = metadata.propertyMap
                for ((field, value) in changes) {
                    if (value.isNullOrBlank()) {
                        // 空配列でそのプロパティだけ削除される (他は保持)
                        map[field.key] = emptyArray()
                    } else {
                        map[field.key] = arrayOf(value)
                    }
                }
                val saved = openTemp(temp) { fd -> TagLib.savePropertyMap(fd, map) }
                if (!saved) throw IOException("TagLib failed to save tags")
            }

            if (pictureChanged) {
                val pictures = if (newPicture == null) {
                    emptyArray()
                } else {
                    arrayOf(
                        Picture(
                            data = newPicture,
                            description = "Front Cover",
                            pictureType = "Front Cover",
                            mimeType = detectImageMimeType(newPicture),
                        )
                    )
                }
                val saved = openTemp(temp) { fd -> TagLib.savePictures(fd, pictures) }
                if (!saved) throw IOException("TagLib failed to save cover art")
            }

            // 検証: 書き換え後もタグが読めて、変更が反映されていること
            val verify = openTemp(temp) { fd -> TagLib.getMetadata(fd, readPictures = true) }
                ?: throw IOException("edited file cannot be read back")
            for ((field, value) in changes) {
                if (!value.isNullOrBlank() &&
                    verify.propertyMap[field.key]?.firstOrNull() != value
                ) {
                    throw IOException("tag ${field.key} was not written")
                }
            }
            if (pictureChanged) {
                val count = verify.pictures.size
                if (newPicture == null && count != 0) {
                    throw IOException("cover art was not removed")
                }
                if (newPicture != null && count == 0) {
                    throw IOException("cover art was not written")
                }
            }
            return temp
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    /**
     * 検証済み一時ファイルを元 URI へ上書きする。
     * 書き込み許可 (MediaStore write request) が必要な場合は呼び出し側が
     * 先に取得しておくこと。
     */
    fun overwrite(context: Context, uri: Uri, edited: File) {
        val output = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("cannot open destination for writing")
        output.use { out -> edited.inputStream().use { it.copyTo(out) } }
    }

    private fun <T> openTemp(file: File, block: (Int) -> T): T {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
        // detachFd() で fd の所有権は TagLib 側へ移る
        return block(pfd.detachFd())
    }

    private fun detectImageMimeType(data: ByteArray): String = when {
        data.size >= 3 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte() -> "image/jpeg"
        data.size >= 8 && data[0] == 0x89.toByte() && data[1] == 'P'.code.toByte() -> "image/png"
        data.size >= 12 && data.copyOfRange(8, 12).contentEquals("WEBP".toByteArray()) ->
            "image/webp"
        data.size >= 3 && data.copyOfRange(0, 3).contentEquals("GIF".toByteArray()) ->
            "image/gif"
        else -> "image/jpeg"
    }
}
