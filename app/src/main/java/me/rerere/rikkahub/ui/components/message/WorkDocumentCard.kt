package me.rerere.rikkahub.ui.components.message

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.kaithub.KaitHubWorkFiles
import me.rerere.rikkahub.data.kaithub.WorkDocumentRef
import me.rerere.rikkahub.data.kaithub.WorkDocumentResult
import me.rerere.rikkahub.data.kaithub.workCanvasRef
import me.rerere.rikkahub.data.kaithub.workDocumentRef
import me.rerere.rikkahub.ui.components.canvas.WorkCanvasCard
import me.rerere.rikkahub.ui.context.LocalKaitHubProfile
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.modifier.kaitHubBackdrop
import me.rerere.rikkahub.ui.modifier.kaitHubPanel
import org.koin.compose.koinInject
import java.io.File

@Composable
internal fun WorkDocumentCard(document: UIMessagePart.Document) {
    if (document.workCanvasRef() != null) {
        WorkCanvasCard(document)
        return
    }
    val ref = document.workDocumentRef() ?: return
    val profile = LocalKaitHubProfile.current
    val files = if (profile != null) koinInject<KaitHubWorkFiles>() else null
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preview by remember(ref) { mutableStateOf<UIMessagePart.Document?>(null) }
    var busy by remember(ref) { mutableStateOf(false) }
    var failed by remember(ref) { mutableStateOf(false) }

    fun transfer(target: UIMessagePart.Document = document, action: suspend (ByteArray) -> Unit) {
        if (files == null || busy) return
        val targetRef = target.workDocumentRef() ?: return
        busy = true
        failed = false
        scope.launch {
            try {
                action(files.download(targetRef, target.mime))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(document.mime)) { uri ->
        if (uri != null) transfer { bytes ->
            withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(bytes) }
            }
        }
    }

    val shape = MaterialTheme.shapes.large
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.kaitHubPanel(shape).padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(document.fileName, style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { preview = document }, enabled = files != null && !busy) {
                    Text(stringResource(R.string.kaithub_work_file_open))
                }
                TextButton(onClick = { save.launch(document.fileName) }, enabled = files != null && !busy) {
                    Text(stringResource(R.string.kaithub_work_file_download))
                }
                TextButton(
                    onClick = {
                        transfer { bytes ->
                            val file = withContext(Dispatchers.IO) {
                                exportCopy(context, requireNotNull(profile).userId, document.fileName, bytes)
                            }
                            openExternal(context, document.mime, file, share = true)
                        }
                    },
                    enabled = files != null && !busy,
                ) {
                    Text(stringResource(R.string.share))
                }
            }
            if (failed) Text(
                stringResource(R.string.kaithub_work_file_error),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
    val selected = preview
    val selectedRef = selected?.workDocumentRef()
    if (selected != null && selectedRef != null && files != null && profile != null) {
        WorkDocumentPreview(selected, selectedRef, files, onExternal = {
            transfer(selected) { bytes ->
                val file = withContext(Dispatchers.IO) {
                    exportCopy(context, profile.userId, selected.fileName, bytes)
                }
                openExternal(context, selected.mime, file, share = false)
            }
        }, onSelectVersion = { preview = it.asPart(ref.chatId) }, onDismiss = { preview = null })
    }
}

private fun exportCopy(context: Context, userId: String, name: String, bytes: ByteArray): File {
    val root = File(context.cacheDir, "work-exports-${userId.hashCode()}").apply { mkdirs() }
    // Preserve the actual filename in the system editor or share sheet.
    val directory = java.nio.file.Files.createTempDirectory(root.toPath(), "export-").toFile()
    return File(directory, name).apply { writeBytes(bytes) }
}

private fun openExternal(context: Context, mime: String, file: File, share: Boolean) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = if (share) Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
    } else Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, mime) }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, null))
}

@Composable
private fun WorkDocumentPreview(
    document: UIMessagePart.Document,
    ref: WorkDocumentRef,
    files: KaitHubWorkFiles,
    onExternal: () -> Unit,
    onSelectVersion: (WorkDocumentResult) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var spec by remember(ref) { mutableStateOf<JsonObject?>(null) }
    var pdf by remember(ref) { mutableStateOf<ByteArray?>(null) }
    var page by remember(ref) { mutableIntStateOf(0) }
    var rendered by remember(ref) { mutableStateOf<PdfPreviewPage?>(null) }
    var failed by remember(ref) { mutableStateOf(false) }
    var showVersions by remember(ref) { mutableStateOf(false) }

    LaunchedEffect(ref) {
        try {
            if (document.mime == "application/pdf") {
                pdf = files.download(ref, document.mime)
            } else {
                spec = requireNotNull(files.describe(ref).spec)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    LaunchedEffect(pdf, page) {
        val bytes = pdf ?: return@LaunchedEffect
        try {
            rendered = withContext(Dispatchers.IO) { renderPdfPage(context.cacheDir, bytes, page) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().kaitHubBackdrop(MaterialTheme.colorScheme.surface).padding(16.dp)) {
                Text(document.fileName, style = MaterialTheme.typography.titleMedium)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.kaithub_work_file_close)) }
                    if (LocalSettings.current.workVersionsAvailable) {
                        TextButton(onClick = { showVersions = true }) {
                            Text(stringResource(R.string.kaithub_work_versions))
                        }
                    }
                    TextButton(onClick = onExternal) { Text(stringResource(R.string.kaithub_work_file_external)) }
                }
                val current = rendered
                val source = spec
                when {
                    failed -> Text(stringResource(R.string.kaithub_work_file_error), color = MaterialTheme.colorScheme.error)
                    current != null -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { page-- }, enabled = current.index > 0 && current.index == page) {
                                Text(stringResource(R.string.kaithub_work_file_previous))
                            }
                            Text("${current.index + 1} / ${current.count}")
                            TextButton(onClick = { page++ }, enabled = current.index + 1 < current.count && current.index == page) {
                                Text(stringResource(R.string.kaithub_work_file_next))
                            }
                        }
                        Image(
                            bitmap = current.bitmap.asImageBitmap(),
                            contentDescription = document.fileName,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                    source != null -> WorkSourcePreview(source)
                    else -> CircularProgressIndicator(modifier = Modifier.padding(12.dp))
                }
            }
        }
    }
    if (showVersions) {
        WorkVersionsDialog(
            files = files,
            current = ref,
            onSelect = {
                showVersions = false
                onSelectVersion(it)
            },
            onDismiss = { showVersions = false },
        )
    }
}

@Composable
private fun WorkSourcePreview(source: JsonObject) {
    SelectionContainer {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val text = (source["text"] as? JsonPrimitive)?.content
            if (text != null) {
                Text(text)
            } else {
                (source["sheets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().forEach { sheet ->
                    Text((sheet["name"] as? JsonPrimitive)?.content.orEmpty(), style = MaterialTheme.typography.titleSmall)
                    val rows = (sheet["rows"] as? JsonArray).orEmpty().filterIsInstance<JsonArray>()
                    Text(
                        text = rows.joinToString("\n") { row ->
                            row.joinToString("  |  ") { cell ->
                                if (cell is JsonPrimitive && cell.content != "null") cell.content.replace('\n', ' ') else ""
                            }
                        },
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

private data class PdfPreviewPage(val bitmap: Bitmap, val index: Int, val count: Int)

private fun renderPdfPage(cache: File, bytes: ByteArray, index: Int): PdfPreviewPage {
    val file = File.createTempFile("work-preview-", ".pdf", cache)
    try {
        file.writeBytes(bytes)
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (failure: Exception) {
            descriptor.close()
            throw failure
        }
        renderer.use {
            val page = index.coerceIn(0, renderer.pageCount - 1)
            renderer.openPage(page).use { opened ->
                val scale = 1200f / maxOf(opened.width, opened.height)
                val width = (opened.width * scale).toInt().coerceAtLeast(1)
                val height = (opened.height * scale).toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                opened.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return PdfPreviewPage(bitmap, page, renderer.pageCount)
            }
        }
    } finally {
        file.delete()
    }
}
