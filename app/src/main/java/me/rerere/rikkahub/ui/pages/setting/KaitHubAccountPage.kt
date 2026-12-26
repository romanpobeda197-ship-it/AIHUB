package me.rerere.rikkahub.ui.pages.setting

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.browser.auth.AuthTabIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.LocalKaitHubAccountChat
import me.rerere.rikkahub.data.datastore.CORE_AUTO_MEMORY_ACCOUNT_KEY
import me.rerere.rikkahub.data.kaithub.KAIT_HUB_TELEGRAM_RETURN_SCHEME
import me.rerere.rikkahub.data.kaithub.KaitHubHistoryPhase
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.withKaitHubProfile
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel

@Composable
internal fun KaitHubAccountPage(vm: KaitHubAccountVM = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val historyStatus by vm.historyStatus.collectAsStateWithLifecycle()
    val accountProfile = profile
    val inAccountGraph = LocalKaitHubAccountChat.current
    val settings = LocalSettings.current
    val autoMemory = settings.coreAutoMemorySince
    val legacyAutoMemory = autoMemory.isNotEmpty() && CORE_AUTO_MEMORY_ACCOUNT_KEY !in autoMemory
    var showModels by remember(accountProfile?.account?.userId) { mutableStateOf(false) }
    var showAccountId by remember(accountProfile?.account?.userId) { mutableStateOf(false) }
    val admin = accountProfile?.account?.takeIf { it.role == "admin" }
    if (showModels && admin != null) {
        KaitHubModelAdminDialog(
            userId = admin.userId,
            vm = vm,
            onDismiss = { showModels = false },
        )
    }
    if (showAccountId && accountProfile != null) {
        AlertDialog(
            onDismissRequest = { showAccountId = false },
            title = { Text(stringResource(R.string.kaithub_account_id)) },
            text = { SelectionContainer { Text(accountProfile.account.userId) } },
            confirmButton = {
                TextButton(onClick = { showAccountId = false }) { Text(stringResource(android.R.string.ok)) }
            },
        )
    }

    val browserLauncher = rememberLauncherForActivityResult(AuthTabIntent.AuthenticateUserResultContract()) {
        // The tab result only returns the UI. Core verifies the account through polling.
    }
    LaunchedEffect(vm, browserLauncher) {
        vm.browserRequests.collect { url ->
            if (vm.state.value.waitingForTelegram) {
                try {
                    // The shared URL opener logs the full URL. Keep OIDC parameters out of logs.
                    AuthTabIntent.Builder().build().launch(
                        browserLauncher, url.toString().toUri(), KAIT_HUB_TELEGRAM_RETURN_SCHEME,
                    )
                } catch (_: ActivityNotFoundException) {
                    vm.cancelLogin(browserUnavailable = true)
                } catch (_: SecurityException) {
                    vm.cancelLogin(browserUnavailable = true)
                }
            }
        }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.kaithub_account_title)) },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            state.error?.let { message ->
                item {
                    val text = stringResource(message)
                    val status = state.httpStatus
                    Text(
                        if (status == null) text else stringResource(R.string.kaithub_account_error_http, text, status),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            when {
                state.waitingForTelegram -> item {
                    Text(stringResource(R.string.kaithub_account_waiting))
                    TextButton(onClick = { vm.cancelLogin() }) { Text(stringResource(android.R.string.cancel)) }
                }
                state.busy -> item { LinearProgressIndicator() }
                accountProfile != null -> {
                    item {
                        val display = LocalSettings.current.displaySetting.withKaitHubProfile(accountProfile.account)
                        val name = display.userNickname.ifBlank { stringResource(R.string.user_default_name) }
                        CardGroup {
                            item(
                                onClick = { showAccountId = true },
                                leadingContent = { UIAvatar(name, display.userAvatar, Modifier.size(44.dp)) },
                                supportingContent = { Text(stringResource(R.string.kaithub_account_id)) },
                                headlineContent = { Text(name) },
                            )
                            item(
                                headlineContent = { Text(stringResource(R.string.kaithub_account_core_memory)) },
                                supportingContent = { Text(stringResource(R.string.kaithub_account_core_memory_hint)) },
                            )
                            if (inAccountGraph) {
                                val phase = historyStatus?.takeIf { it.userId == accountProfile.account.userId }?.phase
                                val detail = when (phase) {
                                    null, KaitHubHistoryPhase.SYNCING -> R.string.kaithub_history_syncing
                                    KaitHubHistoryPhase.CURRENT -> R.string.kaithub_history_current
                                    KaitHubHistoryPhase.PENDING -> R.string.kaithub_history_pending
                                    KaitHubHistoryPhase.OFFLINE -> R.string.kaithub_history_offline
                                }
                                item(
                                    headlineContent = { Text(stringResource(R.string.kaithub_history_title)) },
                                    supportingContent = { Text(stringResource(detail)) },
                                )
                                switchItem(
                                    checked = autoMemory.isNotEmpty(),
                                    enabled = !settings.init,
                                    onCheckedChange = { vm.setCoreAutoMemory(accountProfile.account.userId, it) },
                                    headlineContent = { Text(stringResource(R.string.kaithub_core_auto_memory)) },
                                    supportingContent = {
                                        Text(stringResource(
                                            if (legacyAutoMemory) R.string.kaithub_core_auto_memory_legacy
                                            else R.string.kaithub_core_auto_memory_hint
                                        ))
                                    },
                                )
                            }
                            item(
                                headlineContent = { Text(stringResource(R.string.kaithub_account_tool_calls)) },
                                supportingContent = {
                                    Text(stringResource(
                                        R.string.kaithub_account_remaining,
                                        accountProfile.usage.remaining,
                                        accountProfile.usage.limit,
                                    ))
                                },
                            )
                        }
                    }
                    if (accountProfile.account.role == "admin") {
                        item {
                            CardGroup {
                                item(
                                    onClick = { showModels = true },
                                    headlineContent = { Text(stringResource(R.string.kaithub_admin_models)) },
                                )
                            }
                        }
                    }
                }
                !state.restored -> item {
                    Button(onClick = vm::restore) { Text(stringResource(R.string.kaithub_account_retry)) }
                }
                else -> item {
                    Button(onClick = vm::signIn) { Text(stringResource(R.string.kaithub_account_telegram)) }
                }
            }
            if (!state.busy && (accountProfile != null || !state.restored)) {
                item {
                    TextButton(onClick = vm::signOut) {
                        Text(stringResource(R.string.kaithub_account_sign_out))
                    }
                }
                if (state.error == R.string.kaithub_account_error_logout_server ||
                    state.error == R.string.kaithub_account_error_logout
                ) {
                    item {
                        TextButton(onClick = vm::signOutLocally) {
                            Text(stringResource(R.string.kaithub_account_logout))
                        }
                    }
                }
            }
        }
    }
}
