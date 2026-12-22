# AI Çeviri Sunucusu

Uygulama ile yapay zekâ servisi (OpenAI vb.) arasında duran sunucu. Görevi:

- **API anahtarını saklamak**: anahtar yalnızca sunucuda durur, uygulamaya hiç gitmez.
- **Hesap ve kota**: her cihaz otomatik, isimsiz bir hesap alır; ücretsiz kullanıcıya günlük süre sınırı uygulanır.
- **Premium kodlar**: satıcılara parti parti kod üretilir; kullanılan kod kullanıcıyı premium yapar ve satıcısına bağlar.
- **Satıcı raporu**: kaç kod üretildi, kaçı kullanıldı, kullanıcılar kaç dakika kullandı.
- **Model denetimi**: yalnızca izin verilen modeller kullanılabilir; kapanan eski model adları güncel karşılığına çevrilir.

**Konuşma içeriği (ses, metin, çeviri) sunucuda hiçbir zaman saklanmaz ve günlüğe yazılmaz.** Yalnızca hesap, kod ve günlük kullanım süresi tutulur.

## Mimari

```
Uygulama ──HTTPS──► Caddy (SSL) ──► AI Çeviri sunucusu (Kotlin/Ktor) ──► OpenAI
                                          │
                                          └──► PostgreSQL (hesap, kod, kullanım)
```

Sunucu, OpenAI ile **aynı adresleri** sunar (`/v1/audio/transcriptions`, `/v1/chat/completions`, `/v1/audio/speech`). Bu yüzden uygulamada yalnızca "Servis adresi" ve "API anahtarı" (jeton) değişir.

## API

### Uygulama

| Uç | Açıklama |
|---|---|
| `POST /api/v1/devices` `{"deviceId":"…"}` | Cihazı kaydeder (zaten varsa aynı hesabı verir). Cevapta `token`, `plan`, kalan süre. |
| `GET /api/v1/me` | Plan ve bugünkü kullanım. |
| `POST /api/v1/codes/redeem` `{"code":"ACV-XXXX-XXXX-XXXX"}` | Premium kodu kullanır. 404: bulunamadı, 409: kullanılmış. |
| `POST /v1/audio/transcriptions` | Konuşma tanıma (kota buradan düşer: ses süresi kadar). |
| `POST /v1/chat/completions` | Çeviri ve bulut sesi. |
| `POST /v1/audio/speech` | Klasik seslendirme (izinli modelle). |

Uygulama uçlarında başlık: `Authorization: Bearer <token>`. Hatalar OpenAI biçimindedir (`{"error":{"message":"…"}}`) ve mesajlar Türkçedir; uygulama bunları olduğu gibi gösterir.

### Yönetim

Başlık: `X-Admin-Token: <ADMIN_TOKEN>`

```bash
# Satıcı ekle
curl -X POST https://api.alanadi.com/admin/v1/sellers \
  -H "X-Admin-Token: $ADMIN_TOKEN" -d '{"name":"Teknolife"}'

# 100 adet, 365 günlük premium kod üret
curl -X POST https://api.alanadi.com/admin/v1/sellers/<satıcıId>/codes \
  -H "X-Admin-Token: $ADMIN_TOKEN" -d '{"count":100,"premiumDays":365}'

# Rapor
curl https://api.alanadi.com/admin/v1/sellers/<satıcıId>/report -H "X-Admin-Token: $ADMIN_TOKEN"
```

## Ayarlar (ortam değişkenleri)

| Değişken | Zorunlu | Açıklama |
|---|---|---|
| `UPSTREAM_API_KEY` | ✔ | OpenAI (veya uyumlu servis) anahtarı |
| `TOKEN_SECRET` | ✔ | En az 32 karakter rastgele değer (`openssl rand -base64 48`) |
| `ADMIN_TOKEN` | ✔ | En az 24 karakter rastgele değer |
| `UPSTREAM_BASE_URL` | | Varsayılan `https://api.openai.com/v1` |
| `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` | | PostgreSQL. Boşsa bellekte tutar (yalnızca deneme) |
| `FREE_SECONDS_PER_DAY` | | Ücretsiz günlük süre, varsayılan 300 (5 dk) |
| `PREMIUM_SECONDS_PER_DAY` | | Premium günlük üst sınır, varsayılan 14400 (4 saat) |
| `REQUESTS_PER_MINUTE` | | Kullanıcı başına dakikalık istek, varsayılan 120 |
| `ALLOWED_MODELS` | | Virgülle; varsayılan `gpt-transcribe,gpt-live-transcribe,gpt-6-luna,gpt-audio-1.5` |
| `TIMEZONE` | | Günlük sıfırlama saat dilimi, varsayılan `Europe/Istanbul` |
| `PORT` | | Varsayılan 8080 |

Ayarlar eksikse sunucu başlamaz ve hangi ayarın eksik olduğunu yazar.

## Ubuntu sunucuya kurulum (adım adım)

**Gerekenler:** Ubuntu 22.04/24.04, 2 çekirdek, 4 GB RAM, 40 GB disk; bir alan adı (ör. `api.alanadi.com`) ve DNS'te bu sunucunun IP'sini gösteren bir A kaydı.

1. **Docker'ı kurun**
   ```bash
   curl -fsSL https://get.docker.com | sudo sh
   sudo usermod -aG docker $USER   # sonra oturumu kapatıp açın
   ```
2. **Depoyu indirin**
   ```bash
   git clone https://github.com/turkishdizayn/ai-ceviri.git
   cd ai-ceviri/deploy
   ```
3. **Ayarları doldurun**
   ```bash
   cp .env.example .env
   openssl rand -base64 48   # TOKEN_SECRET için
   openssl rand -base64 32   # ADMIN_TOKEN için
   openssl rand -base64 24   # DATABASE_PASSWORD için
   nano .env
   ```
4. **Güvenlik duvarı**
   ```bash
   sudo ufw allow OpenSSH && sudo ufw allow 80 && sudo ufw allow 443 && sudo ufw enable
   ```
5. **Başlatın** (GitHub'da hazır derlenmiş imaj çekilir)
   ```bash
   docker compose pull
   docker compose up -d
   docker compose logs -f server   # "sunucusu :8080 portunda başlıyor" satırını görün
   curl https://api.alanadi.com/health   # "ok"
   ```
6. **Güncelleme**
   ```bash
   git pull && docker compose pull && docker compose up -d
   ```

### Hazır imaj (GitHub Container Registry)

`main` dalına her yüklemede GitHub Actions sunucuyu derler, testlerini çalıştırır ve imajı yayınlar:

- `ghcr.io/turkishdizayn/ai-ceviri-server:latest` — son sürüm
- `ghcr.io/turkishdizayn/ai-ceviri-server:<commit>` — belirli bir sürüme sabitlemek için

İlk yayından sonra paket GitHub'da **özel (private)** olabilir. Sunucunun şifresiz çekebilmesi için GitHub → profil → *Packages* → `ai-ceviri-server` → *Package settings* → *Change visibility* → **Public** yapın; ya da sunucuda bir kez `docker login ghcr.io` ile giriş yapın (kullanıcı adı + `read:packages` yetkili kişisel erişim jetonu).

### Uygulamayı bağlamak

Uygulamada **Ayarlar → Tercumo hesabı → Sunucu adresi** alanına alan adınızı yazıp **Bağlan**'a basın (ilk açılış rehberinde de sorulur). Uygulama cihazı otomatik kaydeder, jetonu saklar; API anahtarı girmek gerekmez. Premium kodlar aynı ekrandan kullanılır.

Veritabanı yedeği: `docker compose exec db pg_dump -U aiceviri aiceviri > yedek.sql`

## Sıradaki adımlar

- Uygulamanın sunucuya bağlanması: ilk açılışta cihaz kaydı, jetonla istek, "Premium kodu gir" ekranı, kalan süre göstergesi.
- Google Play Faturalandırma ile abonelik ve sunucuda satın alma doğrulaması.
- Play Integrity ile isteğin gerçekten uygulamadan geldiğinin doğrulanması.
- Basit bir satıcı paneli (web).
- Sesin Opus ile sıkıştırılması (veri kullanımı ~10 kat azalır).
