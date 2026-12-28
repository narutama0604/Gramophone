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
import android.widget.Button
import android.widget.EditText
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.appbar.AppBarLayout
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.closeKeyboard
import org.akanework.gramophone.logic.enableEdgeToEdgePaddingListener
import org.akanework.gramophone.logic.showKeyboard
import org.akanework.gramophone.logic.ui.MyRecyclerView
import org.akanework.gramophone.ui.adapters.SongAdapter
import org.akanework.gramophone.ui.adapters.Sorter

/**
 * SearchFragment:
 *   A fragment that contains a search bar which browses
 * the library finding items matching user input.
 *
 * @author AkaneTan
 */
class SearchFragment : BaseFragment(true) {
    // TODO this class leaks InsetSourceControl
    private lateinit var editText: EditText
    private lateinit var qTitle: Flow<String>

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        // Inflate the layout for this fragment
        val rootView = inflater.inflate(R.layout.fragment_search, container, false)
        val appBarLayout = rootView.findViewById<AppBarLayout>(R.id.appbarlayout)
        appBarLayout.enableEdgeToEdgePaddingListener()
        editText = rootView.findViewById(R.id.edit_text)
        val recyclerView = rootView.findViewById<MyRecyclerView>(R.id.recyclerview)
        val searchTextFlow = MutableStateFlow(arguments?.getString("query", "") ?: "")
        qTitle = searchTextFlow.map { requireContext().getString(R.string.search_query, it) }
        val songAdapter =
            SongAdapter(
                this, qTitle, mainActivity.reader.songListFlow.combine(searchTextFlow.map {
                    it.trim()
                }) { list, text ->
                    list.filter {
                        // TODO sort results by match quality? (using raw=natural order)
                        val isMatchingTitle =
                            it.mediaMetadata.title?.contains(text, true) == true
                        val isMatchingAlbum =
                            it.mediaMetadata.albumTitle?.contains(text, true) == true
                        val isMatchingArtist =
                            it.mediaMetadata.artist?.contains(text, true) == true
                        isMatchingTitle || isMatchingAlbum || isMatchingArtist
                    }
                },
                isSubFragment = R.id.search, allowDiffUtils = true,
                rawOrderExposed = Sorter.Type.ByTitleAscending
            )
        // Mod: self-drawn SearchBar-style pill (see fragment_search.xml).
        val searchBar = rootView.findViewById<View>(R.id.search_bar)
        val returnButton = rootView.findViewById<Button>(R.id.return_button)

        recyclerView.enableEdgeToEdgePaddingListener(ime = true)
        recyclerView.setAppBar(appBarLayout)
        recyclerView.layoutManager = LinearLayoutManager(activity)
        recyclerView.adapter = songAdapter.concatAdapter

        // Build FastScroller.
        recyclerView.fastScroll(songAdapter, songAdapter.itemHeightHelper)

        editText.setText(searchTextFlow.value)
        editText.addTextChangedListener { rawText ->
            searchTextFlow.value = rawText?.toString() ?: ""
        }

        returnButton.setOnClickListener {
            // Mod (home redesign): search is a dock tab; back goes
            // to the home tab (or pops if pushed by an intent).
            val activity = requireActivity() as org.akanework.gramophone.ui.MainActivity
            if (activity.supportFragmentManager.backStackEntryCount > 0)
                activity.supportFragmentManager.popBackStack()
            else
                activity.selectDockTab(MainTabsFragment.TAB_HOME)
        }
        searchBar.setOnClickListener {
            requireActivity().showKeyboard(editText)
        }

        return rootView
    }

    /**
     * Mod (dock swipe): the search page is shown while it slides
     * through, so "not hidden" no longer means "selected". The
     * keyboard only belongs up when search is the settled dock
     * tab (or when pushed standalone by an intent, where there
     * is no MainTabsFragment parent).
     */
    private fun isDockSelected(): Boolean {
        val parent = parentFragment as? MainTabsFragment ?: return !isHidden
        return parent.selectedTab == MainTabsFragment.TAB_SEARCH
    }

    fun onDockSelectionChanged(selected: Boolean) {
        if (!::editText.isInitialized || !isAdded) return
        if (selected) {
            if (!isHidden && !mainActivity.playerBottomSheet.visibleAndExpanded)
                requireActivity().showKeyboard(editText)
        } else {
            requireActivity().closeKeyboard(editText)
            editText.clearFocus()
        }
    }

    override fun onPause() {
        if (::editText.isInitialized) {
            requireActivity().closeKeyboard(editText)
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden && isDockSelected() &&
            !mainActivity.playerBottomSheet.visibleAndExpanded
        ) {
            requireActivity().showKeyboard(editText)
        } else if (::editText.isInitialized) {
            editText.clearFocus()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        if (hidden) {
            if (::editText.isInitialized) requireActivity().closeKeyboard(editText)
            super.onHiddenChanged(true)
        } else {
            super.onHiddenChanged(false)
            if (isDockSelected()) requireActivity().showKeyboard(editText)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        viewLifecycleOwner.lifecycleScope.cancel() // TODO: why?
    }

}
