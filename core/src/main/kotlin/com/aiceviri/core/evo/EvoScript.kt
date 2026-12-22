package com.aiceviri.core.evo

import com.aiceviri.core.model.ApiHttpException
import com.aiceviri.core.model.ApiKeyMissingException
import com.aiceviri.core.model.NetworkException
import com.aiceviri.core.model.TranslationParseException
import com.aiceviri.core.model.userMessage

/** Evo'nun yüz ifadesi. Arayüz bunu çizer. */
enum class EvoMood { IDLE, LISTENING, THINKING, SPEAKING, HAPPY, WORRIED }

/** Evo'nun söylediği bir şey: ruh hali, metin ve (varsa) önerdiği tek eylem. */
data class EvoLine(val mood: EvoMood, val text: String, val action: EvoAction? = null)

enum class EvoAction(val label: String) {
    OPEN_SETTINGS("Ayarlara git"),
    RUN_MIC_TEST("Mikrofonu test et"),
    ENTER_CODE("Premium kod gir"),
    RETRY("Tekrar dene"),
}

/**
 * Evo'nun bütün cümleleri tek yerde. Kurallar (docs/EVO.md):
 *  - En fazla iki kısa cümle; "sen" diye hitap eder, sakin ve sıcak.
 *  - Bir sorunda: ne olduğunu söyler + tek bir çözüm önerir.
 *  - Çevirinin içine asla karışmaz; çeviri metinleri Evo'nun ağzından gösterilmez.
 *  - Emoji en fazla bir tane; teknik terim yok.
 */
object EvoScript {

    fun greeting(hour: Int, userName: String? = null): EvoLine {
        val hi = when (hour) {
            in 5..11 -> "Günaydın"
            in 12..17 -> "Merhaba"
            in 18..22 -> "İyi akşamlar"
            else -> "Geç oldu ama buradayım"
        }
        val name = userName?.takeIf { it.isNotBlank() }?.let { ", $it" } ?: ""
        return EvoLine(EvoMood.HAPPY, "$hi$name! Bugün kiminle konuşuyoruz?")
    }

    fun welcome(): List<EvoLine> = listOf(
        EvoLine(EvoMood.HAPPY, "Merhaba, ben Evo! Konuştuklarını anlamıyla çeviren kulağınım."),
        EvoLine(EvoMood.IDLE, "Hangi marka kulaklık olursa olsun çalışırım. Kulaklık yoksa telefon da yeter."),
        EvoLine(EvoMood.THINKING, "Önce dillerini seçelim, sonra nasıl bağlanacağıma karar verelim."),
    )

    fun headset(name: String?): EvoLine =
        if (name != null) EvoLine(EvoMood.HAPPY, "$name kulaklığını tanıdım, hazırım.")
        else EvoLine(EvoMood.IDLE, "Kulaklık görmüyorum; telefonun mikrofonuyla da çalışırım.")

    /** Konuşma ekranı boşken, moda göre. */
    fun emptyConversation(mode: String, languageA: String, languageB: String): EvoLine = when (mode) {
        "FACE_TO_FACE" -> EvoLine(EvoMood.IDLE, "Kendi butonuna basıp konuş, bitince tekrar bas. Ben $languageA ⇄ $languageB çeviririm.")
        "HEADSET" -> EvoLine(EvoMood.LISTENING, "Dinliyorum. Kim hangi dilde konuşursa konuşsun, karşı tarafa çeviririm.")
        "LISTEN" -> EvoLine(EvoMood.LISTENING, "Ortamı dinliyorum; duyduklarımı altyazı gibi yazacağım.")
        "PHOTO" -> EvoLine(EvoMood.IDLE, "Tabelanın, menünün ya da belgenin fotoğrafını çek; yazıyı okuyup çeviririm.")
        "RECORDS" -> EvoLine(EvoMood.IDLE, "Henüz kayıt yok. Yaptığın her konuşmayı burada saklarım.")
        else -> EvoLine(EvoMood.IDLE, "Hazırım.")
    }

    fun notUnderstood(): EvoLine = EvoLine(EvoMood.WORRIED, "Bunu tam duyamadım. Biraz daha yakından tekrar eder misin?")

    fun noMicSignal(headsetMic: Boolean): EvoLine = if (headsetMic) {
        EvoLine(EvoMood.WORRIED, "Kulaklık mikrofonundan ses gelmiyor. Telefon mikrofonuna geçmeyi dene.", EvoAction.OPEN_SETTINGS)
    } else {
        EvoLine(EvoMood.WORRIED, "Mikrofondan ses gelmiyor. Başka bir uygulama kullanıyor olabilir.", EvoAction.RUN_MIC_TEST)
    }

    fun cloudVoiceFallback(): EvoLine =
        EvoLine(EvoMood.IDLE, "Bulut sesime ulaşamadım; şimdilik telefonun sesiyle okuyorum.")

    fun quotaLow(remainingSeconds: Long): EvoLine? = when {
        remainingSeconds <= 0 -> EvoLine(EvoMood.WORRIED, "Bugünkü ücretsiz süren doldu. Premium kodun varsa hemen açabilirim.", EvoAction.ENTER_CODE)
        remainingSeconds < 60 -> EvoLine(EvoMood.IDLE, "Bugün için ${remainingSeconds} saniyen kaldı.", EvoAction.ENTER_CODE)
        else -> null
    }

    fun premiumActivated(days: Long): EvoLine =
        EvoLine(EvoMood.HAPPY, "Premium açıldı! ${days} gün boyunca çok daha uzun konuşabiliriz.")

    /** Bir hatayı Evo'nun diline çevirir: ne oldu + tek eylem. */
    fun forError(error: Throwable): EvoLine = when (error) {
        is ApiKeyMissingException -> EvoLine(EvoMood.WORRIED, "Çalışmak için bir hesaba bağlanmam gerekiyor.", EvoAction.OPEN_SETTINGS)
        is NetworkException -> EvoLine(EvoMood.WORRIED, "İnternete ulaşamıyorum. Bağlantı gelince kaldığımız yerden devam ederiz.", EvoAction.RETRY)
        is TranslationParseException -> EvoLine(EvoMood.WORRIED, "Çeviride bir şey ters gitti. Bir kez daha söyler misin?", EvoAction.RETRY)
        is ApiHttpException -> when (error.code) {
            401 -> EvoLine(EvoMood.WORRIED, "Hesabıma giriş yapamadım. Ayarlardan bağlantıyı yenileyelim.", EvoAction.OPEN_SETTINGS)
            429 -> EvoLine(
                EvoMood.WORRIED,
                error.serviceMessage ?: "Şu an çok yoğunum ya da bugünkü süren doldu.",
                if (error.serviceMessage?.contains("süre", ignoreCase = true) == true) EvoAction.ENTER_CODE else EvoAction.RETRY,
            )
            403, 404 -> EvoLine(EvoMood.WORRIED, "Bu ayarla çalışamıyorum: ${error.userMessage().substringBefore('\n')}", EvoAction.OPEN_SETTINGS)
            in 500..599 -> EvoLine(EvoMood.WORRIED, "Çeviri servisi şu an yanıt vermiyor. Birazdan tekrar deneyelim.", EvoAction.RETRY)
            else -> EvoLine(EvoMood.WORRIED, error.userMessage().substringBefore('\n'), EvoAction.RETRY)
        }
        else -> EvoLine(EvoMood.WORRIED, error.message?.take(140) ?: "Beklenmedik bir şey oldu.", EvoAction.RETRY)
    }
}
