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

package org.akanework.gramophone.ui.components

import android.content.Context
import android.util.AttributeSet
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import coil3.asDrawable
import coil3.dispose
import coil3.imageLoader
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.error
import coil3.size.Scale
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.playOrPause
import org.akanework.gramophone.logic.startAnimation
import org.akanework.gramophone.ui.MainActivity

class PreviewBottomSheet(
    context: Context,
    attrs: AttributeSet?,
    defStyleAttr: Int,
    defStyleRes: Int
) :
    LinearLayout(context, attrs, defStyleAttr, defStyleRes), Player.Listener {
    private val activity
        get() = context as MainActivity
    private val instance: MediaController?
        get() = activity.getPlayer()
    private val bottomSheetPreviewCover: ImageView
    private val bottomSheetPreviewTitle: TextView
    private val bottomSheetPreviewSubtitle: TextView
    private val bottomSheetPreviewControllerButton: MaterialButton
    private val bottomSheetPreviewNextButton: MaterialButton
    // Mod (home redesign): dock tabs (home / search / library).
    private val dockTabs: List<LinearLayout>
    private val dockTabLabels: List<TextView>
    private var dockTabAnimator: ValueAnimator? = null
    var selectedDockTab: Int = 0
        private set

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) :
            this(context, attrs, defStyleAttr, 0)

    constructor(context: Context, attrs: AttributeSet?) : this(context, attrs, 0)

    init {
        inflate(context, R.layout.preview_player, this)
        bottomSheetPreviewTitle = findViewById(R.id.preview_song_name)
        bottomSheetPreviewSubtitle = findViewById(R.id.preview_artist_name)
        bottomSheetPreviewCover = findViewById(R.id.preview_album_cover)
        bottomSheetPreviewControllerButton = findViewById(R.id.preview_control)
        bottomSheetPreviewNextButton = findViewById(R.id.preview_next)

        bottomSheetPreviewControllerButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            instance?.playOrPause()
        }

        bottomSheetPreviewNextButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            instance?.seekToNext()
        }

        dockTabs = listOf(
            findViewById(R.id.dock_tab_home),
            findViewById(R.id.dock_tab_search),
            findViewById(R.id.dock_tab_library)
        )
        dockTabLabels = listOf(
            findViewById(R.id.dock_tab_home_label),
            findViewById(R.id.dock_tab_search_label),
            findViewById(R.id.dock_tab_library_label)
        )
        dockTabs.forEachIndexed { index, tab ->
            tab.setOnClickListener {
                ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
                activity.selectDockTab(index)
            }
        }
        findViewById<View>(R.id.dock_mini_row).setOnClickListener {
            if ((instance?.mediaItemCount ?: 0) > 0)
                activity.playerBottomSheet.open()
        }
        applyDockTabState(0, animate = false)

        activity.controllerViewModel.addRecreationalPlayerListener(activity.lifecycle, this) {
            onPlaybackStateChanged(instance?.playbackState ?: Player.STATE_IDLE)
            onMediaItemTransition(
                instance?.currentMediaItem,
                Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
            )
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        onPlaybackStateChanged(instance?.playbackState ?: Player.STATE_IDLE)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_BUFFERING) return
        val myTag = bottomSheetPreviewControllerButton.getTag(R.id.play_next) as Int?
        if (instance?.isPlaying == true && myTag != 1) {
            bottomSheetPreviewControllerButton.icon =
                AppCompatResources.getDrawable(context, R.drawable.play_anim)
            bottomSheetPreviewControllerButton.icon.startAnimation()
            bottomSheetPreviewControllerButton.setTag(R.id.play_next, 1)
        } else if (instance?.isPlaying == false && myTag != 2) {
            bottomSheetPreviewControllerButton.icon =
                AppCompatResources.getDrawable(context, R.drawable.pause_anim)
            bottomSheetPreviewControllerButton.icon.startAnimation()
            bottomSheetPreviewControllerButton.setTag(R.id.play_next, 2)
        }
    }

    override fun onMediaItemTransition(
        mediaItem: MediaItem?,
        reason: @Player.MediaItemTransitionReason Int
    ) {
        if ((instance?.mediaItemCount ?: 0) > 0) {
            bottomSheetPreviewCover.dispose()
            bottomSheetPreviewCover.loadNoPlaceholder(mediaItem?.mediaMetadata?.artworkUri) {
                // do not react to onStart() which sets placeholder
                scale(Scale.FILL)
                error(R.drawable.ic_default_cover)
            }
            bottomSheetPreviewTitle.text = mediaItem?.mediaMetadata?.title
            bottomSheetPreviewSubtitle.text =
                mediaItem?.mediaMetadata?.artist ?: context.getString(R.string.unknown_artist)
        } else {
            bottomSheetPreviewCover.dispose()
            bottomSheetPreviewTitle.text = context.getString(R.string.dock_no_track)
            bottomSheetPreviewSubtitle.text = ""
        }
    }

    /**
     * Mod (home redesign): dock tab selection. The selected tab
     * stretches to about twice the width and shows its label;
     * weights animate over 350ms with cubic-bezier(0.2, 0, 0, 1)
     * (EB mock). Colours come from Material You theme attrs.
     */
    fun applyDockTabState(index: Int, animate: Boolean = true) {
        selectedDockTab = index
        val selectedBg = AppCompatResources.getDrawable(
            context, R.drawable.bg_dock_tab_selected
        )
        val onSelected = MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSecondaryContainer
        )
        val onSurfaceVariant = MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        dockTabs.forEachIndexed { i, tab ->
            val selected = i == index
            tab.background = if (selected) selectedBg?.constantState?.newDrawable() else null
            dockTabLabels[i].visibility = if (selected) View.VISIBLE else View.GONE
            dockTabLabels[i].setTextColor(if (selected) onSelected else onSurfaceVariant)
            (tab.getChildAt(0) as? ImageView)?.setColorFilter(
                if (selected) onSelected else onSurfaceVariant
            )
        }
        dockTabAnimator?.cancel()
        val starts = dockTabs.map {
            (it.layoutParams as LayoutParams).weight
        }
        val targets = dockTabs.indices.map { if (it == index) 2f else 1f }
        if (!animate) {
            dockTabs.forEachIndexed { i, tab ->
                (tab.layoutParams as LayoutParams).weight = targets[i]
            }
            requestLayout()
            return
        }
        dockTabAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 350L
            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                dockTabs.forEachIndexed { i, tab ->
                    (tab.layoutParams as LayoutParams).weight =
                        starts[i] + (targets[i] - starts[i]) * f
                }
                requestLayout()
            }
            start()
        }
    }
}
