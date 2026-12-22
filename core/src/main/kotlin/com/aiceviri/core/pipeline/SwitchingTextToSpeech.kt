package com.aiceviri.core.pipeline

import com.aiceviri.core.model.Language
import com.aiceviri.core.model.Tone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Bulut sesi kısa süre sınırı içinde gelmedi. */
class CloudVoiceTimeoutException(val timeoutMs: Long) :
    IllegalStateException("Bulut sesi ${(timeoutMs + 999) / 1000} sn içinde gelmedi.")

/**
 * Ayara göre bulut seslendirmesi ile telefon seslendirmesi arasında seçim yapar.
 *
 * Bulut seslendirmesi başarısız olursa (model kapanmış, kota, ağ, aynen okumama) ya da
 * [cloudTimeoutMs] içinde gelmezse çeviri sessiz kalmasın diye telefonun sesiyle okunur
 * ve [onFallback] ile bildirilir. Bulut isteği süre dolunca iptal edilir.
 */
class SwitchingTextToSpeech(
    private val useDevice: () -> Boolean,
    private val cloud: TextToSpeech,
    private val device: TextToSpeech,
    private val onFallback: (Throwable) -> Unit = {},
    private val cloudTimeoutMs: (String) -> Long = ::defaultCloudTimeoutMs,
) : TextToSpeech {

    override suspend fun synthesize(text: String, language: Language, tone: Tone): SynthesizedAudio {
        if (useDevice()) return device.synthesize(text, language, tone)
        val timeout = cloudTimeoutMs(text)
        return try {
            withTimeoutOrNull(timeout) { cloud.synthesize(text, language, tone) }
                ?: throw CloudVoiceTimeoutException(timeout)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val audio = try {
                device.synthesize(text, language, tone)
            } catch (deviceError: CancellationException) {
                throw deviceError
            } catch (deviceError: Exception) {
                throw e
            }
            onFallback(e)
            audio
        }
    }

    companion object {
        /**
         * Bulut sesine tanınan süre: normalde 1–3 sn sürer. Kısa cümlede 5 sn,
         * uzun metinde en çok 10 sn beklenir; sonra telefonun sesine geçilir.
         */
        fun defaultCloudTimeoutMs(text: String): Long = (5_000L + 25L * text.length).coerceAtMost(10_000L)
    }
}
