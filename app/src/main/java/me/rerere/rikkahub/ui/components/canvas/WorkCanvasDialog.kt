package me.rerere.rikkahub.ui.components.canvas

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.kaithub.KaitHubWorkFiles
import me.rerere.rikkahub.data.kaithub.WorkDocumentRef
import me.rerere.rikkahub.data.kaithub.WorkDocumentResult
import me.rerere.rikkahub.data.kaithub.workCanvasMaxBytes
import me.rerere.rikkahub.data.kaithub.workCanvasRef
import me.rerere.rikkahub.ui.components.message.WorkVersionsDialog
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.modifier.kaitHubBackdrop
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
internal fun WorkCanvasDialog(
    document: UIMessagePart.Document,
    onDismiss: () -> Unit,
    editable: Boolean = false,
    onSaved: (UIMessagePart.Document) -> Unit = {},
    onAsk: ((UIMessagePart.Document, String) -> Unit)? = null,
) {
    val first = document.workCanvasRef() ?: return
    val files: KaitHubWorkFiles = koinInject()
    val versionHistoryAvailable = LocalSettings.current.workVersionsAvailable
    val scope = rememberCoroutineScope()
    var ref by remember(first) { mutableStateOf(first) }
    var forward by remember(first) { mutableStateOf(emptyList<Uuid>()) }
    var details by remember(ref) { mutableStateOf<WorkDocumentResult?>(null) }
    var original by remember(ref) { mutableStateOf("") }
    var draft by remember(ref) { mutableStateOf("") }
    var loadingError by remember(ref) { mutableStateOf(false) }
    var saveError by remember(ref) { mutableStateOf(false) }
    var saving by remember(ref) { mutableStateOf(false) }
    var loadAttempt by remember(ref) { mutableIntStateOf(0) }
    var selectedTab by remember(first) { mutableIntStateOf(0) }
    var showPrompt by remember(ref) { mutableStateOf(false) }
    var showVersions by remember(ref) { mutableStateOf(false) }
    val dirty = draft != original
    val validDraft = remember(draft) { draft.isNotBlank() && draft.encodeToByteArray().size <= workCanvasMaxBytes }

    LaunchedEffect(ref, loadAttempt) {
        try {
            val result = files.describe(ref)
            require(result.asPart(ref.chatId).workCanvasRef() == ref)
            val html = requireNotNull(result.spec?.get("text")?.jsonPrimitive?.contentOrNull)
            require(html.encodeToByteArray().size <= workCanvasMaxBytes)
            original = html
            draft = html
            details = result
            loadingError = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadingError = true
        }
    }

    val loaded = details
    val currentPart = loaded?.asPart(ref.chatId)
    val next = forward.firstOrNull() ?: loaded?.nextId
    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxSize().kaitHubBackdrop(MaterialTheme.colorScheme.surface).imePadding().padding(12.dp),
            ) {
                Text(
                    text = (loaded?.name ?: document.fileName).removeSuffix(".html"),
                    style = MaterialTheme.typography.titleLarge,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, enabled = !saving) {
                        Text(stringResource(R.string.kaithub_work_file_close))
                    }
                    val previous = loaded?.previousId
                    if (versionHistoryAvailable && loaded != null) {
                        TextButton(onClick = { showVersions = true }, enabled = !dirty && !saving) {
                            Text(stringResource(R.string.kaithub_work_versions))
                        }
                    } else if (previous != null || next != null) {
                        IconButton(
                            enabled = previous != null && !dirty && !saving,
                            onClick = {
                                if (previous != null) {
                                    forward = listOf(ref.id) + forward
                                    ref = WorkDocumentRef(ref.chatId, previous)
                                }
                            },
                        ) {
                            Icon(HugeIcons.ArrowLeft01, stringResource(R.string.kaithub_canvas_previous))
                        }
                        IconButton(
                            enabled = next != null && !dirty && !saving,
                            onClick = {
                                if (next != null) {
                                    forward = forward.drop(1)
                                    ref = WorkDocumentRef(ref.chatId, next)
                                }
                            },
                        ) {
                            Icon(HugeIcons.ArrowRight01, stringResource(R.string.kaithub_canvas_next))
                        }
                    }
                    if (onAsk != null && currentPart != null) {
                        TextButton(
                            onClick = { showPrompt = true },
                            enabled = editable && !dirty && !saving,
                        ) { Text(stringResource(R.string.kaithub_canvas_ask)) }
                    }
                }
                if (loadingError) {
                    Text(stringResource(R.string.kaithub_work_file_error), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        loadingError = false
                        loadAttempt++
                    }) {
                        Text(stringResource(R.string.kaithub_account_retry))
                    }
                } else if (loaded == null) {
                    CircularProgressIndicator(modifier = Modifier.padding(12.dp))
                } else {
                    PrimaryTabRow(selectedTabIndex = selectedTab) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text(stringResource(R.string.kaithub_canvas_result)) },
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = { Text(stringResource(R.string.kaithub_canvas_code)) },
                        )
                    }
                    if (selectedTab == 0) {
                        if (validDraft) {
                            key(ref, draft) { CanvasResult(draft, Modifier.weight(1f)) }
                        } else {
                            Text(
                                text = stringResource(R.string.kaithub_canvas_size),
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    } else {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { new -> draft = new.take(workCanvasMaxBytes * 2) },
                            readOnly = !editable || saving,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                    if (dirty) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                enabled = editable && validDraft && !saving,
                                onClick = {
                                    saving = true
                                    saveError = false
                                    scope.launch {
                                        try {
                                            val saved = files.saveCanvas(ref.chatId, loaded.name, draft, ref.id)
                                            onSaved(saved.asPart(ref.chatId))
                                            forward = emptyList()
                                            ref = WorkDocumentRef(ref.chatId, saved.id)
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            saveError = true
                                        } finally {
                                            saving = false
                                        }
                                    }
                                },
                            ) { Text(stringResource(R.string.kaithub_canvas_save_version)) }
                            TextButton(
                                onClick = {
                                    draft = original
                                    saveError = false
                                },
                                enabled = !saving,
                            ) {
                                Text(stringResource(R.string.kaithub_canvas_discard))
                            }
                        }
                    }
                    if (saveError) {
                        Text(stringResource(R.string.kaithub_canvas_save_error), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (showVersions) {
        WorkVersionsDialog(
            files = files,
            current = ref,
            onSelect = { version ->
                showVersions = false
                forward = emptyList()
                ref = WorkDocumentRef(first.chatId, version.id)
            },
            onDismiss = { showVersions = false },
        )
    }
    if (showPrompt && currentPart != null && onAsk != null) {
        CanvasPrompt(
            onDismiss = { showPrompt = false },
            onSend = { text ->
                showPrompt = false
                onAsk(currentPart, text)
            },
        )
    }
}

@Composable
private fun CanvasPrompt(onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.kaithub_canvas_ask)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(4000) },
                label = { Text(stringResource(R.string.kaithub_canvas_changes)) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSend(text.trim()) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.kaithub_canvas_send))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun CanvasResult(html: String, modifier: Modifier) {
    var generation by remember { mutableIntStateOf(0) }
    var interrupted by remember { mutableStateOf(false) }
    var emptyPreview by remember { mutableStateOf(false) }
    var showConsole by remember { mutableStateOf(false) }
    val messages = remember { mutableStateListOf<String>() }

    Column(modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = {
                messages.clear()
                interrupted = false
                emptyPreview = false
                generation++
            }) { Text(stringResource(R.string.kaithub_canvas_restart)) }
            TextButton(onClick = { showConsole = !showConsole }) {
                Text(stringResource(R.string.kaithub_canvas_console))
            }
        }
        if (emptyPreview && !interrupted) {
            Text(
                text = stringResource(R.string.kaithub_canvas_empty_preview),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (interrupted) {
                Text(
                    text = stringResource(R.string.kaithub_canvas_interrupted),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(12.dp),
                )
            } else {
                key(generation) {
                    IsolatedCanvasView(
                        html = html,
                        modifier = Modifier.fillMaxSize(),
                        onConsole = {
                            if (messages.size >= 80) messages.removeAt(0)
                            messages.add(it)
                        },
                        onEmptyPreview = {
                            emptyPreview = true
                            showConsole = true
                        },
                        onRendererLost = { interrupted = true },
                    )
                }
            }
        }
        if (showConsole) {
            SelectionContainer {
                Text(
                    text = if (messages.isEmpty()) stringResource(R.string.kaithub_canvas_console_empty)
                        else messages.joinToString("\n"),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp)
                        .verticalScroll(rememberScrollState()).padding(8.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
        }
    }
}
