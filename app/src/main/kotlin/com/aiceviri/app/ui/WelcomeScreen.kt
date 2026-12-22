package com.aiceviri.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aiceviri.app.R
import com.aiceviri.app.audio.HeadsetInfo
import com.aiceviri.app.data.AppSettings
import com.aiceviri.app.ui.evo.EvoAvatar
import com.aiceviri.app.ui.theme.Navy
import com.aiceviri.app.ui.theme.Sky
import com.aiceviri.core.evo.EvoMood
import com.aiceviri.core.evo.EvoScript
import com.aiceviri.core.model.Language

/**
 * İlk açılış: Evo kendini tanıtır (3 kısa adım), dil çifti seçilir,
 * bağlantı yöntemi belirlenir. Her adım atlanabilir.
 */
@Composable
fun WelcomeScreen(
    settings: AppSettings,
    headset: HeadsetInfo?,
    accountBusy: Boolean,
    accountMessage: String?,
    onLanguageA: (Language) -> Unit,
    onLanguageB: (Language) -> Unit,
    onSwap: () -> Unit,
    onConnect: (String, (Boolean) -> Unit) -> Unit,
    onUseOwnKey: () -> Unit,
    onFinish: () -> Unit,
) {
    val intro = remember { EvoScript.welcome() }
    var step by rememberSaveable { mutableIntStateOf(0) }
    val lastIntro = intro.size - 1
    val langStep = intro.size
    val connectStep = intro.size + 1

    Column(
        Modifier
            .fillMaxSize()
            .background(Navy)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = onFinish) { Text("Geç", color = Color.White.copy(alpha = 0.7f)) }
        }
        Spacer(Modifier.height(24.dp))

        val mood = when {
            step <= lastIntro -> intro[step].mood
            step == langStep -> EvoMood.THINKING
            else -> EvoMood.HAPPY
        }
        EvoAvatar(mood, size = 160.dp)
        Spacer(Modifier.height(24.dp))

        val speech = when {
            step <= lastIntro -> intro[step].text
            step == langStep -> EvoScript.headset(headset?.name).text + " Sen hangi dili konuşuyorsun, karşındaki hangisini?"
            else -> "Son adım: nasıl çalışayım? Bir Tercumo sunucusuna bağlanabilir ya da kendi anahtarını kullanabilirsin."
        }
        Text(
            speech,
            color = Color.White,
            fontSize = 20.sp,
            lineHeight = 28.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(28.dp))

        when {
            step <= lastIntro -> {
                Dots(count = connectStep + 1, current = step)
                Spacer(Modifier.height(24.dp))
                Button(onClick = { step++ }, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(16.dp)) {
                    Text(if (step == 0) "Tanıştığımıza memnun oldum" else "Devam")
                }
            }
            step == langStep -> {
                Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Sen", style = MaterialTheme.typography.labelMedium)
                            LanguagePicker(settings.languageA, onLanguageA)
                        }
                        TextButton(onClick = onSwap, modifier = Modifier.padding(top = 16.dp)) { Text("⇄", fontSize = 20.sp) }
                        Column(Modifier.weight(1f)) {
                            Text("Karşındaki", style = MaterialTheme.typography.labelMedium)
                            LanguagePicker(settings.languageB, onLanguageB)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Dots(count = connectStep + 1, current = step)
                Spacer(Modifier.height(24.dp))
                Button(onClick = { step++ }, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(16.dp)) {
                    Text("Devam")
                }
            }
            else -> {
                var url by rememberSaveable { mutableStateOf("") }
                Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Tercumo sunucusu", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("Anahtar gerekmez; ücretsiz günlük süre ve premium kodlar.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            label = { Text("Sunucu adresi") },
                            placeholder = { Text("api.tercumo.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = { onConnect(url) { ok -> if (ok) onFinish() } },
                            enabled = !accountBusy && url.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (accountBusy) "Bağlanıyor…" else "Bağlan ve başla") }
                        accountMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onUseOwnKey,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                ) { Text("Kendi OpenAI / Groq anahtarımı gireceğim") }
                Spacer(Modifier.height(16.dp))
                Dots(count = connectStep + 1, current = step)
            }
        }
    }
}

@Composable
private fun Dots(count: Int, current: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(count) { i ->
            Box(
                Modifier
                    .size(if (i == current) 10.dp else 8.dp)
                    .clip(CircleShape)
                    .background(if (i == current) Sky else Color.White.copy(alpha = 0.3f)),
            )
        }
    }
}
