package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.McpServer
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.mcp.McpStatus
import me.rerere.rikkahub.data.ai.mcp.kaitHubGitHubMcpId
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.components.ai.McpPickerPage
import me.rerere.rikkahub.ui.components.ai.WorkspaceSelectSheet
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalNavController
import org.koin.compose.koinInject

@Composable
internal fun ChatWorkConnections(
    settings: Settings,
    assistant: Assistant,
    vm: ChatVM,
    onDismiss: () -> Unit,
) {
    val navController = LocalNavController.current
    val workspaceRepository: WorkspaceRepository = koinInject()
    val workspaces by workspaceRepository.listFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    val sshWorkspaces = workspaces.filter { it.isSsh() }
    val selectedSsh = sshWorkspaces.find { it.id == assistant.workspaceId?.toString() }
    val githubSaved = settings.mcpServers.any { it.id == kaitHubGitHubMcpId && it.commonOptions.enable }
    val githubSelected = kaitHubGitHubMcpId in assistant.mcpServers
    val statuses by vm.mcpManager.syncingStatus.collectAsStateWithLifecycle()
    var showGitHub by remember { mutableStateOf(false) }
    var showSshPicker by remember { mutableStateOf(false) }
    var showMcp by remember { mutableStateOf(false) }

    if (showSshPicker) {
        WorkspaceSelectSheet(
            assistant = assistant,
            workspaces = sshWorkspaces,
            onSelect = {
                vm.useWorkWorkspace(it)
                onDismiss()
            },
            onManage = {
                onDismiss()
                navController.navigate(Screen.Workspaces)
            },
            onDismiss = { showSshPicker = false },
        )
    } else {
        ModalBottomSheet(onDismissRequest = onDismiss) {
            if (showMcp) {
                TextButton(
                    onClick = {
                        onDismiss()
                        navController.navigate(Screen.SettingMcp)
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    Text(stringResource(R.string.kaithub_manage_mcp))
                }
                McpPickerPage(
                    assistant = assistant,
                    servers = settings.mcpServers,
                    mcpManager = vm.mcpManager,
                    onUpdateAssistant = vm::updateAssistant,
                    onBack = { showMcp = false },
                    modifier = Modifier.weight(1f, fill = false),
                )
            } else {
                val githubStatus = statuses[kaitHubGitHubMcpId]
                val githubLabel = when {
                    !githubSaved -> R.string.kaithub_github_connect
                    !githubSelected -> R.string.kaithub_github_inactive
                    githubStatus == McpStatus.Connected -> R.string.kaithub_github_connected
                    githubStatus is McpStatus.Error || githubStatus == McpStatus.NeedsAuthorization ->
                        R.string.kaithub_github_connection_error
                    else -> R.string.kaithub_github_connecting
                }
                CardGroup(
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp),
                    title = { Text(stringResource(R.string.kaithub_work_connections)) },
                ) {
                    item(
                        onClick = { showGitHub = true },
                        leadingContent = { CardGroupIcon(HugeIcons.Github) },
                        headlineContent = { Text("GitHub") },
                        supportingContent = { Text(stringResource(githubLabel)) },
                    )
                    item(
                        onClick = {
                            if (sshWorkspaces.isEmpty()) {
                                onDismiss()
                                navController.navigate(Screen.WorkspaceSshEditor())
                            } else {
                                showSshPicker = true
                            }
                        },
                        leadingContent = { CardGroupIcon(HugeIcons.CloudServer) },
                        headlineContent = { Text("SSH") },
                        supportingContent = {
                            Text(selectedSsh?.name ?: stringResource(R.string.kaithub_ssh_choose))
                        },
                    )
                    item(
                        onClick = { showMcp = true },
                        leadingContent = { CardGroupIcon(HugeIcons.McpServer) },
                        headlineContent = { Text(stringResource(R.string.mcp_picker_title)) },
                    )
                }
            }
        }
    }

    if (showGitHub) {
        GitHubWorkDialog(
            saved = githubSaved,
            selected = githubSelected,
            vm = vm,
            onDismiss = { showGitHub = false },
        )
    }
}

@Composable
private fun GitHubWorkDialog(
    saved: Boolean,
    selected: Boolean,
    vm: ChatVM,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val token = input.trim()

    fun change(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                action()
                onDismiss()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("GitHub") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (saved) {
                    TextButton(onClick = { change { vm.useWorkGitHub(!selected) } }, enabled = !busy) {
                        Text(stringResource(
                            if (selected) R.string.kaithub_github_disable_chat else R.string.kaithub_github_enable_chat
                        ))
                    }
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(512) },
                    label = { Text(stringResource(R.string.kaithub_github_token)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    isError = failed,
                    supportingText = if (failed) {
                        { Text(stringResource(R.string.kaithub_github_save_error)) }
                    } else {
                        null
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && token.isNotEmpty() && token.all { it.code in 33..126 },
                onClick = { change { vm.saveWorkGitHub(token) } },
            ) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            if (saved) {
                TextButton(onClick = { change { vm.removeWorkGitHub() } }, enabled = !busy) {
                    Text(stringResource(R.string.kaithub_github_remove))
                }
            } else {
                TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
