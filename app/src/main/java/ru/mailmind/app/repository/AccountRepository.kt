package ru.mailmind.app.repository

import kotlinx.coroutines.flow.Flow
import ru.mailmind.app.data.AccountDao
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.data.SecretKeys
import ru.mailmind.app.data.SecretStore
import ru.mailmind.app.model.AccountConnection

class AccountException(message: String) : Exception(message)

data class NewAccountDraft(
    val connection: AccountConnection,
    val password: String,
)

class AccountRepository(
    private val dao: AccountDao,
    private val secrets: SecretStore,
) {
    fun observeAccounts(): Flow<List<AccountEntity>> = dao.observeAll()

    suspend fun accounts(): List<AccountEntity> = dao.getAll()

    suspend fun getAccount(id: Long): AccountEntity? = dao.getById(id)

    suspend fun getByEmail(email: String): AccountEntity? = dao.getByEmail(email.trim().lowercase())

    suspend fun addAccount(draft: NewAccountDraft): Long {
        val connection = draft.connection
        val email = connection.email.trim().lowercase()
        if (email.isBlank() || !email.contains('@')) throw AccountException("Укажите корректный адрес почты.")
        if (draft.password.isBlank()) throw AccountException("Укажите пароль приложения.")
        if (dao.getByEmail(email) != null) throw AccountException("Этот ящик уже добавлен.")
        val entity = AccountEntity(
            email = email,
            displayName = connection.displayName.trim().ifBlank { email.substringBefore('@') },
            provider = connection.provider.name,
            imapHost = connection.imapHost.trim(),
            imapPort = connection.imapPort,
            imapSecurity = connection.imapSecurity.name,
            smtpHost = connection.smtpHost.trim(),
            smtpPort = connection.smtpPort,
            smtpSecurity = connection.smtpSecurity.name,
            createdAt = System.currentTimeMillis(),
        )
        val id = try {
            dao.insert(entity)
        } catch (e: Exception) {
            if (dao.getByEmail(email) != null) throw AccountException("Этот ящик уже добавлен.")
            throw AccountException("Не удалось сохранить ящик: ${e.message ?: "ошибка базы данных"}")
        }
        try {
            secrets.put(SecretKeys.accountPassword(id), draft.password.trim())
        } catch (e: Exception) {
            dao.deleteById(id)
            throw AccountException("Не удалось сохранить пароль в защищённом хранилище устройства.")
        }
        return id
    }

    suspend fun deleteAccount(id: Long) {
        dao.deleteById(id)
        secrets.remove(SecretKeys.accountPassword(id))
    }

    fun password(id: Long): String? = secrets.get(SecretKeys.accountPassword(id))

    suspend fun updateSyncState(id: Long, error: String?) {
        dao.updateSyncState(id, System.currentTimeMillis(), error)
    }
}
