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
import androidx.fragment.app.commitNowAllowingStateLoss
import org.akanework.gramophone.R
import kotlin.math.abs

/**
 * Mod (home redesign + dock swipe): root fragment hosting the
 * three dock pages - Home (shelves), Search, and Library (the
 * previous tabbed ViewPagerFragment).
 *
 * Pages sit side by side and are positioned by a float page
 * position (0 = home, 1 = search, 2 = library) driven from the
 * dock: dragging or animating the dock tabs slides the pages
 * with the finger. Pages are kept alive so scroll positions
 * and search text survive switching; a page is only shown
 * (fragment show + container visible) while it is on screen
 * or sliding through, and hidden again once settled, which
 * preserves the old hide/show side effects (keyboard, shelf
 * refresh, player visibility).
 */
class MainTabsFragment : BaseFragment(true) {

    var selectedTab: Int = TAB_HOME
        private set

    private var pagePosition: Float = TAB_HOME.toFloat()
    private val shownPages = mutableSetOf<Int>()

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
        } else {
            selectedTab = savedInstanceState.getInt(STATE_TAB, TAB_HOME)
            // Fragments are restored by the manager; their shown
            // state is unknown here, so force a resync below.
            shownPages.clear()
            shownPages.addAll(tags.indices)
        }
        root.post {
            selectTab(selectedTab)
            // Keep the dock in sync after restore / returning
            // from a pushed sub-page.
            activity?.findViewById<org.akanework.gramophone.ui.components.PreviewBottomSheet>(
                R.id.preview_player
            )?.applyDockTabState(selectedTab, animate = false)
        }
        return root
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, selectedTab)
    }

    /** Instant switch (init / restore / no dock available). */
    fun selectTab(index: Int) {
        markSelected(index)
        setPagePosition(index.toFloat(), settle = true)
    }

    /**
     * Record which tab is the destination. Search uses this to
     * decide whether the keyboard belongs on screen; it must not
     * pop up while the search page is merely sliding through.
     */
    fun markSelected(index: Int) {
        selectedTab = index
        val search = childFragmentManager.findFragmentByTag(TAG_SEARCH)
            as? SearchFragment
        search?.onDockSelectionChanged(index == TAB_SEARCH)
    }

    /**
     * Position pages for dock position [pos]. With [settle] the
     * position is an exact tab and off-screen pages are hidden.
     */
    fun setPagePosition(pos: Float, settle: Boolean = false) {
        pagePosition = pos
        val root = view ?: return
        val width = root.width
        if (width == 0) {
            root.post { setPagePosition(pagePosition, settle) }
            return
        }
        val fm = childFragmentManager
        tags.forEachIndexed { i, tag ->
            val container = root.findViewById<View>(containerIds[i]) ?: return@forEachIndexed
            val distance = abs(i - pos)
            val onScreen = distance < 1f
            if (onScreen && i !in shownPages) {
                shownPages.add(i)
                container.visibility = View.VISIBLE
                val frag: Fragment? = fm.findFragmentByTag(tag)
                if (frag != null && frag.isHidden) {
                    fm.commitNowAllowingStateLoss { show(frag) }
                }
            } else if (!onScreen && i in shownPages) {
                shownPages.remove(i)
                val frag: Fragment? = fm.findFragmentByTag(tag)
                if (frag != null && !frag.isHidden) {
                    fm.commitNowAllowingStateLoss { hide(frag) }
                }
                container.visibility = View.GONE
            }
            if (onScreen) {
                container.translationX = (i - pos) * width
                // The page closest to settled draws on top, so the
                // slight overshoot overlap looks right both ways.
                container.translationZ = (1f - distance).coerceAtLeast(0f)
            }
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
