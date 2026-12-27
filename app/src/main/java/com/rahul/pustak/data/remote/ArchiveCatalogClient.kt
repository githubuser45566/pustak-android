package com.rahul.pustak.data.remote

import com.rahul.pustak.data.model.BookFileOption
import com.rahul.pustak.data.model.BookFormat
import com.rahul.pustak.data.model.BookQueryFilter
import com.rahul.pustak.data.model.BookSource
import com.rahul.pustak.data.model.CatalogBook
import com.rahul.pustak.data.model.PagedCatalogResult
import com.rahul.pustak.data.model.SortOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

class ArchiveCatalogClient(
    private val httpClient: OkHttpClient
) {
    suspend fun search(filter: BookQueryFilter, rows: Int = 30): PagedCatalogResult =
        withContext(Dispatchers.IO) {
            val luceneQuery = buildLuceneQuery(filter)
            val sortField = when (filter.sort) {
                SortOption.DOWNLOADS -> "downloads desc"
                SortOption.YEAR_DESC -> "date desc"
                SortOption.YEAR_ASC -> "date asc"
                SortOption.TITLE_ASC -> "titleSorter asc"
                SortOption.WRITER_ASC -> "creatorSorter asc"
            }

            val urlBuilder = "https://archive.org/advancedsearch.php".toHttpUrl().newBuilder()
                .addQueryParameter("q", luceneQuery)
                .addQueryParameter("rows", rows.toString())
                .addQueryParameter("page", filter.page.coerceAtLeast(1).toString())
                .addQueryParameter("output", "json")
                .addQueryParameter("sort[]", sortField)

            listOf(
                "identifier",
                "title",
                "creator",
                "language",
                "subject",
                "year",
                "date",
                "downloads",
                "description",
                "format"
            ).forEach { field ->
                urlBuilder.addQueryParameter("fl[]", field)
            }

            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", "PustakAndroidReader/1.0")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Internet Archive error: HTTP ${response.code}")
                }
                val body = response.body?.string().orEmpty()
                parseSearchResponse(body, filter.page, rows)
            }
        }

    suspend fun fetchBookFiles(identifier: String): List<BookFileOption> =
        withContext(Dispatchers.IO) {
            val url = "https://archive.org/metadata/$identifier/files"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "PustakAndroidReader/1.0")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Archive metadata error: HTTP ${response.code}")
                }
                val body = response.body?.string().orEmpty()
                parseMetadataFiles(identifier, body)
            }
        }

    companion object {
        private val LANGUAGE_ALIASES = mapOf(
            "hindi" to "(Hindi OR hin OR \"Hindi language\")",
            "english" to "(English OR eng)",
            "sanskrit" to "(Sanskrit OR san)",
            "urdu" to "(Urdu OR urd)",
            "marathi" to "(Marathi OR mar)",
            "bengali" to "(Bengali OR ben)",
            "tamil" to "(Tamil OR tam)",
            "telugu" to "(Telugu OR tel)",
            "gujarati" to "(Gujarati OR guj)",
            "punjabi" to "(Punjabi OR pan)",
            "kannada" to "(Kannada OR kan)",
            "malayalam" to "(Malayalam OR mal)"
        )

        fun buildLuceneQuery(filter: BookQueryFilter): String {
            val clauses = mutableListOf(
                "mediatype:(texts)",
                "-collection:(inlibrary)",
                "-collection:(printdisabled)"
            )

            val formatClause = when (filter.format) {
                BookFormat.EPUB -> "format:(\"EPUB\")"
                BookFormat.PDF -> "format:(\"Text PDF\" OR \"PDF\" OR \"Image Container PDF\")"
                BookFormat.CBZ -> "format:(\"Comic Book ZIP\" OR \"CBZ\")"
                null -> "format:(\"EPUB\" OR \"Text PDF\" OR \"PDF\" OR \"Comic Book ZIP\" OR \"CBZ\")"
            }
            clauses.add(formatClause)

            val lang = filter.language.trim()
            if (lang.isNotEmpty() && !lang.equals("All", ignoreCase = true)) {
                val mapped = LANGUAGE_ALIASES[lang.lowercase()] ?: "\"${escapeQuery(lang)}\""
                clauses.add("language:$mapped")
            }

            val category = filter.category.trim()
            if (category.isNotEmpty() && !category.equals("All", ignoreCase = true)) {
                clauses.add("subject:(\"${escapeQuery(category)}\")")
            }

            val writer = filter.writer.trim()
            if (writer.isNotEmpty()) {
                clauses.add("creator:(\"${escapeQuery(writer)}\")")
            }

            if (filter.yearFrom != null || filter.yearTo != null) {
                val start = filter.yearFrom?.toString() ?: "*"
                val end = filter.yearTo?.toString() ?: "*"
                clauses.add("year:[$start TO $end]")
            }

            val q = filter.query.trim()
            if (q.isNotEmpty()) {
                clauses.add("(${escapeQuery(q)})")
            }

            return clauses.joinToString(" AND ")
        }

        fun parseSearchResponse(json: String, currentPage: Int, rows: Int): PagedCatalogResult {
            val root = JSONObject(json)
            val resp = root.optJSONObject("response") ?: return PagedCatalogResult(emptyList(), 0, false)
            val numFound = resp.optInt("numFound", 0)
            val docs = resp.optJSONArray("docs") ?: JSONArray()

            val books = ArrayList<CatalogBook>(docs.length())
            for (i in 0 until docs.length()) {
                val doc = docs.optJSONObject(i) ?: continue
                val id = doc.optString("identifier").trim()
                if (id.isEmpty()) continue

                val title = extractList(doc, "title").firstOrNull()?.takeIf { it.isNotBlank() } ?: id
                val writers = extractList(doc, "creator")
                val writer = if (writers.isEmpty()) "Unknown Writer" else writers.joinToString(", ")
                val language = extractList(doc, "language").firstOrNull() ?: "Unknown"
                val subjects = extractList(doc, "subject")
                val category = subjects.take(2).joinToString(" • ").ifBlank { "General" }
                val year = parseYear(doc.opt("year"), doc.opt("date"))
                val downloads = doc.optLong("downloads", 0L)
                val description = extractList(doc, "description").firstOrNull().orEmpty()
                val rawFormats = extractList(doc, "format")
                val hinted = detectHintedFormats(rawFormats)

                books.add(
                    CatalogBook(
                        id = "archive:$id",
                        source = BookSource.ARCHIVE,
                        sourceId = id,
                        title = title,
                        writer = writer,
                        language = normalizeLanguageName(language),
                        category = category,
                        year = year,
                        description = description,
                        coverUrl = "https://archive.org/services/img/$id",
                        hintedFormats = hinted,
                        downloads = downloads
                    )
                )
            }

            val hasMore = (currentPage * rows) < numFound
            return PagedCatalogResult(books = books, totalFound = numFound, hasMore = hasMore)
        }

        fun parseMetadataFiles(identifier: String, json: String): List<BookFileOption> {
            val root = JSONObject(json)
            val result = root.optJSONArray("result") ?: return emptyList()

            val epubs = mutableListOf<BookFileOption>()
            val pdfs = mutableListOf<Pair<Int, BookFileOption>>()
            val cbzs = mutableListOf<BookFileOption>()

            for (i in 0 until result.length()) {
                val entry = result.optJSONObject(i) ?: continue
                if (entry.optString("private").equals("true", ignoreCase = true)) continue

                val name = entry.optString("name").trim()
                if (name.isEmpty()) continue
                val lower = name.lowercase()
                if (lower.contains("_encrypted.") || lower.endsWith(".lcpdf")) continue

                val formatStr = entry.optString("format").trim()
                val size = entry.optString("size").toLongOrNull() ?: entry.optLong("size", 0L)
                val encodedPath = name.split("/").joinToString("/") { segment ->
                    URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
                }
                val downloadUrl = "https://archive.org/download/$identifier/$encodedPath"

                when {
                    lower.endsWith(".epub") || formatStr.equals("EPUB", ignoreCase = true) -> {
                        epubs.add(BookFileOption(BookFormat.EPUB, downloadUrl, size, name))
                    }
                    lower.endsWith(".cbz") || formatStr.equals("Comic Book ZIP", ignoreCase = true) -> {
                        cbzs.add(BookFileOption(BookFormat.CBZ, downloadUrl, size, name))
                    }
                    lower.endsWith(".pdf") -> {
                        val priority = when {
                            formatStr.equals("Text PDF", ignoreCase = true) -> 0
                            formatStr.equals("PDF", ignoreCase = true) -> 1
                            !lower.endsWith("_bw.pdf") -> 2
                            else -> 3
                        }
                        pdfs.add(priority to BookFileOption(BookFormat.PDF, downloadUrl, size, name))
                    }
                }
            }

            val selected = mutableListOf<BookFileOption>()
            selected.addAll(epubs)
            selected.addAll(pdfs.sortedBy { it.first }.map { it.second })
            selected.addAll(cbzs)
            return selected
        }

        private fun detectHintedFormats(rawFormats: List<String>): List<BookFormat> {
            val found = linkedSetOf<BookFormat>()
            for (fmt in rawFormats) {
                when {
                    fmt.contains("EPUB", ignoreCase = true) -> found.add(BookFormat.EPUB)
                    fmt.contains("Comic Book ZIP", ignoreCase = true) ||
                        fmt.equals("CBZ", ignoreCase = true) -> found.add(BookFormat.CBZ)
                    fmt.contains("PDF", ignoreCase = true) -> found.add(BookFormat.PDF)
                }
            }
            return found.toList()
        }

        private fun extractList(obj: JSONObject, key: String): List<String> {
            val raw = obj.opt(key) ?: return emptyList()
            return when (raw) {
                is JSONArray -> (0 until raw.length())
                    .mapNotNull { raw.optString(it)?.trim() }
                    .filter { it.isNotEmpty() }
                is String -> listOf(raw.trim()).filter { it.isNotEmpty() }
                else -> listOf(raw.toString().trim()).filter { it.isNotEmpty() }
            }
        }

        private fun parseYear(yearObj: Any?, dateObj: Any?): Int? {
            val regex = Regex("""\b(1[0-9]{3}|20[0-9]{2})\b""")
            yearObj?.toString()?.let { raw ->
                regex.find(raw)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
            }
            dateObj?.toString()?.let { raw ->
                regex.find(raw)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
            }
            return null
        }

        private fun normalizeLanguageName(raw: String): String {
            return when (raw.lowercase()) {
                "hin", "hindi" -> "Hindi"
                "eng", "english" -> "English"
                "san", "sanskrit" -> "Sanskrit"
                "urd", "urdu" -> "Urdu"
                "mar", "marathi" -> "Marathi"
                "ben", "bengali" -> "Bengali"
                "tam", "tamil" -> "Tamil"
                "tel", "telugu" -> "Telugu"
                "guj", "gujarati" -> "Gujarati"
                "pan", "punjabi" -> "Punjabi"
                else -> raw.replaceFirstChar { it.uppercase() }
            }
        }

        private fun escapeQuery(value: String): String {
            return value.replace("\"", "").trim()
        }
    }
}
