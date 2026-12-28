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

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import androidx.core.view.animation.PathInterpolatorCompat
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
    // Mod (home redesign + dock swipe): dock tabs (home /
    // search / library). One float position (0..2) drives tab
    // widths, labels, pill alpha, colours and the pages above,
    // whether it comes from a tap animation or a finger drag.
    private val dockTabs: List<LinearLayout>
    private val dockTabLabels: List<TextView>
    private val dockTabRow: DockTabRow
    private var dockPosition: Float = 0f
    private var dockAnimator: ValueAnimator? = null
    private var dockDragStartPosition: Float = 0f
    private var dockLabelFullWidths: List<Float>? = null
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
        // Labels must never wrap while their width animates
        // from 0 to full; a wrapped label stacks one character
        // per line and spills out of the 48dp tab.
        dockTabLabels.forEach { label ->
            label.isSingleLine = true
            label.maxLines = 1
            label.ellipsize = null
        }
        dockTabs.forEachIndexed { index, tab ->
            // Every tab carries the pill drawable; its alpha
            // follows the dock position so the pill cross-fades
            // and stretches with the drag instead of switching.
            tab.background = AppCompatResources.getDrawable(
                context, R.drawable.bg_dock_tab_selected
            )?.constantState?.newDrawable()
            tab.setOnClickListener {
                ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
                activity.selectDockTab(index)
            }
        }
        dockTabRow = findViewById(R.id.dock_tab_row)
        dockTabRow.onDragStart = {
            dockAnimator?.cancel()
            dockDragStartPosition = dockPosition
            activity.beginDockInteraction()
        }
        dockTabRow.onDrag = { dxPx ->
            val stepPx = (dockTabRow.width * 0.375f).coerceAtLeast(1f)
            setDockPosition(
                (dockDragStartPosition + dxPx / stepPx).coerceIn(0f, 2f)
            )
        }
        dockTabRow.onDragEnd = { velocityXPxPerSec ->
            val stepPx = (dockTabRow.width * 0.375f).coerceAtLeast(1f)
            val projected = dockPosition + velocityXPxPerSec / stepPx * 0.18f
            val target = kotlin.math.round(projected).toInt().coerceIn(0, 2)
            ViewCompat.performHapticFeedback(
                dockTabRow, HapticFeedbackConstantsCompat.CONTEXT_CLICK
            )
            activity.selectDockTab(target)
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
     * Mod (dock swipe): entry point kept for MainActivity.
     * Animated switches run 550ms with the mock's
     * cubic-bezier(.22, 1.18, .36, 1) - a slight overshoot
     * that settles smoothly instead of snapping.
     */
    fun applyDockTabState(index: Int, animate: Boolean = true) {
        if (!animate) {
            dockAnimator?.cancel()
            dockPosition = index.toFloat()
            settleDockWeights(index)
            activity.setDockPagePosition(dockPosition, settle = true)
            return
        }
        animateDockTo(index)
    }

    private fun animateDockTo(index: Int) {
        dockAnimator?.cancel()
        val distance = kotlin.math.abs(index - dockPosition)
        if (distance < 0.001f) {
            settleDock(index)
            return
        }
        // Full 550ms for a whole tab step (mock timing); a
        // short snap-back after a drag is proportionally
        // quicker but never abrupt.
        val duration = (550f * distance.coerceIn(0.4f, 1f)).toLong()
        dockAnimator = ValueAnimator.ofFloat(dockPosition, index.toFloat()).apply {
            this.duration = duration
            interpolator = PathInterpolatorCompat.create(0.22f, 1.18f, 0.36f, 1f)
            addUpdateListener { setDockPosition(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!cancelled) settleDock(index)
                }
            })
            start()
        }
    }

    private fun settleDock(index: Int) {
        dockPosition = index.toFloat()
        settleDockWeights(index)
        activity.onDockTabSettled(index)
    }

    /** Resting state: weights (not pixels) so rotation works. */
    private fun settleDockWeights(index: Int) {
        val density = resources.displayMetrics.density
        val labelFull = dockLabelWidths()
        dockTabs.forEachIndexed { i, tab ->
            val selected = i == index
            val lp = tab.layoutParams as LayoutParams
            lp.width = 0
            lp.weight = if (selected) 2f else 1f
            tab.background?.alpha = if (selected) 255 else 0
            val label = dockTabLabels[i]
            val llp = label.layoutParams as LayoutParams
            llp.width = if (selected) labelFull[i].toInt() else 0
            llp.marginStart = if (selected) (8f * density).toInt() else 0
            label.visibility = if (selected) View.VISIBLE else View.GONE
            label.alpha = 1f
        }
        applyDockColours(index.toFloat())
        dockTabRow.requestLayout()
    }

    private fun setDockPosition(position: Float) {
        dockPosition = position
        applyDockVisuals(position)
        activity.setDockPagePosition(position, settle = false)
    }

    private fun dockLabelWidths(): List<Float> {
        dockLabelFullWidths?.let { if (it.all { w -> w > 0f }) return it }
        val widths = dockTabLabels.map { label ->
            label.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            label.measuredWidth.toFloat()
        }
        dockLabelFullWidths = widths
        return widths
    }

    private fun applyDockColours(position: Float) {
        val onSelected = MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSecondaryContainer
        )
        val onSurfaceVariant = MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        dockTabs.forEachIndexed { i, tab ->
            val frac = (1f - kotlin.math.abs(position - i)).coerceIn(0f, 1f)
            val colour = ColorUtils.blendARGB(onSurfaceVariant, onSelected, frac)
            dockTabLabels[i].setTextColor(colour)
            (tab.getChildAt(0) as? ImageView)?.setColorFilter(colour)
        }
    }

    /**
     * Mock behaviour, driven by the float position: the tab
     * nearest the position stretches toward twice the width,
     * its label grows from max-width 0 with margin and alpha
     * in sync, and the pill alpha cross-fades. Works the
     * same mid-animation and mid-drag.
     */
    private fun applyDockVisuals(position: Float) {
        val row = dockTabRow
        if (row.width == 0) return
        val density = resources.displayMetrics.density
        val labelFull = dockLabelWidths()
        val margins = dockTabs.sumOf {
            val lp = it.layoutParams as LayoutParams
            lp.marginStart + lp.marginEnd
        }
        val available = row.width - row.paddingStart - row.paddingEnd - margins
        val fracs = dockTabs.indices.map {
            (1f - kotlin.math.abs(position - it)).coerceIn(0f, 1f)
        }
        val weights = fracs.map { 1f + it }
        val totalWeight = weights.sum()
        dockTabs.forEachIndexed { i, tab ->
            val frac = fracs[i]
            val lp = tab.layoutParams as LayoutParams
            lp.weight = 0f
            lp.width = (available * weights[i] / totalWeight).toInt()
            tab.background?.alpha = (255f * frac).toInt()
            val label = dockTabLabels[i]
            val llp = label.layoutParams as LayoutParams
            llp.width = (labelFull[i] * frac).toInt()
            llp.marginStart = (8f * density * frac).toInt()
            label.visibility = if (frac > 0.01f) View.VISIBLE else View.GONE
            label.alpha = frac
        }
        applyDockColours(position)
        row.requestLayout()
    }
}
