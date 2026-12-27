package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.kaithub.KaitHubWorkFiles
import me.rerere.rikkahub.data.kaithub.WorkDocumentRef
import me.rerere.rikkahub.data.kaithub.WorkDocumentResult

@Composable
internal fun WorkVersionsDialog(
    files: KaitHubWorkFiles,
    current: WorkDocumentRef,
    onSelect: (WorkDocumentResult) -> Unit,
    onDismiss: () -> Unit,
) {
    var versions by remember(current) { mutableStateOf<List<WorkDocumentResult>?>(null) }
    var failed by remember(current) { mutableStateOf(false) }
    var attempt by remember(current) { mutableIntStateOf(0) }
    LaunchedEffect(files, current, attempt) {
        failed = false
        try {
            versions = files.versions(current)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.kaithub_work_versions)) },
        text = {
            val saved = versions
            when {
                failed -> Column {
                    Text(stringResource(R.string.kaithub_work_versions_error), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { attempt++ }) {
                        Text(stringResource(R.string.kaithub_account_retry))
                    }
                }
                saved == null -> CircularProgressIndicator()
                else -> {
                    val numbered = remember(saved) { saved.withIndex().toList().asReversed() }
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(numbered, key = { it.value.id.toString() }) { (index, version) ->
                            val open = version.id == current.id
                            val parent = saved.indexOfFirst { it.id == version.previousId }
                            ListItem(
                                modifier = Modifier.clickable { onSelect(version) },
                                headlineContent = {
                                    Text(stringResource(R.string.kaithub_work_version_number, index + 1))
                                },
                                supportingContent = {
                                    Column {
                                        Text(version.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (parent >= 0 && parent != index - 1) {
                                            Text(stringResource(R.string.kaithub_work_version_parent, parent + 1))
                                        }
                                    }
                                },
                                trailingContent = {
                                    if (open) {
                                        Text(stringResource(R.string.kaithub_work_version_open))
                                    } else if (index == saved.lastIndex) {
                                        Text(stringResource(R.string.kaithub_work_version_latest))
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.kaithub_work_file_close)) }
        },
    )
}
