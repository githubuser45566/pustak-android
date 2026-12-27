package com.rahul.pustak.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rahul.pustak.data.local.LibraryBookEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

private const val MAX_CBZ_IMAGE_BYTES = 50L * 1024 * 1024

@Composable
fun CbzReaderScreen(
    book: LibraryBookEntity,
    onBack: () -> Unit,
    onSaveProgress: (page: Int, totalPages: Int) -> Unit,
    onSaveRotation: (rotationDegrees: Int, lockRotation: Boolean) -> Unit
) {
    val file = remember(book.localPath) { book.localPath?.let { File(it) } }
    var entries by remember { mutableStateOf<List<String>>(emptyList()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var currentPage by remember(book.id) { mutableIntStateOf(book.currentPage.coerceAtLeast(0)) }
    var rotationDegrees by remember(book.id) { mutableIntStateOf(book.rotationDegrees) }
    var lockRotation by remember(book.id) { mutableStateOf(book.lockRotation) }
    var showControls by remember { mutableStateOf(true) }

    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previousBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var prefetchedNext by remember { mutableStateOf<Pair<Int, Bitmap>?>(null) }
    var loadingPage by remember { mutableStateOf(true) }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    DisposableEffect(Unit) {
        onDispose {
            prefetchedNext?.second?.takeIf { !it.isRecycled }?.recycle()
            previousBitmap?.takeIf { !it.isRecycled }?.recycle()
            bitmap?.takeIf { !it.isRecycled }?.recycle()
        }
    }

    LaunchedEffect(file) {
        if (file == null || !file.exists()) {
            errorMessage = "CBZ file not found on device."
            loadingPage = false
            return@LaunchedEffect
        }
        withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(file).use { zip ->
                    zip.entries().asSequence()
                        .filter { !it.isDirectory }
                        .map { it.name }
                        .filter { name ->
                            val lower = name.lowercase()
                            !lower.startsWith("__macosx/") &&
                                !lower.substringAfterLast('/').startsWith("._") &&
                                (lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                                    lower.endsWith(".png") || lower.endsWith(".webp") ||
                                    lower.endsWith(".gif"))
                        }
                        .sortedWith(NaturalStringComparator)
                        .toList()
                }
            }.onSuccess { list ->
                if (list.isEmpty()) {
                    errorMessage = "No comic image pages found inside CBZ."
                    loadingPage = false
                } else {
                    entries = list
                    if (currentPage >= list.size) currentPage = 0
                }
            }.onFailure { err ->
                errorMessage = err.message ?: "Failed to open CBZ archive"
                loadingPage = false
            }
        }
    }

    suspend fun decodeCbzPage(cbzFile: File, entryName: String, rotDeg: Int): Bitmap? {
        return withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(cbzFile).use { zip ->
                    val entry = zip.getEntry(entryName) ?: return@use null
                    if (entry.size > MAX_CBZ_IMAGE_BYTES) return@use null

                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    zip.getInputStream(entry).use { stream ->
                        BitmapFactory.decodeStream(stream, null, bounds)
                    }
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use null

                    var sample = 1
                    while (bounds.outWidth / sample > 2400 || bounds.outHeight / sample > 2400) {
                        sample *= 2
                    }

                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    val raw = zip.getInputStream(entry).use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    } ?: return@use null

                    val normalizedRot = ((rotDeg % 360) + 360) % 360
                    if (normalizedRot == 0) {
                        raw
                    } else {
                        val matrix = Matrix().apply { postRotate(normalizedRot.toFloat()) }
                        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                        if (rotated !== raw) raw.recycle()
                        rotated
                    }
                }
            }.getOrNull()
        }
    }

    LaunchedEffect(entries, currentPage, rotationDegrees) {
        if (entries.isEmpty() || file == null) return@LaunchedEffect
        loadingPage = true
        scale = 1f
        offset = Offset.Zero
        val safeIdx = currentPage.coerceIn(0, entries.lastIndex)
        val entryName = entries[safeIdx]

        val cachedHit = prefetchedNext?.takeIf { it.first == safeIdx && rotationDegrees == 0 && !it.second.isRecycled }
        val decoded = if (cachedHit != null) {
            prefetchedNext = null
            cachedHit.second
        } else {
            prefetchedNext?.second?.takeIf { !it.isRecycled }?.recycle()
            prefetchedNext = null
            decodeCbzPage(file, entryName, rotationDegrees)
        }

        val retired = previousBitmap
        previousBitmap = bitmap
        bitmap = decoded
        if (retired != null && retired !== decoded && retired !== previousBitmap && !retired.isRecycled) {
            retired.recycle()
        }
        loadingPage = false
        onSaveProgress(safeIdx, entries.size)

        if (safeIdx + 1 < entries.size && rotationDegrees == 0) {
            val nextBmp = decodeCbzPage(file, entries[safeIdx + 1], 0)
            if (nextBmp != null) {
                prefetchedNext?.second?.takeIf { !it.isRecycled }?.recycle()
                prefetchedNext = (safeIdx + 1) to nextBmp
            }
        }
    }

    fun changePage(newPage: Int) {
        if (entries.isEmpty()) return
        val clamped = newPage.coerceIn(0, entries.lastIndex)
        if (clamped != currentPage) {
            currentPage = clamped
            if (!lockRotation && rotationDegrees != 0) {
                rotationDegrees = 0
                onSaveRotation(0, false)
            }
        }
    }

    fun rotateBy(delta: Int) {
        val next = ((rotationDegrees + delta) % 360 + 360) % 360
        rotationDegrees = next
        onSaveRotation(next, lockRotation)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val activeBitmap = bitmap
        when {
            errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(errorMessage.orEmpty(), color = Color.White)
                    Spacer(Modifier.width(12.dp))
                }
            }
            activeBitmap != null && !activeBitmap.isRecycled -> {
                Image(
                    bitmap = activeBitmap.asImageBitmap(),
                    contentDescription = "Comic page ${currentPage + 1}",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(entries.size, currentPage) {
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
                                            tap.x < w * 0.25f -> changePage(currentPage - 1)
                                            tap.x > w * 0.75f -> changePage(currentPage + 1)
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

        if (showControls) {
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
                    IconButton(onClick = onBack) {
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
                        if (entries.isNotEmpty()) {
                            Text(
                                text = "Page ${currentPage + 1} / ${entries.size} • ${rotationDegrees}°",
                                color = Color.LightGray,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                    IconButton(onClick = { rotateBy(-90) }) {
                        Icon(Icons.AutoMirrored.Filled.RotateLeft, "Rotate Left 90°", tint = Color.White)
                    }
                    IconButton(onClick = { rotateBy(90) }) {
                        Icon(Icons.AutoMirrored.Filled.RotateRight, "Rotate Right 90°", tint = Color.White)
                    }
                    IconButton(
                        onClick = {
                            lockRotation = !lockRotation
                            onSaveRotation(rotationDegrees, lockRotation)
                        }
                    ) {
                        Icon(
                            imageVector = if (lockRotation) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = if (lockRotation) "Rotation locked for comic" else "Rotation per page",
                            tint = if (lockRotation) MaterialTheme.colorScheme.primary else Color.White
                        )
                    }
                }
            }

            if (entries.isNotEmpty()) {
                Surface(
                    color = Color.Black.copy(alpha = 0.78f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                ) {
                    Column(
                        modifier = Modifier
                            .navigationBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            IconButton(
                                onClick = { changePage(currentPage - 1) },
                                enabled = currentPage > 0
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    "Previous Page",
                                    tint = if (currentPage > 0) Color.White else Color.Gray
                                )
                            }
                            if (entries.size > 1) {
                                Slider(
                                    value = currentPage.toFloat(),
                                    onValueChange = { changePage(it.toInt()) },
                                    valueRange = 0f..entries.lastIndex.toFloat(),
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                Text(
                                    "1 / 1",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                            IconButton(
                                onClick = { changePage(currentPage + 1) },
                                enabled = currentPage < entries.lastIndex
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    "Next Page",
                                    tint = if (currentPage < entries.lastIndex) Color.White else Color.Gray
                                )
                            }
                        }
                        Text(
                            text = if (lockRotation) {
                                "Rotation locked (${rotationDegrees}°) across pages"
                            } else {
                                "Tip: Tap lock icon to keep rotation across pages"
                            },
                            color = Color.LightGray,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        )
                    }
                }
            }
        }
    }
}

object NaturalStringComparator : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        while (ia < a.length && ib < b.length) {
            val ca = a[ia]
            val cb = b[ib]
            if (ca.isDigit() && cb.isDigit()) {
                val naStart = ia
                while (ia < a.length && a[ia].isDigit()) ia++
                val nbStart = ib
                while (ib < b.length && b[ib].isDigit()) ib++
                val sa = a.substring(naStart, ia).trimStart('0')
                val sb = b.substring(nbStart, ib).trimStart('0')
                if (sa.length != sb.length) return sa.length.compareTo(sb.length)
                val cmp = sa.compareTo(sb)
                if (cmp != 0) return cmp
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                ia++
                ib++
            }
        }
        return a.length.compareTo(b.length)
    }
}
