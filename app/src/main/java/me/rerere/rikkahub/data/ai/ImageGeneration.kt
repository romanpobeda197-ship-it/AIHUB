package me.rerere.rikkahub.data.ai

import me.rerere.ai.provider.ImageGenerationParams
import me.rerere.ai.provider.Model

internal fun Model.imageGenerationParams(
    prompt: String,
    count: Int,
    size: String,
): ImageGenerationParams = ImageGenerationParams(
    model = this,
    prompt = prompt,
    numOfImages = count,
    size = size,
    customHeaders = customHeaders,
    customBody = customBodies,
)
