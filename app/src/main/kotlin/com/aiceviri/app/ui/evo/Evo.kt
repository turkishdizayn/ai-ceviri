package com.aiceviri.app.ui.evo

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aiceviri.core.evo.EvoAction
import com.aiceviri.core.evo.EvoLine
import com.aiceviri.core.evo.EvoMood

/** Evo'nun renkleri (docs/EVO.md). */
object EvoColors {
    val Sky = Color(0xFF38BDF8)
    val Indigo = Color(0xFF6366F1)
    val Orange = Color(0xFFF97316)
    val Ink = Color(0xFF101A2E)
    val Eye = Color(0xFFFCFCFA)
}

/**
 * Evo: yuvarlak, gökyüzü mavisinden çivit rengine geçen bir "ses damlası".
 * Robot değil; iki göz, bir ağız ve dinlerken/konuşurken yanlarında ses dalgaları.
 *
 * @param level 0..1 mikrofon seviyesi; dinlerken dalgaların büyüklüğünü belirler.
 */
@Composable
fun EvoAvatar(
    mood: EvoMood,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    level: Float = 0f,
) {
    val t = rememberInfiniteTransition(label = "evo")
    // Göz kırpma: ~3,6 sn'de bir kısa kırpış
    val blink by t.animateFloat(
        initialValue = 1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            keyframes {
                durationMillis = 3600
                1f at 0
                1f at 3300
                0.12f at 3420
                1f at 3600
            }
        ),
        label = "blink",
    )
    // Konuşurken ağız
    val talk by t.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(240, easing = LinearEasing), RepeatMode.Reverse),
        label = "talk",
    )
    // Dinlerken / konuşurken dalgalar
    val pulse by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse",
    )
    // Düşünürken hafif sallanma
    val sway by t.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "sway",
    )

    val description = when (mood) {
        EvoMood.IDLE -> "Evo hazır"
        EvoMood.LISTENING -> "Evo dinliyor"
        EvoMood.THINKING -> "Evo düşünüyor"
        EvoMood.SPEAKING -> "Evo konuşuyor"
        EvoMood.HAPPY -> "Evo mutlu"
        EvoMood.WORRIED -> "Evo endişeli"
    }

    Canvas(
        modifier
            .size(size)
            .semantics { contentDescription = description },
    ) {
        val w = this.size.width
        val c = Offset(w / 2, w / 2)
        val r = w * 0.36f

        // Ses dalgaları (gövdenin iki yanında)
        if (mood == EvoMood.LISTENING || mood == EvoMood.SPEAKING) {
            val strength = if (mood == EvoMood.LISTENING) 0.35f + level.coerceIn(0f, 1f) * 0.65f else 0.8f
            drawWaves(c, r, pulse, strength)
        }

        // Gövde
        drawCircle(
            brush = Brush.linearGradient(
                listOf(EvoColors.Sky, EvoColors.Indigo),
                start = Offset(c.x - r, c.y - r),
                end = Offset(c.x + r, c.y + r),
            ),
            radius = r,
            center = c,
        )
        // Parlama
        drawCircle(Color.White.copy(alpha = 0.22f), radius = r * 0.28f, center = Offset(c.x - r * 0.42f, c.y - r * 0.48f))

        // Yanaklar (mutluyken)
        if (mood == EvoMood.HAPPY || mood == EvoMood.SPEAKING) {
            drawCircle(EvoColors.Orange.copy(alpha = 0.45f), radius = r * 0.11f, center = Offset(c.x - r * 0.55f, c.y + r * 0.18f))
            drawCircle(EvoColors.Orange.copy(alpha = 0.45f), radius = r * 0.11f, center = Offset(c.x + r * 0.55f, c.y + r * 0.18f))
        }

        // Gözler
        val eyeDx = r * 0.36f
        val eyeY = c.y - r * 0.12f
        val eyeW = r * 0.26f
        val eyeH = r * 0.36f * (if (mood == EvoMood.HAPPY) 0.75f else 1f) * blink
        val look = when (mood) {
            EvoMood.THINKING -> Offset(r * 0.06f * sway, -r * 0.08f)
            EvoMood.WORRIED -> Offset(0f, r * 0.04f)
            else -> Offset.Zero
        }
        for (side in listOf(-1f, 1f)) {
            val ec = Offset(c.x + side * eyeDx, eyeY)
            drawOval(EvoColors.Eye, topLeft = Offset(ec.x - eyeW / 2, ec.y - eyeH / 2), size = Size(eyeW, eyeH))
            if (blink > 0.5f) {
                val pr = eyeW * 0.28f
                drawCircle(EvoColors.Ink, radius = pr, center = Offset(ec.x + look.x, ec.y + look.y + eyeH * 0.08f))
            }
        }
        // Endişeli kaşlar
        if (mood == EvoMood.WORRIED) {
            for (side in listOf(-1f, 1f)) {
                val x = c.x + side * eyeDx
                drawLine(
                    EvoColors.Eye, Offset(x - eyeW * 0.6f, eyeY - eyeH * 0.75f - side * r * 0.04f),
                    Offset(x + eyeW * 0.6f, eyeY - eyeH * 0.75f + side * r * 0.04f),
                    strokeWidth = r * 0.06f, cap = StrokeCap.Round,
                )
            }
        }

        // Ağız
        val mouthY = c.y + r * 0.36f
        val stroke = Stroke(width = r * 0.08f, cap = StrokeCap.Round)
        when (mood) {
            EvoMood.SPEAKING -> {
                val h = r * 0.24f * talk
                drawOval(EvoColors.Ink, topLeft = Offset(c.x - r * 0.15f, mouthY - h / 2), size = Size(r * 0.3f, h.coerceAtLeast(r * 0.05f)))
            }
            EvoMood.LISTENING -> drawCircle(EvoColors.Ink, radius = r * 0.07f, center = Offset(c.x, mouthY))
            EvoMood.THINKING -> drawLine(EvoColors.Ink, Offset(c.x - r * 0.12f, mouthY), Offset(c.x + r * 0.14f, mouthY - r * 0.04f), strokeWidth = r * 0.08f, cap = StrokeCap.Round)
            EvoMood.WORRIED -> drawArc(
                EvoColors.Ink, startAngle = 200f, sweepAngle = 140f, useCenter = false,
                topLeft = Offset(c.x - r * 0.2f, mouthY - r * 0.02f), size = Size(r * 0.4f, r * 0.26f), style = stroke,
            )
            EvoMood.HAPPY -> drawArc(
                EvoColors.Ink, startAngle = 10f, sweepAngle = 160f, useCenter = false,
                topLeft = Offset(c.x - r * 0.26f, mouthY - r * 0.24f), size = Size(r * 0.52f, r * 0.36f), style = stroke,
            )
            EvoMood.IDLE -> drawArc(
                EvoColors.Ink, startAngle = 20f, sweepAngle = 140f, useCenter = false,
                topLeft = Offset(c.x - r * 0.18f, mouthY - r * 0.16f), size = Size(r * 0.36f, r * 0.22f), style = stroke,
            )
        }
    }
}

private fun DrawScope.drawWaves(c: Offset, r: Float, pulse: Float, strength: Float) {
    for (i in 0..1) {
        val p = (pulse + i * 0.5f) % 1f
        val radius = r * (1.08f + 0.3f * p * strength)
        val alpha = (1f - p) * 0.55f * strength
        val stroke = Stroke(width = r * 0.07f, cap = StrokeCap.Round)
        for (start in listOf(-35f, 145f)) {
            drawArc(
                EvoColors.Sky.copy(alpha = alpha), startAngle = start, sweepAngle = 70f, useCenter = false,
                topLeft = Offset(c.x - radius, c.y - radius), size = Size(radius * 2, radius * 2), style = stroke,
            )
        }
    }
}

/** Evo'nun konuşma balonu. Çeviri metinleri ASLA bununla gösterilmez; yalnızca Evo'nun kendi sözleri. */
@Composable
fun EvoBubble(
    line: EvoLine,
    modifier: Modifier = Modifier,
    avatarSize: Dp = 48.dp,
    level: Float = 0f,
    onAction: ((EvoAction) -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        EvoAvatar(line.mood, size = avatarSize, level = level)
        Spacer(Modifier.width(8.dp))
        Column(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp))
                .background(
                    if (line.mood == EvoMood.WORRIED) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.surface
                )
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = if (line.action != null || onDismiss != null) 2.dp else 10.dp),
        ) {
            Text(
                line.text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (line.mood == EvoMood.WORRIED) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(end = 8.dp),
            )
            if (line.action != null || onDismiss != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (onDismiss != null) TextButton(onClick = onDismiss) { Text("Tamam") }
                    val action = line.action
                    if (action != null && onAction != null) TextButton(onClick = { onAction(action) }) { Text(action.label) }
                }
            }
        }
    }
}
