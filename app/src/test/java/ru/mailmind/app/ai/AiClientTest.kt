package ru.mailmind.app.ai

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import ru.mailmind.app.model.AiBackend
import ru.mailmind.app.model.AiConfig

class AiClientTest {
    private lateinit var server: MockWebServer

    private val successBody =
        """{"choices":[{"message":{"role":"assistant","content":"{\"items\":[]}"}}]}"""

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config() = AiConfig(
        baseUrl = server.url("/v1").toString().trimEnd('/'),
        model = "test-model",
        apiKey = "test-key",
        sendBodies = true,
        instructions = "",
    )

    private fun client() = AiClient(requireHttps = false)

    private fun gigaConfig() = config().copy(
        model = "GigaChat",
        apiKey = "auth-key",
        backend = AiBackend.GIGACHAT,
        gigaScope = "GIGACHAT_API_PERS",
    )

    private fun gigaClient() = AiClient(
        requireHttps = false,
        gigaOAuthUrl = server.url("/oauth").toString(),
    )

    private fun tokenBody(accessToken: String, expiresAt: Long = System.currentTimeMillis() + 1_800_000) =
        """{"access_token":"$accessToken","expires_at":$expiresAt}"""

    @Test
    fun sendsOpenAiCompatibleRequestAndReturnsContent() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(successBody))
        val content = client().complete(
            config = config(),
            systemPrompt = "system",
            userPrompt = "user",
            jsonMode = true,
            maxTokens = 123,
        )
        assertEquals("{\"items\":[]}", content)
        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer test-key", request.getHeader("Authorization"))
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"model\":\"test-model\""))
        assertTrue(body.contains("\"response_format\":{\"type\":\"json_object\"}"))
        assertTrue(body.contains("\"max_tokens\":123"))
        assertTrue(body.contains("\"system\""))
        assertTrue(body.contains("\"user\""))
    }

    @Test
    fun acceptsBearerPrefixInApiKeyWithoutDuplicatingIt() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(successBody))
        val content = client().complete(
            config = config().copy(apiKey = "  Bearer test-key  "),
            systemPrompt = "system",
            userPrompt = "user",
            jsonMode = false,
        )
        assertEquals("{\"items\":[]}", content)
        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer test-key", request.getHeader("Authorization"))
    }

    @Test
    fun retriesWithoutJsonModeWhenProviderRejectsResponseFormat() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"response_format is not supported"}}"""),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody(successBody))
        val content = client().complete(config(), "system", "user", jsonMode = true)
        assertEquals("{\"items\":[]}", content)
        val first = server.takeRequest().body.readUtf8()
        val second = server.takeRequest().body.readUtf8()
        assertTrue(first.contains("response_format"))
        assertFalse(second.contains("response_format"))
        assertFalse(second.contains("\"response_format\":null"))
    }

    @Test
    fun unauthorizedKeyProducesFriendlyError() {
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setBody("""{"error":{"message":"invalid api key"}}"""),
        )
        val error = assertThrows(AiException::class.java) {
            runBlocking { client().complete(config(), "system", "user") }
        }
        assertTrue(error.message.orEmpty().contains("API-ключ"))
        assertFalse(error.message.orEmpty().contains("test-key"))
    }

    @Test
    fun malformedSuccessfulBodyProducesError() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("not-json"))
        val error = assertThrows(AiException::class.java) {
            runBlocking { client().complete(config(), "system", "user") }
        }
        assertTrue(error.message.orEmpty().contains("разобрать"))
    }

    @Test
    fun httpBaseUrlIsRejectedByDefault() {
        server.enqueue(MockResponse().setResponseCode(200).setBody(successBody))
        val httpConfig = config().copy(baseUrl = server.url("/v1").toString().trimEnd('/'))
        val error = assertThrows(AiException::class.java) {
            runBlocking { AiClient().complete(httpConfig, "system", "user") }
        }
        assertTrue(error.message.orEmpty().contains("https://"))
    }

    @Test
    fun buildsChatCompletionsUrlFromDifferentBaseFormats() {
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            AiClient.chatCompletionsUrl("https://api.example.com/v1/"),
        )
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            AiClient.chatCompletionsUrl("https://api.example.com/v1/chat/completions"),
        )
    }

    @Test
    fun gigaChatObtainsTokenAndSendsItAsBearer() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(tokenBody("giga-token")))
        server.enqueue(MockResponse().setResponseCode(200).setBody(successBody))
        val content = gigaClient().complete(
            config = gigaConfig(),
            systemPrompt = "system",
            userPrompt = "user",
            jsonMode = false,
        )
        assertEquals("{\"items\":[]}", content)
        val tokenRequest = server.takeRequest()
        assertEquals("/oauth", tokenRequest.path)
        assertEquals("POST", tokenRequest.method)
        assertEquals("Basic auth-key", tokenRequest.getHeader("Authorization"))
        val rquid = tokenRequest.getHeader("RqUID")
        assertNotNull(rquid)
        assertTrue(
            Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$")
                .matches(rquid.orEmpty()),
        )
        assertTrue(tokenRequest.body.readUtf8().contains("scope=GIGACHAT_API_PERS"))
        val chatRequest = server.takeRequest()
        assertEquals("/v1/chat/completions", chatRequest.path)
        assertEquals("Bearer giga-token", chatRequest.getHeader("Authorization"))
        assertFalse(chatRequest.body.readUtf8().contains("auth-key"))
    }

    @Test
    fun gigaChatRefreshesTokenAfterUnauthorizedResponse() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(tokenBody("first-token")))
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setBody("""{"error":{"message":"token expired"}}"""),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody(tokenBody("second-token")))
        server.enqueue(MockResponse().setResponseCode(200).setBody(successBody))
        val content = gigaClient().complete(
            config = gigaConfig(),
            systemPrompt = "system",
            userPrompt = "user",
            jsonMode = false,
        )
        assertEquals("{\"items\":[]}", content)
        server.takeRequest()
        val firstChat = server.takeRequest()
        assertEquals("Bearer first-token", firstChat.getHeader("Authorization"))
        server.takeRequest()
        val secondChat = server.takeRequest()
        assertEquals("Bearer second-token", secondChat.getHeader("Authorization"))
        assertEquals(4, server.requestCount)
    }

    @Test
    fun gigaChatRejectedAuthorizationDoesNotLeakKey() {
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setBody("""{"message":"credentials doesn't match db data"}"""),
        )
        val error = assertThrows(AiException::class.java) {
            runBlocking { gigaClient().complete(gigaConfig(), "system", "user") }
        }
        assertTrue(error.message.orEmpty().contains("GigaChat"))
        assertFalse(error.message.orEmpty().contains("auth-key"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun localBackendWorksOverHttpWithoutKey() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(successBody))
        val localConfig = config().copy(
            backend = AiBackend.LOCAL,
            apiKey = "",
            baseUrl = server.url("/v1").toString().trimEnd('/'),
        )
        // requireHttps=true по умолчанию: localhost — разрешённое исключение.
        val content = AiClient().complete(localConfig, "system", "user", jsonMode = false)
        assertEquals("{\"items\":[]}", content)
        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        assertNull(request.getHeader("Authorization"))
    }
}
