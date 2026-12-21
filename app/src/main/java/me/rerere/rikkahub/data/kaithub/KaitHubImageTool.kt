package me.rerere.rikkahub.data.kaithub

import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.ImageGenerationParams
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.ImageGenSize
import me.rerere.ai.ui.ImageGenerationItem
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.imageGenerationParams
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.saveUploadFromBytes
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal const val KAIT_HUB_IMAGE_TOOL = "kaithub_generate_image"
private val fixedRequestFields = setOf("model", "prompt", "n", "size")

internal fun createKaitHubImageTool(
    settings: Settings,
    generate: suspend (ProviderSetting.OpenAI, ImageGenerationParams) -> Flow<ImageGenerationItem>,
    storeImage: suspend (ImageGenerationItem) -> UIMessagePart.Image,
): Tool? {
    val model = settings.findModelById(settings.imageGenerationModelId) ?: return null
    if (model.type != ModelType.IMAGE) return null
    if (model.findProvider(settings.providers, checkOverwrite = false)?.enabled != true) return null
    val provider = model.findProvider(settings.providers) as? ProviderSetting.OpenAI ?: return null
    if (!provider.enabled) return null

    return Tool(
        name = KAIT_HUB_IMAGE_TOOL,
        description = """
            Create one new image in this chat using the configured image model. Call only when
            the user explicitly asks to create an image, photo, illustration, or cover.
            Turn the user’s request and relevant conversation details into the image prompt.
            This tool accepts text only. It cannot edit or use reference images as visual inputs.
            A successful image is displayed in the chat automatically. Do not copy its file URL
            into the reply. If generation is denied or fails, report the outcome without retrying.
        """.trimIndent(),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    putJsonObject("prompt") {
                        put("type", "string")
                        put("description", "A self-contained visual description of the image to create.")
                    }
                },
                required = listOf("prompt"),
            )
        },
        needsApproval = { true },
        execute = { arguments ->
            val prompt = ((arguments as? JsonObject)?.get("prompt") as? JsonPrimitive)
                ?.takeIf { it.isString }?.contentOrNull?.trim().orEmpty()
            if (prompt.isEmpty()) {
                imageToolError("An image description is required.")
            } else {
                try {
                    val params = model.imageGenerationParams(prompt, 1, ImageGenSize.AUTO.value)
                    val request = params.copy(
                        customBody = params.customBody.filterNot { it.key in fixedRequestFields },
                    )
                    val result = generate(provider, request).firstOrNull { !it.partial }
                    if (result == null) {
                        imageToolError("The configured provider did not return a finished image.")
                    } else {
                        listOf(
                            UIMessagePart.Text(buildJsonObject { put("status", "image_saved_in_chat") }.toString()),
                            storeImage(result),
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Provider error bodies and request details must not enter the chat transcript.
                    imageToolError("Image generation failed. Check the image provider or try again on user request.")
                }
            }
        },
    )
}

private fun imageToolError(message: String): List<UIMessagePart> =
    listOf(UIMessagePart.Text(buildJsonObject { put("error", message) }.toString()))

@OptIn(ExperimentalEncodingApi::class)
internal suspend fun FilesManager.saveKaitHubChatImage(item: ImageGenerationItem): UIMessagePart.Image =
    withContext(Dispatchers.IO) {
        val mimeType = item.mimeType.substringBefore(';').trim().lowercase()
        val extension = when (mimeType) {
            "image/png" -> "png"
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> error("Unsupported image format")
        }
        val bytes = Base64.decode(item.data.substringAfter("base64,"))
        check(bytes.isNotEmpty())
        val file = saveUploadFromBytes(bytes, "kaithub_image.$extension", mimeType)
        UIMessagePart.Image(url = getFile(file).toUri().toString())
    }
