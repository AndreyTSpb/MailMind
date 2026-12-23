package ru.mailmind.app.model

object Validation {
    private val email = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

    fun isValidEmail(value: String): Boolean = email.matches(value.trim())

    fun splitRecipients(value: String): List<String> =
        value.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

    fun areValidRecipients(value: String): Boolean {
        val recipients = splitRecipients(value)
        return recipients.isNotEmpty() && recipients.all(::isValidEmail)
    }
}
