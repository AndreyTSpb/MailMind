@file:OptIn(ExperimentalMaterial3Api::class)

package ru.mailmind.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import ru.mailmind.app.AppContainer
import ru.mailmind.app.MailMindApp
import ru.mailmind.app.ui.accounts.AddAccountScreen
import ru.mailmind.app.ui.accounts.AddAccountViewModel
import ru.mailmind.app.ui.agent.AgentScreen
import ru.mailmind.app.ui.agent.AgentViewModel
import ru.mailmind.app.ui.mail.ComposeScreen
import ru.mailmind.app.ui.mail.ComposePrefills
import ru.mailmind.app.ui.mail.ComposeViewModel
import ru.mailmind.app.ui.mail.MailScreen
import ru.mailmind.app.ui.mail.MailViewModel
import ru.mailmind.app.ui.mail.MessageScreen
import ru.mailmind.app.ui.mail.MessageViewModel
import ru.mailmind.app.ui.settings.SettingsScreen
import ru.mailmind.app.ui.settings.SettingsViewModel

@Composable
fun MailMindRoot() {
    val context = LocalContext.current
    val container = remember {
        (context.applicationContext as MailMindApp).container
    }
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            HomeRoute(
                container = container,
                onAddAccount = { navController.navigate("addAccount") },
                onOpenMessage = { id -> navController.navigate("message/$id") },
                onCompose = { navController.navigate("compose") },
                onEditDraft = { id -> navController.navigate("draft/$id") },
                onOpenDiagnostics = { navController.navigate("diagnostics") },
            )
        }
        composable("diagnostics") {
            val diagnosticsViewModel: DiagnosticsViewModel = viewModel(
                factory = viewModelFactory { DiagnosticsViewModel(container) },
            )
            DiagnosticsScreen(
                viewModel = diagnosticsViewModel,
                onBack = { navController.popBackStack() },
            )
        }
        composable("addAccount") {
            AddAccountScreen(
                container = container,
                onBack = { navController.popBackStack() },
                onDone = { navController.popBackStack() },
            )
        }
        composable(
            route = "message/{messageId}",
            arguments = listOf(navArgument("messageId") { type = NavType.LongType }),
        ) { entry ->
            val messageId = entry.arguments?.getLong("messageId") ?: 0L
            MessageScreen(
                container = container,
                messageId = messageId,
                onBack = { navController.popBackStack() },
                onReply = { to, subject, inReplyTo ->
                    navController.navigate(
                        "compose?to=${Uri.encode(to)}&subject=${Uri.encode(subject)}" +
                            "&inReplyTo=${Uri.encode(inReplyTo)}",
                    )
                },
                onReplyAll = { to, cc, subject, inReplyTo ->
                    navController.navigate(
                        "compose?to=${Uri.encode(to)}&cc=${Uri.encode(cc)}" +
                            "&subject=${Uri.encode(subject)}&inReplyTo=${Uri.encode(inReplyTo)}",
                    )
                },
                onForward = { subject, body ->
                    val token = ComposePrefills.put(body)
                    navController.navigate(
                        "compose?subject=${Uri.encode(subject)}&prefill=$token",
                    )
                },
            )
        }
        composable(
            route = "compose?to={to}&subject={subject}&inReplyTo={inReplyTo}&cc={cc}&prefill={prefill}",
            arguments = listOf(
                navArgument("to") {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument("subject") {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument("inReplyTo") {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument("cc") {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument("prefill") {
                    type = NavType.StringType
                    defaultValue = ""
                },
            ),
        ) { entry ->
            ComposeScreen(
                container = container,
                initialTo = entry.arguments?.getString("to").orEmpty(),
                initialCc = entry.arguments?.getString("cc").orEmpty(),
                initialBody = remember(entry) {
                    ComposePrefills.take(entry.arguments?.getString("prefill").orEmpty()).orEmpty()
                },
                initialSubject = entry.arguments?.getString("subject").orEmpty(),
                inReplyTo = entry.arguments?.getString("inReplyTo").orEmpty(),
                onBack = { navController.popBackStack() },
                onSent = { navController.popBackStack() },
            )
        }
        composable(
            route = "draft/{draftId}",
            arguments = listOf(navArgument("draftId") { type = NavType.LongType }),
        ) { entry ->
            val draftId = entry.arguments?.getLong("draftId")
            ComposeScreen(
                container = container,
                initialTo = "",
                initialSubject = "",
                inReplyTo = "",
                onBack = { navController.popBackStack() },
                onSent = { navController.popBackStack() },
                initialDraftId = draftId,
            )
        }
    }
}

@Composable
private fun HomeRoute(
    container: AppContainer,
    onAddAccount: () -> Unit,
    onOpenMessage: (Long) -> Unit,
    onCompose: () -> Unit,
    onEditDraft: (Long) -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val context = LocalContext.current
    val homeViewModel: HomeViewModel = viewModel(factory = viewModelFactory { HomeViewModel(container) })
    val accounts by homeViewModel.accounts.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { }
    LaunchedEffect(accounts) {
        val list = accounts
        if (list != null && list.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val settings = container.settingsStore
            if (settings.notificationsEnabled() && !settings.notificationPermissionAsked()) {
                settings.setNotificationPermissionAsked(true)
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
    LaunchedEffect(accounts?.size) {
        // После добавления первого ящика запускаем push-службу, не дожидаясь
        // повторного onStart активности.
        if (!accounts.isNullOrEmpty()) {
            container.applyIdleSyncSetting()
        }
    }
    when {
        accounts == null -> Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            LoadingScreen()
        }
        accounts!!.isEmpty() -> OnboardingScreen(onAddAccount = onAddAccount)
        else -> MainTabs(
            container = container,
            onAddAccount = onAddAccount,
            onOpenMessage = onOpenMessage,
            onCompose = onCompose,
            onEditDraft = onEditDraft,
            onOpenDiagnostics = onOpenDiagnostics,
        )
    }
}

@Composable
private fun MainTabs(
    container: AppContainer,
    onAddAccount: () -> Unit,
    onOpenMessage: (Long) -> Unit,
    onCompose: () -> Unit,
    onEditDraft: (Long) -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val mailViewModel: MailViewModel = viewModel(factory = viewModelFactory { MailViewModel(container) })
    val agentViewModel: AgentViewModel = viewModel(factory = viewModelFactory { AgentViewModel(container) })
    val settingsViewModel: SettingsViewModel = viewModel(factory = viewModelFactory { SettingsViewModel(container) })

    LaunchedEffect(selectedTab) {
        when (selectedTab) {
            1 -> agentViewModel.reloadSettings()
            2 -> settingsViewModel.reload()
            else -> Unit
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Filled.Email, contentDescription = null) },
                    label = { Text("Почта") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Filled.Star, contentDescription = null) },
                    label = { Text("ИИ") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    label = { Text("Настройки") },
                )
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (selectedTab) {
                0 -> MailScreen(
                    viewModel = mailViewModel,
                    onOpenMessage = onOpenMessage,
                    onCompose = onCompose,
                    onEditDraft = onEditDraft,
                    onOpenAgent = { selectedTab = 1 },
                    onAddAccount = onAddAccount,
                )
                1 -> AgentScreen(
                    viewModel = agentViewModel,
                    onOpenSettings = { selectedTab = 2 },
                )
                else -> SettingsScreen(
                    viewModel = settingsViewModel,
                    onAddAccount = onAddAccount,
                    onOpenDiagnostics = onOpenDiagnostics,
                )
            }
        }
    }
}
