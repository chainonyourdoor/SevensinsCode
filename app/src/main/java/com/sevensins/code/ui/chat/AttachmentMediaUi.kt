package com.sevensins.code.ui.chat

import android.graphics.Bitmap
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sevensins.code.data.AttachmentItem
import com.sevensins.code.data.AttachmentMediaCache
import com.sevensins.code.data.MediaThumbResult
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Shared visual media thumbnail tile used in both the composer tray and sent chat bubbles.
 * Loads thumbnails asynchronously through AttachmentMediaCache (RAM -> Android disk -> Daemon).
 */
@Composable
fun AttachmentThumbnailTile(
    attachment: AttachmentItem,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    retryKey: Any = Unit,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var thumb by remember(attachment.cacheKey) { mutableStateOf<MediaThumbResult?>(null) }
    var loading by remember(attachment.cacheKey) { mutableStateOf(true) }

    LaunchedEffect(attachment.cacheKey, attachment.localPreviewBytes, retryKey) {
        if (thumb == null) {
            loading = true
            thumb = AttachmentMediaCache.loadThumbnail(context, attachment)
            loading = false
        }
    }

    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(scheme.surfaceContainerHighest)
            .border(1.dp, scheme.outlineVariant.copy(alpha = 0.3f), shape)
            .clickable(onClick = onClick)
    ) {
        val loaded = thumb
        if (loaded != null) {
            Image(
                bitmap = loaded.bitmap,
                contentDescription = attachment.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (attachment.isVideo) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.22f))
                )
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.62f),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Play video",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                val dur = AttachmentMediaCache.formatDuration(loaded.durationMs)
                if (dur.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.68f),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(5.dp)
                    ) {
                        Text(
                            text = dur,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        } else if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = if (attachment.isVideo) Icons.Rounded.Videocam else Icons.Rounded.Image,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = attachment.name,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 9.5.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (onRemove != null) {
            Surface(
                onClick = onRemove,
                shape = CircleShape,
                color = Color(0xE6FFFFFF),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(22.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Remove attachment",
                        tint = Color(0xFF141416),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

/**
 * Compact rounded file pill for non-visual attachments (PDF, source files, audio, archives).
 */
@Composable
fun AttachmentFilePill(
    attachment: AttachmentItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val icon: ImageVector = when {
        attachment.mimeType.startsWith("audio/", ignoreCase = true) -> Icons.Rounded.AudioFile
        attachment.kind.equals("PDF", ignoreCase = true) ||
            attachment.mimeType.startsWith("text/", ignoreCase = true) -> Icons.Rounded.Description
        else -> Icons.Rounded.AttachFile
    }
    val sizeText = AttachmentMediaCache.formatFileSize(attachment.size)

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = scheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(
                start = 10.dp,
                end = if (onRemove != null) 4.dp else 10.dp,
                top = 7.dp,
                bottom = 7.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = scheme.primaryContainer.copy(alpha = 0.7f),
                modifier = Modifier.size(28.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Column(modifier = Modifier.widthIn(max = 175.dp)) {
                Text(
                    text = attachment.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (sizeText.isNotEmpty()) {
                    Text(
                        text = sizeText,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(24.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Remove",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

private enum class MarkupTool { PEN, ARROW, CIRCLE, RECT }

private data class MarkupStroke(
    val tool: MarkupTool,
    val color: Color,
    val widthFraction: Float,
    val points: List<Offset>
)

private val MarkupPalette = listOf(
    Color(0xFFFF3B30), // Red
    Color(0xFFFFCC00), // Yellow
    Color(0xFF00D4FF), // Cyan
    Color(0xFF34C759), // Green
    Color(0xFFFFFFFF)  // White
)

private val MarkupWidths = listOf(0.006f, 0.011f, 0.018f)

/**
 * Unified full-screen attachment previewer + interactive image markup editor.
 *
 * - Images: pinch/double-tap zoom preview; when `editable = true` (pre-send), offers a full
 *   "Mark" mode (Pen, Arrow, Circle, Box + Color + Stroke width + Undo/Clear + Save).
 * - Videos: plays natively from the locally cached file via VideoView + MediaController.
 * - Other files: shows metadata + "Open in Files" action.
 */
@Composable
fun AttachmentViewerDialog(
    attachment: AttachmentItem,
    editable: Boolean,
    onDismiss: () -> Unit,
    onSaveEdited: ((ByteArray) -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onOpenFilePath: ((String) -> Unit)? = null
) {
    val context = LocalContext.current

    var editing by remember(attachment.id) { mutableStateOf(false) }
    var saving by remember(attachment.id) { mutableStateOf(false) }

    var fullBitmap by remember(attachment.cacheKey) { mutableStateOf<Bitmap?>(null) }
    var videoFile by remember(attachment.cacheKey) { mutableStateOf<File?>(null) }
    var loading by remember(attachment.cacheKey) { mutableStateOf(true) }
    var loadError by remember(attachment.cacheKey) { mutableStateOf<String?>(null) }

    LaunchedEffect(attachment.cacheKey, attachment.localPreviewBytes) {
        loading = true
        loadError = null
        when {
            attachment.isImage -> {
                val bmp = AttachmentMediaCache.loadFullBitmap(context, attachment, maxDim = 2048)
                fullBitmap = bmp
                if (bmp == null) loadError = "Image file is not available in cache or container uploads"
            }
            attachment.isVideo -> {
                val f = AttachmentMediaCache.ensureLocalFile(context, attachment)
                videoFile = f
                if (f == null) loadError = "Video file is not available in cache or container uploads"
            }
        }
        loading = false
    }

    Dialog(
        onDismissRequest = {
            if (!saving) {
                if (editing) editing = false else onDismiss()
            }
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0A0D))
        ) {
            when {
                attachment.isImage && editing && fullBitmap != null -> {
                    ImageMarkupEditorContent(
                        bitmap = fullBitmap!!,
                        mimeType = attachment.mimeType,
                        saving = saving,
                        onCancel = { if (!saving) editing = false },
                        onSave = { bytes ->
                            if (saving) return@ImageMarkupEditorContent
                            saving = true
                            onSaveEdited?.invoke(bytes)
                            saving = false
                            editing = false
                            onDismiss()
                        }
                    )
                }

                attachment.isImage -> {
                    ImagePreviewContent(
                        attachment = attachment,
                        bitmap = fullBitmap,
                        loading = loading,
                        error = loadError,
                        editable = editable && onSaveEdited != null && fullBitmap != null,
                        onDismiss = onDismiss,
                        onStartEdit = { editing = true },
                        onRemove = onRemove
                    )
                }

                attachment.isVideo -> {
                    VideoPreviewContent(
                        attachment = attachment,
                        file = videoFile,
                        loading = loading,
                        error = loadError,
                        onDismiss = onDismiss,
                        onRemove = onRemove
                    )
                }

                else -> {
                    FilePreviewModalContent(
                        attachment = attachment,
                        onDismiss = onDismiss,
                        onRemove = onRemove,
                        onOpenFilePath = onOpenFilePath
                    )
                }
            }
        }
    }
}

@Composable
private fun ImagePreviewContent(
    attachment: AttachmentItem,
    bitmap: Bitmap?,
    loading: Boolean,
    error: String?,
    editable: Boolean,
    onDismiss: () -> Unit,
    onStartEdit: () -> Unit,
    onRemove: (() -> Unit)?
) {
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
    var scale by remember(bitmap) { mutableFloatStateOf(1f) }
    var pan by remember(bitmap) { mutableStateOf(Offset.Zero) }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(bitmap) {
                    detectTransformGestures { _, panDelta, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 4.5f)
                        scale = nextScale
                        pan = if (nextScale > 1.02f) {
                            Offset(pan.x + panDelta.x, pan.y + panDelta.y)
                        } else {
                            Offset.Zero
                        }
                    }
                }
                .pointerInput(bitmap) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.2f) {
                                scale = 1f
                                pan = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            when {
                loading -> CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                imageBitmap != null -> {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = attachment.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = pan.x
                                translationY = pan.y
                            }
                    )
                }
                else -> {
                    Text(
                        text = error ?: "Unable to preview image",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFB8B8C0),
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
        }

        // Top overlay toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color.Black.copy(alpha = 0.55f))
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = attachment.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val sizeLabel = AttachmentMediaCache.formatFileSize(attachment.size)
                if (sizeLabel.isNotEmpty()) {
                    Text(
                        text = sizeLabel,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = Color(0xFFA0A0AC)
                    )
                }
            }
            if (editable) {
                Surface(
                    onClick = onStartEdit,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Mark",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
            if (onRemove != null) {
                IconButton(
                    onClick = {
                        onRemove()
                        onDismiss()
                    }
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = Color(0xFFFF6B6B))
                }
            }
        }
    }
}

@Composable
private fun ImageMarkupEditorContent(
    bitmap: Bitmap,
    mimeType: String,
    saving: Boolean,
    onCancel: () -> Unit,
    onSave: (ByteArray) -> Unit
) {
    val scope = rememberCoroutineScope()
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val strokes = remember { mutableStateListOf<MarkupStroke>() }
    var activeStroke by remember { mutableStateOf<MarkupStroke?>(null) }

    var selectedTool by remember { mutableStateOf(MarkupTool.ARROW) }
    var selectedColor by remember { mutableStateOf(MarkupPalette.first()) }
    var widthIndex by remember { mutableIntStateOf(1) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var flattening by remember { mutableStateOf(false) }

    val fitRect = remember(canvasSize, bitmap.width, bitmap.height) {
        computeFitRect(
            containerW = canvasSize.width.toFloat(),
            containerH = canvasSize.height.toFloat(),
            imageW = bitmap.width.toFloat(),
            imageH = bitmap.height.toFloat()
        )
    }

    val currentTool by rememberUpdatedState(selectedTool)
    val currentColor by rememberUpdatedState(selectedColor)
    val currentWidth by rememberUpdatedState(MarkupWidths[widthIndex])
    val currentFitRect by rememberUpdatedState(fitRect)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0D))
    ) {
        // Top editor bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = onCancel, enabled = !saving && !flattening) {
                Icon(Icons.Rounded.Close, contentDescription = "Cancel markup", tint = Color.White)
            }
            Text(
                text = "Mark up",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) },
                enabled = strokes.isNotEmpty() && !saving && !flattening
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = "Undo",
                    tint = if (strokes.isNotEmpty()) Color.White else Color(0xFF55555E)
                )
            }
            IconButton(
                onClick = { strokes.clear() },
                enabled = strokes.isNotEmpty() && !saving && !flattening
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Clear all",
                    tint = if (strokes.isNotEmpty()) Color(0xFFFF8A80) else Color(0xFF55555E)
                )
            }
            Spacer(Modifier.width(4.dp))
            Button(
                onClick = {
                    if (flattening || saving) return@Button
                    flattening = true
                    val snapshot = strokes.toList()
                    scope.launch {
                        val bytes = withContext(Dispatchers.Default) {
                            flattenMarkupToBytes(bitmap, snapshot, mimeType)
                        }
                        flattening = false
                        if (bytes != null) {
                            onSave(bytes)
                        }
                    }
                },
                enabled = strokes.isNotEmpty() && !saving && !flattening,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp)
            ) {
                if (flattening || saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save")
                }
            }
        }

        // Drawing stage
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .onSizeChanged { canvasSize = it },
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = imageBitmap,
                contentDescription = "Markup base",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { pos ->
                                val r = currentFitRect
                                if (r.width <= 1f || r.height <= 1f) return@detectDragGestures
                                val norm = toNormalizedPoint(pos, r)
                                activeStroke = MarkupStroke(
                                    tool = currentTool,
                                    color = currentColor,
                                    widthFraction = currentWidth,
                                    points = listOf(norm, norm)
                                )
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val cur = activeStroke ?: return@detectDragGestures
                                val r = currentFitRect
                                if (r.width <= 1f || r.height <= 1f) return@detectDragGestures
                                val norm = toNormalizedPoint(change.position, r)
                                activeStroke = if (cur.tool == MarkupTool.PEN) {
                                    cur.copy(points = cur.points + norm)
                                } else {
                                    cur.copy(points = listOf(cur.points.first(), norm))
                                }
                            },
                            onDragEnd = {
                                activeStroke?.let { strokes.add(it) }
                                activeStroke = null
                            },
                            onDragCancel = {
                                activeStroke = null
                            }
                        )
                    }
            ) {
                if (fitRect.width > 1f && fitRect.height > 1f) {
                    strokes.forEach { drawComposeStroke(it, fitRect) }
                    activeStroke?.let { drawComposeStroke(it, fitRect) }
                }
            }
        }

        // Bottom markup controls (tools + color swatches + stroke weight)
        Surface(
            color = Color(0xFF17171C),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Tool selector row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MarkupToolChip(
                        icon = Icons.Rounded.Gesture,
                        label = "Pen",
                        selected = selectedTool == MarkupTool.PEN,
                        onClick = { selectedTool = MarkupTool.PEN }
                    )
                    MarkupToolChip(
                        icon = Icons.Rounded.NorthEast,
                        label = "Arrow",
                        selected = selectedTool == MarkupTool.ARROW,
                        onClick = { selectedTool = MarkupTool.ARROW }
                    )
                    MarkupToolChip(
                        icon = Icons.Rounded.RadioButtonUnchecked,
                        label = "Circle",
                        selected = selectedTool == MarkupTool.CIRCLE,
                        onClick = { selectedTool = MarkupTool.CIRCLE }
                    )
                    MarkupToolChip(
                        icon = Icons.Rounded.CropSquare,
                        label = "Box",
                        selected = selectedTool == MarkupTool.RECT,
                        onClick = { selectedTool = MarkupTool.RECT }
                    )
                }

                // Color dots + stroke weight picker
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MarkupPalette.forEach { swatch ->
                            val picked = swatch == selectedColor
                            Box(
                                modifier = Modifier
                                    .size(if (picked) 30.dp else 24.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(
                                        width = if (picked) 2.5.dp else 1.dp,
                                        color = if (picked) Color.White else Color.White.copy(alpha = 0.25f),
                                        shape = CircleShape
                                    )
                                    .clickable { selectedColor = swatch }
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(5.dp, 8.dp, 12.dp).forEachIndexed { idx, dotDp ->
                            val picked = widthIndex == idx
                            Surface(
                                onClick = { widthIndex = idx },
                                shape = CircleShape,
                                color = if (picked) Color.White.copy(alpha = 0.2f) else Color.Transparent,
                                modifier = Modifier.size(30.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Box(
                                        modifier = Modifier
                                            .size(dotDp)
                                            .clip(CircleShape)
                                            .background(if (picked) selectedColor else Color(0xFF9E9EA8))
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkupToolChip(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) scheme.primary else Color(0xFF26262E)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) scheme.onPrimary else Color(0xFFD0D0DA),
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) scheme.onPrimary else Color(0xFFD0D0DA)
            )
        }
    }
}

@Composable
private fun VideoPreviewContent(
    attachment: AttachmentItem,
    file: File?,
    loading: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onRemove: (() -> Unit)?
) {
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }

    DisposableEffect(file) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 64.dp, bottom = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            when {
                loading -> CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                file != null -> {
                    androidx.compose.runtime.key(file.absolutePath) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                FrameLayout(ctx).apply {
                                    val vv = VideoView(ctx).apply {
                                        layoutParams = FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.WRAP_CONTENT,
                                            Gravity.CENTER
                                        )
                                        val controller = MediaController(ctx)
                                        controller.setAnchorView(this)
                                        setMediaController(controller)
                                        setOnPreparedListener { mp ->
                                            mp.isLooping = true
                                            start()
                                            controller.show(2500)
                                        }
                                        setVideoPath(file.absolutePath)
                                    }
                                    videoViewRef = vv
                                    addView(vv)
                                }
                            }
                        )
                    }
                }
                else -> {
                    Text(
                        text = error ?: "Unable to play video",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFB8B8C0),
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
        }

        // Top overlay toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color.Black.copy(alpha = 0.55f))
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = attachment.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val sizeLabel = AttachmentMediaCache.formatFileSize(attachment.size)
                if (sizeLabel.isNotEmpty()) {
                    Text(
                        text = sizeLabel,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = Color(0xFFA0A0AC)
                    )
                }
            }
            if (onRemove != null) {
                IconButton(
                    onClick = {
                        onRemove()
                        onDismiss()
                    }
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = Color(0xFFFF6B6B))
                }
            }
        }
    }
}

@Composable
private fun FilePreviewModalContent(
    attachment: AttachmentItem,
    onDismiss: () -> Unit,
    onRemove: (() -> Unit)?,
    onOpenFilePath: ((String) -> Unit)?
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onDismiss)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = scheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .clickable(enabled = false) {}
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = scheme.primaryContainer,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Description,
                                contentDescription = null,
                                tint = scheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = attachment.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = scheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = listOfNotNull(
                            attachment.mimeType.takeIf { it.isNotBlank() },
                            AttachmentMediaCache.formatFileSize(attachment.size).takeIf { it.isNotEmpty() }
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(
                                text = meta,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = scheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (attachment.path.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = scheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = attachment.path,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onRemove != null) {
                        Surface(
                            onClick = {
                                onRemove()
                                onDismiss()
                            },
                            shape = CircleShape,
                            color = scheme.errorContainer
                        ) {
                            Text(
                                text = "Remove",
                                style = MaterialTheme.typography.labelLarge,
                                color = scheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    if (onOpenFilePath != null && attachment.path.isNotBlank()) {
                        Button(
                            onClick = {
                                onDismiss()
                                onOpenFilePath(attachment.path)
                            },
                            shape = CircleShape
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open in Files")
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = CircleShape,
                        color = scheme.surfaceContainerHighest
                    ) {
                        Text(
                            text = "Close",
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun computeFitRect(
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float
): Rect {
    if (containerW <= 0f || containerH <= 0f || imageW <= 0f || imageH <= 0f) {
        return Rect.Zero
    }
    val scale = min(containerW / imageW, containerH / imageH)
    val drawnW = imageW * scale
    val drawnH = imageH * scale
    val left = (containerW - drawnW) / 2f
    val top = (containerH - drawnH) / 2f
    return Rect(left, top, left + drawnW, top + drawnH)
}

private fun toNormalizedPoint(pos: Offset, rect: Rect): Offset = Offset(
    x = ((pos.x - rect.left) / rect.width).coerceIn(0f, 1f),
    y = ((pos.y - rect.top) / rect.height).coerceIn(0f, 1f)
)

private fun fromNormalizedPoint(norm: Offset, rect: Rect): Offset = Offset(
    x = rect.left + norm.x * rect.width,
    y = rect.top + norm.y * rect.height
)

private fun DrawScope.drawComposeStroke(stroke: MarkupStroke, rect: Rect) {
    if (stroke.points.isEmpty()) return
    val baseDim = min(rect.width, rect.height)
    val strokePx = (stroke.widthFraction * baseDim).coerceAtLeast(3f)
    val style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)

    when (stroke.tool) {
        MarkupTool.PEN -> {
            val path = Path()
            val first = fromNormalizedPoint(stroke.points.first(), rect)
            path.moveTo(first.x, first.y)
            if (stroke.points.size == 1) {
                drawCircle(color = stroke.color, radius = strokePx / 2f, center = first)
            } else {
                for (i in 1 until stroke.points.size) {
                    val p = fromNormalizedPoint(stroke.points[i], rect)
                    path.lineTo(p.x, p.y)
                }
                drawPath(path = path, color = stroke.color, style = style)
            }
        }
        MarkupTool.ARROW -> {
            val start = fromNormalizedPoint(stroke.points.first(), rect)
            val end = fromNormalizedPoint(stroke.points.last(), rect)
            drawLine(color = stroke.color, start = start, end = end, strokeWidth = strokePx, cap = StrokeCap.Round)
            val dx = end.x - start.x
            val dy = end.y - start.y
            val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (dist > strokePx * 1.5f) {
                val headLen = max(strokePx * 4.2f, baseDim * 0.032f).coerceAtMost(dist * 0.55f)
                val angle = atan2(dy.toDouble(), dx.toDouble())
                val spread = Math.toRadians(28.0)
                val p1 = Offset(
                    x = end.x - (headLen * cos(angle - spread)).toFloat(),
                    y = end.y - (headLen * sin(angle - spread)).toFloat()
                )
                val p2 = Offset(
                    x = end.x - (headLen * cos(angle + spread)).toFloat(),
                    y = end.y - (headLen * sin(angle + spread)).toFloat()
                )
                drawLine(color = stroke.color, start = end, end = p1, strokeWidth = strokePx, cap = StrokeCap.Round)
                drawLine(color = stroke.color, start = end, end = p2, strokeWidth = strokePx, cap = StrokeCap.Round)
            }
        }
        MarkupTool.CIRCLE -> {
            val a = fromNormalizedPoint(stroke.points.first(), rect)
            val b = fromNormalizedPoint(stroke.points.last(), rect)
            val left = min(a.x, b.x)
            val top = min(a.y, b.y)
            val w = kotlin.math.abs(b.x - a.x)
            val h = kotlin.math.abs(b.y - a.y)
            if (w > 1f && h > 1f) {
                drawOval(
                    color = stroke.color,
                    topLeft = Offset(left, top),
                    size = Size(w, h),
                    style = style
                )
            }
        }
        MarkupTool.RECT -> {
            val a = fromNormalizedPoint(stroke.points.first(), rect)
            val b = fromNormalizedPoint(stroke.points.last(), rect)
            val left = min(a.x, b.x)
            val top = min(a.y, b.y)
            val w = kotlin.math.abs(b.x - a.x)
            val h = kotlin.math.abs(b.y - a.y)
            if (w > 1f && h > 1f) {
                val r = strokePx * 1.4f
                drawRoundRect(
                    color = stroke.color,
                    topLeft = Offset(left, top),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(r, r),
                    style = style
                )
            }
        }
    }
}

private fun flattenMarkupToBytes(
    source: Bitmap,
    strokes: List<MarkupStroke>,
    mimeType: String
): ByteArray? = runCatching {
    val mutable = source.copy(Bitmap.Config.ARGB_8888, true) ?: return@runCatching null
    val canvas = android.graphics.Canvas(mutable)
    val w = mutable.width.toFloat()
    val h = mutable.height.toFloat()
    val baseDim = min(w, h)

    for (stroke in strokes) {
        if (stroke.points.isEmpty()) continue
        val strokePx = (stroke.widthFraction * baseDim).coerceAtLeast(3f)
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = stroke.color.toArgb()
            style = AndroidPaint.Style.STROKE
            strokeWidth = strokePx
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
        }
        when (stroke.tool) {
            MarkupTool.PEN -> {
                val path = AndroidPath()
                val first = stroke.points.first()
                path.moveTo(first.x * w, first.y * h)
                if (stroke.points.size == 1) {
                    paint.style = AndroidPaint.Style.FILL
                    canvas.drawCircle(first.x * w, first.y * h, strokePx / 2f, paint)
                } else {
                    for (i in 1 until stroke.points.size) {
                        val p = stroke.points[i]
                        path.lineTo(p.x * w, p.y * h)
                    }
                    canvas.drawPath(path, paint)
                }
            }
            MarkupTool.ARROW -> {
                val s = stroke.points.first()
                val e = stroke.points.last()
                val sx = s.x * w
                val sy = s.y * h
                val ex = e.x * w
                val ey = e.y * h
                canvas.drawLine(sx, sy, ex, ey, paint)
                val dx = ex - sx
                val dy = ey - sy
                val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (dist > strokePx * 1.5f) {
                    val headLen = max(strokePx * 4.2f, baseDim * 0.032f).coerceAtMost(dist * 0.55f)
                    val angle = atan2(dy.toDouble(), dx.toDouble())
                    val spread = Math.toRadians(28.0)
                    canvas.drawLine(
                        ex,
                        ey,
                        ex - (headLen * cos(angle - spread)).toFloat(),
                        ey - (headLen * sin(angle - spread)).toFloat(),
                        paint
                    )
                    canvas.drawLine(
                        ex,
                        ey,
                        ex - (headLen * cos(angle + spread)).toFloat(),
                        ey - (headLen * sin(angle + spread)).toFloat(),
                        paint
                    )
                }
            }
            MarkupTool.CIRCLE -> {
                val a = stroke.points.first()
                val b = stroke.points.last()
                val rectF = RectF(
                    min(a.x, b.x) * w,
                    min(a.y, b.y) * h,
                    max(a.x, b.x) * w,
                    max(a.y, b.y) * h
                )
                if (rectF.width() > 1f && rectF.height() > 1f) {
                    canvas.drawOval(rectF, paint)
                }
            }
            MarkupTool.RECT -> {
                val a = stroke.points.first()
                val b = stroke.points.last()
                val rectF = RectF(
                    min(a.x, b.x) * w,
                    min(a.y, b.y) * h,
                    max(a.x, b.x) * w,
                    max(a.y, b.y) * h
                )
                if (rectF.width() > 1f && rectF.height() > 1f) {
                    val r = strokePx * 1.4f
                    canvas.drawRoundRect(rectF, r, r, paint)
                }
            }
        }
    }

    val out = ByteArrayOutputStream()
    val usePng = mimeType.equals("image/png", ignoreCase = true)
    mutable.compress(
        if (usePng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
        if (usePng) 100 else 92,
        out
    )
    mutable.recycle()
    out.toByteArray()
}.getOrNull()
