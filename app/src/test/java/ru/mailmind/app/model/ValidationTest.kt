package ru.mailmind.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidationTest {
    @Test
    fun validatesEmail() {
        assertTrue(Validation.isValidEmail("user@example.com"))
        assertTrue(Validation.isValidEmail(" user@почта.рф "))
        assertFalse(Validation.isValidEmail("user@example"))
        assertFalse(Validation.isValidEmail("user.example.com"))
        assertFalse(Validation.isValidEmail(""))
        assertFalse(Validation.isValidEmail("two@@example.com"))
    }

    @Test
    fun splitsAndValidatesRecipientLists() {
        assertEquals(
            listOf("a@example.com", "b@example.com"),
            Validation.splitRecipients("a@example.com, b@example.com;"),
        )
        assertTrue(Validation.areValidRecipients("a@example.com; b@example.com"))
        assertFalse(Validation.areValidRecipients("a@example.com, not-an-email"))
        assertFalse(Validation.areValidRecipients("  "))
    }
}
