package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.provider.ModelType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.Internet
import me.rerere.hugeicons.stroke.Key01
import me.rerere.hugeicons.stroke.McpServer
import me.rerere.hugeicons.stroke.Mic01
import me.rerere.hugeicons.stroke.Notification01
import me.rerere.hugeicons.stroke.PaintBoard
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Sun01
import me.rerere.rikkahub.ui.components.nav.KaitHubScaffold
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.chatProviders
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.datastore.resolveChatModel
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.nav.KaitHubTopBar
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalKaitHubProfile
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.modifier.kaitHubPanel
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel

private data class SettingLink(val label: Int, val icon: ImageVector, val onClick: () -> Unit)

@Composable
internal fun SettingPage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val nav = LocalNavController.current
    val account = LocalKaitHubProfile.current
    val accountLabel = stringResource(R.string.kaithub_settings_account)
    val profileName = account?.let { it.displayName?.takeIf(String::isNotBlank) ?: it.username }
        ?: stringResource(R.string.kaithub_account_sign_in)
    val model = settings.resolveChatModel(null)
    val models = rememberModelListState(model?.id, settings.chatProviders, ModelType.CHAT)
    var query by rememberSaveable { mutableStateOf("") }
    val search = query.trim()
    val activeAssistant = settings.getCurrentAssistant().id.toString()

    fun route(label: Int, icon: ImageVector, screen: Screen) = SettingLink(label, icon) { nav.navigate(screen) }

    val appLinks = listOf(
        route(R.string.kaithub_settings_interface, HugeIcons.PaintBoard, Screen.SettingPreferences),
        route(R.string.setting_page_preferences_notification, HugeIcons.Notification01, Screen.SettingPreferencesNotification),
        route(R.string.kaithub_settings_voice, HugeIcons.Mic01, Screen.SettingSpeech),
        route(R.string.kaithub_settings_security, HugeIcons.Key01, Screen.KaitHubAccessSettings(security = true)),
    )
    val toolLinks = listOf(
        route(R.string.kaithub_settings_assistant_memory, HugeIcons.AiMagic, Screen.AssistantDetail(activeAssistant)),
        route(R.string.kaithub_studio_plugins, HugeIcons.McpServer, Screen.SettingMcp),
        route(R.string.kaithub_studio_media, HugeIcons.Image02, Screen.SettingMedia),
        route(R.string.kaithub_settings_network_permissions, HugeIcons.Internet, Screen.KaitHubAccessSettings()),
    )
    val extraLinks = listOf(
        SettingLink(R.string.kaithub_settings_chat_model, HugeIcons.AiMagic, models::open),
        route(R.string.setting_page_providers, HugeIcons.Brain02, Screen.SettingProvider),
        route(R.string.kaithub_settings_advanced, HugeIcons.Settings03, Screen.SettingAdvanced),
    )
    val searchLinks = listOf(
        route(R.string.setting_page_preferences_theme, HugeIcons.Sun01, Screen.SettingPreferencesTheme),
        route(R.string.assistant_page_tab_memory, HugeIcons.Brain02, Screen.AssistantMemory(activeAssistant)),
        route(R.string.setting_page_preferences_general, HugeIcons.Settings03, Screen.SettingPreferencesGeneral),
        route(R.string.permission_local_network, HugeIcons.Internet, Screen.KaitHubAccessSettings()),
    )
    val groups = if (search.isEmpty()) {
        listOf(R.string.kaithub_settings_app to appLinks, R.string.kaithub_settings_tools to toolLinks, null to extraLinks)
    } else {
        listOf(null to (appLinks + toolLinks + extraLinks + searchLinks).filter {
            stringResource(it.label).contains(search, ignoreCase = true)
        })
    }
    val showAccount = search.isEmpty() || profileName.contains(search, ignoreCase = true) ||
        accountLabel.contains(search, ignoreCase = true)

    KaitHubScaffold(
        topBar = {
            KaitHubTopBar(
                title = { Text(stringResource(R.string.settings)) },
                actions = {
                    Surface(
                        onClick = { nav.navigate(Screen.SettingAbout) },
                        modifier = Modifier.padding(end = 8.dp).size(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(HugeIcons.Alert01, stringResource(R.string.about_page_title), Modifier.size(20.dp))
                        }
                    }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding + PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("search") {
                val shape = RoundedCornerShape(16.dp)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer, shape)
                        .kaitHubPanel(shape),
                    singleLine = true,
                    shape = shape,
                    placeholder = { Text(stringResource(R.string.kaithub_settings_search)) },
                    leadingIcon = { Icon(HugeIcons.Search01, null, tint = MaterialTheme.colorScheme.primary) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                    ),
                )
            }
            if (showAccount) {
                item("profile") {
                    CardGroup {
                        item(
                            onClick = { nav.navigate(Screen.KaitHubAccount) },
                            headlineContent = { Text(profileName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(accountLabel) },
                            leadingContent = {
                                Surface(
                                    modifier = Modifier.size(42.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(profileName.take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
                                    }
                                }
                            },
                        )
                    }
                }
            }
            for ((group, links) in groups) {
                if (links.isNotEmpty()) item(group ?: "other") {
                    SettingsLinks(group, links)
                }
            }
            if (!showAccount && groups.all { it.second.isEmpty() }) {
                item("empty") { Text(stringResource(R.string.kaithub_settings_no_results)) }
            }
        }
    }

    ModelListSheet(state = models) { selected ->
        vm.updateSettings { it.copy(chatModelId = selected.id) }
    }
}

@Composable
private fun SettingsLinks(title: Int?, links: List<SettingLink>) {
    val heading: (@Composable () -> Unit)? = if (title == null) null else {
        { Text(stringResource(title)) }
    }
    CardGroup(title = heading) {
        links.forEach { link ->
            item(
                onClick = link.onClick,
                headlineContent = { Text(stringResource(link.label)) },
                leadingContent = { CardGroupIcon(link.icon) },
            )
        }
    }
}
