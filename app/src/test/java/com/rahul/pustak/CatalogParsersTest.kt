package com.rahul.pustak

import com.rahul.pustak.data.model.BookFormat
import com.rahul.pustak.data.model.BookQueryFilter
import com.rahul.pustak.data.model.SortOption
import com.rahul.pustak.data.remote.ArchiveCatalogClient
import com.rahul.pustak.data.remote.GutendexCatalogClient
import com.rahul.pustak.data.remote.OpenLibraryCatalogClient
import com.rahul.pustak.reader.EpubParser
import com.rahul.pustak.reader.HindiTextNormalizer
import com.rahul.pustak.reader.NaturalStringComparator
import com.rahul.pustak.reader.PdfTextExtractor
import com.rahul.pustak.reader.TtsController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CatalogParsersTest {
    @Test
    fun archiveLuceneQueryExcludesBorrowOnlyAndAppliesFacets() {
        val query = ArchiveCatalogClient.buildLuceneQuery(
            BookQueryFilter(
                query = "Godaan",
                language = "Hindi",
                category = "Fiction",
                writer = "Premchand",
                yearFrom = 1930,
                yearTo = 1950,
                format = BookFormat.EPUB
            )
        )
        assertTrue(query.contains("-collection:(inlibrary)"))
        assertTrue(query.contains("-collection:(printdisabled)"))
        assertTrue(query.contains("language:(Hindi OR hin"))
        assertTrue(query.contains("subject:(\"Fiction\")"))
        assertTrue(query.contains("creator:(\"Premchand\")"))
        assertTrue(query.contains("year:[1930 TO 1950]"))
        assertTrue(query.contains("format:(\"EPUB\")"))
        assertTrue(query.contains("(Godaan)"))
    }

    @Test
    fun archiveSearchResponseHandlesArraysAndStrings() {
        val json = """
            {
              "response": {
                "numFound": 42,
                "docs": [
                  {
                    "identifier": "in.ernet.dli.2015.12345",
                    "title": "Godaan",
                    "creator": ["Munshi Premchand"],
                    "language": "hin",
                    "subject": ["Hindi Fiction", "Classic"],
                    "year": "1936",
                    "downloads": 5000,
                    "format": ["Text PDF", "EPUB"]
                  }
                ]
              }
            }
        """.trimIndent()

        val result = ArchiveCatalogClient.parseSearchResponse(json, currentPage = 1, rows = 30)
        assertEquals(42, result.totalFound)
        assertTrue(result.hasMore)
        assertEquals(1, result.books.size)
        val book = result.books.first()
        assertEquals("Godaan", book.title)
        assertEquals("Munshi Premchand", book.writer)
        assertEquals("Hindi", book.language)
        assertEquals(1936, book.year)
        assertTrue(book.hintedFormats.contains(BookFormat.EPUB))
        assertTrue(book.hintedFormats.contains(BookFormat.PDF))
    }

    @Test
    fun archiveMetadataFiltersPrivateAndSelectsBestFormats() {
        val json = """
            {
              "result": [
                {"name": "secret_encrypted.pdf", "format": "PDF", "private": "true", "size": "100"},
                {"name": "book_bw.pdf", "format": "Image Container PDF", "size": "5000"},
                {"name": "book text.pdf", "format": "Text PDF", "size": "2000"},
                {"name": "book.epub", "format": "EPUB", "size": "1200"},
                {"name": "comic.cbz", "format": "Comic Book ZIP", "size": "9000"}
              ]
            }
        """.trimIndent()

        val files = ArchiveCatalogClient.parseMetadataFiles("myitem", json)
        assertEquals(4, files.size)
        assertEquals("https://archive.org/download/myitem/book.epub", files[0].url)
        assertEquals("https://archive.org/download/myitem/book%20text.pdf", files[1].url)
        assertEquals("https://archive.org/download/myitem/book_bw.pdf", files[2].url)
        assertEquals("https://archive.org/download/myitem/comic.cbz", files[3].url)
    }

    @Test
    fun gutendexResponseParsesFreeEpub() {
        val json = """
            {
              "count": 1,
              "next": null,
              "results": [
                {
                  "id": 99,
                  "title": "Sample Hindi Story",
                  "authors": [{"name": "Premchand", "birth_year": 1880, "death_year": 1936}],
                  "languages": ["hi"],
                  "subjects": ["Short stories"],
                  "download_count": 321,
                  "formats": {
                    "application/epub+zip": "https://www.gutenberg.org/ebooks/99.epub.images",
                    "image/jpeg": "https://www.gutenberg.org/cache/epub/99/pg99.cover.medium.jpg"
                  }
                }
              ]
            }
        """.trimIndent()

        val result = GutendexCatalogClient.parseResponse(json)
        assertFalse(result.hasMore)
        assertEquals(1, result.books.size)
        assertEquals("Hindi", result.books.first().language)
        assertNull(result.books.first().year)
        assertTrue(result.books.first().description.contains("1880"))
        assertEquals(BookFormat.EPUB, result.books.first().availableFormats.first().format)
    }

    @Test
    fun openLibrarySkipsNonPublicScanItems() {
        val json = """
            {
              "numFound": 2,
              "docs": [
                {"title": "Locked Book", "ia": ["locked1"], "public_scan_b": false},
                {"title": "Free Book", "author_name": ["Dinkar"], "language": ["hin"], "first_publish_year": 1952, "ia": ["free1"], "public_scan_b": true}
              ]
            }
        """.trimIndent()

        val result = OpenLibraryCatalogClient.parseResponse(json, BookQueryFilter(language = "Hindi"), limit = 25)
        assertEquals(1, result.books.size)
        assertEquals("Free Book", result.books.first().title)
        assertEquals("Dinkar", result.books.first().writer)
    }

    @Test
    fun naturalStringComparatorSortsComicPagesNumerically() {
        val pages = listOf("page_10.jpg", "page_2.jpg", "page_1.jpg", "cover.jpg")
        val sorted = pages.sortedWith(NaturalStringComparator)
        assertEquals(listOf("cover.jpg", "page_1.jpg", "page_2.jpg", "page_10.jpg"), sorted)
    }

    @Test
    fun epubContainerParserExtractsOpfPath() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
        """.trimIndent()

        val path = EpubParser.parseContainerXml(ByteArrayInputStream(xml.toByteArray()))
        assertEquals("OEBPS/content.opf", path)
    }

    @Test
    fun ttsChunkSplitterHandlesHindiDandaAndLongText() {
        val text = "प्रेमचंद हिंदी साहित्य के महान कथाकार थे। उनका गोदान प्रसिद्ध उपन्यास है। " +
            "यह किसान जीवन की वास्तविक कहानी कहता है।"
        val chunks = TtsController.splitIntoChunks(text, maxChars = 60)
        assertTrue(chunks.size >= 2)
        assertTrue(TtsController.containsDevanagari(chunks.first()))
        assertTrue(chunks.all { it.length <= 60 })
    }

    @Test
    fun pdfTextExtractorDetectsScannedOrLegacyHindiFonts() {
        assertTrue(PdfTextExtractor.shouldFallbackToOcr("", preferHindi = true))
        assertTrue(PdfTextExtractor.shouldFallbackToOcr("izsepan dh dgkuh fgUnh esa", preferHindi = true))
        assertFalse(PdfTextExtractor.shouldFallbackToOcr("प्रेमचंद की कहानी हिंदी में उपलब्ध है।", preferHindi = true))
        assertFalse(PdfTextExtractor.shouldFallbackToOcr("This is a regular English PDF page.", preferHindi = false))
    }

    @Test
    fun epubHtmlToPlainTextExtractsHindiCleanly() {
        val html = "<html><head><style>body{color:black}</style></head><body><h1>अध्याय १</h1><p>नमस्ते&nbsp;दुनिया।</p></body></html>"
        val plain = EpubParser.extractPlainTextFromHtml(html)
        assertEquals("अध्याय १\nनमस्ते दुनिया।", plain)
    }

    @Test
    fun epubUnpackRejectsPathTraversalEntries() {
        val tmpZip = File.createTempFile("bad_epub", ".epub")
        val targetDir = File(tmpZip.parentFile, "unpack_test_${System.nanoTime()}")
        try {
            ZipOutputStream(tmpZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("../../evil.txt"))
                zos.write("bad".toByteArray())
                zos.closeEntry()
            }
            var threwSecurity = false
            try {
                EpubParser.unpackAndParse(tmpZip, targetDir)
            } catch (_: SecurityException) {
                threwSecurity = true
            }
            assertTrue(threwSecurity)
            assertFalse(targetDir.exists())
        } finally {
            tmpZip.delete()
            targetDir.deleteRecursively()
        }
    }

    @Test
    fun hindiTextNormalizerPreservesAbbreviationsAndJoinsOcrLines() {
        val raw = "डॉ. रामविलास शर्मा ने कहा\nकि यह महा-\nकाव्य है॥"
        val sentences = HindiTextNormalizer.splitSentencesForTts(raw)
        assertEquals(1, sentences.size)
        assertEquals("डॉ. रामविलास शर्मा ने कहा कि यह महाकाव्य है।", sentences.first())
    }

    @Test
    fun epubSafeResolveBlocksTraversalAndExternalSchemes() {
        val root = File("/tmp/pustak_epub_test_root")
        val sub = File(root, "OEBPS")
        assertNull(EpubParser.safeResolveInside(root, sub, "../../etc/passwd"))
        assertNull(EpubParser.safeResolveInside(root, sub, "/etc/passwd"))
        assertNull(EpubParser.safeResolveInside(root, sub, "https://evil.example.com/a.xhtml"))
        assertNull(EpubParser.safeResolveInside(root, sub, "javascript:alert(1)"))
        val ok = EpubParser.safeResolveInside(root, sub, "Text/ch1.xhtml#section2")
        assertEquals(File(sub, "Text/ch1.xhtml").canonicalPath, ok?.canonicalPath)
    }

    @Test
    fun epubPercentDecodePreservesLiteralPlus() {
        val root = File("/tmp/pustak_epub_plus_root")
        val sub = File(root, "OEBPS")
        assertEquals("part+1 chapter 2.xhtml", EpubParser.percentDecode("part+1%20chapter%202.xhtml"))
        val resolved = EpubParser.safeResolveInside(root, sub, "Text/part+1%20intro.xhtml")
        assertEquals(File(sub, "Text/part+1 intro.xhtml").canonicalPath, resolved?.canonicalPath)
    }

    @Test
    fun gutendexUrlAvoidsAuthorDatesAndIdSortsForPublicationYearFilters() {
        val url = GutendexCatalogClient.buildSearchUrl(
            BookQueryFilter(
                language = "Hindi",
                yearFrom = 1920,
                yearTo = 1950,
                sort = SortOption.YEAR_DESC
            )
        )
        assertFalse(url.contains("author_year_start"))
        assertFalse(url.contains("author_year_end"))
        assertTrue(url.contains("sort=popular"))
    }
}
