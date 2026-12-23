package ru.mailmind.app.ai

data class AiPreset(
    val id: String,
    val title: String,
    val baseUrl: String,
    val model: String,
    val keyUrl: String,
)

object AiPresets {
    val all: List<AiPreset> = listOf(
        AiPreset(
            id = "deepseek",
            title = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-chat",
            keyUrl = "https://platform.deepseek.com/api_keys",
        ),
        AiPreset(
            id = "openai",
            title = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            model = "gpt-4o-mini",
            keyUrl = "https://platform.openai.com/api-keys",
        ),
        AiPreset(
            id = "openrouter",
            title = "OpenRouter",
            baseUrl = "https://openrouter.ai/api/v1",
            model = "openai/gpt-4o-mini",
            keyUrl = "https://openrouter.ai/keys",
        ),
    )

    fun byId(id: String): AiPreset = all.firstOrNull { it.id == id } ?: all.first()
}
