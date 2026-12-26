package org.velamessages.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

enum class ScreenEffectKind {
    CONFETTI,
    HEARTS,
    FIREWORKS
}

private val FIREWORKS_REGEX = Regex(
    "\\b(fireworks?|happy new year|happy diwali|happy 4th|kaboom)\\b",
    RegexOption.IGNORE_CASE
)
private val HEARTS_REGEX = Regex(
    "\\b(i love you|love you|happy valentine'?s?|xoxo)\\b",
    RegexOption.IGNORE_CASE
)
private val CONFETTI_REGEX = Regex(
    "\\b(congratulations|congrats|happy birthday|hbd|happy anniversary|celebrate|cheers|mazel tov)\\b",
    RegexOption.IGNORE_CASE
)

private val FIREWORKS_EMOJIS = listOf("🎆", "🎇")
private val HEARTS_EMOJIS = listOf("❤️", "💕", "💖", "💗", "😍", "🥰", "💘", "💝")
private val CONFETTI_EMOJIS = listOf("🎉", "🎊", "🥳", "🎂", "🎈")

/**
 * Detects whether [messageBody] should trigger a celebratory full-screen overlay effect.
 */
fun detectScreenEffect(messageBody: String): ScreenEffectKind? {
    val text = messageBody.trim()
    if (text.isEmpty()) return null
    if (FIREWORKS_EMOJIS.any { text.contains(it) } || FIREWORKS_REGEX.containsMatchIn(text)) {
        return ScreenEffectKind.FIREWORKS
    }
    if (HEARTS_EMOJIS.any { text.contains(it) } || HEARTS_REGEX.containsMatchIn(text)) {
        return ScreenEffectKind.HEARTS
    }
    if (CONFETTI_EMOJIS.any { text.contains(it) } || CONFETTI_REGEX.containsMatchIn(text)) {
        return ScreenEffectKind.CONFETTI
    }
    return null
}

private data class ConfettiParticle(
    val startX: Float,
    val startY: Float,
    val speedY: Float,
    val driftAmp: Float,
    val driftFreq: Float,
    val phase: Float,
    val spinSpeed: Float,
    val width: Float,
    val height: Float,
    val color: Color,
    val isCircle: Boolean
)

private data class HeartParticle(
    val startX: Float,
    val speedY: Float,
    val delay: Float,
    val swayAmp: Float,
    val swayFreq: Float,
    val size: Float,
    val color: Color
)

private data class FireworkBurst(
    val centerX: Float,
    val centerY: Float,
    val startProgress: Float,
    val radius: Float,
    val color: Color,
    val rayCount: Int
)

/**
 * One-shot 2.2s celebratory Canvas overlay rendered above thread content without blocking touches.
 */
@Composable
fun ScreenEffectsOverlay(
    effect: ScreenEffectKind?,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (effect == null) return

    val progress = remember(effect) { Animatable(0f) }
    val confetti = remember(effect) {
        val rng = Random(2026)
        val palette = listOf(
            Color(0xFF38BDF8),
            Color(0xFFFDE047),
            Color(0xFFF472B6),
            Color(0xFF34D399),
            Color(0xFFA78BFA),
            Color(0xFFFB923C)
        )
        List(72) { i ->
            ConfettiParticle(
                startX = rng.nextFloat(),
                startY = -0.15f - rng.nextFloat() * 0.35f,
                speedY = 0.75f + rng.nextFloat() * 0.9f,
                driftAmp = 0.02f + rng.nextFloat() * 0.05f,
                driftFreq = 2f + rng.nextFloat() * 3f,
                phase = rng.nextFloat() * 2f * PI.toFloat(),
                spinSpeed = (if (i % 2 == 0) 1f else -1f) * (180f + rng.nextFloat() * 360f),
                width = 10f + rng.nextFloat() * 10f,
                height = 6f + rng.nextFloat() * 6f,
                color = palette[i % palette.size],
                isCircle = i % 5 == 0
            )
        }
    }
    val hearts = remember(effect) {
        val rng = Random(4207)
        val palette = listOf(
            Color(0xFFF43F5E),
            Color(0xFFEC4899),
            Color(0xFFFB7185),
            Color(0xFFFDA4AF),
            Color(0xFFE11D48)
        )
        List(36) { i ->
            HeartParticle(
                startX = 0.06f + rng.nextFloat() * 0.88f,
                speedY = 0.85f + rng.nextFloat() * 0.65f,
                delay = rng.nextFloat() * 0.32f,
                swayAmp = 0.02f + rng.nextFloat() * 0.04f,
                swayFreq = 2f + rng.nextFloat() * 2.5f,
                size = 16f + rng.nextFloat() * 18f,
                color = palette[i % palette.size]
            )
        }
    }
    val bursts = remember(effect) {
        listOf(
            FireworkBurst(0.26f, 0.28f, 0.00f, 0.22f, Color(0xFFFDE047), 18),
            FireworkBurst(0.74f, 0.24f, 0.14f, 0.24f, Color(0xFF38BDF8), 20),
            FireworkBurst(0.50f, 0.40f, 0.28f, 0.28f, Color(0xFFF472B6), 22),
            FireworkBurst(0.32f, 0.52f, 0.42f, 0.22f, Color(0xFF34D399), 18),
            FireworkBurst(0.70f, 0.48f, 0.50f, 0.23f, Color(0xFFA78BFA), 18)
        )
    }

    LaunchedEffect(effect) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 2200, easing = LinearEasing)
        )
        onFinished()
    }

    val p = progress.value
    val globalAlpha = when {
        p > 0.78f -> ((1f - p) / 0.22f).coerceIn(0f, 1f)
        else -> 1f
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        when (effect) {
            ScreenEffectKind.CONFETTI -> {
                confetti.forEach { c ->
                    val x = (c.startX + sin(p * c.driftFreq * PI.toFloat() * 2f + c.phase) * c.driftAmp) * w
                    val y = (c.startY + p * c.speedY * 1.45f) * h
                    if (y < -40f || y > h + 40f) return@forEach
                    val color = c.color.copy(alpha = globalAlpha)
                    if (c.isCircle) {
                        drawCircle(color = color, radius = c.height * 0.75f, center = Offset(x, y))
                    } else {
                        rotate(degrees = p * c.spinSpeed, pivot = Offset(x, y)) {
                            drawRect(
                                color = color,
                                topLeft = Offset(x - c.width / 2f, y - c.height / 2f),
                                size = Size(c.width, c.height)
                            )
                        }
                    }
                }
            }

            ScreenEffectKind.HEARTS -> {
                val heartPath = Path()
                hearts.forEach { hp ->
                    val local = ((p - hp.delay) / (1f - hp.delay)).coerceIn(0f, 1f)
                    if (local <= 0f) return@forEach
                    val x = (hp.startX + sin(local * hp.swayFreq * PI.toFloat() * 2f) * hp.swayAmp) * w
                    val y = h * (1.08f - local * hp.speedY * 1.25f)
                    val s = hp.size * (0.6f + 0.5f * sin(local.coerceAtMost(0.4f) / 0.4f * (PI.toFloat() / 2f)))
                    val alpha = globalAlpha * (1f - local * 0.35f).coerceIn(0f, 1f)

                    heartPath.reset()
                    heartPath.moveTo(x, y + s * 0.7f)
                    heartPath.cubicTo(x - s * 1.1f, y + s * 0.05f, x - s * 1.0f, y - s * 0.7f, x, y - s * 0.15f)
                    heartPath.cubicTo(x + s * 1.0f, y - s * 0.7f, x + s * 1.1f, y + s * 0.05f, x, y + s * 0.7f)
                    heartPath.close()
                    drawPath(path = heartPath, color = hp.color.copy(alpha = alpha))
                }
            }

            ScreenEffectKind.FIREWORKS -> {
                val minDim = minOf(w, h)
                bursts.forEach { burst ->
                    val local = ((p - burst.startProgress) / 0.48f).coerceIn(0f, 1f)
                    if (local <= 0f || local >= 1f) return@forEach
                    val eased = 1f - (1f - local) * (1f - local)
                    val cx = burst.centerX * w
                    val cy = burst.centerY * h
                    val maxR = burst.radius * minDim
                    val burstAlpha = ((1f - local) * globalAlpha).coerceIn(0f, 1f)

                    for (i in 0 until burst.rayCount) {
                        val theta = (i.toFloat() / burst.rayCount.toFloat()) * 2f * PI.toFloat()
                        val gravity = local * local * 42f
                        val dist = eased * maxR
                        val px = cx + cos(theta) * dist
                        val py = cy + sin(theta) * dist + gravity
                        val tailDist = (eased - 0.18f).coerceAtLeast(0f) * maxR
                        val tx = cx + cos(theta) * tailDist
                        val ty = cy + sin(theta) * tailDist + gravity * 0.55f

                        drawLine(
                            color = burst.color.copy(alpha = burstAlpha * 0.75f),
                            start = Offset(tx, ty),
                            end = Offset(px, py),
                            strokeWidth = 3.5f
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = burstAlpha),
                            radius = 3.5f * (1f - local * 0.5f),
                            center = Offset(px, py)
                        )
                    }
                }
            }
        }
    }
}
