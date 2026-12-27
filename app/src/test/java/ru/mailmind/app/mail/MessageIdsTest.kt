package ru.mailmind.app.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageIdsTest {
    @Test
    fun onlyRealRfcMessageIdIsStableAcrossFolders() {
        assertEquals("<abc123@example.com>", MessageIds.stable("  <abc123@example.com>  "))
        assertNull(MessageIds.stable("INBOX:42@mailmind.local"))
        assertNull(MessageIds.stable("Archive:7@mailmind.local"))
        assertNull(MessageIds.stable(""))
        assertNull(MessageIds.stable(null))
    }
}
