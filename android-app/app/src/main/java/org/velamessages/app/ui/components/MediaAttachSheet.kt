package org.velamessages.app.ui.components

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GifBox
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.velamessages.app.data.Attachment
import java.util.Locale

private data class RecentMediaItem(
    val id: String,
    val uri: Uri,
    val mimeType: String,
    val displayName: String,
    val byteSize: Long,
    val dateAddedSec: Long,
    val isVideo: Boolean,
    val width: Int?,
    val height: Int?,
    val durationMs: Long?
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaAttachSheet(
    onDismiss: () -> Unit,
    onCameraClick: () -> Unit,
    onGalleryClick: () -> Unit,
    onGifClick: () -> Unit,
    onFilesClick: () -> Unit,
    onRecentMediaConfirmed: (List<Attachment>) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var recentMedia by remember { mutableStateOf<List<RecentMediaItem>>(emptyList()) }
    val selectedIds = remember { mutableStateListOf<String>() }

    LaunchedEffect(context) {
        recentMedia = withContext(Dispatchers.IO) {
            loadRecentDeviceMedia(context, maxItems = 24)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("media_attach_sheet"),
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Attach media",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (selectedIds.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = "${selectedIds.size} selected",
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (recentMedia.isNotEmpty()) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Recent",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("recent_media_strip"),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(recentMedia, key = { _, item -> item.id }) { index, item ->
                        val isSelected = selectedIds.contains(item.id)
                        val selectionOrder = if (isSelected) selectedIds.indexOf(item.id) + 1 else 0
                        RecentMediaThumbnailTile(
                            item = item,
                            isSelected = isSelected,
                            selectionOrder = selectionOrder,
                            onToggle = {
                                if (isSelected) {
                                    selectedIds.remove(item.id)
                                } else {
                                    selectedIds.add(item.id)
                                }
                            },
                            modifier = Modifier.testTag("recent_media_item_$index")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MediaAttachActionTile(
                    icon = Icons.Filled.CameraAlt,
                    label = "Camera",
                    accentColor = Color(0xFF0EA5E9),
                    onClick = onCameraClick,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("attach_camera_button")
                )
                MediaAttachActionTile(
                    icon = Icons.Filled.PhotoLibrary,
                    label = "Gallery",
                    accentColor = Color(0xFF8B5CF6),
                    onClick = onGalleryClick,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("attach_gallery_button")
                )
                MediaAttachActionTile(
                    icon = Icons.Filled.GifBox,
                    label = "GIFs",
                    accentColor = Color(0xFFEC4899),
                    onClick = onGifClick,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("attach_gif_button")
                )
                MediaAttachActionTile(
                    icon = Icons.AutoMirrored.Filled.InsertDriveFile,
                    label = "Files",
                    accentColor = Color(0xFFF59E0B),
                    onClick = onFilesClick,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("attach_files_button")
                )
            }

            if (selectedIds.isNotEmpty()) {
                val count = selectedIds.size
                val label = if (count == 1) "Attach 1 item" else "Attach $count items"
                Spacer(modifier = Modifier.height(18.dp))
                Button(
                    onClick = {
                        val byId = recentMedia.associateBy { it.id }
                        val attachments = selectedIds.mapNotNull { id ->
                            val item = byId[id] ?: return@mapNotNull null
                            Attachment(
                                messageId = "",
                                mimeType = item.mimeType,
                                fileName = item.displayName,
                                localUri = item.uri.toString(),
                                byteSize = item.byteSize,
                                thumbnailUri = item.uri.toString(),
                                width = item.width,
                                height = item.height,
                                durationMs = item.durationMs
                            )
                        }
                        if (attachments.isNotEmpty()) {
                            onRecentMediaConfirmed(attachments)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .height(48.dp)
                        .testTag("attach_selected_media_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = label,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaAttachActionTile(
    icon: ImageVector,
    label: String,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RecentMediaThumbnailTile(
    item: RecentMediaItem,
    isSelected: Boolean,
    selectionOrder: Int,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val thumbnail by produceState<ImageBitmap?>(initialValue = null, key1 = item.uri, key2 = item.isVideo) {
        value = withContext(Dispatchers.IO) {
            loadMediaThumbnail(context, item.uri, item.isVideo)
        }
    }

    val shape = RoundedCornerShape(14.dp)
    val borderStroke = if (isSelected) {
        BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
    }

    Surface(
        modifier = modifier
            .size(86.dp)
            .clip(shape)
            .clickable(onClick = onToggle),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = borderStroke
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val bmp = thumbnail
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (item.isVideo) Icons.Filled.Videocam else Icons.Filled.Image,
                        contentDescription = item.displayName,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            if (isSelected) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
                )
            }

            // Selection checkmark badge
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.45f)
                    )
                    .border(
                        width = 1.5.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else Color.White,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    if (selectionOrder in 1..9) {
                        Text(
                            text = selectionOrder.toString(),
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = "Selected",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            // Video badge
            if (item.isVideo) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(5.dp),
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = "Video",
                            tint = Color.White,
                            modifier = Modifier.size(11.dp)
                        )
                        val durationMs = item.durationMs
                        if (durationMs != null && durationMs > 0L) {
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = formatMediaDuration(durationMs),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun hasMediaPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val imagesGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_MEDIA_IMAGES
        ) == PackageManager.PERMISSION_GRANTED
        val videosGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_MEDIA_VIDEO
        ) == PackageManager.PERMISSION_GRANTED
        val selectedGranted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ) == PackageManager.PERMISSION_GRANTED
        imagesGranted || videosGranted || selectedGranted
    } else {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }
}

private fun loadRecentDeviceMedia(context: Context, maxItems: Int): List<RecentMediaItem> {
    if (!hasMediaPermission(context)) return emptyList()

    val collected = mutableListOf<RecentMediaItem>()
    val resolver = context.contentResolver

    runCatching {
        val imgProjection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT
        )
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            imgProjection,
            null,
            null,
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameIdx = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
            val dateIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
            val widthIdx = cursor.getColumnIndex(MediaStore.Images.Media.WIDTH)
            val heightIdx = cursor.getColumnIndex(MediaStore.Images.Media.HEIGHT)
            var count = 0
            while (cursor.moveToNext() && count < maxItems) {
                val id = cursor.getLong(idIdx)
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                val dateAdded = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                val width = if (widthIdx >= 0) cursor.getInt(widthIdx).takeIf { it > 0 } else null
                val height = if (heightIdx >= 0) cursor.getInt(heightIdx).takeIf { it > 0 } else null
                collected.add(
                    RecentMediaItem(
                        id = "img_$id",
                        uri = uri,
                        mimeType = mime?.takeIf { it.isNotBlank() } ?: "image/jpeg",
                        displayName = name?.takeIf { it.isNotBlank() } ?: "photo_$id.jpg",
                        byteSize = size.coerceAtLeast(0L),
                        dateAddedSec = dateAdded,
                        isVideo = false,
                        width = width,
                        height = height,
                        durationMs = null
                    )
                )
                count++
            }
        }
    }

    runCatching {
        val vidProjection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DURATION
        )
        resolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            vidProjection,
            null,
            null,
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameIdx = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
            val dateIdx = cursor.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
            val widthIdx = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
            val heightIdx = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
            val durIdx = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
            var count = 0
            while (cursor.moveToNext() && count < maxItems) {
                val id = cursor.getLong(idIdx)
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                val dateAdded = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                val width = if (widthIdx >= 0) cursor.getInt(widthIdx).takeIf { it > 0 } else null
                val height = if (heightIdx >= 0) cursor.getInt(heightIdx).takeIf { it > 0 } else null
                val dur = if (durIdx >= 0) cursor.getLong(durIdx).takeIf { it > 0L } else null
                collected.add(
                    RecentMediaItem(
                        id = "vid_$id",
                        uri = uri,
                        mimeType = mime?.takeIf { it.isNotBlank() } ?: "video/mp4",
                        displayName = name?.takeIf { it.isNotBlank() } ?: "video_$id.mp4",
                        byteSize = size.coerceAtLeast(0L),
                        dateAddedSec = dateAdded,
                        isVideo = true,
                        width = width,
                        height = height,
                        durationMs = dur
                    )
                )
                count++
            }
        }
    }

    return collected
        .sortedByDescending { it.dateAddedSec }
        .take(maxItems)
}

private fun loadMediaThumbnail(context: Context, uri: Uri, isVideo: Boolean): ImageBitmap? {
    return runCatching {
        val bitmap: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.contentResolver.loadThumbnail(uri, Size(240, 240), null)
        } else if (isVideo) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.frameAtTime
            } finally {
                runCatching { retriever.release() }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > 480 || bounds.outHeight / sample > 480) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }
        bitmap?.asImageBitmap()
    }.getOrNull()
}

private fun formatMediaDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}
