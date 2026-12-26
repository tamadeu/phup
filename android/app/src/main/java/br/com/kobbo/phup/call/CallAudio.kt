package br.com.kobbo.phup.call

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import java.io.IOException

/** Toque, volume de chamada e por onde sai o som. Roda na thread principal. */
class CallAudio(private val context: Context, private val onHeadset: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator = context.getSystemService(Vibrator::class.java)
    private val voice = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(voice).build()

    /** Apaga a tela com o celular na orelha. */
    private val proximity = context.getSystemService(PowerManager::class.java).run {
        val level = PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK
        if (isWakeLockLevelSupported(level)) newWakeLock(level, "phup:chamada").apply { setReferenceCounted(false) } else null
    }
    private var ringer: MediaPlayer? = null
    private var ringing = false
    private var tone: ToneGenerator? = null
    private var talking = false
    private var speaker = false

    // Conectar um fone no meio da chamada leva o som para ele.
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            if (speaker && added.any { it.isSink && it.isHeadset }) onHeadset()
            route()
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = route()
    }

    /**
     * [audible] é falso quando não há como mostrar quem liga ou a pessoa não quer ouvir.
     * [ringtone] é o toque desta conversa: vazio não toca, e `null` é o do celular.
     */
    fun follow(call: CallState?, audible: Boolean, ringtone: String?) {
        val phase = call?.phase?.takeIf { it != Phase.Ended }
        ring(phase == Phase.Incoming && audible, ringtone)
        talk(phase != null && phase != Phase.Incoming, call?.speaker == true)
        waitingTone(phase == Phase.Calling)
    }

    private fun ring(on: Boolean, ringtone: String?) {
        if (on == ringing) return
        ringing = on
        if (!on) {
            ringer?.release()
            ringer = null
            vibrator.cancel()
            return
        }
        if (audio.ringerMode != AudioManager.RINGER_MODE_SILENT) vibrate()
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        if (ringtone != null && (ringtone.isEmpty() || play(Uri.parse(ringtone)))) return
        // O toque escolhido pode ter sido apagado do celular.
        RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE)?.let(::play)
    }

    private fun play(sound: Uri): Boolean {
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(RINGTONE)
            player.setDataSource(context, sound)
            player.isLooping = true
            player.setOnPreparedListener { it.start() }
            player.prepareAsync()
            ringer = player
            return true
        } catch (_: IOException) {
            player.release()
        } catch (_: SecurityException) {
            player.release() // toque guardado onde o app não lê
        }
        return false
    }

    private fun vibrate() = vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 900, 1_100), 0), RINGTONE)

    private fun waitingTone(on: Boolean) {
        if (on == (tone != null)) return
        if (on) {
            tone = try {
                ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) }
            } catch (_: RuntimeException) {
                null // o Android está sem saída de som livre
            }
        } else {
            tone?.release()
            tone = null
        }
    }

    private fun talk(on: Boolean, speaker: Boolean) {
        val moved = this.speaker != speaker
        this.speaker = speaker
        if (on == talking) {
            if (on && moved) route()
            return
        }
        talking = on
        if (on) {
            audio.requestAudioFocus(focus)
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            audio.registerAudioDeviceCallback(devices, null)
            route()
        } else {
            audio.unregisterAudioDeviceCallback(devices)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) audio.clearCommunicationDevice() else legacyRoute(speaker = false, bluetooth = false)
            audio.mode = AudioManager.MODE_NORMAL
            audio.abandonAudioFocusRequest(focus)
            keepScreen()
        }
    }

    private fun route() {
        if (!talking) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val all = audio.availableCommunicationDevices
            fun find(type: Int) = all.find { it.type == type }
            val external = all.find { it.isHeadset }
            val chosen = if (speaker) null else external ?: find(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
            (chosen ?: find(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))?.let(audio::setCommunicationDevice)
            keepScreen(near = chosen?.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
        } else {
            val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
            legacyRoute(speaker, bluetooth = !speaker && AudioDeviceInfo.TYPE_BLUETOOTH_SCO in outputs)
            keepScreen(near = !speaker && outputs.none { it in HEADSETS })
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyRoute(speaker: Boolean, bluetooth: Boolean) {
        audio.isSpeakerphoneOn = speaker
        if (bluetooth == audio.isBluetoothScoOn) return
        if (bluetooth) audio.startBluetoothSco() else audio.stopBluetoothSco()
        audio.isBluetoothScoOn = bluetooth
    }

    @SuppressLint("WakelockTimeout") // solta ao fim da chamada
    private fun keepScreen(near: Boolean = false) {
        val lock = proximity ?: return
        if (near) lock.acquire() else if (lock.isHeld) lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
    }

    private companion object {
        val RINGTONE: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}

private val HEADSETS = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_HEARING_AID,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
)
private val AudioDeviceInfo.isHeadset get() = type in HEADSETS

fun hasHeadset(context: Context) =
    context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.isHeadset }
