package me.rerere.rikkahub.ui.pages.setting

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.kaithub.KaitHubHttpException
import me.rerere.rikkahub.data.kaithub.KaitHubModelCatalog
import me.rerere.rikkahub.data.kaithub.KaitHubModelCatalogEdit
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
                    items(
                        loaded.models.filter { it.provider == "teamorouter" && it.protocol == "openai_chat" },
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

@StringRes
private fun catalogError(error: Exception): Int = when ((error as? KaitHubHttpException)?.status) {
    401, 403 -> R.string.kaithub_admin_model_denied
    409 -> R.string.kaithub_admin_model_conflict
    else -> R.string.kaithub_admin_model_error
}
