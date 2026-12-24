package ru.mailmind.app.mail

import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.mail.AuthenticationFailedException
import javax.net.ssl.SSLException

open class MailException(message: String, cause: Throwable? = null) : Exception(message, cause)

object MailErrors {
    fun userMessage(error: Throwable): String {
        if (error is MailException) return error.message ?: "Ошибка почтового сервера."
        val chain = generateSequence(error) { it.cause }.toList()
        val text = chain.mapNotNull { it.message }.joinToString(" | ").lowercase()
        return when {
            error is UnknownHostException || text.contains("unknownhost") ->
                "Не удалось найти почтовый сервер. Проверьте адрес сервера и подключение к интернету."
            error is SocketTimeoutException || text.contains("timed out") || text.contains("timeout") ->
                "Почтовый сервер не ответил вовремя. Попробуйте позже."
            error is SSLException || text.contains("sslhandshake") || text.contains("certificate") ->
                "Не удалось установить защищённое соединение с сервером (SSL/TLS)."
            text.contains("starttls") ->
                "Сервер не поддерживает STARTTLS. Выберите SSL/TLS или другой порт."
            text.contains("application-specific password") || text.contains("app password") ->
                "Gmail требует пароль приложения. Включите двухфакторную аутентификацию и создайте пароль приложения."
            text.contains("imap") && (text.contains("disabled") || text.contains("not enabled") || text.contains("запрещ")) ->
                "Доступ по IMAP отключён в настройках почтового ящика. Включите его и повторите."
            error is AuthenticationFailedException ||
                text.contains("authenticationfailed") ||
                text.contains("invalid credentials") ||
                text.contains("login failed") ||
                text.contains("authentication failed") ||
                text.contains("auth failed") ||
                text.contains("web login required") ->
                "Не удалось войти в почтовый ящик. Проверьте адрес и пароль для внешнего приложения: " +
                    "Mail.ru, Gmail и Яндекс не принимают основной пароль."
            text.contains("too many") && (text.contains("login") || text.contains("attempt")) ->
                "Слишком много попыток входа. Подождите несколько минут и повторите."
            text.contains("too many connections") || text.contains("connection limit") ->
                "Почтовый сервер временно ограничил число подключений. Подождите минуту и повторите."
            error is ConnectException || text.contains("connection refused") || text.contains("couldn't connect") ->
                "Не удалось подключиться к серверу. Проверьте адрес и порт."
            error is SocketException ||
                text.contains("connection reset") ||
                text.contains("connection abort") ||
                text.contains("broken pipe") ||
                text.contains("problems with connection") ||
                text.contains("connection failure") ||
                text.contains("connection closed") ||
                text.contains("unexpected end of stream") ||
                text.contains("* bye") ->
                "Соединение с почтовым сервером внезапно прервано. Подождите немного и повторите."
            else -> {
                val message = chain.firstNotNullOfOrNull { it.message?.takeIf(String::isNotBlank) }
                if (message == null) "Ошибка почтового сервера." else "Ошибка почтового сервера: ${message.take(300)}"
            }
        }
    }

    /** Обрыв соединения или таймаут, после которого имеет смысл один повтор. */
    fun isTransientConnectionError(error: Throwable?): Boolean {
        if (error == null) return false
        val chain = generateSequence(error) { it.cause }.toList()
        if (chain.any { it is SocketException || it is SocketTimeoutException }) return true
        val text = chain.mapNotNull { it.message }.joinToString(" | ").lowercase()
        return TRANSIENT_MARKERS.any { text.contains(it) }
    }

    private val TRANSIENT_MARKERS = listOf(
        "connection reset",
        "connection abort",
        "broken pipe",
        "problems with connection",
        "connection failure",
        "connection closed",
        "unexpected end of stream",
        "timed out",
        "timeout",
        "socketexception",
        "* bye",
    )
}
