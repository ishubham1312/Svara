package com.opentune.playback.karaoke

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single source of truth for OpenTune's karaoke state shared between [com.opentune.playback.PlaybackService],
 * all DSP processor instances (`dsp`, `bridgeDsp`, `tailDsp`), and the Now Playing Karaoke sheet.
 */
object KaraokeEngine {

    const val KARAOKE_SCHEME = "karaoke"
    const val KARAOKE_URI_PREFIX = "karaoke://render/"
    private const val PREFS_NAME = "opentune_karaoke"
    private const val KEY_AUTO_PREPARE = "auto_prepare"
    private const val KEY_BASS_PROTECT = "bass_protect"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _vocalCut = MutableStateFlow(0.0f)
    val vocalCut: StateFlow<Float> = _vocalCut.asStateFlow()

    private val _stemActive = MutableStateFlow(false)
    val stemActive: StateFlow<Boolean> = _stemActive.asStateFlow()

    private val _reduceBassBleed = MutableStateFlow(true)
    val reduceBassBleed: StateFlow<Boolean> = _reduceBassBleed.asStateFlow()

    private val _autoPrepareOnPlay = MutableStateFlow(true)
    val autoPrepareOnPlay: StateFlow<Boolean> = _autoPrepareOnPlay.asStateFlow()

    private val _transposeSemitones = MutableStateFlow(0)
    val transposeSemitones: StateFlow<Int> = _transposeSemitones.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _renderState = MutableStateFlow(KaraokeRenderState())
    val renderState: StateFlow<KaraokeRenderState> = _renderState.asStateFlow()

    private val _cachedCount = MutableStateFlow(0)
    val cachedCount: StateFlow<Int> = _cachedCount.asStateFlow()

    private val _enabledRequests = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)
    val enabledRequests: SharedFlow<Boolean> = _enabledRequests.asSharedFlow()

    private val _autoPrepareRequests = MutableSharedFlow<Boolean>(extraBufferCapacity = 2)
    val autoPrepareRequests: SharedFlow<Boolean> = _autoPrepareRequests.asSharedFlow()

    private val _paramRequests = MutableSharedFlow<Pair<Float, Int>>(extraBufferCapacity = 4)
    val paramRequests: SharedFlow<Pair<Float, Int>> = _paramRequests.asSharedFlow()

    // Lock-free volatile fields read on the audio thread
    @Volatile var bridgeEnabled: Boolean = false
        private set
    @Volatile var suppressionStrength: Float = 0.0f
        private set
    @Volatile var bassCutoffHz: Float = 140.0f
        private set
    @Volatile var activeTrackId: String? = null
        private set
    @Volatile var adjustedPitchOrSpeed: Boolean = false
        private set

    fun init(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        _autoPrepareOnPlay.value = sp.getBoolean(KEY_AUTO_PREPARE, true)
        _reduceBassBleed.value = sp.getBoolean(KEY_BASS_PROTECT, true)
        apply()
    }

    fun requestEnabled(enabled: Boolean) {
        _enabled.value = enabled
        apply()
        _enabledRequests.tryEmit(enabled)
    }

    fun setEnabledInternal(enabled: Boolean) {
        _enabled.value = enabled
        apply()
    }

    fun setVocalCut(value: Float) {
        _vocalCut.value = value.coerceIn(0f, 1f)
        apply()
    }

    fun setStemActive(active: Boolean) {
        if (_stemActive.value == active) return
        _stemActive.value = active
        apply()
    }

    fun setProtectLowEnd(protect: Boolean) {
        _reduceBassBleed.value = protect
        prefs?.edit()?.putBoolean(KEY_BASS_PROTECT, protect)?.apply()
        apply()
    }

    fun setAutoPrepareOnPlay(autoPrepare: Boolean) {
        _autoPrepareOnPlay.value = autoPrepare
        prefs?.edit()?.putBoolean(KEY_AUTO_PREPARE, autoPrepare)?.apply()
        _autoPrepareRequests.tryEmit(autoPrepare)
    }

    fun requestTranspose(semitones: Int) {
        val clamped = semitones.coerceIn(-6, 6)
        _transposeSemitones.value = clamped
        adjustedPitchOrSpeed = clamped != 0 || kotlin.math.abs(_playbackSpeed.value - 1.0f) > 0.01f
        _paramRequests.tryEmit(_playbackSpeed.value to clamped)
    }

    fun requestSpeed(speed: Float) {
        val clamped = (Math.round(speed.coerceIn(0.5f, 2.0f) * 100f) / 100f)
        _playbackSpeed.value = clamped
        adjustedPitchOrSpeed = _transposeSemitones.value != 0 || kotlin.math.abs(clamped - 1.0f) > 0.01f
        _paramRequests.tryEmit(clamped to _transposeSemitones.value)
    }

    fun resetPitchAndSpeed(): Boolean {
        val hadAdjustment = adjustedPitchOrSpeed
        _transposeSemitones.value = 0
        _playbackSpeed.value = 1.0f
        adjustedPitchOrSpeed = false
        return hadAdjustment
    }

    fun setTrackId(trackId: String?) {
        activeTrackId = trackId
    }

    fun publishRenderState(state: KaraokeRenderState) {
        _renderState.value = state
    }

    fun updateCachedCount(count: Int) {
        _cachedCount.value = count.coerceAtLeast(0)
    }

    private fun apply() {
        val cutActive = _vocalCut.value > 0.02f
        val bridge = (_enabled.value || cutActive) && !_stemActive.value
        bridgeEnabled = bridge
        suppressionStrength = if (_enabled.value) {
            if (_vocalCut.value > 0.02f) _vocalCut.value else 0.85f
        } else {
            _vocalCut.value
        }
        bassCutoffHz = if (_reduceBassBleed.value) 140.0f else 80.0f
    }
}
