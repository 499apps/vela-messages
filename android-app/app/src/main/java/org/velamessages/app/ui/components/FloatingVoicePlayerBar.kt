package org.velamessages.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.velamessages.app.platform.media.ActiveVoicePlayback

/**
 * Compact floating voice memo player bar snapped to the top of the window so playback
 * continues seamlessly while typing behind the keyboard, scrolling, or switching chats.
 */
@Composable
fun FloatingVoicePlayerBar(
    playback: ActiveVoicePlayback,
    onTogglePlayPause: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onCycleSpeed: () -> Unit,
    onClose: () -> Unit,
    onOpenConversation: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val trackBg = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val titleText = playback.senderLabel?.takeIf { it.isNotBlank() } ?: "Voice message"
    val timeLabel = "${formatDurationMs(playback.positionMs).ifEmpty { "0:00" }} / ${formatDurationMs(playback.durationMs).ifEmpty { "0:01" }}"
    val speedLabel = when {
        playback.speed >= 1.75f -> "2×"
        playback.speed >= 1.25f -> "1.5×"
        else -> "1×"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("floating_voice_player_bar"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.35f)),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable(role = Role.Button, onClick = onTogglePlayPause)
                    .testTag("floating_voice_play_pause_button")
            ) {
                Icon(
                    imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (playback.isPlaying) "Pause voice message" else "Play voice message",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 2.dp, vertical = 1.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .then(
                            if (onOpenConversation != null && !playback.conversationId.isNullOrBlank()) {
                                Modifier.clickable { onOpenConversation(playback.conversationId) }
                            } else {
                                Modifier
                            }
                        )
                        .testTag("floating_voice_title_area"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp)
                    )
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .testTag("floating_voice_seekbar")
                        .pointerInput(playback.trackKey, playback.durationMs) {
                            detectTapGestures { offset ->
                                val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                onSeekFraction(frac)
                            }
                        }
                ) {
                    val barH = 4.dp.toPx()
                    val yTop = (size.height - barH) / 2f
                    val radius = CornerRadius(barH / 2f, barH / 2f)
                    drawRoundRect(
                        color = trackBg,
                        topLeft = Offset(0f, yTop),
                        size = Size(size.width, barH),
                        cornerRadius = radius
                    )
                    val filledW = (size.width * playback.progress).coerceIn(0f, size.width)
                    if (filledW > 0f) {
                        drawRoundRect(
                            color = primaryColor,
                            topLeft = Offset(0f, yTop),
                            size = Size(filledW, barH),
                            cornerRadius = radius
                        )
                    }
                    val thumbX = filledW.coerceIn(barH, (size.width - barH).coerceAtLeast(barH))
                    drawCircle(
                        color = primaryColor,
                        radius = 4.5.dp.toPx(),
                        center = Offset(thumbX, size.height / 2f)
                    )
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .sizeIn(minWidth = 40.dp, minHeight = 30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(role = Role.Button, onClick = onCycleSpeed)
                    .padding(horizontal = 7.dp, vertical = 4.dp)
                    .testTag("floating_voice_speed_button")
            ) {
                Text(
                    text = speedLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }

            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(32.dp)
                    .testTag("floating_voice_close_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Stop and close voice player",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
