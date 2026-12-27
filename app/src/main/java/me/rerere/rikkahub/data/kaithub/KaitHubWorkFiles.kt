package me.rerere.rikkahub.data.kaithub

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import kotlin.uuid.Uuid

private const val workDocumentScheme = "kaithub-doc://"
private const val toolPreviewCharacters = 12_000
internal const val workExportBytes = 2 * 1024 * 1024L
internal const val workSpecBytes = 160 * 1024L

internal val workDocumentTypes = mapOf(
    "txt" to "text/plain",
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

@Serializable
internal data class WorkDocumentResult(
    val id: Uuid,
    val name: String,
    val format: String,
    val mime: String,
    @SerialName("previous_id") val previousId: Uuid? = null,
    val spec: JsonObject? = null,
) {
    fun asPart(chatId: Uuid) = UIMessagePart.Document(WorkDocumentRef(chatId, id).url, name, mime)
}

class KaitHubWorkFiles internal constructor(
    private val api: KaitHubAccountApi,
    private val session: KaitHubSession,
) {
    internal suspend fun describe(ref: WorkDocumentRef) = api.workDocument(session, ref)

    internal suspend fun download(ref: WorkDocumentRef, expectedMime: String) =
        api.downloadWorkDocument(session, ref, expectedMime)

    internal fun tools(chatId: Uuid): List<Tool> = listOf(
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
                        put("enum", JsonArray(workDocumentTypes.keys.map { JsonPrimitive(it) }))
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
            description = "Read the editable source of a document previously created in this chat.",
            parameters = {
                InputSchema.Obj(buildJsonObject { put("id", field("string", "Document ID")) }, listOf("id"))
            },
            execute = { args ->
                val id = Uuid.parse(requireNotNull(args.jsonObject["id"]?.jsonPrimitive?.contentOrNull))
                val document = describe(WorkDocumentRef(chatId, id))
                val spec = requireNotNull(document.spec).toString()
                listOf(UIMessagePart.Text(buildString {
                    appendLine("Document ${document.name}, ID: ${document.id}")
                    append(spec.take(toolPreviewCharacters))
                    if (spec.length > toolPreviewCharacters) append("\n[Source preview truncated]")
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
    )
}

private fun field(type: String, description: String) = buildJsonObject {
    put("type", type)
    put("description", description)
}
