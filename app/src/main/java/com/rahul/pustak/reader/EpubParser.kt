package com.rahul.pustak.reader

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory

data class EpubChapter(
    val index: Int,
    val title: String,
    val href: String,
    val relativePath: String,
    val file: File
)

data class EpubMetadata(
    val title: String?,
    val writer: String?,
    val language: String?
)

data class UnpackedEpub(
    val unpackDir: File,
    val metadata: EpubMetadata,
    val chapters: List<EpubChapter>
)

object EpubParser {
    const val MAX_ZIP_ENTRIES = 5000
    const val MAX_ENTRY_BYTES = 50L * 1024 * 1024
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 300L * 1024 * 1024
    private const val MAX_METADATA_XML_BYTES = 2 * 1024 * 1024

    fun unpackAndParse(epubFile: File, targetDir: File): UnpackedEpub {
        val fingerprint = "${epubFile.length()}:${epubFile.lastModified()}"
        val marker = File(targetDir, ".unpacked_ok")
        val alreadyValid = marker.exists() && runCatching { marker.readText().trim() == fingerprint }.getOrDefault(false)

        if (!alreadyValid) {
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
                marker.writeText(fingerprint)
            } catch (t: Throwable) {
                targetDir.deleteRecursively()
                throw t
            }
        }

        val containerFile = safeResolveInside(targetDir, targetDir, "META-INF/container.xml")
        val opfRelativePath = containerFile?.takeIf { it.exists() }?.let { readOpfPath(it) }
            ?: findFallbackOpf(targetDir)
            ?: throw IllegalStateException("Invalid EPUB: missing OPF package file")

        val opfFile = safeResolveInside(targetDir, targetDir, opfRelativePath)
            ?: throw SecurityException("Invalid OPF path: $opfRelativePath")
        if (!opfFile.exists()) {
            throw IllegalStateException("Invalid EPUB: OPF file does not exist")
        }
        val opfDir = opfFile.parentFile ?: targetDir
        return parseOpf(targetDir, opfFile, opfDir)
    }

    fun readMetadataOnly(epubFile: File): EpubMetadata {
        return ZipFile(epubFile).use { zip ->
            val containerEntry = zip.getEntry("META-INF/container.xml") ?: return EpubMetadata(null, null, null)
            val opfPath = zip.getInputStream(containerEntry).use {
                parseContainerXml(boundedStream(it))
            } ?: return EpubMetadata(null, null, null)
            if (opfPath.contains("..") || opfPath.startsWith("/")) return EpubMetadata(null, null, null)
            val opfEntry = zip.getEntry(opfPath) ?: return EpubMetadata(null, null, null)
            zip.getInputStream(opfEntry).use { parseOpfMetadataStream(boundedStream(it)) }
        }
    }

    fun parseContainerXml(input: InputStream): String? {
        val doc = newSecureDocumentBuilder().parse(input)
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

    fun safeResolveInside(unpackRoot: File, baseDir: File, rawHref: String): File? {
        val cleaned = rawHref.substringBefore('#').substringBefore('?').trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("/") || cleaned.startsWith("\\")) return null
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(cleaned)) return null
        val decoded = percentDecode(cleaned) ?: return null
        if (decoded.startsWith("/") || decoded.startsWith("\\")) return null
        val candidate = File(baseDir, decoded)
        val rootCanonical = unpackRoot.canonicalPath + File.separator
        val candidateCanonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
        return if (candidateCanonical.startsWith(rootCanonical)) candidate else null
    }

    fun percentDecode(value: String): String? {
        if (!value.contains('%')) return value
        val out = ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '%') {
                if (i + 2 >= value.length) return null
                val hi = Character.digit(value[i + 1], 16)
                val lo = Character.digit(value[i + 2], 16)
                if (hi == -1 || lo == -1) return null
                out.write((hi shl 4) or lo)
                i += 3
            } else {
                val utf8 = ch.toString().toByteArray(Charsets.UTF_8)
                out.write(utf8)
                i++
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun newSecureDocumentBuilder(): DocumentBuilder {
        return DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isXIncludeAware = false
            isExpandEntityReferences = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }.newDocumentBuilder()
    }

    private fun boundedStream(input: InputStream): InputStream {
        val buf = ByteArray(4096)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            total += read
            if (total > MAX_METADATA_XML_BYTES) {
                throw IllegalStateException("EPUB XML metadata exceeds size limit")
            }
            out.write(buf, 0, read)
        }
        return ByteArrayInputStream(out.toByteArray())
    }

    private fun readOpfPath(containerFile: File): String? {
        if (!containerFile.exists()) return null
        return containerFile.inputStream().use { parseContainerXml(boundedStream(it)) }
    }

    private fun findFallbackOpf(root: File): String? {
        val found = root.walkTopDown().firstOrNull { it.isFile && it.extension.equals("opf", true) }
        return found?.relativeTo(root)?.path?.replace(File.separatorChar, '/')
    }

    private fun parseOpfMetadataStream(input: InputStream): EpubMetadata {
        val doc = newSecureDocumentBuilder().parse(input)
        val title = firstTextNS(doc, "title")
        val writer = firstTextNS(doc, "creator")
        val lang = firstTextNS(doc, "language")
        return EpubMetadata(title, writer, lang)
    }

    private fun parseOpf(unpackRoot: File, opfFile: File, opfDir: File): UnpackedEpub {
        val doc = opfFile.inputStream().use { newSecureDocumentBuilder().parse(boundedStream(it)) }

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
            val ncxFile = safeResolveInside(unpackRoot, opfDir, href)
            if (ncxFile != null && ncxFile.exists()) parseNcxTitles(unpackRoot, opfDir, ncxFile) else emptyMap()
        } ?: emptyMap()

        val spineNodes = doc.getElementsByTagNameNS("*", "itemref")
        val chapters = mutableListOf<EpubChapter>()
        for (i in 0 until spineNodes.length) {
            val el = spineNodes.item(i) as? Element ?: continue
            val idref = el.getAttribute("idref")
            val rawHref = manifest[idref] ?: continue
            val file = safeResolveInside(unpackRoot, opfDir, rawHref) ?: continue
            if (!file.exists()) continue

            val relativePath = file.relativeTo(unpackRoot).path.replace(File.separatorChar, '/')
            val decodedHref = percentDecode(rawHref) ?: rawHref
            val title = tocTitles[relativePath]
                ?: tocTitles[decodedHref]
                ?: tocTitles[decodedHref.substringAfterLast('/')]
                ?: "Section ${chapters.size + 1}"

            chapters.add(
                EpubChapter(
                    index = chapters.size,
                    title = title,
                    href = decodedHref,
                    relativePath = relativePath,
                    file = file
                )
            )
        }

        return UnpackedEpub(unpackDir = unpackRoot, metadata = metadata, chapters = chapters)
    }

    private fun parseNcxTitles(unpackRoot: File, opfDir: File, ncxFile: File): Map<String, String> {
        val titles = mutableMapOf<String, String>()
        runCatching {
            val doc = ncxFile.inputStream().use { newSecureDocumentBuilder().parse(boundedStream(it)) }
            val ncxBase = ncxFile.parentFile ?: opfDir
            val navPoints = doc.getElementsByTagNameNS("*", "navPoint")
            for (i in 0 until navPoints.length) {
                val nav = navPoints.item(i) as? Element ?: continue
                val label = nav.getElementsByTagNameNS("*", "text").item(0)?.textContent?.trim()
                val rawSrc = (nav.getElementsByTagNameNS("*", "content").item(0) as? Element)
                    ?.getAttribute("src")
                    ?.substringBefore('#')
                    ?: continue
                val resolved = safeResolveInside(unpackRoot, ncxBase, rawSrc)
                if (!label.isNullOrBlank() && resolved != null) {
                    val rel = resolved.relativeTo(unpackRoot).path.replace(File.separatorChar, '/')
                    titles.putIfAbsent(rel, label)
                    titles.putIfAbsent(rel.substringAfterLast('/'), label)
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
