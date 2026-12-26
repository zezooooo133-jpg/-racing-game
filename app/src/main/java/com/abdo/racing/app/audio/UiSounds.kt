package com.abdo.racing.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The light tap on a button. One pre-rendered buffer in a static AudioTrack,
 * replayed on demand — no per-press allocation and no asset file.
 *
 * A global lambda rather than a parameter on every button, so no screen has to
 * know the game makes a sound.
 */
val LocalUiSound = staticCompositionLocalOf<() -> Unit> { {} }

class UiSounds(context: Context) {

    private val appContext = context.applicationContext
    private var track: AudioTrack? = null
    private val frames = 1_400
    private val buffer = ShortArray(frames)

    init {
        runCatching {
            val synth = RaceSynth()
            synth.uiClick()
            synth.render(buffer, frames, 0.9f)
        }
    }

    private fun ensureTrack(): AudioTrack? {
        track?.let { return it }
        val created = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RaceSynth.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(frames * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        }.getOrNull() ?: return null
        runCatching { created.write(buffer, 0, frames) }
        track = created
        return created
    }

    fun play() {
        val t = ensureTrack() ?: return
        runCatching {
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                t.stop()
                t.reloadStaticData()
            } else {
                t.stop()
                t.reloadStaticData()
            }
            t.play()
        }
    }

    fun release() {
        val t = track ?: return
        track = null
        runCatching { t.stop() }
        runCatching { t.release() }
    }
}
