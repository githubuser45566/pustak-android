package com.rahul.pustak.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.rahul.pustak.data.local.LibraryBookEntity
import com.rahul.pustak.data.local.LibraryDao
import com.rahul.pustak.data.local.OcrCacheDao
import com.rahul.pustak.data.local.PustakDatabase
import com.rahul.pustak.data.model.BookFileOption
import com.rahul.pustak.data.model.BookFormat
import com.rahul.pustak.data.model.BookQueryFilter
import com.rahul.pustak.data.model.BookSource
import com.rahul.pustak.data.model.CatalogBook
import com.rahul.pustak.data.model.PagedCatalogResult
import com.rahul.pustak.data.model.SortOption
import com.rahul.pustak.data.remote.ArchiveCatalogClient
import com.rahul.pustak.data.remote.GutendexCatalogClient
import com.rahul.pustak.data.remote.OpenLibraryCatalogClient
import com.rahul.pustak.reader.EpubParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

private const val MAX_BOOK_BYTES = 500L * 1024 * 1024

class BookRepository(
    private val context: Context,
    private val database: PustakDatabase,
    private val libraryDao: LibraryDao,
    private val ocrCacheDao: OcrCacheDao
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val archiveClient = ArchiveCatalogClient(httpClient)
    private val gutendexClient = GutendexCatalogClient(httpClient)
    private val openLibraryClient = OpenLibraryCatalogClient(httpClient)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val progressDispatcher = Dispatchers.IO.limitedParallelism(1)

    fun observeLibrary(): Flow<List<LibraryBookEntity>> = libraryDao.observeAll()

    fun observeLibraryCount(): Flow<Int> = libraryDao.observeCount()

    fun observeFilteredLibrary(
        query: String,
        format: BookFormat?,
        favoritesOnly: Boolean
    ): Flow<List<LibraryBookEntity>> = libraryDao.observeFiltered(
        query = query.trim(),
        formatFilter = format?.name,
        favoritesOnly = favoritesOnly
    )

    suspend fun getLibraryBook(id: String): LibraryBookEntity? = libraryDao.getById(id)

    suspend fun searchCatalog(filter: BookQueryFilter): PagedCatalogResult {
        return when (filter.source) {
            BookSource.ARCHIVE -> archiveClient.search(filter)
            BookSource.GUTENDEX -> gutendexClient.search(filter)
            BookSource.OPEN_LIBRARY -> openLibraryClient.search(filter)
            BookSource.LOCAL -> PagedCatalogResult(emptyList(), 0, false)
            null -> {
                if (filter.format == BookFormat.CBZ) {
                    archiveClient.search(filter)
                } else {
                    val hasYearFilter = filter.yearFrom != null || filter.yearTo != null
                    val archiveResult = safeCatalogCall { archiveClient.search(filter, rows = 24) }
                    val gutendexResult = if (!hasYearFilter && (filter.format == null || filter.format == BookFormat.EPUB)) {
                        safeCatalogCall { gutendexClient.search(filter) }
                    } else {
                        null
                    }
                    val openLibResult = if (archiveResult == null || archiveResult.books.size < 8) {
                        safeCatalogCall { openLibraryClient.search(filter, limit = 15) }
                    } else {
                        null
                    }

                    val deduplicated = buildList {
                        archiveResult?.books?.let { addAll(it) }
                        gutendexResult?.books?.let { addAll(it) }
                        openLibResult?.books?.let { addAll(it) }
                    }.distinctBy { book ->
                        when (book.source) {
                            BookSource.ARCHIVE, BookSource.OPEN_LIBRARY -> "ia:${book.sourceId}"
                            else -> book.id
                        }
                    }

                    val combined = when (filter.sort) {
                        SortOption.TITLE_ASC -> deduplicated.sortedBy { it.title.lowercase() }
                        SortOption.WRITER_ASC -> deduplicated.sortedBy { it.writer.lowercase() }
                        SortOption.YEAR_DESC -> deduplicated.sortedByDescending { it.year ?: Int.MIN_VALUE }
                        SortOption.YEAR_ASC -> deduplicated.sortedBy { it.year ?: Int.MAX_VALUE }
                        SortOption.DOWNLOADS -> deduplicated
                    }

                    // Open Library full-text items are Archive-backed, so avoid double-counting them when Archive responded
                    val total = (archiveResult?.totalFound ?: openLibResult?.totalFound ?: 0) +
                        (gutendexResult?.totalFound ?: 0)
                    val hasMore = (archiveResult?.hasMore == true) ||
                        (gutendexResult?.hasMore == true) ||
                        (openLibResult?.hasMore == true)

                    if (combined.isEmpty() && archiveResult == null && gutendexResult == null && openLibResult == null) {
                        throw IllegalStateException("Could not reach any book catalog. Check internet connection.")
                    }

                    PagedCatalogResult(books = combined, totalFound = total, hasMore = hasMore)
                }
            }
        }
    }

    private suspend inline fun <T> safeCatalogCall(crossinline block: suspend () -> T): T? {
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun resolveBookFiles(book: CatalogBook, preferredFormat: BookFormat? = null): List<BookFileOption> {
        val raw = if (book.availableFormats.isNotEmpty()) {
            book.availableFormats
        } else {
            when (book.source) {
                BookSource.ARCHIVE, BookSource.OPEN_LIBRARY -> archiveClient.fetchBookFiles(book.sourceId)
                else -> emptyList()
            }
        }
        return if (preferredFormat == null) {
            raw
        } else {
            raw.sortedBy { if (it.format == preferredFormat) 0 else 1 }
        }
    }

    suspend fun downloadAndSaveBook(
        book: CatalogBook,
        option: BookFileOption,
        onProgress: (Float?) -> Unit
    ): LibraryBookEntity = withContext(Dispatchers.IO) {
        val booksDir = File(context.filesDir, "books").apply { mkdirs() }
        val safeId = "${book.source.name.lowercase()}_${book.sourceId}_${option.format.extension}"
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val destFile = File(booksDir, "$safeId.${option.format.extension}")
        val tempFile = File(booksDir, "${safeId}_${UUID.randomUUID()}.part")

        val request = Request.Builder()
            .url(option.url)
            .header("User-Agent", "PustakAndroidReader/1.0")
            .build()

        val call = httpClient.newCall(request)
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        val sha256Digest = MessageDigest.getInstance("SHA-256")
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download failed: HTTP ${response.code}")
                }
                val body = response.body ?: throw IllegalStateException("Empty response body")
                val totalBytes = body.contentLength().takeIf { it > 0 } ?: option.sizeBytes
                if (totalBytes > MAX_BOOK_BYTES) {
                    throw IllegalStateException("File exceeds 500 MB download limit")
                }
                if (totalBytes <= 0L) {
                    onProgress(null)
                }

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            downloaded += read
                            if (downloaded > MAX_BOOK_BYTES) {
                                throw IllegalStateException("Download exceeds 500 MB size limit")
                            }
                            sha256Digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            if (totalBytes > 0L) {
                                onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                try {
                    tempFile.copyTo(destFile, overwrite = true)
                } catch (copyErr: Throwable) {
                    if (destFile.exists()) destFile.delete()
                    throw copyErr
                }
            }
        } catch (t: Throwable) {
            call.cancel()
            throw t
        } finally {
            cancelHandle?.dispose()
            if (tempFile.exists()) tempFile.delete()
        }

        val sha256Hex = sha256Digest.digest().joinToString("") { "%02x".format(it) }
        val entityId = "${book.id}:${option.format.name}"
        val existing = libraryDao.getById(entityId)
        val entity = LibraryBookEntity(
            id = entityId,
            source = book.source.name,
            sourceId = book.sourceId,
            title = book.title,
            writer = book.writer,
            language = book.language,
            category = book.category,
            year = book.year,
            format = option.format.name,
            coverUrl = book.coverUrl,
            downloadUrl = option.url,
            localPath = destFile.absolutePath,
            fileSizeBytes = destFile.length(),
            contentSha256 = sha256Hex,
            currentPage = existing?.currentPage ?: 0,
            totalPages = existing?.totalPages ?: 0,
            scrollOffset = existing?.scrollOffset ?: 0,
            rotationDegrees = existing?.rotationDegrees ?: 0,
            lockRotation = existing?.lockRotation ?: false,
            isFavorite = existing?.isFavorite ?: false,
            addedAt = existing?.addedAt ?: System.currentTimeMillis(),
            lastReadAt = existing?.lastReadAt ?: 0L
        )
        libraryDao.upsert(entity)
        onProgress(1f)
        entity
    }

    suspend fun importLocalUri(uri: Uri): LibraryBookEntity = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(uri) ?: "imported_book"
        val mime = resolver.getType(uri).orEmpty().lowercase()

        val format = when {
            displayName.endsWith(".epub", true) || mime.contains("epub") -> BookFormat.EPUB
            displayName.endsWith(".cbz", true) || mime.contains("comicbook") || mime.contains("cbz") -> BookFormat.CBZ
            displayName.endsWith(".pdf", true) || mime.contains("pdf") -> BookFormat.PDF
            else -> throw IllegalArgumentException("Unsupported file type: $displayName (use EPUB, PDF, or CBZ)")
        }

        val booksDir = File(context.filesDir, "books").apply { mkdirs() }
        val uid = UUID.randomUUID().toString().take(8)
        val cleanBase = displayName.substringBeforeLast('.').ifBlank { "book" }
        val destFile = File(booksDir, "local_${uid}.${format.extension}")
        val tempFile = File(booksDir, "local_${uid}_${UUID.randomUUID()}.part")
        val maxImportBytes = 500L * 1024 * 1024
        val sha256Digest = MessageDigest.getInstance("SHA-256")

        try {
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var copied = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        copied += read
                        if (copied > maxImportBytes) {
                            throw IllegalStateException("File exceeds 500 MB import limit")
                        }
                        sha256Digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            } ?: throw IllegalStateException("Unable to read selected file")

            val sha256Hex = sha256Digest.digest().joinToString("") { "%02x".format(it) }
            val existingDuplicate = libraryDao.findByContentHash(sha256Hex)
            if (existingDuplicate != null && existingDuplicate.localPath?.let { File(it).exists() } == true) {
                return@withContext existingDuplicate
            }

            if (!tempFile.renameTo(destFile)) {
                try {
                    tempFile.copyTo(destFile, overwrite = true)
                } catch (copyErr: Throwable) {
                    if (destFile.exists()) destFile.delete()
                    throw copyErr
                }
            }

            val epubMeta = if (format == BookFormat.EPUB) {
                runCatching { EpubParser.readMetadataOnly(destFile) }.getOrNull()
            } else {
                null
            }
            val yearMatch = Regex("""\b(19[0-9]{2}|20[0-9]{2})\b""").find(cleanBase)?.groupValues?.get(1)?.toIntOrNull()
            val entity = LibraryBookEntity(
                id = "local:$uid",
                source = BookSource.LOCAL.name,
                sourceId = uid,
                title = epubMeta?.title?.takeIf { it.isNotBlank() } ?: cleanBase.replace('_', ' '),
                writer = epubMeta?.writer?.takeIf { it.isNotBlank() } ?: "Local Import",
                language = epubMeta?.language?.takeIf { it.isNotBlank() } ?: "Unknown",
                category = if (format == BookFormat.CBZ) "Comics" else "Personal Library",
                year = yearMatch,
                format = format.name,
                coverUrl = null,
                downloadUrl = null,
                localPath = destFile.absolutePath,
                fileSizeBytes = destFile.length(),
                contentSha256 = sha256Hex
            )
            libraryDao.upsert(entity)
            entity
        } catch (t: Throwable) {
            if (destFile.exists()) destFile.delete()
            throw t
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    suspend fun deleteFromLibrary(book: LibraryBookEntity) = withContext(Dispatchers.IO) {
        database.withTransaction {
            ocrCacheDao.deleteForBook(book.id)
            libraryDao.deleteById(book.id)
        }
        book.localPath?.let { path ->
            runCatching { File(path).delete() }
        }
    }

    suspend fun updateProgress(id: String, currentPage: Int, totalPages: Int, scrollOffset: Int = 0) =
        withContext(progressDispatcher) {
            libraryDao.updateProgress(id, currentPage, totalPages, scrollOffset, System.currentTimeMillis())
        }

    suspend fun updateRotation(id: String, rotationDegrees: Int, lockRotation: Boolean) {
        libraryDao.updateRotation(id, ((rotationDegrees % 360) + 360) % 360, lockRotation)
    }

    suspend fun toggleFavorite(book: LibraryBookEntity) {
        libraryDao.updateFavorite(book.id, !book.isFavorite)
    }

    suspend fun updateMetadata(
        id: String,
        title: String,
        writer: String,
        language: String,
        category: String,
        year: Int?
    ) {
        libraryDao.updateMetadata(id, title, writer, language, category, year)
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment
    }
}
