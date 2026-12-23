package ru.mailmind.app.mail

import ru.mailmind.app.model.AccountConnection
import ru.mailmind.app.model.ConnectionSecurity
import ru.mailmind.app.model.MailProvider
import ru.mailmind.app.model.toMailProvider

data class ServerPreset(
    val imapHost: String,
    val imapPort: Int,
    val smtpHost: String,
    val smtpPort: Int,
    val security: ConnectionSecurity = ConnectionSecurity.SSL_TLS,
)

data class ProviderHint(
    val instruction: String,
    val helpUrl: String,
    val appPasswordUrl: String? = null,
)

object ProviderCatalog {
    private val presets = mapOf(
        MailProvider.MAIL_RU to ServerPreset(
            imapHost = "imap.mail.ru",
            imapPort = 993,
            smtpHost = "smtp.mail.ru",
            smtpPort = 465,
        ),
        MailProvider.GMAIL to ServerPreset(
            imapHost = "imap.gmail.com",
            imapPort = 993,
            smtpHost = "smtp.gmail.com",
            smtpPort = 465,
        ),
        MailProvider.YANDEX to ServerPreset(
            imapHost = "imap.yandex.ru",
            imapPort = 993,
            smtpHost = "smtp.yandex.ru",
            smtpPort = 465,
        ),
    )

    val hints: Map<MailProvider, ProviderHint> = mapOf(
        MailProvider.MAIL_RU to ProviderHint(
            instruction = "Включите доступ по IMAP и создайте пароль для внешнего приложения. " +
                "Обычный пароль от почты для входа не подойдёт.",
            helpUrl = "https://help.mail.ru/mail/login/mailer/",
            appPasswordUrl = "https://help.mail.ru/mail/login/mailer/",
        ),
        MailProvider.GMAIL to ProviderHint(
            instruction = "Включите двухфакторную аутентификацию, затем создайте пароль приложения " +
                "из 16 символов. Обычный пароль Google для IMAP/SMTP не подойдёт.",
            helpUrl = "https://support.google.com/mail/answer/7126229",
            appPasswordUrl = "https://myaccount.google.com/apppasswords",
        ),
        MailProvider.YANDEX to ProviderHint(
            instruction = "В настройках Яндекс Почты включите IMAP и «Пароли приложений и OAuth-токены», " +
                "затем создайте пароль приложения для почтовой программы.",
            helpUrl = "https://yandex.ru/support/yandex-360/customers/mail/ru/mail-clients/others.html",
            appPasswordUrl = "https://id.yandex.ru/security/app-passwords",
        ),
        MailProvider.OTHER to ProviderHint(
            instruction = "Укажите адреса и порты IMAP/SMTP вашего провайдера. " +
                "Для большинства современных серверов используется SSL/TLS.",
            helpUrl = "",
        ),
    )

    fun preset(provider: MailProvider): ServerPreset? = presets[provider]

    fun detectProvider(email: String): MailProvider = email.toMailProvider()

    fun hint(provider: MailProvider): ProviderHint = hints[provider] ?: hints.getValue(MailProvider.OTHER)

    fun connectionFor(
        email: String,
        displayName: String,
        provider: MailProvider,
        imapHost: String,
        imapPort: Int,
        imapSecurity: ConnectionSecurity,
        smtpHost: String,
        smtpPort: Int,
        smtpSecurity: ConnectionSecurity,
    ): AccountConnection = AccountConnection(
        email = email.trim(),
        displayName = displayName.trim().ifBlank { email.trim().substringBefore('@') },
        provider = provider,
        imapHost = imapHost.trim(),
        imapPort = imapPort,
        imapSecurity = imapSecurity,
        smtpHost = smtpHost.trim(),
        smtpPort = smtpPort,
        smtpSecurity = smtpSecurity,
    )
}
