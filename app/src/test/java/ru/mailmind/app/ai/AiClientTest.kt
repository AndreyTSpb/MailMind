package ru.mailmind.app.ai

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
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
}
