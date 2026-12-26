package ru.mailmind.app.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import ru.mailmind.app.model.AiBackend
import ru.mailmind.app.model.AiConfig
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException

class AiException(message: String, cause: Throwable? = null) : Exception(message, cause)

class AiClient(
    private val http: OkHttpClient = defaultHttpClient(),
    private val requireHttps: Boolean = true,
    private val gigaOAuthUrl: String = DEFAULT_GIGACHAT_OAUTH_URL,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        isLenient = true
    }

    // Локальная модель может отвечать значительно дольше облачной.
    private val localHttp: OkHttpClient = http.newBuilder()
        .readTimeout(300, TimeUnit.SECONDS)
        .build()

    private val gigaTokenMutex = Mutex()

    @Volatile
    private var gigaTokenCache: GigaToken? = null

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

    @Serializable
    private data class GigaTokenResponse(
        @SerialName("access_token") val accessToken: String? = null,
        @SerialName("expires_at") val expiresAt: Long? = null,
    )

    private data class GigaToken(
        val cacheKey: String,
        val token: String,
        val expiresAt: Long,
    )

    suspend fun complete(
        config: AiConfig,
        systemPrompt: String,
        userPrompt: String,
        jsonMode: Boolean = true,
        maxTokens: Int = 1600,
    ): String = withContext(Dispatchers.IO) {
        if (config.backend != AiBackend.LOCAL && config.apiKey.isBlank()) {
            val keyName = if (config.backend == AiBackend.GIGACHAT) {
                "Ключ авторизации GigaChat"
            } else {
                "API-ключ"
            }
            throw AiException("$keyName не указан. Настройте ИИ в разделе «Настройки».")
        }
        val bearerKey = normalizeBearerKey(config.apiKey)
        if (config.backend == AiBackend.OPENAI_COMPATIBLE && bearerKey.isEmpty()) {
            throw AiException("API-ключ не указан. Настройте ИИ в разделе «Настройки».")
        }
        if (requireHttps) {
            AiEndpointPolicy.validate(config.baseUrl, config.backend)?.let { throw AiException(it) }
        }
        val url = chatCompletionsUrl(config.baseUrl)
        var jsonModeEnabled = jsonMode
        var lastError: String? = null
        var attempts = 0
        var gigaRefreshRequired = false
        var gigaAuthRetried = false
        while (attempts < MAX_ATTEMPTS) {
            attempts += 1
            var retry = false
            var backoff = false
            val forceGigaRefresh = gigaRefreshRequired
            if (gigaRefreshRequired) gigaRefreshRequired = false
            val authHeader: String? = when (config.backend) {
                AiBackend.GIGACHAT ->
                    "Bearer " + gigaAccessToken(config, forceRefresh = forceGigaRefresh)
                AiBackend.OPENAI_COMPATIBLE -> "Bearer $bearerKey"
                AiBackend.LOCAL -> bearerKey
                    .takeIf { it.isNotEmpty() }
                    ?.let { "Bearer $it" }
            }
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
                    authorization = authHeader,
                    body = json.encodeToString(payload),
                    local = config.backend == AiBackend.LOCAL,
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
                    code == 401 && config.backend == AiBackend.GIGACHAT && !gigaAuthRetried -> {
                        gigaAuthRetried = true
                        gigaRefreshRequired = true
                        retry = true
                        lastError = "GigaChat отклонил access token (HTTP 401). Пробую получить новый."
                    }
                    code == 401 || code == 403 -> throw AiException(authErrorMessage(config.backend, code))
                    code == 404 -> throw AiException(
                        "ИИ-сервис или модель не найдены (HTTP 404). Проверьте адрес API и имя модели.",
                    )
                    code == 429 || code >= 500 -> {
                        lastError = describeHttpError(code, body)
                        retry = attempts < MAX_ATTEMPTS
                        backoff = true
                    }
                    else -> throw AiException(describeHttpError(code, body))
                }
            } catch (e: IOException) {
                lastError = networkErrorMessage(e, config.backend)
                retry = attempts < MAX_ATTEMPTS
                backoff = true
            }
            if (retry && backoff && attempts < MAX_ATTEMPTS) delay(1200L * attempts)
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

    private suspend fun gigaAccessToken(config: AiConfig, forceRefresh: Boolean): String {
        return gigaTokenMutex.withLock {
            val scope = config.gigaScope.trim().ifEmpty { "GIGACHAT_API_PERS" }
            val cacheKey = "${normalizeGigaAuthKey(config.apiKey).hashCode()}|$scope"
            val now = System.currentTimeMillis()
            val cached = gigaTokenCache
            if (!forceRefresh && cached != null &&
                cached.cacheKey == cacheKey && cached.expiresAt - 60_000 > now
            ) {
                return@withLock cached.token
            }
            val fresh = requestGigaToken(config, scope)
            gigaTokenCache = GigaToken(cacheKey, fresh.first, fresh.second)
            fresh.first
        }
    }

    private fun requestGigaToken(config: AiConfig, scope: String): Pair<String, Long> {
        val request = Request.Builder()
            .url(gigaOAuthUrl)
            .header("Accept", "application/json")
            .header("RqUID", UUID.randomUUID().toString())
            .header("Authorization", "Basic ${normalizeGigaAuthKey(config.apiKey)}")
            .post(FormBody.Builder().add("scope", scope).build())
            .build()
        try {
            http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code !in 200..299) {
                    throw AiException(describeGigaOAuthError(response.code, body))
                }
                val parsed = try {
                    json.decodeFromString(GigaTokenResponse.serializer(), body)
                } catch (e: Exception) {
                    throw AiException("Не удалось разобрать ответ авторизации GigaChat.")
                }
                val token = parsed.accessToken?.takeIf { it.isNotBlank() }
                    ?: throw AiException("GigaChat не вернул access token.")
                val expiresAt = parsed.expiresAt ?: (System.currentTimeMillis() + 30 * 60_000)
                return token to expiresAt
            }
        } catch (e: AiException) {
            throw e
        } catch (e: IOException) {
            throw AiException(networkErrorMessage(e, AiBackend.GIGACHAT))
        }
    }

    private fun post(
        url: String,
        authorization: String?,
        body: String,
        local: Boolean,
    ): Pair<Int, String> {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
        if (!authorization.isNullOrBlank()) {
            builder.header("Authorization", authorization)
        }
        val client = if (local) localHttp else http
        client.newCall(builder.build()).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    /**
     * В кабинете GigaChat ключ иногда копируют вместе с префиксом «Basic» или
     * переносами строк. Приводим его к ожидаемому Base64-виду.
     */
    private fun normalizeGigaAuthKey(raw: String): String =
        raw.trim()
            .replace(Regex("^[Bb]asic\\s+"), "")
            .replace(Regex("\\s+"), "")

    /** Для OpenAI-совместимых серверов убираем возможный префикс Bearer из поля ключа. */
    private fun normalizeBearerKey(raw: String): String =
        raw.trim().replace(Regex("^[Bb]earer\\s+"), "").trim()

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

    private fun authErrorMessage(backend: AiBackend, code: Int): String = when (backend) {
        AiBackend.GIGACHAT ->
            "GigaChat отклонил ключ авторизации или доступ к модели (HTTP $code). " +
                "Проверьте ключ и scope."
        AiBackend.LOCAL ->
            "Локальный ИИ-сервер отклонил запрос (HTTP $code). " +
                "Проверьте API-ключ, если он включён на сервере."
        AiBackend.OPENAI_COMPATIBLE ->
            "ИИ-сервис отклонил API-ключ (HTTP $code). Проверьте ключ и доступ к выбранной модели."
    }

    private fun networkErrorMessage(error: IOException, backend: AiBackend): String = when (error) {
        is UnknownHostException ->
            "Не удалось найти ИИ-сервер. Проверьте адрес API и подключение к интернету."
        is SocketTimeoutException ->
            "ИИ-сервис не ответил вовремя. Попробуйте позже."
        is SSLHandshakeException ->
            "Не удалось проверить TLS-сертификат ИИ-сервера. Проверьте системное время и сеть."
        is ConnectException ->
            if (backend == AiBackend.LOCAL) {
                "Не удалось подключиться к локальному ИИ-серверу. Проверьте адрес и порт."
            } else {
                "Не удалось подключиться к ИИ-серверу. Проверьте подключение к интернету."
            }
        else -> "Нет связи с ИИ-сервисом: ${error.message ?: error.javaClass.simpleName}"
    }

    private fun describeGigaOAuthError(code: Int, body: String): String {
        val remote = extractRemoteError(body)
        val prefix = when (code) {
            400 -> "GigaChat не принял параметры авторизации (HTTP 400)"
            401, 403 -> "GigaChat отклонил ключ авторизации (HTTP $code). " +
                "Если это API-ключ AI Studio, выберите пресет «GigaChat AI Studio»."
            429 -> "Слишком много запросов авторизации в GigaChat (HTTP 429)"
            in 500..599 -> "GigaChat временно недоступен при авторизации (HTTP $code)"
            else -> "Ошибка авторизации GigaChat (HTTP $code)"
        }
        return if (remote.isNullOrBlank()) prefix else "$prefix: ${remote.take(240)}"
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
        const val DEFAULT_GIGACHAT_OAUTH_URL = "https://ngw.devices.sberbank.ru:9443/api/v2/oauth"
        private const val MAX_ATTEMPTS = 4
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
