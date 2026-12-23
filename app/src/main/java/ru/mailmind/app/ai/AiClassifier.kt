package ru.mailmind.app.ai

import ru.mailmind.app.model.AiConfig
import ru.mailmind.app.model.ClassificationInput
import ru.mailmind.app.model.ClassificationResult

class AiClassifier(private val client: AiClient) {
    suspend fun classify(
        config: AiConfig,
        messages: List<ClassificationInput>,
    ): List<ClassificationResult> {
        if (messages.isEmpty()) return emptyList()
        val raw = client.complete(
            config = config,
            systemPrompt = AiPrompts.system(config.instructions),
            userPrompt = AiPrompts.user(messages, config.sendBodies),
            jsonMode = true,
            maxTokens = maxOf(900, messages.size * 170),
        )
        val fallbackSummaries = messages.associate { it.id to (it.subject.ifBlank { "Письмо без темы" }) }
        return ClassificationParser.parse(raw, fallbackSummaries)
    }
}
