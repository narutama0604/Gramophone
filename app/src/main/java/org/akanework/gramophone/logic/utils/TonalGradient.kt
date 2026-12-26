/*
 *     Copyright (C) 2026 Gramophone mod contributors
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

package org.akanework.gramophone.logic.utils

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors

/**
 * Mod: Material You tonal gradient derived from the colour scheme of the
 * given context. When the context is wrapped with content-based dynamic
 * colours (see FullBottomSheet), the tones follow the artwork's dominant
 * colour; otherwise they follow the system / static theme.
 *
 * The gradient runs from a brighter, more colourful tone at the top to a
 * darker, calmer tone at the bottom, so text sitting on the lower part
 * keeps roughly the contrast it would have on a plain surface.
 *
 * Kept in one place so other surfaces (e.g. an album detail header) can
 * reuse exactly the same tones.
 */
object TonalGradient {

    /** Number of colour stops: top, middle, bottom. */
    const val STOP_COUNT = 3

    fun isDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /**
     * Returns the [STOP_COUNT] gradient colours (top, middle, bottom) for
     * the colour scheme visible from [context].
     *
     * @param pureDark when true (and in dark mode) the bottom stop is forced
     * to pure black to respect the pure-dark preference.
     */
    fun colors(context: Context, pureDark: Boolean = false): IntArray {
        val dark = isDark(context)
        val primaryContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorPrimaryContainer,
            Color.GRAY
        )
        val secondaryContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSecondaryContainer,
            primaryContainer
        )
        val surface = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurface,
            if (dark) Color.BLACK else Color.WHITE
        )
        val surfaceContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurfaceContainer,
            surface
        )
        val surfaceContainerLowest = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurfaceContainerLowest,
            surface
        )

        // Top: the most colourful tone. In dark mode primaryContainer is a
        // mid-dark saturated tone; in light mode it is a pale tint, so blend
        // in some secondaryContainer for hue variety in both cases.
        val top = ColorUtils.blendARGB(primaryContainer, secondaryContainer, 0.35f)
        // Middle: surface pulled towards the container colour.
        val middle = ColorUtils.blendARGB(
            surface, primaryContainer, if (dark) 0.45f else 0.35f
        )
        // Bottom: darkest stop, still slightly tinted so the gradient does
        // not end in a neutral band. In light mode surfaceContainer is a
        // little darker than surface, which keeps the top-to-bottom
        // darkening direction without hurting text contrast.
        val bottom = when {
            dark && pureDark -> Color.BLACK
            dark -> ColorUtils.blendARGB(surfaceContainerLowest, primaryContainer, 0.18f)
            else -> ColorUtils.blendARGB(surfaceContainer, primaryContainer, 0.22f)
        }
        return intArrayOf(top, middle, bottom)
    }

    /** Creates a top-to-bottom [GradientDrawable] from [colors] stops. */
    fun drawable(colors: IntArray): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors.copyOf()).apply {
            gradientType = GradientDrawable.LINEAR_GRADIENT
            cornerRadius = 0f
        }

    /** Convenience: [colors] for [context] as a ready-to-use drawable. */
    fun drawable(context: Context, pureDark: Boolean = false): GradientDrawable =
        drawable(colors(context, pureDark))
}
