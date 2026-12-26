package br.com.kobbo.phup.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import br.com.kobbo.phup.data.FileDraft
import br.com.kobbo.phup.data.FileType
import kotlin.math.sqrt
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val MAX_DURATION = 10 * 60 * 1_000
private const val MIN_DURATION = 700L
private const val BARS = 32

/** Grava voz em AAC, um canal só, dentro de um arquivo .m4a. */
interface Microphone {
    /** Onde a gravação está sendo guardada, ou `null` se o microfone está ocupado. */
    fun start(): String?

    /** O volume desde a última pergunta, de 0 a 1. */
    fun level(): Float

    /** `false` se foi curta demais para ter conteúdo. */
    fun stop(): Boolean
}

/** Toca um arquivo de áudio por vez, pausando a música de outros apps. */
interface Speaker {
    /** `false` se o arquivo não abre. [onEnd] avisa que ele tocou até o fim; [onInterrupt], que outro app tomou o som. */
    fun open(path: String, onEnd: () -> Unit, onInterrupt: () -> Unit): Boolean
    fun play()
    fun pause()
    fun close()

    /** De 0 a 1. */
    val progress: Float
}

@Composable
expect fun rememberMicrophone(): Microphone

@Composable
expect fun rememberSpeaker(): Speaker

/** Uma gravação de voz, do toque no microfone até enviar ou apagar. */
class AudioRecorder(private val microphone: Microphone) {
    private var file: String? = null
    private var startedAt: TimeMark? = null

    /** Volume de 0 a 100, uma medida a cada [tick]. */
    val levels = mutableStateListOf<Int>()
    var elapsed by mutableLongStateOf(0L)
        private set

    /** Há uma gravação na tela, em andamento ou já parada. */
    var active by mutableStateOf(false)
        private set
    var recording by mutableStateOf(false)
        private set

    fun start(): Boolean {
        cancel()
        file = microphone.start() ?: return false
        startedAt = TimeSource.Monotonic.markNow()
        recording = true
        active = true
        return true
    }

    /** Chamado várias vezes por segundo enquanto grava. */
    fun tick() {
        if (!recording) return
        elapsed = startedAt!!.elapsedNow().inWholeMilliseconds
        // A raiz aproxima a escala do que o ouvido percebe.
        levels += (sqrt(microphone.level()) * 100).toInt().coerceIn(4, 100)
        if (elapsed >= MAX_DURATION) stop()
    }

    /** Para sem descartar: ao sair do app, o sistema corta o microfone. */
    fun stop() {
        if (!recording) return
        recording = false
        if (!microphone.stop()) elapsed = 0
    }

    /** `null` se a gravação ficou curta demais. */
    fun finish(): FileDraft? {
        stop()
        val target = file
        val draft = if (target != null && elapsed >= MIN_DURATION) {
            FileDraft(FileType.Audio, target, durationMs = elapsed, waveform = summarize(levels))
        } else {
            target?.let(::deleteFile)
            null
        }
        reset()
        return draft
    }

    fun cancel() {
        stop()
        file?.let(::deleteFile)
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
class AudioPlayback(private val speaker: Speaker) {
    var path by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var progress by mutableFloatStateOf(0f)
        private set

    fun toggle(target: String) {
        if (path == target && playing) return pause()
        if (path != target && !open(target)) return
        speaker.play()
        playing = true
    }

    private fun open(target: String): Boolean {
        stop()
        val opened = speaker.open(
            target,
            onEnd = {
                playing = false
                progress = 0f
            },
            onInterrupt = ::pause,
        )
        if (opened) path = target
        return opened
    }

    fun pause() {
        if (!playing) return
        speaker.pause()
        playing = false
    }

    fun tick() {
        if (playing) progress = speaker.progress
    }

    fun stop() {
        pause()
        speaker.close()
        path = null
        progress = 0f
    }
}
