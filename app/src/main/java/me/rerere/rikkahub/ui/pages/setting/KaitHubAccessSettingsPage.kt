package me.rerere.rikkahub.ui.pages.setting

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Internet
import me.rerere.hugeicons.stroke.Key01
import me.rerere.hugeicons.stroke.SmartPhone01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.nav.KaitHubScaffold
import me.rerere.rikkahub.ui.components.nav.KaitHubTopBar
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.permission.LocalNetworkPermissionCard
import me.rerere.rikkahub.ui.components.ui.permission.rememberLocalNetworkPermissionState
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.utils.plus

@Composable
internal fun KaitHubAccessSettingsPage(security: Boolean) {
    val nav = LocalNavController.current
    val context = LocalContext.current
    val localNetwork = if (security) null else rememberLocalNetworkPermissionState()
    val title = if (security) R.string.kaithub_settings_security else R.string.kaithub_settings_network_permissions

    KaitHubScaffold(
        topBar = { KaitHubTopBar(title = { Text(stringResource(title)) }) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding + PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                CardGroup {
                    if (security) {
                        item(
                            onClick = { nav.navigate(Screen.KaitHubAccount) },
                            headlineContent = { Text(stringResource(R.string.kaithub_settings_account)) },
                            leadingContent = { CardGroupIcon(HugeIcons.Key01) },
                        )
                    } else {
                        item(
                            onClick = { nav.navigate(Screen.SettingPreferencesNetwork) },
                            headlineContent = { Text(stringResource(R.string.setting_page_preferences_network)) },
                            leadingContent = { CardGroupIcon(HugeIcons.Internet) },
                        )
                    }
                    item(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
                            )
                        },
                        headlineContent = { Text(stringResource(R.string.kaithub_settings_android_permissions)) },
                        leadingContent = { CardGroupIcon(HugeIcons.SmartPhone01) },
                    )
                }
            }
            if (localNetwork?.allRequiredPermissionsGranted == false) {
                item { LocalNetworkPermissionCard(localNetwork) }
            }
        }
    }
}
