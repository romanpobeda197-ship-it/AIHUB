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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import me.rerere.rikkahub.ui.components.nav.KaitHubScaffold
import me.rerere.rikkahub.ui.components.nav.KaitHubTopBar
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.permission.NotificationPermissionCard
import me.rerere.rikkahub.ui.components.ui.permission.rememberNotificationPermissionState
import me.rerere.rikkahub.ui.context.LocalKaitHubProfile
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.moxy.components.MoxyAvatar
import me.rerere.rikkahub.ui.moxy.components.MoxyProgressBar
import me.rerere.rikkahub.ui.moxy.components.MoxyStatusCard
import me.rerere.rikkahub.ui.moxy.model.MoxyVisualState
import me.rerere.rikkahub.ui.moxy.model.moxyResultState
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
        null -> KaitHubScaffold(
            topBar = { KaitHubTopBar(title = { Text(stringResource(R.string.kaithub_nav_rhythm)) }) },
        ) { padding ->
            Column(Modifier.fillMaxWidth().padding(padding).padding(14.dp)) {
                MoxyProgressBar(MoxyVisualState.WORKING)
            }
        }
    }
}

@Composable
internal fun RhythmTasksPage(initialInstruction: String = "") {
    val account = LocalKaitHubProfile.current
    val nav = LocalNavController.current
    KaitHubScaffold(
        topBar = { KaitHubTopBar(title = { Text(stringResource(R.string.kaithub_rhythm_tasks)) }) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        if (account == null) {
            Column(Modifier.padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MoxyStatusCard(MoxyVisualState.ATTENTION)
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
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val gate = remember { Mutex() }
    val listState = rememberLazyListState()
    val heroVisible by remember {
        derivedStateOf { listState.firstVisibleItemIndex == 0 }
    }
    var board by remember { mutableStateOf<RhythmBoard?>(null) }
    var problem by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var loadingBoard by remember { mutableStateOf(true) }
    var offline by remember { mutableStateOf(false) }
    var planning by remember { mutableStateOf(false) }
    var newResult by remember { mutableStateOf<RhythmRun?>(null) }
    var instruction by rememberSaveable { mutableStateOf(initialInstruction) }
    var editing by remember { mutableStateOf<Pair<Uuid, RhythmSpec>?>(null) }
    var selected by remember { mutableStateOf<RhythmRun?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var planIncoming by rememberSaveable { mutableStateOf(initialInstruction.isNotBlank()) }
    val tasks = board?.tasks.orEmpty()
    val active = tasks.filter { it.running || it.enabled && it.schedule == "now" && !it.finished }
    val upcoming = tasks.filter { it !in active && (it.schedule == "daily" || !it.finished) }
    val result = newResult
    val needsAttention = problem == R.string.kaithub_rhythm_paid ||
        problem == R.string.kaithub_rhythm_upgrade || problem == R.string.kaithub_rhythm_provider
    val agentState = when {
        offline -> MoxyVisualState.OFFLINE
        needsAttention -> MoxyVisualState.ATTENTION
        problem != null -> MoxyVisualState.ERROR
        editing != null -> MoxyVisualState.ATTENTION
        planning -> MoxyVisualState.THINKING
        active.any { it.running } -> MoxyVisualState.WORKING
        result != null -> moxyResultState(result.status)
        upcoming.isNotEmpty() && upcoming.none { it.enabled } && active.isEmpty() -> MoxyVisualState.PAUSED
        else -> MoxyVisualState.IDLE
    }

    fun showProblem(error: IOException) {
        val status = (error as? KaitHubHttpException)?.status
        offline = status == null
        if (status == 401 || status == 403) {
            board = null
            editing = null
            selected = null
            newResult = null
        }
        problem = when (status) {
            403 -> R.string.kaithub_rhythm_paid
            404 -> R.string.kaithub_rhythm_upgrade
            503 -> R.string.kaithub_rhythm_provider
            else -> if (offline) R.string.kaithub_moxy_offline else R.string.kaithub_rhythm_error
        }
    }

    suspend fun loadBoard(session: KaitHubSession) {
        val previous = board
        val current = api.rhythmBoard(session)
        current.runs.firstOrNull()?.let { latest ->
            if (previous != null && previous.runs.firstOrNull()?.id != latest.id) newResult = latest
        }
        board = current
        offline = false
        if (current.tasks.isNotEmpty() && previous?.tasks.isNullOrEmpty()) subscribeToRhythmResults(context)
    }

    fun request(isPlan: Boolean = false, action: suspend (KaitHubSession) -> Unit) {
        if (busy) return
        busy = true
        planning = isPlan
        scope.launch {
            try {
                gate.withLock {
                    problem = null
                    val session = sessions.sessionFor(userId) ?: throw KaitHubHttpException(401)
                    action(session)
                    offline = false
                }
            } catch (error: IOException) {
                showProblem(error)
            } finally {
                planning = false
                busy = false
            }
        }
    }

    // Only the visible board refreshes; the Core scheduler owns the background jobs.
    LaunchedEffect(lifecycle, refresh) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (!busy) {
                    try {
                        gate.withLock {
                            val session = sessions.sessionFor(userId) ?: throw KaitHubHttpException(401)
                            if (editing == null) problem = null
                            loadBoard(session)
                            if (planIncoming && board?.capabilities?.get("text") == true) {
                                planning = true
                                editing = Uuid.random() to api.planRhythm(session, instruction, zone)
                                planIncoming = false
                            }
                        }
                    } catch (error: IOException) {
                        showProblem(error)
                    } finally {
                        loadingBoard = false
                        if (!busy) planning = false
                    }
                }
                val currentTasks = board?.tasks.orEmpty()
                val now = System.currentTimeMillis() / 1000
                val watched = currentTasks.filter { it.running || it.enabled && (it.schedule == "daily" || !it.finished) }
                if (watched.isEmpty() || problem != null) break
                delay(if (watched.any { it.running || it.nextAt <= now + 15 }) 4_000L else 20_000L)
            }
        }
    }

    LaunchedEffect(newResult?.id) {
        if (newResult != null) {
            delay(3_500)
            newResult = null
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = padding + PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!loadingBoard) item("moxy-status") {
            val detail = when {
                agentState == MoxyVisualState.WORKING -> active.firstOrNull { it.running }?.let {
                    it.title + " · " + stringResource(moxyStageLabel(it.stage))
                }
                agentState == MoxyVisualState.IDLE && active.isNotEmpty() ->
                    stringResource(R.string.kaithub_moxy_queued)
                else -> null
            }
            MoxyStatusCard(agentState, detail, animated = heroVisible && editing == null && selected == null)
        }
        if (loadingBoard || busy && !planning) {
            item("loading") { MoxyProgressBar(MoxyVisualState.WORKING, animated = false) }
        }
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
                                request(isPlan = true) { editing = Uuid.random() to api.planRhythm(it, instruction, zone) }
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
            if (active.isNotEmpty()) {
                item("active") {
                    CardGroup(title = { Text(stringResource(R.string.kaithub_moxy_active)) }) {
                        active.forEach { task ->
                            item(
                                leadingContent = {
                                    MoxyAvatar(
                                        36.dp,
                                        state = if (task.running) MoxyVisualState.WORKING else MoxyVisualState.IDLE,
                                    )
                                },
                                headlineContent = { Text(task.title) },
                                supportingContent = {
                                    Text(stringResource(if (task.running) moxyStageLabel(task.stage)
                                        else R.string.kaithub_moxy_queued))
                                },
                            )
                        }
                    }
                }
            }
            item("schedule") {
                CardGroup(title = { Text(stringResource(R.string.kaithub_moxy_scheduled)) }) {
                    if (upcoming.isEmpty()) {
                        item(headlineContent = { Text(stringResource(R.string.kaithub_rhythm_no_tasks)) })
                    }
                    upcoming.forEach { task ->
                        item(
                            onClick = { editing = Uuid.parse(task.id) to task.spec() },
                            leadingContent = {
                                MoxyAvatar(32.dp, state = if (task.enabled) MoxyVisualState.IDLE else MoxyVisualState.PAUSED)
                            },
                            headlineContent = { Text(task.title) },
                            supportingContent = {
                                Text(if (task.enabled) formattedTime(task.nextAt, task.zone)
                                    else stringResource(R.string.kaithub_rhythm_inactive))
                            },
                        )
                    }
                }
            }
            item("tools") {
                val choices = (rhythmKindLabels + ("images" to R.string.photo) +
                    ("result_files" to R.string.kaithub_moxy_documents)).filterKeys { current.capabilities[it] == true }
                CardGroup(title = { Text(stringResource(R.string.kaithub_moxy_tools)) }) {
                    item(headlineContent = {
                        Text(
                            if (choices.isEmpty()) stringResource(R.string.kaithub_rhythm_provider)
                            else choices.values.map { stringResource(it) }.joinToString(" · "),
                        )
                    })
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
                        leadingContent = { MoxyAvatar(32.dp, state = moxyResultState(run.status)) },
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
        val runNowId = remember(id) { Uuid.random() }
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
                    val target = if (existing && draft.enabled && draft.schedule == "now") runNowId else id
                    api.saveRhythm(session, target, draft)
                    editing = null
                    if (!existing) instruction = ""
                    subscribeToRhythmResults(context)
                    loadBoard(session)
                    refresh++
                }
            },
        )
    }

    selected?.let { run ->
        val original = tasks.firstOrNull { it.id == run.taskId }
        val onRunAgain = original?.takeIf { !it.running && board?.capabilities?.get(it.kind) == true }?.let { task ->
            {
                selected = null
                editing = Uuid.random() to task.spec(enabled = true).copy(schedule = "now")
            }
        }
        RhythmResultDialog(
            run = run,
            onClose = { selected = null },
            onRunAgain = onRunAgain,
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
                    rhythmKindLabels.filter { (value, _) -> value in capabilities || kind == value }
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
    onRunAgain: (() -> Unit)?,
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
                if (onRunAgain != null) {
                    TextButton(onClick = onRunAgain) { Text(stringResource(R.string.kaithub_moxy_run_again)) }
                }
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
        TextButton(onClick = { save.launch("Moxy-${index + 1}.webp") }) {
            Text(stringResource(R.string.kaithub_rhythm_save_image))
        }
    } else if (!failed) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

private fun formattedTime(seconds: Long, zone: String): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
        .withZone(ZoneId.of(zone)).format(Instant.ofEpochSecond(seconds))

private val rhythmKindLabels = linkedMapOf(
    "text" to R.string.kaithub_rhythm_text,
    "news" to R.string.kaithub_rhythm_news,
    "vk" to R.string.kaithub_rhythm_vk,
    "web" to R.string.kaithub_rhythm_web,
    "calculate" to R.string.kaithub_rhythm_calculate,
)

private fun moxyStageLabel(stage: String?) = when (stage) {
    "calculate" -> R.string.kaithub_work_activity_calculate
    "web_search" -> R.string.kaithub_work_activity_web
    "rss" -> R.string.kaithub_moxy_read_rss
    "summarize" -> R.string.kaithub_moxy_summarize
    "write" -> R.string.kaithub_work_activity_answer
    "images" -> R.string.kaithub_moxy_generating_images
    else -> R.string.kaithub_rhythm_running
}

private fun rhythmStatus(status: String) = when (status) {
    "ready" -> R.string.kaithub_rhythm_ready
    "images_failed", "images_unavailable" -> R.string.kaithub_rhythm_images_problem
    "search_unavailable", "model_unavailable" -> R.string.kaithub_rhythm_provider
    "interrupted" -> R.string.kaithub_rhythm_interrupted
    "calculation_failed" -> R.string.kaithub_rhythm_calculation_failed
    else -> R.string.kaithub_rhythm_error
}
