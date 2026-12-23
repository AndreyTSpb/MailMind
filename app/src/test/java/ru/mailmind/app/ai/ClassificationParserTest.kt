package ru.mailmind.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.mailmind.app.model.MailCategory

class ClassificationParserTest {
    @Test
    fun parsesCodeFencedJsonWithStringNumbersAndRussianValues() {
        val raw = """
            Вот результат:
            ```json
            {"items":[{"id":"7","importance":"85","category":"Работа","needs_reply":"да",
              "summary":" Сделать отчёт ","reason":"Дедлайн","confidence":"0.92"}]}
            ```
        """.trimIndent()
        val results = ClassificationParser.parse(raw)
        assertEquals(1, results.size)
        val item = results.single()
        assertEquals(7L, item.id)
        assertEquals(85, item.importance)
        assertEquals(MailCategory.WORK, item.category)
        assertTrue(item.needsReply)
        assertEquals("Сделать отчёт", item.summary)
        assertEquals("Дедлайн", item.reason)
        assertEquals(0.92, item.confidence, 0.0001)
    }

    @Test
    fun acceptsDirectArrayAndFallbackSummary() {
        val raw = """[{"id":12,"category":"bills","importance":90,"needs_reply":false}]"""
        val results = ClassificationParser.parse(raw, mapOf(12L to "Счёт из банка"))
        val item = results.single()
        assertEquals(12L, item.id)
        assertEquals(MailCategory.BILLS, item.category)
        assertEquals(90, item.importance)
        assertEquals("Счёт из банка", item.summary)
        assertFalse(item.needsReply)
    }

    @Test
    fun clampsValuesAndFallsBackToOtherCategory() {
        val raw = """
            {"messages":[{"id":1,"importance":200,"category":"неизвестно","needs_reply":"нет",
            "confidence":150,"summary":""}]}
        """.trimIndent()
        val item = ClassificationParser.parse(raw, mapOf(1L to "Запасная суть")).single()
        assertEquals(100, item.importance)
        assertEquals(MailCategory.OTHER, item.category)
        assertFalse(item.needsReply)
        assertEquals(1.0, item.confidence, 0.0001)
        assertEquals("Запасная суть", item.summary)
    }

    @Test
    fun supportsPriorityScaleAndDuplicateIds() {
        val raw = """
            {"results":[
              {"id":3,"priority":5,"category":"work"},
              {"id":3,"priority":1,"category":"spam"}
            ]}
        """.trimIndent()
        val results = ClassificationParser.parse(raw)
        assertEquals(1, results.size)
        assertEquals(100, results.single().importance)
        assertEquals(MailCategory.WORK, results.single().category)
    }

    @Test
    fun missingConfidenceUsesConservativeDefault() {
        val item = ClassificationParser.parse("""{"items":[{"id":1,"category":"other"}]}""").single()
        assertEquals(0.7, item.confidence, 0.0001)
    }

    @Test
    fun lowImportanceIsNotScaledUp() {
        val low = ClassificationParser.parse(
            """{"items":[{"id":1,"importance":1,"category":"promo"}]}""",
        ).single()
        assertEquals(1, low.importance)
        val zero = ClassificationParser.parse(
            """{"items":[{"id":2,"importance":0,"category":"spam"}]}""",
        ).single()
        assertEquals(0, zero.importance)
    }

    @Test
    fun invalidResponseThrows() {
        assertThrows(AiResponseException::class.java) {
            ClassificationParser.parse("это не JSON")
        }
        assertThrows(AiResponseException::class.java) {
            ClassificationParser.parse("")
        }
        assertThrows(AiResponseException::class.java) {
            ClassificationParser.parse("{\"items\":[")
        }
    }

    @Test
    fun skipsItemsWithoutId() {
        val raw = """{"items":[{"category":"work","importance":50},{"id":2,"category":"promo"}]}"""
        val results = ClassificationParser.parse(raw)
        assertEquals(listOf(2L), results.map { it.id })
    }
}
