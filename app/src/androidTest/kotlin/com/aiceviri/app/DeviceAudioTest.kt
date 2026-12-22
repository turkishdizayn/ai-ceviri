package com.aiceviri.app

import android.content.Intent
import android.os.SystemClock
import android.speech.tts.TextToSpeech as AndroidTts
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aiceviri.app.audio.DeviceTextToSpeech
import com.aiceviri.app.audio.SpeechPlayer
import com.aiceviri.core.audio.AudioClip
import com.aiceviri.core.audio.WavEncoder
import com.aiceviri.core.model.Languages
import com.aiceviri.core.model.Speaker
import com.aiceviri.core.model.Tone
import com.aiceviri.core.pipeline.SynthesizedAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.PI
import kotlin.math.sin

/** Gerçek Android (emülatör) üzerinde ses çalma ve telefon seslendirmesi. */
@RunWith(AndroidJUnit4::class)
class DeviceAudioTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun tone(seconds: Double): ByteArray {
        val rate = 24_000
        val n = (rate * seconds).toInt()
        val samples = ShortArray(n) { (sin(2 * PI * 440 * it / rate) * 8000).toInt().toShort() }
        return WavEncoder.encode(AudioClip(samples, rate))
    }

    private fun player() = SpeechPlayer(context, routeFor = { null }, voiceCall = { false })

    @Test
    fun cloudWavPlaysAndFinishes() = runBlocking {
        val started = SystemClock.elapsedRealtime()
        withTimeout(5_000) { player().play(SynthesizedAudio(tone(0.8), "audio/wav"), Speaker.B) }
        val took = SystemClock.elapsedRealtime() - started
        assertTrue("Ses çok erken bitti ($took ms)", took >= 500)
    }

    @Test
    fun streamingWavWithBrokenHeaderPlays() = runBlocking {
        // Bulut modelinin akış WAV'ı: boyut alanları 0xFFFFFFFF (eskiden "Prepare failed 0x1")
        val wav = tone(0.5)
        for (i in 4..7) wav[i] = 0xFF.toByte()
        for (i in 40..43) wav[i] = 0xFF.toByte()
        withTimeout(5_000) { player().play(SynthesizedAudio(wav, "audio/wav"), Speaker.B) }
    }

    @Test
    fun stopEndsPlaybackImmediately() = runBlocking {
        val p = player()
        val playing = async(Dispatchers.Default) { p.play(SynthesizedAudio(tone(6.0), "audio/wav"), Speaker.B) }
        delay(500)
        val stopAt = SystemClock.elapsedRealtime()
        withContext(Dispatchers.Main) { p.stop() }
        withTimeout(2_000) { playing.await() }
        assertTrue(SystemClock.elapsedRealtime() - stopAt < 2_000)
    }

    @Test
    fun deviceVoiceAnswersWithoutHanging() = runBlocking {
        val engines = context.packageManager.queryIntentServices(Intent(AndroidTts.Engine.INTENT_ACTION_TTS_SERVICE), 0)
        Log.i("TercumoTest", "Görünen seslendirme motorları: ${engines.map { it.serviceInfo.packageName }}")
        val tts = withContext(Dispatchers.Main) { DeviceTextToSpeech(context) }
        try {
            // Motor olsun olmasın, sonsuza dek beklememeli: ya ses ya da anlaşılır hata.
            withTimeout(30_000) {
                try {
                    val audio = tts.synthesize("Hello, this is a test.", Languages.ENGLISH, Tone.NATURAL)
                    assertTrue("Boş ses", audio.bytes.size > 44)
                } catch (e: IllegalStateException) {
                    Log.i("TercumoTest", "Telefon sesi yok: ${e.message}")
                    if (engines.isNotEmpty() && e.message?.contains("yanıt vermedi") == true) {
                        fail("Motor görünüyor ama başlamadı: ${e.message}")
                    }
                }
            }
        } finally {
            tts.release()
        }
    }
}
