package ru.mailmind.app.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSortPolicyTest {
    @Test
    fun lowImportancePromoIsEligible() {
        assertTrue(AutoSortPolicy.isEligible(MailCategory.PROMO, 10, false, 0.9))
    }

    @Test
    fun importantOrReplyRequiredMailStaysInInbox() {
        assertFalse(AutoSortPolicy.isEligible(MailCategory.WORK, 70, false, 0.9))
        assertFalse(AutoSortPolicy.isEligible(MailCategory.WORK, 55, true, 0.9))
    }

    @Test
    fun spamIsNeverAutoSorted() {
        assertFalse(AutoSortPolicy.isEligible(MailCategory.SPAM, 0, false, 1.0))
    }

    @Test
    fun lowConfidenceIsNotAutoSorted() {
        assertFalse(AutoSortPolicy.isEligible(MailCategory.BILLS, 40, false, 0.74))
        assertTrue(AutoSortPolicy.isEligible(MailCategory.BILLS, 40, false, 0.75))
    }
}
