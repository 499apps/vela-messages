package org.velamessages.app.ui.components

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.velamessages.app.data.IndexBucket
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

fun IndexBucket.icon(): ImageVector = when (this) {
    IndexBucket.CHATS -> Icons.Default.ChatBubble
    IndexBucket.STARRED -> Icons.Default.Star
    IndexBucket.NOTES -> Icons.Default.EditNote
    IndexBucket.FOLDERS -> Icons.Default.Folder
    IndexBucket.IMAGES -> Icons.Default.Image
    IndexBucket.VIDEOS -> Icons.Default.Videocam
    IndexBucket.FILES -> Icons.AutoMirrored.Filled.InsertDriveFile
    IndexBucket.ADDRESSES -> Icons.Default.LocationOn
    IndexBucket.LINKS -> Icons.Default.Link
    IndexBucket.CODES -> Icons.Default.Pin
    IndexBucket.EMAILS -> Icons.Default.Email
    IndexBucket.PHONES -> Icons.Default.Phone
    IndexBucket.SETTINGS -> Icons.Default.Settings
}

fun IndexBucket.orbColor(): Color = when (this) {
    IndexBucket.CHATS -> Color(0xFF0EA5E9)     // Sky Blue
    IndexBucket.STARRED -> Color(0xFFF59E0B)   // Amber Gold
    IndexBucket.NOTES -> Color(0xFFD97706)     // Warm Amber
    IndexBucket.FOLDERS -> Color(0xFFF97316)   // Orange
    IndexBucket.IMAGES -> Color(0xFFEAB308)    // Warm Gold
    IndexBucket.VIDEOS -> Color(0xFF06B6D4)    // Cyan
    IndexBucket.FILES -> Color(0xFF10B981)     // Emerald
    IndexBucket.ADDRESSES -> Color(0xFFEF4444) // Coral Red
    IndexBucket.LINKS -> Color(0xFF8B5CF6)     // Violet
    IndexBucket.CODES -> Color(0xFFEC4899)     // Magenta
    IndexBucket.EMAILS -> Color(0xFF3B82F6)    // Cobalt Blue
    IndexBucket.PHONES -> Color(0xFF14B8A6)    // Teal
    IndexBucket.SETTINGS -> Color(0xFF6366F1)  // Indigo
}

private enum class RotaryHapticKind {
    KNURL_MICRO,
    PEG_PASS,
    LOCK_IN,
    BRAKE
}

/**
 * Velocity-matched fortune-wheel / fidget-spinner haptic engine for Android linear motors.
 * - `KNURL_MICRO`: ultra-light 15° knurl ridge tick during slow/manual movement.
 * - `PEG_PASS`: dynamically scales crispness & weight with angular speed:
 *     - High RPM (>900°/s): razor-sharp 6ms @ amp 90–120 (rapid crisp tik-tik-tik, no muddy blur)
 *     - Medium RPM (300–900°/s): punchy 10–13ms @ amp 150–195 (rhythmic slowing clack)
 *     - Slow (<300°/s): heavier 15–18ms @ amp 210–240 as the wheel nears its stop
 * - `LOCK_IN`: solid `EFFECT_HEAVY_CLICK` locking thunk on magnetic detent snap / tap confirm.
 * - `BRAKE`: crisp physical catch thump when grabbing a spinning wheel mid-air.
 */
private fun performRotaryHaptic(
    context: Context,
    view: View,
    kind: RotaryHapticKind,
    speedDegPerSec: Float = 0f
) {
    val performed = runCatching {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        if (vibrator == null || !vibrator.hasVibrator()) return@runCatching false

        val hasAmp = vibrator.hasAmplitudeControl()
        val speed = abs(speedDegPerSec)

        when (kind) {
            RotaryHapticKind.KNURL_MICRO -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
                    vibrator.vibrate(
                        VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.35f)
                            .compose()
                    )
                } else if (hasAmp) {
                    vibrator.vibrate(VibrationEffect.createOneShot(6L, 65))
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
                } else {
                    vibrator.vibrate(VibrationEffect.createOneShot(6L, VibrationEffect.DEFAULT_AMPLITUDE))
                }
            }

            RotaryHapticKind.PEG_PASS -> {
                val (durationMs, amp, primScale) = when {
                    speed > 900f -> {
                        val t = ((speed - 900f) / 3300f).coerceIn(0f, 1f)
                        Triple(6L, (120f - 30f * t).roundToInt(), 0.45f - 0.12f * t)
                    }
                    speed > 300f -> {
                        val t = ((speed - 300f) / 600f).coerceIn(0f, 1f)
                        Triple((13f - 3f * t).roundToInt().toLong(), (195f - 45f * t).roundToInt(), 0.78f - 0.25f * t)
                    }
                    else -> {
                        val t = (speed / 300f).coerceIn(0f, 1f)
                        Triple((18f - 3f * t).roundToInt().toLong(), (240f - 30f * t).roundToInt(), 0.96f - 0.15f * t)
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)) {
                    vibrator.vibrate(
                        VibrationEffect.startComposition()
                            .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, primScale.coerceIn(0.25f, 1.0f))
                            .compose()
                    )
                } else if (hasAmp) {
                    vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amp.coerceIn(40, 255)))
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val effectId = if (speed > 900f) VibrationEffect.EFFECT_TICK else VibrationEffect.EFFECT_CLICK
                    vibrator.vibrate(VibrationEffect.createPredefined(effectId))
                } else {
                    vibrator.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                }
            }

            RotaryHapticKind.LOCK_IN -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
                } else if (hasAmp) {
                    vibrator.vibrate(VibrationEffect.createOneShot(22L, 255))
                } else {
                    vibrator.vibrate(VibrationEffect.createOneShot(22L, VibrationEffect.DEFAULT_AMPLITUDE))
                }
            }

            RotaryHapticKind.BRAKE -> {
                if (hasAmp) {
                    vibrator.vibrate(VibrationEffect.createOneShot(14L, 190))
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
                } else {
                    vibrator.vibrate(VibrationEffect.createOneShot(14L, VibrationEffect.DEFAULT_AMPLITUDE))
                }
            }
        }
        true
    }.getOrDefault(false)

    if (!performed) {
        view.performHapticFeedback(
            when (kind) {
                RotaryHapticKind.KNURL_MICRO -> HapticFeedbackConstants.CLOCK_TICK
                RotaryHapticKind.PEG_PASS,
                RotaryHapticKind.BRAKE,
                RotaryHapticKind.LOCK_IN -> HapticFeedbackConstants.CONTEXT_CLICK
            }
        )
    }
}

private fun performRotaryTick(context: Context, view: View, isDetent: Boolean) =
    performRotaryHaptic(
        context,
        view,
        if (isDetent) RotaryHapticKind.LOCK_IN else RotaryHapticKind.KNURL_MICRO
    )

/**
 * Compact circular rotary dial trigger button placed directly above the `+` FAB.
 * Renders a miniature ring of 8 colorful rotary orbs around the active bucket icon.
 */
@Composable
fun SmallRotaryFab(
    activeBucket: IndexBucket,
    bucketCounts: Map<IndexBucket, Int>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    buckets: List<IndexBucket> = IndexBucket.entries,
    labelOverrides: Map<IndexBucket, String> = emptyMap(),
    showActivePill: Boolean = true,
    isScrolling: Boolean = false
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activeLabel = labelOverrides[activeBucket] ?: activeBucket.label
    val fabDiameter by animateDpAsState(
        targetValue = if (isScrolling) 36.dp else 54.dp,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "rotary_fab_diameter"
    )
    val iconSize by animateDpAsState(
        targetValue = if (isScrolling) 14.dp else 20.dp,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "rotary_fab_icon_size"
    )
    val fabAlpha by animateFloatAsState(
        targetValue = if (isScrolling) 0.84f else 1f,
        label = "rotary_fab_alpha"
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (showActivePill && activeBucket != IndexBucket.CHATS) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = activeBucket.orbColor().copy(alpha = 0.92f),
                shadowElevation = 4.dp,
                modifier = Modifier.clickable {
                    performRotaryTick(context, view, isDetent = true)
                    onClick()
                }
            ) {
                Text(
                    text = "$activeLabel · ${bucketCounts[activeBucket] ?: 0}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        Surface(
            shape = CircleShape,
            color = Color(0xFF0E1015),
            shadowElevation = if (isScrolling) 4.dp else 8.dp,
            border = BorderStroke(
                width = if (activeBucket != IndexBucket.CHATS) 1.5.dp else 1.dp,
                color = if (activeBucket != IndexBucket.CHATS) activeBucket.orbColor()
                else Color.White.copy(alpha = 0.24f)
            ),
            modifier = Modifier
                .size(fabDiameter)
                .alpha(fabAlpha)
                .clip(CircleShape)
                .testTag("small_rotary_fab")
                .clickable {
                    performRotaryTick(context, view, isDetent = true)
                    onClick()
                }
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                val dotScale = (fabDiameter / 54.dp).coerceIn(0.6f, 1f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val ringR = size.minDimension * 0.39f
                    buckets.forEachIndexed { idx, bucket ->
                        val angle = -PI / 2.0 + (idx.toDouble() / buckets.size) * 2.0 * PI
                        val dotX = cx + (ringR * cos(angle)).toFloat()
                        val dotY = cy + (ringR * sin(angle)).toFloat()
                        val isActive = bucket == activeBucket
                        drawCircle(
                            color = bucket.orbColor(),
                            radius = (if (isActive) 3.4.dp.toPx() else 2.2.dp.toPx()) * dotScale,
                            center = Offset(dotX, dotY)
                        )
                    }
                }
                Icon(
                    imageVector = activeBucket.icon(),
                    contentDescription = "Open half-rotary menu selector",
                    tint = Color.White,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }
}

/**
 * Right-edge mechanical half-rotary thumb wheel matching a physical volume knob.
 * - Anchored flush to the right screen edge in the lower-right thumb zone.
 * - Shows 3 prominent depth-scaled orbs curving along the left-facing arc (upper, focal 9 o'clock, lower).
 * - Spin smoothly with your thumb; fires crisp `EFFECT_TICK` micro-haptics every 15° and `EFFECT_CLICK`
 *   detent clicks on each bucket switch, then magnetically snaps with spring inertia onto the nearest detent.
 * - Tap any visible orb or the floating readout pill to jump straight into that indexed view.
 */
@Composable
fun RotarySelectorOverlay(
    visible: Boolean,
    activeBucket: IndexBucket,
    bucketCounts: Map<IndexBucket, Int>,
    onSelectBucket: (IndexBucket) -> Unit,
    onDismiss: () -> Unit,
    buckets: List<IndexBucket> = IndexBucket.entries,
    labelOverrides: Map<IndexBucket, String> = emptyMap()
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val safeBuckets = if (buckets.isEmpty()) IndexBucket.entries else buckets
    val stepDeg = 360f / safeBuckets.size
    val wheelAngle = remember { Animatable(0f) }
    var lastDetentBucket by remember(safeBuckets) { mutableIntStateOf(safeBuckets.indexOf(activeBucket).coerceAtLeast(0)) }
    var lastMicroTickStep by remember { mutableIntStateOf(0) }

    fun normalizeDeg(deg: Float): Float {
        var d = deg % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    fun bucketIndexAtApex(angleDeg: Float): Int {
        // Orb `i` sits at `180° + i * stepDeg + angleDeg`. Apex is `180°`.
        // Closest `i` minimizes |(i * stepDeg + angleDeg) mod 360|.
        val raw = (-angleDeg / stepDeg)
        val rounded = raw.roundToInt()
        return ((rounded % safeBuckets.size) + safeBuckets.size) % safeBuckets.size
    }

    LaunchedEffect(visible, activeBucket, safeBuckets) {
        if (visible) {
            val idx = safeBuckets.indexOf(activeBucket).coerceAtLeast(0)
            val targetAngle = -idx * stepDeg
            wheelAngle.snapTo(targetAngle)
            lastDetentBucket = idx
            lastMicroTickStep = floor(targetAngle / 15f).toInt()
        }
    }

    BackHandler(enabled = visible) {
        onDismiss()
    }

    // Soft scrim behind wheel
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.44f))
                .semantics { contentDescription = "Close rotary menu" }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )
    }

    // Right-edge Half-Rotary Wheel sliding cleanly from the right edge
    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
        exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
        modifier = Modifier.fillMaxSize()
    ) {
        val density = LocalDensity.current
        val wheelRadiusDp = 172.dp
        val wheelDiameterDp = wheelRadiusDp * 2 // 344.dp full circle, right side offscreen
        val orbOrbitRadiusDp = 122.dp
        val innerHubRadiusDp = 76.dp
        val centerPeekDp = 34.dp // center sits 34.dp inside right edge for roomy dead-center hub
        val visibleHubMidOffsetX = (-innerHubRadiusDp + centerPeekDp) / 2f // -21.dp exact midpoint of visible hub
        val wheelRadiusPx = with(density) { wheelRadiusDp.toPx() }
        val orbOrbitRadiusPx = with(density) { orbOrbitRadiusDp.toPx() }
        val innerHubRadiusPx = with(density) { innerHubRadiusDp.toPx() }

        val currentAngle = wheelAngle.value
        val focusedIndex = bucketIndexAtApex(currentAngle)
        val focusedBucket = safeBuckets[focusedIndex]
        val focusedLabel = labelOverrides[focusedBucket] ?: focusedBucket.label
        val focusedCount = bucketCounts[focusedBucket] ?: 0

        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .padding(bottom = 84.dp),
            contentAlignment = Alignment.BottomEnd
        ) {
            // Full circular mechanical wheel positioned with requiredSize so Compose never clamps it
            Box(
                modifier = Modifier
                    .requiredSize(wheelDiameterDp)
                    .align(Alignment.BottomEnd)
                    .offset(x = wheelRadiusDp - centerPeekDp)
                    .pointerInput(safeBuckets) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        var lastTouchAngle = 0f
                        var smoothedVelocityDeg = 0f
                        var lastTimeNanos = 0L
                        var lastHapticMs = 0L

                        fun launchFreewheelOrSnap() {
                            val nowNanos = System.nanoTime()
                            val pauseMs = (nowNanos - lastTimeNanos) / 1_000_000L
                            val launchVelocity = if (pauseMs > 90L) 0f else (smoothedVelocityDeg * 1.45f).coerceIn(-4200f, 4200f)

                            scope.launch {
                                if (abs(launchVelocity) >= 160f) {
                                    // True Wheel-of-Fortune / fidget-spinner freewheel decay with peg clicks!
                                    wheelAngle.animateDecay(
                                        initialVelocity = launchVelocity,
                                        animationSpec = exponentialDecay(frictionMultiplier = 0.36f)
                                    ) {
                                        val nowAngle = value
                                        val nowMs = System.currentTimeMillis()
                                        val curVelocity = abs(velocity)
                                        val microStep = floor(nowAngle / 15f).toInt()
                                        val bucketIdx = bucketIndexAtApex(nowAngle)
                                        if (bucketIdx != lastDetentBucket) {
                                            lastDetentBucket = bucketIdx
                                            lastMicroTickStep = microStep
                                            if (nowMs - lastHapticMs >= 18L) {
                                                lastHapticMs = nowMs
                                                performRotaryHaptic(context, view, RotaryHapticKind.PEG_PASS, curVelocity)
                                            }
                                        } else if (curVelocity < 450f && microStep != lastMicroTickStep) {
                                            lastMicroTickStep = microStep
                                            if (nowMs - lastHapticMs >= 18L) {
                                                lastHapticMs = nowMs
                                                performRotaryHaptic(context, view, RotaryHapticKind.KNURL_MICRO, curVelocity)
                                            }
                                        }
                                    }
                                }

                                // Magnetic spring snap onto nearest 40° bucket peg
                                val snappedIndex = (wheelAngle.value / stepDeg).roundToInt()
                                val targetAngle = snappedIndex * stepDeg
                                wheelAngle.animateTo(
                                    targetValue = targetAngle,
                                    animationSpec = spring(
                                        dampingRatio = 0.60f,
                                        stiffness = 380f
                                    )
                                )
                                lastDetentBucket = bucketIndexAtApex(targetAngle)
                                performRotaryHaptic(context, view, RotaryHapticKind.LOCK_IN)
                            }
                        }

                        detectDragGestures(
                            onDragStart = { start ->
                                val wasSpinningFast = abs(wheelAngle.velocity) > 250f
                                scope.launch { wheelAngle.stop() }
                                if (wasSpinningFast) {
                                    performRotaryHaptic(context, view, RotaryHapticKind.BRAKE, abs(wheelAngle.velocity))
                                }
                                lastTouchAngle = Math.toDegrees(
                                    atan2((start.y - cy).toDouble(), (start.x - cx).toDouble())
                                ).toFloat()
                                smoothedVelocityDeg = 0f
                                lastTimeNanos = System.nanoTime()
                            },
                            onDragEnd = { launchFreewheelOrSnap() },
                            onDragCancel = { launchFreewheelOrSnap() },
                            onDrag = { change, _ ->
                                val pos = change.position
                                val nowAngle = Math.toDegrees(
                                    atan2((pos.y - cy).toDouble(), (pos.x - cx).toDouble())
                                ).toFloat()
                                val delta = normalizeDeg(nowAngle - lastTouchAngle)
                                lastTouchAngle = nowAngle

                                val nowNanos = System.nanoTime()
                                val dtSec = ((nowNanos - lastTimeNanos).coerceAtLeast(1_000_000L)) / 1_000_000_000f
                                val instantVel = delta / dtSec
                                // Rolling EMA keeps fast flicks snappy while smoothing jitter
                                smoothedVelocityDeg = (smoothedVelocityDeg * 0.45f) + (instantVel * 0.55f)
                                lastTimeNanos = nowNanos

                                val nextAngle = wheelAngle.value + delta
                                scope.launch { wheelAngle.snapTo(nextAngle) }

                                // Live drag ticks (throttled ≥18ms for crisp linear-motor feedback)
                                val nowMs = System.currentTimeMillis()
                                val microStep = floor(nextAngle / 15f).toInt()
                                val bucketIdx = bucketIndexAtApex(nextAngle)
                                val dragSpeed = abs(smoothedVelocityDeg)
                                if (bucketIdx != lastDetentBucket) {
                                    lastDetentBucket = bucketIdx
                                    lastMicroTickStep = microStep
                                    if (nowMs - lastHapticMs >= 18L) {
                                        lastHapticMs = nowMs
                                        performRotaryHaptic(context, view, RotaryHapticKind.PEG_PASS, dragSpeed)
                                    }
                                } else if (microStep != lastMicroTickStep) {
                                    lastMicroTickStep = microStep
                                    if (nowMs - lastHapticMs >= 18L) {
                                        lastHapticMs = nowMs
                                        performRotaryHaptic(context, view, RotaryHapticKind.KNURL_MICRO, dragSpeed)
                                    }
                                }
                                change.consume()
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                // Machined Volume-Knob Disc + Rotating Knurl Ticks + Inner Center Hub Ring
                val spinBoost = (abs(wheelAngle.velocity) / 1400f).coerceIn(0f, 1f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val radius = wheelRadiusPx

                    // Dynamic velocity-reactive ambient glow from focused orb
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                focusedBucket.orbColor().copy(alpha = 0.20f + 0.26f * spinBoost),
                                Color.Transparent
                            ),
                            center = center,
                            radius = radius * (1.04f + 0.08f * spinBoost)
                        ),
                        radius = radius
                    )

                    // Obsidian brushed metallic dial body
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF1F242F),
                                Color(0xFF0E1117),
                                Color(0xFF050608)
                            ),
                            center = Offset(center.x - radius * 0.2f, center.y - radius * 0.15f),
                            radius = radius * 1.15f
                        ),
                        radius = radius - 2.dp.toPx()
                    )

                    // Outer machined bezel highlight ring (brightens while freewheeling!)
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.08f + 0.10f * spinBoost),
                                Color.White.copy(alpha = 0.30f + 0.25f * spinBoost),
                                Color.White.copy(alpha = 0.08f + 0.10f * spinBoost),
                                focusedBucket.orbColor().copy(alpha = 0.45f + 0.40f * spinBoost),
                                Color.White.copy(alpha = 0.08f + 0.10f * spinBoost)
                            ),
                            center = center
                        ),
                        radius = radius - 2.dp.toPx(),
                        style = Stroke(width = (2.dp + 1.dp * spinBoost).toPx())
                    )

                    // Inner concentric orb track ring
                    drawCircle(
                        color = Color.White.copy(alpha = 0.07f),
                        radius = orbOrbitRadiusPx,
                        style = Stroke(width = 1.5.dp.toPx())
                    )

                    // Inner clickable center hub disc + glowing accent border
                    drawCircle(
                        color = Color(0xFF090B10),
                        radius = innerHubRadiusPx,
                        center = center
                    )
                    drawCircle(
                        color = focusedBucket.orbColor().copy(alpha = 0.55f),
                        radius = innerHubRadiusPx,
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx())
                    )

                    // Rotating knurl tick marks around outer bezel (5 per bucket, tall every 5th)
                    val tickCount = safeBuckets.size * 5
                    for (t in 0 until tickCount) {
                        val deg = (t * (360f / tickCount)) + currentAngle
                        val rad = Math.toRadians(deg.toDouble())
                        val isMajor = (t % 5 == 0)
                        val outerR = radius - 6.dp.toPx()
                        val innerR = outerR - if (isMajor) 13.dp.toPx() else 6.dp.toPx()
                        val x1 = center.x + (innerR * cos(rad)).toFloat()
                        val y1 = center.y + (innerR * sin(rad)).toFloat()
                        val x2 = center.x + (outerR * cos(rad)).toFloat()
                        val y2 = center.y + (outerR * sin(rad)).toFloat()
                        drawLine(
                            color = if (isMajor) Color.White.copy(alpha = 0.55f)
                            else Color.White.copy(alpha = 0.18f),
                            start = Offset(x1, y1),
                            end = Offset(x2, y2),
                            strokeWidth = if (isMajor) 2.dp.toPx() else 1.2.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }

                    // Fixed glowing selection indicator dot at 9 o'clock (180° apex)
                    val apexX = center.x - radius + 1.dp.toPx()
                    drawCircle(
                        color = focusedBucket.orbColor().copy(alpha = 0.45f),
                        radius = 9.dp.toPx(),
                        center = Offset(apexX + 4.dp.toPx(), center.y)
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 3.8.dp.toPx(),
                        center = Offset(apexX + 4.dp.toPx(), center.y)
                    )
                }

                // Orbiting Orbs (3 clearly visible along the left-facing arc: upper, 9 o'clock apex, lower)
                safeBuckets.forEachIndexed { idx, bucket ->
                    val orbLabel = labelOverrides[bucket] ?: bucket.label
                    val rawAngle = 180f + idx * stepDeg + currentAngle
                    val distFromApex = abs(normalizeDeg(rawAngle - 180f))
                    if (distFromApex > 108f) return@forEachIndexed

                    val rad = Math.toRadians(rawAngle.toDouble())
                    val x = (orbOrbitRadiusPx * cos(rad)).roundToInt()
                    val y = (orbOrbitRadiusPx * sin(rad)).roundToInt()
                    val proximity = (1f - (distFromApex / 108f)).coerceIn(0f, 1f)
                    val orbScale = 0.78f + 0.30f * proximity
                    val orbAlpha = (0.35f + 0.65f * proximity).coerceIn(0f, 1f)
                    val isFocused = idx == focusedIndex
                    val count = bucketCounts[bucket] ?: 0

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(x, y) }
                            .size(60.dp)
                            .alpha(orbAlpha)
                            .graphicsLayer {
                                scaleX = orbScale
                                scaleY = orbScale
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isFocused) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .background(bucket.orbColor().copy(alpha = 0.28f))
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .testTag("rotary_orb_${bucket.rustKey}")
                                .semantics { contentDescription = orbLabel }
                                .clickable {
                                    performRotaryTick(context, view, isDetent = true)
                                    if (isFocused) {
                                        onSelectBucket(bucket)
                                        onDismiss()
                                    } else {
                                        val diff = normalizeDeg(180f - rawAngle)
                                        val target = wheelAngle.value + diff
                                        scope.launch {
                                            wheelAngle.animateTo(
                                                target,
                                                spring(dampingRatio = 0.70f, stiffness = 420f)
                                            )
                                            lastDetentBucket = idx
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(bucket.orbColor()),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = bucket.icon(),
                                    contentDescription = orbLabel,
                                    tint = Color.White,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }

                        if (count > 0) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0xFF0E1117),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = (-3).dp, y = 3.dp)
                            ) {
                                Text(
                                    text = if (count > 99) "99+" else count.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }

                // Mathematically locked Center Hub directly inside the wheel Box (exact vertical origin = Canvas center!)
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(innerHubRadiusDp * 2)
                        .clip(CircleShape)
                        .testTag("rotary_center_hub")
                        .clickable {
                            performRotaryTick(context, view, isDetent = true)
                            onSelectBucket(focusedBucket)
                            onDismiss()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .offset(x = visibleHubMidOffsetX)
                            .size(width = innerHubRadiusDp + centerPeekDp - 12.dp, height = innerHubRadiusDp * 1.35f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
                    ) {
                        Icon(
                            imageVector = focusedBucket.icon(),
                            contentDescription = focusedLabel,
                            tint = focusedBucket.orbColor(),
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = focusedLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = when (focusedBucket) {
                                IndexBucket.SETTINGS -> "Preferences"
                                else -> if (focusedCount == 1) "1 item" else "$focusedCount items"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.68f),
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}
