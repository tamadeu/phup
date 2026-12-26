package br.com.kobbo.phup.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.FileType
import java.io.File
import java.io.IOException
import kotlin.math.sqrt

private const val MAX_DURATION = 10 * 60 * 1_000
private const val MIN_DURATION = 700L
private const val BARS = 32

/** Uma gravação de voz, do toque no microfone até enviar ou apagar. */
class AudioRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    /** Volume de 0 a 100, uma medida a cada [tick]. */
    val levels = mutableStateListOf<Int>()
    var elapsed by mutableLongStateOf(0L)
        private set

    /** Há uma gravação na tela, em andamento ou já parada. */
    var active by mutableStateOf(false)
        private set
    val recording get() = recorder != null

    fun start(): Boolean {
        cancel()
        val target = File.createTempFile("audio", ".m4a", context.cacheDir)
        @Suppress("DEPRECATION")
        val new = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        try {
            new.setAudioSource(MediaRecorder.AudioSource.MIC)
            new.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            new.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            new.setAudioChannels(1)
            new.setAudioSamplingRate(44_100)
            new.setAudioEncodingBitRate(48_000)
            new.setOutputFile(target.path)
            new.prepare()
            new.start()
        } catch (_: IOException) {
            return fail(new, target)
        } catch (_: RuntimeException) { // microfone ocupado por outro app
            return fail(new, target)
        }
        recorder = new
        file = target
        startedAt = SystemClock.elapsedRealtime()
        active = true
        return true
    }

    private fun fail(recorder: MediaRecorder, target: File): Boolean {
        recorder.release()
        target.delete()
        return false
    }

    /** Chamado várias vezes por segundo enquanto grava. */
    fun tick() {
        val current = recorder ?: return
        elapsed = SystemClock.elapsedRealtime() - startedAt
        // A raiz aproxima a escala do que o ouvido percebe.
        levels += (sqrt(current.maxAmplitude / 32_767f) * 100).toInt().coerceIn(4, 100)
        if (elapsed >= MAX_DURATION) stop()
    }

    /** Para sem descartar: ao sair do app, o Android corta o microfone. */
    fun stop() {
        val current = recorder ?: return
        recorder = null
        try {
            current.stop()
        } catch (_: RuntimeException) { // curta demais para ter conteúdo
            elapsed = 0
        }
        current.release()
    }

    /** `null` se a gravação ficou curta demais. */
    fun finish(): FileDraft? {
        stop()
        val target = file
        val draft = if (target != null && elapsed >= MIN_DURATION) {
            FileDraft(FileType.Audio, target.path, durationMs = elapsed, waveform = summarize(levels))
        } else {
            target?.delete()
            null
        }
        reset()
        return draft
    }

    fun cancel() {
        stop()
        file?.delete()
        reset()
    }

    private fun reset() {
        file = null
        levels.clear()
        elapsed = 0
        active = false
    }

    private fun summarize(levels: List<Int>): List<Int> {
        if (levels.size <= BARS) return levels.toList()
        return List(BARS) { bar ->
            levels.subList(bar * levels.size / BARS, (bar + 1) * levels.size / BARS).max()
        }
    }
}

/** Toca um áudio por vez. */
class AudioPlayback(context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var player: MediaPlayer? = null
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    // Pausa a música de outros apps enquanto o áudio toca.
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it < 0) pause() }
        .build()

    var path by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var progress by mutableFloatStateOf(0f)
        private set

    fun toggle(target: String) {
        if (path == target && playing) return pause()
        if (path != target && !open(target)) return
        manager.requestAudioFocus(focus)
        player?.start()
        playing = true
    }

    private fun open(target: String): Boolean {
        stop()
        val new = MediaPlayer()
        try {
            new.setAudioAttributes(attributes)
            new.setDataSource(target)
            new.prepare()
        } catch (_: IOException) {
            new.release()
            return false
        } catch (_: IllegalStateException) {
            new.release()
            return false
        }
        new.setOnCompletionListener {
            playing = false
            progress = 0f
            manager.abandonAudioFocusRequest(focus)
        }
        player = new
        path = target
        return true
    }

    fun pause() {
        if (!playing) return
        player?.pause()
        playing = false
        manager.abandonAudioFocusRequest(focus)
    }

    fun tick() {
        val current = player ?: return
        if (playing && current.duration > 0) progress = current.currentPosition.toFloat() / current.duration
    }

    fun stop() {
        pause()
        player?.release()
        player = null
        path = null
        progress = 0f
    }
}
