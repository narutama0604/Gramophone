/*
 *     Gramophone is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 *
 *     Gramophone is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.akanework.gramophone.logic.utils

import android.content.Context
import androidx.core.content.edit

/**
 * PlayStats (mod):
 *   Lightweight play history / play count storage for the home shelves.
 *   Backed by its own SharedPreferences file so it never collides with
 *   user settings. Keys are mediaIds (e.g. "MediaStore:123").
 *
 *   - recent: most recently played first, de-duplicated, capped.
 *   - counts: cumulative number of times each song started playing.
 *
 *   recordPlay() only touches in-memory prefs + apply(), so it is cheap
 *   enough to call from the playback service's main-thread listener.
 */
object PlayStats {

    private const val PREFS_NAME = "PlayStats"
    private const val KEY_RECENT = "recent"
    private const val COUNT_PREFIX = "count:"
    private const val RECENT_LIMIT = 100

    // mediaIds never contain newlines, so a joined string is enough and
    // preserves order (unlike a StringSet).
    private const val SEPARATOR = "\n"

    private val lock = Any()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Record one play of [mediaId]. Null/blank ids are ignored. */
    fun recordPlay(context: Context, mediaId: String?) {
        if (mediaId.isNullOrBlank()) return
        synchronized(lock) {
            val prefs = prefs(context)
            val recent = recentIdsLocked(prefs)
            val newRecent = (listOf(mediaId) + recent.filter { it != mediaId })
                .take(RECENT_LIMIT)
            val countKey = COUNT_PREFIX + mediaId
            prefs.edit {
                putString(KEY_RECENT, newRecent.joinToString(SEPARATOR))
                putInt(countKey, prefs.getInt(countKey, 0) + 1)
            }
        }
    }

    /** Recently played mediaIds, newest first, no duplicates. */
    fun recentIds(context: Context): List<String> = synchronized(lock) {
        recentIdsLocked(prefs(context))
    }

    /** Cumulative play counts by mediaId. Only songs played at least once. */
    fun playCounts(context: Context): Map<String, Int> = synchronized(lock) {
        val result = HashMap<String, Int>()
        for ((key, value) in prefs(context).all) {
            if (key.startsWith(COUNT_PREFIX) && value is Int && value > 0) {
                result[key.removePrefix(COUNT_PREFIX)] = value
            }
        }
        result
    }

    private fun recentIdsLocked(
        prefs: android.content.SharedPreferences
    ): List<String> {
        val raw = prefs.getString(KEY_RECENT, null) ?: return emptyList()
        if (raw.isEmpty()) return emptyList()
        return raw.split(SEPARATOR).filter { it.isNotEmpty() }
    }
}
