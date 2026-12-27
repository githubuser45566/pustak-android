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

class GutendexCatalogClient(
    private val httpClient: OkHttpClient
) {
    suspend fun search(filter: BookQueryFilter): PagedCatalogResult =
        withContext(Dispatchers.IO) {
            if (filter.format != null && filter.format != BookFormat.EPUB) {
                return@withContext PagedCatalogResult(emptyList(), 0, false)
            }

            val urlBuilder = "https://gutendex.com/books".toHttpUrl().newBuilder()
                .addQueryParameter("mime_type", "application/epub+zip")
                .addQueryParameter("page", filter.page.coerceAtLeast(1).toString())

            val combinedSearch = listOf(filter.query.trim(), filter.writer.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" ")
            if (combinedSearch.isNotEmpty()) {
                urlBuilder.addQueryParameter("search", combinedSearch)
            }

            mapLanguageCode(filter.language)?.let { code ->
                urlBuilder.addQueryParameter("languages", code)
            }

            val category = filter.category.trim()
            if (category.isNotEmpty() && !category.equals("All", ignoreCase = true)) {
                urlBuilder.addQueryParameter("topic", category)
            }

            filter.yearFrom?.let { urlBuilder.addQueryParameter("author_year_start", it.toString()) }
            filter.yearTo?.let { urlBuilder.addQueryParameter("author_year_end", it.toString()) }

            val sortParam = when (filter.sort) {
                SortOption.DOWNLOADS -> "popular"
                SortOption.YEAR_ASC -> "ascending"
                SortOption.YEAR_DESC -> "descending"
                else -> "popular"
            }
            urlBuilder.addQueryParameter("sort", sortParam)

            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", "PustakAndroidReader/1.0")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Gutendex error: HTTP ${response.code}")
                }
                val body = response.body?.string().orEmpty()
                parseResponse(body)
            }
        }

    companion object {
        private val LANG_TO_ISO2 = mapOf(
            "hindi" to "hi",
            "english" to "en",
            "sanskrit" to "sa",
            "urdu" to "ur",
            "bengali" to "bn",
            "tamil" to "ta",
            "french" to "fr",
            "german" to "de",
            "spanish" to "es"
        )

        private val ISO2_TO_NAME = LANG_TO_ISO2.entries.associate { (k, v) ->
            v to k.replaceFirstChar { it.uppercase() }
        }

        fun mapLanguageCode(language: String): String? {
            val trimmed = language.trim().lowercase()
            if (trimmed.isEmpty() || trimmed == "all") return null
            if (trimmed.length == 2) return trimmed
            return LANG_TO_ISO2[trimmed]
        }

        fun parseResponse(json: String): PagedCatalogResult {
            val root = JSONObject(json)
            val count = root.optInt("count", 0)
            val hasMore = !root.isNull("next") && root.optString("next").isNotBlank()
            val results = root.optJSONArray("results") ?: JSONArray()

            val books = ArrayList<CatalogBook>(results.length())
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val id = item.optInt("id", -1)
                if (id <= 0) continue

                val title = item.optString("title").trim().ifEmpty { "Book #$id" }
                val authorsArr = item.optJSONArray("authors") ?: JSONArray()
                val writers = mutableListOf<String>()
                val authorLifespans = mutableListOf<String>()
                for (a in 0 until authorsArr.length()) {
                    val authorObj = authorsArr.optJSONObject(a) ?: continue
                    val name = authorObj.optString("name").trim()
                    if (name.isNotEmpty()) {
                        writers.add(name)
                        val birth = if (!authorObj.isNull("birth_year")) authorObj.optInt("birth_year") else null
                        val death = if (!authorObj.isNull("death_year")) authorObj.optInt("death_year") else null
                        if (birth != null || death != null) {
                            authorLifespans.add("$name (${birth ?: "?"}–${death ?: "?"})")
                        }
                    }
                }
                val writer = writers.joinToString("; ").ifBlank { "Unknown Writer" }
                val authorMetaNote = if (authorLifespans.isNotEmpty()) {
                    "Author dates: ${authorLifespans.joinToString(", ")}"
                } else {
                    ""
                }

                val langsArr = item.optJSONArray("languages") ?: JSONArray()
                val rawLang = langsArr.optString(0).trim()
                val langName = ISO2_TO_NAME[rawLang.lowercase()] ?: rawLang.uppercase().ifBlank { "Unknown" }

                val subjects = mutableListOf<String>()
                val subjArr = item.optJSONArray("subjects") ?: JSONArray()
                for (s in 0 until subjArr.length()) {
                    subjArr.optString(s)?.trim()?.takeIf { it.isNotEmpty() }?.let { subjects.add(it) }
                }
                val category = subjects.take(2).joinToString(" • ").ifBlank { "Literature" }

                val formatsObj = item.optJSONObject("formats") ?: JSONObject()
                val epubUrl = formatsObj.optString("application/epub+zip").trim()
                    .ifEmpty { formatsObj.optString("application/octet-stream").trim() }
                if (epubUrl.isEmpty()) continue

                val coverUrl = formatsObj.optString("image/jpeg").trim().ifEmpty { null }
                val downloads = item.optLong("download_count", 0L)

                books.add(
                    CatalogBook(
                        id = "gutendex:$id",
                        source = BookSource.GUTENDEX,
                        sourceId = id.toString(),
                        title = title,
                        writer = writer,
                        language = langName,
                        category = category,
                        year = null,
                        description = authorMetaNote,
                        coverUrl = coverUrl,
                        availableFormats = listOf(
                            BookFileOption(
                                format = BookFormat.EPUB,
                                url = epubUrl,
                                fileName = "gutenberg_$id.epub"
                            )
                        ),
                        hintedFormats = listOf(BookFormat.EPUB),
                        downloads = downloads
                    )
                )
            }

            return PagedCatalogResult(books = books, totalFound = count, hasMore = hasMore)
        }
    }
}
