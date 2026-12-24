package ru.mailmind.app.ai

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.model.AiConfig

class ReplyDraftGeneratorTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun generatesEditableDraftWithoutJsonMode() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"```\nЗдравствуйте! Встречу подтверждаю.\n```"}}]}""",
            ),
        )
        val config = AiConfig(
            baseUrl = server.url("/v1").toString().trimEnd('/'),
            model = "test-model",
            apiKey = "test-key",
            sendBodies = true,
            instructions = "",
        )
        val original = MessageEntity(
            id = 1,
            accountId = 1,
            folder = "INBOX",
            uid = 42,
            messageId = "<original@example.com>",
            fromAddress = "anna@example.com",
            subject = "Встреча",
            bodyText = "Подтвердите встречу в пятницу.",
            receivedAt = 1_700_000_000_000,
        )
        val text = ReplyDraftGenerator(AiClient(requireHttps = false)).generate(config, original)
        assertEquals("Здравствуйте! Встречу подтверждаю.", text)
        val request = server.takeRequest()
        val body = request.body.readUtf8()
        assertFalse("Ответ должен быть обычным текстом, без JSON-режима", body.contains("response_format"))
        assertTrue(body.contains("черновик ответа"))
        assertTrue(body.contains("Подтвердите встречу в пятницу."))
    }
}
