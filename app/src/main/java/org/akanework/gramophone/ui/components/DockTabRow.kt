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
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * Mod (dock swipe): tab row that can be dragged horizontally.
 * A plain tap still reaches the child tabs' click listeners;
 * once the finger moves horizontally past the touch slop the
 * row takes over, reports the drag distance, and on release
 * reports the fling velocity so the caller can snap to the
 * nearest tab. Vertical movement is left to the bottom sheet.
 */
class DockTabRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    var onDragStart: (() -> Unit)? = null
    var onDrag: ((dxPx: Float) -> Unit)? = null
    var onDragEnd: ((velocityXPxPerSec: Float) -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var velocityTracker: VelocityTracker? = null

    private fun beginTracking(event: MotionEvent) {
        downX = event.x
        downY = event.y
        dragging = false
        velocityTracker?.recycle()
        velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
    }

    private fun maybeStartDrag(event: MotionEvent): Boolean {
        if (dragging) return true
        val dx = event.x - downX
        val dy = event.y - downY
        if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.2f) {
            dragging = true
            // Keep the bottom sheet from stealing the gesture.
            parent?.requestDisallowInterceptTouchEvent(true)
            onDragStart?.invoke()
            return true
        }
        return false
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginTracking(event)
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (maybeStartDrag(event)) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.recycle()
                velocityTracker = null
                dragging = false
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Touch landed on a gap between tabs.
                if (velocityTracker == null) beginTracking(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (maybeStartDrag(event)) {
                    onDrag?.invoke(event.x - downX)
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    velocityTracker?.addMovement(event)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val velocity = velocityTracker?.xVelocity ?: 0f
                    dragging = false
                    velocityTracker?.recycle()
                    velocityTracker = null
                    onDragEnd?.invoke(velocity)
                    return true
                }
                velocityTracker?.recycle()
                velocityTracker = null
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    onDragEnd?.invoke(0f)
                }
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return super.onTouchEvent(event)
    }
}
