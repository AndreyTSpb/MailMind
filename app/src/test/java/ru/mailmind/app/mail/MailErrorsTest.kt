package ru.mailmind.app.mail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.mail.AuthenticationFailedException
import javax.mail.MessagingException

class MailErrorsTest {
    @Test
    fun connectionResetIsFriendlyAndTransient() {
        val cause = SocketException("Connection reset")
        val error = MailException(MailErrors.userMessage(cause), cause)
        val text = MailErrors.userMessage(error)
        assertTrue(text.contains("прервано"))
        assertTrue(MailErrors.isTransientConnectionError(error))
    }

    @Test
    fun yandexByeIsTransient() {
        val error = MessagingException("* BYE problems with connection")
        assertTrue(MailErrors.userMessage(error).contains("прервано"))
        assertTrue(MailErrors.isTransientConnectionError(error))
    }

    @Test
    fun timeoutIsTransient() {
        assertTrue(MailErrors.isTransientConnectionError(SocketTimeoutException("Read timed out")))
    }

    @Test
    fun authenticationErrorIsNotTransient() {
        val error = AuthenticationFailedException("Invalid credentials")
        assertFalse(MailErrors.isTransientConnectionError(error))
        assertTrue(MailErrors.userMessage(error).contains("Не удалось войти"))
    }
}
