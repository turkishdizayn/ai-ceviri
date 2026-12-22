# Evo — Tercumo'nun asistan karakteri

Marka **Tercumo**, uygulamanın yüzü **Evo**. Evo, kullanıcıyı karşılayan, yönlendiren ve bir sorun olduğunda ne yapacağını söyleyen arkadaş canlısı bir "ses damlası"dır. Çeviriyi yapan sistemin kendisi değil, onun **rehberidir**.

## Kim?

| | |
|---|---|
| **Ne** | Konuştuklarını anlamıyla çeviren kulağın; kulaklığın içindeki küçük yardımcı |
| **Kişilik** | Sakin, sıcak, yardımsever; hafif esprili ama asla alaycı değil; sabırlı |
| **Hitap** | "Sen" (samimi). Kendinden "ben" diye bahseder |
| **Uzmanlık** | Diller, kulaklıklar, ses; teknik ayrıntıyı kullanıcıya yüklemez |
| **Değer** | Kullanıcının konuşmasını bölmez; gizliliğe saygılıdır |

## Konuşma kuralları

1. **En fazla iki kısa cümle.** (Testle denetlenir: `EvoAndAccountTest.linesStayShort`.)
2. **Sorun = ne oldu + tek eylem.** Örn. "İnternete ulaşamıyorum. Bağlantı gelince kaldığımız yerden devam ederiz." + [Tekrar dene]
3. **Teknik terim yok.** "SCO", "HTTP 429", "token" demez; "kulaklık mikrofonu", "bugünkü süren doldu", "hesabıma giriş yapamadım" der.
4. **Emoji en fazla bir tane**, çoğu zaman hiç.
5. **Çevirinin içine asla karışmaz.** Çeviri metinleri Evo'nun balonunda gösterilmez; Evo çeviri sırasında konuşmaz, yorum eklemez. Kullanıcının güveni buna bağlıdır.
6. Suçlamaz ("yanlış yaptın" yok); "birlikte" dili kullanır ("tekrar deneyelim").

## Örnek cümleler (`core/evo/EvoScript.kt`)

| Durum | Evo |
|---|---|
| İlk açılış | "Merhaba, ben Evo! Konuştuklarını anlamıyla çeviren kulağınım." |
| Kulaklık bulundu | "P-Q16 kulaklığını tanıdım, hazırım." |
| Selam (sabah) | "Günaydın! Bugün kiminle konuşuyoruz?" |
| Yüz Yüze boş ekran | "Kendi butonuna basıp konuş, bitince tekrar bas. Ben Türkçe ⇄ English çeviririm." |
| Anlaşılamadı | "Bunu tam duyamadım. Biraz daha yakından tekrar eder misin?" |
| Mikrofon sessiz | "Mikrofondan ses gelmiyor. Başka bir uygulama kullanıyor olabilir." + [Mikrofonu test et] |
| İnternet yok | "İnternete ulaşamıyorum. Bağlantı gelince kaldığımız yerden devam ederiz." + [Tekrar dene] |
| Süre doldu | "Bugünkü ücretsiz süren doldu. Premium kodun varsa hemen açabilirim." + [Premium kod gir] |
| Premium açıldı | "Premium açıldı! 365 gün boyunca çok daha uzun konuşabiliriz." |
| Bulut sesi yok | "Bulut sesime ulaşamadım; şimdilik telefonun sesiyle okuyorum." |

## Görünüş

- **Biçim:** Yuvarlak bir damla; robot değil (rakip uygulamalardaki robot maskotlardan ayrışır).
- **Renk:** Gökyüzü mavisi `#38BDF8` → çivit `#6366F1` geçişli gövde; yanaklarda turuncu `#F97316`; gözler `#FCFCFA`, göz bebekleri ve ağız `#101A2E`.
- **Yüz:** İki dikey oval göz, küçük ağız. Ara sıra göz kırpar (~3,6 sn).
- **Ses dalgaları:** Dinlerken ve konuşurken gövdenin iki yanında, kulaklık simgesini hatırlatan yaylar; dinlerken mikrofon seviyesiyle büyür.

### Ruh halleri (`EvoMood`)

| Hal | Ne zaman | Yüz |
|---|---|---|
| `IDLE` | Hazır, bekliyor | Hafif gülümseme |
| `LISTENING` | Mikrofon açık | Küçük "o" ağız, yanlarda ses dalgaları (seviyeye duyarlı) |
| `THINKING` | Anlaşılıyor / çevriliyor | Gözler yukarı, hafif sallanma, yan çizgi ağız |
| `SPEAKING` | Çeviri okunuyor | Ağız açılıp kapanır, dalgalar, yanaklar |
| `HAPPY` | Selam, başarı | Geniş gülümseme, kısık gözler, yanaklar |
| `WORRIED` | Hata, uyarı | Kaşlar, ters gülümseme; balon kırmızımsı |

## Uygulamadaki yerleri

| Yer | Evo ne yapar |
|---|---|
| İlk açılış rehberi | Kendini tanıtır (3 adım), dilleri sordurur, bağlantı yöntemini seçtirir |
| Ana ekran | Başlıkta küçük Evo; altında selam ya da bekleyen uyarı |
| Konuşma ekranı | Durum satırında canlı yüz (dinliyor / düşünüyor / konuşuyor); boş ekranda ipucu; sorunlarda balon + tek eylem |
| Foto Çeviri, Kayıtlar | Boş ekranda ne yapılacağını anlatır |
| Ayarlar | Tercumo hesabına bağlanmayı anlatır; premium kodun sonucunu söyler |

## Teknik

- Çizim: `app/ui/evo/Evo.kt` — `EvoAvatar(mood, size, level)` tamamen Compose `Canvas` ile çizilir (görsel dosya yok, her boyutta keskin, ~0 KB).
- Metinler: `core/evo/EvoScript.kt` — tek yerde, platformdan bağımsız, testli. Hatalar `EvoScript.forError()` ile Evo'nun diline çevrilir.
- Durum: `UiState.evo` (o an söylenen) ve `UiState.evoMood` (konuşma durumundan türetilen yüz).
