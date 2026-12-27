package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.provider.ModelType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.Moon02
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.SmartPhone01
import me.rerere.hugeicons.stroke.Sun01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.chatProviders
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.datastore.isNotConfigured
import me.rerere.rikkahub.data.datastore.resolveChatModel
import me.rerere.rikkahub.data.kaithub.KaitHubAccountApi
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel
import me.rerere.rikkahub.ui.context.LocalKaitHubProfile
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.hooks.rememberColorMode
import me.rerere.rikkahub.ui.theme.ColorMode
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@Composable
internal fun SettingPage(forAccount: Boolean, vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val account = LocalKaitHubProfile.current
    val accountApi: KaitHubAccountApi = koinInject()
    val historyStatus by accountApi.historyStatus.collectAsStateWithLifecycle()
    val model = settings.resolveChatModel(null)
    val models = rememberModelListState(model?.id, settings.chatProviders, ModelType.CHAT)
    var colorMode by rememberColorMode()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("account") {
                CardGroup {
                    item(
                        onClick = { navController.navigate(Screen.KaitHubAccount) },
                        headlineContent = { Text(stringResource(R.string.kaithub_account_title)) },
                        supportingContent = {
                            Text(
                                account?.let { it.displayName?.takeIf(String::isNotBlank) ?: it.username }
                                    ?: stringResource(R.string.kaithub_account_telegram),
                            )
                        },
                    )
                    if (account != null) {
                        val phase = historyStatus?.takeIf { it.userId == account.userId }?.phase
                        item(
                            headlineContent = { Text(stringResource(R.string.kaithub_history_title)) },
                            supportingContent = { Text(stringResource(phase.historyStatusLabel())) },
                        )
                    }
                }
            }
            if (!settings.init && !forAccount && settings.isNotConfigured()) {
                item("setup") {
                    CardGroup {
                        item(
                            onClick = { navController.navigate(Screen.SettingProvider) },
                            headlineContent = { Text(stringResource(R.string.setting_page_providers)) },
                            supportingContent = { Text(stringResource(R.string.kaithub_settings_bring_key)) },
                        )
                    }
                }
            }
            item("chat") {
                CardGroup {
                    item(
                        onClick = models::open,
                        leadingContent = { CardGroupIcon(HugeIcons.AiMagic) },
                        headlineContent = { Text(stringResource(R.string.kaithub_settings_chat_model)) },
                        supportingContent = {
                            Text(model?.displayName ?: stringResource(R.string.model_list_select_model))
                        },
                    )
                    item(
                        onClick = {
                            val assistant = settings.getCurrentAssistant()
                            navController.navigate(Screen.AssistantMemory(assistant.id.toString()))
                        },
                        leadingContent = { CardGroupIcon(HugeIcons.Brain02) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_memory)) },
                    )
                }
            }
            item("appearance") {
                CardGroup {
                    formItem(headlineContent = { Text(stringResource(R.string.setting_page_color_mode)) }) {
                        ConnectedChoiceButtons(
                            options = ColorMode.entries,
                            selected = colorMode,
                            onSelect = {
                                colorMode = it
                                navController.navigate(Screen.Setting) {
                                    popUpTo(Screen.Setting) { inclusive = true }
                                }
                            },
                        ) { mode, selected ->
                            val (label, icon) = when (mode) {
                                ColorMode.SYSTEM -> R.string.setting_page_color_mode_system to HugeIcons.SmartPhone01
                                ColorMode.LIGHT -> R.string.setting_page_color_mode_light to HugeIcons.Sun01
                                ColorMode.DARK -> R.string.setting_page_color_mode_dark to HugeIcons.Moon02
                            }
                            ConnectedChoiceLabel(text = stringResource(label), selected = selected, icon = icon)
                        }
                    }
                    item(
                        onClick = { navController.navigate(Screen.SettingPreferencesTheme) },
                        leadingContent = { CardGroupIcon(HugeIcons.Sun01) },
                        headlineContent = { Text(stringResource(R.string.setting_page_preferences_theme)) },
                    )
                }
            }
            item("advanced") {
                CardGroup {
                    item(
                        onClick = { navController.navigate(Screen.SettingAdvanced) },
                        leadingContent = { CardGroupIcon(HugeIcons.Settings03) },
                        headlineContent = { Text(stringResource(R.string.kaithub_settings_advanced)) },
                    )
                }
            }
        }
    }

    ModelListSheet(state = models) { selected ->
        vm.updateSettings { it.copy(chatModelId = selected.id) }
    }
}
