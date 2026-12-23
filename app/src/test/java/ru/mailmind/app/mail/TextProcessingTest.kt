package ru.mailmind.app.mail

import org.junit.Assert.assertEquals
import org.junit.Test

class TextProcessingTest {
    @Test
    fun htmlToTextRemovesScriptsStylesAndFormatting() {
        val html = """
            <html><head><style>p { color: red; }</style></head>
            <body>
              <p>Привет, <b>мир</b>!</p>
              <script>alert('x')</script>
              <p>Второй &amp; абзац&nbsp;</p>
            </body></html>
        """.trimIndent()
        val text = TextProcessing.prepareBody(null, html)
        assertEquals("Привет, мир!\n\nВторой & абзац", text)
    }

    @Test
    fun decodesNamedAndNumericEntities() {
        assertEquals("A ' B A «x»", TextProcessing.decodeEntities("A &#39; B &#x41; &laquo;x&raquo;"))
    }

    @Test
    fun plainTextHasPriorityOverHtml() {
        assertEquals(
            "Обычный текст",
            TextProcessing.prepareBody("Обычный текст", "<p>HTML-версия</p>"),
        )
    }

    @Test
    fun emptyPlainFallsBackToHtml() {
        assertEquals(
            "HTML-версия",
            TextProcessing.prepareBody("   ", "<html><body><p>HTML-версия</p></body></html>"),
        )
    }

    @Test
    fun stripsQuotedPreviousConversation() {
        val text = """
            Привет!
            Нужно обсудить отчёт.

            От: Иван Иванов
            Отправлено: вчера
            Старое сообщение
        """.trimIndent()
        assertEquals("Привет!\nНужно обсудить отчёт.", TextProcessing.prepareBody(text))
    }

    @Test
    fun stripsQuotedLinesStartingWithAngleBracket() {
        val text = "Новый ответ\n\n> Старая цитата\n> Ещё цитата"
        assertEquals("Новый ответ", TextProcessing.prepareBody(text))
    }

    @Test
    fun snippetCollapsesWhitespaceAndTruncates() {
        assertEquals("a b c", TextProcessing.makeSnippet("a\nb   c", "Тема"))
        val snippet = TextProcessing.makeSnippet("x".repeat(300), "Тема", limit = 20)
        assertEquals(21, snippet.length)
        assertEquals('…', snippet.last())
    }

    @Test
    fun searchTextIsLowercased() {
        assertEquals("иван\nтема\nтекст", TextProcessing.makeSearchText("Иван", "Тема", "Текст"))
    }
}
