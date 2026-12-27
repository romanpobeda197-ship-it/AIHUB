package me.rerere.rikkahub.data.kaithub

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import kotlin.uuid.Uuid

private const val workDocumentScheme = "kaithub-doc://"
private const val toolPreviewCharacters = 12_000
internal const val workExportBytes = 2 * 1024 * 1024L
internal const val workSpecBytes = 160 * 1024L

internal const val workCanvasMime = "text/html"
internal const val workCanvasMaxBytes = 48 * 1024

internal val workDocumentTypes = mapOf(
    "txt" to "text/plain",
    "html" to workCanvasMime,
    "pdf" to "application/pdf",
    "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
)

internal data class WorkDocumentRef(val chatId: Uuid, val id: Uuid) {
    val url: String get() = "$workDocumentScheme$chatId/$id"
}

internal fun UIMessagePart.Document.workDocumentRef(): WorkDocumentRef? {
    val format = workDocumentTypes.entries.firstOrNull { it.value == mime }?.key ?: return null
    if (!url.startsWith(workDocumentScheme) || !fileName.endsWith(".$format", ignoreCase = true) ||
        fileName.startsWith('.') || fileName.length > 160 || fileName.any { it == '/' || it == '\\' || it.isISOControl() }
    ) return null
    val segments = url.removePrefix(workDocumentScheme).split('/')
    if (segments.size != 2) return null
    return runCatching { WorkDocumentRef(Uuid.parse(segments[0]), Uuid.parse(segments[1])) }
        .getOrNull()?.takeIf { it.url == url }
}

internal fun UIMessagePart.Document.workCanvasRef(): WorkDocumentRef? =
    if (mime == workCanvasMime) workDocumentRef() else null

internal fun UIMessage.workCanvasDocuments(): List<UIMessagePart.Document> =
    parts.flatMap { part ->
        when (part) {
            is UIMessagePart.Document -> listOf(part)
            is UIMessagePart.Tool -> part.output.filterIsInstance<UIMessagePart.Document>()
            else -> emptyList()
        }
    }.filter { it.workCanvasRef() != null }.distinctBy { it.url }

@Serializable
internal data class WorkDocumentResult(
    val id: Uuid,
    val name: String,
    val format: String,
    val mime: String,
    @SerialName("previous_id") val previousId: Uuid? = null,
    @SerialName("next_id") val nextId: Uuid? = null,
    val spec: JsonObject? = null,
) {
    fun asPart(chatId: Uuid) = UIMessagePart.Document(WorkDocumentRef(chatId, id).url, name, mime)
}

@Serializable
internal data class WorkDocumentHistory(val versions: List<WorkDocumentResult>)

internal fun List<WorkDocumentResult>.selectWorkVersion(anchor: Uuid, selector: String): WorkDocumentResult? {
    val current = firstOrNull { it.id == anchor } ?: return null
    return when (selector.lowercase()) {
        "first" -> first()
        "latest" -> last()
        "current" -> current
        "previous" -> firstOrNull { it.id == current.previousId }
        else -> selector.toIntOrNull()?.takeIf { it > 0 }?.let { getOrNull(it - 1) }
    }
}

class KaitHubWorkFiles internal constructor(
    private val api: KaitHubAccountApi,
    private val session: KaitHubSession,
) {
    internal suspend fun describe(ref: WorkDocumentRef) = api.workDocument(session, ref)

    internal suspend fun versions(ref: WorkDocumentRef) = api.workDocumentVersions(session, ref)

    internal suspend fun download(ref: WorkDocumentRef, expectedMime: String) =
        api.downloadWorkDocument(session, ref, expectedMime)

    internal suspend fun saveCanvas(
        chatId: Uuid,
        title: String,
        source: String,
        previousId: Uuid?,
    ): WorkDocumentResult {
        require(source.isNotBlank() && source.encodeToByteArray().size <= workCanvasMaxBytes) {
            "Canvas HTML must be nonempty and at most 48 KiB"
        }
        return api.createWorkDocument(session, chatId, buildJsonObject {
            put("format", "html")
            put("name", title)
            put("text", source)
            previousId?.let { put("previous_id", it.toString()) }
        })
    }

    private fun canvasTool(chatId: Uuid) = Tool(
        name = "create_work_canvas",
        description = "Create an interactive Canvas artifact in this chat. " +
            "For a web page, calculator, mini-app or a request to change one, use this tool. " +
            "Provide one complete HTML page with CSS and JavaScript inline. No network, external libraries, " +
            "storage, file access or eval. Make it responsive. To update an existing Canvas, read its source " +
            "with read_work_document if you do not already have it, then call this tool with the revised HTML " +
            "and the existing version ID as previous_id.",
        parameters = {
            InputSchema.Obj(buildJsonObject {
                put("name", field("string", "Canvas name, e.g. Calculator"))
                put("html", field("string", "Complete standalone HTML with inline CSS and JavaScript"))
                put("previous_id", field("string", "Version ID when revising an existing Canvas"))
            }, required = listOf("name", "html"))
        },
        execute = { args ->
            val input = args.jsonObject
            val name = requireNotNull(input["name"]?.jsonPrimitive?.contentOrNull)
            val source = requireNotNull(input["html"]?.jsonPrimitive?.contentOrNull)
            val previous = input["previous_id"]?.jsonPrimitive?.contentOrNull?.let { Uuid.parse(it) }
            val saved = saveCanvas(chatId, name, source, previous)
            val version = saved.previousId?.let { " Previous version: $it." }.orEmpty()
            listOf(
                UIMessagePart.Text("Created Canvas ${saved.name}. Document ID: ${saved.id}.$version"),
                saved.asPart(chatId),
            )
        },
    )

    internal fun tools(chatId: Uuid, canvasAvailable: Boolean, versionsAvailable: Boolean): List<Tool> = listOf(
        Tool(
            name = "create_work_document",
            description = "Create a downloadable TXT, PDF, DOCX or XLSX in this chat. " +
                "Use text for TXT/PDF/DOCX. Lines starting with #, ## or ### are headings and - starts a bullet. " +
                "For XLSX provide sheets with rows of cells, numbers or formula strings (e.g. =SUM(A2:A5)). " +
                "For a revision provide previous_id and the complete revised content. Earlier versions are retained.",
            parameters = {
                InputSchema.Obj(buildJsonObject {
                    put("name", field("string", "Display file name"))
                    put("format", buildJsonObject {
                        put("type", "string")
                        put("enum", JsonArray(workDocumentTypes.keys.filterNot { it == "html" }.map { JsonPrimitive(it) }))
                    })
                    put("text", field("string", "Complete text for TXT, PDF or DOCX"))
                    put("previous_id", field("string", "Document ID of the version being revised"))
                    put("sheets", buildJsonObject {
                        put("type", "array")
                        put("items", buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject {
                                put("name", field("string", "Sheet title"))
                                put("rows", buildJsonObject {
                                    put("type", "array")
                                    put("items", buildJsonObject {
                                        put("type", "array")
                                        put("items", JsonObject(emptyMap()))
                                    })
                                })
                            })
                        })
                    })
                }, required = listOf("name", "format"))
            },
            execute = { args ->
                val saved = api.createWorkDocument(session, chatId, args.jsonObject)
                val version = saved.previousId?.let { "\nPrevious version: $it" }.orEmpty()
                listOf(
                    UIMessagePart.Text("Created ${saved.name}. Document ID: ${saved.id}$version"),
                    saved.asPart(chatId),
                )
            },
        ),
        Tool(
            name = "read_work_document",
            description = "Read the editable source of a document or Canvas previously created in this chat. " +
                "When next_offset is returned, read the next page. Once you have the source, make the requested " +
                "changes and save the revision. Reuse source pages you already read in this turn.",
            parameters = {
                InputSchema.Obj(buildJsonObject {
                    put("id", field("string", "Document ID"))
                    put("offset", field("integer", "Character offset from next_offset, defaults to 0"))
                }, listOf("id"))
            },
            execute = { args ->
                val input = args.jsonObject
                val id = Uuid.parse(requireNotNull(input["id"]?.jsonPrimitive?.contentOrNull))
                val document = describe(WorkDocumentRef(chatId, id))
                val spec = requireNotNull(document.spec)
                val source = if (document.mime == workCanvasMime) {
                    requireNotNull(spec["text"]?.jsonPrimitive?.contentOrNull)
                } else spec.toString()
                val offset = input["offset"]?.jsonPrimitive?.intOrNull ?: 0
                require(offset in 0..source.length) { "Invalid source offset" }
                val end = minOf(offset + toolPreviewCharacters, source.length)
                listOf(UIMessagePart.Text(buildString {
                    appendLine("Document ${document.name}, ID: ${document.id}, source characters $offset–$end")
                    append(source.substring(offset, end))
                    if (end < source.length) append("\nnext_offset: $end")
                }))
            },
        ),
        Tool(
            name = "calculate_work_expression",
            description = "Calculate with decimals, +, -, *, /, %, and parentheses. No browser or code execution.",
            parameters = {
                InputSchema.Obj(buildJsonObject {
                    put("expression", field("string", "Arithmetic, e.g. (12.50 + 6.25) * 3"))
                }, listOf("expression"))
            },
            execute = { args -> listOf(UIMessagePart.Text(api.calculateWorkExpression(session, args.jsonObject))) },
        ),
    ) + listOfNotNull(
        if (canvasAvailable) canvasTool(chatId) else null,
        if (versionsAvailable) versionTool(chatId) else null,
    )

    private fun versionTool(chatId: Uuid) = Tool(
        name = "open_work_document_version",
        description = "Open a saved document or Canvas version in this chat. " +
            "Use this for requests like 'show the first spreadsheet' or 'open the previous Canvas'. " +
            "Pass a known document ID from this chat and select first, previous, current, latest, or a version number. " +
            "This returns the original saved version.",
        parameters = {
            InputSchema.Obj(buildJsonObject {
                put("id", field("string", "Document ID in the version history"))
                put("version", field("string", "first, previous, current, latest, or a version number starting from 1"))
            }, required = listOf("id", "version"))
        },
        execute = { args ->
            val input = args.jsonObject
            val id = Uuid.parse(requireNotNull(input["id"]?.jsonPrimitive?.contentOrNull))
            val selector = requireNotNull(input["version"]?.jsonPrimitive?.contentOrNull).trim()
            val history = versions(WorkDocumentRef(chatId, id))
            val selected = requireNotNull(history.selectWorkVersion(id, selector)) {
                "Requested version does not exist. Available version numbers are 1 to ${history.size}."
            }
            val number = history.indexOf(selected) + 1
            listOf(
                UIMessagePart.Text("Opened ${selected.name}, version $number. Document ID: ${selected.id}."),
                selected.asPart(chatId),
            )
        },
    )
}

private fun field(type: String, description: String) = buildJsonObject {
    put("type", type)
    put("description", description)
}
