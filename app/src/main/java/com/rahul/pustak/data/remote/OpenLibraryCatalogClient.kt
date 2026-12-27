package com.rahul.pustak.data.remote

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

class OpenLibraryCatalogClient(
    private val httpClient: OkHttpClient
) {
    suspend fun search(filter: BookQueryFilter, limit: Int = 25): PagedCatalogResult =
        withContext(Dispatchers.IO) {
            if (filter.format == BookFormat.CBZ) {
                return@withContext PagedCatalogResult(emptyList(), 0, false)
            }
            val urlBuilder = "https://openlibrary.org/search.json".toHttpUrl().newBuilder()
                .addQueryParameter("has_fulltext", "true")
                .addQueryParameter("public_scan_b", "true")
                .addQueryParameter("page", filter.page.coerceAtLeast(1).toString())
                .addQueryParameter("limit", limit.toString())
                .addQueryParameter(
                    "fields",
                    "key,title,author_name,language,subject,first_publish_year,ia,cover_i,edition_count,public_scan_b"
                )

            val queryParts = mutableListOf<String>()
            filter.query.trim().takeIf { it.isNotEmpty() }?.let { queryParts.add(it) }
            if (filter.yearFrom != null || filter.yearTo != null) {
                val start = filter.yearFrom?.toString() ?: "*"
                val end = filter.yearTo?.toString() ?: "*"
                queryParts.add("first_publish_year:[$start TO $end]")
            }
            mapLanguageCode(filter.language)?.let { code ->
                urlBuilder.addQueryParameter("language", code)
            }
            filter.category.trim().takeIf { it.isNotEmpty() && !it.equals("All", ignoreCase = true) }?.let {
                urlBuilder.addQueryParameter("subject", it)
            }
            filter.writer.trim().takeIf { it.isNotEmpty() }?.let {
                urlBuilder.addQueryParameter("author", it)
            }

            val q = if (queryParts.isEmpty()) "*" else queryParts.joinToString(" ")
            urlBuilder.addQueryParameter("q", q)

            val sortValue = when (filter.sort) {
                SortOption.YEAR_DESC -> "new"
                SortOption.YEAR_ASC -> "old"
                SortOption.TITLE_ASC -> "title"
                else -> null
            }
            sortValue?.let { urlBuilder.addQueryParameter("sort", it) }

            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", "PustakAndroidReader/1.0")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Open Library error: HTTP ${response.code}")
                }
                val body = response.body?.string().orEmpty()
                parseResponse(body, filter, limit)
            }
        }

    companion object {
        private val LANG_TO_ISO3 = mapOf(
            "hindi" to "hin",
            "english" to "eng",
            "sanskrit" to "san",
            "urdu" to "urd",
            "marathi" to "mar",
            "bengali" to "ben",
            "tamil" to "tam",
            "telugu" to "tel",
            "gujarati" to "guj",
            "punjabi" to "pan"
        )

        private val ISO3_TO_NAME = LANG_TO_ISO3.entries.associate { (k, v) ->
            v to k.replaceFirstChar { it.uppercase() }
        }

        fun mapLanguageCode(language: String): String? {
            val trimmed = language.trim().lowercase()
            if (trimmed.isEmpty() || trimmed == "all") return null
            if (trimmed.length == 3) return trimmed
            return LANG_TO_ISO3[trimmed]
        }

        fun parseResponse(json: String, filter: BookQueryFilter, limit: Int): PagedCatalogResult {
            val root = JSONObject(json)
            val numFound = root.optInt("numFound", 0)
            val docs = root.optJSONArray("docs") ?: JSONArray()

            val books = mutableListOf<CatalogBook>()
            for (i in 0 until docs.length()) {
                val doc = docs.optJSONObject(i) ?: continue
                if (!doc.optBoolean("public_scan_b", false)) continue

                val iaList = doc.optJSONArray("ia") ?: continue
                val iaId = (0 until iaList.length())
                    .mapNotNull { iaList.optString(it)?.trim() }
                    .firstOrNull { it.isNotEmpty() } ?: continue

                val year = if (!doc.isNull("first_publish_year")) doc.optInt("first_publish_year") else null

                val title = doc.optString("title").trim().ifEmpty { iaId }
                val authorsArr = doc.optJSONArray("author_name") ?: JSONArray()
                val writers = (0 until authorsArr.length())
                    .mapNotNull { authorsArr.optString(it)?.trim() }
                    .filter { it.isNotEmpty() }
                val writer = writers.joinToString(", ").ifBlank { "Unknown Writer" }

                val langsArr = doc.optJSONArray("language") ?: JSONArray()
                val rawLang = langsArr.optString(0).trim().lowercase()
                val language = ISO3_TO_NAME[rawLang]
                    ?: filter.language.takeIf { it.isNotBlank() && !it.equals("All", true) }
                    ?: rawLang.uppercase().ifBlank { "Unknown" }

                val subjArr = doc.optJSONArray("subject") ?: JSONArray()
                val subjects = (0 until subjArr.length())
                    .mapNotNull { subjArr.optString(it)?.trim() }
                    .filter { it.isNotEmpty() }
                val category = subjects.take(2).joinToString(" • ").ifBlank { "General" }

                val coverId = doc.optLong("cover_i", -1L)
                val coverUrl = if (coverId > 0) {
                    "https://covers.openlibrary.org/b/id/$coverId-M.jpg"
                } else {
                    "https://archive.org/services/img/$iaId"
                }

                books.add(
                    CatalogBook(
                        id = "openlib:$iaId",
                        source = BookSource.OPEN_LIBRARY,
                        sourceId = iaId,
                        title = title,
                        writer = writer,
                        language = language,
                        category = category,
                        year = year,
                        coverUrl = coverUrl,
                        hintedFormats = listOf(BookFormat.EPUB, BookFormat.PDF),
                        downloads = 0L
                    )
                )
            }

            val hasMore = (filter.page * limit) < numFound
            return PagedCatalogResult(books = books, totalFound = numFound, hasMore = hasMore)
        }
    }
}
