package com.rahul.pustak.reader

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rahul.pustak.PustakApp
import com.rahul.pustak.data.local.LibraryBookEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun PdfReaderScreen(
    book: LibraryBookEntity,
    onBack: () -> Unit,
    onSaveProgress: (page: Int, totalPages: Int) -> Unit,
    onSaveRotation: (rotationDegrees: Int, lockRotation: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ocrCacheDao = remember(context) {
        (context.applicationContext as PustakApp).database.ocrCacheDao()
    }
    val file = remember(book.localPath) { book.localPath?.let { File(it) } }
    val rendererLock = remember(file) { Any() }

    var pageCount by remember { mutableIntStateOf(0) }
    var currentPage by remember(book.id) { mutableIntStateOf(book.currentPage.coerceAtLeast(0)) }
    var rotationDegrees by remember(book.id) { mutableIntStateOf(book.rotationDegrees) }
    var invertNight by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var rendererHolder by remember(file) { mutableStateOf<Pair<ParcelFileDescriptor, PdfRenderer>?>(null) }
    val textSession = remember(file) { file?.let { PdfTextSession(it) } }

    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previousBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loadingPage by remember { mutableStateOf(true) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var autoAdvanceRequested by remember { mutableStateOf(false) }
    var prefetchJob by remember { mutableStateOf<Job?>(null) }
    var ttsExtractJob by remember { mutableStateOf<Job?>(null) }
    var ttsExtractSeq by remember { mutableIntStateOf(0) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    val ttsController = remember(book.id) {
        TtsController(
            context = context,
            bookTitle = book.title,
            initialSubtitle = "Page ${currentPage + 1}"
        ) {
            scope.launch(Dispatchers.Main) {
                if (currentPage + 1 < pageCount) {
                    autoAdvanceRequested = true
                    currentPage++
                }
            }
        }
    }
    val ttsState by ttsController.state.collectAsStateWithLifecycle()

    DisposableEffect(ttsController) {
        onDispose {
            ttsExtractJob?.cancel()
            prefetchJob?.cancel()
            ttsController.release()
        }
    }

    DisposableEffect(textSession) {
        onDispose { textSession?.close() }
    }

    DisposableEffect(rendererHolder) {
        onDispose {
            ttsExtractJob?.cancel()
            prefetchJob?.cancel()
            synchronized(rendererLock) {
                runCatching { rendererHolder?.second?.close() }
                runCatching { rendererHolder?.first?.close() }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            previousBitmap?.takeIf { !it.isRecycled }?.recycle()
            bitmap?.takeIf { !it.isRecycled }?.recycle()
        }
    }

    LaunchedEffect(file) {
        if (file == null || !file.exists()) {
            errorMessage = "PDF file not found on device."
            loadingPage = false
            return@LaunchedEffect
        }
        val opened = withContext(Dispatchers.IO) {
            runCatching {
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                pfd to renderer
            }
        }
        opened.onSuccess { holder ->
            rendererHolder = holder
            val count = holder.second.pageCount
            pageCount = count
            if (count == 0) {
                errorMessage = "PDF has 0 pages."
                loadingPage = false
            } else if (currentPage >= count) {
                currentPage = 0
            }
        }.onFailure { err ->
            errorMessage = err.message ?: "Unable to open PDF"
            loadingPage = false
        }
    }

    suspend fun renderBitmapForPage(renderer: PdfRenderer, pageIdx: Int): Bitmap? {
        return withContext(Dispatchers.IO) {
            try {
                synchronized(rendererLock) {
                    renderer.openPage(pageIdx).use { page ->
                        val targetW = 1400
                        val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val targetH = (targetW * aspect).toInt().coerceIn(200, 2200)
                        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
    }

    fun launchSpeakCurrentPdfPage(forceRefresh: Boolean = false) {
        val session = textSession ?: return
        val renderer = rendererHolder?.second ?: return
        val safePage = currentPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        val preferHindi = book.language.equals("Hindi", ignoreCase = true) ||
            ttsState.voiceMode == TtsVoiceMode.HINDI
        val seq = ++ttsExtractSeq
        ttsExtractJob?.cancel()
        ttsController.setStatusNote(if (forceRefresh) "Re-running Hindi OCR..." else "Reading / caching Hindi OCR...")

        ttsExtractJob = scope.launch {
            val extracted = PdfTextExtractor.extractPageText(
                session = session,
                pageIndexZeroBased = safePage,
                preferHindi = preferHindi,
                bookId = book.id,
                ocrCacheDao = ocrCacheDao,
                forceRefresh = forceRefresh
            ) {
                renderBitmapForPage(renderer, safePage)
            }

            if (seq != ttsExtractSeq || currentPage != safePage) return@launch

            val note = when {
                extracted.fromCache && extracted.usedOcr -> "Hindi OCR (cached)"
                extracted.usedOcr -> "Hindi OCR"
                extracted.fromCache -> "PDF Text (cached)"
                else -> "PDF Text"
            }
            ttsController.startReading(
                text = extracted.text,
                statusPrefix = note,
                subtitle = "Page ${safePage + 1} / $pageCount"
            )

            if (safePage + 1 < pageCount) {
                prefetchJob?.cancel()
                prefetchJob = scope.launch(Dispatchers.IO) {
                    try {
                        PdfTextExtractor.extractPageText(
                            session = session,
                            pageIndexZeroBased = safePage + 1,
                            preferHindi = preferHindi,
                            bookId = book.id,
                            ocrCacheDao = ocrCacheDao,
                            forceRefresh = false
                        ) {
                            renderBitmapForPage(renderer, safePage + 1)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    fun stopTtsAndExtraction() {
        ttsExtractSeq++
        ttsExtractJob?.cancel()
        prefetchJob?.cancel()
        ttsController.stop()
    }

    fun requestNotificationAndSpeak() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        launchSpeakCurrentPdfPage(forceRefresh = false)
    }

    LaunchedEffect(rendererHolder, pageCount, currentPage, rotationDegrees) {
        val renderer = rendererHolder?.second ?: return@LaunchedEffect
        if (pageCount <= 0) return@LaunchedEffect

        loadingPage = true
        scale = 1f
        offset = Offset.Zero
        val safePage = currentPage.coerceIn(0, pageCount - 1)

        val rendered = withContext(Dispatchers.IO) {
            try {
                synchronized(rendererLock) {
                    renderer.openPage(safePage).use { page ->
                        val targetWidth = 1600
                        val aspect = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val targetHeight = (targetWidth * aspect).toInt().coerceIn(200, 2600)
                        val raw = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        raw.eraseColor(android.graphics.Color.WHITE)
                        page.render(raw, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        val normRot = ((rotationDegrees % 360) + 360) % 360
                        if (normRot == 0) {
                            raw
                        } else {
                            val matrix = Matrix().apply { postRotate(normRot.toFloat()) }
                            val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                            if (rotated !== raw) raw.recycle()
                            rotated
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }

        val retired = previousBitmap
        previousBitmap = bitmap
        bitmap = rendered
        if (retired != null && retired !== rendered && retired !== previousBitmap && !retired.isRecycled) {
            retired.recycle()
        }
        loadingPage = false
        onSaveProgress(safePage, pageCount)

        if (autoAdvanceRequested) {
            autoAdvanceRequested = false
            launchSpeakCurrentPdfPage(forceRefresh = false)
        }
    }

    val nightFilter = remember(invertNight) {
        if (!invertNight) {
            null
        } else {
            ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        -1f, 0f, 0f, 0f, 255f,
                        0f, -1f, 0f, 0f, 255f,
                        0f, 0f, -1f, 0f, 255f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (invertNight) Color(0xFF101010) else Color(0xFF202124))
    ) {
        val activeBitmap = bitmap
        when {
            errorMessage != null -> {
                Text(
                    text = errorMessage.orEmpty(),
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                )
            }
            activeBitmap != null && !activeBitmap.isRecycled -> {
                Image(
                    bitmap = activeBitmap.asImageBitmap(),
                    contentDescription = "PDF page ${currentPage + 1}",
                    contentScale = ContentScale.Fit,
                    colorFilter = nightFilter,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageCount, currentPage) {
                            detectTapGestures(
                                onDoubleTap = {
                                    if (scale > 1.1f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.2f
                                    }
                                },
                                onTap = { tap ->
                                    if (scale <= 1.05f) {
                                        val w = size.width.toFloat()
                                        when {
                                            tap.x < w * 0.25f && currentPage > 0 -> {
                                                if (ttsState.isActive) stopTtsAndExtraction()
                                                currentPage--
                                            }
                                            tap.x > w * 0.75f && currentPage < pageCount - 1 -> {
                                                if (ttsState.isActive) stopTtsAndExtraction()
                                                currentPage++
                                            }
                                            else -> showControls = !showControls
                                        }
                                    } else {
                                        showControls = !showControls
                                    }
                                }
                            )
                        }
                        .pointerInput(currentPage) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val newScale = (scale * zoom).coerceIn(1f, 4f)
                                scale = newScale
                                offset = if (newScale > 1.02f) offset + pan else Offset.Zero
                            }
                        }
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                )
            }
        }

        if (loadingPage && errorMessage == null) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = Color.White
            )
        }

        if (showControls || ttsState.isActive) {
            Surface(
                color = Color.Black.copy(alpha = 0.78f),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        stopTtsAndExtraction()
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = book.title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (pageCount > 0) {
                            Text(
                                text = "Page ${currentPage + 1} / $pageCount • ${rotationDegrees}°",
                                color = Color.LightGray,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            if (ttsState.isActive) {
                                stopTtsAndExtraction()
                            } else {
                                requestNotificationAndSpeak()
                            }
                        },
                        enabled = pageCount > 0
                    ) {
                        Icon(
                            Icons.Default.Headphones,
                            "Listen (Text to Audio)",
                            tint = if (ttsState.isActive) MaterialTheme.colorScheme.primary else Color.White
                        )
                    }
                    IconButton(onClick = { invertNight = !invertNight }) {
                        Icon(
                            Icons.Default.Contrast,
                            "Invert Night Mode",
                            tint = if (invertNight) MaterialTheme.colorScheme.primary else Color.White
                        )
                    }
                    IconButton(
                        onClick = {
                            val next = (rotationDegrees + 90) % 360
                            rotationDegrees = next
                            onSaveRotation(next, true)
                        }
                    ) {
                        Icon(Icons.AutoMirrored.Filled.RotateRight, "Rotate 90°", tint = Color.White)
                    }
                }
            }
        }

        if (pageCount > 0 && (showControls || ttsState.isActive)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
            ) {
                if (ttsState.isActive) {
                    TtsPlayerBar(
                        state = ttsState,
                        darkSurface = true,
                        onTogglePlayPause = ttsController::togglePlayPause,
                        onPrevChunk = ttsController::skipPrevChunk,
                        onNextChunk = ttsController::skipNextChunk,
                        onCycleSpeed = ttsController::cycleSpeed,
                        onCycleVoiceMode = ttsController::cycleVoiceMode,
                        onStop = ::stopTtsAndExtraction,
                        onReOcrPage = { launchSpeakCurrentPdfPage(forceRefresh = true) }
                    )
                }

                if (showControls) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.78f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .navigationBarsPadding()
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            IconButton(
                                onClick = {
                                    if (currentPage > 0) {
                                        if (ttsState.isActive) stopTtsAndExtraction()
                                        currentPage--
                                    }
                                },
                                enabled = currentPage > 0
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    "Previous Page",
                                    tint = if (currentPage > 0) Color.White else Color.Gray
                                )
                            }
                            if (pageCount > 1) {
                                Slider(
                                    value = currentPage.toFloat(),
                                    onValueChange = {
                                        if (ttsState.isActive) stopTtsAndExtraction()
                                        currentPage = it.toInt().coerceIn(0, pageCount - 1)
                                    },
                                    valueRange = 0f..(pageCount - 1).toFloat(),
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                Text("1 / 1", color = Color.White)
                            }
                            IconButton(
                                onClick = {
                                    if (currentPage < pageCount - 1) {
                                        if (ttsState.isActive) stopTtsAndExtraction()
                                        currentPage++
                                    }
                                },
                                enabled = currentPage < pageCount - 1
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    "Next Page",
                                    tint = if (currentPage < pageCount - 1) Color.White else Color.Gray
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
