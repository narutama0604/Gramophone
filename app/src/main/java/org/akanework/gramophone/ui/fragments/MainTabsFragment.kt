/*
 *     Copyright (C) 2024 Akane Foundation
 *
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

package org.akanework.gramophone.ui.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import org.akanework.gramophone.R

/**
 * Mod (home redesign): root fragment hosting the three dock
 * pages - Home (shelves), Search, and Library (the previous
 * tabbed ViewPagerFragment). Pages are kept alive and shown /
 * hidden so scroll positions and search text survive switching.
 */
class MainTabsFragment : BaseFragment(true) {

    var selectedTab: Int = TAB_HOME
        private set

    private val containerIds = listOf(
        R.id.main_tab_home, R.id.main_tab_search, R.id.main_tab_library
    )
    private val tags = listOf(TAG_HOME, TAG_SEARCH, TAG_LIBRARY)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val root = inflater.inflate(R.layout.fragment_main_tabs, container, false)
        if (savedInstanceState == null) {
            childFragmentManager.commit {
                add(R.id.main_tab_home, HomeFragment(), TAG_HOME)
                add(R.id.main_tab_search, SearchFragment(), TAG_SEARCH)
                add(R.id.main_tab_library, ViewPagerFragment(), TAG_LIBRARY)
            }
            childFragmentManager.executePendingTransactions()
            selectTab(TAB_HOME)
        } else {
            selectedTab = savedInstanceState.getInt(STATE_TAB, TAB_HOME)
            selectTab(selectedTab)
        }
        return root
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, selectedTab)
    }

    fun selectTab(index: Int) {
        selectedTab = index
        val fm = childFragmentManager
        fm.commit {
            tags.forEachIndexed { i, tag ->
                val frag: Fragment = fm.findFragmentByTag(tag) ?: return@forEachIndexed
                if (i == index) show(frag) else hide(frag)
            }
        }
        containerIds.forEachIndexed { i, id ->
            view?.findViewById<View>(id)?.visibility =
                if (i == index) View.VISIBLE else View.GONE
        }
    }

    companion object {
        const val TAB_HOME = 0
        const val TAB_SEARCH = 1
        const val TAB_LIBRARY = 2
        private const val TAG_HOME = "main_tab_home"
        private const val TAG_SEARCH = "main_tab_search"
        private const val TAG_LIBRARY = "main_tab_library"
        private const val STATE_TAB = "main_tabs_selected"
    }
}
