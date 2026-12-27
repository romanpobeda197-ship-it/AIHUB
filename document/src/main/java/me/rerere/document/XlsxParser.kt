package me.rerere.document

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.util.zip.ZipFile

/** Reads cells and formulas from a bounded OOXML workbook preview without evaluating formulas. */
object XlsxParser {
    private const val maxEntryBytes = 2L * 1024 * 1024
    private const val maxPreviewCharacters = 12_000
    private const val maxSharedStrings = 10_000

    fun parse(file: File): String = ZipFile(file).use { zip ->
        val strings = readSharedStrings(zip)
        val links = mutableMapOf<String, String>()
        readXml(zip, "xl/_rels/workbook.xml.rels") { node ->
            if (node.name == "Relationship") {
                val id = node.attribute("Id")
                val target = node.attribute("Target").orEmpty().removePrefix("/")
                val path = if (target.startsWith("xl/")) target else "xl/$target"
                if (id != null && node.attribute("Type")?.endsWith("/worksheet") == true &&
                    node.attribute("TargetMode") != "External" &&
                    path.startsWith("xl/") && path.split('/').none { it == ".." }
                ) links[id] = path
            }
        }
        val sheets = mutableListOf<Pair<String, String>>()
        readXml(zip, "xl/workbook.xml") { node ->
            if (node.name == "sheet" && sheets.size < 8) {
                val id = (0 until node.attributeCount)
                    .firstOrNull { node.getAttributeName(it) == "id" }
                    ?.let { node.getAttributeValue(it) }
                val path = id?.let { links[it] }
                if (path != null) sheets += (node.attribute("name") ?: "Sheet") to path
            }
        }
        require(sheets.isNotEmpty()) { "No readable worksheets" }
        val preview = StringBuilder()
        for ((title, path) in sheets) {
            if (preview.length >= maxPreviewCharacters) break
            preview.appendLine("Sheet: $title")
            readXml(zip, path) { node ->
                if (node.name == "c" && preview.length < maxPreviewCharacters) {
                    val cell = readCell(node, strings)
                    if (cell.isNotBlank()) preview.appendLine(cell)
                }
            }
        }
        if (preview.length >= maxPreviewCharacters) preview.take(maxPreviewCharacters).toString() + "\n[XLSX preview limited]"
        else preview.toString()
    }

    private fun readSharedStrings(zip: ZipFile): List<String> {
        val strings = mutableListOf<String>()
        readXml(zip, "xl/sharedStrings.xml") { node ->
            if (node.name == "si" && strings.size < maxSharedStrings) {
                val depth = node.depth
                val value = StringBuilder()
                while (node.next() != XmlPullParser.END_DOCUMENT) {
                    if (node.eventType == XmlPullParser.END_TAG && node.depth == depth) break
                    if (node.eventType == XmlPullParser.START_TAG && node.name == "t") {
                        value.append(node.nextText())
                    }
                }
                strings += value.toString()
            }
        }
        return strings
    }

    private fun readCell(node: XmlPullParser, strings: List<String>): String {
        val coordinate = node.attribute("r").orEmpty()
        val type = node.attribute("t")
        val depth = node.depth
        var value: String? = null
        var formula: String? = null
        val inline = StringBuilder()
        while (node.next() != XmlPullParser.END_DOCUMENT) {
            if (node.eventType == XmlPullParser.END_TAG && node.depth == depth) break
            if (node.eventType != XmlPullParser.START_TAG) continue
            when (node.name) {
                "f" -> formula = node.nextText()
                "v" -> value = node.nextText()
                "t" -> inline.append(node.nextText())
            }
        }
        val display = when (type) {
            "s" -> value?.toIntOrNull()?.let(strings::getOrNull)
            "inlineStr" -> inline.toString()
            else -> value
        }
        if (display.isNullOrBlank() && formula.isNullOrBlank()) return ""
        val cell = if (formula.isNullOrBlank()) display.orEmpty() else "=$formula" +
            (display?.takeIf { it.isNotBlank() }?.let { " [cached: $it]" } ?: "")
        return "$coordinate: ${cell.take(800)}"
    }

    private inline fun readXml(zip: ZipFile, path: String, onElement: (XmlPullParser) -> Unit) {
        val entry = zip.getEntry(path) ?: return
        require(entry.size in 0..maxEntryBytes) { "Worksheet is too large" }
        val bytes = zip.getInputStream(entry).use { input ->
            val expected = entry.size.toInt()
            val result = ByteArray(expected)
            var offset = 0
            while (offset < expected) {
                val count = input.read(result, offset, expected - offset)
                require(count > 0) { "Incomplete worksheet" }
                offset += count
            }
            require(input.read() == -1) { "Worksheet is too large" }
            result
        }
        val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
        parser.setInput(bytes.inputStream(), null)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG) onElement(parser)
        }
    }

    private fun XmlPullParser.attribute(name: String): String? = getAttributeValue(null, name)
}
