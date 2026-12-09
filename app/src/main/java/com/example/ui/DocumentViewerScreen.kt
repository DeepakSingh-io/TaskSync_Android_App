package com.example.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.media.LocalMediaItem
import com.example.media.MediaFileKind
import com.example.media.MediaFormatClassifier
import com.example.ui.theme.BrandHeroNavy
import com.example.ui.theme.BrandHeroNavyDeep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun DocumentViewerScreen(
    item: LocalMediaItem,
    onLoadText: suspend (android.net.Uri, Boolean) -> Result<String>,
    onOpenPdfDescriptor: suspend (LocalMediaItem) -> Result<Pair<ParcelFileDescriptor, File?>>,
    onOpenExternalApp: (LocalMediaItem) -> Unit,
    onBack: () -> Unit,
    viewOnlyMode: Boolean = false,
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Shared Document Viewer Top Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("doc_viewer_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Media"
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(item.extension.uppercase().ifBlank { "DOCUMENT" })
                            if (item.sizeBytes > 0L) {
                                append(" • ${MediaFormatClassifier.formatFileSize(item.sizeBytes)}")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!viewOnlyMode) {
                    IconButton(
                        onClick = { onOpenExternalApp(item) },
                        modifier = Modifier.testTag("doc_viewer_external_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.OpenInNew,
                            contentDescription = "Open with external app"
                        )
                    }
                }
            }
        }

        when (item.kind) {
            MediaFileKind.PDF -> {
                NativePdfDocumentViewer(
                    item = item,
                    onOpenPdfDescriptor = onOpenPdfDescriptor,
                    onOpenExternalApp = { onOpenExternalApp(item) },
                    modifier = Modifier.weight(1f)
                )
            }

            MediaFileKind.TEXT -> {
                TextDocumentReader(
                    item = item,
                    onLoadText = onLoadText,
                    viewOnlyMode = viewOnlyMode,
                    modifier = Modifier.weight(1f)
                )
            }

            else -> {
                ExternalDocumentFallbackView(
                    item = item,
                    onOpenExternalApp = { onOpenExternalApp(item) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun NativePdfDocumentViewer(
    item: LocalMediaItem,
    onOpenPdfDescriptor: suspend (LocalMediaItem) -> Result<Pair<ParcelFileDescriptor, File?>>,
    onOpenExternalApp: () -> Unit,
    modifier: Modifier = Modifier
) {
    var renderer by remember(item.uri) { mutableStateOf<PdfRenderer?>(null) }
    var pfd by remember(item.uri) { mutableStateOf<ParcelFileDescriptor?>(null) }
    var tempCacheFile by remember(item.uri) { mutableStateOf<File?>(null) }
    var pageCount by remember(item.uri) { mutableIntStateOf(0) }
    var isLoading by remember(item.uri) { mutableStateOf(true) }
    var errorMessage by remember(item.uri) { mutableStateOf<String?>(null) }
    val renderMutex = remember(item.uri) { Mutex() }

    var zoomScale by remember(item.uri) { mutableFloatStateOf(1.0f) }
    var panOffsetX by remember(item.uri) { mutableFloatStateOf(0f) }

    LaunchedEffect(item.uri) {
        isLoading = true
        errorMessage = null
        onOpenPdfDescriptor(item)
            .onSuccess { (descriptor, cachedFile) ->
                runCatching {
                    val pdf = PdfRenderer(descriptor)
                    pfd = descriptor
                    tempCacheFile = cachedFile
                    renderer = pdf
                    pageCount = pdf.pageCount
                }.onFailure { err ->
                    runCatching { descriptor.close() }
                    errorMessage = err.localizedMessage ?: "This PDF could not be rendered natively."
                }
            }
            .onFailure { err ->
                errorMessage = err.localizedMessage ?: "Couldn't open PDF file."
            }
        isLoading = false
    }

    DisposableEffect(item.uri) {
        onDispose {
            runCatching { renderer?.close() }
            runCatching { pfd?.close() }
            runCatching { tempCacheFile?.delete() }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Zoom toolbar
        if (!isLoading && errorMessage == null && pageCount > 0) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "$pageCount page${if (pageCount == 1) "" else "s"}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = {
                                zoomScale = (zoomScale - 0.25f).coerceAtLeast(1.0f)
                                if (zoomScale <= 1.0f) panOffsetX = 0f
                            },
                            enabled = zoomScale > 1.0f,
                            modifier = Modifier.testTag("pdf_zoom_out_button")
                        ) {
                            Icon(Icons.Filled.ZoomOut, contentDescription = "Zoom out")
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = "${(zoomScale * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        IconButton(
                            onClick = { zoomScale = (zoomScale + 0.25f).coerceAtMost(3.0f) },
                            enabled = zoomScale < 3.0f,
                            modifier = Modifier.testTag("pdf_zoom_in_button")
                        ) {
                            Icon(Icons.Filled.ZoomIn, contentDescription = "Zoom in")
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (zoomScale * zoom).coerceIn(1.0f, 3.0f)
                        zoomScale = nextScale
                        if (nextScale > 1.0f) {
                            val maxPan = (size.width * (nextScale - 1f)) / 2f
                            panOffsetX = (panOffsetX + pan.x).coerceIn(-maxPan, maxPan)
                        } else {
                            panOffsetX = 0f
                        }
                    }
                }
        ) {
            when {
                isLoading -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Rendering PDF…", style = MaterialTheme.typography.bodyMedium)
                    }
                }

                errorMessage != null || renderer == null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = errorMessage ?: "Unable to render PDF.",
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = onOpenExternalApp) {
                            Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Open with External App")
                        }
                    }
                }

                else -> {
                    val activeRenderer = renderer!!
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoomScale
                                scaleY = zoomScale
                                translationX = panOffsetX
                            }
                    ) {
                        items(count = pageCount, key = { it }) { pageIndex ->
                            PdfPageCard(
                                renderer = activeRenderer,
                                renderMutex = renderMutex,
                                pageIndex = pageIndex,
                                totalPages = pageCount
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageCard(
    renderer: PdfRenderer,
    renderMutex: Mutex,
    pageIndex: Int,
    totalPages: Int
) {
    var bitmap by remember(renderer, pageIndex) { mutableStateOf<Bitmap?>(null) }
    var aspectRatio by remember(renderer, pageIndex) { mutableFloatStateOf(0.75f) }

    LaunchedEffect(renderer, pageIndex) {
        val rendered = withContext(Dispatchers.IO) {
            renderMutex.withLock {
                runCatching {
                    renderer.openPage(pageIndex).use { page ->
                        val targetWidth = 1240
                        val scale = targetWidth.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val targetHeight = (page.height * scale).toInt().coerceIn(300, 2400)
                        val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(AndroidColor.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp to (page.width.toFloat() / page.height.coerceAtLeast(1).toFloat())
                    }
                }.getOrNull()
            }
        }
        if (rendered != null) {
            bitmap = rendered.first
            aspectRatio = rendered.second.coerceIn(0.35f, 3.0f)
        }
    }

    DisposableEffect(bitmap) {
        val bmp = bitmap
        onDispose {
            // Leave GC safe once detached from ImageBitmap
            if (bmp != null && !bmp.isRecycled) {
                // bitmap recycled on GC
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color.White,
        shadowElevation = 3.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio)
            ) {
                val bmp = bitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "PDF Page ${pageIndex + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                }
            }
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "Page ${pageIndex + 1} of $totalPages",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TextDocumentReader(
    item: LocalMediaItem,
    onLoadText: suspend (android.net.Uri, Boolean) -> Result<String>,
    viewOnlyMode: Boolean = false,
    modifier: Modifier = Modifier
) {
    val isJson = item.extension == "json"
    var prettyJson by remember(item.uri) { mutableStateOf(isJson) }
    var useMonospace by remember(item.uri) { mutableStateOf(isJson || item.extension == "xml" || item.extension == "csv") }
    var fontSizeSp by remember(item.uri) { mutableFloatStateOf(14f) }
    var content by remember(item.uri) { mutableStateOf<String?>(null) }
    var errorMessage by remember(item.uri) { mutableStateOf<String?>(null) }
    var isLoading by remember(item.uri) { mutableStateOf(true) }

    LaunchedEffect(item.uri, prettyJson) {
        isLoading = true
        errorMessage = null
        onLoadText(item.uri, prettyJson)
            .onSuccess { text -> content = text }
            .onFailure { err -> errorMessage = err.localizedMessage ?: "Couldn't read text file." }
        isLoading = false
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Reader toolbar (Clean zoom-only in viewOnlyMode; full formatting chips in Media Library)
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (viewOnlyMode) Arrangement.End else Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                if (!viewOnlyMode) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = useMonospace,
                            onClick = { useMonospace = !useMonospace },
                            leadingIcon = {
                                Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Mono") }
                        )
                        if (isJson) {
                            FilterChip(
                                selected = prettyJson,
                                onClick = { prettyJson = !prettyJson },
                                label = { Text("Pretty JSON") }
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(10f) },
                        modifier = Modifier.testTag("text_reader_decrease_font")
                    ) {
                        Icon(Icons.Filled.TextDecrease, contentDescription = "Decrease font size")
                    }
                    Text(
                        text = "${fontSizeSp.toInt()}sp",
                        style = MaterialTheme.typography.labelMedium
                    )
                    IconButton(
                        onClick = { fontSizeSp = (fontSizeSp + 2f).coerceAtMost(26f) },
                        modifier = Modifier.testTag("text_reader_increase_font")
                    ) {
                        Icon(Icons.Filled.TextIncrease, contentDescription = "Increase font size")
                    }
                }
            }
        }

        when {
            isLoading -> {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    CircularProgressIndicator()
                }
            }

            errorMessage != null -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                ) {
                    Text(
                        text = errorMessage!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            else -> {
                val textBody = content.orEmpty()
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 18.dp, vertical = 16.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 820.dp)
                        ) {
                            Text(
                                text = textBody.ifEmpty { "(Empty document)" },
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = if (useMonospace) FontFamily.Monospace else FontFamily.Default,
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * 1.55f).sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .padding(18.dp)
                                    .testTag("text_reader_body")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExternalDocumentFallbackView(
    item: LocalMediaItem,
    onOpenExternalApp: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(BrandHeroNavy, BrandHeroNavyDeep)))
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(28.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                    modifier = Modifier.size(74.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.extension.uppercase().ifBlank { "OFFICE" }} Document • ${MediaFormatClassifier.formatFileSize(item.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1)
                )
                Text(
                    text = "Open this file safely in your preferred document viewer or editor via FileProvider.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8),
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = onOpenExternalApp,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("doc_viewer_open_external_cta")
                ) {
                    Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open with External App")
                }
            }
        }
    }
}
