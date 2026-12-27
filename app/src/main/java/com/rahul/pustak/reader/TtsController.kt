package com.rahul.pustak.reader

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

enum class TtsVoiceMode(val label: String) {
    AUTO("Auto"),
    HINDI("Hindi"),
    ENGLISH("English")
}

data class TtsUiState(
    val isReady: Boolean = false,
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    val speechRate: Float = 1.0f,
    val voiceMode: TtsVoiceMode = TtsVoiceMode.AUTO,
    val currentChunkIndex: Int = 0,
    val totalChunks: Int = 0,
    val statusNote: String? = null
)

class TtsAudioHost private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _state = MutableStateFlow(TtsUiState())
    val state: StateFlow<TtsUiState> = _state.asStateFlow()

    @Volatile var currentTitle: String = ""
        private set
    @Volatile var currentSubtitle: String = ""
        private set
    @Volatile private var onFinishedAllChunks: (() -> Unit)? = null

    private var tts: TextToSpeech? = null
    private var chunks: List<String> = emptyList()
    private var activeIndex: Int = 0
    private var activeGeneration: Int = 0
    private var pendingSpeakOnReady: Boolean = false
    private var pausedByAudioFocus: Boolean = false

    private val speechAudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedByAudioFocus = false
                if (_state.value.isPlaying) pauseInternal()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (_state.value.isPlaying) {
                    pausedByAudioFocus = true
                    pauseInternal()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (pausedByAudioFocus && _state.value.isActive && !_state.value.isPlaying) {
                    pausedByAudioFocus = false
                    resumeInternal()
                }
            }
        }
    }

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(speechAudioAttributes)
        .setOnAudioFocusChangeListener(focusListener)
        .build()

    val mediaSession: MediaSessionCompat = MediaSessionCompat(appContext, "PustakTtsSession").apply {
        setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() {
                if (!_state.value.isPlaying) togglePlayPause()
            }

            override fun onPause() {
                if (_state.value.isPlaying) togglePlayPause()
            }

            override fun onSkipToNext() {
                skipNextChunk()
            }

            override fun onSkipToPrevious() {
                skipPrevChunk()
            }

            override fun onStop() {
                stop()
            }

            override fun onMediaButtonEvent(mediaButtonEvent: Intent?): Boolean {
                return super.onMediaButtonEvent(mediaButtonEvent)
            }
        })
    }

    init {
        initEngine()
    }

    private fun initEngine() {
        tts = TextToSpeech(appContext) { status ->
            val ok = status == TextToSpeech.SUCCESS
            _state.update {
                it.copy(
                    isReady = ok,
                    statusNote = if (ok) it.statusNote else "TTS engine unavailable (enable Google Speech in Settings)"
                )
            }
            if (ok) {
                tts?.setAudioAttributes(speechAudioAttributes)
                if (pendingSpeakOnReady && chunks.isNotEmpty()) {
                    pendingSpeakOnReady = false
                    speakCurrentChunk()
                }
            }
        }.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    val parts = utteranceId?.split(":") ?: return
                    val gen = parts.getOrNull(0)?.toIntOrNull() ?: return
                    val idx = parts.getOrNull(1)?.toIntOrNull() ?: return
                    if (gen != activeGeneration) return

                    val next = idx + 1
                    if (next < chunks.size) {
                        activeIndex = next
                        _state.update { it.copy(currentChunkIndex = next) }
                        updateMediaSessionState()
                        TtsPlaybackService.sync(appContext)
                        speakCurrentChunk()
                    } else {
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                currentChunkIndex = chunks.size,
                                statusNote = null
                            )
                        }
                        updateMediaSessionState()
                        TtsPlaybackService.sync(appContext)
                        onFinishedAllChunks?.invoke()
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            statusNote = "TTS playback error (check Hindi voice pack in Settings)"
                        )
                    }
                    updateMediaSessionState()
                    TtsPlaybackService.sync(appContext)
                }
            })
        }
    }

    fun attachSessionMetadata(title: String, subtitle: String, onFinished: () -> Unit) {
        currentTitle = title
        currentSubtitle = subtitle
        onFinishedAllChunks = onFinished
        updateMediaMetadata()
    }

    fun startReading(text: String, statusPrefix: String? = null, subtitle: String? = null) {
        if (!subtitle.isNullOrBlank()) {
            currentSubtitle = subtitle
            updateMediaMetadata()
        }
        val prepared = HindiTextNormalizer.splitSentencesForTts(text)
        if (prepared.isEmpty()) {
            _state.update {
                it.copy(
                    isActive = true,
                    isPlaying = false,
                    totalChunks = 0,
                    currentChunkIndex = 0,
                    statusNote = "No readable text found on this page"
                )
            }
            updateMediaSessionState()
            return
        }

        if (tts == null) initEngine()

        val focusGranted = audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!focusGranted) {
            _state.update {
                it.copy(
                    isActive = true,
                    isPlaying = false,
                    statusNote = "Could not obtain audio focus"
                )
            }
            return
        }

        activeGeneration++
        pausedByAudioFocus = false
        chunks = prepared
        activeIndex = 0
        _state.update {
            it.copy(
                isActive = true,
                isPlaying = true,
                currentChunkIndex = 0,
                totalChunks = prepared.size,
                statusNote = statusPrefix
            )
        }
        mediaSession.isActive = true
        updateMediaMetadata()
        updateMediaSessionState()
        TtsPlaybackService.sync(appContext)
        speakCurrentChunk()
    }

    fun togglePlayPause() {
        val cur = _state.value
        if (cur.isPlaying) {
            pausedByAudioFocus = false
            pauseInternal()
        } else if (chunks.isNotEmpty()) {
            resumeInternal()
        }
    }

    private fun pauseInternal() {
        activeGeneration++
        pendingSpeakOnReady = false
        tts?.stop()
        _state.update { it.copy(isPlaying = false) }
        updateMediaSessionState()
        TtsPlaybackService.sync(appContext)
    }

    private fun resumeInternal() {
        if (activeIndex >= chunks.size) activeIndex = 0
        val focusGranted = audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!focusGranted) return
        activeGeneration++
        _state.update { it.copy(isPlaying = true) }
        updateMediaSessionState()
        TtsPlaybackService.sync(appContext)
        speakCurrentChunk()
    }

    fun skipNextChunk() {
        if (chunks.isEmpty()) return
        if (activeIndex + 1 < chunks.size) {
            activeIndex++
            activeGeneration++
            _state.update { it.copy(currentChunkIndex = activeIndex, isPlaying = true) }
            updateMediaSessionState()
            TtsPlaybackService.sync(appContext)
            speakCurrentChunk()
        }
    }

    fun skipPrevChunk() {
        if (chunks.isEmpty()) return
        if (activeIndex > 0) {
            activeIndex--
            activeGeneration++
            _state.update { it.copy(currentChunkIndex = activeIndex, isPlaying = true) }
            updateMediaSessionState()
            TtsPlaybackService.sync(appContext)
            speakCurrentChunk()
        }
    }

    fun cycleSpeed() {
        val speeds = listOf(0.85f, 1.0f, 1.25f, 1.5f, 1.75f)
        val curIdx = speeds.indexOfFirst { kotlin.math.abs(it - _state.value.speechRate) < 0.05f }
        val next = speeds[(curIdx + 1) % speeds.size]
        _state.update { it.copy(speechRate = next) }
        tts?.setSpeechRate(next)
        if (_state.value.isPlaying) {
            activeGeneration++
            speakCurrentChunk()
        }
        updateMediaSessionState()
        if (_state.value.isActive) TtsPlaybackService.sync(appContext)
    }

    fun cycleVoiceMode() {
        val modes = TtsVoiceMode.entries
        val next = modes[(_state.value.voiceMode.ordinal + 1) % modes.size]
        _state.update { it.copy(voiceMode = next) }
        if (_state.value.isPlaying) {
            activeGeneration++
            speakCurrentChunk()
        }
    }

    fun setStatusNote(note: String?) {
        _state.update { it.copy(isActive = true, statusNote = note) }
        if (_state.value.isActive) TtsPlaybackService.sync(appContext)
    }

    fun stop() {
        stopFromService()
        TtsPlaybackService.stop(appContext)
    }

    fun stopFromService() {
        activeGeneration++
        pendingSpeakOnReady = false
        pausedByAudioFocus = false
        tts?.stop()
        audioManager.abandonAudioFocusRequest(focusRequest)
        chunks = emptyList()
        activeIndex = 0
        _state.update {
            it.copy(
                isActive = false,
                isPlaying = false,
                currentChunkIndex = 0,
                totalChunks = 0,
                statusNote = null
            )
        }
        mediaSession.isActive = false
        updateMediaSessionState()
    }

    private fun speakCurrentChunk() {
        val engine = tts ?: return
        if (!_state.value.isReady) {
            pendingSpeakOnReady = true
            return
        }
        pendingSpeakOnReady = false
        val chunk = chunks.getOrNull(activeIndex) ?: return

        val locale = when (_state.value.voiceMode) {
            TtsVoiceMode.HINDI -> Locale("hi", "IN")
            TtsVoiceMode.ENGLISH -> resolveEnglishLocale(engine)
            TtsVoiceMode.AUTO -> if (TtsController.containsDevanagari(chunk)) {
                Locale("hi", "IN")
            } else {
                resolveEnglishLocale(engine)
            }
        }

        val langResult = engine.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            _state.update {
                it.copy(
                    statusNote = "Install ${locale.displayLanguage} voice in Android TTS settings for best audio"
                )
            }
        }

        engine.setSpeechRate(_state.value.speechRate)
        val utteranceId = "$activeGeneration:$activeIndex"
        engine.speak(chunk, TextToSpeech.QUEUE_FLUSH, Bundle(), utteranceId)
    }

    private fun resolveEnglishLocale(engine: TextToSpeech): Locale {
        val enIn = Locale("en", "IN")
        val avail = runCatching { engine.isLanguageAvailable(enIn) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        return if (avail >= TextToSpeech.LANG_AVAILABLE) enIn else Locale.US
    }

    private fun updateMediaMetadata() {
        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTitle.ifBlank { "Pustak" })
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentSubtitle.ifBlank { "Hindi / English Reader" })
                .build()
        )
    }

    private fun updateMediaSessionState() {
        val s = _state.value
        val stateCode = when {
            s.isPlaying -> PlaybackStateCompat.STATE_PLAYING
            s.isActive -> PlaybackStateCompat.STATE_PAUSED
            else -> PlaybackStateCompat.STATE_STOPPED
        }
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_STOP

        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(stateCode, s.currentChunkIndex.toLong(), s.speechRate)
                .build()
        )
    }

    companion object {
        @Volatile
        private var INSTANCE: TtsAudioHost? = null

        fun getInstance(context: Context): TtsAudioHost {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: TtsAudioHost(context).also { INSTANCE = it }
            }
        }
    }
}

class TtsController(
    context: Context,
    private val bookTitle: String = "",
    initialSubtitle: String = "",
    onFinishedAllChunks: () -> Unit
) {
    private val host = TtsAudioHost.getInstance(context)
    val state: StateFlow<TtsUiState> = host.state

    init {
        host.attachSessionMetadata(bookTitle, initialSubtitle, onFinishedAllChunks)
    }

    fun startReading(text: String, statusPrefix: String? = null, subtitle: String? = null) {
        host.startReading(text, statusPrefix, subtitle)
    }

    fun togglePlayPause() = host.togglePlayPause()
    fun skipNextChunk() = host.skipNextChunk()
    fun skipPrevChunk() = host.skipPrevChunk()
    fun cycleSpeed() = host.cycleSpeed()
    fun cycleVoiceMode() = host.cycleVoiceMode()
    fun setStatusNote(note: String?) = host.setStatusNote(note)
    fun stop() = host.stop()
    fun release() = host.stop()

    companion object {
        fun containsDevanagari(text: String): Boolean {
            return text.any { it in '\u0900'..'\u097F' }
        }

        fun splitIntoChunks(text: String, maxChars: Int = 380): List<String> {
            return HindiTextNormalizer.splitSentencesForTts(text, maxChars)
        }
    }
}
