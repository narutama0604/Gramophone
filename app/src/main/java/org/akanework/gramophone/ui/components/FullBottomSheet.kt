/*
 *     Copyright (C) 2023 Akane Foundation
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
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.provider.Settings
import android.text.format.DateFormat
import android.util.AttributeSet
import android.view.AbsSavedState
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.animation.PathInterpolator
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.ViewPropertyAnimator
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.TooltipCompat
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.animation.addListener
import androidx.core.animation.doOnEnd
import androidx.core.content.edit
import androidx.core.graphics.Insets
import androidx.core.graphics.TypefaceCompat
import androidx.core.os.BundleCompat
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isInvisible
import androidx.core.widget.NestedScrollView
import androidx.core.widget.TextViewCompat
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.ViewModel
import androidx.media3.common.C
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.Log
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.preference.PreferenceManager
import coil3.asDrawable
import coil3.dispose
import coil3.imageLoader
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowConversionToBitmap
import coil3.request.allowHardware
import coil3.request.error
import coil3.size.Scale
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.slider.Slider
import com.google.common.util.concurrent.Futures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.akanework.gramophone.R
import org.akanework.gramophone.logic.GramophonePlaybackService
import org.akanework.gramophone.logic.clone
import org.akanework.gramophone.logic.dpToPx
import org.akanework.gramophone.logic.fadInAnimation
import org.akanework.gramophone.logic.fadOutAnimation
import org.akanework.gramophone.logic.getAudioFormat
import org.akanework.gramophone.logic.getBooleanStrict
import org.akanework.gramophone.logic.getIntStrict
import org.akanework.gramophone.logic.getLyrics
import org.akanework.gramophone.logic.getTimer
import org.akanework.gramophone.logic.playOrPause
import org.akanework.gramophone.logic.setTextAnimation
import org.akanework.gramophone.logic.setTimer
import org.akanework.gramophone.logic.startAnimation
import org.akanework.gramophone.logic.utils.AudioFormatDetector
import org.akanework.gramophone.logic.utils.AudioFormatDetector.AudioFormatInfo
import org.akanework.gramophone.logic.utils.AudioFormatDetector.AudioQuality
import org.akanework.gramophone.logic.utils.AudioFormatDetector.SpatialFormat
import org.akanework.gramophone.logic.utils.CalculationUtils
import org.akanework.gramophone.logic.utils.ColorUtils
import org.akanework.gramophone.logic.utils.Flags
import org.akanework.gramophone.logic.utils.TonalGradient
import org.akanework.gramophone.ui.MainActivity
import org.akanework.gramophone.ui.fragments.ArtistSubFragment
import org.akanework.gramophone.ui.fragments.DetailDialogFragment
import org.akanework.gramophone.ui.fragments.GeneralSubFragment
import uk.akane.libphonograph.items.albumId
import uk.akane.libphonograph.items.artistId
import uk.akane.libphonograph.manipulator.PlaylistSerializer.Entry
import kotlin.math.max
import kotlin.math.min

@SuppressLint("NotifyDataSetChanged")
class FullBottomSheet
    (context: Context, attrs: AttributeSet?, defStyleAttr: Int, defStyleRes: Int) :
    ConstraintLayout(context, attrs, defStyleAttr, defStyleRes), Player.Listener,
    SharedPreferences.OnSharedPreferenceChangeListener, MaterialButton.OnCheckedChangeListener {
    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) :
            this(context, attrs, defStyleAttr, 0)

    constructor(context: Context, attrs: AttributeSet?) : this(context, attrs, 0)

    private val activity
        get() = context as MainActivity
    private val instance: MediaBrowser?
        get() = activity.getPlayer()
    var minimize: (() -> Unit)? = null

    private val viewModel by activity.viewModels<MyViewModel>()
    private var wrappedContext: Context? = null
    private var currentJob: CoroutineScope? = null
    private var currentDisposable: Disposable? = null
    private var isUserTracking = false
    private var runnableRunning = false
    private var firstTime = false
    private var enableQualityInfo = false

    private val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
    private var currentFormat: AudioFormatDetector.AudioFormats? = null

    companion object {
        const val SLIDER_UPDATE_INTERVAL: Long = 100
        const val BACKGROUND_COLOR_TRANSITION_SEC: Long = 300
    }

    private val touchListener =
        object : SeekBar.OnSeekBarChangeListener, Slider.OnSliderTouchListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dest = instance?.mediaMetadata?.durationMs
                    if (dest != null) {
                        bottomSheetFullPosition.text =
                            CalculationUtils.convertDurationToTimeStamp((progress.toLong()))
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserTracking = true
                progressDrawable.animate = false
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val mediaId = instance?.currentMediaItem
                if (mediaId != null) {
                    if (seekBar != null) {
                        instance?.seekTo((seekBar.progress.toLong()))
                        bottomSheetFullLyricView.updateLyricPositionFromPlaybackPos()
                    }
                }
                isUserTracking = false
                progressDrawable.animate =
                    instance?.isPlaying == true || instance?.playWhenReady == true
            }

            override fun onStartTrackingTouch(slider: Slider) {
                isUserTracking = true
            }

            override fun onStopTrackingTouch(slider: Slider) {
                val mediaId = instance?.currentMediaItem
                if (mediaId != null) {
                    instance?.seekTo((slider.value.toLong()))
                    bottomSheetFullLyricView.updateLyricPositionFromPlaybackPos()
                }
                isUserTracking = false
            }
        }
    private val formatUpdateRunnable = Runnable {
        updateQualityIndicators(
            if (enableQualityInfo)
                AudioFormatDetector.detectAudioFormat(currentFormat) else null
        )
    }
    var visibilityDueToLyrics: Int = VISIBLE
        set(value) {
            if (field != value) {
                field = value
                if (visibilityDueToBottomSheet == VISIBLE) {
                    visibility = value
                }
            }
        }
    var visibilityDueToBottomSheet: Int = GONE
        set(value) {
            if (field != value) {
                field = value
                if (value == VISIBLE) {
                    visibility = visibilityDueToLyrics
                } else {
                    visibility = value
                }
            }
        }
    private val bottomSheetFullCover: TransformableImageView
    private val bottomSheetFullTitle: TextView
    private val bottomSheetFullSubtitle: TextView
    private val bottomSheetFullControllerButton: MaterialButton
    private val bottomSheetFullNextButton: MaterialButton
    private val bottomSheetFullPreviousButton: MaterialButton
    private val bottomSheetFullDuration: TextView
    private val bottomSheetFullPosition: TextView
    private val bottomSheetFullQualityDetails: TextView
    private val bottomSheetActionBar: View
    // Mod: tonal gradient background (replaces blurred artwork). The
    // gradient lives on this root view so it covers the full height,
    // including below the floating toolbar, with no band at the bottom.
    private val playerGradientDrawable: GradientDrawable
    private val floatingToolbarDrawable: GradientDrawable
    private var currentGradientColors: IntArray
    private var currentPillColor: Int = Color.TRANSPARENT
    private var currentPrevNextBackgroundColor: Int = Color.TRANSPARENT
    private var currentToggleBackgroundColor: Int = Color.TRANSPARENT
    private val bottomSheetShuffleButton: MaterialButton
    private val bottomSheetLoopButton: MaterialButton
    private val bottomSheetPlaylistButton: MaterialButton
    private val bottomSheetTimerButton: MaterialButton
    private val bottomSheetPlaybackSpeedButton: MaterialButton
    private val bottomSheetFavoriteButton: MaterialButton
    private val bottomSheetLyricButton: MaterialButton
    private val bottomSheetFullSeekBar: SeekBar
    private val bottomSheetFullSlider: Slider
    private val bottomSheetFullCoverFrame: MaterialCardView
    private val bottomSheetSliderFrame: View
    private val bottomSheetDurationFrame: View
    // Mod (lyrics redesign): shared-element-style lyrics open/close state.
    var isLyricsOpen: Boolean = false
        private set
    private var lyricsAnimator: ValueAnimator? = null
    private var lyricsAnimGeneration = 0
    private var lastLyricsLayoutWidth = -1
    private var lastLyricsLayoutHeight = -1
    val bottomSheetFullLyricView: LyricsView by lazy { (parent as ViewGroup).findViewById(R.id.lyric_frame)!! }
    private val progressDrawable: SquigglyProgress
    private var pqs: PlaylistQueueSheet? = null

    init {
        inflate(context, R.layout.full_player, this)
        bottomSheetFullCoverFrame = findViewById(R.id.album_cover_frame)
        bottomSheetFullCover = findViewById(R.id.full_sheet_cover)
        bottomSheetFullTitle = findViewById(R.id.full_song_name)
        bottomSheetFullSubtitle = findViewById(R.id.full_song_artist)
        bottomSheetFullPreviousButton = findViewById(R.id.sheet_previous_song)
        bottomSheetFullControllerButton = findViewById(R.id.sheet_mid_button)
        bottomSheetFullNextButton = findViewById(R.id.sheet_next_song)
        bottomSheetFullPosition = findViewById(R.id.position)
        bottomSheetFullDuration = findViewById(R.id.duration)
        bottomSheetFullSeekBar = findViewById(R.id.slider_squiggly)
        bottomSheetFullSlider = findViewById(R.id.slider_vert)
        bottomSheetActionBar = findViewById(R.id.actionBar)
        bottomSheetShuffleButton = findViewById(R.id.sheet_random)
        bottomSheetLoopButton = findViewById(R.id.sheet_loop)
        bottomSheetTimerButton = findViewById(R.id.timer)
        bottomSheetPlaybackSpeedButton = findViewById(R.id.playback_speed)
        bottomSheetFavoriteButton = findViewById(R.id.favor)
        bottomSheetPlaylistButton = findViewById(R.id.playlist)
        bottomSheetLyricButton = findViewById(R.id.lyrics)
        bottomSheetFullQualityDetails = findViewById(R.id.quality_details)
        bottomSheetSliderFrame = findViewById(R.id.slider)
        bottomSheetDurationFrame = findViewById(R.id.duration_frame)
        // Mod: connected button-group shapes + press scale animation.
        applyConnectedPlaybackShapes()
        listOf(
            bottomSheetShuffleButton, bottomSheetFullPreviousButton,
            bottomSheetFullControllerButton, bottomSheetFullNextButton,
            bottomSheetLoopButton, bottomSheetLyricButton,
            bottomSheetTimerButton, bottomSheetPlaybackSpeedButton,
            bottomSheetPlaylistButton
        ).forEach { addPressScaleAnimation(it) }
        refreshSettings(null)
        prefs.registerOnSharedPreferenceChangeListener(this)
        activity.controllerViewModel.customCommandListeners.addCallback(activity.lifecycle) { _, command, _ ->
            when (command.customAction) {
                GramophonePlaybackService.SERVICE_TIMER_CHANGED -> updateTimer()

                GramophonePlaybackService.SERVICE_GET_LYRICS -> {
                    val parsedLyrics = instance?.getLyrics()
                    bottomSheetFullLyricView.updateLyrics(parsedLyrics)
                }

                GramophonePlaybackService.SERVICE_GET_AUDIO_FORMAT -> {
                    val format = instance?.getAudioFormat()
                    this.currentFormat = format
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                        !handler.hasCallbacks(formatUpdateRunnable)
                    ) {
                        // TODO: is 300ms long enough wait for stuff like bitrate? 100ms isn't.
                        handler.postDelayed(formatUpdateRunnable, 300)
                    }
                }

                else -> {
                    return@addCallback Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
                }
            }
            return@addCallback Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        val seekBarProgressWavelength =
            context.resources
                .getDimensionPixelSize(R.dimen.media_seekbar_progress_wavelength)
                .toFloat()
        val seekBarProgressAmplitude =
            context.resources
                .getDimensionPixelSize(R.dimen.media_seekbar_progress_amplitude)
                .toFloat()
        val seekBarProgressPhase =
            context.resources
                .getDimensionPixelSize(R.dimen.media_seekbar_progress_phase)
                .toFloat()
        val seekBarProgressStrokeWidth =
            context.resources
                .getDimensionPixelSize(R.dimen.media_seekbar_progress_stroke_width)
                .toFloat()

        bottomSheetFullSeekBar.progressDrawable = SquigglyProgress().also {
            progressDrawable = it
            it.waveLength = seekBarProgressWavelength
            it.lineAmplitude = seekBarProgressAmplitude
            it.phaseSpeed = seekBarProgressPhase
            it.strokeWidth = seekBarProgressStrokeWidth
            it.transitionEnabled = true
            it.animate = false
        }

        bottomSheetFullCover.setOnClickListener {
            activity.startFragment(DetailDialogFragment()) {
                putString("Id", instance?.currentMediaItem?.mediaId)
            }
        }

        bottomSheetFullTitle.setOnClickListener {
            minimize?.invoke()
            activity.startFragment(GeneralSubFragment()) {
                putString("Id", instance?.currentMediaItem?.mediaMetadata?.albumId?.toString())
                putInt("Item", R.id.album)
            }
        }

        if (Flags.FORMAT_INFO_DIALOG) {
            bottomSheetFullQualityDetails.setOnClickListener {
                showSignalChainDialog()
            }
        }

        bottomSheetFullSubtitle.setOnClickListener {
            minimize?.invoke()
            activity.startFragment(ArtistSubFragment()) {
                putString("Id", instance?.currentMediaItem?.mediaMetadata?.artistId?.toString())
                putInt("Item", R.id.artist)
            }
        }

        bottomSheetTimerButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            val t = instance?.getTimer()
            val currentText = if (t?.first != null) context.getString(R.string.timer_expiry,
                DateFormat.getTimeFormat(context).format(System.currentTimeMillis() + t.first!!)
            ) else if (t?.second == true) context.getString(R.string.timer_expiry_end_of_this_song)
            else null
            if (currentText != null) {
                val dialog = MaterialAlertDialogBuilder(wrappedContext ?: context)
                    .setTitle(R.string.timer)
                    .setView(R.layout.dialog_sleep_timer_active)
                    .setNeutralButton(R.string.unset)  { _, _ ->
                        instance?.setTimer(0, false)
                    }
                    .setPositiveButton(android.R.string.ok) { _, _ -> }
                    .show()
                dialog.findViewById<TextView>(R.id.textView)!!.text = currentText
                dialog.findViewById<MaterialButton>(R.id.checkBox)!!.let {
                    if (t!!.first == null) {
                        it.visibility = GONE
                    } else {
                        it.isChecked = t.second
                        it.addOnCheckedChangeListener { _, value ->
                            val newTime = instance?.getTimer()
                            instance?.setTimer(newTime?.first ?: 0, value)
                        }
                    }
                }
            } else {
                showSleepTimerSheet()
            }
        }

        bottomSheetLoopButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            instance?.repeatMode = when (instance?.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_OFF
                else -> throw IllegalStateException()
            }
        }

        bottomSheetPlaybackSpeedButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            if (instance != null)
                showPlaybackSpeedDialog()
        }

        bottomSheetFavoriteButton.addOnCheckedChangeListener(this)

        bottomSheetPlaylistButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            if (instance != null)
                pqs = PlaylistQueueSheet(wrappedContext ?: context, activity).also { it.show() }
        }
        bottomSheetFullControllerButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            instance?.playOrPause()
        }
        bottomSheetFullPreviousButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            instance?.seekToPrevious()
        }
        bottomSheetFullPreviousButton.setOnLongClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.LONG_PRESS)
            instance?.seekBack()
            true
        }
        bottomSheetFullNextButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            instance?.seekToNext()
        }
        bottomSheetFullNextButton.setOnLongClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.LONG_PRESS)
            instance?.seekForward()
            true
        }
        bottomSheetShuffleButton.addOnCheckedChangeListener { _, isChecked ->
            instance?.shuffleModeEnabled = isChecked
        }

        bottomSheetFullSlider.addOnChangeListener { _, value, isUser ->
            if (isUser) {
                val dest = instance?.mediaMetadata?.durationMs
                if (dest != null) {
                    bottomSheetFullPosition.text =
                        CalculationUtils.convertDurationToTimeStamp((value).toLong())
                }
            }
        }

        bottomSheetFullSeekBar.setOnSeekBarChangeListener(touchListener)
        bottomSheetFullSlider.addOnSliderTouchListener(touchListener)

        bottomSheetLyricButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
            setLyricsOpen(!isLyricsOpen)
        }

        bottomSheetShuffleButton.setOnClickListener {
            ViewCompat.performHapticFeedback(it, HapticFeedbackConstantsCompat.CONTEXT_CLICK)
        }

        val colorSecondaryContainer =
            MaterialColors.getColor(
                context,
                com.google.android.material.R.attr.colorSecondaryContainer,
                -1
            )
        val colorSurface = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurface,
            -1
        )
        val colorContrastFainted = ColorUtils.getColor(
            colorSecondaryContainer,
            ColorUtils.ColorType.COLOR_CONTRAST_FAINTED,
            context
        )
        // Mod: initial tonal gradient, floating toolbar pill and connected
        // playback button backgrounds from the current theme. Track changes
        // re-derive these from the artwork in applyColorScheme().
        val pureDark = prefs.getBoolean("pureDark", false) && TonalGradient.isDark(context)
        currentGradientColors = TonalGradient.colors(context, pureDark)
        playerGradientDrawable = TonalGradient.drawable(currentGradientColors)
        background = playerGradientDrawable
        val colorSurfaceContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurfaceContainer,
            colorSurface
        )
        val colorSurfaceContainerHigh = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurfaceContainerHigh,
            colorSurface
        )
        val colorOutlineVariant = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOutlineVariant,
            colorSurface
        )
        currentPillColor = colorSurfaceContainerHigh
        floatingToolbarDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 28.dpToPx(context).toFloat()
            setColor(currentPillColor)
            setStroke(
                1.dpToPx(context),
                androidx.core.graphics.ColorUtils.setAlphaComponent(colorOutlineVariant, 90)
            )
        }
        bottomSheetActionBar.background = floatingToolbarDrawable
        currentPrevNextBackgroundColor = androidx.core.graphics.ColorUtils.blendARGB(
            colorSurfaceContainerHigh, colorSecondaryContainer, 0.45f
        )
        bottomSheetFullPreviousButton.backgroundTintList =
            ColorStateList.valueOf(currentPrevNextBackgroundColor)
        bottomSheetFullNextButton.backgroundTintList =
            ColorStateList.valueOf(currentPrevNextBackgroundColor)
        currentToggleBackgroundColor = colorSurfaceContainer
        bottomSheetShuffleButton.backgroundTintList =
            toggleBackgroundStateList(currentToggleBackgroundColor, colorSecondaryContainer)
        bottomSheetLoopButton.backgroundTintList =
            toggleBackgroundStateList(currentToggleBackgroundColor, colorSecondaryContainer)
        bottomSheetFullSlider.trackInactiveTintList = ColorStateList.valueOf(colorContrastFainted)

        activity.controllerViewModel.addRecreationalPlayerListener(activity.lifecycle, this) {
            firstTime = true
            updateTimer()
            onRepeatModeChanged(instance?.repeatMode ?: Player.REPEAT_MODE_OFF)
            onShuffleModeEnabledChanged(instance?.shuffleModeEnabled == true)
            onPlaybackStateChanged(instance?.playbackState ?: Player.STATE_IDLE)
            onMediaItemTransition(
                instance?.currentMediaItem,
                Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
            )
            onMediaMetadataChanged(instance?.mediaMetadata ?: MediaMetadata.EMPTY)
            firstTime = false
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val colorPrimary =
            MaterialColors.getColor(
                context,
                androidx.appcompat.R.attr.colorPrimary,
                -1
            )
        // Mod (lyrics redesign): the lyrics overlay is transparent and
        // inset between header and controls; the player's tonal
        // gradient (artwork-derived) shows through behind it.
        bottomSheetFullLyricView.background = null
        bottomSheetFullLyricView.updateTextColor(
            androidx.core.graphics.ColorUtils.compositeColors(
                androidx.core.graphics.ColorUtils.setAlphaComponent(colorPrimary, 77),
                currentGradientColors[1]
            ),
            colorPrimary,
            androidx.core.graphics.ColorUtils.compositeColors(
                androidx.core.graphics.ColorUtils.setAlphaComponent(colorPrimary, 200),
                currentGradientColors[1]
            ),
        )
        bottomSheetFullSeekBar.progressTintList = ColorStateList.valueOf(colorPrimary)
    }

    // ---- Mod (lyrics redesign): shared-element-style open/close ----
    // The same views are moved with transforms instead of swapping
    // screens: the cover shrinks into the 44dp header thumbnail, title /
    // artist / heart move to the header, seek bar + prev/play/next move
    // to just above the (unmoving) bottom bar, shuffle/repeat fade out,
    // and the transparent lyrics overlay is inset between header and
    // controls. Transforms (not relayout) keep playback, marquee and
    // button state untouched; geometry is recomputed on size/inset
    // changes while open.

    private fun animationsEnabled(): Boolean =
        Settings.Global.getFloat(
            context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) != 0f

    private fun View.leftInSheet(): Int {
        var x = left
        var p = parent
        while (p is View && p !== this@FullBottomSheet) {
            x += p.left
            p = p.parent
        }
        return x
    }

    private fun View.topInSheet(): Int {
        var y = top
        var p = parent
        while (p is View && p !== this@FullBottomSheet) {
            y += p.top
            p = p.parent
        }
        return y
    }

    /** tx, ty, scaleX, scaleY, alpha targets for every moving view. */
    private fun lyricsTransformTargets(open: Boolean): Map<View, FloatArray> {
        val views = listOf(
            bottomSheetFullCoverFrame, bottomSheetFullTitle, bottomSheetFullSubtitle,
            bottomSheetFavoriteButton, bottomSheetSliderFrame, bottomSheetDurationFrame,
            bottomSheetFullPreviousButton, bottomSheetFullControllerButton,
            bottomSheetFullNextButton, bottomSheetShuffleButton, bottomSheetLoopButton
        )
        if (!open)
            return views.associateWith { floatArrayOf(0f, 0f, 1f, 1f, 1f) }
        fun dp(v: Float) = v.dpToPx(context)
        val headerTop = paddingTop + dp(14f)
        val thumbLeft = paddingLeft + dp(30f)
        val thumbSize = dp(44f)
        val titleLeft = thumbLeft + thumbSize + dp(12f)
        val titleAvailWidth = width - paddingRight - dp(18f) -
            bottomSheetFavoriteButton.width - titleLeft
        val coverScale = if (bottomSheetFullCoverFrame.width > 0)
            thumbSize / bottomSheetFullCoverFrame.width else 1f
        // Bottom stack, anchored to the unmoving bottom bar.
        val playBottom = bottomSheetActionBar.top - dp(10f)
        val playTy = playBottom -
            (bottomSheetFullControllerButton.topInSheet() + bottomSheetFullControllerButton.height)
        val durationBottom = playBottom - bottomSheetFullControllerButton.height - dp(4f)
        val durationTy = durationBottom -
            (bottomSheetDurationFrame.topInSheet() + bottomSheetDurationFrame.height)
        val sliderBottom = durationBottom - bottomSheetDurationFrame.height - dp(2f)
        val sliderTy = sliderBottom -
            (bottomSheetSliderFrame.topInSheet() + bottomSheetSliderFrame.height)
        bottomSheetFullCoverFrame.pivotX = 0f
        bottomSheetFullCoverFrame.pivotY = 0f
        bottomSheetFullTitle.pivotX = 0f
        bottomSheetFullTitle.pivotY = 0f
        bottomSheetFullSubtitle.pivotX = 0f
        bottomSheetFullSubtitle.pivotY = 0f
        return mapOf(
            bottomSheetFullCoverFrame to floatArrayOf(
                thumbLeft - bottomSheetFullCoverFrame.left,
                headerTop - bottomSheetFullCoverFrame.top,
                coverScale, coverScale, 1f
            ),
            bottomSheetFullTitle to floatArrayOf(
                titleLeft - bottomSheetFullTitle.leftInSheet(),
                headerTop + dp(1f) - bottomSheetFullTitle.topInSheet(),
                if (bottomSheetFullTitle.width > 0)
                    (titleAvailWidth / bottomSheetFullTitle.width).coerceIn(0.5f, 0.8f)
                else 0.65f,
                0.65f, 1f
            ),
            bottomSheetFullSubtitle to floatArrayOf(
                titleLeft - bottomSheetFullSubtitle.leftInSheet(),
                headerTop + dp(24f) - bottomSheetFullSubtitle.topInSheet(),
                if (bottomSheetFullSubtitle.width > 0)
                    (titleAvailWidth / bottomSheetFullSubtitle.width).coerceIn(0.5f, 0.85f)
                else 0.76f,
                0.76f, 1f
            ),
            bottomSheetFavoriteButton to floatArrayOf(
                width - paddingRight - dp(18f) - bottomSheetFavoriteButton.width -
                    bottomSheetFavoriteButton.leftInSheet(),
                headerTop + thumbSize / 2 - bottomSheetFavoriteButton.height / 2f -
                    bottomSheetFavoriteButton.topInSheet(),
                1f, 1f, 1f
            ),
            bottomSheetSliderFrame to floatArrayOf(0f, sliderTy, 1f, 1f, 1f),
            bottomSheetDurationFrame to floatArrayOf(0f, durationTy, 1f, 1f, 1f),
            bottomSheetFullPreviousButton to floatArrayOf(0f, playTy, 1f, 1f, 1f),
            bottomSheetFullControllerButton to floatArrayOf(0f, playTy, 1f, 1f, 1f),
            bottomSheetFullNextButton to floatArrayOf(0f, playTy, 1f, 1f, 1f),
            bottomSheetShuffleButton to floatArrayOf(0f, playTy, 1f, 1f, 0f),
            bottomSheetLoopButton to floatArrayOf(0f, playTy, 1f, 1f, 0f)
        )
    }

    private fun updateLyricsOverlayMargins() {
        fun dp(v: Float) = v.dpToPx(context)
        val topMargin = (paddingTop + dp(14f) + dp(44f) + dp(8f)).toInt()
        val playBottom = bottomSheetActionBar.top - dp(10f)
        val sliderBottom = playBottom - bottomSheetFullControllerButton.height - dp(4f) -
            bottomSheetDurationFrame.height - dp(2f)
        val sliderTop = sliderBottom - bottomSheetSliderFrame.height
        val bottomMargin = max(0, (height - sliderTop + dp(6f)).toInt())
        // Mod (lyrics bugfix): inset the overlay *frame* itself, not just
        // the LyricsView inside it. The frame used to stay match_parent
        // over the whole player, so the full-screen layer sat on top of
        // the bottom controls and absorbed their touches (only the
        // slider, which disallows parent interception, still worked).
        // With the frame strictly between header and slider and not
        // clickable/focusable, touches outside it fall through to the
        // player underneath.
        val lyricView = bottomSheetFullLyricView
        val frame = lyricView.parent as? View ?: return
        frame.isClickable = false
        frame.isFocusable = false
        lyricView.isClickable = false
        lyricView.isFocusable = false
        val frameLp = frame.layoutParams as? FrameLayout.LayoutParams ?: return
        if (frameLp.topMargin != topMargin || frameLp.bottomMargin != bottomMargin ||
            frameLp.leftMargin != 0 || frameLp.rightMargin != 0
        ) {
            frameLp.topMargin = topMargin
            frameLp.bottomMargin = bottomMargin
            frameLp.leftMargin = 0
            frameLp.rightMargin = 0
            frame.layoutParams = frameLp
        }
        // The LyricsView fills the (now inset) frame; clear the margins
        // older builds put on it so the inset is not applied twice.
        val viewLp = lyricView.layoutParams as? FrameLayout.LayoutParams
        if (viewLp != null && (viewLp.topMargin != 0 || viewLp.bottomMargin != 0 ||
                viewLp.leftMargin != 0 || viewLp.rightMargin != 0)
        ) {
            viewLp.topMargin = 0
            viewLp.bottomMargin = 0
            viewLp.leftMargin = 0
            viewLp.rightMargin = 0
            lyricView.layoutParams = viewLp
        }
    }

    /** Visual (on-screen) cover corner radius when lyrics are closed. */
    private fun closedCoverVisualRadius(): Float =
        prefs.getIntStrict(
            "album_round_corner",
            context.resources.getInteger(R.integer.round_corner_radius)
        ).dpToPx(context).toFloat()

    /** Visual (on-screen) cover corner radius for the header thumbnail. */
    private fun openCoverVisualRadius(): Float = 8f.dpToPx(context)

    private fun applyLyricsFraction(
        starts: Map<View, FloatArray>, targets: Map<View, FloatArray>, fraction: Float,
        visualRadiusStart: Float, visualRadiusEnd: Float,
        elevationStart: Float, elevationEnd: Float
    ) {
        targets.forEach { (view, target) ->
            val start = starts[view] ?: target
            view.translationX = start[0] + (target[0] - start[0]) * fraction
            view.translationY = start[1] + (target[1] - start[1]) * fraction
            view.scaleX = start[2] + (target[2] - start[2]) * fraction
            view.scaleY = start[3] + (target[3] - start[3]) * fraction
            view.alpha = start[4] + (target[4] - start[4]) * fraction
        }
        // Mod (lyrics bugfix): radius is in the card's unscaled local
        // coordinates, but the whole card is scaled down to the 44dp
        // thumbnail (scale ~0.13), so a plain 8dp radius rendered as
        // ~1dp and the thumbnail looked square. Interpolate the
        // *visual* radius and divide by the current scale so it looks
        // like 8dp when open and like the configured radius when closed,
        // at every point of the animation in both directions.
        val visualRadius =
            visualRadiusStart + (visualRadiusEnd - visualRadiusStart) * fraction
        bottomSheetFullCoverFrame.radius =
            visualRadius / bottomSheetFullCoverFrame.scaleX.coerceAtLeast(0.01f)
        bottomSheetFullCoverFrame.cardElevation =
            elevationStart + (elevationEnd - elevationStart) * fraction
    }

    private fun finishLyricsTransition(open: Boolean) {
        bottomSheetShuffleButton.visibility = if (open) INVISIBLE else VISIBLE
        bottomSheetLoopButton.visibility = if (open) INVISIBLE else VISIBLE
        bottomSheetShuffleButton.isClickable = !open
        bottomSheetLoopButton.isClickable = !open
        // Mod (lyrics bugfix): the controls that stay on the lyrics
        // screen must remain tappable; make that explicit instead of
        // relying on whatever state earlier transitions left behind.
        bottomSheetFullPreviousButton.isClickable = true
        bottomSheetFullControllerButton.isClickable = true
        bottomSheetFullNextButton.isClickable = true
        bottomSheetFavoriteButton.isClickable = true
        bottomSheetLyricButton.isClickable = true
        bottomSheetTimerButton.isClickable = true
        bottomSheetPlaybackSpeedButton.isClickable = true
        bottomSheetPlaylistButton.isClickable = true
        if (!open)
            bottomSheetFullLyricView.visibility = GONE
    }

    private fun applyLyricsTransformsInstant(open: Boolean) {
        if (width == 0 || height == 0) return
        if (open) {
            bottomSheetFullLyricView.visibility = VISIBLE
            bottomSheetFullLyricView.alpha = 1f
            updateLyricsOverlayMargins()
        }
        val targets = lyricsTransformTargets(open)
        val visualRadius = if (open) openCoverVisualRadius() else closedCoverVisualRadius()
        applyLyricsFraction(
            targets, targets, 1f,
            visualRadius, visualRadius,
            if (open) 4f.dpToPx(context) else 18f.dpToPx(context),
            if (open) 4f.dpToPx(context) else 18f.dpToPx(context)
        )
        finishLyricsTransition(open)
    }

    fun setLyricsOpen(open: Boolean, animate: Boolean = true) {
        isLyricsOpen = open
        bottomSheetLyricButton.isChecked = open
        if (width == 0 || height == 0) {
            post { if (isLyricsOpen == open) setLyricsOpen(open, animate = false) }
            return
        }
        val animateEffective = animate && animationsEnabled()
        lyricsAnimator?.cancel()
        val generation = ++lyricsAnimGeneration
        bottomSheetShuffleButton.visibility = VISIBLE
        bottomSheetLoopButton.visibility = VISIBLE
        if (open) {
            bottomSheetFullLyricView.visibility = VISIBLE
            bottomSheetFullLyricView.alpha = 1f
            updateLyricsOverlayMargins()
            bottomSheetFullLyricView.startEntranceAnimation(animateEffective)
        } else {
            bottomSheetFullLyricView.startExitAnimation(animateEffective)
        }
        val targets = lyricsTransformTargets(open)
        val starts = targets.keys.associateWith {
            floatArrayOf(it.translationX, it.translationY, it.scaleX, it.scaleY, it.alpha)
        }
        // Current visual radius (local radius x current scale), so
        // reversing mid-animation does not jump.
        val radiusStart = bottomSheetFullCoverFrame.radius * bottomSheetFullCoverFrame.scaleX
        val radiusEnd = if (open) openCoverVisualRadius() else closedCoverVisualRadius()
        val elevationStart = bottomSheetFullCoverFrame.cardElevation
        val elevationEnd = (if (open) 4f else 18f).dpToPx(context)
        if (!animateEffective) {
            applyLyricsFraction(
                starts, targets, 1f, radiusStart, radiusEnd, elevationStart, elevationEnd
            )
            finishLyricsTransition(open)
            return
        }
        lyricsAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (open) 500L else 350L
            interpolator = PathInterpolator(if (open) 0.2f else 0.3f, 0f, 0f, 1f)
            addUpdateListener {
                applyLyricsFraction(
                    starts, targets, it.animatedValue as Float,
                    radiusStart, radiusEnd, elevationStart, elevationEnd
                )
            }
            doOnEnd {
                if (generation == lyricsAnimGeneration)
                    finishLyricsTransition(open)
            }
            start()
        }
    }

    fun closeLyrics() {
        if (isLyricsOpen)
            setLyricsOpen(false)
    }

    // Mod (lyrics bugfix): title / artist / favourite are transformed
    // into the header, far above their parent (controls). Drawing is
    // fixed with clipChildren=false in full_player.xml, but touch
    // dispatch still only enters controls when the point is inside
    // controls' own bounds, so header taps never reached them. Forward
    // touches that land on their transformed bounds directly.
    private var headerTouchTarget: View? = null

    private fun dispatchToHeaderView(view: View, event: MotionEvent): Boolean {
        val scaleX = view.scaleX.coerceAtLeast(0.01f)
        val scaleY = view.scaleY.coerceAtLeast(0.01f)
        val boundsLeft = view.leftInSheet() + view.translationX + view.pivotX * (1f - scaleX)
        val boundsTop = view.topInSheet() + view.translationY + view.pivotY * (1f - scaleY)
        val copy = MotionEvent.obtain(event)
        copy.setLocation((event.x - boundsLeft) / scaleX, (event.y - boundsTop) / scaleY)
        val handled = view.dispatchTouchEvent(copy)
        copy.recycle()
        return handled
    }

    private fun isPointInHeaderView(view: View, x: Float, y: Float): Boolean {
        if (view.visibility != VISIBLE || view.width == 0 || view.height == 0)
            return false
        val scaleX = view.scaleX.coerceAtLeast(0.01f)
        val scaleY = view.scaleY.coerceAtLeast(0.01f)
        val boundsLeft = view.leftInSheet() + view.translationX + view.pivotX * (1f - scaleX)
        val boundsTop = view.topInSheet() + view.translationY + view.pivotY * (1f - scaleY)
        return x >= boundsLeft && x < boundsLeft + view.width * scaleX &&
            y >= boundsTop && y < boundsTop + view.height * scaleY
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (isLyricsOpen) {
            val target = headerTouchTarget
            if (target != null) {
                val handled = dispatchToHeaderView(target, event)
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                )
                    headerTouchTarget = null
                if (handled)
                    return true
            } else if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                // Mod (lyrics touch fix): forward touches landing on
                // the transformed bottom controls directly, the same
                // way header views are forwarded. The lyrics overlay
                // sits above the full player in z-order and the
                // controls are moved by translation, so normal
                // dispatch never reliably reached them on device
                // (only the slider, which disallows interception,
                // worked). Direct forwarding bypasses both.
                for (view in listOf(
                    bottomSheetFullPreviousButton, bottomSheetFullControllerButton,
                    bottomSheetFullNextButton, bottomSheetSliderFrame,
                    bottomSheetLyricButton, bottomSheetTimerButton,
                    bottomSheetPlaybackSpeedButton, bottomSheetPlaylistButton,
                    bottomSheetFavoriteButton, bottomSheetFullTitle, bottomSheetFullSubtitle
                )) {
                    if (isPointInHeaderView(view, event.x, event.y) &&
                        dispatchToHeaderView(view, event)
                    ) {
                        headerTouchTarget = view
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
            }
        } else if (headerTouchTarget != null) {
            headerTouchTarget = null
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = right - left
        val h = bottom - top
        // Mod (lyrics bugfix): keep the overlay inset in sync with the
        // laid-out controls even when only insets/positions changed
        // (not the sheet size), so it can never drift over the buttons.
        // updateLyricsOverlayMargins() only touches layout params when
        // they actually change, so this cannot loop.
        if (isLyricsOpen && w > 0 && h > 0)
            updateLyricsOverlayMargins()
        if (w != lastLyricsLayoutWidth || h != lastLyricsLayoutHeight) {
            lastLyricsLayoutWidth = w
            lastLyricsLayoutHeight = h
            if (isLyricsOpen && lyricsAnimator?.isRunning != true && w > 0)
                post {
                    if (isLyricsOpen && lyricsAnimator?.isRunning != true)
                        applyLyricsTransformsInstant(true)
                }
        }
    }

    override fun onSaveInstanceState(): Parcelable {
        return Bundle().apply {
            putParcelable("Super", super.onSaveInstanceState())
            putBoolean("Lyrics", isLyricsOpen)
        }
    }

    override fun onRestoreInstanceState(state: Parcelable?) {
        state as Bundle?
        if (state != null) {
            val lyricsWereOpen = state.getBoolean("Lyrics")
            post { setLyricsOpen(lyricsWereOpen, animate = false) }
            super.onRestoreInstanceState(BundleCompat.getParcelable(state, "Super", AbsSavedState::class.java))
        } else {
            super.onRestoreInstanceState(null)
        }
    }

    private fun updateTimer() {
        val t = instance?.getTimer()
        bottomSheetTimerButton.isChecked = t?.first != null || t?.second == true
        TooltipCompat.setTooltipText(
            bottomSheetTimerButton,
            if (t?.first != null) context.getString(
                if (t.second) R.string.timer_expiry_eos else R.string.timer_expiry,
                DateFormat.getTimeFormat(context).format(System.currentTimeMillis() + t.first!!)
            ) else if (t?.second == true) context.getString(R.string.timer_expiry_end_of_this_song)
            else context.getString(R.string.timer)
        )
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (key == "color_accuracy" || key == "content_based_color") {
            if (DynamicColors.isDynamicColorAvailable() &&
                prefs.getBooleanStrict("content_based_color", true)
            ) {
                addColorScheme()
            } else {
                removeColorScheme()
            }
        } else {
            refreshSettings(key)
        }
    }

    private fun refreshSettings(key: String?) {
        if (key == null || key == "default_progress_bar") {
            if (prefs.getBooleanStrict("default_progress_bar", false)) {
                bottomSheetFullSlider.visibility = VISIBLE
                bottomSheetFullSeekBar.visibility = GONE
            } else {
                bottomSheetFullSlider.visibility = GONE
                bottomSheetFullSeekBar.visibility = VISIBLE
            }
        }
        if (key == null || key == "audio_quality_info") {
            enableQualityInfo = prefs.getBooleanStrict("audio_quality_info", false)
            updateQualityIndicators(
                if (enableQualityInfo)
                    AudioFormatDetector.detectAudioFormat(currentFormat) else null
            )
        }
        if (key == null || key == "centered_title") {
            if (prefs.getBooleanStrict("centered_title", false)) {
                bottomSheetFullTitle.gravity = Gravity.CENTER
                bottomSheetFullSubtitle.gravity = Gravity.CENTER
            } else {
                bottomSheetFullTitle.gravity = Gravity.CENTER_HORIZONTAL or Gravity.START
                bottomSheetFullSubtitle.gravity = Gravity.CENTER_HORIZONTAL or Gravity.START
            }
        }
        if (key == null || key == "bold_title") {
            if (prefs.getBooleanStrict("bold_title", true)) {
                bottomSheetFullTitle.typeface = TypefaceCompat.create(context, null, 700, false)
            } else {
                bottomSheetFullTitle.typeface = TypefaceCompat.create(context, null, 400, false)
            }
        }
        if (key == null || key == "album_round_corner") {
            // While lyrics are open the thumbnail keeps its 8dp visual
            // radius; the configured radius applies again on close.
            bottomSheetFullCoverFrame.radius = if (isLyricsOpen)
                openCoverVisualRadius() /
                    bottomSheetFullCoverFrame.scaleX.coerceAtLeast(0.01f)
            else closedCoverVisualRadius()
        }
        if (key == null || key == "cookie_cover") {
            bottomSheetFullCover.setClip(prefs.getBooleanStrict("cookie_cover", false))
        }
    }


    /**
     * Mod: sleep timer bottom sheet. Big tappable number (tap opens the
     * keyboard for free entry, 5-120 min), thick-track slider with a
     * vertical-bar thumb, connected 15/30/60/song-end button group that
     * starts immediately on tap, a large "start in N min" button for the
     * typed/slider value, and the wait-until-song-end switch (the
     * MaterialSwitch default thumb icon shows a check when ON).
     * Input, slider and start-button label stay in sync; empty or
     * out-of-range input disables the start button.
     */
    private fun showSleepTimerSheet() {
        val sheetContext = wrappedContext ?: context
        val sheet = BottomSheetDialog(sheetContext)
        val view = LayoutInflater.from(sheetContext).inflate(R.layout.bottom_sheet_sleep_timer, null)
        sheet.setContentView(view)
        val input = view.findViewById<EditText>(R.id.timer_minutes_input)
        val slider = view.findViewById<Slider>(R.id.timer_slider)
        val chipGroup = view.findViewById<MaterialButtonToggleGroup>(R.id.timer_chip_group)
        val startButton = view.findViewById<MaterialButton>(R.id.timer_start)
        val eosSwitch = view.findViewById<MaterialSwitch>(R.id.timer_eos_switch)
        eosSwitch.isChecked = prefs.getBooleanStrict("lastTimerEos", false)

        // Keyboard handling: the bottom-sheet dialog theme is edge-to-edge
        // (enableEdgeToEdge in ThemeOverlay.App.BottomSheetDialog), so
        // SOFT_INPUT_ADJUST_RESIZE alone does not shrink/move the sheet and
        // the keyboard covers the number input. Set it anyway as a fallback
        // for non-edge-to-edge windows, and do the real work by turning the
        // IME inset into extra bottom padding on the sheet content, which
        // grows the (bottom-anchored) sheet upward above the keyboard.
        // The extra padding is capped so the sheet top stays on screen;
        // the number input sits near the top, so it stays visible even on
        // short screens (lower rows may sit behind the keyboard while
        // typing and come back when it closes).
        sheet.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val basePaddingBottom = view.paddingBottom
        val topGapPx = (24 * sheetContext.resources.displayMetrics.density).toInt()
        var lastImePadding = 0
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            var extra = imeBottom
            val decorHeight = sheet.window?.decorView?.height ?: 0
            if (extra > 0 && decorHeight > 0 && v.height > 0) {
                val contentHeight = v.height - lastImePadding
                val maxExtra = (decorHeight - contentHeight - topGapPx).coerceAtLeast(0)
                extra = minOf(extra, maxExtra)
            }
            lastImePadding = extra
            v.setPadding(
                v.paddingLeft, v.paddingTop, v.paddingRight,
                basePaddingBottom + extra
            )
            insets
        }

        var minutes = 30
        var inputValid = true
        var syncing = false

        fun refresh(syncInput: Boolean) {
            syncing = true
            if (syncInput && input.text.toString() != minutes.toString()) {
                input.setText(minutes.toString())
                input.setSelection(input.text.length)
            }
            slider.value = minutes.coerceIn(5, 120).toFloat()
            syncing = false
            // Highlight the preset matching the current value, if any.
            // This is programmatic only: presets start on tap via click
            // listeners below, so checking here never starts the timer.
            val chipId = if (!inputValid) View.NO_ID else when (minutes) {
                15 -> R.id.timer_chip_15
                30 -> R.id.timer_chip_30
                60 -> R.id.timer_chip_60
                else -> View.NO_ID
            }
            if (chipGroup.checkedButtonId != chipId) {
                if (chipId == View.NO_ID) chipGroup.clearChecked() else chipGroup.check(chipId)
            }
            startButton.text = sheetContext.getString(R.string.timer_start_minutes, minutes)
            startButton.isEnabled = inputValid
        }

        fun startMinutes(value: Int) {
            instance?.setTimer(value * 60 * 1000, eosSwitch.isChecked)
            sheet.dismiss()
        }

        slider.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !syncing) {
                minutes = value.toInt().coerceIn(5, 120)
                inputValid = true
                refresh(syncInput = true)
            }
        }
        // Connected button group: tapping a preset starts right away,
        // including "song end" and including the already-highlighted one
        // (hence click listeners, not a checked-change listener).
        view.findViewById<MaterialButton>(R.id.timer_chip_15)
            .setOnClickListener { startMinutes(15) }
        view.findViewById<MaterialButton>(R.id.timer_chip_30)
            .setOnClickListener { startMinutes(30) }
        view.findViewById<MaterialButton>(R.id.timer_chip_60)
            .setOnClickListener { startMinutes(60) }
        view.findViewById<MaterialButton>(R.id.timer_chip_end)
            .setOnClickListener {
                instance?.setTimer(0, true)
                sheet.dismiss()
            }
        input.addTextChangedListener {
            if (syncing) return@addTextChangedListener
            val parsed = it?.toString()?.toIntOrNull()
            if (parsed != null) {
                minutes = parsed
                inputValid = parsed in 5..120
            } else {
                // Empty (or otherwise unparseable): keep showing the last
                // value on the start button, but do not allow starting.
                inputValid = false
            }
            // Keep the typed text (and cursor) as-is; sync the rest.
            refresh(syncInput = false)
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                input.clearFocus()
                sheet.window?.let { window ->
                    WindowInsetsControllerCompat(window, input)
                        .hide(WindowInsetsCompat.Type.ime())
                }
                true
            } else false
        }
        startButton.setOnClickListener {
            if (inputValid && minutes in 5..120) {
                startMinutes(minutes)
            }
        }
        refresh(syncInput = true)
        sheet.show()
        // Make sure the IME inset listener runs for the initial state too.
        ViewCompat.requestApplyInsets(view)
    }

    /**
     * Mod: audio signal chain as grouped label/value rows with localized
     * section titles, instead of the raw "== ... ==" text dump.
     */
    private fun showSignalChainDialog() {
        val dialogContext = wrappedContext ?: context
        val sections = currentFormat?.prettySections(context)
        val builder = MaterialAlertDialogBuilder(dialogContext)
            .setTitle(R.string.audio_signal_chain)
            .setPositiveButton(android.R.string.ok) { _, _ -> }
        if (sections.isNullOrEmpty()) {
            builder.setMessage(R.string.audio_not_initialized).show()
            return
        }
        val density = dialogContext.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val primary = MaterialColors.getColor(
            dialogContext, androidx.appcompat.R.attr.colorPrimary, Color.GRAY
        )
        val onSurfaceVariant = MaterialColors.getColor(
            dialogContext, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY
        )
        val container = LinearLayout(dialogContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        for ((title, rows) in sections) {
            if (title.isNotEmpty()) {
                container.addView(TextView(dialogContext).apply {
                    text = title
                    textSize = 15f
                    setTextColor(primary)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(0, dp(16), 0, dp(4))
                })
            }
            for ((label, value) in rows) {
                container.addView(LinearLayout(dialogContext).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(3), 0, dp(3))
                    if (label.isNotEmpty()) {
                        addView(TextView(dialogContext).apply {
                            text = label
                            textSize = 14f
                            setTextColor(onSurfaceVariant)
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                    }
                    addView(TextView(dialogContext).apply {
                        text = value
                        textSize = 14f
                        gravity = Gravity.END
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f)
                    })
                })
            }
        }
        builder.setView(ScrollView(dialogContext).apply { addView(container) }).show()
    }

    private fun showPlaybackSpeedDialog() {
        val context = wrappedContext ?: context
        val initialPlaybackParameters = instance!!.playbackParameters
        val wantsToBeLocked = prefs.getBoolean("playback_tempo_pitch_locked", true)
        val isLocked =
            initialPlaybackParameters.pitch == initialPlaybackParameters.speed && wantsToBeLocked

        val tempoSlider = Slider(context).apply {
            valueFrom = 0.25f
            valueTo = 4.0f
            stepSize = 0.01f
            value = initialPlaybackParameters.speed.coerceIn(0.25f, 4.0f)
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { layoutParams = it }
        }

        val tempoText = TextView(context).apply {
            text = context.getString(
                R.string.tempo_pitch_value,
                context.getString(R.string.tempo),
                tempoSlider.value
            )
            gravity = Gravity.CENTER
            textSize = 16f
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { layoutParams = it }
        }

        val pitchSlider = Slider(context).apply {
            valueFrom = 0.25f
            valueTo = 4.0f
            stepSize = 0.01f
            value = initialPlaybackParameters.pitch.coerceIn(0.25f, 4.0f)
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { layoutParams = it }
        }

        val pitchText = TextView(context).apply {
            text = context.getString(
                R.string.tempo_pitch_value,
                context.getString(R.string.pitch),
                pitchSlider.value
            )
            gravity = Gravity.CENTER
            textSize = 16f
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { layoutParams = it }
        }

        val lockCheckbox = MaterialCheckBox(context).apply {
            text = context.getString(R.string.lock_tempo_pitch)
            isChecked = isLocked
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { layoutParams = it }
        }

        pitchSlider.isEnabled = !isLocked
        pitchText.isEnabled = !isLocked

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                48.dpToPx(context), 16.dpToPx(context),
                48.dpToPx(context), 0
            )
            addView(tempoText)
            addView(tempoSlider)
            addView(pitchText)
            addView(pitchSlider)
            addView(lockCheckbox)
        }

        tempoSlider.addOnChangeListener { _, value, fromUser ->
            tempoText.text = context.getString(
                R.string.tempo_pitch_value,
                context.getString(R.string.tempo),
                value
            )
            if (fromUser) {
                if (lockCheckbox.isChecked) {
                    pitchSlider.value = value
                }
                instance?.playbackParameters =
                    PlaybackParameters(tempoSlider.value, pitchSlider.value)
            }
        }

        pitchSlider.addOnChangeListener { _, value, fromUser ->
            pitchText.text = context.getString(
                R.string.tempo_pitch_value,
                context.getString(R.string.pitch),
                value
            )
            if (fromUser) {
                instance?.playbackParameters =
                    PlaybackParameters(tempoSlider.value, pitchSlider.value)
            }
        }

        lockCheckbox.setOnCheckedChangeListener { _, isChecked ->
            pitchSlider.isEnabled = !isChecked
            pitchText.isEnabled = !isChecked
            if (isChecked) {
                pitchSlider.value = tempoSlider.value
                instance?.playbackParameters =
                    PlaybackParameters(tempoSlider.value, pitchSlider.value)
            }
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.playback_speed)
            .setView(NestedScrollView(context).apply { addView(container) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.edit {
                    putBoolean("playback_tempo_pitch_locked", lockCheckbox.isChecked)
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                instance?.playbackParameters = initialPlaybackParameters
                if (wantsToBeLocked != isLocked) { // if external app changed speed/pitch.
                    prefs.edit {
                        putBoolean("playback_tempo_pitch_locked", false)
                    }
                }
            }
            .setNeutralButton(R.string.reset) { _, _ ->
                prefs.edit {
                    putBoolean("playback_tempo_pitch_locked", true)
                }
                instance?.playbackParameters = PlaybackParameters(1f, 1f)
            }
            .show()
    }

    fun onStop() {
        pqs?.dismiss()
        runnableRunning = false
    }

    override fun dispatchApplyWindowInsets(platformInsets: WindowInsets): WindowInsets {
        val insets = WindowInsetsCompat.toWindowInsetsCompat(platformInsets)
        val myInsets = insets.getInsets(
            WindowInsetsCompat.Type.systemBars()
                    or WindowInsetsCompat.Type.displayCutout()
        )
        setPadding(myInsets.left, myInsets.top, myInsets.right, myInsets.bottom)
        if (isLyricsOpen && lyricsAnimator?.isRunning != true && width > 0)
            post { if (isLyricsOpen && lyricsAnimator?.isRunning != true)
                applyLyricsTransformsInstant(true) }
        ViewCompat.dispatchApplyWindowInsets(bottomSheetFullLyricView, insets.clone())
        return WindowInsetsCompat.Builder(insets)
            .setInsets(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout(), Insets.NONE
            )
            .setInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars()
                        or WindowInsetsCompat.Type.displayCutout(), Insets.NONE
            )
            .build()
            .toWindowInsets()!!
    }

    private fun removeColorScheme() {
        currentJob?.cancel()
        currentDisposable?.dispose()
        currentDisposable = null
        wrappedContext = null
        currentJob = CoroutineScope(Dispatchers.Default)
        currentJob!!.launch {
            applyColorScheme()
        }
    }

    private fun addColorScheme() {
        currentJob?.cancel()
        currentDisposable?.dispose()
        currentDisposable = null
        val job = CoroutineScope(Dispatchers.Default)
        currentJob = job
        val mediaItem = instance?.currentMediaItem
        job.launch {
            if (viewModel.lastBitmapUri?.equals(mediaItem?.mediaMetadata?.artworkUri) == true) {
                wrappedContext = makeWrappedContext(context,
                    viewModel.lastDynamicColorsOptions!!)
                applyColorScheme(false)
                return@launch
            }
            currentDisposable = context.imageLoader.enqueue(
                ImageRequest.Builder(context).apply {
                    data(mediaItem?.mediaMetadata?.artworkUri)
                    val colorAccuracy = prefs.getBoolean("color_accuracy", false)
                    if (colorAccuracy) {
                        size(256, 256)
                    } else {
                        size(16, 16)
                    }
                    allowConversionToBitmap(true)
                    scale(Scale.FILL)
                    target(onSuccess = {
                        val drawable = it.asDrawable(context.resources)
                        job.launch {
                            val bitmap = if (drawable is BitmapDrawable) drawable.bitmap else {
                                removeColorScheme()
                                return@launch
                            }
                            val options = DynamicColorsOptions.Builder()
                                    .setContentBasedSource(bitmap)
                                    .build() // <-- this is computationally expensive!
                            viewModel.lastBitmapUri = mediaItem?.mediaMetadata?.artworkUri
                            viewModel.lastDynamicColorsOptions = options

                            wrappedContext = makeWrappedContext(context, options)
                            applyColorScheme()
                        }
                    }, onError = {
                        removeColorScheme()
                    })
                    error(R.drawable.ic_default_cover)
                    allowHardware(false)
                }.build()
            )
        }
    }

    private fun makeWrappedContext(context: Context, options: DynamicColorsOptions) =
        DynamicColors.wrapContextIfAvailable(
            context,
            options
        ).apply {
            // TODO does https://stackoverflow.com/a/58004553 describe this or another bug? will google ever fix anything?
            resources.configuration.uiMode =
                context.resources.configuration.uiMode
        }.let { themeContext ->
            if (prefs.getBoolean("pureDark", false) &&
                (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            ) {
                ContextThemeWrapper(themeContext, R.style.ThemeOverlay_PureDark)
            } else themeContext
        }

    private fun updateQualityIndicators(info: AudioFormatInfo?) {
        val oldInfo =
            (bottomSheetFullQualityDetails.getTag(R.id.quality_details) as AudioFormatInfo?)
        if (oldInfo == info) return
        (bottomSheetFullQualityDetails.getTag(R.id.fade_in_animation) as ViewPropertyAnimator?)?.cancel()
        (bottomSheetFullQualityDetails.getTag(R.id.fade_out_animation) as ViewPropertyAnimator?)?.cancel()
        if (info == null && bottomSheetFullQualityDetails.isInvisible) return
        if (oldInfo != null)
            applyQualityInfo(oldInfo)
        bottomSheetFullQualityDetails.setTag(R.id.quality_details, info)
        bottomSheetFullQualityDetails.fadOutAnimation(300) {
            if (info == null)
                return@fadOutAnimation
            applyQualityInfo(info)
            bottomSheetFullQualityDetails.fadInAnimation(300)
        }
    }

    private fun applyQualityInfo(info: AudioFormatInfo) {
        val icon = when (info.spatialFormat) {
            SpatialFormat.SURROUND_5_0,
            SpatialFormat.SURROUND_5_1,
            SpatialFormat.SURROUND_6_1,
            SpatialFormat.SURROUND_7_1 -> R.drawable.ic_surround_sound

            SpatialFormat.DOLBY_AC3,
            SpatialFormat.DOLBY_EAC3,
            SpatialFormat.DOLBY_EAC3_JOC,
            SpatialFormat.DOLBY_AC4,
            SpatialFormat.DOLBY_TRUEHD -> R.drawable.ic_dolby

            SpatialFormat.DTS,
            SpatialFormat.DTS_EXPRESS,
            SpatialFormat.DTS_HD,
            SpatialFormat.DTS_UHD -> R.drawable.ic_dts

            else -> when (info.quality) {
                AudioQuality.HIRES -> R.drawable.ic_high_res
                AudioQuality.HD -> R.drawable.ic_hd
                AudioQuality.CD -> R.drawable.ic_cd
                AudioQuality.HQ -> R.drawable.ic_hq
                AudioQuality.LOSSY -> R.drawable.ic_lossy
                else -> null
            }
        }

        val drawable = icon?.let { iconRes ->
            AppCompatResources.getDrawable(context, iconRes)?.apply {
                setBounds(0, 0, 18.dpToPx(context), 18.dpToPx(context))
            }
        }
        bottomSheetFullQualityDetails.setCompoundDrawablesRelative(drawable, null, null, null)

        bottomSheetFullQualityDetails.text = buildString {
            var hadFirst = false
            info.bitDepth?.let {
                hadFirst = true
                append("${it}bit")
            }
            if (info.sampleRate != null) {
                if (hadFirst)
                    append(" / ")
                else
                    hadFirst = true
                append("${info.sampleRate / 1000f}kHz")
            }
            if (info.sourceChannels != null) {
                if (hadFirst)
                    append(" / ")
                else
                    hadFirst = true
                append("${info.sourceChannels}ch")
            }
            info.bitrate?.let {
                if (hadFirst)
                    append(" / ")
                append("${it / 1000}kbps")
            }
        }
    }

    /**
     * Mod: approximates a Material 3 Expressive connected button group.
     * Previous/next get a large outer corner and a small inner corner
     * facing the (cookie-shaped) play button; shuffle/repeat are tonal
     * circles. A real MaterialButtonToggleGroup cannot be used here: it
     * forces checkable segmented buttons of equal width, which conflicts
     * with the non-checkable play/skip actions, the cookie play shape and
     * the equal-centre spacing from the layout guidelines.
     */
    private fun applyConnectedPlaybackShapes() {
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        fun shape(startCorner: Float, endCorner: Float): ShapeAppearanceModel {
            // Physical left/right corners, mirrored for RTL where the
            // previous button sits on the right.
            val left = if (rtl) endCorner else startCorner
            val right = if (rtl) startCorner else endCorner
            return ShapeAppearanceModel.builder()
                .setTopLeftCorner(CornerFamily.ROUNDED, left.dpToPx(context))
                .setBottomLeftCorner(CornerFamily.ROUNDED, left.dpToPx(context))
                .setTopRightCorner(CornerFamily.ROUNDED, right.dpToPx(context))
                .setBottomRightCorner(CornerFamily.ROUNDED, right.dpToPx(context))
                .build()
        }
        bottomSheetFullPreviousButton.shapeAppearanceModel = shape(34f, 14f)
        bottomSheetFullNextButton.shapeAppearanceModel = shape(14f, 34f)
        val circle = ShapeAppearanceModel.builder()
            .setAllCorners(CornerFamily.ROUNDED, 26f.dpToPx(context))
            .build()
        bottomSheetShuffleButton.shapeAppearanceModel = circle
        bottomSheetLoopButton.shapeAppearanceModel = circle
    }

    /** Mod: Expressive-style press feedback. Returns false so clicks and
     * long-presses (seek back/forward) keep working as before. */
    @SuppressLint("ClickableViewAccessibility")
    private fun addPressScaleAnimation(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Mod (lyrics bugfix): do not let an ancestor (bottom
                    // sheet drag / lyrics overlay) intercept the gesture
                    // and steal the tap from the button. The slider
                    // already does this internally, which is why it was
                    // the only control that still worked with lyrics open.
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(110).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
            }
            false
        }
    }

    private fun toggleBackgroundStateList(unchecked: Int, checked: Int) = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(checked, unchecked)
    )

    /** Mod: applies gradient stops to the player background (the
     *  transparent lyrics overlay shows the same gradient). */
    private fun applyGradientColors(colors: IntArray) {
        currentGradientColors = colors.copyOf()
        playerGradientDrawable.colors = colors.copyOf()
        if (background !== playerGradientDrawable) background = playerGradientDrawable
    }

    private suspend fun applyColorScheme(animate: Boolean = true) {
        val ctx = wrappedContext ?: context

        val colorSurface = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorSurface,
            -1
        )

        val colorOnSurface = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorOnSurface,
            -1
        )

        val colorOnSurfaceVariant = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            -1
        )

        val colorPrimary =
            MaterialColors.getColor(
                ctx,
                androidx.appcompat.R.attr.colorPrimary,
                -1
            )

        val colorSecondary =
            MaterialColors.getColor(
                ctx,
                com.google.android.material.R.attr.colorSecondary,
                -1
            )

        val colorSecondaryContainer =
            MaterialColors.getColor(
                ctx,
                com.google.android.material.R.attr.colorSecondaryContainer,
                -1
            )

        val colorOnSecondaryContainer =
            MaterialColors.getColor(
                ctx,
                com.google.android.material.R.attr.colorOnSecondaryContainer,
                -1
            )

        val selectorBackground =
            AppCompatResources.getColorStateList(
                ctx,
                R.color.sl_check_button
            )

        val selectorFavBackground =
            AppCompatResources.getColorStateList(
                ctx,
                R.color.sl_fav_button
            )

        val colorSurfaceContainer = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorSurfaceContainer,
            colorSurface
        )

        val colorSurfaceContainerHigh = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorSurfaceContainerHigh,
            colorSurface
        )

        val colorOutlineVariant = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorOutlineVariant,
            colorSurface
        )

        // Mod: tonal gradient + floating toolbar / connected button colours
        // derived from the (possibly artwork-based) scheme in ctx.
        val gradientColors = TonalGradient.colors(
            ctx,
            prefs.getBoolean("pureDark", false) && TonalGradient.isDark(ctx)
        )
        val pillColor = colorSurfaceContainerHigh
        val prevNextBackgroundColor = androidx.core.graphics.ColorUtils.blendARGB(
            colorSurfaceContainerHigh, colorSecondaryContainer, 0.45f
        )
        val toggleBackgroundColor = colorSurfaceContainer

        val colorContrastFainted = ColorUtils.getColor(
            colorSecondaryContainer,
            ColorUtils.ColorType.COLOR_CONTRAST_FAINTED,
            ctx
        )

        val lyricsTextColor = androidx.core.graphics.ColorUtils.compositeColors(
            androidx.core.graphics.ColorUtils.setAlphaComponent(colorPrimary, 77),
            gradientColors[1]
        )

        val lyricsHighlightTlColor = androidx.core.graphics.ColorUtils.compositeColors(
            androidx.core.graphics.ColorUtils.setAlphaComponent(colorPrimary, 200),
            gradientColors[1]
        )

        if (animate) {

            val gradientStartColors = currentGradientColors.copyOf()
            val gradientTransition = ValueAnimator.ofFloat(0f, 1f)

            val pillTransition = ValueAnimator.ofArgb(
                currentPillColor,
                pillColor
            )

            val prevNextBackgroundTransition = ValueAnimator.ofArgb(
                currentPrevNextBackgroundColor,
                prevNextBackgroundColor
            )

            val toggleBackgroundTransition = ValueAnimator.ofArgb(
                currentToggleBackgroundColor,
                toggleBackgroundColor
            )

            val primaryTransition = ValueAnimator.ofArgb(
                bottomSheetFullTitle.textColors.defaultColor,
                colorPrimary
            )

            val secondaryContainerTransition = ValueAnimator.ofArgb(
                bottomSheetFullControllerButton.backgroundTintList!!.defaultColor,
                colorSecondaryContainer
            )

            val onSecondaryContainerTransition = ValueAnimator.ofArgb(
                bottomSheetFullControllerButton.iconTint.defaultColor,
                colorOnSecondaryContainer
            )

            val colorContrastFaintedTransition = ValueAnimator.ofArgb(
                bottomSheetFullSlider.trackInactiveTintList.defaultColor,
                colorContrastFainted
            )

            val colorOnSurfaceTransition = ValueAnimator.ofArgb(
                bottomSheetLyricButton.iconTint.defaultColor,
                colorOnSurface
            )

            val lyricTextColorTransition = ValueAnimator.ofArgb(
                bottomSheetFullLyricView.defaultTextColor,
                lyricsTextColor
            )

            val lyricHighlightTlColorTransition = ValueAnimator.ofArgb(
                bottomSheetFullLyricView.highlightTlTextColor,
                lyricsHighlightTlColor
            )

            val loopTransition = ValueAnimator.ofArgb(
                bottomSheetLoopButton.iconTint.getColorForState(
                    bottomSheetLoopButton.drawableState, Color.RED
                ),
                selectorBackground.getColorForState(
                    bottomSheetLoopButton.drawableState, Color.RED
                )
            )

            val shuffleTransition = ValueAnimator.ofArgb(
                bottomSheetShuffleButton.iconTint.getColorForState(
                    bottomSheetShuffleButton.drawableState, Color.RED
                ),
                selectorBackground.getColorForState(
                    bottomSheetShuffleButton.drawableState, Color.RED
                )
            )

            val favoriteTransition = ValueAnimator.ofArgb(
                bottomSheetFavoriteButton.iconTint.getColorForState(
                    bottomSheetFavoriteButton.drawableState, Color.RED
                ),
                selectorFavBackground.getColorForState(
                    bottomSheetFavoriteButton.drawableState, Color.RED
                )
            )

            gradientTransition.apply {
                addUpdateListener { animation ->
                    val fraction = animation.animatedValue as Float
                    applyGradientColors(
                        IntArray(gradientColors.size) { i ->
                            androidx.core.graphics.ColorUtils.blendARGB(
                                gradientStartColors[i], gradientColors[i], fraction
                            )
                        }
                    )
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            pillTransition.apply {
                addUpdateListener { animation ->
                    currentPillColor = animation.animatedValue as Int
                    floatingToolbarDrawable.setColor(currentPillColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            prevNextBackgroundTransition.apply {
                addUpdateListener { animation ->
                    currentPrevNextBackgroundColor = animation.animatedValue as Int
                    bottomSheetFullPreviousButton.backgroundTintList =
                        ColorStateList.valueOf(currentPrevNextBackgroundColor)
                    bottomSheetFullNextButton.backgroundTintList =
                        ColorStateList.valueOf(currentPrevNextBackgroundColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            toggleBackgroundTransition.apply {
                addUpdateListener { animation ->
                    currentToggleBackgroundColor = animation.animatedValue as Int
                    bottomSheetShuffleButton.backgroundTintList =
                        ColorStateList.valueOf(currentToggleBackgroundColor)
                    bottomSheetLoopButton.backgroundTintList =
                        ColorStateList.valueOf(currentToggleBackgroundColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            primaryTransition.apply {
                addUpdateListener { animation ->
                    val progressColor = animation.animatedValue as Int
                    bottomSheetFullSlider.thumbTintList =
                        ColorStateList.valueOf(progressColor)
                    bottomSheetFullSlider.trackActiveTintList =
                        ColorStateList.valueOf(progressColor)
                    bottomSheetFullSeekBar.progressTintList =
                        ColorStateList.valueOf(progressColor)
                    bottomSheetFullSeekBar.thumbTintList =
                        ColorStateList.valueOf(progressColor)
                    bottomSheetFullLyricView.updateHighlightColor(progressColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            secondaryContainerTransition.apply {
                addUpdateListener { animation ->
                    val progressColor = animation.animatedValue as Int
                    bottomSheetFullControllerButton.backgroundTintList =
                        ColorStateList.valueOf(progressColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            onSecondaryContainerTransition.apply {
                addUpdateListener { animation ->
                    val progressColor = animation.animatedValue as Int
                    bottomSheetFullControllerButton.iconTint =
                        ColorStateList.valueOf(progressColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            colorContrastFaintedTransition.apply {
                addUpdateListener { animation ->
                    val progressColor = animation.animatedValue as Int
                    bottomSheetFullSlider.trackInactiveTintList =
                        ColorStateList.valueOf(progressColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            colorOnSurfaceTransition.apply {
                addUpdateListener { animation ->
                    val progressColor = animation.animatedValue as Int
                    bottomSheetTimerButton.iconTint =
                        ColorStateList.valueOf(progressColor)
                    bottomSheetPlaybackSpeedButton.iconTint =
                        ColorStateList.valueOf(progressColor)
                    bottomSheetPlaylistButton.iconTint =
                        ColorStateList.valueOf(progressColor)
                    bottomSheetLyricButton.iconTint =
                        ColorStateList.valueOf(progressColor)
                    bottomSheetFullNextButton.iconTint =
                        ColorStateList.valueOf(progressColor)
                    bottomSheetFullPreviousButton.iconTint =
                        ColorStateList.valueOf(progressColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            lyricTextColorTransition.apply {
                addUpdateListener { animation ->
                    val progressColor = animation.animatedValue as Int
                    bottomSheetFullLyricView.updateTextColor(progressColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            lyricHighlightTlColorTransition.apply {
                addUpdateListener { animation ->
                    val progressColor = animation.animatedValue as Int
                    bottomSheetFullLyricView.updateHighlightTlColor(progressColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            loopTransition.apply {
                addUpdateListener { animation ->
                    val progressColor = animation.animatedValue as Int
                    bottomSheetLoopButton.iconTint = ColorStateList.valueOf(progressColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            shuffleTransition.apply {
                addUpdateListener { animation ->
                    val progressColor = animation.animatedValue as Int
                    bottomSheetShuffleButton.iconTint = ColorStateList.valueOf(progressColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            favoriteTransition.apply {
                addUpdateListener { animation ->
                    val progressColor = animation.animatedValue as Int
                    bottomSheetFavoriteButton.iconTint = ColorStateList.valueOf(progressColor)
                }
                duration = BACKGROUND_COLOR_TRANSITION_SEC
            }

            withContext(Dispatchers.Main) {
                gradientTransition.start()
                pillTransition.start()
                prevNextBackgroundTransition.start()
                toggleBackgroundTransition.start()
                primaryTransition.start()
                secondaryContainerTransition.start()
                onSecondaryContainerTransition.start()
                colorContrastFaintedTransition.start()
                colorOnSurfaceTransition.start()
                lyricTextColorTransition.start()
                lyricHighlightTlColorTransition.start()
                loopTransition.start()
                shuffleTransition.start()
                favoriteTransition.start()

                // Note: Animator.addListener isn't thread-safe on all Android versions, ensure we
                // stay on the main thread to avoid crashes.
                gradientTransition.awaitEnd()
                pillTransition.awaitEnd()
                prevNextBackgroundTransition.awaitEnd()
                toggleBackgroundTransition.awaitEnd()
                primaryTransition.awaitEnd()
                secondaryContainerTransition.awaitEnd()
                onSecondaryContainerTransition.awaitEnd()
                colorContrastFaintedTransition.awaitEnd()
                colorOnSurfaceTransition.awaitEnd()
                lyricTextColorTransition.awaitEnd()
                lyricHighlightTlColorTransition.awaitEnd()
                loopTransition.awaitEnd()
                shuffleTransition.awaitEnd()
                favoriteTransition.awaitEnd()
            }
        }

        currentJob = null
        postOnAnimation {
            applyGradientColors(gradientColors)
            currentPillColor = pillColor
            floatingToolbarDrawable.setColor(pillColor)
            floatingToolbarDrawable.setStroke(
                1.dpToPx(context),
                androidx.core.graphics.ColorUtils.setAlphaComponent(colorOutlineVariant, 90)
            )
            currentPrevNextBackgroundColor = prevNextBackgroundColor
            bottomSheetFullPreviousButton.backgroundTintList =
                ColorStateList.valueOf(prevNextBackgroundColor)
            bottomSheetFullNextButton.backgroundTintList =
                ColorStateList.valueOf(prevNextBackgroundColor)
            currentToggleBackgroundColor = toggleBackgroundColor
            bottomSheetShuffleButton.backgroundTintList =
                toggleBackgroundStateList(toggleBackgroundColor, colorSecondaryContainer)
            bottomSheetLoopButton.backgroundTintList =
                toggleBackgroundStateList(toggleBackgroundColor, colorSecondaryContainer)
            bottomSheetFullTitle.setTextColor(
                colorPrimary
            )
            bottomSheetFullSubtitle.setTextColor(
                colorSecondary
            )
            bottomSheetFullControllerButton.backgroundTintList =
                ColorStateList.valueOf(colorSecondaryContainer)
            bottomSheetFullControllerButton.iconTint =
                ColorStateList.valueOf(colorOnSecondaryContainer)

            bottomSheetFullSlider.thumbTintList =
                ColorStateList.valueOf(colorPrimary)
            bottomSheetFullSlider.trackActiveTintList =
                ColorStateList.valueOf(colorPrimary)
            bottomSheetFullSeekBar.progressTintList =
                ColorStateList.valueOf(colorPrimary)
            bottomSheetFullSeekBar.thumbTintList =
                ColorStateList.valueOf(colorPrimary)
            bottomSheetFullSlider.trackInactiveTintList =
                ColorStateList.valueOf(colorContrastFainted)
            TextViewCompat.setCompoundDrawableTintList(
                bottomSheetFullQualityDetails,
                ColorStateList.valueOf(colorOnSurfaceVariant)
            )
            bottomSheetFullQualityDetails.setTextColor(
                colorOnSurfaceVariant
            )
            bottomSheetFullLyricView.updateTextColor(
                lyricsTextColor,
                colorPrimary,
                lyricsHighlightTlColor,
            )

            bottomSheetTimerButton.iconTint =
                ColorStateList.valueOf(colorOnSurface)
            bottomSheetPlaybackSpeedButton.iconTint =
                ColorStateList.valueOf(colorOnSurface)
            bottomSheetPlaylistButton.iconTint =
                ColorStateList.valueOf(colorOnSurface)
            bottomSheetShuffleButton.iconTint =
                selectorBackground
            bottomSheetLoopButton.iconTint =
                selectorBackground
            bottomSheetLyricButton.iconTint =
                ColorStateList.valueOf(colorOnSurface)
            bottomSheetFavoriteButton.iconTint =
                selectorFavBackground

            bottomSheetFullNextButton.iconTint =
                ColorStateList.valueOf(colorOnSurface)
            bottomSheetFullPreviousButton.iconTint =
                ColorStateList.valueOf(colorOnSurface)

            bottomSheetFullPosition.setTextColor(
                colorOnSurfaceVariant
            )
            bottomSheetFullDuration.setTextColor(
                colorOnSurfaceVariant
            )
        }
    }

    private suspend fun ValueAnimator.awaitEnd() {
        if (!isStarted)
            return
        val waiter = CompletableDeferred<Unit>()
        doOnEnd {
            waiter.complete(Unit)
        }
        if (!isStarted)
            return
        waiter.await()
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun onMediaItemTransition(
        mediaItem: MediaItem?,
        reason: Int
    ) {
        if (instance?.mediaItemCount != 0) {
            bottomSheetFullCover.dispose()
            bottomSheetFullCover.loadNoPlaceholder(mediaItem?.mediaMetadata?.artworkUri) {
                scale(Scale.FILL)
                error(R.drawable.ic_default_cover)
            }
            if (DynamicColors.isDynamicColorAvailable() &&
                prefs.getBooleanStrict("content_based_color", true)
            ) {
                addColorScheme()
            }
            bottomSheetFullTitle.setTextAnimation(
                mediaItem?.mediaMetadata?.title ?: "",
                skipAnimation = firstTime
            )
            bottomSheetFullSubtitle.setTextAnimation(
                mediaItem?.mediaMetadata?.artist ?: context.getString(R.string.unknown_artist),
                skipAnimation = firstTime
            )
            updateDuration()
        } else {
            bottomSheetFullCover.dispose()
        }
    }

    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
        val isHeart = (mediaMetadata.userRating as? HeartRating)?.isHeart == true
        if (bottomSheetFavoriteButton.isChecked != isHeart) {
            bottomSheetFavoriteButton.removeOnCheckedChangeListener(this)
            bottomSheetFavoriteButton.isChecked =
                (mediaMetadata.userRating as? HeartRating)?.isHeart == true
        }
        bottomSheetFavoriteButton.addOnCheckedChangeListener(this) // see onCheckedChanged
    }

    private fun updateDuration() {
        val duration = instance?.contentDuration?.let { if (it == C.TIME_UNSET) null else it }
            ?: instance?.currentMediaItem?.mediaMetadata?.durationMs
        if (duration != null && duration.toInt() != bottomSheetFullSeekBar.max) {
            bottomSheetFullDuration.setTextAnimation(
                CalculationUtils.convertDurationToTimeStamp(duration)
            )
            val position =
                CalculationUtils.convertDurationToTimeStamp(instance?.currentPosition ?: 0)
            if (!isUserTracking) {
                bottomSheetFullSeekBar.max = duration.toInt()
                bottomSheetFullSeekBar.progress = instance?.currentPosition?.toInt() ?: 0
                bottomSheetFullSlider.valueTo = duration.toFloat().coerceAtLeast(1f)
                bottomSheetFullSlider.value =
                    min(instance?.currentPosition?.toFloat() ?: 0f, bottomSheetFullSlider.valueTo)
                bottomSheetFullPosition.text = position
            }
            bottomSheetFullLyricView.updateLyricPositionFromPlaybackPos()
        }
    }

    override fun onCheckedChanged(button: MaterialButton?, isChecked: Boolean) {
        instance?.currentMediaItem?.let { song ->
            val entry = Entry.ofMediaItem(song)
            if (entry != null)
                activity.markIsFavoriteStatus(listOf(entry), isChecked)
        }
        bottomSheetFavoriteButton.removeOnCheckedChangeListener(this) // see onMediaMetadataChanged
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int
    ) {
        positionRunnable.run()
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        bottomSheetShuffleButton.isChecked = shuffleModeEnabled
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        when (repeatMode) {
            Player.REPEAT_MODE_ALL -> {
                bottomSheetLoopButton.isChecked = true
                bottomSheetLoopButton.icon =
                    AppCompatResources.getDrawable(context, R.drawable.ic_repeat)
            }

            Player.REPEAT_MODE_ONE -> {
                bottomSheetLoopButton.isChecked = true
                bottomSheetLoopButton.icon =
                    AppCompatResources.getDrawable(context, R.drawable.ic_repeat_one)
            }

            Player.REPEAT_MODE_OFF -> {
                bottomSheetLoopButton.isChecked = false
                bottomSheetLoopButton.icon =
                    AppCompatResources.getDrawable(context, R.drawable.ic_repeat)
            }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        onPlaybackStateChanged(instance?.playbackState ?: Player.STATE_IDLE)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (instance?.isPlaying == true) {
            if (bottomSheetFullControllerButton.getTag(R.id.play_next) as Int? != 1) {
                bottomSheetFullControllerButton.icon =
                    AppCompatResources.getDrawable(
                        wrappedContext ?: context,
                        R.drawable.play_anim
                    )
                bottomSheetFullControllerButton.background =
                    AppCompatResources.getDrawable(context, R.drawable.bg_play_anim)
                bottomSheetFullControllerButton.icon.startAnimation()
                bottomSheetFullControllerButton.background.startAnimation()
                bottomSheetFullControllerButton.setTag(R.id.play_next, 1)
            }
            if (!isUserTracking) {
                progressDrawable.animate = true
            }
            if (!runnableRunning) {
                runnableRunning = true
                handler.postDelayed(positionRunnable, SLIDER_UPDATE_INTERVAL)
            }
            bottomSheetFullCover.startRotation()
        } else if (playbackState != Player.STATE_BUFFERING) {
            if (bottomSheetFullControllerButton.getTag(R.id.play_next) as Int? != 2) {
                bottomSheetFullControllerButton.icon =
                    AppCompatResources.getDrawable(
                        wrappedContext ?: context,
                        R.drawable.pause_anim
                    )
                bottomSheetFullControllerButton.background =
                    AppCompatResources.getDrawable(context, R.drawable.bg_pause_anim)
                bottomSheetFullControllerButton.icon.startAnimation()
                bottomSheetFullControllerButton.background.startAnimation()
                bottomSheetFullControllerButton.setTag(R.id.play_next, 2)
                bottomSheetFullCover.stopRotation()
            }
            if (!isUserTracking) {
                progressDrawable.animate = false
            }
        }
    }

    // https://developer.android.com/media/implement/surfaces/pause-and-resume-media-playback-with-spacebar
    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        //androidx.media3.common.util.Log.e("hi","$keyCode") TODO this method is no-op, but why?
        return when (keyCode) {
            KeyEvent.KEYCODE_SPACE -> {
                instance?.playOrPause(); true
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> {
                instance?.seekToPrevious(); true
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                instance?.seekToNext(); true
            }

            else -> super.onKeyUp(keyCode, event)
        }
    }

    private val positionRunnable = object : Runnable {
        override fun run() {
            updateDuration() // TODO: figure out which callback this can be put in.
            val position =
                CalculationUtils.convertDurationToTimeStamp(instance?.currentPosition ?: 0)
            if (!isUserTracking) {
                bottomSheetFullSeekBar.progress = instance?.currentPosition?.toInt() ?: 0
                bottomSheetFullSlider.value =
                    min(instance?.currentPosition?.toFloat() ?: 0f, bottomSheetFullSlider.valueTo)
                bottomSheetFullPosition.text = position
            }
            bottomSheetFullLyricView.updateLyricPositionFromPlaybackPos()
            if (instance?.isPlaying == true && runnableRunning) {
                handler.postDelayed(this, SLIDER_UPDATE_INTERVAL)
            } else {
                runnableRunning = false
            }
        }
    }

    class MyViewModel : ViewModel() {
        var lastBitmapUri: Uri? = null
        var lastDynamicColorsOptions: DynamicColorsOptions? = null
    }

}
