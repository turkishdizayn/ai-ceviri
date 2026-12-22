package com.aiceviri.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import com.aiceviri.core.model.Speaker
import com.aiceviri.core.pipeline.AudioOutput
import com.aiceviri.core.pipeline.SynthesizedAudio
import com.aiceviri.core.audio.WavRepair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Çeviri sesini doğru kişiye çalar.
 *
 * [routeFor] her dinleyici (A/B) için hangi çıkış cihazının kullanılacağını söyler:
 * ör. Kulaklık modunda A'ya (kulaklık takan) kulaklıktan, B'ye telefon hoparlöründen.
 * null dönerse sistemin varsayılan çıkışı kullanılır.
 */
class SpeechPlayer(
    private val context: Context,
    private val routeFor: (Speaker) -> AudioDeviceInfo?,
    private val voiceCall: () -> Boolean,
) : AudioOutput {

    private val _playing = MutableStateFlow(false)
    /** Çalarken mikrofon geçici olarak susturulur (kendi sesini tekrar çevirmesin). */
    val playing: StateFlow<Boolean> = _playing

    private var current: MediaPlayer? = null
    private var stopCurrent: (() -> Unit)? = null

    override suspend fun play(audio: SynthesizedAudio, target: Speaker) {
        val file = withContext(Dispatchers.IO) {
            File.createTempFile("tts", if (audio.mimeType == "audio/wav") ".wav" else ".mp3", context.cacheDir).apply { writeBytes(audio.bytes) }
        }
        try {
            _playing.value = true
            val device = routeFor(target)
            if (audio.mimeType == "audio/wav") {
                // WAV'ı doğrudan PCM olarak çal: bazı telefonların MediaPlayer'ı bulut WAV'ını açamıyor (Prepare failed 0x1).
                try {
                    playPcm(audio.bytes, device)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { playFile(file, device) }
                }
            } else {
                withContext(Dispatchers.Main) { playFile(file, device) }
            }
        } finally {
            _playing.value = false
            file.delete()
        }
    }

    private suspend fun playFile(file: File, device: AudioDeviceInfo?) = suspendCancellableCoroutine<Unit> { cont ->
        val usage = if (voiceCall()) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA
        val player = MediaPlayer()
        var finished = false
        fun finish(error: Throwable?) {
            if (finished) return
            finished = true
            runCatching { player.release() }
            if (current === player) {
                current = null
                stopCurrent = null
            }
            if (cont.isActive) {
                if (error == null) cont.resume(Unit) else cont.resumeWithException(error)
            }
        }
        current = player
        // Durdurulduğunda bekleyen okuma da bitmiş sayılır (sıra kilitlenmez)
        val stopThis: () -> Unit = { runCatching { player.stop() }; finish(null) }
        stopCurrent = stopThis
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            player.setDataSource(file.absolutePath)
            if (device != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                player.setPreferredDevice(device)
            }
            player.setOnCompletionListener { finish(null) }
            player.setOnErrorListener { _, what, extra ->
                finish(IllegalStateException("Ses çalınamadı (hata $what/$extra)."))
                true
            }
            player.prepare()
            player.start()
        } catch (e: Exception) {
            finish(IllegalStateException("Ses çalınamadı: ${e.message}"))
        }
        cont.invokeOnCancellation {
            android.os.Handler(android.os.Looper.getMainLooper()).post { stopThis() }
        }
    }

    /** WAV içindeki 16-bit PCM'i AudioTrack ile çalar (MediaPlayer yedeği). */
    private suspend fun playPcm(wav: ByteArray, device: AudioDeviceInfo?) = withContext(Dispatchers.IO) {
        val fixed = WavRepair.repair(wav)
        var rate = WavRepair.RAW_PCM_SAMPLE_RATE
        var channels = 1
        var dataAt = 44
        var pos = 12
        while (pos + 8 <= fixed.size) {
            val id = String(fixed, pos, 4, Charsets.US_ASCII)
            val size = WavRepair.getInt(fixed, pos + 4)
            if (id == "fmt " && pos + 16 <= fixed.size) {
                channels = (fixed[pos + 10].toInt() and 0xFF).coerceIn(1, 2)
                rate = WavRepair.getInt(fixed, pos + 12).takeIf { it in 8_000..48_000 } ?: rate
            }
            if (id == "data") { dataAt = pos + 8; break }
            if (size < 0) break
            pos += 8 + size + (size and 1)
        }
        val length = (fixed.size - dataAt).coerceAtLeast(0) and 1.inv()
        if (length == 0) throw IllegalStateException("Ses çalınamadı: boş ses verisi")
        val usage = if (voiceCall()) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(length)
            .build()
        var stopped = false
        stopCurrent = { stopped = true; runCatching { track.stop() } }
        try {
            if (device != null) track.setPreferredDevice(device)
            track.write(fixed, dataAt, length)
            track.play()
            val frames = length / (2 * channels)
            val endMs = System.currentTimeMillis() + frames * 1000L / rate + 300
            while (!stopped && System.currentTimeMillis() < endMs && track.playbackHeadPosition < frames) {
                delay(30)
            }
        } finally {
            stopCurrent = null
            runCatching { track.stop() }
            track.release()
        }
    }

    /** Çalan sesi durdurur. Ana iş parçacığından çağrılmalıdır. */
    fun stop() {
        stopCurrent?.invoke()
    }
}
