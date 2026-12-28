package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Bookshelf01
import me.rerere.hugeicons.stroke.Calendar03
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.ComputerTerminal01
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.McpServer
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.WebDesign01
import me.rerere.rikkahub.ui.components.nav.KaitHubScaffold
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.service.BackgroundShellManager
import me.rerere.rikkahub.ui.components.ai.BackgroundTasksSheet
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalKaitHubProfile
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.modifier.kaitHubPanel
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import me.rerere.rikkahub.utils.base64Encode
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

private enum class StudioSection(val label: Int, val icon: ImageVector, val accent: Color) {
    PROJECTS(R.string.kaithub_studio_projects, HugeIcons.Folder01, Color(0xFFFFBD55)),
    TERMINAL(R.string.kaithub_studio_terminal, HugeIcons.ComputerTerminal01, Color(0xFF72AAFF)),
    MCP(R.string.kaithub_studio_plugins, HugeIcons.McpServer, Color(0xFF53D8DA)),
    MEDIA(R.string.kaithub_studio_media, HugeIcons.Image02, Color(0xFFFF9EAA)),
    SITES(R.string.kaithub_studio_sites, HugeIcons.WebDesign01, Color(0xFF8DD2FF)),
    PLANS(R.string.kaithub_studio_plans, HugeIcons.Calendar03, Color(0xFFD8B2FF)),
    TASKS(R.string.kaithub_studio_tasks, HugeIcons.Clock01, Color(0xFF83E6B9)),
    HISTORY(R.string.kaithub_history_title, HugeIcons.Bookshelf01, Color(0xFFFFB49A)),
}

@Composable
internal fun KaitHubStudioPage() {
    val navigator = LocalNavController.current
    val account = LocalKaitHubProfile.current
    var query by rememberSaveable { mutableStateOf("") }
    var selectTerminal by rememberSaveable { mutableStateOf(false) }
    var showTasks by rememberSaveable { mutableStateOf(false) }
    val dark = LocalDarkMode.current
    val sitePrompt = stringResource(R.string.kaithub_studio_site_prompt)
    val sections = StudioSection.entries.map { it to stringResource(it.label) }
        .filter { (_, title) -> title.contains(query.trim(), ignoreCase = true) }

    KaitHubScaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.kaithub_nav_studio)) },
                navigationIcon = { BackButton() },
                actions = {
                    IconButton(onClick = { navigator.navigate(Screen.Setting) }) {
                        Icon(HugeIcons.Settings03, stringResource(R.string.settings))
                    }
                },
                colors = CustomColors.topBarColors,
            )
        },
        bottomBar = {
            KaitHubNavigation(KaitHubTab.STUDIO, Modifier.navigationBarsPadding().padding(12.dp))
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(140.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    placeholder = { Text(stringResource(R.string.kaithub_studio_find)) },
                    singleLine = true,
                )
            }
            if (sections.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.kaithub_studio_no_matches), Modifier.padding(vertical = 8.dp))
                }
            }
            items(sections, key = { (section, _) -> section.name }) { (section, title) ->
                val shape = RoundedCornerShape(22.dp)
                Surface(
                    onClick = {
                        when (section) {
                            StudioSection.PROJECTS -> navigator.navigate(Screen.Workspaces)
                            StudioSection.TERMINAL -> selectTerminal = true
                            StudioSection.MCP -> navigator.navigate(Screen.SettingMcp)
                            StudioSection.MEDIA -> navigator.navigate(Screen.MediaCreationSessions)
                            StudioSection.SITES -> {
                                if (account == null) {
                                    navigator.navigate(Screen.KaitHubAccount)
                                } else {
                                    navigator.clearAndNavigate(Screen.Chat(
                                        id = Uuid.random().toString(),
                                        text = sitePrompt.base64Encode(),
                                        startInCanvas = true,
                                    ))
                                }
                            }
                            StudioSection.PLANS -> navigator.navigate(Screen.RhythmTasks())
                            StudioSection.TASKS -> showTasks = true
                            StudioSection.HISTORY -> navigator.navigate(Screen.History)
                        }
                    },
                    shape = shape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .kaitHubPanel(shape, accent = section.accent, strength = 0.88f)
                            .heightIn(min = 92.dp)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val accent = if (dark) section.accent else lerp(section.accent, Color.Black, 0.53f)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = lerp(MaterialTheme.colorScheme.surface, section.accent, if (dark) 0.18f else 0.24f),
                            contentColor = accent,
                        ) {
                            Icon(
                                section.icon,
                                contentDescription = null,
                                modifier = Modifier.padding(6.dp).size(18.dp),
                            )
                        }
                        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    if (selectTerminal) {
        StudioTerminalPicker(onDismiss = { selectTerminal = false })
    }
    if (showTasks) {
        KaitHubBackgroundTasks(onDismiss = { showTasks = false })
    }
}

@Composable
internal fun KaitHubBackgroundTasks(onDismiss: () -> Unit) {
    val background: BackgroundShellManager = koinInject()
    val tasks by background.tasks.collectAsStateWithLifecycle()
    BackgroundTasksSheet(
        tasks = tasks.values.sortedByDescending { it.startedAt },
        onStop = background::stop,
        onDismiss = onDismiss,
    )
}

@Composable
private fun StudioTerminalPicker(onDismiss: () -> Unit) {
    val navigator = LocalNavController.current
    val repository: WorkspaceRepository = koinInject()
    val workspaces by repository.listFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    val terminalProjects = workspaces.filter { it.supportsTerminal() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.kaithub_studio_terminal)) },
        text = {
            if (terminalProjects.isEmpty()) {
                Text(stringResource(R.string.kaithub_studio_terminal_empty))
            } else {
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(terminalProjects, key = { it.id }) { project ->
                        TextButton(onClick = {
                            onDismiss()
                            navigator.navigate(Screen.WorkspaceTerminal(project.id))
                        }) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(if (project.isSsh()) HugeIcons.CloudServer else HugeIcons.ComputerTerminal01, null)
                                Text(project.name)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                navigator.navigate(Screen.Workspaces)
            }) {
                Text(stringResource(R.string.kaithub_studio_projects))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.kaithub_work_file_close)) }
        },
    )
}
