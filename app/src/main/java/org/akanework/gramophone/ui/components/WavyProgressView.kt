/*
 *     Gramophone mod (Expressive batch 2): wavy progress bar for the
 *     batch tools, reusing the player's SquigglyProgress drawable.
 *     Gramophone is free software under the GNU General Public
 *     License v3.0 or (at your option) any later version.
 */

package org.akanework.gramophone.ui.components

import android.content.Context
import android.graphics.Canvas
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.google.android.material.color.MaterialColors
import org.akanework.gramophone.R
import kotlin.math.sin

/**
 * Determinate progress with a wavy active track and a flat remainder,
 * plus an indeterminate mode (oscillating wave) for searches.
 * API mirrors the bits of LinearProgressIndicator the batch screens
 * used: [max], [progress] and visibility.
 */
class WavyProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val squiggly = SquigglyProgress().apply {
        // Wave only on the active part; flat track after it.
        transitionEnabled = false
        waveLength = resources.getDimension(R.dimen.media_seekbar_progress_wavelength)
        lineAmplitude = resources.getDimension(R.dimen.media_seekbar_progress_amplitude)
        phaseSpeed = resources.getDimension(R.dimen.media_seekbar_progress_phase)
        strokeWidth = resources.getDimension(R.dimen.media_seekbar_progress_stroke_width)
        setTint(
            MaterialColors.getColor(
                this@WavyProgressView,
                com.google.android.material.R.attr.colorPrimary,
            )
        )
        callback = this@WavyProgressView
    }

    var max: Int = 100
        set(value) {
            field = value.coerceAtLeast(1)
            updateLevel()
        }

    var progress: Int = 0
        set(value) {
            field = value.coerceIn(0, max)
            isIndeterminate = false
            updateLevel()
        }

    var isIndeterminate: Boolean = false
        set(value) {
            field = value
            updateLevel()
            invalidate()
        }

    private fun updateLevel() {
        if (!isIndeterminate) {
            squiggly.level = (progress.toFloat() / max * 10_000).toInt()
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val inset = (squiggly.lineAmplitude + squiggly.strokeWidth).toInt()
        squiggly.setBounds(paddingLeft + inset, 0, w - paddingRight - inset, h)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        // SquigglyProgress invalidates itself every frame while
        // animating, so only animate while actually shown.
        squiggly.animate = visibility == VISIBLE && isShown
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        squiggly.animate = visibility == VISIBLE && isShown
    }

    override fun onDetachedFromWindow() {
        squiggly.animate = false
        super.onDetachedFromWindow()
    }

    override fun verifyDrawable(who: android.graphics.drawable.Drawable): Boolean =
        who === squiggly || super.verifyDrawable(who)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (isIndeterminate) {
            val t = SystemClock.uptimeMillis() / 1400.0
            val fraction = (sin(t * Math.PI * 2) * 0.5 + 0.5).toFloat()
            squiggly.level = (fraction * 10_000).toInt()
            postInvalidateOnAnimation()
        }
        squiggly.draw(canvas)
    }
}
