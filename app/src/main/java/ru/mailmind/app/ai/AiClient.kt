package ru.mailmind.app.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import ru.mailmind.app.model.AiConfig
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class AiException(message: String, cause: Throwable? = null) : Exception(message, cause)

class AiClient(
    private val http: OkHttpClient = defaultHttpClient(),
    private val requireHttps: Boolean = true,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        isLenient = true
    }

    @Serializable
    private data class ChatMessage(val role: String, val content: String)

    @Serializable
    private data class ResponseFormat(val type: String)

    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<ChatMessage>,
        val temperature: Double = 0.0,
        @SerialName("max_tokens") val maxTokens: Int? = null,
        @SerialName("response_format") val responseFormat: ResponseFormat? = null,
    )

    @Serializable
    private data class ChatResponse(val choices: List<ChatChoice> = emptyList())

    @Serializable
    private data class ChatChoice(val message: ChatMessage? = null)

    suspend fun complete(
        config: AiConfig,
        systemPrompt: String,
        userPrompt: String,
        jsonMode: Boolean = true,
        maxTokens: Int = 1600,
    ): String = withContext(Dispatchers.IO) {
        if (config.apiKey.isBlank()) {
            throw AiException("API-ключ не указан. Настройте ИИ в разделе «Настройки».")
        }
        if (requireHttps && !config.baseUrl.trim().startsWith("https://", ignoreCase = true)) {
            throw AiException("Адрес ИИ-сервиса должен начинаться с https://.")
        }
        val url = chatCompletionsUrl(config.baseUrl)
        var jsonModeEnabled = jsonMode
        var lastError: String? = null
        var attempts = 0
        while (attempts < 3) {
            attempts += 1
            var retry = false
            var backoff = false
            try {
                val payload = ChatRequest(
                    model = config.model.trim(),
                    messages = listOf(
                        ChatMessage("system", systemPrompt),
                        ChatMessage("user", userPrompt),
                    ),
                    maxTokens = maxTokens,
                    responseFormat = if (jsonModeEnabled) ResponseFormat("json_object") else null,
                )
                val (code, body) = post(
                    url = url,
                    apiKey = config.apiKey.trim(),
                    body = json.encodeToString(payload),
                )
                when {
                    code in 200..299 -> return@withContext extractContent(body)
                    code == 400 || code == 422 -> {
                        if (jsonModeEnabled) {
                            jsonModeEnabled = false
                            retry = true
                            lastError = describeHttpError(code, body)
                        } else {
                            throw AiException(describeHttpError(code, body))
                        }
                    }
                    code == 401 || code == 403 -> throw AiException(
                        "ИИ-сервис отклонил API-ключ (HTTP $code). Проверьте ключ и доступ к выбранной модели.",
                    )
                    code == 404 -> throw AiException(
                        "ИИ-сервис или модель не найдены (HTTP 404). Проверьте адрес API и имя модели.",
                    )
                    code == 429 || code >= 500 -> {
                        lastError = describeHttpError(code, body)
                        retry = attempts < 3
                        backoff = true
                    }
                    else -> throw AiException(describeHttpError(code, body))
                }
            } catch (e: IOException) {
                val message = when (e) {
                    is UnknownHostException -> "Не удалось найти ИИ-сервер. Проверьте адрес API и подключение к интернету."
                    is SocketTimeoutException -> "ИИ-сервис не ответил вовремя. Попробуйте позже."
                    else -> "Нет связи с ИИ-сервисом: ${e.message ?: e.javaClass.simpleName}"
                }
                lastError = message
                retry = attempts < 3
                backoff = true
            }
            if (retry && backoff && attempts < 3) delay(1200L * attempts)
            if (!retry) break
        }
        throw AiException(lastError ?: "ИИ-сервис временно недоступен.")
    }

    suspend fun testConnection(config: AiConfig) {
        complete(
            config = config,
            systemPrompt = "Ты проверяешь соединение. Ответь одним словом без пояснений.",
            userPrompt = "Ответь: OK",
            jsonMode = false,
            maxTokens = 8,
        )
    }

    private fun post(url: String, apiKey: String, body: String): Pair<Int, String> {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        http.newCall(request).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    private fun extractContent(body: String): String {
        val response = try {
            json.decodeFromString(ChatResponse.serializer(), body)
        } catch (e: Exception) {
            throw AiException("Не удалось разобрать ответ ИИ-сервиса.")
        }
        val content = response.choices.firstOrNull()?.message?.content
        if (content.isNullOrBlank()) {
            throw AiException("ИИ-сервис вернул пустой ответ. Проверьте выбранную модель.")
        }
        return content
    }

    private fun describeHttpError(code: Int, body: String): String {
        val remote = extractRemoteError(body)
        val prefix = when (code) {
            400 -> "ИИ-сервис отклонил запрос (HTTP 400)"
            404 -> "ИИ-сервис не нашёл модель или метод (HTTP 404)"
            422 -> "ИИ-сервис не принял параметры запроса (HTTP 422)"
            429 -> "Слишком много запросов к ИИ-сервису (HTTP 429)"
            in 500..599 -> "ИИ-сервис временно недоступен (HTTP $code)"
            else -> "Ошибка ИИ-сервиса (HTTP $code)"
        }
        return if (remote.isNullOrBlank()) prefix else "$prefix: ${remote.take(240)}"
    }

    private fun extractRemoteError(body: String): String? {
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val error = root["error"]
            when (error) {
                is JsonObject -> error["message"]?.jsonPrimitive?.contentOrNull
                else -> (root["message"] ?: root["detail"])?.jsonPrimitive?.contentOrNull
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: body.trim().takeIf { it.isNotEmpty() }?.take(200)
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        fun chatCompletionsUrl(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            return if (trimmed.endsWith("/chat/completions")) trimmed else "$trimmed/chat/completions"
        }
    }
}
