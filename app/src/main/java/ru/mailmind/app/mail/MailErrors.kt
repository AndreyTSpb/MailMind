package ru.mailmind.app.mail

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.mail.AuthenticationFailedException
import javax.net.ssl.SSLException

class MailException(message: String, cause: Throwable? = null) : Exception(message, cause)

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
            error is ConnectException || text.contains("connection refused") || text.contains("couldn't connect") ->
                "Не удалось подключиться к серверу. Проверьте адрес и порт."
            else -> {
                val message = chain.firstNotNullOfOrNull { it.message?.takeIf(String::isNotBlank) }
                if (message == null) "Ошибка почтового сервера." else "Ошибка почтового сервера: ${message.take(300)}"
            }
        }
    }
}
