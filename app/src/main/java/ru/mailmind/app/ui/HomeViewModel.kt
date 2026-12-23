package ru.mailmind.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import ru.mailmind.app.AppContainer
import ru.mailmind.app.data.AccountEntity

class HomeViewModel(container: AppContainer) : ViewModel() {
    /** null означает, что первый запрос в Room ещё не завершился. */
    val accounts: StateFlow<List<AccountEntity>?> = container.accountRepository.observeAccounts()
        .map<List<AccountEntity>, List<AccountEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}
