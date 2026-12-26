package org.velamessages.app.ui.components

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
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
    phoneNumber: String? = null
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
                style = if (size <= 32.dp) MaterialTheme.typography.labelSmall else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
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
