package org.velamessages.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.velamessages.app.data.MessageTransport
import org.velamessages.app.data.SimInfo
import org.velamessages.app.platform.contacts.rememberContactPhoto
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AvatarBadge(
    title: String,
    seed: Int,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    phoneNumber: String? = null,
    isUnread: Boolean = false
) {
    val palette = listOf(
        Color(0xFF0284C7),
        Color(0xFF4F46E5),
        Color(0xFF059669),
        Color(0xFFD97706),
        Color(0xFFBE185D),
        Color(0xFF0F766E)
    )
    val bg = palette[kotlin.math.abs(seed) % palette.size]
    val initials = title.trim().split(Regex("\\s+"))
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }
        .take(2)
        .joinToString("")
        .ifBlank { "?" }
    val contactPhoto = if (!phoneNumber.isNullOrBlank()) rememberContactPhoto(phoneNumber) else null

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        if (contactPhoto != null) {
            Image(
                bitmap = contactPhoto,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size).clip(CircleShape)
            )
        } else {
            Text(
                text = initials,
                color = Color.White,
                style = when {
                    size <= 32.dp -> MaterialTheme.typography.labelSmall
                    isUnread && size <= 36.dp -> MaterialTheme.typography.labelSmall
                    isUnread -> MaterialTheme.typography.titleSmall
                    else -> MaterialTheme.typography.titleMedium
                },
                fontWeight = if (isUnread) FontWeight.Bold else FontWeight.SemiBold,
                modifier = if (isUnread) Modifier.padding(bottom = size * 0.16f) else Modifier
            )
        }

        if (isUnread) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .testTag("avatar_unread_badge")
                    .semantics { contentDescription = "$title, Unread" }
            ) {
                val diameter = this.size.minDimension
                val radius = diameter / 2f
                val cx = this.size.width / 2f
                val cy = this.size.height / 2f

                // Outer crisp rim highlight for high contrast in dark mode
                val rimStroke = (radius * 0.07f).coerceAtLeast(1.5f)
                drawCircle(
                    color = Color(0xFFA855F7).copy(alpha = 0.85f),
                    radius = radius - rimStroke / 2f,
                    style = Stroke(width = rimStroke)
                )

                // LinkedIn #HIRING-style curved bottom ribbon arc
                val bandWidth = (radius * 0.36f).coerceAtLeast(8f)
                val arcRadius = radius - bandWidth * 0.5f
                val arcTopLeft = Offset(cx - arcRadius, cy - arcRadius)
                val arcSize = Size(arcRadius * 2f, arcRadius * 2f)

                drawArc(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color(0xFF7C3AED),
                            Color(0xFF9333EA),
                            Color(0xFF6366F1)
                        ),
                        startX = cx - radius,
                        endX = cx + radius
                    ),
                    startAngle = 15f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = bandWidth, cap = StrokeCap.Round)
                )

                // Curved right-side-up "UNREAD" text along counter-clockwise bottom arc
                drawIntoCanvas { canvas ->
                    val textOval = android.graphics.RectF(
                        cx - arcRadius,
                        cy - arcRadius,
                        cx + arcRadius,
                        cy + arcRadius
                    )
                    val textPath = android.graphics.Path().apply {
                        addArc(textOval, 170f, -160f)
                    }
                    val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.WHITE
                        textAlign = android.graphics.Paint.Align.CENTER
                        typeface = android.graphics.Typeface.create(
                            android.graphics.Typeface.DEFAULT,
                            android.graphics.Typeface.BOLD
                        )
                        textSize = (bandWidth * 0.72f).coerceAtLeast(11f)
                        letterSpacing = 0.14f
                    }
                    val fm = textPaint.fontMetrics
                    val vOffset = -(fm.ascent + fm.descent) / 2f
                    canvas.nativeCanvas.drawTextOnPath("UNREAD", textPath, 0f, vOffset, textPaint)
                }
            }
        }
    }
}

@Composable
fun SimPillBadge(slotIndex: Int, sims: List<SimInfo>, modifier: Modifier = Modifier) {
    val sim = sims.firstOrNull { it.slotIndex == slotIndex }
    val color = sim?.let { Color(it.colorArgb) }
        ?: if (slotIndex == 0) Color(0xFF38BDF8) else Color(0xFFF59E0B)
    val label = "S${slotIndex + 1}"

    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.2f),
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = label,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

@Composable
fun TransportBadge(transport: MessageTransport, modifier: Modifier = Modifier) {
    val (label, color) = when (transport) {
        MessageTransport.RCS_MLS_PEER -> "E2EE" to Color(0xFF34D399)
        MessageTransport.RCS_IMS -> "RCS" to Color(0xFF38BDF8)
        MessageTransport.MMS -> "MMS" to Color(0xFFA78BFA)
        MessageTransport.SMS -> "SMS" to Color(0xFF94A3B8)
    }
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.16f),
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = label,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

fun formatShortTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val now = System.currentTimeMillis()
    val diff = now - epochMs
    return when {
        diff < 60_000L -> "Now"
        diff < 24L * 3600_000L -> SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(epochMs))
        else -> SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(epochMs))
    }
}

fun formatExactDateTime(epochMs: Long): String =
    SimpleDateFormat("MMM d, yyyy · h:mm:ss a", Locale.getDefault()).format(Date(epochMs))
