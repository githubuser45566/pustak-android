package com.rahul.pustak.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rahul.pustak.PustakApp
import com.rahul.pustak.data.local.LibraryBookEntity
import com.rahul.pustak.data.model.BookFileOption
import com.rahul.pustak.data.model.BookFormat
import com.rahul.pustak.data.model.BookQueryFilter
import com.rahul.pustak.data.model.CatalogBook
import com.rahul.pustak.data.model.LibraryGroupBy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DiscoverUiState(
    val filter: BookQueryFilter = BookQueryFilter(language = "Hindi"),
    val books: List<CatalogBook> = emptyList(),
    val totalFound: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val selectedBook: CatalogBook? = null,
    val resolvedFiles: List<BookFileOption> = emptyList(),
    val isResolvingFiles: Boolean = false,
    val fileResolveError: String? = null,
    val downloadingBookId: String? = null,
    val downloadProgress: Float? = null,
    val downloadError: String? = null
)

data class LibraryUiState(
    val groupBy: LibraryGroupBy = LibraryGroupBy.ALL,
    val searchQuery: String = "",
    val formatFilter: BookFormat? = null,
    val favoritesOnly: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as PustakApp).repository

    private val _discoverState = MutableStateFlow(DiscoverUiState())
    val discoverState: StateFlow<DiscoverUiState> = _discoverState.asStateFlow()

    private val _libraryUiState = MutableStateFlow(LibraryUiState())
    val libraryUiState: StateFlow<LibraryUiState> = _libraryUiState.asStateFlow()

    val libraryBooks: StateFlow<List<LibraryBookEntity>> = repository.observeLibrary()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredLibraryBooks: StateFlow<List<LibraryBookEntity>> = _libraryUiState
        .flatMapLatest { ui ->
            repository.observeFilteredLibrary(
                query = ui.searchQuery,
                format = ui.formatFilter,
                favoritesOnly = ui.favoritesOnly
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var searchJob: Job? = null
    private var resolveFilesJob: Job? = null
    private var downloadJob: Job? = null
    private var activeSearchRequestId: Long = 0L

    init {
        searchCatalog(resetPage = true)
    }

    fun updateFilter(transform: (BookQueryFilter) -> BookQueryFilter) {
        _discoverState.update { state ->
            state.copy(filter = transform(state.filter).copy(page = 1))
        }
    }

    fun applyWriterAndSearch(writer: String) {
        _discoverState.update {
            it.copy(
                selectedBook = null,
                filter = it.filter.copy(writer = writer, page = 1)
            )
        }
        searchCatalog(resetPage = true)
    }

    fun searchCatalog(resetPage: Boolean = true) {
        searchJob?.cancel()
        val requestId = ++activeSearchRequestId
        val currentFilter = _discoverState.value.filter
        val targetFilter = if (resetPage) currentFilter.copy(page = 1) else currentFilter

        searchJob = viewModelScope.launch {
            _discoverState.update {
                if (resetPage) {
                    it.copy(
                        filter = targetFilter,
                        isLoading = true,
                        isLoadingMore = false,
                        errorMessage = null
                    )
                } else {
                    it.copy(
                        filter = targetFilter,
                        isLoadingMore = true,
                        errorMessage = null
                    )
                }
            }

            try {
                val result = repository.searchCatalog(targetFilter)
                if (requestId != activeSearchRequestId) return@launch
                _discoverState.update { state ->
                    val merged = if (resetPage) {
                        result.books
                    } else {
                        (state.books + result.books).distinctBy { it.id }
                    }
                    state.copy(
                        books = merged,
                        totalFound = result.totalFound,
                        hasMore = result.hasMore,
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                if (requestId != activeSearchRequestId) return@launch
                _discoverState.update { state ->
                    state.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = err.message ?: "Search failed"
                    )
                }
            }
        }
    }

    fun loadNextPage() {
        val state = _discoverState.value
        if (state.isLoading || state.isLoadingMore || !state.hasMore) return
        _discoverState.update {
            it.copy(filter = it.filter.copy(page = it.filter.page + 1))
        }
        searchCatalog(resetPage = false)
    }

    fun openBookDetails(book: CatalogBook) {
        resolveFilesJob?.cancel()
        val preferredFormat = _discoverState.value.filter.format
        _discoverState.update {
            it.copy(
                selectedBook = book,
                resolvedFiles = book.availableFormats,
                isResolvingFiles = book.availableFormats.isEmpty(),
                fileResolveError = null,
                downloadError = null
            )
        }

        if (book.availableFormats.isNotEmpty()) return

        resolveFilesJob = viewModelScope.launch {
            try {
                val files = repository.resolveBookFiles(book, preferredFormat)
                _discoverState.update { state ->
                    if (state.selectedBook?.id == book.id) {
                        state.copy(
                            resolvedFiles = files,
                            isResolvingFiles = false,
                            fileResolveError = if (files.isEmpty()) {
                                "No free EPUB, PDF, or CBZ download files found for this item."
                            } else null
                        )
                    } else state
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                _discoverState.update { state ->
                    if (state.selectedBook?.id == book.id) {
                        state.copy(
                            isResolvingFiles = false,
                            fileResolveError = err.message ?: "Could not load downloadable files"
                        )
                    } else state
                }
            }
        }
    }

    fun dismissBookDetails() {
        resolveFilesJob?.cancel()
        _discoverState.update {
            it.copy(
                selectedBook = null,
                resolvedFiles = emptyList(),
                isResolvingFiles = false,
                fileResolveError = null,
                downloadError = null
            )
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _discoverState.update {
            it.copy(
                downloadingBookId = null,
                downloadProgress = null,
                downloadError = "Download cancelled"
            )
        }
    }

    fun downloadAndOpen(
        book: CatalogBook,
        option: BookFileOption,
        onReadyToOpen: (LibraryBookEntity) -> Unit
    ) {
        val existingId = "${book.id}:${option.format.name}"
        val alreadySaved = libraryBooks.value.firstOrNull { it.id == existingId }
        if (alreadySaved?.localPath != null && java.io.File(alreadySaved.localPath).exists()) {
            dismissBookDetails()
            onReadyToOpen(alreadySaved)
            return
        }

        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            _discoverState.update {
                it.copy(
                    downloadingBookId = existingId,
                    downloadProgress = null,
                    downloadError = null
                )
            }
            try {
                val entity = repository.downloadAndSaveBook(book, option) { progress ->
                    _discoverState.update { it.copy(downloadProgress = progress) }
                }
                _discoverState.update {
                    it.copy(
                        downloadingBookId = null,
                        downloadProgress = null,
                        selectedBook = null
                    )
                }
                onReadyToOpen(entity)
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                _discoverState.update {
                    it.copy(
                        downloadingBookId = null,
                        downloadProgress = null,
                        downloadError = err.message ?: "Download failed"
                    )
                }
            }
        }
    }

    fun importLocalUri(uri: Uri, onResult: (Result<LibraryBookEntity>) -> Unit) {
        viewModelScope.launch {
            val res = try {
                Result.success(repository.importLocalUri(uri))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
            onResult(res)
        }
    }

    fun setLibraryGroupBy(groupBy: LibraryGroupBy) {
        _libraryUiState.update { it.copy(groupBy = groupBy) }
    }

    fun setLibrarySearch(query: String) {
        _libraryUiState.update { it.copy(searchQuery = query) }
    }

    fun setLibraryFormatFilter(format: BookFormat?) {
        _libraryUiState.update { it.copy(formatFilter = format) }
    }

    fun toggleLibraryFavoritesOnly() {
        _libraryUiState.update { it.copy(favoritesOnly = !it.favoritesOnly) }
    }

    fun toggleFavorite(book: LibraryBookEntity) {
        viewModelScope.launch { repository.toggleFavorite(book) }
    }

    fun deleteFromLibrary(book: LibraryBookEntity) {
        viewModelScope.launch { repository.deleteFromLibrary(book) }
    }

    fun updateMetadata(
        id: String,
        title: String,
        writer: String,
        language: String,
        category: String,
        year: Int?
    ) {
        viewModelScope.launch {
            repository.updateMetadata(id, title, writer, language, category, year)
        }
    }

    fun saveProgress(bookId: String, currentPage: Int, totalPages: Int, scrollOffset: Int = 0) {
        viewModelScope.launch {
            repository.updateProgress(bookId, currentPage, totalPages, scrollOffset)
        }
    }

    fun saveRotation(bookId: String, rotationDegrees: Int, lockRotation: Boolean) {
        viewModelScope.launch {
            repository.updateRotation(bookId, rotationDegrees, lockRotation)
        }
    }

    suspend fun getBookById(bookId: String): LibraryBookEntity? = repository.getLibraryBook(bookId)
}
