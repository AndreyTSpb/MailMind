package ru.mailmind.app.ai

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.mailmind.app.model.AiBackend

class AiEndpointPolicyTest {
    @Test
    fun cloudBackendsRequireHttps() {
        assertNull(AiEndpointPolicy.validate("https://api.deepseek.com/v1", AiBackend.OPENAI_COMPATIBLE))
        assertNotNull(AiEndpointPolicy.validate("http://api.deepseek.com/v1", AiBackend.OPENAI_COMPATIBLE))
        assertNotNull(AiEndpointPolicy.validate("http://localhost:8080/v1", AiBackend.OPENAI_COMPATIBLE))
        assertNull(AiEndpointPolicy.validate("https://api.giga.chat/v1", AiBackend.GIGACHAT))
        assertNotNull(AiEndpointPolicy.validate("http://api.giga.chat/v1", AiBackend.GIGACHAT))
    }

    @Test
    fun localBackendAllowsHttpOnlyForLocalHosts() {
        for (url in listOf(
            "http://localhost:8080/v1",
            "http://127.0.0.1:8080/v1",
            "http://10.0.2.2:8080/v1",
            "http://192.168.1.50:8080/v1",
            "http://172.20.1.5:11434/v1",
            "http://nas:8080/v1",
            "http://my-pc.local:8080/v1",
            "https://192.168.1.50:8443/v1",
        )) {
            assertNull("Ожидался допустимый адрес $url", AiEndpointPolicy.validate(url, AiBackend.LOCAL))
        }
        assertNotNull(AiEndpointPolicy.validate("http://example.com:8080/v1", AiBackend.LOCAL))
        assertNotNull(AiEndpointPolicy.validate("http://8.8.8.8:8080/v1", AiBackend.LOCAL))
        assertNotNull(AiEndpointPolicy.validate("ftp://192.168.1.50/v1", AiBackend.LOCAL))
        assertNotNull(AiEndpointPolicy.validate("", AiBackend.LOCAL))
        assertNotNull(AiEndpointPolicy.validate("192.168.1.50:8080/v1", AiBackend.LOCAL))
    }

    @Test
    fun isLocalHostRecognizesPrivateRangesAndRejectsPublicHosts() {
        assertTrue(AiEndpointPolicy.isLocalHost("localhost"))
        assertTrue(AiEndpointPolicy.isLocalHost("192.168.0.10"))
        assertTrue(AiEndpointPolicy.isLocalHost("10.1.2.3"))
        assertTrue(AiEndpointPolicy.isLocalHost("172.31.255.255"))
        assertTrue(AiEndpointPolicy.isLocalHost("100.100.1.1"))
        assertTrue(AiEndpointPolicy.isLocalHost("device.local"))
        assertTrue(AiEndpointPolicy.isLocalHost("::1"))
        assertTrue(!AiEndpointPolicy.isLocalHost("8.8.8.8"))
        assertTrue(!AiEndpointPolicy.isLocalHost("172.32.0.1"))
        assertTrue(!AiEndpointPolicy.isLocalHost("192.168.1.999"))
        assertTrue(!AiEndpointPolicy.isLocalHost("api.example.com"))
    }
}
