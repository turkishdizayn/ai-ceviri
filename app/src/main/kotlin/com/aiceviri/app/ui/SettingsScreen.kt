package com.aiceviri.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.aiceviri.app.data.AppSettings
import com.aiceviri.app.data.ServicePreset
import com.aiceviri.core.openai.KeyHints
import com.aiceviri.core.model.Tone
import com.aiceviri.app.ui.evo.EvoBubble
import com.aiceviri.core.account.AccountInfo
import com.aiceviri.core.evo.EvoLine
import com.aiceviri.core.evo.EvoMood

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onChange: ((AppSettings) -> AppSettings) -> Unit,
    onBack: () -> Unit,
    testing: Boolean = false,
    diagnostic: String? = null,
    level: Float = 0f,
    onMicTest: () -> Unit = {},
    onSpeakerTest: () -> Unit = {},
    onVerifyKey: () -> Unit = {},
    account: AccountInfo? = null,
    accountBusy: Boolean = false,
    accountMessage: String? = null,
    onConnect: (String) -> Unit = {},
    onDisconnect: () -> Unit = {},
    onRedeem: (String) -> Unit = {},
    onRefresh: () -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize()) {
        Header("Ayarlar", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("Tercumo hesabı")
            AccountSection(settings, account, accountBusy, accountMessage, onConnect, onDisconnect, onRedeem, onRefresh)

            Text(
                "Tercumo sürüm " + remember {
                    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            Section("Test")
            Text(
                "Bir şey çalışmıyorsa önce bu testleri yapın; sonuç sorunun mikrofonda mı, servis ayarında mı, seste mi olduğunu gösterir.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onMicTest, enabled = !testing, modifier = Modifier.weight(1f)) { Text("🎤 Mikrofon testi") }
                Button(onClick = onSpeakerTest, enabled = !testing, modifier = Modifier.weight(1f)) { Text("🔊 Ses testi") }
            }
            if (testing) LevelMeter(level, true)
            diagnostic?.let {
                Card {
                    Text(it, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }

            if (!settings.useServer) {
            Section("Kendi anahtarınla kullan")
            ServicePreset.entries.forEach { preset ->
                OutlinedButton(onClick = { onChange(preset.apply) }, modifier = Modifier.fillMaxWidth()) {
                    Text(preset.title)
                }
            }
            Text(
                "Hazır ayar servis adresini ve modelleri doldurur; API anahtarını o servisten alıp aşağıya girin.",
                style = MaterialTheme.typography.bodySmall,
            )

            Section("Yapay zekâ servisi")
            OutlinedTextField(
                value = settings.apiKey,
                onValueChange = { v ->
                    val key = v.trim().removeSurrounding("\"")
                    onChange { cur ->
                        // Anahtar başka servise aitse (ör. OpenAI anahtarı + Groq adresi) hazır ayarı kendiliğinden seç.
                        when (KeyHints.mismatch(key, cur.baseUrl)) {
                            KeyHints.Provider.OPENAI -> ServicePreset.OPENAI.apply(cur)
                            KeyHints.Provider.GROQ -> ServicePreset.GROQ.apply(cur)
                            null -> cur
                        }.copy(apiKey = key)
                    }
                },
                label = { Text("API anahtarı") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = onVerifyKey,
                enabled = !testing && settings.apiKey.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Anahtarı doğrula") }
            OutlinedTextField(
                value = settings.baseUrl,
                onValueChange = { v -> onChange { it.copy(baseUrl = v.trim()) } },
                label = { Text("Servis adresi (OpenAI uyumlu)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Varsayılan OpenAI'dır. OpenAI uyumlu başka bir servis veya kendi sunucunuz (önerilen) da girilebilir.",
                style = MaterialTheme.typography.bodySmall,
            )

            Section("Modeller")
            ModelField("Konuşma → metin modeli", settings.sttModel) { v -> onChange { it.copy(sttModel = v) } }
            ModelField("Çeviri modeli", settings.translateModel) { v -> onChange { it.copy(translateModel = v) } }
            ModelField("Seslendirme modeli", settings.ttsModel) { v -> onChange { it.copy(ttsModel = v) } }
            Text(
                if (settings.useDeviceTts) "Seslendirme: telefonun kendi sesi (ücretsiz, internetsiz)."
                else "Seslendirme: bulut modeli. Telefonun ücretsiz sesini kullanmak için boş bırakın.",
                style = MaterialTheme.typography.bodySmall,
            )
            ModelField("Ses (voice)", settings.ttsVoice) { v -> onChange { it.copy(ttsVoice = v) } }
            Text(
                "OpenAI sesleri: alloy, ash, ballad, coral, echo, sage, shimmer, verse, marin, cedar. " +
                    "Kapanan OpenAI modelleri uygulama açılışında otomatik olarak güncel karşılıklarına taşınır.",
                style = MaterialTheme.typography.bodySmall,
            )

            } // !useServer

            Section("Çeviri üslubu")
            Tone.entries.forEach { tone ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = settings.tone == tone, onClick = { onChange { it.copy(tone = tone) } }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = settings.tone == tone, onClick = { onChange { it.copy(tone = tone) } })
                    Text(
                        when (tone) {
                            Tone.NATURAL -> "Doğal (günlük konuşma)"
                            Tone.FORMAL -> "Resmi (iş görüşmesi)"
                            Tone.CASUAL -> "Samimi (arkadaş arası)"
                        }
                    )
                }
            }
            OutlinedTextField(
                value = settings.domain,
                onValueChange = { v -> onChange { it.copy(domain = v) } },
                label = { Text("Konu / alan (isteğe bağlı)") },
                placeholder = { Text("ör. otel resepsiyonu, tıp, inşaat, e-ticaret") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Section("Ses")
            SwitchRow(
                title = "Çevirileri sesli oku",
                checked = settings.speakTranslations,
                onChecked = { v -> onChange { it.copy(speakTranslations = v) } },
            )
            SwitchRow(
                title = "Kulaklık mikrofonunu kullan",
                subtitle = "Bluetooth kulaklığın mikrofonu (SCO). Kapalıyken telefon mikrofonu kullanılır; Bluetooth mikrofonları dar bantlı olduğu için telefon mikrofonu genelde daha doğru sonuç verir.",
                checked = settings.useHeadsetMic,
                onChecked = { v -> onChange { it.copy(useHeadsetMic = v) } },
            )
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun ModelField(label: String, value: String, onValue: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValue(it.trim()) },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChecked: (Boolean) -> Unit, subtitle: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun AccountSection(
    settings: AppSettings,
    account: AccountInfo?,
    busy: Boolean,
    message: String?,
    onConnect: (String) -> Unit,
    onDisconnect: () -> Unit,
    onRedeem: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    if (!settings.useServer) {
        var url by remember { mutableStateOf("") }
        EvoBubble(
            EvoLine(
                EvoMood.IDLE,
                "Tercumo sunucusuna bağlanırsan anahtar girmen gerekmez; ücretsiz süren ve premium kodların burada görünür.",
            ),
            avatarSize = 40.dp,
        )
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Sunucu adresi") },
            placeholder = { Text("api.tercumo.com") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { onConnect(url) }, enabled = !busy && url.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "Bağlanıyor…" else "Bağlan")
        }
    } else {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(settings.serverUrl, style = MaterialTheme.typography.labelMedium)
                if (account == null) {
                    Text("Hesap bilgisi yükleniyor…")
                } else {
                    val days = account.premiumDaysLeft(System.currentTimeMillis())
                    Text(
                        if (account.premium) "★ Premium · $days gün kaldı" else "Ücretsiz plan",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        "Bugün: ${account.usedSecondsToday / 60} dk kullanıldı · ${account.remainingMinutes} dk kaldı",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onRefresh, enabled = !busy) { Text("Yenile") }
                    TextButton(onClick = onDisconnect, enabled = !busy) { Text("Bağlantıyı kes") }
                }
            }
        }
        var code by remember { mutableStateOf("") }
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.uppercase() },
            label = { Text("Premium kod") },
            placeholder = { Text("ACV-XXXX-XXXX-XXXX") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { onRedeem(code); code = "" },
            enabled = !busy && code.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Kodu kullan") }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
