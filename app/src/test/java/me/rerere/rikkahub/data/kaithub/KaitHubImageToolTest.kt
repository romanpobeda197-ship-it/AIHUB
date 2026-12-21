package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.ImageGenerationItem
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.components.message.MessagePartBlock
import me.rerere.rikkahub.ui.components.message.groupMessageParts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class KaitHubImageToolTest {
    private val model = Model(
        modelId = "test-image",
        type = ModelType.IMAGE,
        customBodies = listOf(CustomBody("n", JsonPrimitive(4)), CustomBody("quality", JsonPrimitive("high"))),
    )
    private val provider = ProviderSetting.OpenAI(models = listOf(model))
    private val settings = Settings(imageGenerationModelId = model.id, providers = listOf(provider))
    private val arguments = JsonObject(mapOf("prompt" to JsonPrimitive("A winter studio")))

    @Test
    fun `image tool requires approval and returns one final image inline`() = runTest {
        val finalImage = ImageGenerationItem("final", "image/png")
        val saved = UIMessagePart.Image("file:///example/kaithub.png")
        var calls = 0
        val tool = checkNotNull(createKaitHubImageTool(settings, generate = { selected, request ->
            calls++
            assertEquals(provider.id, selected.id)
            assertEquals(model.id, request.model.id)
            assertEquals("A winter studio", request.prompt)
            assertEquals(1, request.numOfImages)
            assertEquals(listOf("quality"), request.customBody.map { it.key })
            flowOf(finalImage.copy(data = "preview", partial = true), finalImage)
        }, storeImage = {
            assertEquals(finalImage, it)
            saved
        }))

        assertTrue(tool.needsApproval(arguments))
        assertEquals(0, calls)
        val output = tool.execute(arguments)
        assertEquals(1, calls)
        val part = UIMessagePart.Tool(
            toolCallId = "tool-1",
            toolName = tool.name,
            input = arguments.toString(),
            output = output,
        )
        assertEquals(
            listOf(MessagePartBlock.ContentBlock(saved, 0, isGeneratedImage = true)),
            listOf(part).groupMessageParts(),
        )
    }

    @Test
    fun `invalid prompts and disabled image providers do not generate`() = runTest {
        val tool = checkNotNull(createKaitHubImageTool(settings, generate = { _, _ ->
            error("Invalid prompt must not reach provider")
        }, storeImage = { error("No image to store") }))
        val output = tool.execute(JsonObject(mapOf("prompt" to JsonPrimitive(123))))
        assertTrue((output.single() as UIMessagePart.Text).text.contains("description is required"))

        assertNull(createKaitHubImageTool(
            settings.copy(providers = listOf(provider.copy(enabled = false))),
            generate = { _, _ -> error("Disabled provider must not run") },
            storeImage = { error("No image to store") },
        ))
    }

    @Test
    fun `provider failures do not expose response details in the chat`() = runTest {
        val tool = checkNotNull(createKaitHubImageTool(settings, generate = { _, _ ->
            throw IOException("private response body")
        }, storeImage = { error("No image to store") }))

        val output = tool.execute(arguments).single() as UIMessagePart.Text
        assertTrue(output.text.contains("Image generation failed"))
        assertFalse(output.text.contains("private response body"))
    }
}
