package ru.mailmind.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.mailmind.app.model.AiBackend

class AiPresetsTest {
    @Test
    fun presetsCoverCloudGigaChatAndLocalBackends() {
        assertEquals(AiBackend.GIGACHAT, AiPresets.byId("gigachat").backend)
        assertEquals("https://api.giga.chat/v1", AiPresets.byId("gigachat").baseUrl)
        val aiStudio = AiPresets.byId("gigachat-ai-studio")
        assertEquals(AiBackend.OPENAI_COMPATIBLE, aiStudio.backend)
        assertEquals("https://api.aistudio.giga.chat/v1", aiStudio.baseUrl)
        assertEquals("GigaChat-4-708B-A41B", aiStudio.model)
        assertTrue(aiStudio.keyRequired)
        assertEquals(AiBackend.LOCAL, AiPresets.byId("local").backend)
        assertFalse(AiPresets.byId("local").keyRequired)
        assertTrue(AiPresets.byId("deepseek").keyRequired)
        assertEquals(AiPresets.all.size, AiPresets.all.map { it.id }.toSet().size)
    }
}
