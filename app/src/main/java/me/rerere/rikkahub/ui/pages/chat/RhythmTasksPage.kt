package me.rerere.rikkahub.ui.pages.chat

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.kaithub.KaitHubAccountApi
import me.rerere.rikkahub.data.kaithub.KaitHubHttpException
import me.rerere.rikkahub.data.kaithub.KaitHubSession
import me.rerere.rikkahub.data.kaithub.KaitHubSessionRepository
import me.rerere.rikkahub.data.kaithub.RhythmBoard
import me.rerere.rikkahub.data.kaithub.RhythmRun
import me.rerere.rikkahub.data.kaithub.RhythmSpec
import me.rerere.rikkahub.data.kaithub.rhythmChatId
import me.rerere.rikkahub.data.kaithub.workDocumentTypes
import me.rerere.rikkahub.service.subscribeToRhythmResults
import me.rerere.rikkahub.ui.components.nav.KaitHubTopBar
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.permission.NotificationPermissionCard
import me.rerere.rikkahub.ui.components.ui.permission.rememberNotificationPermissionState
import me.rerere.rikkahub.ui.context.LocalKaitHubProfile
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.plus
import me.rerere.rikkahub.utils.writeClipboardText
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
internal fun RhythmHome() {
    val account = LocalKaitHubProfile.current
    if (account == null) {
        RhythmTasksPage()
        return
    }
    val sessions: KaitHubSessionRepository = koinInject()
    val api: KaitHubAccountApi = koinInject()
    var allowed by remember(account.userId) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(account.userId) {
        val session = sessions.sessionFor(account.userId)
        allowed = if (session == null) false else try {
            api.checkRhythmAccess(session)
            true
        } catch (_: IOException) {
            false
        }
    }
    when (allowed) {
        true -> ChatPage(id = rhythmChatId, text = null, files = emptyList(), tab = KaitHubTab.RHYTHM)
        false -> RhythmTasksPage()
        null -> Scaffold(
            topBar = { KaitHubTopBar(title = { Text(stringResource(R.string.kaithub_nav_rhythm)) }) },
        ) { padding -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(padding)) }
    }
}

@Composable
internal fun RhythmTasksPage(initialInstruction: String = "") {
    val account = LocalKaitHubProfile.current
    val nav = LocalNavController.current
    Scaffold(
        topBar = { KaitHubTopBar(title = { Text(stringResource(R.string.kaithub_rhythm_tasks)) }) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        if (account == null) {
            Column(Modifier.padding(padding).padding(16.dp)) {
                Button(onClick = { nav.navigate(Screen.KaitHubAccount) }) {
                    Text(stringResource(R.string.kaithub_account_sign_in))
                }
            }
        } else {
            key(account.userId) { RhythmBoardContent(account.userId, padding, initialInstruction) }
        }
    }
}

@Composable
private fun RhythmBoardContent(userId: String, padding: PaddingValues, initialInstruction: String) {
    val api: KaitHubAccountApi = koinInject()
    val sessions: KaitHubSessionRepository = koinInject()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault().id }
    val permission = rememberNotificationPermissionState()
    var board by remember { mutableStateOf<RhythmBoard?>(null) }
    var problem by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var instruction by rememberSaveable { mutableStateOf(initialInstruction) }
    var editing by remember { mutableStateOf<Pair<Uuid, RhythmSpec>?>(null) }
    var selected by remember { mutableStateOf<RhythmRun?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var planIncoming by rememberSaveable { mutableStateOf(initialInstruction.isNotBlank()) }
    val upcoming = board?.tasks.orEmpty().filter { it.schedule == "daily" || !it.finished || it.running }

    fun request(action: suspend (KaitHubSession) -> Unit) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try {
                val session = sessions.sessionFor(userId) ?: throw KaitHubHttpException(401)
                action(session)
            } catch (error: IOException) {
                problem = when ((error as? KaitHubHttpException)?.status) {
                    403 -> R.string.kaithub_rhythm_paid
                    404 -> R.string.kaithub_rhythm_upgrade
                    503 -> R.string.kaithub_rhythm_provider
                    else -> R.string.kaithub_rhythm_error
                }
            } finally {
                busy = false
            }
        }
    }

    LifecycleResumeEffect(userId) {
        refresh++
        onPauseOrDispose {}
    }

    LaunchedEffect(refresh) {
        request { session ->
            val current = api.rhythmBoard(session)
            board = current
            if (current.tasks.isNotEmpty()) subscribeToRhythmResults(context)
            if (planIncoming && current.capabilities["text"] == true) {
                planIncoming = false
                editing = Uuid.random() to api.planRhythm(session, instruction, zone)
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = padding + PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (busy) item("progress") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        problem?.let { message ->
            item("error") {
                Text(stringResource(message), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { refresh++ }, enabled = !busy) {
                    Text(stringResource(R.string.kaithub_account_retry))
                }
            }
        }
        val current = board
        if (current != null) {
            item("new") {
                CardGroup(title = { Text(stringResource(R.string.kaithub_rhythm_new)) }) {
                    formItem {
                        OutlinedTextField(
                            value = instruction,
                            onValueChange = { instruction = it.take(2000) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.kaithub_rhythm_instruction)) },
                            placeholder = { Text(stringResource(R.string.kaithub_rhythm_example)) },
                            maxLines = 4,
                        )
                        Button(
                            enabled = !busy && instruction.isNotBlank() && current.capabilities["text"] == true,
                            onClick = {
                                request { editing = Uuid.random() to api.planRhythm(it, instruction, zone) }
                            },
                        ) {
                            Text(stringResource(R.string.kaithub_rhythm_plan))
                        }
                    }
                }
            }
            if (permission?.allRequiredPermissionsGranted == false && current.tasks.isNotEmpty()) {
                item("notification") { NotificationPermissionCard(permission) }
            }
            item("schedule") {
                CardGroup(title = { Text(stringResource(R.string.kaithub_rhythm_schedule)) }) {
                    if (upcoming.isEmpty()) {
                        item(headlineContent = { Text(stringResource(R.string.kaithub_rhythm_no_tasks)) })
                    }
                    upcoming.forEach { task ->
                        item(
                            onClick = if (task.running) null else { { editing = Uuid.parse(task.id) to task.spec() } },
                            headlineContent = { Text(task.title) },
                            supportingContent = {
                                Text(when {
                                    task.running -> stringResource(R.string.kaithub_rhythm_running)
                                    task.enabled -> formattedTime(task.nextAt, task.zone)
                                    else -> stringResource(R.string.kaithub_rhythm_inactive)
                                })
                            },
                        )
                    }
                }
            }
            item("result-heading") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.kaithub_rhythm_results), Modifier.padding(top = 12.dp),
                         color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { refresh++ }, enabled = !busy) { Text(stringResource(R.string.kaithub_rhythm_refresh)) }
                }
                if (current.runs.isEmpty()) Text(stringResource(R.string.kaithub_rhythm_no_results))
            }
            items(current.runs, key = { it.id }) { run ->
                CardGroup {
                    item(
                        onClick = { selected = run },
                        headlineContent = { Text(run.title) },
                        supportingContent = {
                            Text(formattedTime(run.createdAt, zone) + " · " +
                                stringResource(rhythmStatus(run.status)))
                        },
                    )
                }
            }
        }
    }

    editing?.let { (id, spec) ->
        val existing = board?.tasks?.any { it.id == id.toString() } == true
        RhythmPlanDialog(
            initial = spec,
            capabilities = board?.capabilities.orEmpty(),
            existing = existing,
            busy = busy,
            problem = problem,
            onDismiss = { if (!busy) editing = null },
            onSave = { draft ->
                request { session ->
                    api.saveRhythm(session, id, draft)
                    editing = null
                    if (!existing) instruction = ""
                    subscribeToRhythmResults(context)
                    board = api.rhythmBoard(session)
                }
            },
        )
    }

    selected?.let { run ->
        RhythmResultDialog(
            run = run,
            onClose = { selected = null },
            loadImage = { index ->
                val session = sessions.sessionFor(userId) ?: throw IOException("Rhythm session ended")
                api.rhythmImage(session, Uuid.parse(run.id), index)
            },
            loadExport = if (board?.capabilities?.get("result_files") == true) {
                { format ->
                    val session = sessions.sessionFor(userId) ?: throw IOException("Rhythm session ended")
                    api.downloadRhythmResult(session, Uuid.parse(run.id), format)
                }
            } else null,
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RhythmPlanDialog(
    initial: RhythmSpec,
    capabilities: Map<String, Boolean>,
    existing: Boolean,
    busy: Boolean,
    problem: Int?,
    onDismiss: () -> Unit,
    onSave: (RhythmSpec) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf(initial.title) }
    var prompt by rememberSaveable { mutableStateOf(initial.prompt) }
    var kind by rememberSaveable { mutableStateOf(initial.kind) }
    var schedule by rememberSaveable { mutableStateOf(initial.schedule) }
    var time by rememberSaveable { mutableStateOf("%02d:%02d".format(java.util.Locale.ROOT, initial.minute / 60, initial.minute % 60)) }
    val minute = time.split(':').takeIf { it.size == 2 }?.let {
        val hour = it[0].toIntOrNull()?.takeIf { n -> n in 0..23 }
        val m = it[1].toIntOrNull()?.takeIf { n -> n in 0..59 }
        if (hour != null && m != null) hour * 60 + m else null
    }
    val available = capabilities[kind] == true
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.kaithub_rhythm_review)) },
        text = {
            Column(
                Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(title, { title = it.take(100) }, label = { Text(stringResource(R.string.kaithub_rhythm_title)) },
                                  singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(prompt, { prompt = it.take(2000) }, label = { Text(stringResource(R.string.kaithub_rhythm_instruction)) },
                                  modifier = Modifier.fillMaxWidth(), maxLines = 5)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "text" to R.string.kaithub_rhythm_text,
                        "news" to R.string.kaithub_rhythm_news,
                        "vk" to R.string.kaithub_rhythm_vk,
                        "web" to R.string.kaithub_rhythm_web,
                        "calculate" to R.string.kaithub_rhythm_calculate,
                    ).filter { (value, _) -> value in capabilities || kind == value }
                        .forEach { (value, label) ->
                            FilterChip(selected = kind == value, onClick = { kind = value }, label = { Text(stringResource(label)) })
                        }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("daily" to R.string.kaithub_rhythm_daily, "once" to R.string.kaithub_rhythm_once, "now" to R.string.kaithub_rhythm_now)
                        .forEach { (value, label) ->
                            FilterChip(selected = schedule == value, onClick = { schedule = value }, label = { Text(stringResource(label)) })
                        }
                }
                if (schedule != "now") {
                    OutlinedTextField(time, { time = it.take(5) },
                                      label = { Text(stringResource(R.string.kaithub_rhythm_time)) },
                                      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text), singleLine = true)
                    Text(initial.zone, style = MaterialTheme.typography.labelMedium)
                }
                if (problem != null) Text(stringResource(problem), color = MaterialTheme.colorScheme.error)
                if (!available) Text(stringResource(R.string.kaithub_rhythm_provider), color = MaterialTheme.colorScheme.error)
                if (kind == "vk" && capabilities["images"] == false) {
                    Text(stringResource(R.string.kaithub_rhythm_vk_text_only))
                }
                if (existing && initial.enabled) {
                    TextButton(onClick = { onSave(initial.copy(enabled = false)) }, enabled = !busy) {
                        Text(stringResource(R.string.kaithub_rhythm_pause))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(initial.copy(title = title, prompt = prompt, kind = kind, schedule = schedule,
                                        minute = minute ?: initial.minute, enabled = true))
                },
                enabled = !busy && available && title.isNotBlank() && prompt.isNotBlank() && (schedule == "now" || minute != null),
            ) {
                Text(stringResource(if (schedule == "now") R.string.kaithub_rhythm_now else R.string.chat_page_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun RhythmResultDialog(
    run: RhythmRun,
    onClose: () -> Unit,
    loadImage: suspend (Int) -> ByteArray,
    loadExport: (suspend (String) -> ByteArray)?,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(run.title) },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (run.status != "ready") Text(stringResource(rhythmStatus(run.status)), color = MaterialTheme.colorScheme.error)
                if (run.result.isNotBlank()) {
                    Text(run.result)
                    if (loadExport != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (format in listOf("txt", "pdf", "docx")) {
                                key(format) { RhythmExportButton(format, loadExport) }
                            }
                        }
                    }
                }
                run.sources.forEach { source ->
                    TextButton(onClick = { context.openUrl(source.url) }) { Text(source.title) }
                }
                repeat(run.imageCount.coerceIn(0, 4)) { index ->
                    RhythmImage(index, loadImage)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.kaithub_work_file_close)) } },
        dismissButton = {
            if (run.result.isNotBlank()) {
                TextButton(onClick = { context.writeClipboardText(run.result) }) {
                    Text(stringResource(R.string.kaithub_rhythm_copy))
                }
            }
        },
    )
}

@Composable
private fun RhythmExportButton(format: String, loadExport: suspend (String) -> ByteArray) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fileName = stringResource(R.string.kaithub_rhythm_export_filename, format)
    val label = format.uppercase(java.util.Locale.ROOT)
    var pending by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    val error = stringResource(R.string.kaithub_rhythm_export_failed)
    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(workDocumentTypes.getValue(format)),
    ) { uri ->
        val data = pending
        pending = null
        if (uri == null || data == null) {
            busy = false
        } else {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                            ?: throw IOException("Could not save Rhythm export")
                    }
                } catch (_: IOException) {
                    Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                } finally {
                    busy = false
                }
            }
        }
    }

    TextButton(
        enabled = !busy,
        onClick = {
            busy = true
            scope.launch {
                try {
                    pending = loadExport(format)
                    save.launch(fileName)
                } catch (_: IOException) {
                    pending = null
                    busy = false
                    Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                }
            }
        },
    ) {
        Text(if (busy) "$label…" else label)
    }
}

@Composable
private fun RhythmImage(index: Int, loadImage: suspend (Int) -> ByteArray) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var bitmap by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/webp")) { uri ->
        val data = bytes
        if (uri != null && data != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                            ?: throw IOException("Could not save Rhythm image")
                    }
                } catch (_: IOException) {
                    failed = true
                }
            }
        }
    }
    LaunchedEffect(index) {
        try {
            val data = loadImage(index)
            bitmap = withContext(Dispatchers.Default) {
                android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
                    ?: throw IOException("Invalid Rhythm image")
            }
            bytes = data
        } catch (_: IOException) {
            failed = true
        }
    }
    val image = bitmap
    if (failed) Text(stringResource(R.string.kaithub_rhythm_error))
    if (image != null) {
        Image(image, contentDescription = stringResource(R.string.kaithub_rhythm_image, index + 1), modifier = Modifier.fillMaxWidth())
        TextButton(onClick = { save.launch("rhythm-${index + 1}.webp") }) {
            Text(stringResource(R.string.kaithub_rhythm_save_image))
        }
    } else if (!failed) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

private fun formattedTime(seconds: Long, zone: String): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
        .withZone(ZoneId.of(zone)).format(Instant.ofEpochSecond(seconds))

private fun rhythmStatus(status: String) = when (status) {
    "ready" -> R.string.kaithub_rhythm_ready
    "images_failed", "images_unavailable" -> R.string.kaithub_rhythm_images_problem
    "search_unavailable", "model_unavailable" -> R.string.kaithub_rhythm_provider
    "interrupted" -> R.string.kaithub_rhythm_interrupted
    "calculation_failed" -> R.string.kaithub_rhythm_calculation_failed
    else -> R.string.kaithub_rhythm_error
}
