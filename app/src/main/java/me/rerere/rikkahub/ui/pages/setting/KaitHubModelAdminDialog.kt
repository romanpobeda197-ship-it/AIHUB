package me.rerere.rikkahub.ui.pages.setting

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.ai.core.ReasoningLevel
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.kaithub.KaitHubHttpException
import me.rerere.rikkahub.data.kaithub.KaitHubModelCatalog
import me.rerere.rikkahub.data.kaithub.KaitHubModelCatalogEdit
import me.rerere.rikkahub.data.kaithub.KaitHubModelLimits
import me.rerere.rikkahub.data.kaithub.KaitHubCatalogModel
import me.rerere.rikkahub.ui.components.ai.label
import me.rerere.rikkahub.data.kaithub.modelIdPattern
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem

@Composable
internal fun KaitHubModelAdminDialog(
    userId: String,
    vm: KaitHubAccountVM,
    onDismiss: () -> Unit,
) {
    var catalog by remember(userId) { mutableStateOf<KaitHubModelCatalog?>(null) }
    var busy by remember(userId) { mutableStateOf(false) }
    var error by remember(userId) { mutableStateOf<Int?>(null) }
    var id by remember(userId) { mutableStateOf("") }
    var name by remember(userId) { mutableStateOf("") }
    var routingId by remember(userId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun loadCatalog(action: KaitHubModelCatalogEdit? = null, revision: Long = 0) {
        busy = true
        error = null
        try {
            if (action != null) {
                vm.updateAdminCatalog(userId, revision, action)
                if (action is KaitHubModelCatalogEdit.Add) {
                    id = ""
                    name = ""
                }
            }
            catalog = vm.adminModelCatalog(userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            catalog = null
            error = catalogError(failure)
        } finally {
            busy = false
        }
    }

    fun edit(action: KaitHubModelCatalogEdit) {
        val revision = catalog?.revision ?: return
        if (busy) return
        busy = true
        scope.launch { loadCatalog(action, revision) }
    }

    LaunchedEffect(userId) { loadCatalog() }
    val loaded = catalog
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.kaithub_admin_models)) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                error?.let { message ->
                    item { Text(stringResource(message), color = MaterialTheme.colorScheme.error) }
                }
                if (loaded == null && !busy) {
                    item {
                        TextButton(onClick = { scope.launch { loadCatalog() } }) {
                            Text(stringResource(R.string.kaithub_account_retry))
                        }
                    }
                }
                if (loaded != null) {
                    val models = loaded.models.filter { it.provider == "teamorouter" && it.protocol == "openai_chat" }
                    if (loaded.routing) {
                        item { AutoModelRoles(models.filter { it.enabled }, busy, ::edit) }
                    }
                    if (loaded.dailyLimits != null && loaded.dailyLimitCaps != null) {
                        item { DailyLimitsEditor(loaded.dailyLimits, loaded.dailyLimitCaps, busy, ::edit) }
                    }
                    items(
                        models,
                        key = { it.id },
                    ) { model ->
                        CardGroup {
                            switchItem(
                                checked = model.enabled,
                                enabled = !busy,
                                onCheckedChange = { edit(KaitHubModelCatalogEdit.Enabled(model.id, it)) },
                                headlineContent = { Text(model.name) },
                                supportingContent = { Text(model.id) },
                            )
                            if (loaded.defaultId == model.id) {
                                item(headlineContent = { Text(stringResource(R.string.kaithub_admin_model_default)) })
                            } else if (model.enabled) {
                                item(
                                    onClick = if (busy) null else {
                                        { edit(KaitHubModelCatalogEdit.Default(model.id)) }
                                    },
                                    headlineContent = { Text(stringResource(R.string.kaithub_admin_model_set_default)) },
                                )
                            }
                            if (loaded.routing) {
                                item(
                                    onClick = if (busy) null else {
                                        { routingId = if (routingId == model.id) null else model.id }
                                    },
                                    headlineContent = { Text(stringResource(R.string.kaithub_routing_settings)) },
                                    supportingContent = { Text(stringResource(routingRoles[model.routingRole] ?: R.string.kaithub_role_standard)) },
                                )
                            }
                        }
                        if (routingId == model.id) {
                            RoutingEditor(model, busy) { update ->
                                routingId = null
                                edit(update)
                            }
                        }
                    }
                    item {
                        val candidate = id.trim()
                        val duplicate = loaded.models.any { it.id == candidate }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = id,
                                onValueChange = { id = it.take(96) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.placeholder_model_id)) },
                                singleLine = true,
                                enabled = !busy,
                                isError = duplicate || (candidate.isNotEmpty() && !modelIdPattern.matches(candidate)),
                            )
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it.take(80) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.placeholder_model_name)) },
                                singleLine = true,
                                enabled = !busy,
                            )
                            Button(
                                onClick = { edit(KaitHubModelCatalogEdit.Add(candidate, name.trim())) },
                                enabled = !busy && !duplicate && modelIdPattern.matches(candidate) && name.isNotBlank(),
                            ) {
                                Text(stringResource(R.string.kaithub_admin_model_add))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
        },
    )
}

@Composable
private fun DailyLimitsEditor(
    limits: KaitHubModelLimits,
    caps: KaitHubModelLimits,
    busy: Boolean,
    onSave: (KaitHubModelCatalogEdit.Limits) -> Unit,
) {
    var accountInput by remember(limits) { mutableStateOf(limits.account.toString()) }
    var totalInput by remember(limits) { mutableStateOf(limits.total.toString()) }
    val account = accountInput.toIntOrNull() ?: 0
    val total = totalInput.toIntOrNull() ?: 0
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = accountInput,
            onValueChange = { accountInput = it.take(caps.account.toString().length) },
            label = { Text(stringResource(R.string.kaithub_daily_account_limit, caps.account)) },
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            enabled = !busy,
        )
        OutlinedTextField(
            value = totalInput,
            onValueChange = { totalInput = it.take(caps.total.toString().length) },
            label = { Text(stringResource(R.string.kaithub_daily_global_limit, caps.total)) },
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            enabled = !busy,
        )
        Button(
            enabled = !busy && account in 1..caps.account && total in account..caps.total &&
                (account != limits.account || total != limits.total),
            onClick = { onSave(KaitHubModelCatalogEdit.Limits(account, total)) },
        ) { Text(stringResource(R.string.common_save)) }
    }
}

private val routingRoles = mapOf(
    "standard" to R.string.kaithub_role_standard,
    "economy" to R.string.kaithub_role_economy,
    "balanced" to R.string.kaithub_role_balanced,
    "work" to R.string.kaithub_role_work,
    "fallback" to R.string.kaithub_role_fallback,
)

@Composable
private fun AutoModelRoles(
    models: List<KaitHubCatalogModel>,
    busy: Boolean,
    onSelect: (KaitHubModelCatalogEdit.Routing) -> Unit,
) {
    var openRole by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.kaithub_auto_model_roles), style = MaterialTheme.typography.titleSmall)
        listOf("economy", "balanced", "work").forEach { role ->
            val selected = models.firstOrNull { it.routingRole == role }
            val label = stringResource(routingRoles.getValue(role))
            Box(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { openRole = role },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy && models.isNotEmpty(),
                ) {
                    Text("$label · ${selected?.name ?: stringResource(R.string.model_list_select_model)}")
                }
                DropdownMenu(expanded = openRole == role, onDismissRequest = { openRole = null }) {
                    models.forEach { model ->
                        DropdownMenuItem(
                            text = { Text(model.name) },
                            onClick = {
                                openRole = null
                                onSelect(KaitHubModelCatalogEdit.Routing(
                                    model.id, role, model.supportsTools, model.reasoningEfforts,
                                ))
                            },
                            enabled = model.id != selected?.id,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoutingEditor(
    model: KaitHubCatalogModel,
    busy: Boolean,
    onSave: (KaitHubModelCatalogEdit.Routing) -> Unit,
) {
    var role by remember(model) { mutableStateOf(model.routingRole) }
    var tools by remember(model) { mutableStateOf(model.supportsTools) }
    var efforts by remember(model) { mutableStateOf(model.reasoningEfforts.toSet()) }
    Column {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            routingRoles.forEach { (value, label) ->
                FilterChip(
                    selected = role == value,
                    onClick = { role = value },
                    label = { Text(stringResource(label)) },
                    enabled = !busy,
                )
            }
        }
        CardGroup {
            switchItem(
                checked = tools,
                enabled = !busy,
                onCheckedChange = { tools = it },
                headlineContent = { Text(stringResource(R.string.kaithub_model_tools)) },
            )
        }
        Text(stringResource(R.string.reasoning_picker_title))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ReasoningLevel.entries.filter { it != ReasoningLevel.AUTO }.forEach { level ->
                FilterChip(
                    selected = level.effort in efforts,
                    onClick = {
                        efforts = if (level.effort in efforts) efforts - level.effort else efforts + level.effort
                    },
                    label = { Text(level.label()) },
                    enabled = !busy,
                )
            }
        }
        Button(
            enabled = !busy,
            onClick = { onSave(KaitHubModelCatalogEdit.Routing(model.id, role, tools, efforts.toList())) },
        ) { Text(stringResource(R.string.common_save)) }
    }
}

@StringRes
private fun catalogError(error: Exception): Int = when ((error as? KaitHubHttpException)?.status) {
    401, 403 -> R.string.kaithub_admin_model_denied
    409 -> R.string.kaithub_admin_model_conflict
    else -> R.string.kaithub_admin_model_error
}
