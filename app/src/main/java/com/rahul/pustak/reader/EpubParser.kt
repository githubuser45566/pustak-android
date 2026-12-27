package com.rahul.pustak.reader

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

data class EpubChapter(
    val index: Int,
    val title: String,
    val href: String,
    val file: File
)

data class EpubMetadata(
    val title: String?,
    val writer: String?,
    val language: String?
)

data class UnpackedEpub(
    val metadata: EpubMetadata,
    val chapters: List<EpubChapter>
)

object EpubParser {
    const val MAX_ZIP_ENTRIES = 5000
    const val MAX_ENTRY_BYTES = 50L * 1024 * 1024
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 300L * 1024 * 1024

    fun unpackAndParse(epubFile: File, targetDir: File): UnpackedEpub {
        val marker = File(targetDir, ".unpacked_ok")
        if (!marker.exists()) {
            targetDir.deleteRecursively()
            targetDir.mkdirs()
            val canonicalTarget = targetDir.canonicalPath + File.separator
            try {
                ZipFile(epubFile).use { zip ->
                    val entries = zip.entries()
                    var entryCount = 0
                    var totalBytes = 0L
                    val buffer = ByteArray(16 * 1024)
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        entryCount++
                        if (entryCount > MAX_ZIP_ENTRIES) {
                            throw IllegalStateException("EPUB exceeds maximum entry limit ($MAX_ZIP_ENTRIES)")
                        }
                        if (entry.isDirectory) continue
                        val outFile = File(targetDir, entry.name)
                        if (!outFile.canonicalPath.startsWith(canonicalTarget)) {
                            throw SecurityException("Invalid zip entry path: ${entry.name}")
                        }
                        outFile.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { input ->
                            outFile.outputStream().use { output ->
                                var entryBytes = 0L
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    entryBytes += read
                                    totalBytes += read
                                    if (entryBytes > MAX_ENTRY_BYTES) {
                                        throw IllegalStateException("EPUB entry too large: ${entry.name}")
                                    }
                                    if (totalBytes > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                                        throw IllegalStateException("EPUB exceeds maximum unpacked size limit")
                                    }
                                    output.write(buffer, 0, read)
                                }
                            }
                        }
                    }
                }
                marker.writeText("1")
            } catch (t: Throwable) {
                targetDir.deleteRecursively()
                throw t
            }
        }

        val opfRelativePath = readOpfPath(File(targetDir, "META-INF/container.xml"))
            ?: findFallbackOpf(targetDir)
            ?: throw IllegalStateException("Invalid EPUB: missing OPF package file")

        val opfFile = File(targetDir, opfRelativePath)
        val opfDir = opfFile.parentFile ?: targetDir
        return parseOpf(opfFile, opfDir)
    }

    fun readMetadataOnly(epubFile: File): EpubMetadata {
        return ZipFile(epubFile).use { zip ->
            val containerEntry = zip.getEntry("META-INF/container.xml") ?: return EpubMetadata(null, null, null)
            val opfPath = zip.getInputStream(containerEntry).use { parseContainerXml(it) }
                ?: return EpubMetadata(null, null, null)
            val opfEntry = zip.getEntry(opfPath) ?: return EpubMetadata(null, null, null)
            zip.getInputStream(opfEntry).use { parseOpfMetadataStream(it) }
        }
    }

    fun parseContainerXml(input: InputStream): String? {
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(input)
        val rootfiles = doc.getElementsByTagNameNS("*", "rootfile")
        for (i in 0 until rootfiles.length) {
            val el = rootfiles.item(i) as? Element ?: continue
            val fullPath = el.getAttribute("full-path").trim()
            if (fullPath.isNotEmpty()) return fullPath
        }
        val fallback = doc.getElementsByTagName("rootfile")
        for (i in 0 until fallback.length) {
            val el = fallback.item(i) as? Element ?: continue
            val fullPath = el.getAttribute("full-path").trim()
            if (fullPath.isNotEmpty()) return fullPath
        }
        return null
    }

    private fun readOpfPath(containerFile: File): String? {
        if (!containerFile.exists()) return null
        return containerFile.inputStream().use { parseContainerXml(it) }
    }

    private fun findFallbackOpf(root: File): String? {
        val found = root.walkTopDown().firstOrNull { it.isFile && it.extension.equals("opf", true) }
        return found?.relativeTo(root)?.path?.replace(File.separatorChar, '/')
    }

    private fun parseOpfMetadataStream(input: InputStream): EpubMetadata {
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(input)
        val title = firstTextNS(doc, "title")
        val writer = firstTextNS(doc, "creator")
        val lang = firstTextNS(doc, "language")
        return EpubMetadata(title, writer, lang)
    }

    private fun parseOpf(opfFile: File, opfDir: File): UnpackedEpub {
        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(opfFile)

        val metadata = EpubMetadata(
            title = firstTextNS(doc, "title"),
            writer = firstTextNS(doc, "creator"),
            language = firstTextNS(doc, "language")
        )

        val manifest = mutableMapOf<String, String>()
        var ncxHref: String? = null
        val itemNodes = doc.getElementsByTagNameNS("*", "item")
        for (i in 0 until itemNodes.length) {
            val el = itemNodes.item(i) as? Element ?: continue
            val id = el.getAttribute("id")
            val href = el.getAttribute("href")
            val mediaType = el.getAttribute("media-type")
            if (id.isNotEmpty() && href.isNotEmpty()) {
                manifest[id] = href
                if (mediaType.equals("application/x-dtbncx+xml", ignoreCase = true)) {
                    ncxHref = href
                }
            }
        }

        val tocTitles = ncxHref?.let { href ->
            val ncxFile = File(opfDir, java.net.URLDecoder.decode(href, "UTF-8"))
            if (ncxFile.exists()) parseNcxTitles(ncxFile) else emptyMap()
        } ?: emptyMap()

        val spineNodes = doc.getElementsByTagNameNS("*", "itemref")
        val chapters = mutableListOf<EpubChapter>()
        for (i in 0 until spineNodes.length) {
            val el = spineNodes.item(i) as? Element ?: continue
            val idref = el.getAttribute("idref")
            val rawHref = manifest[idref] ?: continue
            val decodedHref = java.net.URLDecoder.decode(rawHref, "UTF-8")
            val file = File(opfDir, decodedHref)
            if (!file.exists()) continue

            val title = tocTitles[decodedHref]
                ?: tocTitles[decodedHref.substringAfterLast('/')]
                ?: "Section ${chapters.size + 1}"

            chapters.add(
                EpubChapter(
                    index = chapters.size,
                    title = title,
                    href = decodedHref,
                    file = file
                )
            )
        }

        return UnpackedEpub(metadata = metadata, chapters = chapters)
    }

    private fun parseNcxTitles(ncxFile: File): Map<String, String> {
        val titles = mutableMapOf<String, String>()
        runCatching {
            val doc = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
            }.newDocumentBuilder().parse(ncxFile)
            val navPoints = doc.getElementsByTagNameNS("*", "navPoint")
            for (i in 0 until navPoints.length) {
                val nav = navPoints.item(i) as? Element ?: continue
                val label = nav.getElementsByTagNameNS("*", "text").item(0)?.textContent?.trim()
                val src = (nav.getElementsByTagNameNS("*", "content").item(0) as? Element)
                    ?.getAttribute("src")
                    ?.substringBefore('#')
                    ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
                if (!label.isNullOrBlank() && !src.isNullOrBlank()) {
                    titles.putIfAbsent(src, label)
                    titles.putIfAbsent(src.substringAfterLast('/'), label)
                }
            }
        }
        return titles
    }

    private fun firstTextNS(doc: org.w3c.dom.Document, localName: String): String? {
        val nodes = doc.getElementsByTagNameNS("*", localName)
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val text = node.textContent?.trim()
                if (!text.isNullOrEmpty()) return text
            }
        }
        return null
    }

    fun extractPlainText(chapterFile: File): String {
        if (!chapterFile.exists()) return ""
        return extractPlainTextFromHtml(chapterFile.readText(Charsets.UTF_8))
    }

    fun extractPlainTextFromHtml(html: String): String {
        val withoutBlocks = html
            .replace(Regex("(?is)<(script|style|head)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</(p|div|h[1-6]|li|blockquote|tr)>"), "\n")
            .replace(Regex("<[^>]+>"), " ")

        return decodeBasicHtmlEntities(withoutBlocks)
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("[ \\t]*\\n+[ \\t]*"), "\n")
            .trim()
    }

    private fun decodeBasicHtmlEntities(text: String): String {
        val basic = text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
        return Regex("&#(x?[0-9a-fA-F]+);").replace(basic) { match ->
            val raw = match.groupValues[1]
            val code = if (raw.startsWith("x", ignoreCase = true)) {
                raw.substring(1).toIntOrNull(16)
            } else {
                raw.toIntOrNull()
            }
            if (code != null && code in 1..0x10FFFF) {
                String(Character.toChars(code))
            } else {
                ""
            }
        }
    }
}
