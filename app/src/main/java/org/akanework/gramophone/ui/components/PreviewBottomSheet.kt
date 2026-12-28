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
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import coil3.dispose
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
    private var dockTabSpring: androidx.dynamicanimation.animation.SpringAnimation? = null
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
        // LayoutTransition would fight the tab stretch animation.
        layoutTransition = null
        findViewById<View>(R.id.dock_tab_row).let {
            (it as? android.view.ViewGroup)?.layoutTransition = null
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
        val onSelected = MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSecondaryContainer
        )
        val onSurfaceVariant = MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        dockTabSpring?.cancel()
        val targets = dockTabs.indices.map { if (it == index) 2f else 1f }
        val row = dockTabs.first().parent as? View
        val density = resources.displayMetrics.density
        // EB mock: label max-width 0 -> 90px and margin-left 0 -> 8px
        // transition together with the tab flex, background colour
        // included. Measure each label's natural width up front.
        val labelFull = dockTabLabels.map { label ->
            label.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            label.measuredWidth.toFloat()
        }
        fun applyFrame(f: Float) {
            val clamped = f.coerceIn(0f, 1f)
            dockTabs.forEachIndexed { i, tab ->
                val selected = i == index
                val lp = tab.layoutParams as LayoutParams
                val startW = startWidths[i]
                lp.weight = 0f
                lp.width = (startW + (targetWidths[i] - startW) * f).toInt()
                val label = dockTabLabels[i]
                val llp = label.layoutParams as LayoutParams
                val from = labelStartWidths[i]
                val to = if (selected) labelFull[i] else 0f
                llp.width = (from + (to - from) * clamped).toInt()
                llp.marginStart = ((from + (to - from) * clamped) /
                    (labelFull[i].coerceAtLeast(1f)) * 8f * density).toInt()
                label.visibility =
                    if (llp.width > 0 || selected) View.VISIBLE else View.GONE
                label.alpha = if (selected) clamped else 1f - clamped
                tab.background?.alpha =
                    if (selected) (255 * clamped).toInt() else (255 * (1f - clamped)).toInt()
            }
            row?.requestLayout()
        }
        // Backgrounds: selected gets the pill (fades in), previously
        // selected keeps its pill while it fades out.
        dockTabs.forEachIndexed { i, tab ->
            if (i == index && tab.background == null) {
                tab.background = AppCompatResources.getDrawable(
                    context, R.drawable.bg_dock_tab_selected
                )?.constantState?.newDrawable()
            }
            val label = dockTabLabels[i]
            label.setTextColor(if (i == index) onSelected else onSurfaceVariant)
            (tab.getChildAt(0) as? ImageView)?.setColorFilter(
                if (i == index) onSelected else onSurfaceVariant
            )
        }
        if (!animate || row == null || row.width == 0) {
            dockTabs.forEachIndexed { i, tab ->
                val lp = tab.layoutParams as LayoutParams
                lp.width = 0
                lp.weight = targets[i]
                tab.background?.alpha = 255
                if (i != index) tab.background = null
                val label = dockTabLabels[i]
                val llp = label.layoutParams as LayoutParams
                llp.width = if (i == index) labelFull[i].toInt() else 0
                llp.marginStart = if (i == index) (8f * density).toInt() else 0
                label.visibility = if (i == index) View.VISIBLE else View.GONE
                label.alpha = 1f
            }
            row?.requestLayout()
            return
        }
        val margins = dockTabs.sumOf {
            val lp = it.layoutParams as LayoutParams
            lp.marginStart + lp.marginEnd
        }
        val available = row.width - row.paddingStart - row.paddingEnd - margins
        val totalWeight = targets.sum()
        startWidths = dockTabs.map { it.width.toFloat() }
        targetWidths = targets.map { available * it / totalWeight }
        labelStartWidths = dockTabLabels.mapIndexed { i, label ->
            val w = (label.layoutParams as LayoutParams).width
            when {
                w >= 0 -> w.toFloat()
                label.visibility == View.VISIBLE -> labelFull[i]
                else -> 0f
            }
        }
        // Material 3 Expressive spring motion (mock timing was
        // 350ms cubic-bezier(0.2,0,0,1); spring gives the same
        // settle feel with a slight overshoot).
        val holder = androidx.dynamicanimation.animation.FloatValueHolder(0f)
        dockTabSpring = androidx.dynamicanimation.animation.SpringAnimation(holder).apply {
            spring = androidx.dynamicanimation.animation.SpringForce(1f).apply {
                stiffness = 380f
                dampingRatio = 0.78f
            }
            addUpdateListener { _, value, _ -> applyFrame(value) }
            addEndListener { _, _, _, _ ->
                dockTabs.forEachIndexed { i, tab ->
                    val lp = tab.layoutParams as LayoutParams
                    lp.width = 0
                    lp.weight = targets[i]
                    if (i != index) tab.background = null
                    else tab.background?.alpha = 255
                    val label = dockTabLabels[i]
                    label.alpha = 1f
                    if (i != index) label.visibility = View.GONE
                }
                row.requestLayout()
            }
            start()
        }
    }

    private var startWidths: List<Float> = listOf(0f, 0f, 0f)
    private var targetWidths: List<Float> = listOf(0f, 0f, 0f)
    private var labelStartWidths: List<Float> = listOf(0f, 0f, 0f)
}
