package com.aiceviri.app.data

import android.content.Context
import com.aiceviri.core.model.Language
import com.aiceviri.core.model.LanguagePair
import com.aiceviri.core.model.Languages
import com.aiceviri.core.model.Tone
import com.aiceviri.core.openai.ModelCatalog
import com.aiceviri.core.openai.OpenAiConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val apiKey: String = "",
    val baseUrl: String = OpenAiConfig.DEFAULT_BASE_URL,
    val sttModel: String = ModelCatalog.STT,
    val translateModel: String = ModelCatalog.TRANSLATE,
    val ttsModel: String = ModelCatalog.TTS,
    val ttsVoice: String = ModelCatalog.TTS_VOICE,
    val languageA: Language = Languages.TURKISH,
    val languageB: Language = Languages.ENGLISH,
    val tone: Tone = Tone.NATURAL,
    val domain: String = "",
    /** Kulaklık bağlıysa onun mikrofonunu kullan (Bluetooth SCO). Kapalıysa telefon mikrofonu. */
    val useHeadsetMic: Boolean = false,
    /** Çevirileri sesli oku. */
    val speakTranslations: Boolean = true,
    /** Tercumo sunucusu (ör. https://api.tercumo.com). Doluysa uygulama sunucu modunda çalışır. */
    val serverUrl: String = "",
    /** Sunucunun verdiği kullanıcı jetonu (API anahtarı yerine). */
    val serverToken: String = "",
    /** Bu kurulumun kalıcı, rastgele kimliği (sunucu kaydı için). Kişisel bilgi içermez. */
    val deviceId: String = "",
    /** İlk açılış rehberi (Evo ile tanışma) tamamlandı mı? */
    val onboarded: Boolean = false,
) {
    /** Sunucu modunda anahtar telefonda değil sunucuda durur. */
    val useServer: Boolean get() = serverUrl.isNotBlank()

    /** Çeviri yapabilmek için gereken kimlik bilgisi var mı? */
    val hasCredentials: Boolean get() = if (useServer) serverToken.isNotBlank() else apiKey.isNotBlank()

    /** Seslendirme modeli boş ya da "cihaz" ise telefonun kendi ücretsiz sesi kullanılır. */
    val useDeviceTts: Boolean
        get() = ttsModel.isBlank() || ttsModel.equals("cihaz", ignoreCase = true)

    val pair: LanguagePair
        get() = if (languageA.code != languageB.code) LanguagePair(languageA, languageB)
        else LanguagePair(languageA, if (languageA == Languages.ENGLISH) Languages.TURKISH else Languages.ENGLISH)

    fun toOpenAiConfig() = if (useServer) {
        // Sunucu yalnızca güncel OpenAI modellerine izin verir; seslendirmede telefon sesi seçimi korunur.
        OpenAiConfig(
            apiKey = serverToken,
            baseUrl = serverUrl.trimEnd('/') + "/v1",
            sttModel = ModelCatalog.STT,
            translateModel = ModelCatalog.TRANSLATE,
            ttsModel = if (useDeviceTts) ModelCatalog.TTS else ttsModel,
            ttsVoice = ttsVoice.ifBlank { ModelCatalog.TTS_VOICE },
        )
    } else OpenAiConfig(
        apiKey = apiKey,
        baseUrl = baseUrl.ifBlank { OpenAiConfig.DEFAULT_BASE_URL },
        sttModel = sttModel.ifBlank { ModelCatalog.STT },
        translateModel = translateModel.ifBlank { ModelCatalog.TRANSLATE },
        ttsModel = ttsModel.ifBlank { ModelCatalog.TTS },
        ttsVoice = ttsVoice.ifBlank { ModelCatalog.TTS_VOICE },
    )
}

/** Ayarlar ekranındaki tek dokunuşluk servis hazır ayarları. */
enum class ServicePreset(val title: String, val apply: (AppSettings) -> AppSettings) {
    OPENAI("Kendi OpenAI anahtarım (en doğal ses)", {
        it.copy(
            baseUrl = OpenAiConfig.DEFAULT_BASE_URL,
            sttModel = ModelCatalog.STT,
            translateModel = ModelCatalog.TRANSLATE,
            ttsModel = ModelCatalog.TTS,
            ttsVoice = ModelCatalog.TTS_VOICE,
            speakTranslations = true,
            serverUrl = "",
        )
    }),
    GROQ("Kendi Groq anahtarım (ücretsiz) + telefon sesi", {
        it.copy(
            baseUrl = "https://api.groq.com/openai/v1",
            sttModel = "whisper-large-v3-turbo",
            translateModel = "openai/gpt-oss-120b",
            ttsModel = "",
            ttsVoice = "",
            speakTranslations = true,
            serverUrl = "",
        )
    }),
}

/**
 * Ayarları SharedPreferences'ta saklar.
 *
 * NOT (üretim): API anahtarını uygulama içinde tutmak prototip içindir.
 * Mağazaya çıkarken anahtar kendi sunucunuzda (proxy) durmalı; uygulama
 * kullanıcı oturumu ile sizin sunucunuza bağlanmalıdır. Bkz. docs/MIMARI.md
 */
class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("ai_ceviri_settings", Context.MODE_PRIVATE)

    private val state = MutableStateFlow(migrate(load()))

    /**
     * Kapanan OpenAI modellerini güncel karşılıklarına taşır (6 Ocak / 14 Ocak /
     * 26 Şubat 2027 kapanışları). Taşıma olduysa kalıcı olarak kaydedilir.
     */
    private fun migrate(s: AppSettings): AppSettings {
        val before = ModelCatalog.Models(s.sttModel, s.translateModel, s.ttsModel, s.ttsVoice)
        val after = ModelCatalog.upgrade(s.baseUrl, before)
        if (after === before) return s
        val migrated = s.copy(sttModel = after.stt, translateModel = after.translate, ttsModel = after.tts, ttsVoice = after.voice)
        save(migrated)
        return migrated
    }

    val settings: StateFlow<AppSettings> = state.asStateFlow()
    val current: AppSettings get() = state.value

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(state.value)
        save(next)
        state.value = next
    }

    private fun load(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            apiKey = prefs.getString("apiKey", d.apiKey) ?: d.apiKey,
            baseUrl = prefs.getString("baseUrl", d.baseUrl) ?: d.baseUrl,
            sttModel = prefs.getString("sttModel", d.sttModel) ?: d.sttModel,
            translateModel = prefs.getString("translateModel", d.translateModel) ?: d.translateModel,
            ttsModel = prefs.getString("ttsModel", d.ttsModel) ?: d.ttsModel,
            ttsVoice = prefs.getString("ttsVoice", d.ttsVoice) ?: d.ttsVoice,
            languageA = Languages.byCode(prefs.getString("langA", null)) ?: d.languageA,
            languageB = Languages.byCode(prefs.getString("langB", null)) ?: d.languageB,
            tone = runCatching { Tone.valueOf(prefs.getString("tone", d.tone.name)!!) }.getOrDefault(d.tone),
            domain = prefs.getString("domain", d.domain) ?: d.domain,
            useHeadsetMic = prefs.getBoolean("useHeadsetMic", d.useHeadsetMic),
            speakTranslations = prefs.getBoolean("speak", d.speakTranslations),
            serverUrl = prefs.getString("serverUrl", d.serverUrl) ?: d.serverUrl,
            serverToken = prefs.getString("serverToken", d.serverToken) ?: d.serverToken,
            deviceId = prefs.getString("deviceId", null)
                ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString("deviceId", it).apply() },
            onboarded = prefs.getBoolean("onboarded", d.onboarded),
        )
    }

    private fun save(s: AppSettings) {
        prefs.edit()
            .putString("apiKey", s.apiKey)
            .putString("baseUrl", s.baseUrl)
            .putString("sttModel", s.sttModel)
            .putString("translateModel", s.translateModel)
            .putString("ttsModel", s.ttsModel)
            .putString("ttsVoice", s.ttsVoice)
            .putString("langA", s.languageA.code)
            .putString("langB", s.languageB.code)
            .putString("tone", s.tone.name)
            .putString("domain", s.domain)
            .putBoolean("useHeadsetMic", s.useHeadsetMic)
            .putBoolean("speak", s.speakTranslations)
            .putString("serverUrl", s.serverUrl)
            .putString("serverToken", s.serverToken)
            .putString("deviceId", s.deviceId)
            .putBoolean("onboarded", s.onboarded)
            .apply()
    }
}
