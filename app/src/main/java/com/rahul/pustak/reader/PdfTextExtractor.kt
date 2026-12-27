package com.rahul.pustak.reader

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.rahul.pustak.data.local.OcrCacheDao
import com.rahul.pustak.data.local.OcrPageCacheEntity
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ExtractedPageText(
    val text: String,
    val usedOcr: Boolean,
    val fromCache: Boolean = false
)

class PdfTextSession(private val pdfFile: File) : Closeable {
    private val lock = Any()
    private var cachedDoc: PDDocument? = null
    val fileFingerprint: String
        get() = "${pdfFile.length()}:${pdfFile.lastModified()}"

    fun extractEmbeddedPageText(pageIndexZeroBased: Int): String {
        synchronized(lock) {
            val doc = cachedDoc ?: PDDocument.load(pdfFile).also { cachedDoc = it }
            if (pageIndexZeroBased !in 0 until doc.numberOfPages) return ""
            return PDFTextStripper().apply {
                startPage = pageIndexZeroBased + 1
                endPage = pageIndexZeroBased + 1
                sortByPosition = true
            }.getText(doc).trim()
        }
    }

    override fun close() {
        synchronized(lock) {
            runCatching { cachedDoc?.close() }
            cachedDoc = null
        }
    }
}

object PdfTextExtractor {
    suspend fun extractPageText(
        session: PdfTextSession,
        pageIndexZeroBased: Int,
        preferHindi: Boolean,
        bookId: String? = null,
        ocrCacheDao: OcrCacheDao? = null,
        forceRefresh: Boolean = false,
        renderBitmapForOcr: suspend () -> Bitmap?
    ): ExtractedPageText = withContext(Dispatchers.IO) {
        val mode = if (preferHindi) "HINDI" else "GENERAL"
        val fingerprint = session.fileFingerprint

        if (!forceRefresh && bookId != null && ocrCacheDao != null) {
            val cached = try {
                ocrCacheDao.getPage(bookId, pageIndexZeroBased, mode, fingerprint)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (cached != null && cached.text.isNotBlank()) {
                return@withContext ExtractedPageText(
                    text = cached.text,
                    usedOcr = cached.usedOcr,
                    fromCache = true
                )
            }
        }

        val embeddedText = try {
            session.extractEmbeddedPageText(pageIndexZeroBased)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        }

        val needsOcr = shouldFallbackToOcr(embeddedText, preferHindi)
        val result = if (!needsOcr) {
            ExtractedPageText(
                text = HindiTextNormalizer.normalizeForTts(embeddedText),
                usedOcr = false
            )
        } else {
            val bitmap = renderBitmapForOcr()
            if (bitmap == null) {
                ExtractedPageText(
                    text = HindiTextNormalizer.normalizeForTts(embeddedText),
                    usedOcr = false
                )
            } else {
                val ocrText = try {
                    recognizeDevanagariBitmap(bitmap).trim()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
                if (ocrText.isNotEmpty()) {
                    ExtractedPageText(
                        text = HindiTextNormalizer.normalizeForTts(ocrText),
                        usedOcr = true
                    )
                } else {
                    ExtractedPageText(
                        text = HindiTextNormalizer.normalizeForTts(embeddedText),
                        usedOcr = false
                    )
                }
            }
        }

        if (bookId != null && ocrCacheDao != null && result.text.isNotBlank()) {
            try {
                ocrCacheDao.upsert(
                    OcrPageCacheEntity(
                        bookId = bookId,
                        pageIndex = pageIndexZeroBased,
                        mode = mode,
                        fileFingerprint = fingerprint,
                        text = result.text,
                        usedOcr = result.usedOcr
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }

        result
    }

    fun shouldFallbackToOcr(embeddedText: String, preferHindi: Boolean): Boolean {
        val trimmed = embeddedText.trim()
        if (trimmed.length < 15) return true
        if (preferHindi) {
            val hasDevanagari = trimmed.any { it in '\u0900'..'\u097F' }
            if (!hasDevanagari) return true
        }
        return false
    }

    private suspend fun recognizeDevanagariBitmap(bitmap: Bitmap): String =
        suspendCancellableCoroutine { cont ->
            val recognizer = TextRecognition.getClient(
                DevanagariTextRecognizerOptions.Builder().build()
            )
            val closed = AtomicBoolean(false)
            fun closeOnce() {
                if (closed.compareAndSet(false, true)) {
                    runCatching { recognizer.close() }
                }
            }

            cont.invokeOnCancellation { closeOnce() }

            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    closeOnce()
                    if (cont.isActive) cont.resume(visionText.text)
                }
                .addOnFailureListener { err ->
                    closeOnce()
                    if (cont.isActive) cont.resumeWithException(err)
                }
                .addOnCompleteListener {
                    // Recycle only after ML Kit completes so an in-flight task never reads a recycled bitmap
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
        }
}
