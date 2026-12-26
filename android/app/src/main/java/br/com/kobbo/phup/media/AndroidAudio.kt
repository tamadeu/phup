package br.com.kobbo.phup.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.io.IOException

private class AndroidMicrophone(private val context: Context) : Microphone {
    private var recorder: MediaRecorder? = null

    override fun start(): String? {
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
        return target.path
    }

    private fun fail(recorder: MediaRecorder, target: File): String? {
        recorder.release()
        target.delete()
        return null
    }

    override fun level() = (recorder?.maxAmplitude ?: 0) / 32_767f

    override fun stop(): Boolean {
        val current = recorder ?: return false
        recorder = null
        return try {
            current.stop()
            true
        } catch (_: RuntimeException) { // curta demais para ter conteúdo
            false
        } finally {
            current.release()
        }
    }
}

private class AndroidSpeaker(context: Context) : Speaker {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var player: MediaPlayer? = null
    private var onInterrupt: () -> Unit = {}
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    // Pausa a música de outros apps enquanto o áudio toca.
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it < 0) onInterrupt() }
        .build()

    override fun open(path: String, onEnd: () -> Unit, onInterrupt: () -> Unit): Boolean {
        val new = MediaPlayer()
        try {
            new.setAudioAttributes(attributes)
            new.setDataSource(path)
            new.prepare()
        } catch (_: IOException) {
            new.release()
            return false
        } catch (_: IllegalStateException) {
            new.release()
            return false
        }
        new.setOnCompletionListener {
            manager.abandonAudioFocusRequest(focus)
            onEnd()
        }
        this.onInterrupt = onInterrupt
        player = new
        return true
    }

    override fun play() {
        manager.requestAudioFocus(focus)
        player?.start()
    }

    override fun pause() {
        player?.pause()
        manager.abandonAudioFocusRequest(focus)
    }

    override fun close() {
        player?.release()
        player = null
    }

    override val progress get() = player?.takeIf { it.duration > 0 }?.let { it.currentPosition.toFloat() / it.duration } ?: 0f
}

@Composable
actual fun rememberMicrophone(): Microphone {
    val context = LocalContext.current
    return remember { AndroidMicrophone(context) }
}

@Composable
actual fun rememberSpeaker(): Speaker {
    val context = LocalContext.current
    return remember { AndroidSpeaker(context) }
}
