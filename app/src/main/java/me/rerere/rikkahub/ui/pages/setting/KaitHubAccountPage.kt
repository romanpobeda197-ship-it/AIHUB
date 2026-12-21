package me.rerere.rikkahub.ui.pages.setting

import android.content.ActivityNotFoundException
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel

@Composable
internal fun KaitHubAccountPage(vm: KaitHubAccountVM = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val accountProfile = profile
    val context = LocalContext.current

    LaunchedEffect(vm, context) {
        vm.browserRequests.collect { url ->
            if (vm.state.value.waitingForTelegram) {
                try {
                    // The shared URL opener logs the full URL. Keep OIDC parameters out of logs.
                    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, url.toString().toUri())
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
                        CardGroup {
                            item(headlineContent = { Text(accountProfile.account.username) })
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
