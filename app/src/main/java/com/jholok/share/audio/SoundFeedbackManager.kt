package com.jholok.share.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class SoundFeedbackManager(
    context: Context,
    private val enabledProvider: () -> Boolean,
    private val volumeProvider: () -> Float
) {
    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jholok-acoustics").apply { isDaemon = true }
    }

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val tapTickPcm by lazy { synthesizeTapTick() }
    private val scanBeepPcm by lazy { synthesizeScanBeep() }
    private val connectChimePcm by lazy { synthesizeConnectChime() }
    private val completeChordPcm by lazy { synthesizeCompleteChord() }

    @Volatile
    private var activeTrack: AudioTrack? = null

    fun playTapTick() = playPcm(tapTickPcm, gain = 0.42f)
    fun playScanBeep() = playPcm(scanBeepPcm, gain = 0.55f)
    fun playConnectChime() = playPcm(connectChimePcm, gain = 0.65f)
    fun playTransferCompleteChord() = playPcm(completeChordPcm, gain = 0.72f)

    fun release() {
        try {
            executor.execute {
                runCatching {
                    activeTrack?.stop()
                    activeTrack?.release()
                    activeTrack = null
                }
            }
        } catch (_: RejectedExecutionException) {
        }
        executor.shutdown()
    }

    private fun playPcm(pcm: ShortArray, gain: Float) {
        if (!enabledProvider()) return
        val volume = (volumeProvider().coerceIn(0f, 1f) * gain).coerceIn(0f, 1f)
        if (volume <= 0.001f) return
        if (audioManager != null && audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) return

        try {
            executor.execute {
                runCatching {
                    activeTrack?.let { prev ->
                        if (prev.playState == AudioTrack.PLAYSTATE_PLAYING) prev.stop()
                        prev.release()
                    }
                    val format = AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                    val track = AudioTrack.Builder()
                        .setAudioAttributes(audioAttributes)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(pcm.size * Short.SIZE_BYTES)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                        .build()
                    track.write(pcm, 0, pcm.size)
                    track.setVolume(volume)
                    track.play()
                    activeTrack = track
                }
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun synthesizeTapTick(): ShortArray {
        val total = (SAMPLE_RATE * 0.015).toInt()
        return ShortArray(total) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            val env = exp(-t * 240.0) * smoothAttack(t, 0.0012)
            val body = sin(2.0 * PI * 1850.0 * t) * 0.65 + sin(2.0 * PI * 3200.0 * t) * 0.35
            (body * env * Short.MAX_VALUE * 0.85).toInt().toShort()
        }
    }

    private fun synthesizeScanBeep(): ShortArray {
        val dur = 0.09
        val total = (SAMPLE_RATE * dur).toInt()
        return ShortArray(total) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            val env = smoothAttack(t, 0.005) * smoothRelease(t, dur, 0.018)
            val sample = sin(2.0 * PI * 1244.51 * t)
            (sample * env * Short.MAX_VALUE * 0.72).toInt().toShort()
        }
    }

    private fun synthesizeConnectChime(): ShortArray {
        val dur = 0.24
        val total = (SAMPLE_RATE * dur).toInt()
        return ShortArray(total) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            val n1 = bellTone(t, 0.0, 523.25, 11.0)
            val n2 = bellTone(t, 0.075, 783.99, 9.0)
            ((n1 * 0.50 + n2 * 0.60).coerceIn(-1.0, 1.0) * Short.MAX_VALUE * 0.78).toInt().toShort()
        }
    }

    private fun synthesizeCompleteChord(): ShortArray {
        val dur = 0.48
        val total = (SAMPLE_RATE * dur).toInt()
        return ShortArray(total) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            val n1 = bellTone(t, 0.00, 523.25, 8.5)
            val n2 = bellTone(t, 0.05, 659.25, 8.0)
            val n3 = bellTone(t, 0.10, 783.99, 7.5)
            val n4 = bellTone(t, 0.15, 1046.50, 7.0)
            val mixed = ((n1 + n2 + n3 + n4) * 0.34).coerceIn(-1.0, 1.0)
            (mixed * Short.MAX_VALUE * 0.80).toInt().toShort()
        }
    }

    private fun bellTone(t: Double, startSec: Double, freqHz: Double, decay: Double): Double {
        val dt = t - startSec
        if (dt < 0.0) return 0.0
        val env = smoothAttack(dt, 0.004) * exp(-dt * decay)
        return (sin(2.0 * PI * freqHz * dt) + 0.25 * sin(2.0 * PI * freqHz * 2.0 * dt)) * env
    }

    private fun smoothAttack(t: Double, attackSec: Double): Double =
        if (t < attackSec) (t / attackSec).coerceIn(0.0, 1.0) else 1.0

    private fun smoothRelease(t: Double, dur: Double, releaseSec: Double): Double {
        val rem = dur - t
        return if (rem < releaseSec) (rem / releaseSec).coerceIn(0.0, 1.0) else 1.0
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
    }
}
