package ru.mailmind.app.mail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlEmailDocumentTest {
    private val raw = """
        <html><head><title>x</title>
        <meta http-equiv="refresh" content="0;url=https://evil.example">
        <script>alert('xss')</script></head>
        <body onload="steal()">
        <p>Письмо</p>
        <img src="https://tracker.example/pixel.gif">
        <iframe src="https://evil.example"></iframe>
        <a href="https://example.com">Ссылка</a>
        </body></html>
    """.trimIndent()

    @Test
    fun blockedByDefaultAllowsOnlyInlineDataImages() {
        val html = HtmlEmailDocument.prepare(raw, allowRemoteImages = false)
        assertTrue(html.contains("img-src data:;"))
        assertFalse(html.contains("img-src data: https:"))
        assertTrue(html.contains("https://tracker.example/pixel.gif"))
        assertTrue(html.contains("https://example.com"))
    }

    @Test
    fun explicitImageModeAllowsRemoteImages() {
        val html = HtmlEmailDocument.prepare(raw, allowRemoteImages = true)
        assertTrue(html.contains("img-src data: https: http:;"))
    }

    @Test
    fun removesActiveAndFramingContentAlways() {
        for (allow in listOf(false, true)) {
            val html = HtmlEmailDocument.prepare(raw, allow)
            assertFalse(html.contains("<script"))
            assertFalse(html.contains("alert("))
            assertFalse(html.contains("onload"))
            assertFalse(html.contains("<iframe"))
            assertFalse(html.contains("http-equiv=\"refresh\""))
            assertTrue(html.contains("Content-Security-Policy"))
        }
    }
}
