@file:OptIn(ExperimentalForeignApi::class)

package br.com.kobbo.phup.media

import br.com.kobbo.phup.data.newId
import kotlin.math.pow
import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioPlayerDelegateProtocol
import platform.AVFAudio.AVAudioRecorder
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.AVEncoderBitRateKey
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.setActive
import platform.AVFoundation.AVFileTypeAppleM4A
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.darwin.NSObject

/** Devolve o som aos outros apps, que voltam a tocar o que tocavam. */
private fun releaseSound() {
    AVAudioSession.sharedInstance().setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null)
}

internal class IosMicrophone : Microphone {
    private var recorder: AVAudioRecorder? = null

    override fun start(): String? {
        val target = temporaryPlace("audio-${newId()}.m4a")
        val session = AVAudioSession.sharedInstance()
        if (!session.setCategory(AVAudioSessionCategoryPlayAndRecord, AVAudioSessionCategoryOptionDefaultToSpeaker, null)) return null
        if (!session.setActive(true, null)) return null
        val settings = mapOf<Any?, Any?>(
            AVFormatIDKey to kAudioFormatMPEG4AAC.toLong(),
            AVSampleRateKey to 44_100.0,
            AVNumberOfChannelsKey to 1,
            AVEncoderBitRateKey to 48_000,
        )
        val new = AVAudioRecorder(NSURL.fileURLWithPath(target.path), settings, null)
        new.meteringEnabled = true
        if (!new.record()) {
            releaseSound()
            return null
        }
        recorder = new
        return target.path
    }

    override fun level(): Float {
        val current = recorder ?: return 0f
        current.updateMeters()
        // Vem em decibéis, com zero no mais alto.
        return 10f.pow(current.peakPowerForChannel(0u) / 20).coerceIn(0f, 1f)
    }

    override fun stop(): Boolean {
        val current = recorder ?: return false
        recorder = null
        current.stop()
        releaseSound()
        return true
    }
}

internal class IosSpeaker : Speaker {
    private var player: AVAudioPlayer? = null
    private var onInterrupt: () -> Unit = {}

    // O sistema guarda só uma referência fraca: sem esta, o aviso do fim nunca chegaria.
    private var ending: NSObject? = null
    private val center = NSNotificationCenter.defaultCenter
    private var watching: Any? = null

    override fun open(path: String, onEnd: () -> Unit, onInterrupt: () -> Unit): Boolean {
        val new = AVAudioPlayer(NSURL.fileURLWithPath(path), AVFileTypeAppleM4A, null)
        if (!new.prepareToPlay()) return false
        val delegate = object : NSObject(), AVAudioPlayerDelegateProtocol {
            override fun audioPlayerDidFinishPlaying(player: AVAudioPlayer, successfully: Boolean) {
                releaseSound()
                onEnd()
            }
        }
        new.delegate = delegate
        ending = delegate
        this.onInterrupt = onInterrupt
        watching = center.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { this.onInterrupt() }
        player = new
        return true
    }

    override fun play() {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, null)
        session.setActive(true, null)
        player?.play()
    }

    override fun pause() {
        player?.pause()
        releaseSound()
    }

    override fun close() {
        player?.stop()
        player = null
        ending = null
        watching?.let(center::removeObserver)
        watching = null
        onInterrupt = {}
    }

    override val progress get() = player?.takeIf { it.duration > 0 }?.let { (it.currentTime / it.duration).toFloat() } ?: 0f
}
