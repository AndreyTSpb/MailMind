package ru.mailmind.app.ui.agent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.mailmind.app.AppContainer
import ru.mailmind.app.data.CategoryCount
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.repository.AgentRepository
import ru.mailmind.app.repository.MailRepository

@OptIn(ExperimentalCoroutinesApi::class)
class AgentViewModel(private val container: AppContainer) : ViewModel() {
    private val settings = container.settingsStore
    private val mailRepository = container.mailRepository
    private val agentRepository = container.agentRepository
    private val accountRepository = container.accountRepository

    val accountCount: StateFlow<Int> = accountRepository.observeAccounts()
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val unclassifiedCount: StateFlow<Int> = sumPerAccount { accountId ->
        mailRepository.observeUnclassifiedCount(accountId, MailRepository.INBOX)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val localClassifiedCount: StateFlow<Int> = sumPerAccount { accountId ->
        mailRepository.observeLocalClassifiedCount(accountId, MailRepository.INBOX)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val categoryCounts: StateFlow<Map<MailCategory, Int>> =
        accountRepository.observeAccounts()
            .flatMapLatest { accounts ->
                if (accounts.isEmpty()) {
                    flowOf(emptyMap<MailCategory, Int>())
                } else {
                    combine(
                        accounts.map { account ->
                            mailRepository.observeCategoryCounts(account.id, MailRepository.INBOX)
                        },
                    ) { arrays: Array<List<CategoryCount>> ->
                        val totals = mutableMapOf<MailCategory, Int>()
                        for (counts in arrays) {
                            for (item in counts) {
                                val category = MailCategory.fromKey(item.category) ?: continue
                                totals[category] = (totals[category] ?: 0) + item.count
                            }
                        }
                        totals.toMap()
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val autoProcess = MutableStateFlow(settings.autoProcess())
    val autoSort = MutableStateFlow(settings.autoSort())
    val aiActive = MutableStateFlow(settings.isAiActive())
    val aiModel = MutableStateFlow(settings.aiModel())
    val processing = MutableStateFlow(false)
    val statusMessage = MutableStateFlow<String?>(null)
    val errorMessage = MutableStateFlow<String?>(null)
    val undoAvailable = MutableStateFlow(hasUndoRecord())

    private fun hasUndoRecord(): Boolean =
        settings.lastAutoSortAccountId() != null && settings.lastAutoSortMessageIds().isNotEmpty()

    private fun refreshUndoAvailable() {
        undoAvailable.value = hasUndoRecord()
    }

    private fun sumPerAccount(selector: (Long) -> Flow<Int>): Flow<Int> =
        accountRepository.observeAccounts().flatMapLatest { accounts ->
            if (accounts.isEmpty()) {
                flowOf(0)
            } else {
                combine(accounts.map { selector(it.id) }) { values: Array<Int> -> values.sum() }
            }
        }

    fun reloadSettings() {
        autoProcess.value = settings.autoProcess()
        autoSort.value = settings.autoSort()
        aiActive.value = settings.isAiActive()
        aiModel.value = settings.aiModel()
        refreshUndoAvailable()
    }

    fun setAutoProcess(value: Boolean) {
        settings.setAutoProcess(value)
        autoProcess.value = value
    }

    fun setAutoSort(value: Boolean) {
        settings.setAutoSort(value)
        autoSort.value = value
    }

    /** Разбирает ожидающие письма во всех подключённых ящиках. */
    fun processNow() {
        if (processing.value) return
        processing.value = true
        errorMessage.value = null
        statusMessage.value = null
        viewModelScope.launch {
            try {
                val accounts = accountRepository.accounts()
                var processed = 0
                var moved = 0
                var failed = 0
                val errors = mutableListOf<String>()
                for (account in accounts) {
                    val result = agentRepository.processPending(
                        accountId = account.id,
                        limit = AgentRepository.PROCESS_LIMIT,
                        autoSort = autoSort.value && aiActive.value,
                    )
                    processed += result.processed
                    moved += result.moved
                    failed += result.failed
                    result.error?.let { errors += "${account.email}: $it" }
                }
                errorMessage.value = errors.takeIf { it.isNotEmpty() }?.joinToString("\n")
                statusMessage.value = when {
                    accounts.isEmpty() -> "Нет подключённых ящиков."
                    processed == 0 && moved == 0 && errors.isEmpty() -> "Нет писем для разбора."
                    else -> buildString {
                        append("Обработано писем: $processed")
                        if (moved > 0) append(", перенесено: $moved")
                        if (failed > 0) append(", не удалось: $failed")
                        append(".")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusMessage.value = null
                errorMessage.value = e.message ?: "Не удалось обработать почту."
            } finally {
                processing.value = false
                refreshUndoAvailable()
            }
        }
    }

    /**
     * Однократно раскладывает по папкам письма, которые ИИ уже разметил.
     * Полезно после включения автосортировки или для ящика, который не был активным.
     */
    fun applySortToAllAccounts() {
        if (processing.value) return
        processing.value = true
        errorMessage.value = null
        statusMessage.value = null
        viewModelScope.launch {
            try {
                val accounts = accountRepository.accounts()
                var moved = 0
                val errors = mutableListOf<String>()
                for (account in accounts) {
                    val result = agentRepository.applyAutoSortToClassified(account.id)
                    moved += result.moved
                    result.error?.let { errors += "${account.email}: $it" }
                }
                errorMessage.value = errors.takeIf { it.isNotEmpty() }?.joinToString("\n")
                statusMessage.value = when {
                    accounts.isEmpty() -> "Нет подключённых ящиков."
                    moved == 0 && errors.isEmpty() -> "Нет подходящих размеченных писем."
                    else -> "Разложено по папкам: $moved."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusMessage.value = null
                errorMessage.value = e.message ?: "Не удалось разложить письма."
            } finally {
                processing.value = false
                refreshUndoAvailable()
            }
        }
    }

    /** Возвращает во «Входящие» последнюю партию, перенесённую автосортировкой. */
    fun undoLastAutoSort() {
        if (processing.value) return
        processing.value = true
        errorMessage.value = null
        statusMessage.value = null
        viewModelScope.launch {
            try {
                val result = agentRepository.undoLastAutoSort()
                if (result.error != null) {
                    statusMessage.value = null
                    errorMessage.value = result.error
                } else {
                    statusMessage.value = when {
                        result.moved == 0 && result.failed == 0 ->
                            "Возвращать нечего: эти письма уже не найдены."
                        result.failed > 0 ->
                            "Возвращено во «Входящие»: ${result.moved}. Не найдено: ${result.failed}."
                        else -> "Возвращено во «Входящие»: ${result.moved}."
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusMessage.value = null
                errorMessage.value = e.message ?: "Не удалось вернуть письма во «Входящие»."
            } finally {
                processing.value = false
                refreshUndoAvailable()
            }
        }
    }
}
