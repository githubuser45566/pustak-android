package com.rahul.pustak

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rahul.pustak.data.local.LibraryBookEntity
import com.rahul.pustak.data.model.BookFormat
import com.rahul.pustak.reader.CbzReaderScreen
import com.rahul.pustak.reader.EpubReaderScreen
import com.rahul.pustak.reader.PdfReaderScreen
import com.rahul.pustak.ui.BookDetailSheet
import com.rahul.pustak.ui.DiscoverScreen
import com.rahul.pustak.ui.LibraryScreen
import com.rahul.pustak.ui.MainViewModel
import com.rahul.pustak.ui.theme.PustakTheme

class MainActivity : ComponentActivity() {
    private var pendingIncomingUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            PustakTheme {
                val vm: MainViewModel = viewModel()
                PustakRoot(
                    viewModel = vm,
                    incomingUri = pendingIncomingUri,
                    onConsumedIncomingUri = { pendingIncomingUri = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri -> pendingIncomingUri = uri }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PustakRoot(
    viewModel: MainViewModel,
    incomingUri: Uri?,
    onConsumedIncomingUri: () -> Unit
) {
    val context = LocalContext.current
    val discoverState by viewModel.discoverState.collectAsStateWithLifecycle()
    val libraryUiState by viewModel.libraryUiState.collectAsStateWithLifecycle()
    val libraryBooks by viewModel.libraryBooks.collectAsStateWithLifecycle()
    val filteredLibraryBooks by viewModel.filteredLibraryBooks.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var activeBookId by rememberSaveable { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalUri(uri) { result ->
                result.onSuccess { book ->
                    selectedTab = 1
                    activeBookId = book.id
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: "Import failed", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    LaunchedEffect(incomingUri) {
        if (incomingUri != null) {
            viewModel.importLocalUri(incomingUri) { result ->
                onConsumedIncomingUri()
                result.onSuccess { book ->
                    selectedTab = 1
                    activeBookId = book.id
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: "Unable to open file", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val openId = activeBookId
    if (openId != null) {
        val activeBook = libraryBooks.firstOrNull { it.id == openId }
        var loadedFallback by remember(openId) { mutableStateOf<LibraryBookEntity?>(null) }

        LaunchedEffect(openId, activeBook) {
            if (activeBook == null) {
                loadedFallback = viewModel.getBookById(openId)
            }
        }

        val bookToRead = activeBook ?: loadedFallback
        if (bookToRead == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            when (BookFormat.fromString(bookToRead.format)) {
                BookFormat.CBZ -> CbzReaderScreen(
                    book = bookToRead,
                    onBack = { activeBookId = null },
                    onSaveProgress = { page, total -> viewModel.saveProgress(bookToRead.id, page, total) },
                    onSaveRotation = { rot, lock -> viewModel.saveRotation(bookToRead.id, rot, lock) }
                )
                BookFormat.PDF -> PdfReaderScreen(
                    book = bookToRead,
                    onBack = { activeBookId = null },
                    onSaveProgress = { page, total -> viewModel.saveProgress(bookToRead.id, page, total) },
                    onSaveRotation = { rot, lock -> viewModel.saveRotation(bookToRead.id, rot, lock) }
                )
                BookFormat.EPUB, null -> EpubReaderScreen(
                    book = bookToRead,
                    onBack = { activeBookId = null },
                    onSaveProgress = { ch, total, scrollY ->
                        viewModel.saveProgress(bookToRead.id, ch, total, scrollY)
                    }
                )
            }
        }
        return
    }

    val savedBookIds = remember(libraryBooks) { libraryBooks.map { it.id }.toSet() }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = if (selectedTab == 0) "Pustak • Free Books" else "My Library",
                        fontWeight = FontWeight.Bold
                    )
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Explore, contentDescription = null) },
                    label = { Text("Discover") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.CollectionsBookmark, contentDescription = null) },
                    label = { Text("Library (${libraryBooks.size})") }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (selectedTab == 0) {
                DiscoverScreen(
                    state = discoverState,
                    savedBookIds = savedBookIds,
                    onSearchQueryChange = { q -> viewModel.updateFilter { it.copy(query = q) } },
                    onSelectLanguage = { lang -> viewModel.updateFilter { it.copy(language = lang) } },
                    onSelectCategory = { cat -> viewModel.updateFilter { it.copy(category = cat) } },
                    onSelectFormat = { fmt -> viewModel.updateFilter { it.copy(format = fmt) } },
                    onApplyAdvancedFilters = { writer, yFrom, yTo, src, sort ->
                        viewModel.updateFilter {
                            it.copy(
                                writer = writer,
                                yearFrom = yFrom,
                                yearTo = yTo,
                                source = src,
                                sort = sort
                            )
                        }
                    },
                    onTriggerSearch = { viewModel.searchCatalog(resetPage = true) },
                    onLoadMore = { viewModel.loadNextPage() },
                    onBookClick = { book -> viewModel.openBookDetails(book) },
                    onWriterClick = { writer -> viewModel.applyWriterAndSearch(writer) }
                )
            } else {
                LibraryScreen(
                    books = filteredLibraryBooks,
                    totalLibraryCount = libraryBooks.size,
                    uiState = libraryUiState,
                    onSearchChange = viewModel::setLibrarySearch,
                    onGroupByChange = viewModel::setLibraryGroupBy,
                    onFormatFilterChange = viewModel::setLibraryFormatFilter,
                    onToggleFavoritesOnly = viewModel::toggleLibraryFavoritesOnly,
                    onImportClick = {
                        importLauncher.launch(
                            arrayOf(
                                "application/epub+zip",
                                "application/pdf",
                                "application/vnd.comicbook+zip",
                                "application/x-cbz",
                                "application/zip",
                                "*/*"
                            )
                        )
                    },
                    onOpenBook = { book -> activeBookId = book.id },
                    onToggleFavorite = viewModel::toggleFavorite,
                    onDeleteBook = viewModel::deleteFromLibrary,
                    onUpdateMetadata = viewModel::updateMetadata
                )
            }
        }
    }

    discoverState.selectedBook?.let { selected ->
        BookDetailSheet(
            book = selected,
            resolvedFiles = discoverState.resolvedFiles,
            isResolvingFiles = discoverState.isResolvingFiles,
            fileResolveError = discoverState.fileResolveError,
            downloadingBookId = discoverState.downloadingBookId,
            downloadProgress = discoverState.downloadProgress,
            downloadError = discoverState.downloadError,
            savedBookIds = savedBookIds,
            onDismiss = viewModel::dismissBookDetails,
            onFilterByWriter = { writer -> viewModel.applyWriterAndSearch(writer) },
            onDownloadAndOpen = { option ->
                viewModel.downloadAndOpen(selected, option) { savedBook ->
                    activeBookId = savedBook.id
                }
            },
            onCancelDownload = viewModel::cancelDownload
        )
    }
}
