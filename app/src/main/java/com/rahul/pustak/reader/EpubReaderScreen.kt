package com.rahul.pustak.reader

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rahul.pustak.data.local.LibraryBookEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class EpubTheme(val label: String, val bgHex: String, val textHex: String) {
    LIGHT("Light", "#FFFFFF", "#1B1B1B"),
    SEPIA("Sepia", "#F6EEDB", "#3B2F21"),
    DARK("Dark", "#121212", "#E4E4E4")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpubReaderScreen(
    book: LibraryBookEntity,
    onBack: () -> Unit,
    onSaveProgress: (chapterIndex: Int, totalChapters: Int, scrollOffset: Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val epubFile = remember(book.localPath) { book.localPath?.let { File(it) } }
    var chapters by remember { mutableStateOf<List<EpubChapter>>(emptyList()) }
    var currentChapter by remember(book.id) { mutableIntStateOf(book.currentPage.coerceAtLeast(0)) }
    var pendingRestoreScrollY by remember(book.id) { mutableIntStateOf(book.scrollOffset.coerceAtLeast(0)) }
    var lastObservedScrollY by remember(book.id) { mutableIntStateOf(book.scrollOffset.coerceAtLeast(0)) }
    var awaitingInitialScrollRestore by remember(book.id) { mutableStateOf(book.scrollOffset > 0) }
    var fontSizePx by remember { mutableIntStateOf(19) }
    var lineHeight by remember { mutableFloatStateOf(1.65f) }
    var theme by remember { mutableStateOf(EpubTheme.SEPIA) }
    var showToc by remember { mutableStateOf(false) }
    var showTypography by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var autoAdvanceChapter by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    val ttsController = remember(book.id) {
        TtsController(
            context = context,
            bookTitle = book.title,
            initialSubtitle = "Section ${currentChapter + 1}"
        ) {
            scope.launch(Dispatchers.Main) {
                if (currentChapter + 1 < chapters.size) {
                    autoAdvanceChapter = true
                    pendingRestoreScrollY = 0
                    lastObservedScrollY = 0
                    currentChapter++
                }
            }
        }
    }
    val ttsState by ttsController.state.collectAsStateWithLifecycle()

    DisposableEffect(ttsController) {
        onDispose {
            if (chapters.isNotEmpty()) {
                val safeIdx = currentChapter.coerceIn(0, chapters.lastIndex)
                val y = webViewRef?.scrollY ?: lastObservedScrollY
                onSaveProgress(safeIdx, chapters.size, y)
            }
            ttsController.release()
        }
    }

    suspend fun speakCurrentChapter() {
        val ch = chapters.getOrNull(currentChapter.coerceIn(0, (chapters.size - 1).coerceAtLeast(0)))
            ?: return
        val text = withContext(Dispatchers.IO) {
            EpubParser.extractPlainText(ch.file)
        }
        ttsController.startReading(text, statusPrefix = ch.title, subtitle = ch.title)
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
        scope.launch { speakCurrentChapter() }
    }

    LaunchedEffect(epubFile) {
        if (epubFile == null || !epubFile.exists()) {
            errorMessage = "EPUB file not found on device."
            loading = false
            return@LaunchedEffect
        }
        loading = true
        val unpackDir = File(context.cacheDir, "epub_unpack/${book.id.replace(':', '_')}")
        withContext(Dispatchers.IO) {
            runCatching {
                EpubParser.unpackAndParse(epubFile, unpackDir)
            }
        }.onSuccess { parsed ->
            if (parsed.chapters.isEmpty()) {
                errorMessage = "No readable chapters found in EPUB."
            } else {
                chapters = parsed.chapters
                if (currentChapter >= parsed.chapters.size) {
                    currentChapter = 0
                    pendingRestoreScrollY = 0
                }
                onSaveProgress(currentChapter, parsed.chapters.size, pendingRestoreScrollY)
            }
            loading = false
        }.onFailure { err ->
            errorMessage = err.message ?: "Failed to open EPUB"
            loading = false
        }
    }

    LaunchedEffect(chapters, currentChapter) {
        if (chapters.isNotEmpty()) {
            val safeIdx = currentChapter.coerceIn(0, chapters.lastIndex)
            onSaveProgress(safeIdx, chapters.size, pendingRestoreScrollY)
            if (autoAdvanceChapter) {
                autoAdvanceChapter = false
                speakCurrentChapter()
            }
        }
    }

    LaunchedEffect(chapters, currentChapter, lastObservedScrollY) {
        if (chapters.isNotEmpty()) {
            kotlinx.coroutines.delay(500)
            val safeIdx = currentChapter.coerceIn(0, chapters.lastIndex)
            onSaveProgress(safeIdx, chapters.size, lastObservedScrollY)
        }
    }

    fun applyReaderCss(webView: WebView?) {
        webView ?: return
        val js = """
            (function() {
                var style = document.getElementById('pustak-reader-style');
                if (!style) {
                    style = document.createElement('style');
                    style.id = 'pustak-reader-style';
                    document.head.appendChild(style);
                }
                style.textContent = `
                    html, body {
                        background-color: ${theme.bgHex} !important;
                        color: ${theme.textHex} !important;
                        font-size: ${fontSizePx}px !important;
                        line-height: $lineHeight !important;
                        padding: 12px 14px 48px 14px !important;
                        margin: 0 !important;
                        font-family: "Noto Sans Devanagari", "Noto Serif Devanagari", serif !important;
                        word-wrap: break-word !important;
                    }
                    p, div, span, li, blockquote, h1, h2, h3, h4 {
                        color: ${theme.textHex} !important;
                        background-color: transparent !important;
                    }
                    img, svg {
                        max-width: 100% !important;
                        height: auto !important;
                    }
                `;
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    LaunchedEffect(fontSizePx, lineHeight, theme) {
        applyReaderCss(webViewRef)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = book.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium
                        )
                        if (chapters.isNotEmpty()) {
                            Text(
                                text = chapters[currentChapter.coerceIn(0, chapters.lastIndex)].title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (chapters.isNotEmpty()) {
                            val safeIdx = currentChapter.coerceIn(0, chapters.lastIndex)
                            onSaveProgress(safeIdx, chapters.size, webViewRef?.scrollY ?: lastObservedScrollY)
                        }
                        ttsController.stop()
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (ttsState.isActive) {
                                ttsController.stop()
                            } else {
                                requestNotificationAndSpeak()
                            }
                        },
                        enabled = chapters.isNotEmpty()
                    ) {
                        Icon(
                            Icons.Default.Headphones,
                            "Listen (Text to Audio)",
                            tint = if (ttsState.isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = { showTypography = true }) {
                        Icon(Icons.Default.FormatSize, "Font & Theme")
                    }
                    IconButton(
                        onClick = { showToc = true },
                        enabled = chapters.isNotEmpty()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.List, "Chapters")
                    }
                }
            )
        },
        bottomBar = {
            if (chapters.isNotEmpty()) {
                Column(modifier = Modifier.navigationBarsPadding()) {
                    if (ttsState.isActive) {
                        TtsPlayerBar(
                            state = ttsState,
                            darkSurface = false,
                            onTogglePlayPause = ttsController::togglePlayPause,
                            onPrevChunk = ttsController::skipPrevChunk,
                            onNextChunk = ttsController::skipNextChunk,
                            onCycleSpeed = ttsController::cycleSpeed,
                            onCycleVoiceMode = ttsController::cycleVoiceMode,
                            onStop = ttsController::stop
                        )
                    }
                    BottomAppBar {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            IconButton(
                                onClick = {
                                    if (currentChapter > 0) {
                                        if (ttsState.isActive) ttsController.stop()
                                        pendingRestoreScrollY = 0
                                        lastObservedScrollY = 0
                                        currentChapter--
                                    }
                                },
                                enabled = currentChapter > 0
                            ) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous Chapter")
                            }
                            Text(
                                text = "Chapter ${currentChapter + 1} of ${chapters.size}",
                                style = MaterialTheme.typography.labelLarge
                            )
                            IconButton(
                                onClick = {
                                    if (currentChapter < chapters.lastIndex) {
                                        if (ttsState.isActive) ttsController.stop()
                                        pendingRestoreScrollY = 0
                                        lastObservedScrollY = 0
                                        currentChapter++
                                    }
                                },
                                enabled = currentChapter < chapters.lastIndex
                            ) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next Chapter")
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                errorMessage != null -> Text(
                    text = errorMessage.orEmpty(),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                )
                chapters.isNotEmpty() -> {
                    val activeChapter = chapters[currentChapter.coerceIn(0, chapters.lastIndex)]
                    val chapterUrl = remember(activeChapter) {
                        activeChapter.file.toURI().toString()
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            @SuppressLint("SetJavaScriptEnabled")
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.allowFileAccess = true
                                settings.defaultTextEncodingName = "UTF-8"
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        applyReaderCss(view)
                                        val targetY = pendingRestoreScrollY
                                        if (targetY > 0 && view != null) {
                                            view.postDelayed({
                                                view.scrollTo(0, targetY)
                                                awaitingInitialScrollRestore = false
                                            }, 80)
                                        } else {
                                            awaitingInitialScrollRestore = false
                                        }
                                    }
                                }
                                setOnScrollChangeListener { _, _, scrollY, _, _ ->
                                    if (!awaitingInitialScrollRestore) {
                                        lastObservedScrollY = scrollY
                                        pendingRestoreScrollY = scrollY
                                    }
                                }
                                webViewRef = this
                                loadUrl(chapterUrl)
                            }
                        },
                        update = { webView ->
                            webViewRef = webView
                            if (webView.url != chapterUrl) {
                                webView.loadUrl(chapterUrl)
                            } else {
                                applyReaderCss(webView)
                            }
                        }
                    )
                }
            }
        }
    }

    if (showToc) {
        ModalBottomSheet(onDismissRequest = { showToc = false }) {
            Text(
                text = "Table of Contents",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            LazyColumn(modifier = Modifier.height(360.dp)) {
                items(chapters, key = { it.index }) { chapter ->
                    val selected = chapter.index == currentChapter
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (ttsState.isActive) ttsController.stop()
                                pendingRestoreScrollY = 0
                                lastObservedScrollY = 0
                                currentChapter = chapter.index
                                showToc = false
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = "${chapter.index + 1}. ${chapter.title}",
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }

    if (showTypography) {
        ModalBottomSheet(onDismissRequest = { showTypography = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text("Reading Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EpubTheme.entries.forEach { option ->
                        FilterChip(
                            selected = theme == option,
                            onClick = { theme = option },
                            label = { Text(option.label) }
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("Font Size: ${fontSizePx}px", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = fontSizePx.toFloat(),
                    onValueChange = { fontSizePx = it.toInt() },
                    valueRange = 14f..28f
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "Line Spacing: ${String.format("%.2f", lineHeight)}x (helps Hindi matras)",
                    style = MaterialTheme.typography.labelLarge
                )
                Slider(
                    value = lineHeight,
                    onValueChange = { lineHeight = it },
                    valueRange = 1.3f..2.1f
                )
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}
