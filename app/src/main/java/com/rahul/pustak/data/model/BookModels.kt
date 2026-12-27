package com.rahul.pustak.data.model

enum class BookFormat(val label: String, val extension: String) {
    EPUB("EPUB", "epub"),
    PDF("PDF", "pdf"),
    CBZ("CBZ", "cbz");

    companion object {
        fun fromString(value: String?): BookFormat? {
            return entries.firstOrNull {
                it.name.equals(value?.trim(), ignoreCase = true) ||
                    it.extension.equals(value?.trim(), ignoreCase = true)
            }
        }
    }
}

enum class BookSource(val label: String) {
    ARCHIVE("Internet Archive"),
    GUTENDEX("Project Gutenberg"),
    OPEN_LIBRARY("Open Library"),
    LOCAL("Local Device");

    companion object {
        fun fromString(value: String?): BookSource {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: LOCAL
        }
    }
}

enum class SortOption(val label: String) {
    DOWNLOADS("Most Popular"),
    YEAR_DESC("Year (Newest)"),
    YEAR_ASC("Year (Oldest)"),
    TITLE_ASC("Title (A-Z)"),
    WRITER_ASC("Writer (A-Z)")
}

enum class LibraryGroupBy(val label: String) {
    ALL("All"),
    LANGUAGE("Language"),
    CATEGORY("Category"),
    WRITER("Writer"),
    YEAR("Year")
}

data class BookFileOption(
    val format: BookFormat,
    val url: String,
    val sizeBytes: Long = 0L,
    val fileName: String = ""
)

data class CatalogBook(
    val id: String,
    val source: BookSource,
    val sourceId: String,
    val title: String,
    val writer: String,
    val language: String,
    val category: String,
    val year: Int?,
    val description: String = "",
    val coverUrl: String? = null,
    val availableFormats: List<BookFileOption> = emptyList(),
    val hintedFormats: List<BookFormat> = emptyList(),
    val downloads: Long = 0L
)

data class BookQueryFilter(
    val query: String = "",
    val language: String = "Hindi",
    val category: String = "",
    val writer: String = "",
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    val format: BookFormat? = null,
    val source: BookSource? = null,
    val sort: SortOption = SortOption.DOWNLOADS,
    val page: Int = 1
)

data class PagedCatalogResult(
    val books: List<CatalogBook>,
    val totalFound: Int,
    val hasMore: Boolean
)
