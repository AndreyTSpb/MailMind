package ru.mailmind.app.ai

import ru.mailmind.app.model.AiBackend

data class AiPreset(
    val id: String,
    val title: String,
    val backend: AiBackend,
    val baseUrl: String,
    val model: String,
    val keyUrl: String,
    val keyRequired: Boolean = true,
    val keyLabel: String = "API-ключ",
    val hint: String = "",
)

object AiPresets {
    val all: List<AiPreset> = listOf(
        AiPreset(
            id = "deepseek",
            title = "DeepSeek",
            backend = AiBackend.OPENAI_COMPATIBLE,
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-chat",
            keyUrl = "https://platform.deepseek.com/api_keys",
            hint = "OpenAI-совместимый API DeepSeek.",
        ),
        AiPreset(
            id = "openai",
            title = "OpenAI",
            backend = AiBackend.OPENAI_COMPATIBLE,
            baseUrl = "https://api.openai.com/v1",
            model = "gpt-4o-mini",
            keyUrl = "https://platform.openai.com/api-keys",
            hint = "OpenAI Chat Completions API.",
        ),
        AiPreset(
            id = "openrouter",
            title = "OpenRouter",
            backend = AiBackend.OPENAI_COMPATIBLE,
            baseUrl = "https://openrouter.ai/api/v1",
            model = "openai/gpt-4o-mini",
            keyUrl = "https://openrouter.ai/keys",
            hint = "OpenAI-совместимый шлюз к разным моделям.",
        ),
        AiPreset(
            id = "gigachat",
            title = "GigaChat OAuth",
            backend = AiBackend.GIGACHAT,
            baseUrl = "https://api.giga.chat/v1",
            model = "GigaChat",
            keyUrl = "https://developers.sber.ru/studio/",
            keyLabel = "Ключ авторизации (Basic)",
            hint = "Старый GigaChat API: ключ авторизации из проекта GigaChat API. " +
                "Приложение само получает access token на 30 минут и обновляет его. " +
                "Это не API-ключ AI Studio — для него выберите пресет «GigaChat AI Studio».",
        ),
        AiPreset(
            id = "gigachat-ai-studio",
            title = "GigaChat AI Studio",
            backend = AiBackend.OPENAI_COMPATIBLE,
            baseUrl = "https://api.aistudio.giga.chat/v1",
            model = "GigaChat-4-708B-A41B",
            keyUrl = "https://aistudio.giga.chat/api-keys",
            keyLabel = "API-ключ AI Studio",
            hint = "OpenAI-совместимый API AI Studio с обычным API-ключом (Bearer). " +
                "Имя модели можно посмотреть в GET /v1/models; например GigaChat-4-708B-A41B " +
                "или GigaChat-4-37B-A4B. Ключ авторизации старого GigaChat OAuth сюда не подойдёт.",
        ),
        AiPreset(
            id = "local",
            title = "Локальный",
            backend = AiBackend.LOCAL,
            baseUrl = "http://127.0.0.1:8080/v1",
            model = "local-model",
            keyUrl = "",
            keyRequired = false,
            keyLabel = "API-ключ (если нужен)",
            hint = "llama.cpp (llama-server), Ollama или LM Studio. Если сервер работает на " +
                "компьютере, укажите его IP, например http://192.168.1.50:8080/v1 " +
                "(для Ollama порт обычно 11434). HTTP разрешён только для локальных адресов.",
        ),
    )

    fun byId(id: String): AiPreset = all.firstOrNull { it.id == id } ?: all.first()
}
